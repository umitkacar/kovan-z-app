"""Files that an agent gives to the person: they come into her talk on the phone.

She gives them on purpose, with `kovan-app give FILE`. Nothing is guessed from her words, no phone names a path, and no path
leaves the computer. Who gives is looked up and not said: the caller belongs to an agent in a pane of this KOVAN, as with a
question. The host opens the file, asks the open file where it stands and what it is, and keeps a copy of that moment: what
she does to the file later changes nothing. A copy goes after seven days, when the room is needed, when the person says so,
and when no phone is left."""

from __future__ import annotations

import codecs
import contextlib
import fcntl
import hashlib
import json
import os
import re
import secrets
import shutil
import socket
import stat
import sys
import tempfile
import threading
import time
from pathlib import Path

from . import talk
from .files import FREE_MIN, STARTS, walks
from .kovan import KovanError
from .say import NOT_WRITING
from .store import clean_name

SIZE_MAX, TEXT_MAX = 20_000_000, 1_000_000
AT_ONCE = 4            # files of one command
KEPT = 20              # for each talk, the last ones
ROOM = 200_000_000
KEEP_MS = 7 * 24 * 3600 * 1000
SWEEP_S = 600
READERS = 2            # phones that load one now
ENDING = {"jpeg": "jpg", "png": "png", "pdf": "pdf", "text": "txt"}
MEDIA = {"jpeg": "image/jpeg", "png": "image/png", "pdf": "application/pdf", "text": "text/plain; charset=utf-8"}
DISK = r"[0-9a-f]{16}\.(?:jpg|png|pdf|txt|part)"
ID = re.compile(r"[0-9a-f]{32}")
PAGES = re.compile(r"\.(?:x?html?|svgz?|webarchive|mht(?:ml)?)$", re.IGNORECASE)   # text by its letters, and more than text to a viewer
WHY = {
    "nobody": "only Claude Code in a pane of KOVAN can give a file to the phone",
    "kovan": "KOVAN does not answer on this computer",
    "many": f"at most {AT_ONCE} files at once",
    "missing": "there is no such file",
    "file": "it is no plain file of this user",
    "place": "files from hidden folders, from the Library and from outside the home are not for the phone",
    "kind": "only PDF, PNG, JPEG and text files can go to the phone",
    "size": "it is too large: 20 MB at most, 1 MB for a text",
    "room": "there is no room left on this computer",
}


class Refused(Exception):
    """Why this file is not given: one of the words of WHY."""


class Gone(Exception):
    pass


class Busy(Exception):
    pass


def place_of(fd: int) -> Path:
    """Where an open file really stands. The words that led to it may have gone through links."""
    if sys.platform == "darwin":
        return Path(os.fsdecode(fcntl.fcntl(fd, 50, bytes(1024)).split(b"\0")[0]))   # F_GETPATH
    return Path(os.readlink(f"/proc/self/fd/{fd}"))


def temporary() -> list[str]:
    """The folders for files of the moment. An agent can have another one than this host."""
    its = [tempfile.gettempdir(), "/tmp"]
    return [*its, os.confstr(65537)] if sys.platform == "darwin" else its   # _CS_DARWIN_USER_TEMP_DIR


def is_for_the_phone(place: Path) -> bool:
    """Below the home or in a folder for temporary files. Nobody makes a file for the person in a hidden folder, and keys and
    settings live there."""
    home = Path(os.path.realpath(Path.home()))
    for root in (home, *(Path(os.path.realpath(t)) for t in temporary())):
        if place.is_relative_to(root) and place != root:
            its = place.relative_to(root).parts
            return not any(part.startswith(".") for part in its) and not (root == home and its[0] == "Library")
    return False


def kind_of(data: bytes) -> str:
    """By what is in it, never by its name."""
    for start, kind in STARTS.items():
        if data.startswith(start):
            if kind in ("jpeg", "png") and not walks(data, kind):
                raise Refused("kind")
            return kind
    try:
        text = codecs.decode(data, "utf-8-sig").replace("\r\n", "\n")
    except UnicodeDecodeError:
        raise Refused("kind") from None
    if not text.strip() or NOT_WRITING.search(text.replace("\f", "")):
        raise Refused("kind")
    if len(data) > TEXT_MAX:
        raise Refused("size")
    return "text"


