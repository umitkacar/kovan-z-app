"""What a person can write to an agent with a "/" in front.

Two sources, and neither is enough alone. The files of the owner and of the project say who may call a command: one that only
a person may call is unknown to the agent, and one that only she may call is refused when a person writes it. Her own record
has what comes with plugins and with Claude Code itself, as she was told it. Nothing here is run, and of a file only the head
is read."""

from __future__ import annotations

import contextlib
import json
import mmap
import os
import re
import stat
from pathlib import Path

from . import talk
from .ask import HIDDEN

NAME = re.compile(r"[^\W_](?:[\w.:-]{0,78}\w)?")
HEAD = 8_192                 # of a file: where it says what it is
RECORD = 64 << 20            # of her record, from its end. A list comes whole after each time that she forgets
MOST = 300
FILES = 300                  # that are looked at in one place
ABOUT_MAX, HINT_MAX = 200, 80
LISTED = b'"type":"skill_listing"'


def of(process: str, home: Path | None = None) -> list[dict]:
    """Her commands: those of the project, then the owner's, then the others, each by its name."""
    home = home or Path.home()
    folder = talk.note(process, home).get("cwd")
    places = [("owner", home)]
    if isinstance(folder, str) and folder.startswith("/") and Path(folder) != home:
        places.append(("project", Path(folder)))
    found: dict[str, dict | None] = {}   # None: a person may not call it
    # The one that Claude Code itself calls when a name is there more than once: a skill before a command, and the owner's
    # before that of a project. Measured with 2.1.356.
    for kind in (skills, commands):
        for whose, place in places:
            for name, head in kind(place / ".claude").items():
                hers = head.get("user-invocable", "").lower() == "false"
                found.setdefault(name, None if hers else told(name, head.get("description", ""), head.get("argument-hint"), whose))
    with contextlib.suppress(talk.NoTalk, OSError, ValueError):
        path, _ = talk.record(process, home)
        for name, about in (listed(path) if path else {}).items():
            found.setdefault(name, told(name, about, None, "other"))
    order = ("project", "owner", "other")
    return sorted((one for one in found.values() if one), key=lambda one: (order.index(one["of"]), one["name"].casefold()))[:MOST]


def told(name: str, about: str, hint: str | None, whose: str) -> dict:
    return {"name": name, "about": line(about, ABOUT_MAX), "hint": line(hint, HINT_MAX) or None if hint else None, "of": whose}


def line(text: str, most: int) -> str:
    """One line for a person, without signs that hide something or turn the writing around."""
    text = " ".join(HIDDEN.sub("", text.replace("\t", " ").replace("\n", " ")).split())
    return text if len(text) <= most else text[:most - 1].rstrip() + "…"


def skills(place: Path) -> dict[str, dict]:
    """{name: what the head of its file says}. The folder is its name, whatever the file says."""
    with contextlib.suppress(OSError):
        return heads({name: place / "skills" / name / "SKILL.md" for name in sorted(os.listdir(place / "skills"))})
    return {}


def commands(place: Path) -> dict[str, dict]:
    """The same for commands. One in a folder of its own is `folder:name`."""
    found, top = {}, place / "commands"
    for here, folders, names in os.walk(top):
        steps = Path(here).relative_to(top).parts
        folders[:] = sorted(folders) if len(steps) < 3 and len(found) < FILES else []
        found |= {":".join((*steps, name.removesuffix(".md"))): Path(here) / name for name in sorted(names) if name.endswith(".md")}
    return heads(found)


def heads(found: dict[str, Path]) -> dict[str, dict]:
    good = [(name, path) for name, path in found.items() if NAME.fullmatch(name)][:FILES]
    return {name: head for name, path in good if (head := read(path)) is not None}


def read(path: Path) -> dict | None:
    try:
        fd = os.open(path, os.O_RDONLY | os.O_CLOEXEC | os.O_NONBLOCK)
    except OSError:
        return None
    with os.fdopen(fd, "rb") as file:
        if not stat.S_ISREG(os.fstat(fd).st_mode):
            return None
        return head_of(file.read(HEAD).decode("utf-8", "replace"))


def head_of(text: str) -> dict:
    """The few lines between the two "---", each `name: value`; a value may go on in lines that are set in. Nothing behind
    the head is ever taken, so a file that is no command says nothing."""
    lines, said, last = text.replace("\r\n", "\n").split("\n"), {}, None
    if lines[0].strip() == "---" and "---" in (one.strip() for one in lines[1:]):
        for one in lines[1:]:
            if one.strip() == "---":
                break
            found = re.match(r"([A-Za-z][\w-]*):(?:\s+(.*))?$", one)
            if found:
                last = found[1].lower()
                value = (found[2] or "").strip()
                said[last] = "" if re.fullmatch(r"[|>][+-]?", value) else value
            elif last and one[:1] in " \t" and one.strip():
                said[last] = f"{said[last]} {one.strip()}".strip()
        for name, value in said.items():
            if len(value) > 1 and value[0] == value[-1] and value[0] in "\"'":
                said[name] = value[1:-1].replace('\\"', '"').replace("''", "'")
    return said


def listed(path: Path) -> dict[str, str]:
    """{name: sentence} out of her own record. Each list there is whole or brings only what is new, so the newest word counts."""
    found: dict[str, str] = {}
    with open(path, "rb") as file:
        size = os.fstat(file.fileno()).st_size
        if not size:
            return found
        with mmap.mmap(file.fileno(), size, access=mmap.ACCESS_READ) as data:
            floor, at = max(0, size - RECORD), size
            while (at := data.rfind(LISTED, floor, at)) >= 0:
                begin, end = data.rfind(b"\n", 0, at) + 1, data.find(b"\n", at)
                with contextlib.suppress(ValueError):   # also the last line, while she writes it
                    row = json.loads(data[begin:end])
                    its = row.get("attachment") if isinstance(row, dict) else None
                    if isinstance(its, dict) and its.get("type") == "skill_listing":
                        for name, about in sentences(its).items():
                            found[name] = found.get(name) or about   # in a long list she leaves sentences out
                at = begin
    return found


def sentences(its: dict) -> dict[str, str]:
    """`- name: sentence`, or `- name (another name of it): sentence`; a sentence may have more lines."""
    names, content = its.get("names"), its.get("content")
    if not isinstance(names, list) or not isinstance(content, str):
        return {}
    known, found, last = {n for n in names if isinstance(n, str)}, {}, None
    for one in content.split("\n"):
        begun = re.match(r"- (\S+?)(?: \(\S+\))?(?:: (.*))?$", one)
        if begun and begun[1] in known:
            last = begun[1]
            if NAME.fullmatch(last):
                found[last] = begun[2] or ""
            else:
                last = None
        elif last and len(found[last]) < ABOUT_MAX:
            found[last] += " " + one
    return found
