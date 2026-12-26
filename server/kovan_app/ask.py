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
import unicodedata
import uuid
from collections import OrderedDict, deque
from pathlib import Path

from . import talk
from .alike import alikes

SOCKET = "ask.sock"
EVENT_MAX = 4 << 20
COMMAND_MAX = 8_192
NAME_MAX = 120        # of a tool's name
WAIT_S = 43_200         # how long the hook waits for an answer; then the question stays at the computer alone
DESK_S = 0.2            # she ends the hook about 0.1 s after an answer at the computer
GIVEN_S = 3.0
ALONE_S = 5            # so often a hook looks whether the agent that it asks for is still there
TOLD_S = 0.5           # her note follows an answer within this time
THERE_S = 2.0          # and between two looks whether somebody is at the computer, or no phone hears of a helper's question
REST_MS = 4000         # no key for three seconds, in a count of whole ones: no question comes up under a hand that types
LOOK_S = 0.25          # between two looks at her note while a question waits
SOON_MS = 1000         # her hook and her note begin within this time of each other (seen: 0.45 s at the most)
REMEMBERED = 200
# Signs that nobody sees, that turn the text around them, or that no two computers draw alike (those for private use).
HIDDEN = re.compile("[\x00-\x08\x0b-\x1f\x7f-\x9f\u00ad\u034f\u0600-\u0605\u061c\u06dd\u070f\u0890\u0891\u08e2\u115f\u1160"
                    "\u17b4\u17b5\u180b-\u180f\u200b-\u200f\u2028-\u202e\u2060-\u206f\u2800\u3164\ud800-\uf8ff\ufe00-\ufe0f\ufeff"
                    "\uffa0\ufff0-\ufffc\U000110bd\U000110cd\U00013430-\U0001343f\U0001bca0-\U0001bca3\U0001d173-\U0001d17a"
                    "\U000e0000-\U000e0fff\U000f0000-\U0010ffff]")
# One of these alone, or on its own letter, is drawn over the line beside it: measured in the fonts of macOS and Android. Most are signs of old
# scripts, of chant and of music; Javanese, Cham, Lepcha, Batak and Mon are living ones, and what bears such a sign is answered at the computer.
HIGH_RANGES = (
    "08E8 1058-1059 105E-105F 1886 1B6B-1B73 1BE8 1BED-1BEE 1BF1 1C2F-1C32 1C36 1CD0-1CFF 2DE0-2DE1 2DE3-2DE6 "
    "2DE8-2DE9 2DEB 2DEF-2DFF 302A-302D A8E0-A8FF A983 A988 A98A-A98B A98E A999 A9B8-A9BB A9BD-A9BE A9C0 A9C3-A9C5 "
    "A9D2-A9D3 AA31 11180 111BD-111BE 114BF-114C0 115B2-115B5 115DC-115DD 11C92-11CA7 11CA9-11CB0 11CB2 12031 "
    "1D100-1D1FF 1E8D0-1E8D6")
HIGH = re.compile("[" + "".join("-".join(chr(int(end, 16)) for end in its.split("-")) for its in HIGH_RANGES.split()) + "]")
# Marks are drawn over the sign before them, and many of them over the lines around it: a heap of strokes can cover what would run.
MAY_BE_MARKS = re.compile("[\u0300-\U0010ffff]+")
ANY_SCRIPT = re.compile("[\u0300-\u036f\u0483-\u0489\u1ab0-\u1aff\u1dc0-\u1dff\u20d0-\u20ff\ufe20-\ufe2f]")   # made for a letter of any script
# So many a letter can bear when it is put together: marks for any script; those with a class, which pile up above and below; and all of them,
# with the ones that have a place of their own beside the letter (a word of everyday Burmese has five).
MARKS_FOR_ANY, MARKS_PILED, MARKS_IN_ALL = 1, 3, 6
THAI_AND_LAO = re.compile("[\u0e01-\u0eff]")          # their vowels have no class, and all stand in one place above the letter: two marks in all
LONG_A = "\u0f71\u0f77\u0f79"   # of Tibetan, which goes down with each: two. The others hold one, and Unicode does not take them apart
# Khmer and Chakma hang a consonant under the one before it. A true word hangs two there; six go over the next line, and each letter has one mark
# alone. Other scripts that join consonants do not cover anything by it, and Hindi joins three in words of every day.
CHAIN = re.compile("(?:[\u17d2\U00011133][\u1780-\u17b3\U00011103-\U00011126\U00011144\U00011147]"
                   "[\u17b6-\u17d1\u17dd\U00011100-\U00011102\U00011127-\U00011132\U00011134\U00011145\U00011146]*){3,}")
