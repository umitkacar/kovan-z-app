"""The talk of a Claude Code agent, from the record that she writes herself.

Only when the record is hers for certain: ~/.claude/sessions/<pid>.json names her session and the start of her process, and
that must be the process in the pane. Never by folder and never the newest file: several agents share one folder.

A record grows only at its end and can have more than a gigabyte. It is read from the end, and what was once given never
changes: the id of an item is its place in the file, and work is given when something else follows it. What still goes on
stands beside the items, as `doing`."""

from __future__ import annotations

import calendar
import contextlib
import hashlib
import json
import os
import re
import stat
import time
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path

from .behind import behind

PAGE = 30
CATCH_UP = 200          # items of one answer to `after`
TEXT_MAX = 16_384       # letters of one item
STEPS_MAX = 40          # the last ones; the counts are those of all
TITLE_MAX = 120
READ_FIRST, READ_MAX = 1 << 20, 1 << 26   # bytes from the end
RECORD_MAX = 65_536
SESSION = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
CURSOR = re.compile(r"([0-9a-f]{16})-([0-9a-f]{1,12})")
ITEM = re.compile(r"([0-9a-f]{1,12})-[0-9]{1,4}")
CONTROL = re.compile(r"[\x00-\x08\x0b-\x1f\x7f-\x9f\u202a-\u202e\u2066-\u2069\ud800-\udfff]")
PASTED = re.compile(r"</?pasted_content\b[^>\n]*>\n?")
EDITS = {"Edit", "MultiEdit", "Write", "NotebookEdit"}
OTHER_LINES = re.compile(rb'\{"type":"(?!user"|assistant"|attachment"|system")')


class NoTalk(Exception):
    """There is no record that is hers for certain."""


class Changed(Exception):
    """The place that was asked for is not in this record."""


@dataclass
class Work:
    id: str
    at_ms: int
    place: int
    steps: list[dict] = field(default_factory=list)
    kinds: list[tuple[str, str]] = field(default_factory=list)   # of each step: read, edited, ran or other, and the file
    calls: dict[str, dict] = field(default_factory=dict)

    def add(self, call: dict) -> None:
        tool, given = str(call.get("name", "")), call.get("input")
        given = given if isinstance(given, dict) else {}
        path = next((v for k in ("file_path", "notebook_path") if isinstance(v := given.get(k), str)), "")
        self.kinds.append(("read" if tool == "Read" else "edited" if tool in EDITS else "ran" if tool == "Bash" else "other", path))
        said = next((v for k in ("description", "command", "pattern", "query", "url") if isinstance(v := given.get(k), str) and v), "")
        title = clean(os.path.basename(path) or said.strip().split("\n")[0])[:TITLE_MAX]
        step = {"tool": clean(tool)[:TITLE_MAX], "title": title, "ok": None}
        self.steps.append(step)
        self.calls[str(call.get("id"))] = step

    def told(self) -> dict:
        # What somebody said No to has read, changed and run nothing.
        done = [kind for kind, step in zip(self.kinds, self.steps, strict=True) if not step.get("refused")]
        files = {name: len({path for kind, path in done if kind == name}) for name in ("read", "edited")}
        count = {name: sum(kind == name for kind, _ in done) for name in ("ran", "other")}
        return {**files, **count, "failed": sum(s["ok"] is False for s in self.steps), "refused": len(self.steps) - len(done),
                "steps": self.steps[-STEPS_MAX:]}


def clean(text: str) -> str:
    return CONTROL.sub("", text)


def record(process: str, home: Path | None = None) -> tuple[Path | None, str]:
    """The file of the agent's talk, and her session. No file: nobody has said anything yet. `process` is KOVAN's word: number and start in microseconds."""
    home = home or Path.home()
    session = note(process, home)["sessionId"]
    found = list((home / ".claude" / "projects").glob(f"*/{session}.jsonl"))
    if len(found) > 1:
        raise NoTalk
    return found[0] if found else None, session


def note(process: str, home: Path | None = None) -> dict:
    """What Claude Code says about herself, when it is said by the process that is meant, or by the one that it has started and waits for."""
    home = home or Path.home()
    pid, started = (int(n) for n in process.split("."))
    if (said := own_note(home, pid, started)) is not None:
        return said
    hers = [one for child, begun in behind(pid, started) if (one := own_note(home, child, begun)) and one.get("kind") == "interactive"]
    if len(hers) != 1:
        raise NoTalk
    return hers[0]


