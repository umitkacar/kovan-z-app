"""One pane as a live picture: its lines with colours, its size and its cursor.

It is read with the tmux core that KOVAN itself runs. Two commands only, `display-message -p` and `capture-pane -p`,
and both only read: no client is attached, no size, focus or selection changes, no key is sent."""

from __future__ import annotations

import hashlib
import os
import re
import subprocess
import time
from pathlib import Path

LINES_BACK = 300      # the most lines that scrolled away and are handed on in one answer
READ_BACK = 5_000     # rows above the screen that somebody can read back at once
READ_BYTES = 1_000_000
LONGEST_WAIT_S = 2.0
TIMEOUT_S = 5

FORMAT = " ".join("#{%s}" % name for name in
                  ("pane_width", "pane_height", "cursor_x", "cursor_y", "cursor_flag", "history_size", "pane_dead"))
SGR = re.compile(r"\x1b\[([0-9;:]*)m")
# Links carry an address that nobody sees, and the clipboard and titles are not for a phone.
OSC = re.compile(r"\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)")
SHIFT = re.compile(r"[\x0e\x0f]")


class PaneGone(Exception):
    """The pane is not there, or not in this session."""


def core_path(program: str) -> Path:
    """The tmux that KOVAN runs as its core, as KOVAN's src/main.rs finds it from the executable."""
    directory = Path(program).resolve().parent
    if directory.name == "bin":
        return directory.parent / "lib" / "kovan" / "tmux"
    direct = directory / "core" / "tmux"
    return direct if direct.is_file() else directory.parent / "core" / "tmux"


class Pen:
    """The colours that hold at a place. tmux writes them as differences from the cell before, across line ends."""

    def __init__(self):
        self.attributes = self.fore = self.back = self.under = ""
        self.drawing = False

    def take(self, line: str) -> None:
        for code in SGR.finditer(line):
            first = code.group(1).split(";")[0].split(":")[0]
            number = int(first) if first else 0
            if number == 0:
                self.attributes = self.fore = self.back = self.under = ""
                if code.group(1) not in ("", "0"):
                    self.attributes = code.group(0)
            elif 30 <= number <= 39 or 90 <= number <= 97:
                self.fore = "" if number == 39 else code.group(0)
            elif 40 <= number <= 49 or 100 <= number <= 107:
                self.back = "" if number == 49 else code.group(0)
            elif number in (58, 59):
                self.under = "" if number == 59 else code.group(0)
            else:
                self.attributes += code.group(0)
        shifts = SHIFT.findall(line)
        if shifts:
            self.drawing = shifts[-1] == "\x0e"

    def __str__(self) -> str:
        return self.attributes + self.fore + self.back + self.under + ("\x0e" if self.drawing else "")


def whole_lines(lines: list[str]) -> list[str]:
    """Each line with everything it needs, so that it can be drawn without the ones before it."""
    pen, out = Pen(), []
    for line in lines:
        line = OSC.sub("", line)
        out.append(str(pen) + line)
        pen.take(line)
    return out


