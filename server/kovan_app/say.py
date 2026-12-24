"""One message for an agent, typed as a person would type it, or not at all.

It is typed only when Claude Code herself says that she waits (`status` beside her session), when KOVAN sees no question, and
when the field in which a person writes is empty on the screen. Then the text is pasted, the screen is read again, and only
when exactly this text stands in the field comes Enter. Somebody at the computer who types in between makes the two differ.

The id of a message is on the disk before its first key. The same id again gives what is known and types nothing."""

from __future__ import annotations

import contextlib
import fcntl
import hashlib
import json
import os
import re
import select
import threading
import time
from pathlib import Path

from .screen import PaneGone
from .talk import NoTalk
from .terminal import View

TEXT_MAX = 16_384       # bytes
KEPT = 500              # messages whose ids are remembered, for each phone
SEEN_S, SENT_S = 3.0, 3.0
STOPPED_S = 4.0
ENDED_S = 5.0
TURN_S = 5.0            # the wait for the message before this one
READY = {"idle", "shell"}   # "shell": she waits, and a program that she started runs on
NOT_WRITING = re.compile(r"[\x00-\x08\x0b-\x1f\x7f-\x9f\u202a-\u202e\u2066-\u2069\ud800-\udfff]")
SGR = re.compile(r"\x1b\[([0-9;:]*)m")
RULE = re.compile(r"─{8,}")
# What the view asks its terminal, and what a terminal answers.
ASKED = re.compile(rb"\x1b\[5n|\x1b\[\?(?:2004|1007)\$p")
ANSWER = {b"\x1b[5n": b"\x1b[0n", b"\x1b[?2004$p": b"\x1b[?2004;2$y", b"\x1b[?1007$p": b"\x1b[?1007;2$y"}


class NotReady(Exception):
    """Nothing was typed. The word says why."""


class BadText(Exception):
    pass


class Busy(Exception):
    """This very message is on its way. Whoever asks again with the same id learns what became of it: "nothing was typed"
    would be wrong."""


def checked(text: object) -> str:
    if not isinstance(text, str):
        raise BadText
    text = text.replace("\r\n", "\n")
    if NOT_WRITING.search(text):
        raise BadText
    text = text.strip()
    if not text or len(text.encode()) > TEXT_MAX:
        raise BadText
    return text


def mark(text: str) -> str:
    """The same for a message on the phone, on the screen and in the record: only the blanks may differ."""
    return hashlib.sha256("".join(text.split()).encode()).hexdigest()