def own_note(home: Path, pid: int, started: int) -> dict | None:
    """None: this process has written none. One that cannot be read or speaks of another is no proof."""
    try:
        with open(home / ".claude" / "sessions" / f"{pid}.json", "rb") as file:
            said = json.loads(file.read(RECORD_MAX))
        session, start = str(said["sessionId"]), str(said["procStart"])
        if said["pid"] != pid or not SESSION.fullmatch(session) or not same_start(pid, started, start):
            raise NoTalk
    except FileNotFoundError:
        return None
    except (OSError, ValueError, LookupError, TypeError):
        raise NoTalk from None
    return said


def same_start(pid: int, started_us: int, said: str) -> bool:
    if said.isdigit():   # Linux: clock ticks since the start of the computer
        stat_line = Path(f"/proc/{pid}/stat").read_text()
        return stat_line.rpartition(")")[2].split()[19] == said
    return calendar.timegm(time.strptime(said, "%a %b %d %H:%M:%S %Y")) == started_us // 1_000_000


def turn(process: str, home: Path | None = None) -> str | None:
    """The turn in which she works now. Her status got its present value when it began, and keeps it to its end; a question
    in between begins a new one. NoTalk when that cannot be read: it does not mean that she has stopped."""
    said = note(process, home)
    try:
        return str(int(said["statusUpdatedAt"])) if said.get("status") == "busy" else None
    except (KeyError, ValueError, TypeError):
        raise NoTalk from None


def failed(path: Path) -> tuple[str, int] | None:
    """The name and the time of the error in which her last turn ended, when nothing has come behind it. Claude Code marks such a word itself, for a
    line that broke as for a sign-in that is over. Her note says `idle` then, as after a good turn."""
    with open(path, "rb") as file:
        size = file.seek(0, os.SEEK_END)
        file.seek(max(0, size - TAIL_MAX))
        end = file.read(TAIL_MAX)
    for line in reversed(end.split(b"\n")):
        if b'"user"' not in line and b'"assistant"' not in line:
            continue
        try:
            row = json.loads(line)
        except ValueError:   # cut at the front
            return None
        if isinstance(row, dict) and row.get("type") in ("user", "assistant") and not row.get("isSidechain") and not row.get("isMeta"):
            return (str(row.get("uuid")), when(row)) if row["type"] == "assistant" and row.get("isApiErrorMessage") is True else None
    return None


TAIL_MAX = 262_144   # of a record, for the last word in it
# The Claude Code with which her key for "send now" was tried: at rest, at work, and in each of her questions, where it must do nothing.
SENDS = {"2.1.346", "2.1.353", "2.1.354", "2.1.356", "2.1.358"}


def sends(process: str, home: Path | None = None) -> bool:
    """Whether ctrl+x ctrl+s sends what stands in her field. Not for certain in a version that nobody has tried, or when the owner has
    keys of his own for it."""
    return note(process, home).get("version") in SENDS and not own_keys(home)


# Ctrl+X and Ctrl+S, alone or in a row of keys. With Shift as well: many terminals send the same for both. "ctrl+shift+k" and "ctrl+space" are others.
OURS = re.compile(r"(?:ctrl|control)[+-](?:shift[+-])?[xs](?![a-z0-9])|sendnow")


def own_keys(home: Path | None = None) -> bool:
    """Whether the owner has, or may have, keys of his own for what we press."""
    try:
        own = ((home or Path.home()) / ".claude" / "keybindings.json").read_text().lower()
    except FileNotFoundError:
        return False
    except (OSError, ValueError):
        return True
    return OURS.search(own) is not None


# What waits can lie far back, behind all that she has read since. Of 7,306 real ones that she took at last 1,114 lay further back than
# TAIL_MAX and the furthest 28 MB. Whatever is further back than this was taken long ago. It takes a tenth of a second.
QUEUE_MAX = 64 * 1024 * 1024


def queue(path: Path | None, most: int = TAIL_MAX) -> list[dict] | None:
    """Every change of what was written to her while she works, the oldest first, as far as the end of her record has them. None: it cannot be
    read."""
    if path is None:
        return []
    found = []
    with open(path, "rb") as file:
        size = file.seek(0, os.SEEK_END)
        if size > most:
            file.seek(size - most)
            file.readline()   # cut at the front
        else:
            file.seek(0)
        for line in file:
            if b'"queue-operation"' in line:
                try:
                    row = json.loads(line)
                except ValueError:   # she is writing it
                    return None
                if isinstance(row, dict) and row.get("type") == "queue-operation":
                    found.append(row)
    return found


def queued(path: Path | None) -> list[str] | None:
    """What was written to her and what she has not read yet. None: nobody knows."""
    changes, waits = queue(path, QUEUE_MAX), []
    if changes is None:
        return None
    for row in changes:
        what, text = row.get("operation"), str(row.get("content", ""))
        if what == "enqueue":
            waits.append(text)
        elif what == "dequeue":
            del waits[:1]
        elif what in ("remove", "popAll"):
            if text in waits:
                waits.remove(text)
        else:   # a word of tomorrow
            return None
    return waits


