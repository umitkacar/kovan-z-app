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
from pathlib import Path

from . import say, talk
from .screen import PaneGone, Screen
from .terminal import Ended

KEPT = 200
OPEN_MAX = 50              # tasks that are not finished
AT_WORK_MAX = 3            # agents that tasks have started and that have one now: a turn costs money
STARTED_MAX = 8            # and with those that only rest
LATE_MS = 24 * 3_600_000   # a sentence of yesterday starts no work
RESULT_MAX = 2_000
PACE_S = 1.5
LOG_END = 400_000
KNOWN_S = 20.0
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
            and not (path + "/").startswith(TEMPORARY) and "/.Trash/" not in path + "/"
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


class Book:
    """The tasks, in one file for the owner only."""

    def __init__(self, folder: Path, clock):
        self.file, self.lock, self.clock = folder / "tasks.json", folder / "tasks.lock", clock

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

    def _write(self, data: dict) -> None:
        closed = [t for t in data["tasks"] if t["state"] not in OPEN]
        gone = {t["id"] for t in closed[:max(0, len(data["tasks"]) - KEPT)]}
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

    def change(self, id: str, was: tuple[str, ...], **new) -> bool:
        """Only when the task still stands as it was read: a person may have taken it back meanwhile."""
        with self.open() as data:
            task = next((t for t in data["tasks"] if t["id"] == id and t["state"] in was), None)
            if task is None:
                return False
            if any(task.get(k) != v for k, v in new.items()):
                if new.get("state", task["state"]) != task["state"]:
                    task["since_ms"] = self.clock()
                task.update(new)
            return True


