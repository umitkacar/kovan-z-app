"""What the agents did while nobody looked.

Claude Code keeps a note of herself, ~/.claude/sessions/<pid>.json: her status, and since when she has it. The host looks at
these notes every five seconds and keeps what has changed in a short book of its own: names, states and times. Never a word of
a talk, a question, a command, a task, a title or a path. KOVAN is asked only when something has changed: for the names, and
whether a new agent stands in a pane of this server. What runs elsewhere is nobody's business here.

A phone keeps a PLACE in this book and not a time. A clock that is set back neither hides a change nor brings an old one
again. The mark is the phone's own, so no reading moves that of another one."""

from __future__ import annotations

import contextlib
import os
import re
import secrets
import sqlite3
import sys
import threading
import time
from pathlib import Path

from . import ask, talk
from .ask import in_its_line
from .kovan import KovanError, lives
from .screen import PaneGone

LOOK_S = 5.0
GAP_S = 30.0          # so long without a look: this host did not run, or it was held up
SHORT_MS = 1_000      # somebody wrote to her and she still rests: so long until that is a turn that is over already
SETTLED_MS = 5_000    # "shell" is a rest with a program of hers behind it, and the end of a turn when it lasts
AGAIN_S = 15.0        # KOVAN did not answer: when to ask it again about somebody new
WAIT_S = 5.0          # for another host that writes in the book now
NEW_MAX = 5           # looks for the pane of somebody new, then she is not in this server
DAY_MS = 86_400_000
KEPT_MS, KEPT = 7 * DAY_MS, 5_000
ROWS_MAX = 100
NAME_MAX = 120
CURSOR = re.compile(r"([0-9a-f]{16})-([0-9a-f]{1,12})")
NAMES = ("pin", "session", "pane", "name")
RESTS = {"idle", "shell"}
TABLES = """
CREATE TABLE book (id TEXT NOT NULL, begun_ms INTEGER NOT NULL);
CREATE TABLE agents (process TEXT PRIMARY KEY, status TEXT, at_ms INTEGER, prompted_ms INTEGER, pin TEXT, session TEXT, pane TEXT, name TEXT);
CREATE TABLE changes (place INTEGER PRIMARY KEY AUTOINCREMENT, seen_ms INTEGER, what TEXT, at_ms INTEGER, process TEXT,
                      pin TEXT, session TEXT, pane TEXT, name TEXT);
"""


def notes(home: Path | None = None) -> dict[str, tuple[str | None, int, int, int]]:
    """process: (status, since when, when somebody wrote to her last, when she began), for every Claude Code of this person that runs now. She is there only
    while the number AND the start of the process are those of her note: a number can belong to another program by now."""
    found = {}
    for file in (home or Path.home()).joinpath(".claude", "sessions").glob("*.json"):
        if not file.stem.isdigit() or not (first := ask.family(int(file.stem))[:2]):
            continue
        process, *starter = (f"{pid}.{started}" for pid, started in first)
        if not lives(process):
            continue
        with contextlib.suppress(talk.NoTalk):
            said = talk.note(process, home)
            process = seen_as(process, starter, said, home)
            status = said.get("status")
            found[process] = (status if isinstance(status, str) else None,
                              *(at if type(at := said.get(key)) is int else 0 for key in ("statusUpdatedAt", "promptedAt", "startedAt")))
    return found


def seen_as(process: str, starter: list[str], said: dict, home: Path | None) -> str:
    """The number under which KOVAN and the phone know her: that of the program that has started her, where it speaks by her note (behind.py)."""
    with contextlib.suppress(talk.NoTalk):
        if starter and talk.note(starter[0], home)["pid"] == said["pid"]:
            return starter[0]
    return process


def broken(error: sqlite3.DatabaseError) -> bool:
    """Whether the book itself is at fault. A full disk, or another host that writes in it now, is no reason to begin anew."""
    return not isinstance(error, sqlite3.OperationalError) or "no such" in str(error)


def her_name(row: dict) -> str:
    """As a phone shows her while she runs. KOVAN's own name for one whom nobody has named is that of her program and her pane, "claude %5":
    then it is the name of her window."""
    name, window = str(row.get("name", "")), str(row.get("window", "")).partition(" ")[2].strip()
    return in_its_line(window if window and (name == row["pane"] or name.endswith(f" {row['pane']}")) else name)