def opened(path: str) -> bytes:
    """What stands in the file now, when it is one for the phone."""
    try:
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    except FileNotFoundError:
        raise Refused("missing") from None
    except (OSError, ValueError):
        raise Refused("file") from None
    try:
        its = os.fstat(fd)
        if not stat.S_ISREG(its.st_mode) or its.st_uid != os.getuid():
            raise Refused("file")
        if not is_for_the_phone(place_of(fd)):
            raise Refused("place")
        with os.fdopen(fd, "rb", closefd=False) as file:
            data = file.read(SIZE_MAX + 1)
    finally:
        os.close(fd)
    if len(data) > SIZE_MAX:
        raise Refused("size")
    return data


class Given:
    def __init__(self, folder: Path, clock):
        self.folder, self.clock = folder / "given", clock
        self.file, self.lock = folder / "given.json", folder / "given.lock"
        self.guard, self.readers = threading.Lock(), 0
        self.swept = 0.0

    @contextlib.contextmanager
    def _open(self):
        fd = os.open(self.lock, os.O_RDWR | os.O_CREAT | os.O_CLOEXEC, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            try:
                data = json.loads(self.file.read_text())
            except (FileNotFoundError, ValueError):   # a list that nobody can read: the copies without a line go with the next sweep
                data = {}
            before = json.dumps(data)
            yield data
            if json.dumps(data) != before:
                tmp = self.file.with_suffix(".tmp")
                out = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
                with os.fdopen(out, "w") as file:
                    json.dump(data, file, ensure_ascii=False)
                    file.flush()
                    os.fsync(out)
                os.replace(tmp, self.file)
        finally:
            os.close(fd)

    def _away(self, data: dict, id: str) -> None:
        with contextlib.suppress(FileNotFoundError):
            os.unlink(self.folder / data[id]["disk"])
        del data[id]

    # From her

    def take(self, session: str, path: str) -> dict:
        """A copy of this file for the talk of this session."""
        content = opened(path)
        kind = kind_of(content)
        if kind == "text" and PAGES.search(path):
            raise Refused("kind")
        try:
            return self._keep(session, os.path.basename(path), kind, content)
        except OSError as error:
            print(f"kovan-app: a file that an agent gives: {error}", file=sys.stderr, flush=True)
            raise Refused("room") from None

    def _keep(self, session: str, name: str, kind: str, content: bytes) -> dict:
        with contextlib.suppress(FileExistsError):
            os.mkdir(self.folder, 0o700)
        its = os.lstat(self.folder)
        if not stat.S_ISDIR(its.st_mode) or its.st_uid != os.getuid() or shutil.disk_usage(self.folder).free - len(content) < FREE_MIN:
            raise Refused("room")
        disk, part = f"{secrets.token_hex(8)}.{ENDING[kind]}", self.folder / f"{secrets.token_hex(8)}.part"
        try:
            with os.fdopen(os.open(part, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600), "wb") as out:
                out.write(content)
            one = {"session": session, "name": clean_name(name), "kind": kind,
                   "size": len(content), "sha256": hashlib.sha256(content).hexdigest(), "disk": disk, "at_ms": self.clock()}
            with self._open() as data:
                oldest = sorted(data, key=lambda i: data[i]["at_ms"])
                hers = [i for i in oldest if data[i]["session"] == session]
                for id in hers[:max(0, len(hers) + 1 - KEPT)]:
                    self._away(data, id)
                full = sum(one["size"] for one in data.values()) + len(content) - ROOM
                for id in [i for i in oldest if i in data]:
                    if full <= 0:
                        break
                    full -= data[id]["size"]
                    self._away(data, id)
                os.rename(part, self.folder / disk)
                data[secrets.token_hex(16)] = one
        finally:
            with contextlib.suppress(FileNotFoundError):
                os.unlink(part)
        return {"name": one["name"], "kind": kind, "size": one["size"]}

    def from_agent(self, family: list[tuple[int, int]], paths: list, panes) -> dict:
        """What the command hears. `family`: the caller and those that started it. `panes`: every pane of this KOVAN."""
        if not isinstance(paths, list) or not paths or not all(isinstance(p, str) and os.path.isabs(p) for p in paths):
            return {"error": "missing"}
        if len(paths) > AT_ONCE:
            return {"error": "many"}
        try:
            running = [row["process_text"] for row in panes() if row["process_text"]]
        except (KovanError, OSError):
            return {"error": "kovan"}
        here = {tuple(int(n) for n in process.split(".")): process for process in running}
        session = None
        for process in (here[one] for one in family if one in here):
            with contextlib.suppress(talk.NoTalk):
                session = talk.note(process)["sessionId"]
                break
        if session is None:
            return {"error": "nobody"}
        said = []
        for path in paths:
            try:
                said.append({"given": self.take(session, path)})
            except Refused as why:
                said.append({"why": str(why)})
        return {"files": said}

    # For the phone

    def of(self, session: str) -> list[dict]:
        """The files of this talk, the oldest first."""
        with self._open() as data:
            hers = [(one["at_ms"], id, one) for id, one in data.items() if one["session"] == session and self._stands(one)]
        return [{"id": id, **{k: one[k] for k in ("name", "kind", "size", "sha256", "at_ms")}} for _, id, one in sorted(hers, key=lambda h: h[:2])]

    def _stands(self, one: dict) -> bool:
        try:
            its = os.lstat(self.folder / one["disk"])
        except OSError:
            return False
        return stat.S_ISREG(its.st_mode) and its.st_uid == os.getuid() and its.st_size == one["size"]

    @contextlib.contextmanager
    def read(self, id: str):
        """(its kind, its size, the open copy). An open one is read to its end, also when it is taken away meanwhile."""
        with self.guard:
            if self.readers >= READERS:
                raise Busy
            self.readers += 1
        try:
            with self._open() as data:
                one = data.get(id)
                if one is None or not self._stands(one):
                    raise Gone
                fd = os.open(self.folder / one["disk"], os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC)
            with os.fdopen(fd, "rb") as file:
                yield one["kind"], one["size"], file
        finally:
            with self.guard:
                self.readers -= 1

    # Going

    def forget(self, id: str) -> None:
        with self._open() as data:
            if id in data:
                self._away(data, id)

    def clear(self) -> None:
        with self._open() as data:
            for id in list(data):
                self._away(data, id)

    def sweep(self, now: bool = False) -> None:
        """The old ones, and what a stop in the middle has left. It is asked often and looks seldom."""
        with self.guard:
            if not now and self.swept and time.monotonic() - self.swept < SWEEP_S:
                return
            self.swept = time.monotonic()
        if not self.folder.is_dir() or self.folder.is_symlink():
            return
        with self._open() as data:
            for id in [i for i, one in data.items() if self.clock() - one["at_ms"] > KEEP_MS or not self._stands(one)]:
                self._away(data, id)
            known = {one["disk"] for one in data.values()}
            for found in os.listdir(self.folder):
                if re.fullmatch(DISK, found) and found not in known:
                    with contextlib.suppress(FileNotFoundError):
                        # A new part may be one that an agent gives in this moment, from a process of its own.
                        if not found.endswith(".part") or time.time() - os.lstat(self.folder / found).st_mtime > SWEEP_S:
                            os.unlink(self.folder / found)


def give(state: Path, files: list[str], ask_path: Path) -> int:
    """`kovan-app give`, as the agent runs it. What it prints is for her."""
    paths = [os.path.abspath(os.path.expanduser(f)) for f in files]
    try:
        with socket.socket(socket.AF_UNIX) as line:
            line.settimeout(60)
            line.connect(str(ask_path))
            line.sendall(json.dumps({"kovan_app": "give", "paths": paths}).encode() + b"\n")
            said = json.loads(line.makefile("rb").readline(65_536))
    except PermissionError:
        print("Not given: this command may not speak to kovan-app. Does a sandbox stand in the way?", file=sys.stderr)
        return 2
    except (OSError, ValueError):
        print("Not given: kovan-app does not run on this computer.", file=sys.stderr)
        return 2
    if "error" in said:
        print(f"Not given: {WHY.get(said['error'], said['error'])}.", file=sys.stderr)
        return 1
    bad = 0
    for path, one in zip(paths, said["files"]):
        if its := one.get("given"):
            print(f"Given to the phone: {its['name']} ({its['kind']}, {max(1, round(its['size'] / 1000))} kB). It stands in this talk for seven days.")
        else:
            bad += 1
            print(f"Not given: {os.path.basename(path)}: {WHY.get(one['why'], one['why'])}.", file=sys.stderr)
    return 1 if bad else 0
