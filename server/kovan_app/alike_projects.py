"""Whether an agent works in a project that is open on another computer of the same person as well. The phone finds that out by
comparing short words; the address of a project, which can hold a name or a key, never leaves this computer."""

from __future__ import annotations

import base64
import contextlib
import hashlib
import os
import re
import tempfile
import threading
import time
from pathlib import Path

from .ask import written_out
from .changes import OWN, Reading, Unread, folder_of

PURPOSE = "kovan-app-project-1"
EVERY_S = 30.0          # how old an answer may get
TIME_S = 5.0            # for one folder
SLOW_S, LATER_S = 1.0, 600.0   # one that took git itself longer, and not a busy computer, is asked again after ten minutes
OLD_S = 90.0            # and what was seen of its files so long ago is nothing to go by
ASKED_S = 120.0         # nobody has asked for so long: nobody looks any more
URL = re.compile(r"(?:https?|git|ssh|git\+ssh|ssh\+git)://([^/]+)/(.+)", re.I)
SHORT = re.compile(r"(?:[^/:]*@)?([^/:@]+):(?!:)(.+)")   # git@host:path


def word(address: str) -> str | None:
    """The same for each way to write one address, and nothing that leads back to a user or a key in it. None: no address of a
    computer, as for a folder."""
    if found := URL.fullmatch(address):
        host, path = re.sub(r":\d*$", "", found[1].rpartition("@")[2]), re.split(r"[?#]", found[2])[0]
    elif "://" not in address and (found := SHORT.fullmatch(address)):
        host, path = found[1], found[2]
    else:
        return None
    path = path.lower().strip("/").removesuffix(".git").strip("/")
    if not host or not path or "\\" in address:
        return None
    digest = hashlib.sha256(f"{PURPOSE}\n{host.lower()}/{path}".encode("utf-8", "surrogateescape")).digest()
    return base64.urlsafe_b64encode(digest[:16]).decode().rstrip("=")


def address(reading: Reading, home: Path) -> str | None:
    """Where the project comes from, as git itself reads it: a short name of the owner's (`insteadOf`) stands for the whole one.
    Both questions read settings and start nothing."""
    old = reading.env
    reading.env = {k: v for k, v in old.items() if not k.startswith(("GIT_CONFIG", "GIT_DIR", "GIT_WORK_TREE", "GIT_ATTR"))} | {"HOME": str(home)}
    if own := os.environ.get("XDG_CONFIG_HOME"):
        reading.env["XDG_CONFIG_HOME"] = own
    try:
        names = (reading.word("remote") or "").split("\n")
        name = "origin" if "origin" in names else names[0] if len(names) == 1 else ""
        return reading.word("ls-remote", "--get-url", "--", name) if name else None
    finally:
        reading.env = old


def look(folder: Path, home: Path) -> dict | None:
    """`open`: a file that git knows differs from the last commit. New files are not looked for: that walks through the whole folder."""
    with tempfile.TemporaryDirectory(prefix=OWN) as own:
        reading = Reading(folder, Path(own), time.monotonic() + TIME_S)
        try:
            reading.open()
            same = word(address(reading, home) or "")
        except (Unread, OSError):
            return None
        if same is None:
            return None
        changed = None
        with contextlib.suppress(Unread):
            changed = reading.run("diff", "--no-ext-diff", "--no-textconv", "--ignore-submodules=all", "--name-only", "-z", reading.base, "--", most=0)[1]
        return {"same": same, "branch": reading.branch and written_out(reading.branch)[:200], "open": changed}


def spent() -> float:
    """What the programs that this host has started have worked so far. On a busy computer the clock runs on while they wait. It is the
    sum of all of them, so one look alone says nothing for certain: another program may have ended in the same moment."""
    its = os.times()
    return its.children_user + its.children_system


class Projects:
    """What was seen last. No reading of a phone waits for git: one folder after the other is looked at beside it."""

    def __init__(self):
        self.lock, self.wake = threading.Lock(), threading.Event()
        self.asked: dict[Path, float] = {}
        self.seen: dict[Path, tuple[float, dict | None, float]] = {}   # when it is due again, what was seen, and when
        self.slow: set[Path] = set()   # the last look took long; when the next one does too, it is the folder
        self.works = self.closed = False

    def of(self, process: str | None) -> dict | None:
        if not process:
            return None
        try:
            folder = folder_of(process)
        except Unread:
            return None
        with self.lock:
            self.asked[folder] = time.monotonic()
            if not self.works and not self.closed:
                self.works = True
                threading.Thread(target=self._run, name="kovan-app-projects", daemon=True).start()
            _due, its, at = self.seen.get(folder, (0.0, None, 0.0))
            return its if its is None or time.monotonic() - at < OLD_S else {**its, "open": None}

    def close(self) -> None:
        self.closed = True
        self.wake.set()

    def _due(self) -> Path | None:
        """The one that has waited longest. Under the lock."""
        now = time.monotonic()
        self.asked = {folder: at for folder, at in self.asked.items() if now - at < ASKED_S}
        self.seen = {folder: its for folder, its in self.seen.items() if folder in self.asked}
        self.slow &= set(self.asked)
        due = [(self.seen.get(folder, (0.0,))[0], str(folder), folder) for folder in self.asked]
        return min(due)[2] if due and min(due)[0] <= now else None

    def _run(self) -> None:
        while True:
            with self.lock:
                folder = self._due()
                if self.closed or not self.asked:
                    self.works = False
                    return
            if folder is None:
                self.wake.wait(1.0)
                continue
            began, found = spent(), None
            with contextlib.suppress(Exception):   # whatever a folder does, the others go on, and it is asked again
                found = look(folder, Path.home())
            now, slow = time.monotonic(), spent() - began > SLOW_S
            with self.lock:
                self.seen[folder] = (now + (LATER_S if slow and folder in self.slow else EVERY_S), found, now)
                (self.slow.add if slow else self.slow.discard)(folder)