class Screen:
    def __init__(self, program: str, route: list[str]):
        self.command = [str(core_path(program)), *route]

    def _run(self, *args: str, folder: str | None = None) -> str:
        """`folder`: where the client stands, and with it whatever it begins. The name of a folder is never a word of the command: tmux reads
        formats there, and "#(...)" in it would be run."""
        done = subprocess.run([*self.command, *args], capture_output=True, stdin=subprocess.DEVNULL, timeout=TIMEOUT_S, cwd=folder,
                              env={**os.environ, "LC_ALL": "en_US.UTF-8"})
        if done.returncode != 0:
            raise PaneGone(done.stderr.decode("utf-8", "replace").strip()[:200])
        return done.stdout.decode("utf-8", "replace")

    def _look(self, pane: str, back: int) -> tuple[list[int], list[str], str]:
        """Numbers and lines of one moment: tmux runs both commands without anything between them."""
        text = self._run("display-message", "-p", "-t", pane, FORMAT, ";", "capture-pane", "-e", "-N", "-p",
                         "-S", f"-{back}" if back else "0", "-t", pane)
        head, _, body = text.partition("\n")
        numbers = [int(part or 0) for part in head.split(" ")]
        lines = body.split("\n")
        if lines and lines[-1] == "":
            lines.pop()
        return numbers, lines, hashlib.sha256(text.encode()).hexdigest()[:16] if not back else ""

    def now(self, pane: str) -> tuple[list[str], tuple[int, int], bool]:
        """The rows with their colours, the cursor, and whether somebody scrolls there. All of one moment."""
        text = self._run("display-message", "-p", "-t", pane, "#{cursor_x} #{cursor_y} #{pane_in_mode}", ";",
                         "capture-pane", "-e", "-p", "-t", pane)
        head, _, body = text.partition("\n")
        x, y, mode = (int(part or 0) for part in head.split(" "))
        return whole_lines(body.split("\n")[:-1]), (x, y), mode != 0

    def back(self, pane: str, server: int) -> tuple[list[str], bool, bool]:
        """Her last lines as plain text, oldest first; whether there are older ones; and whether she draws on the alternate
        screen. Such a program leaves no older lines: what stands above it is from before it, so only the screen comes.
        What the width has broken into rows is one line again. One moment, and only when it is still the same terminal
        server: another one gives the same numbers to other panes."""
        asked = False
        while True:
            text = self._run("display-message", "-p", "-t", pane, "#{pid} #{history_size} #{alternate_on}", ";",
                             "capture-pane", "-p", "-J", "-S", "0" if asked else f"-{READ_BACK}", "-t", pane)
            head, _, body = text.partition("\n")
            its, rows, alternate = (int(part) for part in head.split(" "))
            if its != server:
                raise PaneGone("another server")
            if asked or not alternate:
                break
            asked = True
        lines, room = [], READ_BYTES
        for line in reversed(body.rstrip().split("\n")):
            line = line.rstrip()
            size = len(line.encode()) + 1
            if size > room:
                return lines[::-1], True, asked
            room -= size
            lines.append(line)
        return lines[::-1] if any(lines) else [], rows > READ_BACK and not asked, asked

    def read(self, session: str, pane: str, since: str = "", history: int | None = None, wait_ms: int = 0) -> dict:
        """The picture, as soon as it differs from the one named by `since`, else `unchanged` after `wait_ms`.
        `history` is what the reader has seen of the lines that scrolled away; the missing ones come along."""
        # Compared here and not asked for by name: to the terminal core a name like "$x" is the number of a session.
        if f"{pane} {session}" not in self._run("list-panes", "-a", "-F", "#{pane_id} #{session_name}").split("\n"):
            raise PaneGone("not in this session")
        begin = time.monotonic()
        end = begin + min(max(wait_ms, 0) / 1000, LONGEST_WAIT_S)
        if since and wait_ms:
            time.sleep(0.06)   # what changes together is drawn together, and nobody gets more than about ten a second
        while True:
            numbers, lines, mark = self._look(pane, 0)
            if numbers[6]:
                raise PaneGone("ended")
            if mark != since:
                break
            now = time.monotonic()
            if now >= end:
                return {"mark": mark, "unchanged": True}
            time.sleep(min(0.08 if now - begin < 1 else 0.2, max(0.01, end - now)))
        for _ in range(3):
            missing = numbers[5] if history is None else max(0, numbers[5] - history)
            back = min(missing, LINES_BACK)
            if not back:
                break
            numbers, lines, _ = self._look(pane, back)
            if min(numbers[5] if history is None else numbers[5] - history, LINES_BACK) <= back:
                break
        width, height, x, y, shown, size, _ = numbers
        lines = whole_lines(lines)
        return {"mark": mark, "columns": width, "rows": height, "cursor": {"x": x, "y": y, "visible": bool(shown)},
                "history": size, "scrolled": lines[:-height], "lines": lines[-height:]}