SELECTOR = re.compile("[\ufe00-\ufe0f\U000e0100-\U000e01ef]")   # which picture of a sign: it draws nothing (and is a hidden one in a command)
KEYCAP = re.compile("([0-9#*]\ufe0f?\u20e3)")
A_HEAP = 32             # more than Unicode puts together with any letter. To sort them takes some Pythons the square of their number


class Gone(Exception):
    """This question does not wait any more. Nothing was answered. args: who was first (desk, phone), or None."""


def number(sign: str) -> str:
    return f"\\u{ord(sign):04x}" if ord(sign) < 0x10000 else f"\\U{ord(sign):08x}"


def written_out(text: str) -> str:
    """The text as a person can see it: what nobody sees, and what would be drawn over something else, stands there as its number."""
    if text.isascii() and text.isprintable():
        return text
    text = HIGH.sub(lambda sign: number(sign[0]), HIDDEN.sub(lambda sign: number(sign[0]), text))
    text = CHAIN.sub(lambda chain: re.sub("[\u17d2\U00011133]", lambda sign: number(sign[0]), chain[0]), text)
    return MAY_BE_MARKS.sub(lambda run: marks_written_out(run[0], text[run.start() - 1:run.start()]), text)


def in_its_line(name: str) -> str:
    """A name as a phone can draw it. It stands on the same page as a question, and a heap of marks on it would be drawn over that. Nothing else is
    written out here, for a name is no command: an emoji stays, and so do the signs that are only as high as the next line."""
    return "".join(part if n % 2 else MAY_BE_MARKS.sub(lambda run: marks_written_out(run[0], part[run.start() - 1:run.start()]), part)
                   for n, part in enumerate(KEYCAP.split(name)))


def beside(names: list[str], question: dict | None) -> dict | None:
    """The question as it goes to a phone that shows these names of sessions below it. They stay as they are, for they are addresses, and an app that
    does not draw the card above them could show a command under a heap of marks: so there it can only be denied."""
    if question is None or all(in_its_line(name) == name for name in names):
        return question
    # Another name helps only when nothing else stands in the way.
    # Another name helps only where it is the one thing that stands between the person and a yes.
    helps = not question["command_altered"] and not question["command_cut"] and any(c["role"] in ("allow", "always") for c in question["choices"])
    why = "session_name" if helps else None
    return {**question, "command_altered": True, "altered_by": why, "choices": [c for c in question["choices"] if c["role"] == "deny"]}


def may_bear(letter: str, marks: list[str]) -> bool:
    left = [sign for sign in unicodedata.normalize("NFC", letter + "".join(marks))[1 if letter else 0:] if not SELECTOR.match(sign)]
    for_any, piled = sum(bool(ANY_SCRIPT.match(sign)) for sign in left), sum(unicodedata.combining(sign) > 0 for sign in left)
    if for_any > (MARKS_FOR_ANY if letter.isalnum() else 0) or piled > MARKS_PILED or len(left) > MARKS_IN_ALL:
        return False
    if sum(bool(THAI_AND_LAO.match(sign)) for sign in left) > 2 or sum(sign in LONG_A for sign in left) > 2:
        return False
    if len(left) > for_any and (letter.isascii() or not letter.isalpha()):   # the marks of a script stand on its own letters
        return False
    return not any(unicodedata.category(sign) == "Me" for sign in left)      # a ring around a letter


def marks_written_out(run: str, before: str) -> str:
    """A letter with the marks that languages put there stays: put together as Unicode does it, few or none of them are left."""
    out: list[str] = []
    marks: list[str] = []

    def close() -> None:
        if marks:
            out.extend(marks if len(marks) <= A_HEAP and may_bear(before, marks) else map(number, marks))
            marks.clear()
    for sign in run:
        if unicodedata.category(sign)[0] == "M":
            marks.append(sign)
        else:
            close()
            out.append(sign)
            before = sign
    close()
    return "".join(out)


# What this host says itself among her words, at the end of a line. A phone that knows the code says it in its own language.
OWN_WORDS = {"everywhere": "(everywhere in the file)", "several": "(more than one can be chosen)"}


