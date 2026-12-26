"""By which key a message goes to a Claude Code: her own one for "send now", which answers no question, or Enter.

Hers is known for the versions with which it was tried in every one of her questions (`talk.SENDS`). She updates herself every few days.
So with another version it is tried once, on a message, while she rests, and her own record says whether it did its work. That shows that
the key sends, and not that it does nothing in a question: a message in the middle of her work goes only to a version of the
list, or to one that has stood a trial on this computer (trial.py), for which the owner asks."""

from __future__ import annotations

import contextlib
import fcntl
import json
import os
from pathlib import Path

from . import talk, trial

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

    def of(self, process: str) -> str | None:
        """None: her note cannot be read in this moment. She writes it in place, and that is no reason for Enter."""
        try:
            return self.of_version(talk.note(process).get("version"))
        except talk.NoTalk:
            return None

    def of_version(self, version: object) -> str:
        if not isinstance(version, str) or not version or talk.own_keys():
            return ENTER
        if version in talk.SENDS:
            return TRIED
        its = self._known().get(version)
        if isinstance(its, dict) and its.get("trial") in (trial.HOLDS, trial.FAILS):   # it was tried in her questions, on this computer
            return TRIED if its["trial"] == trial.HOLDS else ENTER
        if isinstance(its, dict) and its.get("sends") is True:
            return LEARNED
        at = its.get("at_ms") if isinstance(its, dict) else None
        return ENTER if type(at) is int and 0 <= self.clock() - at < NO_MS else NEW

    def why_not_now(self, process: str) -> str | None:
        """Why no message goes to her in the middle of her work, when that lies in her version. None: it does not, or her note cannot be read
        in this moment, which says nothing about a version."""
        if talk.own_keys():
            return "own_keys"
        try:
            version = talk.note(process).get("version")
        except talk.NoTalk:
            return None
        return {TRIED: None, ENTER: "fails"}.get(self.of_version(version), "untried") if isinstance(version, str) and version else None

    def learn(self, process: str, sends: bool) -> None:
        """What cannot be written down is tried anew with the next message."""
        with contextlib.suppress(talk.NoTalk, OSError):
            version = talk.note(process).get("version")
            if isinstance(version, str) and version:
                self._write(version, sends=sends, at_ms=self.clock())

    def tried(self, version: str, result: str) -> None:
        """What a trial has shown, for this version for good. One that has shown nothing leaves everything as it was."""
        if result in (trial.HOLDS, trial.FAILS):
            self._write(version, trial=result, trial_ms=self.clock())

    def _write(self, version: str, **new) -> None:
        fd = os.open(self.lock, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            known = {**self._known(), version: {**(old if isinstance(old := self._known().get(version), dict) else {}), **new}}
            tmp = self.file.with_suffix(".tmp")
            with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as out:
                json.dump(dict(list(known.items())[-KEPT:]), out)
            os.replace(tmp, self.file)
        finally:
            os.close(fd)


def running(home: Path | None = None) -> dict[str, int]:
    """The versions of every Claude Code that runs here, each with one process of it."""
    found = {}
    for note in ((home or Path.home()) / ".claude" / "sessions").glob("*.json"):
        with contextlib.suppress(OSError, ValueError, KeyError, TypeError):
            said = json.loads(note.read_bytes()[:talk.RECORD_MAX])
            os.kill(int(said["pid"]), 0)
            found[str(said["version"])] = int(said["pid"])
    return dict(sorted(found.items()))
