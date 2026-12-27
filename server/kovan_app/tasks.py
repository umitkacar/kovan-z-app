"""Projects and tasks. A project is a folder in which Claude Code has worked, a task is one text for an agent.

Nobody keeps a board: what a task does is read from what the agent does. A task that waits is typed later, by the rules of
`say`: never into a question or a draft, and once. Right before it, the phone that gave it must still be on the list."""

from __future__ import annotations

import contextlib
import fcntl
import hashlib
import json
import os
import re
import shlex
import shutil
import stat
import subprocess
import sys
import threading
import time
import unicodedata
from pathlib import Path

from . import say, talk
from .files import Files, NoFile
from .kovan import KovanError, is_claude_code
from .screen import PaneGone, Screen
from .terminal import Ended

KEPT = 200
FORGOTTEN_MAX = 1_000
OPEN_MAX = 50              # tasks that are not finished
AT_WORK_MAX = 3            # agents that tasks have started and that have one now: a turn costs money
STARTED_MAX = 8            # and with those that only rest, or that a phone has started without a task
BEGINNING_MS = 10_000
OPENED_KEPT = 200          # whose ids are remembered
NAMED_S = 3.0              # so long a new agent may take to be named in the answer
LATE_MS = 24 * 3_600_000   # a sentence of yesterday starts no work
RESULT_MAX = 2_000
TALK_PAGES = 20
PACE_S = 1.5
LOG_END = 400_000
KNOWN_S = 20.0
SETTLED_MS = 1_000         # so long she rests before what stands last in her record is taken for her last words
SILENT_MS = 5_000          # and before a turn is over in which no words stand last
TEMPORARY = ("/tmp/", "/private/", "/var/", "/dev/", "/proc/")
OPEN = ("waiting", "typing", "working", "needs_you")
# Modes in which Claude Code asks before she changes something, and rules that take the question away for a whole tool.
ASKING = {None, "default", "manual", "plan"}
BROAD = re.compile(r"\s*(?:\*|(?:Bash|Edit|MultiEdit|Write|NotebookEdit)\s*(?:\(\s*(?::?\*+)?\s*\))?)\s*")
# Rules that may come to the same: a path of nothing but roots and stars, any command, or one that runs other commands.
WIDE = re.compile(r"\s*(?:(?:Edit|MultiEdit|Write|NotebookEdit)\s*\(\s*[~/.*]+\s*\)|Bash\s*\(\s*(?:\*|(?:[^\s:)]*/)?(?:"
                  r"(?:ba|z|da|k|fi|c|tc)?sh|python[\d.]*|node|deno|bun|perl|ruby|php|osascript|env|sudo|doas|xargs|eval|exec|"
                  r"command|nohup|time|npx|uvx?|ssh)(?![\w-])).*)", re.S)
SETTINGS_MAX = 1 << 20
MANAGED = (Path("/Library/Application Support/ClaudeCode"), Path("/etc/claude-code"))


class NoProject(Exception):
    pass


class NoClaude(Exception):
    """The host has not found a Claude Code, so nothing was started and nothing will be."""


class Begun(Exception):
    """She has it already, or it is not finished yet."""


class Full(Exception):
    """Too many tasks are open."""


def project_id(path: str) -> str:
    return hashlib.sha256(path.encode()).hexdigest()[:16]


def is_project(path: str) -> bool:
    """A real folder of this user, by its own name: a link in its place could lead anywhere."""
    try:
        info = os.lstat(path)
        return stat.S_ISDIR(info.st_mode) and info.st_uid == os.getuid() and os.path.realpath(path) == path \
            and not (path + "/").startswith(TEMPORARY) and "/.Trash/" not in path + "/" and os.access(path, os.X_OK)
    except (OSError, ValueError):
        return False


def folders(home: Path | None = None) -> dict[str, int]:
    """Every folder that Claude Code's own records name, with the time of its last use."""
    home, found = home or Path.home(), {}
    for note in (home / ".claude" / "sessions").glob("*.json"):
        with contextlib.suppress(OSError, ValueError, KeyError, TypeError):
            said = json.loads(note.read_bytes()[:talk.RECORD_MAX])
            found[str(said["cwd"])] = int(note.stat().st_mtime * 1000)
    for place in (home / ".claude" / "projects").glob("*"):
        with contextlib.suppress(OSError, ValueError):
            newest = max(((log.stat().st_mtime, log) for log in place.glob("*.jsonl")), default=None)
            if newest is None:
                continue
            with open(newest[1], "rb") as file:
                file.seek(max(0, os.fstat(file.fileno()).st_size - LOG_END))
                named = re.findall(rb'"cwd":\s*("(?:[^"\\]|\\.)*")', file.read())
            if named:
                path = json.loads(named[-1])
                found[path] = max(found.get(path, 0), int(newest[0] * 1000))
    return {path: at for path, at in found.items() if is_project(path)}


