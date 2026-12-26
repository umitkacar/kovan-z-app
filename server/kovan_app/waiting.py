"""Who waits for a person, and since when. One place says it for everything that wakes a phone, so that no two of them ever disagree."""

from __future__ import annotations

import contextlib
import os
import threading
import time

from . import talk
from .ask import in_its_line


class Waiting:
    """`waited`: so many seconds nobody has answered before a phone is woken for it."""

    def __init__(self, kovan, desk, waited):
        self.kovan, self.desk, self.waited = kovan, desk, waited
        self.lock = threading.Lock()
        self.since: dict[str, float] = {}   # by a name of the moment: another question of the same agent is another one
        self.ends: dict[str, tuple] = {}    # what the end of a record said, as long as the file is the same

    def look(self) -> dict[str, dict]:
        """Everybody who waits for a person: with a question that her hook has brought, at something in her terminal, or since her
        last turn ended in an error."""
        with self.lock:
            there, now = self._read(), time.monotonic()
            self.since = {name: self.since.get(name, now) for name in there}
            return there

    def long(self, name: str) -> bool:
        """Whether nobody has answered for so long that a phone may be woken. Whoever does not wait has not waited long."""
        since = self.since.get(name)
        return since is not None and time.monotonic() - since >= self.waited()

    def forget(self) -> None:
        """Nobody wants to hear of it any more. Whoever switches it on later is not woken at once for what stands on the screen."""
        with self.lock:
            self.since = {}

    def _read(self) -> dict[str, dict]:
        found = {}
        rows = list(self.kovan.panes())
        for gone in self.ends.keys() - {row["process_text"] for row in rows}:
            del self.ends[gone]
        for row in rows:
            process = row["process_text"]
            if not process:
                continue
            question, status, since, failed = self.desk.of(process), None, None, False
            with contextlib.suppress(talk.NoTalk):
                note = talk.note(process)
                status, since = note.get("status"), note.get("statusUpdatedAt")
                failed = self.failed(process, note)
            if question is None and not failed and status != "waiting" and not (status is None and row.get("state") == "blocked"):
                continue
            about = {"kind": "question" if question else "stopped" if failed else "waiting", "agent": in_its_line(str(row.get("session", "")))[:80],
                     "pin": row["pin_text"], "process": process}
            if question:
                about["question"] = question
            found[question["hash"] if question else process if failed else f"{process} {since}"] = about
        return found

    def failed(self, process: str, note: dict) -> bool:
        """Whether her last turn ended in an error that nobody has done anything about."""
        if note.get("status") != "idle":
            return False
        known = self.ends.get(process)
        try:
            path = known[0] if known and known[1] == note["sessionId"] else talk.record(process)[0]
            if path is None:
                return False
            its = os.stat(path)
            mark = (its.st_ino, its.st_size, its.st_mtime_ns)
            if not known or known[0] != path or known[2] != mark:
                error = talk.failed(path)
                known = self.ends[process] = (path, note["sessionId"], mark, error and (error[0], error[1] or its.st_mtime_ns // 1_000_000))
        except (OSError, talk.NoTalk):
            self.ends.pop(process, None)
            return False
        return known[3] is not None
