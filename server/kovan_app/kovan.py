"""The only commands the server runs: fixed `kovan` argument lists that read JSON, and the two reading tmux commands
of screen.py. Nothing here types into a pane."""

from __future__ import annotations

import collections
import contextlib
import ctypes
import hashlib
import json
import os
import re
import shutil
import signal
import stat
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path

from . import ask, changes, commands, ended, keys, say, talk
from .alike import alikes
from .ask import in_its_line
from .fit import Fit
from .screen import PaneGone, Screen, core_path
from .terminal import Ended

NAME_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_-]{0,47}")   # KOVAN's rule for a project: 1-48, not starting with '-'; fullmatch only
SESSION_RE = re.compile(r"[^\x00-\x1f\x7f]{1,256}")   # a session has the name that its owner gave: "bahçe", "my garden". KOVAN finds it whole
PANE_RE = re.compile(r"%[0-9]{1,9}")
TIMEOUT_S = 15
VIEW_FLAGS = {"--sight", "--present", "--last"}   # what a phone needs of KOVAN's own view
FOLLOWS = "--follow-pane"                         # the view stays with the pane's first program, whatever runs in it
SHELLS = {"sh", "bash", "dash", "zsh", "fish", "ksh", "mksh", "tcsh", "csh", "nu", "pwsh"}
QUESTION_LINES = 14   # of a waiting agent's screen
OUTPUT_LIMIT = 8 * 1024 * 1024
SESSION_UNAVAILABLE = "KOVAN could not list this session"   # the only text a phone gets for it


# What the terminal core says when no server listens there, both sentences of it. After each start of the computer it is so.
NOBODY = re.compile(r"no server running on |error connecting to .+ \((?:No such file or directory|Connection refused)\)$")
PIN_RE = re.compile(r"[0-9]{1,10}\.[0-9]{1,20}(?:\.[0-9]{1,10}){4}")
PROCESS_RE = re.compile(r"[0-9]{1,10}\.[0-9]{1,20}")


def pin_text(pin: object) -> str | None:
    """KOVAN's own way to write a pin, as `machine-join` takes it."""
    names = ("server", "started", "session", "window", "pane", "pid")
    return ".".join(str(pin[name]) for name in names) if isinstance(pin, dict) and all(name in pin for name in names) else None


def is_shell(row: dict, own_view, program: str | None) -> bool:
    """Whether the program in front is a shell and the pane's own first program. Its terminal stays while others come and go
    in it. Never one of an agent: when she ends, a key for her would reach the shell behind her."""
    process = row.get("process") or {}
    return FOLLOWS in own_view and row.get("kind") == "terminal" and not row.get("agent") \
        and process.get("pid") == row["pin"]["pid"] and os.path.basename(program or "") in SHELLS


def lives(process: str) -> bool:
    """This very process, by its number and its start, and not one that has ended and waits for its parent."""
    pid, started = (int(part) for part in process.split("."))
    if ask.family(pid)[:1] != [(pid, started)]:
        return False
    if sys.platform == "linux":
        with contextlib.suppress(OSError):
            return Path(f"/proc/{pid}/stat").read_text().rpartition(")")[2].split()[0] not in "ZX"
        return False
    return True


def arrived(process: str, text: str, since_ms: int) -> bool:
    """Whether she took a text whose field has not come back: she asks something at once, a command has opened its menu, or
    it was the command that ends her. Her own record or note says it, never the look of her screen."""
    try:
        if text.startswith("/"):
            if not lives(process):
                return True
            note = talk.note(process)
            if note.get("status") == "waiting" and type(note.get("statusUpdatedAt")) is int and note["statusUpdatedAt"] >= since_ms:
                return True
        path, session = talk.record(process)   # a turn that began by itself in that moment has the text in its queue first
        return any(i["who"] == "me" and i["at_ms"] >= since_ms and say.mark(i.get("text", "")) == say.mark(text)
                   for i in talk.page(path, session)["items"]) or talk.given(path, text, since_ms)
    except (talk.NoTalk, talk.Changed, OSError):
        return False


def sends(process: str | None) -> bool:
    try:
        return process is not None and talk.sends(process)
    except talk.NoTalk:
        return False


def queued(process: str) -> list[str] | None:
    try:
        return talk.queued(talk.record(process)[0])
    except (talk.NoTalk, OSError):
        return None


