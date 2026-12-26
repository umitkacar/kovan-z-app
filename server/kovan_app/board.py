"""A list of tasks and a list of messages that the owner of this computer names in one file, to be read on a phone.

The host reads and runs nothing. Whoever wants to show a tool of their own writes the two lists with a small program
(docs/contract-v2.md, A board and a feed). Which files, and for which phones, stands in boards.json in the state folder. It is
read anew for every call: a setting that is broken, or that others could have written, shows nothing to anybody, and the last
good one does not live on."""

from __future__ import annotations

import contextlib
import grp
import hashlib
import hmac
import json
import os
import pwd
import re
import secrets
import stat
import threading
import time
import unicodedata
from dataclasses import dataclass
from functools import cache
from itertools import islice
from pathlib import Path

from .alike import LIKE, alikes
from .ask import A_HEAP
from .talk import clean

SETTING = "boards.json"
SETTING_MAX, TASKS_MAX, MESSAGES_READ = 65_536, 1_048_576, 4_194_304   # bytes
TASKS_SHOWN, PAGE, AFTER_MAX = 200, 30, 200
TITLE_MAX, TEXT_MAX, NAME_MAX = 200, 4_000, 120
HALF_S = 60.0   # so long a list may be half written; then something is wrong with it
STATES = {"waiting", "working", "checking", "done"}
CURSOR = re.compile(r"([0-9a-f]{1,12})-([0-9a-f]{16})")
KEYS = {"name", "tasks", "messages", "phones", "never"}


class NotHere(Exception):
    """Not set up, or not for this phone. The phone hears one and the same word; the reason is for the owner."""


class NoBoard(Exception):
    """Set up, and the list cannot be read. The reason is for the owner."""


class Busy(Exception):
    """The list is being written."""


# Files

@contextlib.contextmanager
def opened(path: str):
    """(descriptor, what it is) of a file of this person that nobody else can write. All of it is asked of the OPEN file, so
    whatever is put under its name afterwards is not read. A link is not followed, and a pipe holds nobody up."""
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    try:
        its = os.fstat(fd)
        if not stat.S_ISREG(its.st_mode):
            raise PermissionError("it is no file")
        if its.st_uid != os.getuid():
            raise PermissionError("it belongs to somebody else")
        if its.st_mode & 0o002 or its.st_mode & 0o020 and not alone(its.st_gid):
            raise PermissionError("others can write it (chmod 600)")
        yield fd, its
    finally:
        os.close(fd)


def alone(group: int) -> bool:
    """Whether nobody but this person is in the group. Many a Linux gives every person a group of their own and lets it write
    what they write. The group of a person stands with the person and not in the list of the group, so both are asked."""
    try:
        me = pwd.getpwuid(os.getuid()).pw_name
        return all(name == me for name in grp.getgrgid(group).gr_mem) and all(its.pw_name == me for its in pwd.getpwall() if its.pw_gid == group)
    except KeyError:   # a group or a person without a name: nobody can say who is in it
        return False


def read(fd: int, start: int, size: int) -> bytes:
    parts = []
    while size > 0 and (part := os.pread(fd, size, start)):
        parts.append(part)
        start, size = start + len(part), size - len(part)
    return b"".join(parts)


# Names that never leave

FORMS_OF_I = {ord(sign): "i" for sign in "Iıİ"}
LOOKS = {sign: looks for sign, (looks, _) in LIKE.items()}
UNSEEN = {"Cf", "Cc"}   # what joins letters or turns them; an end of a line and a tab part words and stay
MARKS = {"Mn", "Me"}
MAY_BE_HEAPS = re.compile("[\u0300-\U0010ffff]{%d,}" % (A_HEAP + 1))


def folded(text: str) -> set[str]:
    """The same for every way to write the same word: capitals, other forms of a letter, letters that only look like it, signs
    that nobody sees, letters without their marks (Ayşe, Ayse). I, ı, İ and i are one. In two readings, and a name is there when one
    of them has it: a capital can look like a Latin letter when its small one does not (Ε, ε), so either the looks are asked first or the case."""
    text = without(UNSEEN, text)   # first, or an unseen sign keeps a letter and its mark apart
    if text.isascii():
        return {text.lower()}
    looks = text = MAY_BE_HEAPS.sub(without_heaps, text)
    for _ in range(2):   # another form can hide a letter that looks like one, and so can a capital
        looks = unicodedata.normalize("NFKC", looks.translate(LOOKS)).translate(LOOKS).translate(FORMS_OF_I).casefold()
    case = bare(bare(text).translate(FORMS_OF_I).casefold()).translate(LOOKS)
    return {bare(looks).lower(), case.lower()}


