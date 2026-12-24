"""By which key a message goes to a Claude Code: her own one for "send now", which answers no question, or Enter.

Hers is known for the versions with which it was tried in every one of her questions (`talk.SENDS`). She updates herself every few days.
So with another version it is tried once, on a message, while she rests, and her own record says whether it did its work. That shows that
the key sends, and not that it does nothing in a question: a message in the middle of her work goes only to a version of the list."""

from __future__ import annotations

import contextlib
import fcntl
import json
import os
from pathlib import Path

from . import talk

TRIED, LEARNED, NEW, ENTER = "tried", "learned", "new", "enter"
KEPT = 50
NO_MS = 24 * 3_600_000   # so long a "does not" holds: a slow hook or a busy computer can look like one


class Keys:
    def __init__(self, folder: Path, clock):
        self.file, self.lock, self.clock = folder / "keys.json", folder / "keys.lock", clock

    def _known(self) -> dict:
        try:
            known = json.loads(self.file.read_text())
            return known if isinstance(known, dict) else {}
        except (OSError, ValueError):
            return {}

    def of(self, process: str) -> str:
        try:
            return self.of_version(talk.note(process).get("version"))
        except talk.NoTalk:
            return ENTER

    def of_version(self, version: object) -> str:
        if not isinstance(version, str) or not version or talk.own_keys():
            return ENTER
        if version in talk.SENDS:
            return TRIED
        its = self._known().get(version)
        if isinstance(its, dict) and its.get("sends") is True:
            return LEARNED
        at = its.get("at_ms") if isinstance(its, dict) else None
        return ENTER if type(at) is int and 0 <= self.clock() - at < NO_MS else NEW

    def learn(self, process: str, sends: bool) -> None:
        """What cannot be written down is tried anew with the next message."""
        with contextlib.suppress(talk.NoTalk, OSError):
            version = talk.note(process).get("version")
            if not isinstance(version, str) or not version:
                return
            fd = os.open(self.lock, os.O_RDWR | os.O_CREAT, 0o600)
            try:
                fcntl.flock(fd, fcntl.LOCK_EX)
                known = {**self._known(), version: {"sends": sends, "at_ms": self.clock()}}
                tmp = self.file.with_suffix(".tmp")
                with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as out:
                    json.dump(dict(list(known.items())[-KEPT:]), out)
                os.replace(tmp, self.file)
            finally:
                os.close(fd)


def running(home: Path | None = None) -> list[str]:
    """The versions of every Claude Code that runs here."""
    found = set()
    for note in ((home or Path.home()) / ".claude" / "sessions").glob("*.json"):
        with contextlib.suppress(OSError, ValueError, KeyError, TypeError):
            said = json.loads(note.read_bytes()[:talk.RECORD_MAX])
            os.kill(int(said["pid"]), 0)
            found.add(str(said["version"]))
    return sorted(found)