def ask_to_end(process: str) -> None:
    """SIGTERM for this very process and no other that has got its number."""
    pid = int(process.split(".")[0])
    if sys.platform == "linux":   # the descriptor stays with the process, whatever becomes of the number
        try:
            fd = os.pidfd_open(pid)
        except ProcessLookupError:
            raise Ended("agent_ended") from None
        try:
            if not lives(process):
                raise Ended("agent_ended")
            signal.pidfd_send_signal(fd, signal.SIGTERM)
        except ProcessLookupError:
            raise Ended("agent_ended") from None
        finally:
            os.close(fd)
        return
    if not lives(process):
        raise Ended("agent_ended")
    with contextlib.suppress(ProcessLookupError):
        os.kill(pid, signal.SIGTERM)


def moment(process: str) -> str | None:
    """What she does now, in one word that nobody has to understand: at rest, at work, with a question or beside a program of
    hers, since when, and when somebody last wrote to her: a very short turn leaves no trace in her status. Another word means
    that something has happened. Null: she does not say it."""
    try:
        said = talk.note(process)
    except talk.NoTalk:
        return None
    status, since = said.get("status"), said.get("statusUpdatedAt")
    if not isinstance(status, str) or type(since) is not int:
        return None
    return hashlib.sha256(f"{status} {since} {said.get('promptedAt')}".encode()).hexdigest()[:16]


def about_her(process: str | None) -> dict:
    """What a phone needs to close her. `background`: a program that she has started runs on beside her, and ends with her."""
    now, said = moment(process) if process else None, {}
    if now:
        with contextlib.suppress(talk.NoTalk):
            said = talk.note(process)
    folder, home = said.get("cwd"), str(Path.home())
    if isinstance(folder, str):
        folder = "~" + folder[len(home):] if (folder + "/").startswith(home + "/") else folder
    return {"closes": now is not None and speaks_herself(process, said), "moment": now, "background": said.get("status") == "shell", "folder": folder or None}


def speaks_herself(process: str, said: dict) -> bool:
    """She is the first program of her pane. One behind a starter is not closed from here: nobody has measured what becomes of her when that ends."""
    return said.get("pid") == int(process.split(".")[0])


def better_window(window: str, process: str | None) -> str:
    """The number and the name of a window, "0 garden". A window that nobody has named is called after the file of the program that
    runs in it, and that of Claude Code is called after its version, "2.1.358": then her folder says more."""
    number, _, title = window.partition(" ")
    if not process or not re.fullmatch(r"\d+(?:\.\d+)+", title):
        return window
    if os.path.basename(program_of(int(process.partition(".")[0])) or "") != title:
        return window   # a person has called it so
    with contextlib.suppress(talk.NoTalk):
        folder = talk.note(process).get("cwd")
        if isinstance(folder, str) and folder != str(Path.home()) and (name := os.path.basename(folder.rstrip("/"))):
            return f"{number} {in_its_line(name)[:30]}"
    return window


def is_claude_code(process: str | None) -> bool:
    """By the note that she keeps about herself, with her number and her start. How others end nobody has measured."""
    try:
        return process is not None and bool(talk.note(process))
    except talk.NoTalk:
        return False


def program_of(pid: int) -> str | None:
    """The file of the program that a process runs now. It changes when the process becomes another one (exec)."""
    if sys.platform == "linux":
        try:
            return os.readlink(f"/proc/{pid}/exe").removesuffix(" (deleted)")   # an update has taken its place
        except OSError:
            return None
    path = ctypes.create_string_buffer(4096)
    size = ctypes.CDLL(None).proc_pidpath(pid, path, len(path))
    return os.fsdecode(path.raw[:size]) if size > 0 else None


def process_text(process: object) -> str | None:
    return f"{process['pid']}.{process['started']}" if isinstance(process, dict) else None


def turn_now(process: str | None) -> str | None:
    try:
        return talk.turn(process) if process else None
    except talk.NoTalk:
        return None


def has_talk(process: str | None) -> bool:
    try:
        return process is not None and bool(talk.record(process))
    except talk.NoTalk:
        return False


