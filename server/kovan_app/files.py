"""Photos and files that phones send, for the agent who hears the next words.

They stand in one folder for the owner only, never in a project. The name on the disk is made here, from random signs and an
ending that belongs to the first bytes of the file: nothing of the phone's own name comes near a path or into the line that
is typed for the agent. A file goes seven days after its last use, when the room is needed, with its phone, or when the
person says so. What stays is a line without its name, so that the same message is still known as the same."""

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
import stat
import struct
import threading
import time
from pathlib import Path

from .say import NOT_WRITING
from .store import clean_name

SIZE_MAX = 10_000_000
TEXT_MAX = 250_000        # of a longer one Claude Code puts nothing at all in front of the agent, and says nothing about it
ROOM = 200_000_000
FREE_MIN = 1_000_000_000  # what stays free on the disk in any case
KEEP_MS = 7 * 24 * 3600 * 1000
BODY_S = 60
PARTS_MAX = 5_000         # of a photo, before the picture itself
AT_ONCE = 2               # files on their way, from all phones
WITH_WORDS = 4            # files with one message
KNOWN = 500               # lines kept for each phone, those of gone files among them
SWEEP_S = 600
REST_S = 10               # so long nobody takes a file away that was just typed: she may be about to open it
ENDING = {"jpeg": "jpg", "png": "png", "pdf": "pdf", "text": "txt"}
STARTS = {b"\xff\xd8\xff": "jpeg", b"\x89PNG\r\n\x1a\n": "png", b"%PDF-": "pdf"}
DISK = r"[0-9a-f]{16}\.(?:jpg|png|pdf|txt)"


class BadFile(Exception):
    """kind: not one of the four. place: a photo that says where it was taken. broken: other bytes than were signed, or no
    whole photo."""


class TooLong(Exception):
    pass


class NoRoom(Exception):
    pass


class NoFile(Exception):
    pass


class Other(Exception):
    """This id stands for other bytes."""


class Busy(Exception):
    pass


def walks(data: bytes, kind: str) -> bool:
    """Whether the parts of a photo follow each other as its kind wants it, up to the picture itself."""
    at = 2 if kind == "jpeg" else 8
    try:
        for n in range(PARTS_MAX):
            if kind == "png":
                size, name = struct.unpack_from(">I4s", data, at)
                if (n == 0) != (name == b"IHDR"):
                    return False
                if name == b"IDAT":
                    return at + 12 + size <= len(data)
                at += 12 + size
            else:
                mark, name, size = struct.unpack_from(">BBH", data, at)
                if mark != 0xFF or size < 2:
                    return False
                if name == 0xDA:   # the picture begins
                    return at + 2 + size < len(data)
                at += 1 if name == 0xFF else 2 + size   # a part may be filled up with 0xFF
    except struct.error:
        pass
    return False


def says_place(data: bytes) -> bool:
    """Whether a photo carries the place where it was taken: in an Exif (tag 0x8825), wherever it stands, or in the text
    beside it. Each Exif is read up to the next one and no further, so the work grows with the file and never faster."""
    if b"GPSLatitude" in data or b"GPSLongitude" in data:
        return True
    marks = [found.end() for found in re.finditer(rb"Exif\x00\x00|eXIf", data)]
    for start, end in zip(marks, [*marks[1:], len(data)]):
        order = {b"II": "<", b"MM": ">"}.get(data[start:start + 2])
        if order is None:
            continue
        with contextlib.suppress(struct.error):
            at = start + struct.unpack_from(order + "I", data, start + 4)[0]
            count = struct.unpack_from(order + "H", data, at)[0]
            for tag in range(at + 2, min(at + 2 + 12 * count, end), 12):
                if struct.unpack_from(order + "H", data, tag)[0] == 0x8825:
                    return True
    return False


def kind_of(path: Path) -> str:
    """By what is in it. The name of the phone is no proof."""
    data = path.read_bytes()   # SIZE_MAX at most
    for start, kind in STARTS.items():
        if data.startswith(start):
            if kind in ("jpeg", "png"):
                if not walks(data, kind):
                    raise BadFile("broken")
                if says_place(data):
                    raise BadFile("place")
            return kind
    try:
        text = codecs.decode(data, "utf-8-sig").replace("\r\n", "\n")
    except UnicodeDecodeError:
        raise BadFile("kind") from None
    if NOT_WRITING.search(text.replace("\f", "")):
        raise BadFile("kind")
    if len(data) > TEXT_MAX:   # only now: a program that is large is still no text
        raise TooLong
    return "text"


