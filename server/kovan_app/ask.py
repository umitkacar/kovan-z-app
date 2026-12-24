"""The questions of Claude Code, from her own hook, and the answers of a person to them.

Claude Code runs the hook at the moment in which she asks for a permission, and shows the question at the computer as well.
The hook (`hook()`, below) connects to a private socket of the host and waits there. When the question is taken back at the computer, she
ends the hook, the line is gone, and so is the question. Behind a "Yes" at the computer she lets the hook run on (seen with 2.1.354 and
2.1.358), so the host looks at her note as well: the time of her status is a new one when nothing that she has asked waits any more. Tools
that may run side by side (Read, WebFetch, WebSearch) ask at the same moment, a hook for each, and that time stays until the last of them
is answered; which of them is over is said by her record, where its result stands. Helpers of hers ask whenever they like, and her note says nothing about those: they have an `agent_id`.

A caller must belong to the process in the pane, so no other program can put a question into an agent's mouth, and nothing
that only looks like a question on a screen becomes one."""

from __future__ import annotations

import contextlib
import ctypes
import functools
import json
import os
import re
import signal
import socket
import stat
import struct
import sys
import threading
import time
import uuid
from collections import OrderedDict, deque
from pathlib import Path

from . import talk
from .alike import alikes

SOCKET = "ask.sock"
EVENT_MAX = 4 << 20
COMMAND_MAX = 8_192
WAIT_S = 43_200         # how long the hook waits for an answer; then the question stays at the computer alone
DESK_S = 0.2            # she ends the hook about 0.1 s after an answer at the computer
GIVEN_S = 3.0
TOLD_S = 0.5           # her note follows an answer within this time
LOOK_S = 0.25          # between two looks at her note while a question waits
SOON_MS = 1000         # her hook and her note begin within this time of each other (seen: 0.45 s at the most)
REMEMBERED = 200
# Signs that nobody sees, or that turn the text around them.
HIDDEN = re.compile("[\x00-\x08\x0b-\x1f\x7f-\x9f\u00ad\u061c\u115f\u1160\u180e\u200b-\u200f\u2028-\u202e\u2060-\u2069"
                    "\u3164\ufe00-\ufe0f\ufeff\uffa0\ud800-\udfff\U000e0000-\U000e0fff]")


class Gone(Exception):
    """This question does not wait any more. Nothing was answered. args: who was first (desk, phone), or None."""


def written_out(text: str) -> str:
    return HIDDEN.sub(lambda sign: f"\\u{ord(sign[0]):04x}" if ord(sign[0]) < 0x10000 else f"\\U{ord(sign[0]):08x}", text)


def described(event: dict) -> dict:
    """What she wants, in full, for a person. No choice that allows something which cannot be seen whole."""
    tool, given = str(event.get("tool_name", "")), event.get("tool_input")
    given = given if isinstance(given, dict) else {}

    def text(name: str) -> str:
        value = given.get(name)
        return value if isinstance(value, str) else ""
    kind, title, detail, answerable = "permission", f"Use {tool}?", None, True
    whole = json.dumps(given, ensure_ascii=False, indent=1)
    if tool == "Bash":
        # What else she would set (a longer time, no sandbox) belongs to what is allowed.
        more = {k: v for k, v in given.items() if k not in ("command", "description")}
        title, whole = "Run this command?", text("command") + (f"\n{json.dumps(more, ensure_ascii=False)}" if more else "")
        detail = text("description") or None
    elif tool == "Write":
        title, whole = "Write this file?", f"{text('file_path')}\n{text('content')}"
    elif tool in ("Edit", "MultiEdit"):
        edits = given.get("edits") if tool == "MultiEdit" else [given]
        lines = [text("file_path")]
        for edit in edits if isinstance(edits, list) else []:
            for mark, name in (("- ", "old_string"), ("+ ", "new_string")):
                value = edit.get(name) if isinstance(edit, dict) else None
                lines += [mark + line for line in value.split("\n")] if isinstance(value, str) else []
            if isinstance(edit, dict) and edit.get("replace_all"):
                lines.append("(everywhere in the file)")
        title, whole = "Change this file?", "\n".join(lines)
    elif tool == "ExitPlanMode":
        kind, title, whole, answerable = "plan", "Go on with this plan?", text("plan") or whole, False
    elif tool == "AskUserQuestion":
        kind, title, answerable = "choice", "She asks you something", False
    shown = written_out(whole)
    cut, altered = len(shown) > COMMAND_MAX, shown != whole
    allow = [{"n": 1, "label": "Yes", "role": "allow"}] if not cut and not altered else []
    return {"kind": kind, "tool": written_out(tool)[:120], "title": written_out(title)[:200],
            "detail": written_out(detail)[:500] if detail else None, "command": shown[:COMMAND_MAX], "command_cut": cut,
            "command_altered": altered, "look_alikes": alikes(f"{shown[:COMMAND_MAX]}\n{tool}", tool == "Bash"), "answerable": answerable, "source": "hook",
            "choices": [*allow, {"n": 2, "label": "No", "role": "deny"}] if answerable else []}