def asks(path: str, home: Path | None = None) -> bool | None:
    """Whether a NEW agent asks there before she changes something, by her owner's settings. None: nobody can tell. True is
    said only when nothing speaks against it, because the person counts on the question."""
    mode, sure = None, not any(folder.exists() for folder in MANAGED)
    for file in ((home or Path.home()) / ".claude" / "settings.json", Path(path) / ".claude" / "settings.json",
                 Path(path) / ".claude" / "settings.local.json"):
        try:
            its = file.stat()
            if not stat.S_ISREG(its.st_mode) or its.st_size > SETTINGS_MAX:
                raise ValueError("no settings")
            said = json.loads(file.read_text())
            rules, sandbox = said.get("permissions") or {}, said.get("sandbox") or {}
            allow, its_mode = rules.get("allow") or [], rules.get("defaultMode", mode)
            if any(BROAD.fullmatch(rule) for rule in allow) or sandbox.get("autoAllowBashIfSandboxed"):
                return False
            if not isinstance(allow, list) or not isinstance(its_mode, str | None) or any(WIDE.fullmatch(rule) for rule in allow):
                sure = False
            mode = its_mode if isinstance(its_mode, str) else mode
        except FileNotFoundError:
            continue
        except (OSError, ValueError, AttributeError, TypeError, RecursionError):
            sure = False   # a folder from somewhere else can bring any file: it counts for this project alone
    return False if mode not in ASKING else True if sure else None

# No backslash and no "!" in it: fish and tcsh read those also within single quotes.
GOES_IN = """'cd "$KOVAN_APP_FOLDER" && unset KOVAN_APP_FOLDER && exec "$0"'"""