def in_lines(given: dict) -> tuple[str, list[tuple[str, int]]] | None:
    """Her own questions as a person reads them, each with its choices below it, and in which lines there is a word of ours. None for whatever has another shape than the one that is known,
    so that nothing is left out without a word."""
    def words(its, *names: str) -> bool:
        return isinstance(its, dict) and all(isinstance(its.get(name, ""), str) for name in names)
    asked = given.get("questions")
    if not isinstance(asked, list) or not asked:
        return None
    blocks, ours = [], []
    for one in asked:
        if not words(one, "question", "header") or not set(one) <= {"question", "header", "options", "multiSelect"} or not one.get("question"):
            return None
        choices, several = one.get("options"), one.get("multiSelect", False)
        if not isinstance(choices, list) or type(several) is not bool:
            return None
        head = f"[{one['header']}] " if one.get("header") else ""
        # A further line of hers is set in: it must look neither like a choice nor like one more question.
        lines = [(head + one["question"]).replace("\n", "\n  ")]
        if several:
            ours.append(("several", sum(block.count("\n") + 2 for block in blocks) + lines[0].count("\n")))
            lines[0] += " " + OWN_WORDS["several"]
        for choice in choices:
            if not words(choice, "label", "description") or not set(choice) <= {"label", "description"} or not choice.get("label"):
                return None
            lines.append(f"- {choice['label']}".replace("\n", "\n  ") + (f": {choice['description']}".replace("\n", "\n  ") if choice.get("description") else ""))
        blocks.append("\n".join(lines))
    if more := {k: v for k, v in given.items() if k != "questions" and v not in ({}, [], None)}:   # what she sends beside them, as it came
        blocks.append(json.dumps(more, ensure_ascii=False))
    return "\n\n".join(blocks), ours


def described(event: dict) -> dict:
    """What she wants, in full, for a person. No choice that allows something which cannot be seen whole."""
    name, given = event.get("tool_name", ""), event.get("tool_input")
    tool, left = str(name), dict(given) if isinstance(given, dict) else {}   # `left`: what no line says yet
    sound = isinstance(given, dict) and isinstance(name, str) and name.strip() != ""   # whether all is there that has to be

    def taken(name: str, source: dict) -> str:
        nonlocal sound
        value = source.pop(name, None)
        sound = sound and isinstance(value, str)
        return value if isinstance(value, str) else ""

    def path() -> str:
        """In a line of its own, so that it says where it ends."""
        nonlocal sound
        value = taken("file_path", left)
        sound = sound and value.strip() != "" and "\n" not in value
        return value
    kind, title, detail, answerable, lines, ours = "permission", f"Use {tool}?", None, True, None, []
    raw = json.dumps(given, ensure_ascii=False, indent=1)
    if tool == "Bash":
        title, lines = "Run this command?", [taken("command", left)]
        sound = sound and lines[0].strip() != ""
        if isinstance(left.get("description"), str):
            detail = left.pop("description") or None
    elif tool == "Write":
        title, lines = "Write this file?", [path(), taken("content", left)]
    elif tool in ("Edit", "MultiEdit"):
        title, lines = "Change this file?", [path()]
        edits = left.pop("edits", None) if tool == "MultiEdit" else [left]
        sound = sound and isinstance(edits, list) and edits != [] and all(isinstance(edit, dict) for edit in edits)
        for edit in edits if sound else []:
            edit = edit if edit is left else dict(edit)
            for mark, name in (("- ", "old_string"), ("+ ", "new_string")):
                lines += [mark + line for line in taken(name, edit).split("\n")]
            if isinstance(edit.get("replace_all"), bool) and edit.pop("replace_all"):
                ours.append(("everywhere", len(lines)))
                lines.append(OWN_WORDS["everywhere"])
            if edit and edit is not left:
                lines.append(json.dumps(edit, ensure_ascii=False))
    elif tool == "ExitPlanMode":
        kind, title, answerable = "plan", "Go on with this plan?", False
        lines = [left["plan"]] if isinstance(left.get("plan"), str) and left["plan"] else None
        left = {}
    elif tool == "AskUserQuestion":
        kind, title, answerable = "choice", "She asks you something", False
        own, left = in_lines(given) if sound else None, {}      # with whatever else she sends below it
        if own:
            lines, ours = [own[0]], own[1]
    # What else she would set (a longer time, no sandbox, a word of tomorrow) belongs to what is allowed. What is not as it has to be stands as it came.
    whole = raw if lines is None or not sound else "\n".join(lines + ([json.dumps(left, ensure_ascii=False)] if left else []))
    # Nothing gets shorter by being written out. So what is too long stays so, and only its beginning is gone through: a card is not waited for.
    begins, tool, title = whole[:COMMAND_MAX + 1], tool[:NAME_MAX + 1], title[:200]
    shown, named, detail = written_out(begins), written_out(tool), written_out(detail[:501]) if detail else None
    cut, altered = len(shown) > COMMAND_MAX or len(named) > NAME_MAX, shown != begins or named != tool or not sound
    allow = [{"n": 1, "label": "Yes", "role": "allow"}] if not cut and not altered else []
    seen = shown[:COMMAND_MAX].split("\n") if whole is not raw else []
    words = [{"code": code, "line": line, "text": OWN_WORDS[code]} for code, line in ours if line < len(seen) and seen[line].endswith(OWN_WORDS[code])]
    return {"kind": kind, "tool": named[:NAME_MAX], "title": written_out(title)[:200],
            "detail": detail if detail is None or len(detail) <= 500 else detail[:499] + "…", "command": shown[:COMMAND_MAX], "command_cut": cut,
            "command_altered": altered, "altered_by": None, "own_words": words, "look_alikes": alikes(f"{shown[:COMMAND_MAX]}\n{tool}", tool == "Bash"), "answerable": answerable, "source": "hook",
            "choices": [*allow, {"n": 2, "label": "No", "role": "deny"}] if answerable else []}