def touched_ms() -> int | None:
    """When somebody has last touched the keyboard, the mouse or the trackpad of this Mac. None: nobody can say."""
    if sys.platform != "darwin":
        return None
    done = subprocess.run(["/usr/sbin/ioreg", "-c", "IOHIDSystem", "-r", "-d", "1", "-k", "HIDIdleTime"], capture_output=True, timeout=TIMEOUT_S,
                          stdin=subprocess.DEVNULL)
    its = re.search(rb'"HIDIdleTime" = (\d+)', done.stdout)
    return round(time.time() * 1000 - int(its[1]) / 1_000_000) if its else None


ADDRESS = {"id", "session", "pane"}   # by these a phone names somebody, so they stay as they are


def drawn(row: object) -> object:
    """A row of KOVAN with its names as a phone can draw them. Any program can name its pane, and the rows stand below a question."""
    return {k: in_its_line(v) if isinstance(v, str) and k not in ADDRESS else v for k, v in row.items()} if isinstance(row, dict) else row


class KovanError(Exception):
    """KOVAN failed; the message is KOVAN's own one-line stderr, or a short reason."""


@dataclass(frozen=True)
class Kovan:
    program: str
    server: str | None = None   # -L NAME
    socket: str | None = None   # -S PATH
    keys: keys.Keys | None = None   # what this computer has learned about them

    @staticmethod
    def find(program: str | None = None) -> str:
        found = program or os.environ.get("KOVAN_BIN") or shutil.which("kovan")
        if not found or not os.path.isabs(found) or not os.access(found, os.X_OK):
            raise KovanError("kovan not found: pass --kovan /absolute/path/to/kovan")
        return found

    def learns(self, its: keys.Keys) -> None:
        """From now on it keeps what it learns about the keys. The one thing that is not said when it is made: only a host has a folder."""
        object.__setattr__(self, "keys", its)

    def route(self) -> list[str]:
        if self.server:
            return ["-L", self.server]
        if self.socket:
            return ["-S", self.socket]
        return []

    def run(self, args: list[str], ok=(0,)) -> object:
        try:
            done = subprocess.run([self.program, *args], capture_output=True, timeout=TIMEOUT_S,
                                  stdin=subprocess.DEVNULL)
        except subprocess.TimeoutExpired:
            raise KovanError("kovan timed out") from None
        except OSError as error:   # it is not there any more, or may not run: an update can move it while this host goes on
            raise KovanError(f"{self.program} cannot be started: {error.strerror or error}") from None
        if done.returncode not in ok:
            message = done.stderr.decode("utf-8", "replace").strip().splitlines()
            raise KovanError(message[-1][:300] if message else f"kovan exited {done.returncode}")
        if len(done.stdout) > OUTPUT_LIMIT:
            raise KovanError("kovan output too large")
        try:
            return json.loads(done.stdout)
        except ValueError:
            message = done.stderr.decode("utf-8", "replace").strip().splitlines()
            raise KovanError(message[-1][:300] if message else "kovan printed no JSON") from None

    def empty(self) -> bool:
        """Whether KOVAN has no session at all. That is no failure. Only the core's own two sentences say it; whatever else it
        says is one."""
        try:
            Screen(self.program, self.route())._run("display-message", "-p", "#{pid}")
        except PaneGone as error:
            return NOBODY.match(str(error)) is not None
        except (OSError, subprocess.TimeoutExpired):
            pass
        return False

    def led_by_others(self) -> bool:
        """KOVAN's own rule for a server that somebody else leads (its docs/architecture.md): an activity feed names it. This one
        does not read the feed, so any feed counts."""
        return "KOVAN_ACTIVITY_FILE" in os.environ or \
            os.path.lexists(Path(self.program).resolve().parent.parent / "lib" / "kovan" / "activity.toml")

    def only_to_look(self) -> bool:
        """Whether KOVAN lets nobody type into this server from outside ("managed machine is monitor only"): by its own rule, so that a phone
        knows it before a person has written something. A feed that cannot be read counts for every server."""
        if "KOVAN_ACTIVITY_FILE" in os.environ:
            return True
        import tomllib  # an old Python has to come as far as our word about it
        config = Path(self.program).resolve().parent.parent / "lib" / "kovan" / "activity.toml"
        try:
            its = config.lstat()
            if not stat.S_ISREG(its.st_mode) or its.st_size > 8192:
                return True
            said = tomllib.loads(config.read_text(encoding="utf-8"))
        except (FileNotFoundError, NotADirectoryError):
            return False
        except (OSError, ValueError):
            return True
        if set(said) != {"socket", "file"} or not all(isinstance(value, str) for value in said.values()):
            return True
        try:
            return Screen(self.program, self.route())._run("display-message", "-p", "#{socket_path}").strip() == said["socket"]
        except (OSError, PaneGone, subprocess.TimeoutExpired):
            return True

    def begin(self) -> None:
        """KOVAN's server and the session `main` with the owner's own shell, as `kovan start --detach` at the desk makes them. Only
        for a person who wants an agent where nobody is. Both go on when this host ends."""
        if self.led_by_others():
            raise KovanError("somebody else leads this server, so none is begun from here")
        # Without a route KOVAN takes the server of this very name and its own settings, else those of the owner's tmux.
        route = [] if self.server == "kovan" else self.route()
        its = {k: v for k, v in os.environ.items() if not k.startswith("KOVAN_") and k not in ("TMUX", "TMUX_PANE")}
        try:
            done = subprocess.run([self.program, *route, "start", "--detach", "main"], capture_output=True, timeout=TIMEOUT_S,
                                  stdin=subprocess.DEVNULL, env=its, cwd=Path.home())
        except (OSError, subprocess.TimeoutExpired):
            raise KovanError("kovan did not start") from None
        if done.returncode != 0:
            message = done.stderr.decode("utf-8", "replace").strip().splitlines()
            raise KovanError(message[-1][:300] if message else "kovan did not start")

    def has_views(self) -> bool:
        """Whether this KOVAN can do what a phone needs, asked of its help: without a session nothing else can be asked."""
        try:
            done = subprocess.run([self.program, "--help"], capture_output=True, timeout=TIMEOUT_S, stdin=subprocess.DEVNULL)
        except (OSError, subprocess.TimeoutExpired):
            return False
        return b"--views" in done.stdout

    def version(self) -> str:
        done = subprocess.run([self.program, "--version"], capture_output=True, timeout=TIMEOUT_S,
                              stdin=subprocess.DEVNULL, text=True)
        return done.stdout.strip() or "unknown"

    def inbox(self) -> object:
        # Exit 1 = a full but partial report (KOVAN docs/json-api.md, Conventions).
        report = self.run([*self.route(), "inbox", "--all", "--json"], ok=(0, 1))
        return {**report, "items": [drawn(row) for row in report["items"]]} if isinstance(report, dict) and isinstance(report.get("items"), list) else report

    def sessions(self, report: object = None) -> list[dict]:
        """Every session of the server with its panes: names from `inbox --all`, panes from `list` per session."""
        report = report or self.inbox()
        rows = []
        for session in report.get("sessions", []) if isinstance(report, dict) else []:
            name = session.get("name") if isinstance(session, dict) else None
            if not isinstance(name, str) or not SESSION_RE.fullmatch(name):
                continue
            row = {"session": name, "id": session.get("id"), "panes": [], "unavailable": False}
            try:
                panes = self.run([*self.route(), "-t", name, "list"])
                row["panes"] = [drawn(pane) for pane in panes] if isinstance(panes, list) else []
            except KovanError as error:
                # KOVAN's own message can name local paths or users: it stays on this computer's terminal.
                print(f"kovan-app: session {name}: {error}", file=sys.stderr, flush=True)
                row["unavailable"], row["error"] = True, SESSION_UNAVAILABLE
            rows.append(row)
        return rows

    def preview(self, session: str, pane: str, lines: int) -> object:
        if not SESSION_RE.fullmatch(session) or not PANE_RE.fullmatch(pane) or not 1 <= lines <= 500:
            raise ValueError("session, pane or lines out of range")
        return self.run([*self.route(), "-t", session, "preview", pane, "--json", "--lines", str(lines)])

    def screen(self, session: str, pane: str, since: str, history: int | None, wait_ms: int) -> dict:
        """The pane as a live picture, with colours. See screen.py."""
        if not SESSION_RE.fullmatch(session) or not PANE_RE.fullmatch(pane) or not re.fullmatch(r"[0-9a-f]{0,64}", since) \
                or not 0 <= wait_ms <= 60_000 or (history is not None and not 0 <= history <= 10**9):
            raise ValueError("session, pane, since, history or wait out of range")
        try:
            return Screen(self.program, self.route()).read(session, pane, since, history, wait_ms)
        except (OSError, subprocess.TimeoutExpired):
            raise KovanError("the terminal core did not answer") from None

    def agents(self) -> dict:
        """The sessions of contract 1 and the inbox, and for each pane what a phone can do with it (`reach`)."""
        inbox = self.inbox()
        sessions = self.sessions(inbox)
        try:
            seen = self.run([*self.route(), "snapshot", "--views"])
        except KovanError:
            if self.empty():
                return {"sessions": [], "inbox": {**inbox, "errors": [], "complete": True}}
            raise
        rows = {f"%{p['pin']['pane']}": p for p in seen.get("panes", []) if pin_text(p.get("pin"))}
        sizes, looks = self._sizes(), self.only_to_look()
        for session in sessions:
            session["look_alikes"] = alikes(session["session"])
            for pane in session["panes"]:
                row, size = rows.get(pane.get("id")), sizes.get(pane.get("id"))
                # Not in all three readings: it has just come or gone, and nobody can reach it yet.
                if row and size and size[0] == row["pin"]["server"] and row.get("state") != "down":
                    pane["reach"] = self._reach(session["session"], pane, row, size, seen, looks)
                    pane["window"] = better_window(pane["window"], pane["reach"]["process"])
        return {"sessions": sessions, "inbox": inbox}

    def _reach(self, session: str, pane: dict, row: dict, size: tuple[int, int, int, int], seen: dict, looks: bool) -> dict:
        process = process_text(row.get("process"))
        if looks:
            refusal = "managed"
        elif not VIEW_FLAGS <= set(seen.get("own_view", [])):
            refusal = "old_core"
        elif process is None:
            refusal = "no_process"
        elif size[3] != 1 or row.get("synchronized"):
            refusal = "split"
        else:
            refusal = None
        lines, about = [], about_her(process)
        if pane.get("state") == "blocked":
            # The question as it stands there, until KOVAN can name it.
            with contextlib.suppress(KovanError, ValueError):
                lines = self.preview(session, pane["id"], QUESTION_LINES).get("lines", [])
        turn = turn_now(process) if refusal is None else None   # by it a phone offers to stop her, and no key arrives here
        works = turn is not None and pane.get("state") != "blocked"
        now = works and (self.keys.of(process) == keys.TRIED if self.keys else sends(process))
        return {"pin": pin_text(row["pin"]), "process": process, "refusal": refusal, "talk": has_talk(process), "question": None,
                "turn": turn, "now": now, "now_why": self.keys.why_not_now(process) if works and not now and self.keys else None,
                "screen": lines, **about, "closes": about["closes"] and refusal is None,
                "done_ms": ended.done_ms(process) if process and pane.get("state") == "done" else None,
                "columns": size[1], "rows": size[2]}

    def panes(self) -> list[dict]:
        """Every pane with its pin and its program, for the host itself."""
        try:
            seen = self.run([*self.route(), "snapshot", "--names"])
        except KovanError:
            if self.empty():
                return []
            raise
        return [{**row, "pane": f"%{row['pin']['pane']}", "pin_text": pin_text(row["pin"]), "process_text": process_text(row.get("process")),
                 "window": better_window(str(row.get("window", "")), process_text(row.get("process")))}
                for row in seen.get("panes", []) if pin_text(row.get("pin"))]

    def reached(self, pin: str, process: str) -> None:
        """Raises Ended when this process does not run in this pane any more."""
        self._who(pin, process, typing=False)

    def changes(self, pin: str, process: str, id: str | None = None) -> dict:
        self._who(pin, process, typing=False)
        return changes.read(process, id)

    def commands(self, pin: str, process: str) -> list[dict]:
        self._who(pin, process, typing=False)
        try:
            return commands.of(process)
        except talk.NoTalk:   # not Claude Code
            return []

    def talk(self, pin: str, process: str, after: str | None, before: str | None) -> dict:
        self._who(pin, process, typing=False)
        return talk.page(*talk.record(process), after, before)

    def lines(self, pin: str, process: str) -> tuple[list[str], bool, bool]:
        """What stood in her terminal. Whoever may look at it could turn the wheel through the same lines."""
        self._who(pin, process, typing=False)
        server, *_, pane, _ = pin.split(".")
        try:
            found = Screen(self.program, self.route()).back(f"%{pane}", int(server))
        except PaneGone:
            raise Ended("changed") from None
        except (OSError, ValueError, subprocess.TimeoutExpired):
            raise KovanError("the terminal core did not answer") from None
        self._who(pin, process, typing=False)   # nobody else has come into the pane meanwhile
        return found

    def speaker(self, pin: str, process: str) -> say.Speaker:
        """Types for this agent, one message or one Esc."""
        pane, screen = "%" + pin.split(".")[4], Screen(self.program, self.route())

        def state():
            row = self._who(pin, process)
            # KOVAN counts a program that runs on behind her as work. She herself waits, and takes a text.
            word = "background" if row.get("state") == "working" and row.get("work_mode") == "background" else row.get("state")
            try:
                return word, talk.note(process).get("status")
            except talk.NoTalk:
                return word, None
        return say.Speaker(lambda: self.view(pin, process), lambda: self.still(pin, process), state, lambda: screen.now(pane),
                           lambda: talk.turn(process), lambda text, since_ms: arrived(process, text, since_ms),
                           lambda: self.keys.of(process) if self.keys else keys.TRIED if sends(process) else keys.ENTER,
                           lambda its: self.keys.learn(process, its) if self.keys else None, lambda: queued(process))

    def _sizes(self) -> dict[str, tuple[int, int, int, int]]:
        """pane: (server, columns, rows, panes beside each other in its window; KOVAN's own sidebar does not count).
        They are counted here: a listing whose format goes through the neighbours (#{P:}) loses panes, seen with 3.8a."""
        try:
            text = Screen(self.program, self.route())._run(
                "list-panes", "-a", "-F", "#{pane_id} #{pid} #{pane_width} #{pane_height} #{window_id} #{?@kovan-sidebar,side,own}")
        except (OSError, PaneGone, subprocess.TimeoutExpired):
            raise KovanError("the terminal core did not answer") from None
        rows = {line.split(" ")[0]: line.split(" ")[1:] for line in text.splitlines()}   # a window of two sessions comes twice
        beside = collections.Counter(window for *_, window, kind in rows.values() if kind == "own")
        return {pane: (int(server), int(columns), int(height), beside[window])
                for pane, (server, columns, height, window, _) in rows.items()}

    def typed_at_the_computer(self, family: list[tuple[int, int]]) -> tuple[int | None, int | None]:
        """When a person who has the window of this agent before them has last pressed a key or moved the wheel, in whole seconds. None: nobody
        has it open. To come to it is a key itself. A person at another window of the same session does not see her. What a phone types
        does not count: KOVAN's view of a pane is no client. A terminal in tmux's control mode (`tmux -CC`) says nothing of its keys: there
        it stays the time at which that terminal came.
        And when a hand may last have typed there. It is the same, but for a terminal in control mode on a Mac: there it is the last touch of
        that Mac, at whatever window. That is too much to say that somebody sees her, and enough to say that no hand types."""
        look, pids = Screen(self.program, self.route())._run, {str(pid) for pid, _ in family}
        try:
            hers = {window for pid, window in (line.split(" ") for line in look(
                "list-panes", "-a", "-F", "#{pane_pid} #{window_id}").splitlines()) if pid in pids}
            clients = [line.split(" ") for line in look(
                "list-clients", "-F", "#{window_id} #{client_activity} #{client_control_mode}").splitlines()]
            last = max((int(at) * 1000 for window, at, _ in clients if window in hers), default=None)
            silent = any(control == "1" for *_, control in clients)   # at which window it stands is not certain either
            touched = touched_ms() if silent else None
        except (OSError, PaneGone, ValueError, subprocess.TimeoutExpired):
            return None, None
        return last, max((at for at in (last, touched) if at is not None), default=None)

    def _pane(self, pin: str, typing: bool = True) -> dict:
        """The pane as it is now, whoever runs in it. Ended when it is not there any more."""
        try:
            seen = self.run([*self.route(), "snapshot", "--views"])
        except KovanError:
            if self.empty():
                raise Ended("changed") from None
            raise
        rows = [p for p in seen.get("panes", []) if pin_text(p.get("pin")) == pin]
        if not rows or rows[0].get("state") == "down":
            raise Ended("changed")
        if typing and not VIEW_FLAGS <= set(seen.get("own_view", [])):
            raise Ended("refused", "old_core")
        return {**rows[0], "own_view": seen.get("own_view", [])}

    def _who(self, pin: str, process: str, typing: bool = True) -> dict:
        """The same, when this program stands in front there. Else Ended says why not."""
        row = self._pane(pin, typing)
        if row.get("process") is None:
            raise Ended("refused", "no_process")
        if process_text(row["process"]) != process:
            raise Ended("agent_ended")
        return row

    def closes(self, pin: str, process: str) -> bool:
        self._who(pin, process)
        with contextlib.suppress(talk.NoTalk):
            return speaks_herself(process, talk.note(process))
        return False

    def shell(self, pin: str, process: str, again: bool = False) -> str | None:
        """The program of the shell that stands in front in this pane as its first program, else None. `again`: a phone had its
        terminal and names it, so it does not matter who stands in front now. Ended when it is not that very shell."""
        pid, started = (int(part) for part in process.split("."))
        program = program_of(pid)
        if not again:
            row = self._who(pin, process)
            return program if is_shell(row, row["own_view"], program) else None
        row = self._pane(pin)
        first = {**row, "kind": "terminal", "agent": None, "process": {"pid": pid}}
        if ask.family(pid)[:1] != [(pid, started)] or not is_shell(first, row["own_view"], program):
            raise Ended("agent_ended")
        return program

    def view(self, pin: str, process: str, stays: bool = False) -> tuple[list[str], int, int]:
        """The command of KOVAN's own view of this agent, and the size of its pane. `stays`: with the shell in it."""
        if stays:
            self._pane(pin)
        else:
            self._who(pin, process)
        size = self.pane_size(pin)
        if size is None:
            raise Ended("changed")
        return ([self.program, *self.route(), "machine-join", pin, "--interactive", "--own-window", *([FOLLOWS] if stays else []),
                 *sorted(VIEW_FLAGS)],
                *size)

    def still(self, pin: str, process: str) -> None:
        """The view binds itself to whoever runs in the pane when it starts. This look comes after that and before the
        first key, so no key reaches a program that came in between."""
        self._who(pin, process)

    def fit(self, pin: str, folder: Path) -> Fit:
        """Her window for the size of a phone. The only thing here that changes something on the computer without a key, and
        only when a person asks for it."""
        return Fit([str(core_path(self.program)), *self.route()], "%" + pin.split(".")[4], folder)

    def pane_size(self, pin: str) -> tuple[int, int] | None:
        try:
            text = Screen(self.program, self.route())._run("display-message", "-p", "-t", "%" + pin.split(".")[4],
                                                           "#{pid} #{pane_width} #{pane_height}")
            server, columns, rows = (int(part) for part in text.split())
            return (columns, rows) if server == int(pin.split(".")[0]) else None
        except (OSError, ValueError, PaneGone, subprocess.TimeoutExpired):
            return None

    def flow(self, project: str) -> object:
        if not NAME_RE.fullmatch(project):
            raise ValueError("project name out of range")
        return self.run([*self.route(), "flow", project, "status"])

    @staticmethod
    def flow_ledger() -> Path:
        """Where KOVAN keeps its Flow ledger (KOVAN docs/architecture.md, Data and journals)."""
        state = os.environ.get("XDG_STATE_HOME", "")
        base = Path(state) if os.path.isabs(state) else Path(os.path.expanduser("~")) / ".local" / "state"
        return base / "kovan" / "flow-v1.json"

    def projects(self) -> list[str]:
        """Flow project names. KOVAN has no verb that lists them, so this reads its ledger (flow-v1.json) without
        writing or locking it: KOVAN replaces the file atomically, so a read sees one whole version. No ledger
        yet = no projects."""
        path = self.flow_ledger()
        try:
            info = os.lstat(path)
        except FileNotFoundError:
            return []
        if not stat.S_ISREG(info.st_mode) or info.st_size > OUTPUT_LIMIT:
            raise KovanError("Flow ledger is not a regular file of a sane size")
        try:
            with open(path, "rb") as handle:
                ledger = json.loads(handle.read(OUTPUT_LIMIT + 1))
        except (OSError, ValueError):
            raise KovanError("Flow ledger unreadable") from None
        names = set()
        for key in ("workers", "jobs"):
            rows = ledger.get(key, []) if isinstance(ledger, dict) else []
            for row in rows if isinstance(rows, list) else []:
                name = row.get("project") if isinstance(row, dict) else None
                if isinstance(name, str) and NAME_RE.fullmatch(name):
                    names.add(name)
        return sorted(names)
