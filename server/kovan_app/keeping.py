"""Messages that wait at this computer until she is free, while the phone may be locked or gone.

There is one way for each: into the book first, then to her, at once when she is free. It is typed by the rules of `say`: at rest,
never into a question or a draft, once. It is bound to the process and to the talk for which it was written. What cannot go comes back
to the phone that gave it, with the reason and without the words: the phone has them. They leave the disk as soon as they are typed,
taken back or come back. What stays is the id and what became of it: an id that a phone has used is never a new one again.

They lie in a file of their own. An older host knows the one of the tasks, and would type them without any of this."""

from __future__ import annotations

import contextlib
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

from . import say, talk
from .files import Files, NoFile
from .happened import her_name
from .kovan import KovanError
from .screen import PaneGone
from .tasks import Begun, Book, Full, last_ms
from .terminal import Ended

GOOD_MS = 2 * 3_600_000    # a sentence of before may mean something else later
BACK_MS = 24 * 3_600_000   # so long it is said that one came back
FOR_ONE, OPEN_MAX = 5, 50  # of one phone for one agent, and of all
PACE_S = 1.5
WAIT_S = 5.0
RESTED_MS = 2_000          # her note can say that she rests before her last words stand in her record
DOUBT_S, SELDOM_S = 600.0, 30.0   # so long an uncertain one is looked for at every look, and then so often
HERE = ("waiting", "typing")
ENDS = {"agent_ended": "ended", "changed": "ended"}
SOURCE = re.compile(r"[A-Za-z0-9_-]{1,64}")   # the name of a talk
# What a phone sends along in the language of its person: when it was written. No host has words of its own for an agent.
WRITTEN = re.compile(r"\[[^\[\]\n]{1,200}\]")


