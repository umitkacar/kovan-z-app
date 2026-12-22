"""The only commands the server runs: fixed `kovan` argument lists that read JSON. Nothing here types into a pane."""

from __future__ import annotations

import json
import os
import re
import shutil
import stat
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

NAME_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_-]{0,47}")   # KOVAN's name rule: 1-48, not starting with '-'; fullmatch only
PANE_RE = re.compile(r"%[0-9]{1,9}")
TIMEOUT_S = 15
OUTPUT_LIMIT = 8 * 1024 * 1024
SESSION_UNAVAILABLE = "KOVAN could not list this session"   # the only text a phone gets for it


class KovanError(Exception):
    """KOVAN failed; the message is KOVAN's own one-line stderr, or a short reason."""


@dataclass(frozen=True)
class Kovan:
    program: str
    server: str | None = None   # -L NAME
    socket: str | None = None   # -S PATH

    @staticmethod
    def find(program: str | None = None) -> str:
        found = program or os.environ.get("KOVAN_BIN") or shutil.which("kovan")
        if not found or not os.path.isabs(found) or not os.access(found, os.X_OK):
            raise KovanError("kovan not found: pass --kovan /absolute/path/to/kovan")
        return found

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
        if done.returncode not in ok:
            message = done.stderr.decode("utf-8", "replace").strip().splitlines()
            raise KovanError(message[-1][:300] if message else f"kovan exited {done.returncode}")
        if len(done.stdout) > OUTPUT_LIMIT:
            raise KovanError("kovan output too large")
        try:
            return json.loads(done.stdout)
        except ValueError:
            raise KovanError("kovan printed no JSON") from None

    def version(self) -> str:
        done = subprocess.run([self.program, "--version"], capture_output=True, timeout=TIMEOUT_S,
                              stdin=subprocess.DEVNULL, text=True)
        return done.stdout.strip() or "unknown"

    def inbox(self) -> object:
        # Exit 1 = a full but partial report (KOVAN docs/json-api.md, Conventions).
        return self.run([*self.route(), "inbox", "--all", "--json"], ok=(0, 1))

    def sessions(self) -> list[dict]:
        """Every session of the server with its panes: names from `inbox --all`, panes from `list` per session."""
        report = self.inbox()
        rows = []
        for session in report.get("sessions", []) if isinstance(report, dict) else []:
            name = session.get("name") if isinstance(session, dict) else None
            if not isinstance(name, str) or not NAME_RE.fullmatch(name):
                continue
            row = {"session": name, "id": session.get("id"), "panes": [], "unavailable": False}
            try:
                panes = self.run([*self.route(), "-t", name, "list"])
                row["panes"] = panes if isinstance(panes, list) else []
            except KovanError as error:
                # KOVAN's own message can name local paths or users: it stays on this computer's terminal.
                print(f"kovan-app: session {name}: {error}", file=sys.stderr, flush=True)
                row["unavailable"], row["error"] = True, SESSION_UNAVAILABLE
            rows.append(row)
        return rows

    def preview(self, session: str, pane: str, lines: int) -> object:
        if not NAME_RE.fullmatch(session) or not PANE_RE.fullmatch(pane) or not 1 <= lines <= 500:
            raise ValueError("session, pane or lines out of range")
        return self.run([*self.route(), "-t", session, "preview", pane, "--json", "--lines", str(lines)])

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
