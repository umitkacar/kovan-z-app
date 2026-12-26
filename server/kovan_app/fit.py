"""The window of an agent gets the size of the phone while somebody looks at her there, and its old size afterwards.

One small process beside the terminal, the keeper, gives the old size back. It waits for the end of a pipe, and the pipe ends
when the terminal closes and also when the host is killed, so there is one way back and not two. A note on the disk, written
before the first change, is for a keeper that was killed as well: the next start of the host reads it. The note goes away only
when the old size and the old option were read back. A keeper tries for about 20 seconds; if the computer cannot start a
program for longer than that, the next start of the host does it.

This file also runs alone: `python fit.py NOTE` is the keeper."""

from __future__ import annotations

import contextlib
import fcntl
import json
import os
import secrets
import subprocess
import sys
import time
from pathlib import Path

COLUMNS, ROWS = (40, 300), (10, 200)
FOLDER = "fits"
WATCH_S = 3.0      # another window that changes within this time changes because of ours


class Refused(Exception):
    """Nothing is changed, or everything was put back. The word is for the phone."""


def run(command: list[str], *args: str) -> str:
    done = subprocess.run([*command, *args], capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=5,
                          env={**os.environ, "LC_ALL": "en_US.UTF-8"})
    if done.returncode:
        raise OSError(done.stderr.strip()[:200])
    return done.stdout.rstrip("\n")


def line(note: dict) -> bytes:
    """Three digits at most for each number that may change, so all lines of one note have one length."""
    columns, rows = note["fitted"]
    return json.dumps({**note, "fitted": [columns, rows]}).encode() + b" " * (6 - len(f"{columns}{rows}")) + b"\n"


def window(command: list[str], target: str) -> dict:
    """The window of a pane, or a window itself: its server, size, panes, and the size option that is its own."""
    server, id, columns, rows, panes = run(
        command, "display-message", "-p", "-t", target,
        "#{pid}.#{start_time} #{window_id} #{window_width} #{window_height} #{window_panes}").split(" ")
    return {"server": server, "window": id, "columns": int(columns), "rows": int(rows), "panes": int(panes),
            "option": run(command, "show-options", "-wqv", "-t", id, "window-size") or None}


def is_ours(now: dict, note: dict) -> bool:
    """The size that we gave still stands. The rows may be fewer, and move, because a window is held inside the one of the
    terminal program on the computer. Anything wider, or another option, is the wish of somebody there."""
    return now["option"] == "manual" and now["columns"] <= note["fitted"][0]


def restore(file: Path) -> bool:
    """Gives the old size back, once. True: it is done, or there is nothing to do any more."""
    text = file.read_text()
    if not text:   # killed between the empty note and its first line: nothing was changed yet
        file.unlink(missing_ok=True)
        return True
    note = json.loads(text)
    command, id = note["command"], note["window"]
    try:
        now = window(command, id)
    except (OSError, ValueError):
        try:
            gone = run(command, "display-message", "-p", "#{pid}.#{start_time}") != note["server"] \
                or id not in run(command, "list-windows", "-a", "-F", "#{window_id}").split("\n")
        except OSError as error:
            # Only tmux's own word counts. A computer that cannot start a program for a moment says nothing about the window.
            gone = str(error).startswith("no server running on") or (
                str(error).startswith("error connecting to") and str(error).endswith(("(No such file or directory)", "(Connection refused)")))
        except subprocess.TimeoutExpired:
            return False
        if gone:
            file.unlink(missing_ok=True)
        return gone
    if now["server"] == note["server"] and is_ours(now, note):
        run(command, "resize-window", "-t", id, "-x", str(note["columns"]), "-y", str(note["rows"]))
        run(command, "set-option", "-w", *(["-t", id, "window-size", note["option"]] if note["option"] else ["-u", "-t", id, "window-size"]))
        now = window(command, id)
        # Without an option of its own the window follows whoever is attached, also to a size that is new meanwhile.
        if now["option"] != note["option"] or (note["option"] and (now["columns"], now["rows"]) != (note["columns"], note["rows"])):
            return False
    file.unlink(missing_ok=True)
    return True


def keep(file: Path) -> None:
    """The keeper: waits until nobody holds the other end of its input."""
    with open(file) as held:
        fcntl.flock(held, fcntl.LOCK_EX)
        while os.read(0, 100):
            pass
        for pause in (0, 0.2, 0.5, 1, 2, 5, 10):
            time.sleep(pause)
            with contextlib.suppress(OSError, subprocess.TimeoutExpired):
                if restore(file):
                    return