def bare(text: str) -> str:
    """A letter without its mark is the same: an address of mail has none."""
    return without(MARKS, unicodedata.normalize("NFKD", text))


def without(kinds: set[str], text: str) -> str:
    if text.isascii() and text.isprintable():
        return text
    return "".join(sign for sign in text if sign in "\n\r\t" or unicodedata.category(sign) not in kinds)


def without_heaps(run: re.Match) -> str:
    """No letter bears so many marks, and to sort them takes some Pythons the square of their number. By their kind and not by their
    class: some without a class fall apart into two that have one."""
    kept, marks = [], 0
    for sign in run[0]:
        marks = marks + 1 if unicodedata.category(sign)[0] == "M" else 0
        if marks <= A_HEAP:
            kept.append(sign)
    return "".join(kept)


def never(names: list[str]) -> re.Pattern | None:
    """Finds each name where a word begins, whatever follows it: Turkish hangs its endings on, often without an apostrophe. What
    is no letter parts words: "-", "_", an apostrophe, and a digit, too, unless the name begins with one. The signs inside a
    name may be others or none. In doubt it is the name."""
    found = []
    for way in (way for name in names for way in sorted(folded(name))):
        parts = [part for part in re.split(r"[\W_]+", way) if part]
        if not parts:
            raise ValueError("a name without a letter")
        before = r"[^\W_]" if parts[0][0].isdigit() else r"[^\W\d_]"
        found.append(rf"(?<!{before})" + r"[\W_]*".join(map(re.escape, parts)))
    return re.compile("|".join(found)) if found else None


# The setting

@dataclass(frozen=True)
class Setting:
    name: str
    tasks: str | None
    messages: str | None
    phones: tuple[str, ...]
    never: re.Pattern | None


def once(pairs: list[tuple[str, object]]) -> dict:
    """A key that stands there twice: nobody knows which one is meant."""
    if len(dict(pairs)) != len(pairs):
        raise ValueError("a key stands there twice")
    return dict(pairs)


def setting(folder: Path) -> Setting:
    """As it stands there now. Anything odd in it, and it counts as none: a mistyped "never" must not show what it hides."""
    try:
        with opened(os.fspath(folder / SETTING)) as (fd, its):
            if its.st_size > SETTING_MAX:
                raise ValueError("it is too long")
            said = json.loads(read(fd, 0, SETTING_MAX + 1), object_pairs_hook=once)
        if not isinstance(said, dict):
            raise ValueError("it is no object")
        if odd := sorted(said.keys() - KEYS):
            raise ValueError(f"nobody knows {odd[0][:NAME_MAX]!r}")
        name, phones, names = said.get("name"), said.get("phones", []), said.get("never", [])
        if not isinstance(name, str) or not 0 < len(clean(name).strip()) <= NAME_MAX:
            raise ValueError("name: a text")
        for key, value in (("phones", phones), ("never", names)):
            if not isinstance(value, list) or not all(isinstance(one, str) for one in value):
                raise ValueError(f"{key}: a list of texts")
        for key in ("tasks", "messages"):
            path = said.get(key)
            if path is not None and not (isinstance(path, str) and os.path.isabs(path) and "\0" not in path):
                raise ValueError(f"{key}: a path that begins with /")
            os.fsencode(path or "")   # half a sign names no file
        return Setting(clean(name).strip(), said.get("tasks"), said.get("messages"), tuple(phones), never(names))
    except FileNotFoundError:
        raise NotHere("there is none") from None
    except (OSError, ValueError, RecursionError) as error:
        raise NotHere(getattr(error, "strerror", None) or str(error) or type(error).__name__) from None


# Rows

def number(value: object) -> bool:
    return type(value) is int and 0 <= value < 2 ** 53


def names_in(row: dict, *keys: str) -> dict[str, str]:
    """Texts that have to be there and are short, on one line. An id goes out as it is, since the phone sends it back."""
    found = {}
    for key in keys:
        value = row.get(key)
        if not isinstance(value, str) or not 0 < len(value) <= NAME_MAX:
            raise ValueError(key)
        found[key] = value if key in ("id", "answers") else " ".join(clean(value).split())
        if not found[key] or not found[key].isprintable():
            raise ValueError(key)
    return found


