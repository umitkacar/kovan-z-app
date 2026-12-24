"""The questions of Claude Code, from her own hook, and the answers of a person to them.

Claude Code runs the hook at the moment in which she asks for a permission, and shows the question at the computer as well.
The hook (`hook()`, below) connects to a private socket of the host and waits there. The line lives as long as the question:
when somebody answers at the computer, or she takes it back, she ends the hook, the line is gone, and so is the question.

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
from collections import OrderedDict
from pathlib import Path

from .alike import alikes

SOCKET = "ask.sock"
EVENT_MAX = 4 << 20
COMMAND_MAX = 8_192
WAIT_S = 43_200         # how long the hook waits for an answer; then the question stays at the computer alone
DESK_S = 0.2            # she ends the hook about 0.1 s after an answer at the computer
GIVEN_S = 3.0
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
        # Her hook brings no id of the question, so each line makes one: the same words asked again are another question.
        self.told = {"hash": uuid.uuid4().hex, "since_ms": now_ms, **described(event)}
        self.ended = threading.Event()
        self.given, self.by, self.answered = False, None, False

    @property
    def hash(self) -> str:
        return self.told["hash"]


class Desk:
    """All questions that wait now."""

    def __init__(self, folder: Path, clock):
        self.path, self.clock = folder / SOCKET, clock
        self.guard = threading.Lock()
        self.waiting: OrderedDict[str, Question] = OrderedDict()
        self.past: OrderedDict[str, str | None] = OrderedDict()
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
                with self.guard:
                    self.waiting[question.hash] = question
                while word := reader.readline(64).strip():
                    if word == b"given":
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
            question.answered = True
            try:
                question.line.sendall(role.encode() + b"\n")
            except OSError:
                raise Gone(None) from None
        question.ended.wait(GIVEN_S)
        if question.by == "desk" and not question.given:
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
    raw = json.dumps({k: event.get(k) for k in ("tool_name", "tool_input")}).encode() + b"\n"
    while True:   # a host that starts again finds the question again
        try:
            line = socket.socket(socket.AF_UNIX)
            line.connect(str(folder / SOCKET))
            line.sendall(raw)
            role = line.makefile("rb").readline(16).strip().decode()
        except OSError:
            role = ""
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
        line.sendall(b"given\n")
    os._exit(0)