class Question:
    def __init__(self, line: socket.socket, family: list[tuple[int, int]], event: dict, now_ms: int):
        self.line, self.family = line, family
        self.hers = event.get("agent_id", "") is None   # of herself and of no helper. A hook of an older host does not say it
        self.her: tuple[int, int] | None = None         # her process, which is one of the family
        # Her hook brings no id of the question, so each line makes one: the same words asked again are another question.
        self.call = str(event.get("tool_name", "")), event.get("tool_input")
        self.told = {"hash": uuid.uuid4().hex, "since_ms": now_ms, **described(event)}
        self.ended = threading.Event()
        self.given, self.by, self.answered = False, None, False
        self.read: tuple[object, bool] = None, False    # her record as it was when it was last read, and what it said
        self.given_ms: int | None = None                # when the hook gave our answer

    @property
    def hash(self) -> str:
        return self.told["hash"]

    def note(self) -> tuple[str, int] | None:
        """Her status and the time of it. None: nobody can say, for example because she is another agent than Claude Code."""
        for pid, start in [self.her] if self.her else self.family:
            with contextlib.suppress(talk.NoTalk, KeyError, TypeError, ValueError):
                note = talk.note(f"{pid}.{start}")
                self.her = pid, start
                return str(note["status"]), int(note["statusUpdatedAt"])
        return None

    def over(self, now_ms: int, next: bool) -> bool:
        """Whether she has had an answer at the computer, by her own note. False also when nobody can say. `next`: she has asked something else since."""
        first = self.told["since_ms"] + SOON_MS   # until then her note can still speak of what was before
        if not self.hers or now_ms < first or (note := self.note()) is None:
            return False
        status, at = note
        # That she waits since later can be the next question, or her note came late for this one. The next one is here as well.
        return next and at > first if status == "waiting" else at > self.told["since_ms"]

    def done(self) -> bool:
        """Whether her record has its result already."""
        if self.her is None:
            return False
        with contextlib.suppress(talk.NoTalk, OSError):
            if path := talk.record("%d.%d" % self.her)[0]:
                its = os.stat(path)
                now = path, its.st_size, its.st_mtime_ns
                if now != self.read[0]:   # two can stand for a night, and it is long
                    self.read = now, talk.done(path, *self.call, self.told["since_ms"])
                return self.read[1]
        return False