class Files:
    def __init__(self, folder: Path, clock):
        self.folder, self.clock = folder / "files", clock
        self.file, self.lock = folder / "files.json", folder / "files.lock"
        self.guard = threading.Lock()
        self.coming: dict[str, str] = {}             # phones whose file is on its way, and its name until it is whole
        self.held: dict[tuple[str, str], int] = {}   # files that a message under way names
        self.waited = set                            # gives those that a task names which nobody has begun: (phone, id)
        self.swept = 0.0

    def _place(self) -> Path:
        """The folder, ours and no link. Its way must be writable in one line between two quotation marks."""
        with contextlib.suppress(FileExistsError):
            os.mkdir(self.folder, 0o700)
        its = os.lstat(self.folder)
        if not stat.S_ISDIR(its.st_mode) or its.st_uid != os.getuid() or its.st_mode & 0o077 \
                or '"' in str(self.folder) or NOT_WRITING.search(str(self.folder)) or "\n" in str(self.folder):
            raise NoRoom
        return self.folder

    @contextlib.contextmanager
    def _open(self):
        fd = os.open(self.lock, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            try:
                data = json.loads(self.file.read_text())
            except FileNotFoundError:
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

    def _away(self, one: dict) -> None:
        """First the file, then its line: a stop in between leaves a line without a file, never a file without a line."""
        with contextlib.suppress(FileNotFoundError):
            os.unlink(self.folder / one["disk"])
        for word in ("name", "kind", "size"):
            one.pop(word, None)
        one["gone"] = True

    # Coming

    def known(self, phone: str, id: str, digest: str) -> dict | None:
        """The answer for a file that is here already."""
        with self._open() as data:
            one = data.get(phone, {}).get(id)
            if one is None:
                return None
            if one["digest"] != digest:
                raise Other
            if not one.get("gone") and not self._stands(one):   # somebody has taken it out of the folder: it may come again
                self._away(one)
            return None if one.get("gone") else told(id, one)

    def take(self, phone: str, id: str, name: str, digest: str, size: int, read, still) -> dict:
        """`read` gives the next piece of the body, b"" at its end. `still`: whether the phone is on the list."""
        if size > SIZE_MAX:
            raise TooLong
        with self.guard:
            if phone in self.coming or len(self.coming) >= AT_ONCE:
                raise Busy
            self.coming[phone] = f"{secrets.token_hex(8)}.part"
            part = self.folder / self.coming[phone]
        try:
            folder = self._place()
            if shutil.disk_usage(folder).free - size < FREE_MIN:
                raise NoRoom
            with self._open() as data:
                self._too_many(data, size)   # whether there can be room at all, before a byte is taken
            self._write(part, digest, size, read)
            kind = kind_of(part)
            one = {"disk": f"{secrets.token_hex(8)}.{ENDING[kind]}", "digest": digest, "name": clean_name(name) if name else "",
                   "kind": kind, "size": size, "used_ms": self.clock()}
            with self._open() as data:
                mine = data.setdefault(phone, {})
                if id in mine:
                    if mine[id]["digest"] != digest:
                        raise Other
                    if not mine[id].get("gone"):
                        return told(id, mine[id])
                    one["disk"] = mine[id]["disk"]   # so that a message that named it is still the same one
                if not still():
                    raise NoFile
                for old in self._too_many(data, size):   # only now that the new one is here and whole
                    self._away(old)
                os.rename(part, folder / one["disk"])
                mine[id] = one
                gone = [i for i in sorted(mine, key=lambda i: mine[i]["used_ms"]) if mine[i].get("gone")]
                for old in gone[:max(0, len(mine) - KNOWN)]:
                    del mine[old]
            return told(id, one)
        finally:
            with contextlib.suppress(OSError):
                os.unlink(part)
            with self.guard:
                del self.coming[phone]

    @staticmethod
    def _write(part: Path, digest: str, size: int, read) -> None:
        end, count, seen = time.monotonic() + BODY_S, 0, hashlib.sha256()
        fd = os.open(part, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
        with os.fdopen(fd, "wb") as out:
            while count < size:
                piece = read(min(65_536, size - count))
                if not piece or time.monotonic() > end:
                    raise BadFile("broken")
                seen.update(piece)
                out.write(piece)
                count += len(piece)
        if seen.hexdigest() != digest:
            raise BadFile("broken")

    def _too_many(self, data: dict, size: int) -> list[dict]:
        """The oldest ones that have to go for a file of this size. None of them goes here."""
        here = sorted((one["used_ms"], phone, id) for phone, mine in data.items() for id, one in mine.items() if not one.get("gone"))
        full, old = sum(data[phone][id]["size"] for _, phone, id in here) + size - ROOM, []
        for _, phone, id in here:
            if full <= 0:
                break
            if not self._in_use(phone, id, data[phone][id]):
                full -= data[phone][id]["size"]
                old.append(data[phone][id])
        if full > 0:
            raise NoRoom
        return old

    # In use

    def _in_use(self, phone: str, id: str, one: dict) -> bool:
        with self.guard:
            if self.held.get((phone, id)) or 0 <= self.clock() - one.get("typed_ms", -10**15) < REST_S * 1000:
                return True
        return (phone, id) in self.waited()

    def line(self, phone: str, ids: list[str]) -> str:
        """What is typed before the words. Claude Code reads what is named so and shows it to the agent."""
        with self._open() as data:
            mine = data.get(phone, {})
            if any(id not in mine for id in ids):
                raise NoFile
            return " ".join(f'@"{self.folder / mine[id]["disk"]}"' for id in ids)

    def named(self, phone: str, ids: list[str]) -> list[dict]:
        with self._open() as data:
            return [{"name": data[phone][id]["name"], "kind": data[phone][id]["kind"]} for id in ids]

    @contextlib.contextmanager
    def held_for(self, phone: str, ids: list[str]):
        """While a message or a task that names them is on its way, they stay."""
        keys = [(phone, id) for id in ids]
        with self._open() as data:
            self._all_here(data.get(phone, {}), ids)
            for id in ids:
                data[phone][id]["used_ms"] = self.clock()
            with self.guard:
                for key in keys:
                    self.held[key] = self.held.get(key, 0) + 1
        try:
            yield
        finally:
            with self._open() as data:
                for id in ids:
                    if id in data.get(phone, {}):
                        data[phone][id]["typed_ms"] = self.clock()
            with self.guard:
                for key in keys:
                    self.held[key] -= 1
                    if not self.held[key]:
                        del self.held[key]

    def here(self, phone: str, ids: list[str]) -> None:
        """The last look before the first key: a person can take a file out of the folder at any time."""
        with self._open() as data:
            self._all_here(data.get(phone, {}), ids)

    def _all_here(self, mine: dict, ids: list[str]) -> None:
        if any(id not in mine or mine[id].get("gone") or not self._stands(mine[id]) for id in ids):
            raise NoFile

    def _stands(self, one: dict) -> bool:
        try:
            its, place = os.lstat(self.folder / one["disk"]), os.lstat(self.folder)
        except OSError:
            return False
        return stat.S_ISREG(its.st_mode) and stat.S_ISDIR(place.st_mode) and its.st_uid == place.st_uid == os.getuid() \
            and its.st_size == one["size"]

    # Going

    def forget(self, phone: str, id: str) -> None:
        with self._open() as data:
            one = data.get(phone, {}).get(id)
            if one is None or one.get("gone"):
                return
            if self._in_use(phone, id, one):
                raise Busy
            self._away(one)

    def forget_phone(self, phone: str) -> None:
        with self._open() as data:
            for one in data.pop(phone, {}).values():
                self._away(one)

    def sweep(self, now: bool = False) -> None:
        """The old ones, and what a stop in the middle has left. It is asked often and looks seldom."""
        with self.guard:
            if not now and self.swept and time.monotonic() - self.swept < SWEEP_S:
                return
            self.swept = time.monotonic()
        if not self.folder.is_dir() or self.folder.is_symlink():
            return
        with self._open() as data:
            known = set()
            for phone, mine in data.items():
                for id, one in mine.items():
                    if not one.get("gone") and self.clock() - one["used_ms"] > KEEP_MS and not self._in_use(phone, id, one):
                        self._away(one)
                    if not one.get("gone"):
                        known.add(one["disk"])
            for found in os.listdir(self.folder):
                with self.guard:
                    coming = found in self.coming.values()
                if (re.fullmatch(DISK, found) and found not in known) or (re.fullmatch(r"[0-9a-f]{16}\.part", found) and not coming):
                    with contextlib.suppress(FileNotFoundError):
                        os.unlink(self.folder / found)

    # In the talk

    def shown(self, items: list[dict]) -> None:
        """Takes the line that this computer has typed out of the words, and gives the names of the files in its place. A way
        that a person wrote stays what it is: only a line of our own files alone is ours."""
        ours = rf'@"{re.escape(str(self.folder))}/({DISK})"'
        first = re.compile(rf"\s*{ours}(?: {ours}){{0,{WITH_WORDS - 1}}}\n")
        names = None
        for item in items:
            found = first.match(item["text"]) if item["who"] == "me" and "text" in item else None
            if found:
                if names is None:
                    with self._open() as data:
                        names = {one["disk"]: told(id, one) for mine in data.values() for id, one in mine.items() if not one.get("gone")}
                disks = re.findall(rf"/({DISK})\"", found[0])
                item["files"] = [{"name": names[d]["name"], "kind": names[d]["kind"]} if d in names else {"name": "", "kind": "gone"}
                                 for d in disks]
                item["text"] = item["text"][found.end():]


def told(id: str, one: dict) -> dict:
    return {"id": id, "name": one["name"], "kind": one["kind"], "size": one["size"]}