class Book:
    """The tasks, or what else waits like them, in one file for the owner only."""

    def __init__(self, folder: Path, clock, name: str = "tasks", shortens: bool = True, *, is_paired=None):
        self.is_paired = is_paired
        self.shortens = shortens   # throws the oldest closed ones away above KEPT. Else its owner does that, and remembers their ids
        self.file, self.lock, self.clock = folder / f"{name}.json", folder / f"{name}.lock", clock

    @contextlib.contextmanager
    def open(self, write: bool = True):
        fd = os.open(self.lock, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            try:
                data = json.loads(self.file.read_text())
            except FileNotFoundError:
                data = {"tasks": [], "started": []}
            before = json.dumps(data)
            yield data
            if write and json.dumps(data) != before:
                self._write(data)
        finally:
            os.close(fd)

    def remember(self, data: dict, task: dict) -> None:
        """Keep only a receipt, in the same write that removes the task."""
        # A task may leave the list long after its phone was revoked. Check under the book lock.
        if self.is_paired is not None and not self.is_paired(task["phone"]):
            return
        receipt = {key: task.get(key) for key in ("id", "phone", "state", "why", "typed_ms", "made_ms", "since_ms")}
        if task["state"] == "waiting":
            receipt.update(state="unknown", why="dropped", typed_ms=None)
        data.setdefault("forgotten", []).append(receipt)

    def _write(self, data: dict) -> None:
        closed = [t for t in data["tasks"] if self.shortens and t["state"] not in OPEN]
        removed = closed[:max(0, len(data["tasks"]) - KEPT)]
        for task in removed:
            self.remember(data, task)
        if self.shortens and "forgotten" in data:
            data["forgotten"] = data["forgotten"][-FORGOTTEN_MAX:]
        gone = {t["id"] for t in removed}
        data["tasks"] = [t for t in data["tasks"] if t["id"] not in gone]
        tmp = self.file.with_suffix(".tmp")
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as out:
            json.dump(data, out, ensure_ascii=False)
            out.flush()
            os.fsync(fd)
        os.replace(tmp, self.file)

    def tasks(self) -> list[dict]:
        with self.open(write=False) as data:
            return data["tasks"]

    def change(self, id: str, was: tuple[str, ...], phone: str | None = None, **new) -> bool:
        """Only when the task still stands as it was read: a person may have taken it back meanwhile. `phone`: where two phones may have
        given the same id. A task's id is there once, whoever gave it."""
        with self.open() as data:
            task = next((t for t in data["tasks"] if t["id"] == id and t["state"] in was and (phone is None or t["phone"] == phone)), None)
            if task is None:
                return False
            if any(task.get(k) != v for k, v in new.items()):
                if new.get("state", task["state"]) != task["state"]:
                    task["since_ms"] = self.clock()
                task.update(new)
            return True


def forget_phone(folder: Path, clock, phone: str) -> None:
    """Release the receipts of a revoked phone. The tasks themselves belong to the computer."""
    with Book(folder, clock, shortens=False).open() as data:
        if "forgotten" in data:
            data["forgotten"] = [r for r in data["forgotten"] if r["phone"] != phone]


def last_ms(note: dict) -> int:
    """When something last happened to her. A turn of some milliseconds ends without a new time of her status: then only the
    time at which the text came says that there was one."""
    return max((note[k] for k in ("statusUpdatedAt", "promptedAt") if type(note.get(k)) is int), default=-1)


def place(row: dict) -> tuple[str, str]:
    """The terminal server and the pane. A server that begins anew gives the same numbers to other panes."""
    return ".".join(row["pin_text"].split(".")[:2]), row["pane"]


def at_work(tasks: list[dict]) -> set[str]:
    """Count a reserved pane and its agent once. A task directed to a specific agent is outside the pool."""
    return {t["pane"] for t in tasks if t["state"] in OPEN and t["pane"]} | {
        f"%{t['agent']['pin'].split('.')[4]}" for t in tasks if t["state"] in OPEN and t["agent"] and not t["wanted"]}


def running(data: dict, server: str, there: set[str], now_ms: int) -> int:
    """How many agents that a task or a phone has started still run, with those that are being started in this moment."""
    data["started"] = [one for one in data["started"] if one["server"] == server and one["pane"] in there]
    return len(data["started"]) + sum(one["server"] == server and (one["pane"] in there or (
        one["pane"] is None and now_ms - one["at_ms"] < BEGINNING_MS)) for one in data.get("opened", []))


def talk_window(process: str, since: int | None = None) -> tuple[list[dict], bool, bool]:
    """Items in time order, work still in progress, and whether older history was left unread.
    With no time limit we need only the most recent words of the person.
    """
    path, session = talk.record(process)
    page = talk.page(path, session)
    source, doing = page["source"], bool(page["doing"])
    pages = []
    for number in range(TALK_PAGES):
        items = page["items"]
        pages.append(items)
        if not page["more"] or not items:
            break
        if since is None:
            if any(item["who"] == "me" for item in items):
                break
        elif items[0]["at_ms"] < since:
            break
        if number + 1 < TALK_PAGES:
            page = talk.page(path, session, before=items[0]["id"])
            if page["source"] != source:
                raise talk.Changed
    return [item for part in reversed(pages) for item in part], doing, page["more"]


class Tasks:
    def __init__(self, folder: Path, clock, kovan, store, turns: say.Turns, files: Files):
        self.book = Book(folder, clock, is_paired=lambda phone: store.phone(phone) is not None)
        self.clock, self.kovan, self.store, self.turns = clock, kovan, store, turns
        self.wake, self.over = threading.Event(), threading.Event()
        self.known: tuple[float, dict[str, int]] = (-1e9, {})
        self.first = threading.Lock()   # KOVAN is begun once, however many ask in the same moment
        self.claude = shutil.which("claude")
        self.files = files
        files.waited = self._files_that_wait

    # What a phone asks

    def folders(self, fresh: bool = False) -> dict[str, int]:
        if fresh or time.monotonic() - self.known[0] > KNOWN_S:
            self.known = time.monotonic(), folders()
        return self.known[1]

    def projects(self) -> list[dict]:
        home = str(Path.home())
        at_work: dict[str, int] = {}
        for _, _, note in self.agents():
            at_work[str(note.get("cwd"))] = at_work.get(str(note.get("cwd")), 0) + 1
        return [{"id": project_id(path), "name": os.path.basename(path) or path, "agents": at_work.get(path, 0), "last_ms": at,
                 "where": "~" + path[len(home):] if (path + "/").startswith(home + "/") else path, "asks": asks(path)}
                for path, at in sorted(self.folders().items(), key=lambda one: -one[1])]

    def listed(self, project: str | None, phone: str | None = None) -> list[dict]:
        return [told(t, phone) for t in reversed(self.book.tasks()) if project in (None, project_id(t["folder"]))]

    def has(self, id: str) -> bool:
        with self.book.open(write=False) as data:
            return any(t["id"] == id for t in data["tasks"]) or any(t["id"] == id for t in data.get("forgotten", []))

    def forgotten(self, phone: str, id: str, project: str, text: str) -> dict | None:
        with self.book.open(write=False) as data:
            return receipt_for(data, phone, id, project, text)

    def _files_that_wait(self) -> set[tuple[str, str]]:
        return {(t["phone"], id) for t in self.book.tasks() if t["state"] in ("waiting", "typing") for id in t.get("files", [])}

    def add(self, phone: str, id: str, project: str, text: str, agent: dict | None, files: list[str] = ()) -> dict:
        with self.book.open(write=False) as data:
            if receipt := receipt_for(data, phone, id, project, text):
                return receipt
            current = data["tasks"]
        folder = next((path for path in self.folders() if project_id(path) == project), None)
        if folder is None or not is_project(folder):
            raise NoProject
        now, given = self.clock(), (phone, folder, text, agent, list(files))

        def same(all: list[dict]) -> dict | None:
            one = next((t for t in all if t["id"] == id), None)
            if one and (one["phone"], one["folder"], one["text"], one["wanted"], one.get("files", [])) != given:
                raise ValueError("the same id for another task")
            return told(one, phone) if one else None
        # The same id again is the same task, also when its files have gone meanwhile.
        if there := same(current):
            return there
        if agent is None and self.claude is None:
            raise NoClaude
        with self.files.held_for(phone, files) if files else contextlib.nullcontext():
            its = {"files": list(files), "line": self.files.line(phone, files), "named": self.files.named(phone, files)} if files else {}
            say.checked(typed({"text": text, **its}))
            task = self._write_down(now, id, given, its, same)
        self.wake.set()
        return task

    def _write_down(self, now: int, id: str, given: tuple, its: dict, same) -> dict:
        phone, folder, text, agent, _ = given
        session = in_talk(agent["process"]) if agent else None
        with self.book.open() as data:
            # Another phone may have removed it while the files were being checked.
            if there := receipt_for(data, phone, id, project_id(folder), text) or same(data["tasks"]):
                return there
            if sum(t["state"] in OPEN for t in data["tasks"]) >= OPEN_MAX:
                raise Full
            task = {"id": id, "phone": phone, "folder": folder, "text": text, "wanted": agent, "agent": agent, "pane": None,
                    "state": "waiting", "why": "busy" if agent else "starting", "made_ms": now, "since_ms": now, "typed_ms": None,
                    "result": None, "result_cut": False, "session": session, **its}
            data["tasks"].append(task)
        return told(task, phone)

    def new_agent(self, phone: str, id: str, project: str) -> dict | None:
        """A new Claude Code for the person: no task goes to her by itself. None: nobody can name her yet, or no more. The word
        stands in the book before she is started, so a host that falls in between never starts a second one."""
        with self.book.open() as data:
            same = next((one for one in data.setdefault("opened", []) if (one["phone"], one["id"]) == (phone, id)), None)
            if same and project_id(same["folder"]) != project:
                raise ValueError("the same id for another folder")
            if not same:
                if self.claude is None:
                    raise NoClaude
                folder = next((path for path in self.folders() if project_id(path) == project), None)
                if folder is None or not is_project(folder):
                    raise NoProject
                server, there = self._there()
                if running(data, server, there, self.clock()) >= STARTED_MAX:
                    raise Full
                data["opened"] = [*data["opened"][-OPENED_KEPT:], {"id": id, "phone": phone, "folder": folder, "server": server,
                                                                  "pane": None, "at_ms": self.clock()}]
        if not same:
            try:
                if not server:
                    server = self._begun()
                    with self.book.open() as data:
                        next(one for one in data["opened"] if (one["phone"], one["id"]) == (phone, id))["server"] = server
                pane = self._launch(folder)
            except (KovanError, PaneGone):   # a clear no: nobody was started, and the same id may try again
                with self.book.open() as data:
                    data["opened"] = [one for one in data["opened"] if (one["phone"], one["id"]) != (phone, id)]
                raise
            with self.book.open() as data:
                same = next(one for one in data["opened"] if (one["phone"], one["id"]) == (phone, id))
                same["pane"] = pane
        with contextlib.suppress(KovanError):   # she has been started: whoever cannot name her does not say that it failed
            return self._named(same)
        return None

    def _named(self, one: dict) -> dict | None:
        end = time.monotonic() + NAMED_S
        while one["pane"]:
            row = next((row for row in self.kovan.panes() if row["pane"] == one["pane"] and row["pin_text"].startswith(f"{one['server']}.")), None)
            if row and row["process_text"] and (row.get("agent") or is_claude_code(row["process_text"])):
                return {"pin": row["pin_text"], "process": row["process_text"], "name": str(row.get("session", ""))}
            if row is None or time.monotonic() > end:
                break
            time.sleep(0.1)
        return None

    def _there(self) -> tuple[str, set[str]]:
        """The terminal server and its panes now, or "" and none when KOVAN has no session at all."""
        screen = Screen(self.kovan.program, self.kovan.route())
        for last in (False, True):
            try:
                return screen._run("display-message", "-p", "#{pid}.#{start_time}").strip(), \
                    set(screen._run("list-panes", "-a", "-F", "#{pane_id}").split())
            except PaneGone:
                if self.kovan.empty():
                    return "", set()
                if last:   # the first time another wish may have begun it between the two questions
                    raise
        raise AssertionError("the loop answers or raises")

    def _begun(self) -> str:
        """The terminal server, begun now when there is none."""
        with self.first:
            if not self._there()[0]:
                self.kovan.begin()
            server = self._there()[0]
        if not server:
            raise KovanError("kovan did not start")
        return server

    def _launch(self, folder: str) -> str:
        """A new Claude Code in the folder, in a session of her own, with her owner's settings and nothing else. Her window has the name of the
        folder: a phone shows it as hers, and without one a terminal takes that of the program's file, which is a number."""
        screen = Screen(self.kovan.program, self.kovan.route())
        base = "kovan-" + (re.sub(r"[^A-Za-z0-9_-]+", "-", os.path.basename(folder)).strip("-")[:30] or "task")
        # People read this one, so it keeps their letters, each in one piece. "#" would be a word of the terminal's own, and a ";" at the end
        # that of its command.
        title = unicodedata.normalize("NFC", os.path.basename(folder))
        title = " ".join(re.sub(rf"{say.NOT_WRITING.pattern}|[#;]", " ", title).split())[:30].strip() or base.removeprefix("kovan-")
        # She goes into the folder herself, or nobody begins. A terminal server whose own folder has been deleted goes into none, not even
        # into that of the client, and says nothing. The person's own shell reads this command, and each shell has quotes of its own: so it is
        # the same for every folder, and the folder comes beside it. With the "/" none ends with ";", the end of a command for the terminal.
        begin = f"exec /bin/sh -c {GOES_IN} {shlex.quote(self.claude)}"
        taken = set(screen._run("list-sessions", "-F", "#{session_name}").split("\n"))
        for name in (base, *(f"{base}-{k}" for k in range(2, 1000))):
            if name in taken:
                continue
            try:
                return screen._run("new-session", "-d", "-P", "-F", "#{pane_id}", "-s", name, "-n", title + name.removeprefix(base), "-x", "120", "-y", "34",
                                   "-e", f"KOVAN_APP_FOLDER={folder}/", begin, folder=folder).strip()
            except OSError as error:   # the folder is gone or closed. Nobody is started elsewhere
                raise PaneGone("no folder") from error
            except PaneGone as error:
                if not str(error).startswith("duplicate session"):   # else somebody has taken the name since then
                    raise
        raise KovanError("no name is left for a new agent")

    def drop(self, id: str) -> None:
        """Takes back a task that nobody has begun."""
        self._remove(id, ("waiting",))

    def forget(self, id: str) -> None:
        """Takes away a finished task, with its text and its result."""
        self._remove(id, ("done", "unknown"))

    def _remove(self, id: str, states: tuple[str, ...]) -> None:
        with self.book.open() as data:
            task = next((t for t in data["tasks"] if t["id"] == id), None)
            if task and task["state"] not in states:
                raise Begun
            if task:
                self.book.remember(data, task)
                data["tasks"].remove(task)

    # What the host does meanwhile

    def start(self) -> None:
        with self.book.open() as data:
            for task in data["tasks"]:
                if task["state"] == "typing":   # the host stopped behind the word on the disk: perhaps she has the text
                    task.update(state="unknown", why="uncertain", since_ms=self.clock())
        threading.Thread(target=self._run, name="kovan-app-tasks", daemon=True).start()

    def close(self) -> None:
        self.over.set()
        self.wake.set()

    def _run(self) -> None:
        said = None
        while not self.over.is_set():
            try:
                busy, said = self.look(), None
            except Exception as error:   # noqa: BLE001 - one strange task must not end them all
                if said != (said := f"{type(error).__name__}: {error}"):   # once, and not for as long as a task waits
                    print(f"kovan-app: tasks: {said}", file=sys.stderr, flush=True)
                busy = True
            self.wake.wait(PACE_S if busy else 30)
            self.wake.clear()

    def look(self) -> bool:
        """One look at every open task, the oldest first. False: there is none."""
        open_tasks = [t for t in self.book.tasks() if t["state"] in OPEN]
        for task in open_tasks:
            if self.over.is_set():
                break
            if task["state"] == "waiting":
                self._give(task)
            elif task["state"] == "typing":   # the disk was full when that ended, for only this thread types: perhaps she has the text
                self.book.change(task["id"], ("typing",), state="unknown", why="uncertain")
            else:
                self._follow(task)
        return bool(open_tasks)

    def agents(self) -> list[tuple[dict, str, dict]]:
        """(pane, process, note) of every Claude Code that runs here."""
        found = []
        for row in self.kovan.panes():
            process = row["process_text"]
            with contextlib.suppress(talk.NoTalk):
                if process:
                    found.append((row, process, talk.note(process)))
        return found

    def _give(self, task: dict) -> None:
        id, waiting = task["id"], ("waiting",)
        if self.store.phone(task["phone"]) is None:   # a lost phone gives no orders any more
            with contextlib.suppress(Begun):
                self.drop(id)
            return
        if self.clock() - task["made_ms"] > LATE_MS:
            self.book.change(id, waiting, state="unknown", why="late")
            return
        agent = task["agent"] or self._find(task)
        if agent is None:
            return

        def over() -> bool:
            """A person has named her in one talk, and she is in another one now (/clear, /resume). The words were not written for it."""
            return task.get("session") is not None and in_talk(agent["process"]) not in (None, task["session"])
        if over():
            self.book.change(id, waiting, state="unknown", why="cleared")
            return
        began, files = [], task.get("files", [])

        def begin():
            if files:
                self.files.here(task["phone"], files)
            # Between the look and the first key: is it still wanted, and by a phone that is still on the list?
            if over() or self.store.phone(task["phone"]) is None or not self.book.change(
                    id, waiting, state="typing", why=None, agent=agent, typed_ms=self.clock(), talk=in_talk(agent["process"])):
                raise say.NotReady("dropped")
            began.append(True)
        try:
            with self.files.held_for(task["phone"], files) if files else contextlib.nullcontext(), \
                    self.turns.of(agent["pin"], ("task", id)):
                took = self.kovan.speaker(agent["pin"], agent["process"]).say(typed(task), begin)
            self.book.change(id, ("typing",), **({"state": "working"} if took else {"state": "unknown", "why": "uncertain"}))
        except NoFile:
            if self.store.phone(task["phone"]) is None:   # taken off the list in this moment, and its files with it
                with contextlib.suppress(Begun):
                    self.drop(id)
            else:   # somebody has taken it out of the folder. Without it the text would be another one
                self.book.change(id, waiting, state="unknown", why="no_file")
        except (say.NotReady, say.Busy) as not_ready:
            if not began:
                why = "draft" if str(not_ready) == "draft" else "busy"
                # An agent that the computer chose may be left for another one; the one that a person named may not.
                self.book.change(id, waiting, why=why, agent=task["wanted"])
        except (Ended, say.Closed, PaneGone, OSError, subprocess.SubprocessError, RuntimeError) as error:
            if began:
                self.book.change(id, ("typing",), state="unknown", why="uncertain")
            elif isinstance(error, Ended) and error.why in ("agent_ended", "changed"):
                if task["wanted"] or task["pane"]:
                    self.book.change(id, waiting, state="unknown", why="ended")
            elif isinstance(error, Ended):
                self.book.change(id, waiting, state="unknown", why="refused")
            # Anything else passes: the next look tries again, until the task is late.

    def _find(self, task: dict) -> dict | None:
        """An agent that tasks have started in this project, who rests and in whose talk nobody else has said anything. Else a
        new one, or None for now. Never an agent of the person: one who rests may have asked her owner something in plain
        words, and the text would be the answer."""
        others = [t for t in self.book.tasks() if t["state"] in OPEN and t["id"] != task["id"]]
        taken = {t["agent"]["process"] for t in others if t["agent"]}
        reserved = {t["pane"] for t in others}   # started for another task, which has not reached her yet
        if task["pane"]:
            return self._started(task)
        if len(at_work(others)) >= AT_WORK_MAX:
            self.book.change(task["id"], ("waiting",), why="full")
            return None
        started = self._by_tasks()
        for row, process, note in self.agents():
            if place(row) in started and note.get("cwd") == task["folder"] \
                    and note.get("status") in say.READY and process not in taken and row["pane"] not in reserved \
                    and row.get("state") != "blocked" and self._only_tasks(process):
                return {"pin": row["pin_text"], "process": process, "name": str(row.get("session", ""))}
        self._start(task)
        return None

    def _by_tasks(self) -> set[tuple[str, str]]:
        """Where tasks have started an agent: the terminal server and the pane."""
        with self.book.open(write=False) as data:
            return {(one["server"], one["pane"]) for one in data["started"]}

    def _only_tasks(self, process: str) -> bool:
        """Whether the last word in her talk came from a task, or nobody has said anything yet."""
        try:
            items, _, more = talk_window(process)
        except (talk.NoTalk, talk.Changed, OSError):
            return False
        last = next((i for i in reversed(items) if i["who"] == "me"), None)
        if last is None:
            return not more
        ours = {say.mark(typed(t)) for t in self.book.tasks() if t["agent"] and t["agent"]["process"] == process}
        return say.mark(last.get("text", "")) in ours

    def _started(self, task: dict) -> dict | None:
        """The agent that was started for this task, once she can take it."""
        if "server" in task:
            hers = {(task["server"], task["pane"])}
        else:   # begun by an older host, which wrote down the pane alone
            others = {t["pane"] for t in self.book.tasks() if t["state"] in OPEN and t["id"] != task["id"]}
            hers = {one for one in self._by_tasks() if one[1] == task["pane"] and one[1] not in others}
        rows = [row for row in self.kovan.panes() if place(row) in hers]
        if not rows:
            self.book.change(task["id"], ("waiting",), state="unknown", why="ended")
            return None
        row, process = rows[0], rows[0]["process_text"]
        status = None
        with contextlib.suppress(talk.NoTalk):
            status = talk.note(process).get("status") if process else None
        agent = {"pin": row["pin_text"], "process": process, "name": str(row.get("session", ""))} if process else None
        if status in say.READY:
            return agent
        asked = row.get("state") == "blocked" or status == "waiting"
        # Named already, so that a person can go to her terminal and answer.
        self.book.change(task["id"], ("waiting",), why="trust" if asked else "starting", begins=agent)
        return None

    def _start(self, task: dict) -> None:
        if self.claude is None:
            self.book.change(task["id"], ("waiting",), state="unknown", why="refused")
            return
        if not is_project(task["folder"]):
            self.book.change(task["id"], ("waiting",), state="unknown", why="no_project")
            return
        server, there = self._there()
        with self.book.open() as data:
            all = running(data, server, there, self.clock())
            full = len(at_work(data["tasks"])) >= AT_WORK_MAX or all >= STARTED_MAX
        if full:
            self.book.change(task["id"], ("waiting",), why="full")
            return
        server = server or self._begun()
        # In one step with the word in the book. A host that is killed just between the two leaves an agent without a task.
        with self.book.open() as data:
            mine = next((t for t in data["tasks"] if t["id"] == task["id"] and t["state"] == "waiting" and not t["pane"]), None)
            if mine is None:
                return
            pane = self._launch(task["folder"])
            mine.update(pane=pane, server=server, why="starting")
            data["started"].append({"server": server, "pane": pane})

    def _follow(self, task: dict) -> None:
        """Reads from her own note what has become of the text."""
        id, process, now = task["id"], task["agent"]["process"], ("working", "needs_you")
        try:
            self.kovan.reached(task["agent"]["pin"], process)
            note = talk.note(process)
        except Ended as end:
            if end.why in ("agent_ended", "changed"):
                self.book.change(id, now, state="unknown", why="ended", **self._result(task)[0])
            return
        except talk.NoTalk:
            return
        # Her talk has been begun anew (/clear, /resume): in this one nobody knows of the task, and that she rests says nothing about it.
        # Unless the task itself was a command of hers.
        if task.get("talk") and note.get("sessionId") != task["talk"] and not task["text"].startswith("/"):
            self.book.change(id, now, state="unknown", why="cleared")
            return
        status = note.get("status")
        if status == "waiting":
            self.book.change(id, now, state="needs_you")
        elif status == "busy":
            self.book.change(id, now, state="working")
        elif status in say.READY and (last := last_ms(note)) > task["typed_ms"]:
            (result, over), rests = self._result(task), self.clock() - last
            # Her note and her record are two files, and on a busy computer the record comes later. "done" is for ever, so
            # it waits for her last words; but not for long, since a turn can end without any.
            if not 0 <= rests < (SETTLED_MS if over else SILENT_MS):
                self.book.change(id, now, state="done", **result)

    def _result(self, task: dict) -> tuple[dict, bool]:
        """The last thing that she said after this text and before the next one, and whether her turn seems to end there."""
        with contextlib.suppress(talk.NoTalk, talk.Changed, OSError):
            since = task["typed_ms"] - 2_000
            items, doing, more = talk_window(task["agent"]["process"], since)
            wanted = say.mark(typed(task))
            first = next((n for n, item in enumerate(items) if item["who"] == "me"
                          and item["at_ms"] >= since and say.mark(item.get("text", "")) == wanted), None)
            if first is not None:
                rest = items[first + 1:]
            elif more and items and items[0]["at_ms"] >= since and not any(i["who"] == "me" for i in items):
                # The task itself may be beyond the page limit. Never borrow another turn's answer.
                rest = [i for i in items if i["at_ms"] >= task["typed_ms"]]
            else:
                return {}, False
            end = next((n for n, i in enumerate(rest) if i["who"] == "me"), len(rest))
            words = [i["text"] for i in rest[:end] if i.get("text")]
            over = end < len(rest) or bool(words and rest[-1].get("text") and not doing)
            if words:
                return {"result": words[-1][:RESULT_MAX], "result_cut": len(words[-1]) > RESULT_MAX}, over
            return {}, over
        return {}, False


def in_talk(process: str) -> str | None:
    try:
        return talk.note(process)["sessionId"]
    except talk.NoTalk:
        return None


def typed(task: dict) -> str:
    """What she gets: the words, and before them the line that names the files."""
    return f"{task['line']}\n{task['text']}" if task.get("line") else task["text"]


def receipt_for(data: dict, phone: str, id: str, project: str, text: str) -> dict | None:
    """A retry may echo the caller's words. Nothing about the deleted content is stored or restored."""
    receipt = next((r for r in data.get("forgotten", []) if r["id"] == id), None)
    if receipt is None:
        return None
    if receipt["phone"] != phone:
        raise ValueError("the same id for another phone")
    return {"id": id, "project": project, "text": text, "agent": None, "state": receipt["state"], "why": receipt["why"],
            "made_ms": receipt["made_ms"], "mine": True, "since_ms": receipt["since_ms"], "typed": receipt["typed_ms"] is not None,
            "result": None, "result_cut": False, "forgotten": True}


def told(task: dict, phone: str | None) -> dict:
    """A task as this phone gets it: no path, and `typing` is still waiting."""
    typing = task["state"] == "typing"
    return {"id": task["id"], "project": project_id(task["folder"]), "text": task["text"], "agent": task["agent"] or task.get("begins"),
            "state": "waiting" if typing else task["state"], "why": "busy" if typing else task["why"], "made_ms": task["made_ms"],
            "mine": task["phone"] == phone, "since_ms": task["since_ms"], "typed": not typing and task["typed_ms"] is not None, "result": task["result"], "result_cut": task["result_cut"],
            **({"files": task["named"]} if task.get("named") else {})}