class Keeping:
    def __init__(self, folder: Path, clock, kovan, store, turns: say.Turns, files: Files, said: say.Said):
        self.book, self.clock, self.kovan, self.store, self.turns = Book(folder, clock, "kept", shortens=False), clock, kovan, store, turns
        self.files, self.said, self.wake, self.over = files, said, threading.Event(), threading.Event()
        # In memory: whom somebody gives right now, and for whom a key has gone out. A row on a full disk may say something older.
        self.guard, self.given, self.keyed, self.looked = threading.Condition(), set(), set(), {}
        tasks = files.waited
        files.waited = lambda: tasks() | {(m["phone"], id) for m in self.book.tasks() if m["state"] in HERE for id in m["files"]}

    # What a phone asks

    def put(self, phone: str, id: str, pin: str, process: str, text: str, files: list[str], line: str, seen_ms: int, now: bool,
            always: bool = False, source: str | None = None, old_ms: int = 0) -> dict:
        """Takes it and gives it to her at once if that can be. `seen_ms`: the time of her last word that the person has seen. `always`: the
        line is typed in any case. `old_ms`: so long ago the person has written it; its two hours count from there. `source`: the talk that
        the person had before them, as the page of it is named: in another one it is not typed. No error says that the words are nowhere:
        another try of the same message can be under way. For that a phone asks `drop`."""
        if there := self.known(phone, id, text):
            if there["result"] != "waits" or not now:
                return there
        else:
            self._take(phone, id, pin, process, text, files, line, seen_ms, always, source, old_ms)
        one = mine(self.book.tasks(), phone, id)
        if one and one["state"] == "waiting" and (self._first(one) or self._late(one)):
            with contextlib.suppress(OSError, KovanError):   # it is taken. What this leaves behind, the next look puts right
                self._give(one, now, WAIT_S)
        self.wake.set()
        return self.known(phone, id, text) or {"result": "unknown"}

    def _take(self, phone: str, id: str, pin: str, process: str, text: str, files: list[str], line: str, seen_ms: int,
              always: bool, source: str | None, old_ms: int) -> None:
        self.kovan.reached(pin, process)
        name = next((her_name(row)[:80] for row in self.kovan.panes() if (row["pin_text"], row["process_text"]) == (pin, process)), "")
        its = {"files": files, "line": self.files.line(phone, files) if files else None}
        session = in_talk(process)
        with self.book.open() as data:
            if mine(data["tasks"], phone, id) or f"{phone} {id}" in data.get("past", {}):
                return
            here = [m for m in data["tasks"] if m["state"] in HERE]
            if session is None or len(here) >= OPEN_MAX or sum(whose(m) == (phone, process) for m in here) >= FOR_ONE:
                raise Full
            data["tasks"].append({
                "id": id, "phone": phone, "pin": pin, "process": process, "name": name, "session": session, "text": text, "mark": say.mark(text), "written": line,
                "source": source, "always": always, "seen_ms": seen_ms, "made_ms": max(0, self.clock() - old_ms), "since_ms": self.clock(), "typed_ms": None, "state": "waiting", "why": "working", **its})

    def known(self, phone: str, id: str, text: str, also_said: bool = True) -> dict | None:
        """What became of it, whichever book has it. ValueError: the same id for other words. `also_said` False: in this book alone."""
        with self.book.open(write=False) as data:
            one = mine(data["tasks"], phone, id)
            past = data.get("past", {}).get(f"{phone} {id}")
        its = one or past or (self.said.known(phone, id) if also_said else None)
        if its and its["mark"] not in (None, say.mark(text)):
            raise ValueError("the same id for another message")
        return told(one) if one else {k: its[k] for k in ("result", "why") if its.get(k)} if its else None

    def _late(self, one: dict) -> bool:
        """Its two hours are over. It goes back now, and does not wait for its turn."""
        return one["state"] == "waiting" and self.clock() - one["made_ms"] > GOOD_MS

    def _first(self, one: dict) -> bool:
        """Nothing of this phone for her stands before it, and of none it is uncertain what became of it."""
        return next((m["id"] for m in self.book.tasks() if whose(m) == whose(one) and (
            m["state"] in HERE or m["why"] == "uncertain")), one["id"]) == one["id"]

    def listed(self, phone: str) -> list[dict]:
        """All of this phone, also for an agent who has ended: she has no talk any more in which it could be said. What was typed is named
        for a day, so that no phone has to guess it from a gap."""
        also = "id", "pin", "process", "name"
        with self.book.open(write=False) as data:
            sent = [{"id": key.partition(" ")[2], **{k: one[k] for k in also[1:]}, "result": "sent"} for key, one in data.get("past", {}).items()
                    if key.startswith(f"{phone} ") and one["result"] == "sent" and self.clock() - one["at_ms"] <= BACK_MS]
            return sent + [told(m, *also) for m in data["tasks"] if m["phone"] == phone]

    def drop(self, phone: str, id: str) -> str:
        """Takes one back that waits, or takes away the word that it came back. Begun: she has it, or may have it this moment. "dropped": it
        is never typed, also when it is not here, since it may be on its way still. "unknown": it is off the list and nobody types it again,
        but whether she has read it nobody knows."""
        one = mine(self.book.tasks(), phone, id)
        if one and one["why"] == "uncertain":
            self._came(one, at_once=True)   # her record may have it by now: then it was sent
        with self.book.open() as data:
            one, past = mine(data["tasks"], phone, id), data.get("past", {}).get(f"{phone} {id}")
            if one and one["state"] == "typing" or not one and (past["result"] == "sent" if past else self.said.known(phone, id)):
                raise Begun
            data["tasks"] = [m for m in data["tasks"] if m is not one]
            remember(data, phone, id, one, self.clock(), "back", one["why"] if one and one["state"] == "back" else "dropped")
            return "unknown" if data["past"][f"{phone} {id}"]["why"] == "uncertain" else "dropped"

    def shown(self, items: list[dict]) -> None:
        """Takes the line that says when a message was written out of its words, and gives the time in its place."""
        with self.book.open(write=False) as data:
            typed = {(key.partition(" ")[2], one["whole"]): one for key, one in data.get("past", {}).items() if one.get("written")}
        for item in items:
            one = typed.get((item["said"], say.mark(item["text"]))) if "said" in item else None
            if one and item["text"].startswith(one["written"]):
                item["text"], item["written_ms"] = item["text"][len(one["written"]):].lstrip(), one["made_ms"]

    # What the host does meanwhile

    def start(self) -> None:
        with self.book.open() as data:
            for one in data["tasks"]:
                if one["state"] == "typing":   # the host stopped behind the word on the disk: perhaps she has it
                    one.update(state="back", why="uncertain", text="", since_ms=self.clock())
        threading.Thread(target=self._run, name="kovan-app-keeping", daemon=True).start()

    def close(self) -> None:
        self.over.set()
        self.wake.set()

    def _run(self) -> None:
        said = None
        while not self.over.is_set():
            try:
                busy, said = self.look(), None
            except Exception as error:   # noqa: BLE001 - one strange message must not hold up the others
                if said != (said := f"{type(error).__name__}: {error}"):
                    print(f"kovan-app: kept messages: {said}", file=sys.stderr, flush=True)
                busy = True
            self.wake.wait(PACE_S if busy else 30)
            self.wake.clear()

    def look(self) -> bool:
        """The oldest one of each phone for each agent, and no other before it is certain what became of that one. One whose time is over
        goes back from any place. False: there is nothing to look for."""
        held, open_ones = set(), False
        for one in self.book.tasks():
            if self.over.is_set():
                break
            if one["state"] == "back":
                if self.clock() - one["since_ms"] > BACK_MS:
                    self._gone(one, "back", one["why"])
                elif one["why"] == "uncertain" and not self._came(one):
                    held.add(whose(one))
                    open_ones = True
                continue
            open_ones = True
            if whose(one) not in held or self._late(one):
                held.add(whose(one))
                self._give(one)
        return open_ones

    def _change(self, one: dict, was: tuple[str, ...], **new) -> bool:
        return self.book.change(one["id"], was, one["phone"], **new)

    def _back(self, one: dict, why: str, was: tuple[str, ...] = ("waiting",)) -> None:
        self._change(one, was, state="back", why=why, text="")

    def _gone(self, one: dict, result: str | None = None, why: str | None = None, **more) -> None:
        with self.book.open() as data:
            data["tasks"] = [m for m in data["tasks"] if (m["phone"], m["id"]) != (one["phone"], one["id"])]
            if result:
                remember(data, one["phone"], one["id"], one, self.clock(), result, why, **more)

    def _is_hers(self, process: str, source: str) -> bool | None:
        """Whether this is the talk in which she is. It gets a second name with its first word. None: nobody can say now."""
        try:
            path, session = talk.record(process)
            return source in (talk.empty(session), talk.page(path, session)["source"])
        except (talk.NoTalk, talk.Changed, OSError, ValueError):
            return None

    def _items(self, process: str) -> list[dict] | None:
        """The end of her talk. None: it cannot be read now, and that says nothing about what stands in it."""
        try:
            return talk.page(*talk.record(process))["items"]
        except (talk.NoTalk, talk.Changed, OSError, ValueError):
            return None

    def _came(self, one: dict, at_once: bool = False) -> bool:
        """An uncertain one that stands in her record after all, behind a slow hook for example."""
        now, key = time.monotonic(), (one["phone"], one["id"])
        first, last = self.looked.setdefault(key, (now, 0.0))
        if not at_once and now - first > DOUBT_S and now - last < SELDOM_S:
            return False
        self.looked[key] = first, now
        if not any(i["who"] == "me" and i["at_ms"] >= (one["typed_ms"] or 0) - 2_000 and say.mark(i.get("text", "")) == one.get("whole")
                   for i in self._items(one["process"]) or []):
            return False
        self.said.sent(one["phone"], one["id"])
        self._gone(one, "sent", whole=one["whole"], written=one["said_when"])
        self.looked.pop(key, None)
        return True

    def words(self, one: dict) -> tuple[str, str | None]:
        """What is typed, and the line before it. She may have asked something that the person has not seen: then an old "yes" must not be
        the answer. So she is told when it was written, as soon as she has said anything behind what stood before the person's eyes, and
        also when her record cannot be read."""
        items = self._items(one["process"])
        since = one["always"] or items is None or any(i["who"] == "agent" and i.get("text") and i["at_ms"] > one["seen_ms"] for i in items)
        line = one["written"] if since else None
        return "\n".join(part for part in (line, one["line"], one["text"]) if part), line

    def _give(self, one: dict, now: bool = False, wait_s: float = 0) -> None:
        """One at a time for each message: the look and the call of a phone can come in the same moment. The call waits for the look, else
        a "now" would fall away without a word; the look comes again by itself."""
        key = one["phone"], one["id"]
        with self.guard:
            if not self.guard.wait_for(lambda: key not in self.given, wait_s):
                return
            self.given.add(key)
        try:
            if one := mine(self.book.tasks(), *key):   # as it stands now
                self._try(one, now)
        finally:
            with self.guard:
                self.given.discard(key)
                self.guard.notify_all()

    def _try(self, one: dict, now: bool) -> None:
        id, phone, key, waiting = one["id"], one["phone"], (one["phone"], one["id"]), ("waiting",)
        if one["state"] not in HERE:
            return
        if one["state"] == "typing":   # the disk was full when that ended. Whether a key went out, we know ourselves
            if key in self.keyed:
                self._back(one, "uncertain", HERE)
                self.keyed.discard(key)
            else:
                self._change(one, ("typing",), state="waiting")
            return
        if self.store.phone(phone) is None:   # a lost phone says nothing any more
            return self._gone(one)
        if self.clock() - one["made_ms"] > GOOD_MS:
            return self._back(one, "late")
        try:
            self.kovan.reached(one["pin"], one["process"])
        except Ended as end:
            return self._back(one, ENDS.get(end.why, "refused"))
        if in_talk(one["process"]) not in (None, one["session"]):
            return self._back(one, "cleared")
        hers = True
        if one["source"]:   # it can have been long on its way, and then the talk of its coming is not the one that it was written for
            hers = self._is_hers(one["process"], one["source"])
            if hers is False:
                return self._back(one, "cleared")
            if hers:   # from now on the name of the session tells it
                self._change(one, waiting, source=None)
        if hers is None or not now and not self._rested(one["process"]):
            return
        whole, line = self.words(one)
        if line and one["text"].startswith("/"):   # a command can bear no line, and it was meant for what stood there then
            return self._back(one, "spoken")

        def begin():
            if one["files"]:
                self.files.here(phone, one["files"])
            if self.store.phone(phone) is None or in_talk(one["process"]) != one["session"] or self.words(one)[0] != whole \
                    or not self._change(one, waiting, state="typing", why=None, typed_ms=self.clock(), whole=say.mark(whole), said_when=line):
                raise say.NotReady("working")
            if not self.said.begin(phone, id, whole, one["process"]):   # she has it, or may have it, by another call: never a key behind that
                raise Known
            self.keyed.add(key)
        try:
            with self.files.held_for(phone, one["files"]) if one["files"] else contextlib.nullcontext(), self.turns.of(one["pin"], key):
                if self.kovan.speaker(one["pin"], one["process"]).say(whole, begin, now):
                    self.said.sent(phone, id)
                    self._gone(one, "sent", whole=say.mark(whole), written=line)
                else:
                    self._back(one, "uncertain", HERE)
        except Known:
            known = self.said.known(phone, id)
            if known and known["result"] == "sent":
                self._gone(one, "sent")
            else:
                self._back(one, "uncertain", HERE)
        except NoFile:
            self._back(one, "no_file")
        except (say.NotReady, say.Busy) as not_ready:
            self._change(one, HERE, state="waiting", why=str(not_ready) or "working")
        except (Ended, say.Closed, KovanError, PaneGone, OSError, subprocess.SubprocessError, RuntimeError) as error:
            if key in self.keyed:
                self._back(one, "uncertain", HERE)
            elif isinstance(error, Ended):
                self._back(one, ENDS.get(error.why, "refused"), HERE)
            else:   # nothing was typed. The next look tries again, until it is late
                self._change(one, ("typing",), state="waiting", why="unknown")
        self.keyed.discard(key)   # not reached when the disk is full: then the next look puts it right

    def _rested(self, process: str) -> bool:
        with contextlib.suppress(talk.NoTalk):
            note = talk.note(process)
            return note.get("status") in say.READY and self.clock() - last_ms(note) >= RESTED_MS
        return False