def text_of(row: dict, key: str, most: int) -> dict:
    whole = row.get(key)
    if not isinstance(whole, str):
        raise ValueError(key)
    whole = clean(whole.replace("\r\n", "\n").replace("\r", "\n"))
    shown = {key: whole[:most]}
    if len(whole) > most:
        shown["cut"] = True
    if odd := alikes(shown[key]):
        shown["look_alikes"] = odd
    return shown


def task(row: dict) -> dict:
    checker = names_in(row, "checker")["checker"] if row.get("checker") is not None else None
    if not isinstance(row.get("state"), str) or row["state"] not in STATES or not number(row.get("changed_ms")):
        raise ValueError("a state and a time")
    return {**names_in(row, "id", "owner"), "checker": checker, **text_of(row, "title", TITLE_MAX), "state": row["state"], "changed_ms": row["changed_ms"]}


def message(row: dict) -> dict:
    """`checked` is the word of whoever wrote the list, and only a plain yes is one."""
    if not number(row.get("sent_ms")):
        raise ValueError("a time")
    return {**names_in(row, "id", "from", "to"), **text_of(row, "text", TEXT_MAX), "sent_ms": row["sent_ms"],
            "answers": names_in(row, "answers")["answers"] if row.get("answers") is not None else None,
            "checked": row.get("checked") is True, "reaches": row["reaches"] if isinstance(row.get("reaches"), bool) else None}


def shown(row: dict | None, kind, hides: re.Pattern | None) -> dict | None:
    """The row as a phone gets it, or None: it does not fit, or it names somebody who never leaves. That is asked of every text
    of the line, as it came and as a whole, also of those that do not leave."""
    if row is None:
        return None
    try:
        return None if hides and any(hides.search(way) for text in texts(row) for way in folded(text)) else kind(row)
    except (ValueError, RecursionError):
        return None


def texts(value: object):
    if isinstance(value, str):
        yield value
    elif isinstance(value, dict):
        for key, its in value.items():
            yield key
            yield from texts(its)
    elif isinstance(value, list):
        for its in value:
            yield from texts(its)


def parsed(lines: list[bytes]) -> list[dict | None]:
    """One for each line, None for one that is no object with an id. An id counts once, for the first line that has it."""
    ids: set[str] = set()
    found: list[dict | None] = []
    for line in lines:
        row = None
        with contextlib.suppress(ValueError, RecursionError):
            said = json.loads(line)
            json.dumps(said, ensure_ascii=False).encode()   # half a sign is none
            if isinstance(said, dict) and isinstance(id := said.get("id"), str) and id not in ids:
                ids.add(id)
                row = said
        found.append(row)
    return found