class Tasks:
    def __init__(self, folder: Path, clock, kovan, store, turns: say.Turns):
        self.book, self.clock, self.kovan, self.store, self.turns = Book(folder, clock), clock, kovan, store, turns
        self.wake, self.over = threading.Event(), threading.Event()
        self.known: tuple[float, dict[str, int]] = (-1e9, {})
        self.claude = shutil.which("claude")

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

    def listed(self, project: str | None) -> list[dict]:
        return [told(t) for t in reversed(self.book.tasks()) if project in (None, project_id(t["folder"]))]

    def add(self, phone: str, id: str, project: str, text: str, agent: dict | None) -> dict:
        folder = next((path for path in self.folders() if project_id(path) == project), None)
        if folder is None or not is_project(folder):
            raise NoProject
        now = self.clock()
        with self.book.open() as data:
            same = next((t for t in data["tasks"] if t["id"] == id), None)
            if same:
                if (same["phone"], same["folder"], same["text"], same["wanted"]) != (phone, folder, text, agent):
                    raise ValueError("the same id for another task")
                return told(same)
            if sum(t["state"] in OPEN for t in data["tasks"]) >= OPEN_MAX:
                raise Full
            task = {"id": id, "phone": phone, "folder": folder, "text": text, "wanted": agent, "agent": agent, "pane": None,
                    "state": "waiting", "why": "busy" if agent else "starting", "made_ms": now, "since_ms": now, "typed_ms": None,
                    "result": None, "result_cut": False}
            data["tasks"].append(task)
        self.wake.set()
        return told(task)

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
            data["tasks"] = [t for t in data["tasks"] if t is not task]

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
        while not self.over.is_set():
            try:
                busy = self.look()
            except Exception as error:   # noqa: BLE001 - one strange task must not end them all
                print(f"kovan-app: tasks: {type(error).__name__}: {error}", file=sys.stderr, flush=True)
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
            elif task["state"] in ("working", "needs_you"):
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
        began = []

        def begin():
            # Between the look and the first key: is it still wanted, and by a phone that is still on the list?
            if self.store.phone(task["phone"]) is None or not self.book.change(
                    id, waiting, state="typing", why=None, agent=agent, typed_ms=self.clock()):
                raise say.NotReady("dropped")
            began.append(True)
        try:
            with self.turns.of(agent["pin"], ("task", id)):
                took = self.kovan.speaker(agent["pin"], agent["process"]).say(task["text"], begin)
            self.book.change(id, ("typing",), **({"state": "working"} if took else {"state": "unknown", "why": "uncertain"}))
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
        with self.book.open(write=False) as data:
            started = {(one["server"], one["pane"]) for one in data["started"]}
        for row, process, note in self.agents():
            if (".".join(row["pin_text"].split(".")[:2]), row["pane"]) in started and note.get("cwd") == task["folder"] \
                    and note.get("status") in say.READY and process not in taken and row["pane"] not in reserved \
                    and row.get("state") != "blocked" and self._only_tasks(process):
                return {"pin": row["pin_text"], "process": process, "name": str(row.get("session", ""))}
        self._start(task)
        return None

    def _only_tasks(self, process: str) -> bool:
        """Whether the last word in her talk came from a task, or nobody has said anything yet."""
        try:
            said = [i for i in talk.page(*talk.record(process))["items"] if i["who"] == "me"]
        except (talk.NoTalk, OSError):
            return False
        ours = {say.mark(t["text"]) for t in self.book.tasks() if t["agent"] and t["agent"]["process"] == process}
        return not said or say.mark(said[-1].get("text", "")) in ours

    def _started(self, task: dict) -> dict | None:
        """The agent that was started for this task, once she can take it."""
        rows = [row for row in self.kovan.panes() if row["pane"] == task["pane"]]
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
        """A new Claude Code in the folder, in a session of her own, with her owner's settings and nothing else."""
        screen = Screen(self.kovan.program, self.kovan.route())
        if self.claude is None:
            self.book.change(task["id"], ("waiting",), state="unknown", why="refused")
            return
        if not is_project(task["folder"]):
            self.book.change(task["id"], ("waiting",), state="unknown", why="ended")
            return
        server = screen._run("display-message", "-p", "#{pid}.#{start_time}").strip()
        there = set(screen._run("list-panes", "-a", "-F", "#{pane_id}").split())
        with self.book.open() as data:
            data["started"] = [one for one in data["started"] if one["server"] == server and one["pane"] in there]
            at_work = {t["pane"] for t in data["tasks"] if t["state"] in OPEN and t["pane"]} | {
                f"%{t['agent']['pin'].split('.')[4]}" for t in data["tasks"] if t["state"] in OPEN and t["agent"] and not t["wanted"]}
            full = len(at_work) >= AT_WORK_MAX or len(data["started"]) >= STARTED_MAX
        if full:
            self.book.change(task["id"], ("waiting",), why="full")
            return
        base = "kovan-" + (re.sub(r"[^A-Za-z0-9_-]+", "-", os.path.basename(task["folder"])).strip("-")[:30] or "task")
        names = set(screen._run("list-sessions", "-F", "#{session_name}").split("\n"))
        name = next(n for n in (base, *(f"{base}-{k}" for k in range(2, 1000))) if n not in names)
        # In one step with the word in the book. A host that is killed just between the two leaves an agent without a task.
        with self.book.open() as data:
            mine = next((t for t in data["tasks"] if t["id"] == task["id"] and t["state"] == "waiting" and not t["pane"]), None)
            if mine is None:
                return
            pane = screen._run("new-session", "-d", "-P", "-F", "#{pane_id}", "-s", name, "-x", "120", "-y", "34",
                               "-c", task["folder"], shlex.quote(self.claude)).strip()
            mine.update(pane=pane, why="starting")
            data["started"].append({"server": server, "pane": pane})

    def _follow(self, task: dict) -> None:
        """Reads from her own note what has become of the text."""
        id, process, now = task["id"], task["agent"]["process"], ("working", "needs_you")
        try:
            self.kovan.reached(task["agent"]["pin"], process)
            note = talk.note(process)
        except Ended as end:
            if end.why in ("agent_ended", "changed"):
                self.book.change(id, now, state="unknown", why="ended", **self._result(task))
            return
        except talk.NoTalk:
            return
        status = note.get("status")
        if status == "waiting":
            self.book.change(id, now, state="needs_you")
        elif status == "busy":
            self.book.change(id, now, state="working")
        elif status in say.READY and type(note.get("statusUpdatedAt")) is int and note["statusUpdatedAt"] > task["typed_ms"]:
            self.book.change(id, now, state="done", **self._result(task))

    def _result(self, task: dict) -> dict:
        """The last thing that she said after this text and before the next one."""
        with contextlib.suppress(talk.NoTalk, talk.Changed, OSError):
            items = talk.page(*talk.record(task["agent"]["process"]))["items"]
            mine = [n for n, i in enumerate(items) if i["who"] == "me" and say.mark(i.get("text", "")) == say.mark(task["text"])
                    and i["at_ms"] >= task["typed_ms"] - 2_000]
            if mine:
                rest = items[mine[0] + 1:]
                end = next((n for n, i in enumerate(rest) if i["who"] == "me"), len(rest))
                words = [i["text"] for i in rest[:end] if i.get("text")]
                if words:
                    return {"result": words[-1][:RESULT_MAX], "result_cut": len(words[-1]) > RESULT_MAX}
        return {}


def told(task: dict) -> dict:
    """A task as a phone gets it: no path, and `typing` is still waiting."""
    typing = task["state"] == "typing"
    return {"id": task["id"], "project": project_id(task["folder"]), "text": task["text"], "agent": task["agent"] or task.get("begins"),
            "state": "waiting" if typing else task["state"], "why": "busy" if typing else task["why"], "made_ms": task["made_ms"],
            "since_ms": task["since_ms"], "result": task["result"], "result_cut": task["result_cut"]}