class Known(Exception):
    """This very message has been typed, or may have been."""


def in_talk(process: str) -> str | None:
    try:
        return talk.note(process)["sessionId"]
    except talk.NoTalk:
        return None


def whose(one: dict) -> tuple[str, str]:
    return one["phone"], one["process"]


def mine(all: list[dict], phone: str, id: str) -> dict | None:
    return next((m for m in all if (m["phone"], m["id"]) == (phone, id)), None)


def remember(data: dict, phone: str, id: str, one: dict | None, now: int, result: str, why: str | None, **more) -> None:
    """What became of it, without its words. The first word on it stays. `one`: None when it has never been here."""
    past = data.setdefault("past", {})
    past.setdefault(f"{phone} {id}", {**{k: one[k] if one else None for k in ("pin", "process", "name", "mark", "made_ms")},
                                      "result": result, "why": why, "at_ms": now, **more})
    for old in [key for key in past if key.startswith(f"{phone} ")][:-say.KEPT]:
        del past[old]


def told(one: dict, *also: str) -> dict:
    """For the phone that gave it, and without the words."""
    its = {k: one[k] for k in also}
    if one["state"] == "back":
        return {**its, "result": "back", "why": one["why"]}
    return {**its, "result": "waits", "why": one["why"] or "working", "until_ms": one["made_ms"] + GOOD_MS}


def forget_phone(folder: Path, clock, phone: str) -> None:
    """A phone that was taken off the list leaves nothing behind."""
    with Book(folder, clock, "kept", shortens=False).open() as data:
        data["tasks"] = [m for m in data["tasks"] if m["phone"] != phone]
        data["past"] = {key: one for key, one in data.get("past", {}).items() if not key.startswith(f"{phone} ")}