class Desk:
    """All questions that wait now."""

    def __init__(self, folder: Path, clock):
        self.path, self.clock = folder / SOCKET, clock
        self.guard = threading.Lock()
        self.waiting: OrderedDict[str, Question] = OrderedDict()
        self.past: OrderedDict[str, str | None] = OrderedDict()
        self.closed: deque[tuple[int, int]] = deque(maxlen=REMEMBERED)   # hooks that were told to end
        self.door: socket.socket | None = None
        self.give = None   # what `kovan-app give` brings goes there: (family, paths) -> an answer. It never waits here.

    def open(self) -> None:
        with contextlib.suppress(FileNotFoundError):
            if not stat.S_ISSOCK(os.lstat(self.path).st_mode):
                raise OSError(f"{self.path} is no socket")
            with socket.socket(socket.AF_UNIX) as probe:
                if probe.connect_ex(str(self.path)) == 0:
                    raise OSError("another kovan-app serves the questions")
            self.path.unlink()
        door = socket.socket(socket.AF_UNIX)
        old = os.umask(0o177)
        try:
            door.bind(str(self.path))
        finally:
            os.umask(old)
        door.listen(16)
        self.door = door
        threading.Thread(target=self._accept, name="kovan-app-questions", daemon=True).start()

    def close(self) -> None:
        if self.door:
            door, self.door = self.door, None
            # Closing alone does not wake the thread that accepts. It could sit at the next door that gets the same number, take one
            # line of a hook there and lose it.
            with contextlib.suppress(OSError):
                door.shutdown(socket.SHUT_RDWR)
            door.close()
            with contextlib.suppress(FileNotFoundError):
                self.path.unlink()

    def _accept(self) -> None:
        while door := self.door:
            line = None
            try:
                line, _ = door.accept()
                threading.Thread(target=self._wait, args=(line,), daemon=True).start()
            except (OSError, RuntimeError) as error:
                if door.fileno() < 0 or self.door is not door:
                    return
                # Too many files, no more threads: that passes. If nobody accepted any more, every later question would wait unseen.
                if line:
                    line.close()
                print(f"kovan-app: a question could not be taken in, its hook comes again: {error}", file=sys.stderr, flush=True)
                time.sleep(0.2)

    def _wait(self, line: socket.socket) -> None:
        question = None
        with line:
            try:
                pid = caller(line)
                line.settimeout(5)
                reader = line.makefile("rb")
                event = json.loads(reader.readline(EVENT_MAX))
                line.settimeout(None)
                if pid is None or not isinstance(event, dict):
                    return
                if event.get("kovan_app") == "give":
                    if self.give:
                        line.sendall(json.dumps(self.give(family(pid), event.get("paths"))).encode() + b"\n")
                    return
                question = Question(line, family(pid), event, asked_ms(pid, self.clock()))
                question.note()   # finds out who she is
                with self.guard:
                    known = question.family[:1] and question.family[0] in self.closed
                    if not known:
                        self.waiting[question.hash] = question
                if known:   # a hook of an older host does not know the word, and comes again
                    question = None
                    line.sendall(b"over\n")
                    return
                threading.Thread(target=self._watch, args=(question,), name="kovan-app-question", daemon=True).start()
                while word := reader.readline(64).strip():
                    if word.startswith(b"at "):
                        question.given_ms = int(word[3:])
                    elif word == b"given":
                        question.given = True
                    elif word == b"desk":
                        question.by = "desk"
            except (OSError, ValueError):
                pass
            finally:
                if question:
                    with self.guard:
                        self.waiting.pop(question.hash, None)
                        self.past[question.hash] = "phone" if question.given else question.by
                        while len(self.past) > REMEMBERED:
                            self.past.popitem(last=False)
                    question.ended.set()

    def _watch(self, question: Question) -> None:
        """Until it is over. Two looks have to say so: she writes her note in place."""
        said = False
        while not question.ended.wait(LOOK_S):
            with self.guard:
                now = self._over(question)
            if now and said:
                self._close(question)
                return
            said = now

    def _desk_first(self, question: Question) -> bool:
        """Waits until our answer is with her. True: she had one before it, for the time of her status is older than our answer."""
        changed, end = None, time.monotonic() + GIVEN_S
        while time.monotonic() < end:
            with self.guard:
                if changed is None and self._answered(question):   # the first change counts: the next question can follow at once
                    changed = question.note()
            if question.ended.wait(0.02):
                if changed or not question.hers or question.her is None:
                    break
                end = min(end, time.monotonic() + TOLD_S)
                time.sleep(0.02)
        return changed is not None and (question.given_ms is None or changed[1] < question.given_ms)

    def _answered(self, question: Question) -> bool:
        """With the guard. Two of the same moment are not one behind the other."""
        return question.over(self.clock(), any(
            q.hers and q.her == question.her and q.told["since_ms"] > question.told["since_ms"] + SOON_MS // 2 for q in self.waiting.values()))

    def _over(self, question: Question) -> bool:
        """With the guard. Her record is read only while she asks something else as well: else her note says it, and sooner."""
        if self._answered(question):
            return True
        beside = any(q is not question and q.hers and q.her == question.her for q in self.waiting.values())
        return question.hers and beside and question.done()

    def _close(self, question: Question) -> None:
        """It was answered at the computer: her hook is told to end without a word."""
        with self.guard:
            if question.answered or self.waiting.pop(question.hash, None) is None:
                return
            question.by = "desk"
            self.past[question.hash] = "desk"
            self.closed.extend(question.family[:1])
            with contextlib.suppress(OSError):
                question.line.sendall(b"over\n")

    def of(self, process: str | None) -> dict | None:
        """The oldest question of this agent, as the phone gets it."""
        if process is None:
            return None
        with self.guard:
            found = next((q for q in self.waiting.values() if belongs(q, process) and not q.answered), None)
        return found.told if found else None

    def choice(self, process: str, hash: str, n: int) -> str:
        """What this number of this question does: allow or deny."""
        with self.guard:
            question = self.waiting.get(hash)
            if question is None or not belongs(question, process) or question.answered:
                raise Gone(self.past.get(hash) or ("phone" if question and question.answered else None))
        role = next((c["role"] for c in question.told["choices"] if c["n"] == n), None)
        if role is None:
            raise ValueError("this question has no such choice")
        return role

    def answer(self, process: str, hash: str, role: str) -> bool:
        """Gives the answer to the hook. True: Claude Code has taken it. False: nobody knows."""
        with self.guard:
            question = self.waiting.get(hash)
            if question is None or not belongs(question, process) or question.answered:
                raise Gone(self.past.get(hash) or ("phone" if question and question.answered else None))
            if self._over(question):
                raise Gone("desk")   # nobody listens to this one any more, and "sent" would not be true
            question.answered = True
            try:
                question.line.sendall(role.encode() + b"\n")
            except OSError:
                raise Gone(None) from None
        if self._desk_first(question) or question.by == "desk" and not question.given:
            with self.guard:
                self.past[question.hash] = "desk"   # also for whoever asks again
            raise Gone("desk")   # she had her answer before ours went out
        return question.given and question.by != "desk"


def belongs(question: Question, process: str) -> bool:
    """Whether the hook was started by this very process, by its number and its start."""
    pid, started = process.split(".")
    return (int(pid), int(started)) in question.family


def caller(line: socket.socket) -> int | None:
    """The process at the other end, when it is one of this user."""
    if sys.platform == "darwin":
        uid = struct.unpack("=II", line.getsockopt(0, 1, 76)[:8])[1]      # LOCAL_PEERCRED: version, uid, groups
        pid = struct.unpack("=i", line.getsockopt(0, 2, 4))[0]            # LOCAL_PEERPID
    else:
        pid, uid, _ = struct.unpack("=iII", line.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, 12))
    return pid if uid == os.getuid() and pid > 0 else None


def family(pid: int) -> list[tuple[int, int]]:
    """The process and those that started it, each with its start as KOVAN counts it. Empty when it is gone."""
    found = []
    while pid > 1 and len(found) < 12:
        if sys.platform == "linux":
            try:
                fields = Path(f"/proc/{pid}/stat").read_text().rpartition(")")[2].split()
            except OSError:
                break
            parent, start = int(fields[1]), int(fields[19])   # clock ticks
        else:
            info = ctypes.create_string_buffer(136)           # struct proc_bsdinfo
            if libc().proc_pidinfo(pid, 3, 0, info, 136) != 136:
                break
            parent = struct.unpack_from("=I", info, 16)[0]
            seconds, more = struct.unpack_from("=QQ", info, 120)
            start = seconds * 1_000_000 + more
        found.append((pid, start))
        pid = parent
    return found


def asked_ms(pid: int, now_ms: int) -> int:
    """When she asked: her hook began then. It finds a host that starts anew again, and the question is as old as before."""
    begun = next((start for its, start in family(pid) if its == pid), None)
    if begun is None:
        return now_ms
    if sys.platform == "linux":   # clock ticks since the start of the computer
        try:
            up = float(Path("/proc/uptime").read_text().split()[0])
        except (OSError, ValueError):
            return now_ms
        return min(now_ms, now_ms - round((up - begun / os.sysconf("SC_CLK_TCK")) * 1000))
    return min(now_ms, begun // 1000)


@functools.cache
def libc():
    return ctypes.CDLL(None, use_errno=True)


def settings(command: str) -> dict:
    """What the owner adds to ~/.claude/settings.json, by hand."""
    return {"hooks": {"PermissionRequest": [{"hooks": [{"type": "command", "command": command, "timeout": WAIT_S}]}]}}


def hook(folder: Path) -> int:
    """Runs inside Claude Code. Without a host, or without an answer, it says nothing, and the question stays as it is."""
    begun, line = time.monotonic(), None

    def ended(*_):
        # Near the end of its time she ends it for that; before, because somebody answered at the computer.
        if line and time.monotonic() - begun < WAIT_S - 5:
            with contextlib.suppress(OSError):
                line.sendall(b"desk\n")
        os._exit(0)
    signal.signal(signal.SIGTERM, ended)
    try:
        event = json.loads(sys.stdin.buffer.read(EVENT_MAX))
    except ValueError:
        return 0
    if not isinstance(event, dict) or event.get("hook_event_name") != "PermissionRequest":
        return 0
    raw = json.dumps({k: event.get(k) for k in ("tool_name", "tool_input", "agent_id")}).encode() + b"\n"
    while True:   # a host that starts again finds the question again
        try:
            line = socket.socket(socket.AF_UNIX)
            line.connect(str(folder / SOCKET))
            line.sendall(raw)
            role = line.makefile("rb").readline(16).strip().decode()
        except OSError:
            role = ""
        if role == "over":   # she had her answer at the computer
            os._exit(0)
        if role in ("allow", "deny"):
            break
        line.close()
        line = None
        time.sleep(2)
    decision = {"behavior": "allow"} if role == "allow" else {"behavior": "deny", "message": "No, answered on the phone."}
    sys.stdout.write(json.dumps({"hookSpecificOutput": {"hookEventName": "PermissionRequest", "decision": decision}}))
    sys.stdout.flush()
    # She reads this when the hook ends. If somebody at the computer was first, she ends it within this time.
    time.sleep(DESK_S)
    with contextlib.suppress(OSError):
        line.sendall(b"at %d\ngiven\n" % (time.time() * 1000))   # two lines: a host from before knows the second one alone
    os._exit(0)