def messages(waits: list[str] | None) -> int | None:
    """How many of them somebody has written. The others are notices of her own, that a command behind her has ended."""
    return None if waits is None else sum(not text.lstrip().startswith("<task-notification>") for text in waits)


def given(path: Path | None, text: str, since_ms: int) -> bool:
    """Whether this very text has come into her queue since then, and not one that has it as a part: a notice of hers has many short words
    in it. Claude Code sets marks around a long one."""
    words = "".join(text.split())
    return any(row.get("operation") == "enqueue" and when(row) >= since_ms and words == "".join(PASTED.sub("", str(row.get("content", ""))).split())
               for row in queue(path) or [])


CALLS_MAX = 2_097_152   # of a record, for a call of hers and its result


def done(path: Path | None, tool: str, given, since_ms: int) -> bool:
    """Whether her record has the result of this very call, and from after this moment. False also when nobody can say."""
    if path is None:
        return False
    calls, results = {}, {}
    try:
        with open(os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC), "rb") as file:
            file.seek(max(0, file.seek(0, os.SEEK_END) - CALLS_MAX))
            for line in file:
                if b'"tool_use' not in line and b'"tool_result"' not in line:
                    continue
                with contextlib.suppress(ValueError, LookupError, TypeError, AttributeError):
                    row = json.loads(line)
                    content = row["message"]["content"]
                    for part in content if isinstance(content, list) and not row.get("isSidechain") else []:
                        if part["type"] == "tool_use" and part["name"] == tool and part["input"] == given:
                            calls[part["id"]] = True
                        elif part["type"] == "tool_result":
                            results[part["tool_use_id"]] = when(row)
    except OSError:
        return False
    # The same call twice, and one of them without a result: it can be that one.
    return all(id in results for id in calls) and any(results[id] > since_ms for id in calls)


HEAD_MAX = 65_536   # of the first line, when it is longer


def empty(session: str) -> str:
    """The source of a talk in which nobody has said anything yet. With the first word comes a file, and that is another source."""
    return hashlib.sha256(session.encode()).hexdigest()[:16]


def page(path: Path | None, session: str, after: str | None = None, before: str | None = None) -> dict:
    if path is None:
        source = empty(session)
        if before is not None or after not in (None, f"{source}-0"):
            raise Changed
        return {"source": source, "cursor": f"{source}-0", "more": False, "doing": None, "items": []}
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC)
    with os.fdopen(fd, "rb") as file:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid():
            raise NoTalk
        # The number of a file alone is no name: Linux gives that of a deleted one to the next. A record only grows, so what
        # it begins with is its own.
        head = file.read(HEAD_MAX)
        head = head[:head.find(b"\n") + 1] if b"\n" in head or len(head) < HEAD_MAX else head
        source = hashlib.sha256(f"{session} {info.st_dev} {info.st_ino} ".encode() + head).hexdigest()[:16]
        if after is not None:
            place = CURSOR.fullmatch(after)
            if not place or place[1] != source:
                raise Changed
            start = int(place[2], 16)
            if not begins(file, start, info.st_size) or info.st_size - start > READ_MAX:
                raise Changed
            items, doing, end = told(lines(file, start, info.st_size), start)
            if len(items) > CATCH_UP:
                end, doing, items = items[CATCH_UP]["place"], None, items[:CATCH_UP]
            more = False
        else:
            last = info.st_size
            if before is not None:
                place = ITEM.fullmatch(before)
                last = int(place[1], 16) if place else -1
                if not begins(file, last, info.st_size):
                    raise Changed
            size, start = READ_FIRST, last
            while True:
                start = max(0, last - size)
                first = start if start == 0 else after_line(file, start, last)
                items, doing, end = told(lines(file, first, last), first)
                if before is not None and doing:   # the item that was asked for follows it, so it is complete
                    items.append(item(doing))
                    doing = None
                if start > 0:   # half a piece of work, perhaps
                    while items and "work" in items[0]:
                        items.pop(0)
                if len(items) > PAGE or start == 0 or size >= READ_MAX:
                    break
                size *= 4
            first = max(0, len(items) - PAGE)
            while first and items[first - 1]["place"] == items[first]["place"]:
                first -= 1   # one line said more than one thing, and `before` begins at a line
            more, items = first > 0 or start > 0, items[first:]
        return {"source": source, "cursor": f"{source}-{end:x}", "more": more, "doing": doing.told() if doing else None,
                "items": [{k: v for k, v in i.items() if k != "place"} for i in items]}


def begins(file, place: int, size: int) -> bool:
    """Whether a line begins there."""
    if not 0 <= place <= size:
        return False
    file.seek(max(0, place - 1))
    return place == 0 or file.read(1) == b"\n"