class Board:
    def __init__(self, folder: Path):
        self.folder, self.lock, self.still = folder, threading.Lock(), time.monotonic
        self.half: tuple[str, float, float] | None = None   # the list that is half written, since when, and when it was last seen so
        self.key = secrets.token_bytes(16)           # a cursor says nothing about the line it stands behind

    def _setting(self, phone: str | None) -> Setting:
        its = setting(self.folder)
        if phone is not None and phone not in its.phones:
            raise NotHere("not for this phone")
        return its

    def named(self, phone: str) -> None:
        """Raises NotHere for a phone that has no board. Asked before anything else, so that it learns nothing by asking oddly."""
        self._setting(phone)

    # Tasks

    def tasks(self, phone: str | None) -> dict:
        """The newest first. `phone` is None for the owner at the computer."""
        its = self._setting(phone)
        if its.tasks is None:
            raise NotHere("no tasks are named")
        with self.lock:
            written, lines = self._whole(its.tasks)
        rows = [shown(row, task, its.never) for row in parsed(lines)]
        good = sorted((row for row in rows if row), key=lambda row: row["changed_ms"], reverse=True)
        return {"name": its.name, "written_ms": written, "tasks": good[:TASKS_SHOWN], "more": len(good) > TASKS_SHOWN, "left_out": rows.count(None)}

    def _whole(self, path: str) -> tuple[int, list[bytes]]:
        """When the list was written, and its lines. The first line says how many follow: with any other number, and when
        somebody writes in the file meanwhile, it is half a list."""
        try:
            with opened(path) as (fd, its):
                if its.st_size > TASKS_MAX:
                    raise NoBoard("it is too long")
                data, after = read(fd, 0, TASKS_MAX + 1), os.fstat(fd)
        except OSError as error:
            raise NoBoard(error.strerror or str(error)) from None
        *lines, rest = data.split(b"\n")
        try:
            head = json.loads(lines[0]) if lines else None
        except (ValueError, RecursionError):
            head = None
        if (its.st_size, its.st_mtime_ns) == (after.st_size, after.st_mtime_ns) and len(data) == its.st_size and not rest \
                and isinstance(head, dict) and number(head.get("count")) and number(head.get("written_ms")) and head["count"] == len(lines) - 1:
            self.half = None
            return head["written_ms"], lines[1:]
        now = self.still()
        since = self.half[1] if self.half and self.half[0] == path and now - self.half[2] <= HALF_S else now   # nobody looked for long: another writing
        self.half = path, since, now
        if now - since > HALF_S:
            raise NoBoard("it is not finished: its first line says how many lines follow, and every line ends")
        raise Busy

    # Messages

    def messages(self, phone: str | None, after: str | None = None, before: str | None = None) -> dict:
        """The newest page, what came behind a cursor, or the page before a message; the oldest first in each. ValueError: there
        is no such place."""
        its = self._setting(phone)
        if its.messages is None:
            raise NotHere("no messages are named")
        if after is not None and (before is not None or not CURSOR.fullmatch(after)):
            raise ValueError("after")
        try:
            with opened(its.messages) as (fd, looks):
                begin = max(0, looks.st_size - MESSAGES_READ)
                data = read(fd, begin, looks.st_size - begin)
        except OSError as error:
            raise NoBoard(error.strerror or str(error)) from None
        lines = data.split(b"\n")[:-1]   # what follows the last end of a line is not there yet
        if begin and lines:   # the first one is cut, or may be
            begin += len(lines.pop(0)) + 1
        ends = []
        for line in lines:
            begin += len(line) + 1
            ends.append(begin)
        cursors = [self._cursor(end, line) for end, line in zip(ends, lines, strict=True)]
        none = self._cursor(0, b"")
        behind = cursors.index(after) + 1 if after in cursors else 0 if after == none and (not ends or ends[0] == len(lines[0]) + 1) else None
        came = parsed(lines)
        row = cache(lambda at: shown(came[at], message, its.never))   # only what is asked for: a long file has thousands
        said = {"name": its.name, "messages": [], "cursor": cursors[-1] if cursors else none, "earlier": False, "complete": True, "left_out": 0}
        if after is not None and behind is not None:
            until = behind
            while until < len(came) and len(said["messages"]) < AFTER_MAX:
                if row(until):
                    said["messages"].append(row(until))
                until += 1
            return {**said, "cursor": cursors[until - 1] if until else none, "earlier": any(row(at) for at in reversed(range(behind))),
                    "left_out": until - behind - len(said["messages"])}
        until = len(came)
        if before is not None:
            until = next((at for at, its in enumerate(came) if its and its["id"] == before and row(at)), None)
            if until is None:
                raise ValueError("before")
        page = list(islice((at for at in reversed(range(until)) if row(at)), PAGE + 1))
        earlier = len(page) > PAGE
        page = page[:PAGE]
        return {**said, "messages": [row(at) for at in reversed(page)], "earlier": earlier, "complete": after is None,
                "left_out": until - (page[-1] if earlier else 0) - len(page)}

    def _cursor(self, end: int, line: bytes) -> str:
        """The place behind a line. The line itself is in it: a file begun anew has another one there."""
        return f"{end:x}-{hmac.new(self.key, b'%d ' % end + line, hashlib.sha256).hexdigest()[:16]}"

    # For the owner

    def report(self, phones: list[dict]) -> tuple[bool, list[str]]:
        """Whether all is well, and what to say at the computer: a phone never hears why it sees nothing."""
        try:
            its = setting(self.folder)
        except NotHere as error:
            return False, [f"{self.folder / SETTING}: {error}. No phone sees a board."]
        said, good = [f"{its.name}"], True
        for what, path, look in (("tasks", its.tasks, self.tasks), ("messages", its.messages, self.messages)):
            if path is None:
                said.append(f"{what}: none are named")
                continue
            try:
                found = look(None)
                more = f", {found['left_out']} left out" if found["left_out"] else ""
                said.append(f"{what}: {path}: {len(found[what])} shown{more}")
            except (NotHere, NoBoard, Busy) as error:
                good = False
                said.append(f"{what}: {path}: {str(error) or 'it is being written, or its first line has another number of lines'}")
        names = {phone["id"]: phone["name"] for phone in phones}
        for id in its.phones:
            good = good and id in names
            said.append(f"{clean(id)[:NAME_MAX]}  {names[id]}" if id in names else f"{clean(id)[:NAME_MAX]}  no paired phone (kovan-app devices)")
        if not its.phones:
            said.append("No phone is named, so none sees it.")
        return good, said