class Question:
    def __init__(self, line: socket.socket, family: list[tuple[int, int]], event: dict, now_ms: int):
        self.line, self.family = line, family
        self.helpers = bool(event.get("agent_id"))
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

    def over(self, now_ms: int, next_ms: int | None) -> bool:
        """Whether she has had an answer at the computer, by her own note. False also when nobody can say. `next_ms`: when she asked the next thing."""
        first = self.told["since_ms"] + SOON_MS   # until then her note can still speak of what was before
        if not self.hers or now_ms < first or (note := self.note()) is None:
            return False
        status, at = note
        if status != "waiting":
            return at > self.told["since_ms"]
        # She waits since later: for the next question, or her note came late for this one. For the next one its time lies near that one.
        return next_ms is not None and at > max(first, next_ms - SOON_MS)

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
        # A helper's question does not stand on the screen before its hook has ended (seen with 2.1.346, 2.1.354 and 2.1.358). So it is let
        # go when a person is at the computer, and when no phone hears of it. But never while that person types: the next Enter, meant for
        # something else, would allow what nobody has read. `typed`: when the last key came at her window, None when nobody has it open; and when a hand
        # may last have typed there, which is later where the terminal does not say it.
        self.typed = lambda family: (None, None)
        self.heard = lambda since_ms: True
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
        said, there = False, time.monotonic() + THERE_S
        while not question.ended.wait(LOOK_S):
            if question.helpers and time.monotonic() >= there:
                since, (last, hand) = question.told["since_ms"], self.typed(question.family)
                rests = hand is None or self.clock() - hand >= REST_MS
                if rests and (last is not None and last > since or not self.heard(since)):
                    self._close(question, None)
                    return
                there = time.monotonic() + THERE_S
            with self.guard:
                now = self._over(question)
            if now and said:
                self._close(question, "desk")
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
        behind = [q.told["since_ms"] for q in self.waiting.values() if q.hers and q.her == question.her]
        return question.over(self.clock(), min((ms for ms in behind if ms > question.told["since_ms"] + SOON_MS // 2), default=None))

    def _over(self, question: Question) -> bool:
        """With the guard. Her record is read only while she asks something else as well: else her note says it, and sooner."""
        if self._answered(question):
            return True
        beside = any(q is not question and q.hers and q.her == question.her for q in self.waiting.values())
        return question.hers and beside and question.done()

    def _close(self, question: Question, by: str | None) -> None:
        """Her hook is told to end without a word. `by`: "desk" when it was answered at the computer, None when it only stands there now."""
        with self.guard:
            if question.answered or self.waiting.pop(question.hash, None) is None:
                return
            question.by = by
            self.past[question.hash] = by
            self.closed.extend(question.family[:1])
            with contextlib.suppress(OSError):
                question.line.sendall(b"over\n")

    def of(self, process: str | None) -> dict | None:
        """The oldest question of this agent, as the phone gets it. Her own come before those of her helpers: of a helper's nobody knows
        whether it was answered at the computer, and one that is over must not stand before one that waits."""
        if process is None:
            return None
        with self.guard:
            found = [q for q in self.waiting.values() if belongs(q, process) and not q.answered]
        return min(found, key=lambda q: not q.hers).told if found else None   # of equal ones min takes the first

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
    parent = os.getppid()

    def alone():   # an agent that was killed ends nobody, and its hook would hang here for half a day
        while os.getppid() == parent:
            time.sleep(ALONE_S)
        os._exit(0)
    threading.Thread(target=alone, daemon=True).start()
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