def after_line(file, start: int, last: int) -> int:
    file.seek(start - 1)
    file.readline(last - start + 1)
    return min(file.tell(), last)


def lines(file, start: int, end: int):
    file.seek(start)
    while start < end:
        line = file.readline(end - start)
        if not line.endswith(b"\n"):
            return   # she is still writing it
        yield start, line
        start += len(line)


def item(work: Work) -> dict:
    return {"id": work.id, "at_ms": work.at_ms, "who": "agent", "work": work.told(), "place": work.place}


def told(rows, start: int) -> tuple[list[dict], Work | None, int]:
    """The items, the work that still goes on, and where the next reading begins: before that work."""
    items, work, end = [], None, start
    for place, line in rows:
        end = place + len(line)
        if OTHER_LINES.match(line):
            continue
        try:
            row = json.loads(line)
        except ValueError:
            continue
        if not isinstance(row, dict) or row.get("isSidechain"):
            continue
        said = list(parts(row))
        for n, (kind, what) in enumerate(said):
            if kind == "call":
                work = work or Work(f"{place:x}-{n}", when(row), place)
                work.add(what)
                continue
            if kind == "result":
                # An answer that comes behind other words changes nothing that was given.
                if work and (step := work.calls.get(str(what.get("tool_use_id")))):
                    step["ok"] = what.get("is_error") is not True
                    if not step["ok"] and len(said) == 1 and never_ran(row):
                        step["refused"] = True
                continue
            if work:
                items.append(item(work))
                work = None
            if kind != "turn":
                text = PASTED.sub("", what) if kind == "me" else what
                text = clean(text.replace("\r\n", "\n").replace("\r", "\n")).strip()
                if text:
                    new = {"id": f"{place:x}-{n}", "at_ms": when(row), "who": kind, "text": text[:TEXT_MAX], "place": place}
                    if kind == "agent":
                        new["cut"] = len(text) > TEXT_MAX
                    elif len(text) > TEXT_MAX:
                        new["cut"] = True
                    items.append(new)
    return items, work, work.place if work else end


BEFORE_IT_RAN = {"permission-rule", "automode-blocked", "automode-unavailable"}


def never_ran(row: dict) -> bool:
    """A person, a rule or a hook said No before the step began. Claude Code marks it; an older one does not, and then it is a step
    that failed. The same mark stands at steps that were cancelled or broken off, and those may have run: only the kinds that are
    known to come before a step count without her word for it, and what is new tomorrow does not."""
    kind, before = row.get("toolDenialKind"), row.get("toolDenialBeforeRun")
    return isinstance(kind, str) and kind != "" and (before is True or before is None and kind in BEFORE_IT_RAN)


def parts(row: dict):
    """What one line of the record says: me, agent, call, result, or turn (something that ends a piece of work)."""
    kind, message = row.get("type"), row.get("message")
    content = message.get("content") if isinstance(message, dict) else None
    if kind == "assistant" and isinstance(content, list):
        if message.get("model") == "<synthetic>" and not row.get("isApiErrorMessage"):
            return
        for block in content:
            if not isinstance(block, dict):
                continue
            if block.get("type") == "text" and isinstance(block.get("text"), str):
                yield "agent", block["text"]
            elif block.get("type") == "tool_use":
                yield "call", block
    elif kind == "user":
        blocks = [b for b in content if isinstance(b, dict)] if isinstance(content, list) else []
        results = [b for b in blocks if b.get("type") == "tool_result"]
        if results:
            for block in results:
                yield "result", block
            return
        text = content if isinstance(content, str) else "\n".join(str(b.get("text", "")) for b in blocks if b.get("type") == "text")
        yield ("me", text) if by_a_person(row, text) else ("turn", "")
    elif kind == "attachment":
        what = row.get("attachment")
        if isinstance(what, dict) and what.get("type") == "queued_command" and isinstance(what.get("prompt"), str):
            if isinstance(what.get("origin"), dict) and what["origin"].get("kind") == "human":
                yield "me", what["prompt"]
    elif kind == "system" and row.get("subtype") == "turn_duration":
        yield "turn", ""


def by_a_person(row: dict, text: str) -> bool:
    if row.get("isMeta") or row.get("isCompactSummary"):
        return False
    origin = row.get("origin")
    if isinstance(origin, dict):
        return origin.get("kind") == "human"
    # An older Claude Code names no origin. What programs wrote there begins with a tag or a bracket.
    return not row.get("promptSource") and not text.lstrip().startswith(("<", "[Request interrupted"))


def when(row: dict) -> int:
    try:
        return int(datetime.fromisoformat(str(row.get("timestamp")).replace("Z", "+00:00")).timestamp() * 1000)
    except ValueError:
        return 0