class Happened:
    def __init__(self, folder: Path, clock, kovan):
        self.file, self.clock, self.kovan = folder / "happened.db", clock, kovan
        self.lock, self.over = threading.RLock(), threading.Event()
        self.db: sqlite3.Connection | None = None
        self.place: tuple[int, int] | None = None   # of the file that is open
        self.fresh = False                         # nobody has looked since the book was begun: who is there now is no news
        self.looked: float | None = None           # on the clock that stands still while the computer sleeps, as the agents do
        self.elsewhere: dict[str, int] = {}        # looks in which somebody new stood in no pane of this server
        self.ask_after = -1e9

    # The book

    def _open(self) -> sqlite3.Connection:
        """The book as it lies there. One that is not there or cannot be read is begun anew: it never stops the host."""
        if self.db is not None and self.place != self._where():   # somebody has taken it away, or put another one there
            self._shut()
        if self.db is None:
            try:
                self.db = self._read()
            except sqlite3.DatabaseError as error:
                if not broken(error):
                    raise
                self._forget()
                self.db = self._read()
        return self.db

    def _read(self) -> sqlite3.Connection:
        os.close(os.open(self.file, os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW, 0o600))   # its journal gets the same rights
        db = sqlite3.connect(self.file, timeout=WAIT_S, isolation_level=None, check_same_thread=False)
        db.row_factory = sqlite3.Row
        try:
            if db.execute("SELECT count(*) FROM sqlite_master").fetchone()[0] == 0:
                db.execute("BEGIN IMMEDIATE")
                for table in TABLES.split(";\n"):
                    if table.strip():
                        db.execute(table)
                db.execute("INSERT INTO book VALUES (?, ?)", (secrets.token_hex(8), self.clock()))
                db.execute("COMMIT")
                self.fresh = True
            if db.execute("PRAGMA quick_check").fetchone()[0] != "ok" or len(db.execute("SELECT * FROM book").fetchall()) != 1:
                raise sqlite3.DatabaseError("not a whole book")
        except sqlite3.DatabaseError:
            db.close()
            raise
        self.place = self._where()
        return db

    def _where(self) -> tuple[int, int] | None:
        try:
            info = os.stat(self.file, follow_symlinks=False)
        except FileNotFoundError:
            return None
        return info.st_dev, info.st_ino

    def _shut(self) -> None:
        if self.db is not None:
            self.db.close()
            self.db = None

    def _forget(self) -> None:
        self._shut()
        for name in ("", "-journal"):
            with contextlib.suppress(FileNotFoundError):
                os.unlink(f"{self.file}{name}")

    def _sure(self, act):
        """Does it, and once more with a new book when this one turns out to be broken."""
        with self.lock:
            try:
                try:
                    return act(self._open())
                except sqlite3.DatabaseError as error:
                    if not broken(error):
                        raise
                    self._forget()
                    return act(self._open())
            except sqlite3.DatabaseError as error:
                raise OSError(f"the book of what happened: {error}") from None

    def _rollback(self) -> None:
        if self.db is not None and self.db.in_transaction:
            with contextlib.suppress(sqlite3.Error):
                self.db.execute("ROLLBACK")

    # What a phone asks

    def since(self, after: str | None) -> dict:
        """What the agents did behind this place, one row for each, the latest first. Without a place: the last day."""
        return self._sure(lambda db: self._since(db, after))

    def _since(self, db: sqlite3.Connection, after: str | None) -> dict:
        id, begun = db.execute("SELECT id, begun_ms FROM book").fetchone()
        counted = db.execute("SELECT seq FROM sqlite_sequence WHERE name = 'changes'").fetchone()
        last, now = counted[0] if counted else 0, self.clock()
        oldest = db.execute("SELECT place, seen_ms FROM changes ORDER BY place LIMIT 1").fetchone()
        first = oldest["place"] if oldest else last + 1
        mark = CURSOR.fullmatch(after) if after is not None else None
        place = int(mark[2], 16) if mark and mark[1] == id and int(mark[2], 16) <= last else None
        if place is None:
            day = db.execute("SELECT max(place) FROM changes WHERE seen_ms < ?", (now - DAY_MS,)).fetchone()[0]
            place, since, whole = day if day is not None else first - 1, max(begun, now - DAY_MS), after is None
        else:
            whole = place >= first - 1   # else some of what followed has been taken out by now
            place = max(place, first - 1)
            there = db.execute("SELECT seen_ms FROM changes WHERE place = ?", (place,)).fetchone()
            since = there["seen_ms"] if there else begun if place == 0 else oldest["seen_ms"] if oldest else now
        agents: dict[str, dict] = {}
        for change in db.execute("SELECT * FROM changes WHERE place > ? ORDER BY place", (place,)):
            if change["what"] == "gap":
                whole = False
                continue
            row = agents.pop(change["process"], None) or {
                "process": change["process"], "finished": 0, "finished_ms": None, "asked": 0, "asked_ms": None,
                "began_ms": None, "ended_ms": None}
            row.update({name: change[name] for name in NAMES})
            if change["what"] in ("finished", "asked"):
                row[change["what"]] += 1
            row[f"{change['what']}_ms"] = change["at_ms"]
            agents[change["process"]] = row   # at the end: the latest one so far
        rows = list(reversed(agents.values()))
        return {"since_ms": since, "complete": whole, "cursor": f"{id}-{last:x}", "agents": rows[:ROWS_MAX], "more": len(rows) > ROWS_MAX}

    # What the host does meanwhile

    def start(self) -> None:
        threading.Thread(target=self._run, name="kovan-app-happened", daemon=True).start()

    def close(self) -> None:
        self.over.set()
        with self.lock:
            self._shut()

    def _run(self) -> None:
        said = None
        while not self.over.is_set():
            try:
                self.look()
                said = None
            except Exception as error:   # noqa: BLE001 - a strange note must not end it for all the others
                if said != (said := f"{type(error).__name__}: {error}"):   # once, and not every five seconds
                    print(f"kovan-app: what happened: {said}", file=sys.stderr, flush=True)
            self.over.wait(LOOK_S)

    def look(self) -> None:
        here = notes()
        with self.lock:
            if self.over.is_set():
                return
            book, known = self._sure(lambda db: (db.execute("SELECT id FROM book").fetchone()[0], self._known(db)))
        self.elsewhere = {process: looks for process, looks in self.elsewhere.items() if process in here}
        changed = [p for p in here if p in known and here[p][:3] != tuple(known[p][key] for key in ("status", "at_ms", "prompted_ms"))]
        new = [p for p in here if p not in known and self.elsewhere.get(p, 0) < NEW_MAX and time.monotonic() >= self.ask_after]
        panes = self._panes() if changed or new else {}
        if (changed or new) and not panes:   # no answer, or no pane at all: a new one may be there soon, so nobody counts as elsewhere
            new, panes, self.ask_after = [], {}, time.monotonic() + AGAIN_S
        for process in new:
            if process not in panes:
                self.elsewhere[process] = self.elsewhere.get(process, 0) + 1
        gone = [p for p in known if p not in here and not lives(p)]
        with self.lock:
            if not self.over.is_set():
                self._sure(lambda db: self._write(db, book, here, changed, [p for p in new if p in panes], gone, panes))

    def _panes(self) -> dict[str, dict] | None:
        try:
            return {row["process_text"]: {"pin": row["pin_text"], "pane": row["pane"], "session": str(row.get("session", ""))[:NAME_MAX],
                                          "name": her_name(row)[:NAME_MAX]} for row in self.kovan.panes() if row["process_text"]}
        except (KovanError, PaneGone, OSError):
            return None

    def _known(self, db: sqlite3.Connection) -> dict[str, dict]:
        return {row["process"]: dict(row) for row in db.execute("SELECT * FROM agents")}

    def _write(self, db: sqlite3.Connection, book: str, here: dict, changed: list, new: list, gone: list, panes: dict) -> None:
        if db.execute("SELECT id FROM book").fetchone()[0] != book:
            return   # begun anew since this look began: the next one finds who is there
        now, still = self.clock(), time.monotonic()
        away = still - self.looked > GAP_S if self.looked is not None else \
            not self.fresh and not 0 <= now - os.stat(self.file).st_mtime * 1000 <= GAP_S * 1000

        def add(what: str, at: int = now, process: str | None = None, names: dict | None = None) -> None:
            db.execute("INSERT INTO changes (seen_ms, what, at_ms, process, pin, session, pane, name) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                       (now, what, at, process, *((names or {}).get(name) for name in NAMES)))
        db.execute("BEGIN IMMEDIATE")
        try:
            known = self._known(db)
            if away:
                add("gap")
            for process in gone:
                if process in known:
                    add("ended", now, process, known[process])
                    db.execute("DELETE FROM agents WHERE process = ?", (process,))
            for process in changed:
                status, at, prompted, _ = here[process]
                was = known.get(process)
                if was is None or (status, at, prompted) == (was["status"], was["at_ms"], was["prompted_ms"]):
                    continue   # another host of this folder has written it
                names = panes.get(process) or was
                if status in RESTS:
                    # A turn of some milliseconds leaves her status as it was, and only the time of the text says that it has
                    # been. Right after a text it can also mean that she has not begun yet.
                    over = max(at, prompted)
                    if 0 <= now - over < (SETTLED_MS if status == "shell" else SHORT_MS if prompted > at else 0):
                        continue   # looked at again
                    # From one rest to the other, and nobody has written to her: a program behind her ended. No second end.
                    if prompted != was["prompted_ms"] or {status, was["status"]} != RESTS:
                        add("finished", over, process, names)
                elif status == "waiting" and (status, at) != (was["status"], was["at_ms"]):
                    add("asked", at, process, names)
                db.execute("UPDATE agents SET status = ?, at_ms = ?, prompted_ms = ?, pin = ?, session = ?, pane = ?, name = ? "
                           "WHERE process = ?", (status, at, prompted, *(names[name] for name in NAMES), process))
            for process in new:
                status, at, prompted, began = here[process]
                if process in known:
                    continue
                db.execute("INSERT INTO agents VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                           (process, status, at, prompted, *(panes[process][name] for name in NAMES)))
                if not self.fresh:
                    add("began", began or now, process, panes[process])
                    if status == "waiting":
                        add("asked", at, process, panes[process])
            db.execute("DELETE FROM changes WHERE seen_ms < ? OR place <= (SELECT max(place) FROM changes) - ?", (now - KEPT_MS, KEPT))
            db.execute("COMMIT")
        except BaseException:
            self._rollback()
            raise
        self.fresh, self.looked = False, still
        with contextlib.suppress(FileNotFoundError):
            os.utime(self.file, (now / 1000, now / 1000))   # the last look, for the next start of the host