def without_keeper(file: Path, mark: str | None = None) -> None:
    """Does the work of a keeper that is gone. One that lives holds the note, and is left alone. With `mark` only this very
    note: the next phone may have one of the same name already, and on Linux with the same file number too."""
    with contextlib.suppress(OSError, ValueError, LookupError, TypeError, subprocess.TimeoutExpired), open(file) as held:
        if mark is None or json.loads(held.read() or "{}").get("mark") == mark:
            fcntl.flock(held, fcntl.LOCK_EX | fcntl.LOCK_NB)
            restore(file)


def put_back(folder: Path) -> None:
    """At the start of the host."""
    for file in (folder / FOLDER).glob("*.json"):
        without_keeper(file)


class Fit:
    """For one terminal of one phone."""

    def __init__(self, command: list[str], pane: str, folder: Path):
        self.command, self.pane, self.folder = command, pane, folder / FOLDER
        self.file: Path | None = None
        self.mark = ""
        self.note: dict | None = None
        self.keeper: subprocess.Popen | None = None
        self.others: dict[str, str] = {}
        self.since = 0.0

    @property
    def on(self) -> bool:
        return self.keeper is not None

    def possible(self) -> bool:
        with contextlib.suppress(OSError, ValueError, subprocess.TimeoutExpired):
            return window(self.command, self.pane)["panes"] == 1
        return False

    def sizes(self) -> dict[str, str]:
        rows = run(self.command, "list-windows", "-a", "-F", "#{window_id} #{window_width}x#{window_height}").split("\n")
        return {id: size for id, _, size in (row.partition(" ") for row in rows) if id != self.note["window"]}

    def begin(self, columns: object, rows: object) -> None:
        if type(columns) is not int or type(rows) is not int or not COLUMNS[0] <= columns <= COLUMNS[1] or not ROWS[0] <= rows <= ROWS[1]:
            raise Refused("refused")
        try:
            now = window(self.command, self.pane)
            if now["panes"] != 1:
                raise Refused("split")
            if not self.on:
                self._start(now["server"], now["window"], columns, rows)
            elif not is_ours(now, self.note):
                raise Refused("changed")
            else:
                # Until tmux has done it the wider one stands there. Otherwise a window that kept its width would look as if
                # somebody at the computer had widened it, and would never get its old size back.
                self.note["fitted"] = [max(columns, self.note["fitted"][0]), rows]
                self._write()
            self.others, self.since = self.sizes(), time.monotonic()
            run(self.command, "resize-window", "-t", self.note["window"], "-x", str(columns), "-y", str(rows))
            if self.note["fitted"] != [columns, rows]:
                self.note["fitted"] = [columns, rows]
                self._write()
        except (OSError, ValueError, subprocess.TimeoutExpired):
            self.end()
            raise Refused("refused") from None
        except Refused:
            self.end()
            raise

    def _start(self, server: str, id: str, columns: int, rows: int) -> None:
        self.folder.mkdir(mode=0o700, exist_ok=True)
        file = self.folder / f"{server}-{id[1:]}.json"
        try:
            fd = os.open(file, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)   # one phone for each window
        except FileExistsError:
            raise Refused("refused") from None
        try:
            # Read only now. As long as the note of another phone was there, its size could still stand, and would be
            # taken for the old one for ever.
            note = {**window(self.command, id), "command": self.command, "fitted": [columns, rows],
                    "mark": secrets.token_hex(8)}
            os.write(fd, line(note))
            os.fsync(fd)
        except BaseException:
            file.unlink(missing_ok=True)
            raise
        finally:
            os.close(fd)
        self.file, self.note, self.mark = file, note, note["mark"]
        try:
            self.keeper = subprocess.Popen([sys.executable, "-I", "-B", __file__, str(file)], stdin=subprocess.PIPE,
                                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        except OSError:
            file.unlink(missing_ok=True)   # nothing is changed yet
            raise

    def _write(self) -> None:
        """In place, because the keeper holds this very file, and in one write of always the same length, so that a host
        which is killed here leaves the old note or the new one."""
        fd = os.open(self.file, os.O_WRONLY)
        try:
            os.pwrite(fd, line(self.note), 0)
            os.fsync(fd)
        finally:
            os.close(fd)

    def lost(self) -> str | None:
        """Why it cannot stay: somebody at the computer gave another size, or another window follows ours."""
        try:
            if not is_ours(window(self.command, self.note["window"]), self.note):
                return "changed"
            if time.monotonic() - self.since < WATCH_S:
                now = self.sizes()
                if any(now.get(id, size) != size for id, size in self.others.items()):
                    return "refused"
        except (OSError, ValueError, subprocess.TimeoutExpired):
            return "refused"
        return None

    def end(self, wait_s: float = 3.0) -> None:
        keeper, self.keeper = self.keeper, None
        if keeper:
            keeper.stdin.close()
            with contextlib.suppress(subprocess.TimeoutExpired):
                keeper.wait(wait_s)
                without_keeper(self.file, self.mark)   # when it was killed, or had to give up


if __name__ == "__main__":
    keep(Path(sys.argv[1]))