class Said:
    """What phones have said: {phone: {id: {result, mark, process, at_ms}}}. No words are kept."""

    def __init__(self, folder: Path, clock, name: str = "said"):
        self.file, self.lock, self.clock = folder / f"{name}.json", folder / f"{name}.lock", clock

    @contextlib.contextmanager
    def _open(self):
        fd = os.open(self.lock, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            try:
                data = json.loads(self.file.read_text())
            except FileNotFoundError:
                data = {}
            yield data
        finally:
            os.close(fd)

    def _write(self, data: dict) -> None:
        tmp = self.file.with_suffix(".tmp")
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as file:
            json.dump(data, file)
            file.flush()
            os.fsync(fd)
        os.replace(tmp, self.file)

    def known(self, phone: str, id: str) -> dict | None:
        with self._open() as data:
            return data.get(phone, {}).get(id)

    def begin(self, phone: str, id: str, text: str, process: str) -> bool:
        """False: this id is there already."""
        with self._open() as data:
            mine = data.setdefault(phone, {})
            if id in mine:
                return False
            mine[id] = {"result": "unknown", "mark": mark(text), "process": process, "at_ms": self.clock()}
            for old in sorted(mine, key=lambda i: mine[i]["at_ms"])[:-KEPT]:
                del mine[old]
            self._write(data)
            return True

    def sent(self, phone: str, id: str) -> None:
        with self._open() as data:
            if id in data.get(phone, {}):
                data[phone][id]["result"] = "sent"
                self._write(data)

    def undo(self, phone: str, id: str) -> None:
        """Nothing was given under this id after all, and that is certain."""
        with self._open() as data:
            if data.get(phone, {}).pop(id, None):
                self._write(data)

    def forget(self, phone: str) -> None:
        """A phone that was taken off the list leaves nothing behind."""
        with self._open() as data:
            if data.pop(phone, None) is not None:
                self._write(data)

    def of(self, process: str) -> list[tuple[str, str, int]]:
        """(id, mark, time) of all that was said to this agent, oldest first."""
        with self._open() as data:
            found = [(id, one["mark"], one["at_ms"]) for mine in data.values() for id, one in mine.items()
                     if one["process"] == process]
        return sorted(found, key=lambda one: one[2])


def field(rows: list[str]) -> tuple[int, str] | None:
    """The field in which a person writes to Claude Code, from the rows of the screen with their colours: the number of its
    first row, and what is written there. A proposal of hers is faint and is nothing that somebody wrote. None: there is no
    such field, for example because a question stands in its place."""
    edges = [n for n, row in enumerate(rows) if RULE.match(SGR.sub("", row))]
    if len(edges) < 2 or edges[-1] - edges[-2] < 2:
        return None
    first, last = edges[-2] + 1, edges[-1]
    if not SGR.sub("", rows[first]).startswith("❯"):
        return None
    faint, written = False, []
    for n in range(first, last):
        text, at = "", 0
        for code in [*SGR.finditer(rows[n]), None]:
            part = rows[n][at:code.start() if code else None]
            text += " " * len(part) if faint else part
            if code:
                at, faint = code.end(), faint_after(code.group(1), faint)
        written.append(text[1:] if n == first else text)
    return first, "\n".join(row.replace("\xa0", " ").strip() for row in written).strip()


def faint_after(code: str, faint: bool) -> bool:
    numbers = code.split(";")
    while numbers:
        number = numbers.pop(0)
        if number in ("38", "48", "58"):   # a colour, whose own numbers follow
            del numbers[:4 if numbers[:1] == ["2"] else 2]
        elif number in ("", "0", "22"):
            faint = False
        elif number == "2":
            faint = True
    return faint


def named(items: list[dict], said: list[tuple[str, str, int]]) -> None:
    """Gives the words of a person in the talk the id under which a phone said them: the last one before it."""
    for item in items:
        if item["who"] == "me" and "text" in item:
            words = mark(item["text"])
            ids = [id for id, one, at in said if one == words and at - 2_000 <= item["at_ms"] <= at + 3_600_000]
            if ids:
                item["said"] = ids[-1]


def stands(text: str, written: str) -> bool:
    """Whether the field holds this text and nothing else. A long one shows only a part, or a word for all of it."""
    want, have = "".join(text.split()), "".join(written.split())
    return have == want or re.fullmatch(r"\[Pastedtext#\d+(?:\+\d+lines)?\]", have) is not None \
        or (len(have) >= 200 and want.endswith(have))


class Speaker:
    """Types one message into one agent. `open` gives the command and the size of KOVAN's own view, `same` raises when the
    agent has ended, `state` gives (KOVAN's word for the pane, her own status), `screen` (rows, cursor, whether somebody
    scrolls there), `turn` the name of the turn in which she works, or None, and `arrived` whether something else than her
    empty field shows that she took a text."""

    def __init__(self, open, same, state, screen, turn=lambda: None, arrived=lambda text, since_ms: False):
        self.open, self.same, self.state, self.screen, self.turn, self.arrived = open, same, state, screen, turn, arrived
        self.asked = b""

    def ready(self) -> None:
        state, status = self.state()
        rows, cursor, scrolled = self.screen()
        found = field(rows)
        if state == "blocked" or status == "waiting":
            raise NotReady("question")
        if scrolled:
            raise NotReady("scrolled")
        if state == "working" or status == "busy":
            raise NotReady("working")
        if status not in READY or found is None:
            raise NotReady("unknown")
        if found[1] or cursor != (2, found[0]):
            raise NotReady("draft")

    def say(self, text: str, begin) -> bool:
        """`begin` is called once, right before the first key. True: she took it. False: nobody knows."""
        self.ready()
        command, columns, rows = self.open()
        view = View(command, columns, rows)
        try:
            self.pump(view, 5, lambda drawn: drawn > 0)
            self.same()
            self.ready()
            begin()
            # "!" at the first place would make a command for the shell of it.
            keys = b"\x1b[200~" + (" " + text if text.startswith("!") else text).encode() + b"\x1b[201~"
            self.pump(view, 5, keys=keys)
            if not self.wait(view, SEEN_S, lambda found: found is not None and stands(text, found[1])):
                return False
            since_ms = int(time.time() * 1000)
            self.pump(view, 1, keys=b"\r")
            try:
                took = self.wait(view, SENT_S, lambda found: found is not None and not found[1])
                view.leave()
            except (Closed, PaneGone):
                if self.arrived(text, since_ms):
                    return True
                raise
            return took or self.arrived(text, since_ms)
        finally:
            view.close()

    def works(self, turn: str) -> None:
        """Only the turn that the person saw. In a question Esc would say no, and beside a turn it would open a menu."""
        state, status = self.state()
        if state == "blocked" or status == "waiting":
            raise NotReady("question")
        if self.screen()[2]:
            raise NotReady("scrolled")
        if status is None:
            raise NotReady("unknown")
        try:
            now = self.turn()
        except NoTalk:
            raise NotReady("unknown") from None
        if now != turn:
            raise NotReady("over")

    def stop(self, turn: str, begin) -> bool:
        """One Esc, as a person at the computer would press it. True: that turn is over. False: nobody knows."""
        self.works(turn)
        command, columns, rows = self.open()
        view = View(command, columns, rows)
        try:
            self.pump(view, 5, lambda drawn: drawn > 0)
            self.same()
            self.works(turn)
            begin()
            self.pump(view, 1, keys=b"\x1b")
            end = time.monotonic() + STOPPED_S
            over = False
            while time.monotonic() < end and not over:
                self.pump(view, 0.05, lambda drawn: False)
                with contextlib.suppress(NoTalk):   # a note that cannot be read says nothing about her
                    over = self.turn() != turn
            view.leave()
            return over
        finally:
            view.close()

    def ends(self, seen: str, moment) -> None:
        """Only while she does what the person saw: `moment` names that, also a question, or words that nobody has read yet.
        Her end would take along what somebody has begun to write."""
        rows, _, scrolled = self.screen()
        found = field(rows)
        state, status = self.state()
        asked = state == "blocked" or status == "waiting"
        if scrolled:
            raise NotReady("scrolled")
        if status is None or (found is None and not asked):
            raise NotReady("unknown")
        if found is not None and found[1]:
            raise NotReady("draft")
        if moment() != seen:
            raise NotReady("over")

    def end(self, seen: str, moment, begin, ask, lives) -> bool:
        """She is asked to end, and no key is typed: `ask` sends the signal to that very process, `lives` looks for it. KOVAN's
        view stands open meanwhile, so whoever may not type there may not end her either. False: she still runs."""
        self.ends(seen, moment)
        command, columns, rows = self.open()
        view = View(command, columns, rows)
        try:
            self.pump(view, 5, lambda drawn: drawn > 0)
            self.same()
            self.ends(seen, moment)
            begin()
            ask()
            end = time.monotonic() + ENDED_S
            while lives() and time.monotonic() < end:
                time.sleep(0.02)
            return not lives()
        finally:
            view.close()

    def wait(self, view: View, seconds: float, holds) -> bool:
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            self.pump(view, 0.05, lambda drawn: False)
            if holds(field(self.screen()[0])):
                return True
        return False

    def pump(self, view: View, seconds: float, until=None, keys: bytes = b"") -> None:
        """Answers what the view asks, and hands it the keys. Ends when they are gone, or when `until` holds."""
        end, drawn = time.monotonic() + seconds, 0
        while time.monotonic() < end and not (until(drawn) if until else not keys):
            readable, writable, _ = select.select([view.master], [view.master] if keys else [], [], 0.02)
            if readable:
                data = view.read()
                if data is None:
                    raise Closed(view.last_words(), drawn > 0)
                drawn += len(data)
                self.asked += data
                while found := ASKED.search(self.asked):
                    os.write(view.master, ANSWER[found[0]])
                    self.asked = self.asked[found.end():]
                self.asked = self.asked[-16:]
            if writable:
                with contextlib.suppress(BlockingIOError):
                    keys = keys[os.write(view.master, keys[:1024]):]
        if keys:
            raise Closed("the view takes no keys", True)


class Closed(Exception):
    """The view ended by itself: (its last words, whether it had drawn)."""


class Turns:
    """One message at a time for each pane."""

    def __init__(self):
        self.guard, self.locks, self.under_way = threading.Lock(), {}, []

    @contextlib.contextmanager
    def of(self, pin: str, message: tuple[str, str]):
        with self.guard:
            lock = self.locks.setdefault(pin, threading.Lock())
            again = message in self.under_way
            self.under_way.append(message)
        try:
            if not lock.acquire(timeout=TURN_S):
                raise Busy if again else NotReady("unknown")
            try:
                yield
            finally:
                lock.release()
        finally:
            with self.guard:
                self.under_way.remove(message)
