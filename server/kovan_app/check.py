"""What this computer can say about itself, for a person who asks on the phone why something does not work.

It reads alone: nothing is started, repaired or changed, and no path, no address and no word of a settings file leaves this
computer. A computer that sleeps or is on another network cannot answer at all; that half is the phone's.

Each state is said only when it is certain. What cannot be read is `unknown` and never `ok`."""

from __future__ import annotations

import json
import os
import plistlib
import pwd
import shlex
import shutil
import stat
import subprocess
import sys
from pathlib import Path

from . import tasks
from .ask import written_out
from .kovan import VIEW_FLAGS, KovanError
from .store import default_state_dir

VERSION_MAX = 120   # one with its commit and its day has 82
PROFILES = Path("/Library/Managed Preferences")   # what an administrator sends to a Mac
PROFILE = "com.anthropic.claudecode.plist"
# Read from a file, but not what a file with settings says.
STRANGE = (OSError, ValueError, TypeError, AttributeError, RecursionError, plistlib.InvalidFileException)


def core(kovan) -> str:
    """Whether KOVAN answers, and can do what a phone needs. An old one does not know the question and still counts its sessions."""
    try:
        seen = kovan.run([*kovan.route(), "snapshot", "--views"])
        return "ok" if isinstance(seen, dict) and VIEW_FLAGS <= set(seen.get("own_view") or []) else "old"
    except (KovanError, OSError, TypeError):
        pass
    if kovan.empty():   # it is well, there is only nobody in it, and a phone can start the first one
        return "ok" if kovan.has_views() else "old"
    try:
        report = kovan.inbox()
        return "old" if isinstance(report, dict) and (report.get("sessions") or report.get("complete") is True) else "off"
    except (KovanError, OSError):
        return "off"


def version(kovan) -> str | None:
    """KOVAN's own word, for a person who asks for help. Nothing is decided by it."""
    try:
        said = " ".join(kovan.version().split())
    except (OSError, ValueError, subprocess.SubprocessError):
        return None
    return None if said in ("", "unknown") else written_out(said)[:VERSION_MAX]


def claude(program: str | None) -> str:
    """The program that a task starts is found. Whether she is signed in or paid for, nobody asks here."""
    return "ok" if program and os.access(program, os.X_OK) else "off"


def _read(file: Path) -> dict:
    its = file.stat()
    if not stat.S_ISREG(its.st_mode) or its.st_size > tasks.SETTINGS_MAX:
        raise ValueError("no settings")
    said = plistlib.loads(file.read_bytes()) if file.suffix == ".plist" else json.loads(file.read_text(encoding="utf-8"))
    if not isinstance(said, dict):
        raise ValueError("no settings")
    return said


def _of_others(home: Path) -> list[Path]:
    """Where settings can stand that go before the owner's own (code.claude.com/docs/en/managed-settings)."""
    found = [home / ".claude" / "remote-settings.json"]
    for folder in tasks.MANAGED:
        found.append(folder / "managed-settings.json")
        try:
            found += [folder / "managed-settings.d" / name for name in sorted(os.listdir(folder / "managed-settings.d")) if name.endswith(".json")]
        except (FileNotFoundError, NotADirectoryError):
            pass
        except OSError:
            found.append(folder / "managed-settings.d")   # it is there and nobody may look: reading it fails, too
    if sys.platform == "darwin":
        found += [PROFILES / PROFILE, PROFILES / pwd.getpwuid(os.getuid()).pw_name / PROFILE]
    return found


def _locks(said: dict) -> bool:
    """The owner's hooks do not run."""
    only = said.get("strictPluginOnlyCustomization")
    return said.get("disableAllHooks") is True or said.get("allowManagedHooksOnly") is True or only is True \
        or (isinstance(only, list) and "hooks" in only)


def _is_ours(handler: dict, folder: Path) -> bool:
    """Whether it starts `kovan-app hook claude` for this very state folder. Python and the program must still be where it says."""
    if handler.get("type") != "command" or not isinstance(handler.get("command"), str):
        return False
    try:
        words = [handler["command"], *handler["args"]] if "args" in handler else shlex.split(handler["command"])
        words = [os.path.expanduser(os.path.expandvars(word)) for word in words]
    except (ValueError, TypeError):
        return False
    at = next((n for n, word in enumerate(words) if os.path.basename(word).startswith("kovan-app")), None)
    if at is None or words[-2:] != ["hook", "claude"]:
        return False
    if not all(os.path.isfile(word) if "/" in word else shutil.which(word) or word.startswith("-") for word in words[:at + 1]):
        return False
    place, given = str(default_state_dir()), words[at + 1:-2]
    for n, word in enumerate(given):
        if word == "--state-dir" and n + 1 < len(given):
            place = given[n + 1]
        elif word.startswith("--state-dir="):
            place = word.partition("=")[2]
    return os.path.realpath(place) == os.path.realpath(folder)


def _calls(said: dict, folder: Path) -> str:
    """`ok`: for every question. `unknown`: for some of them, or in a way in which the answer may be lost."""
    found = "off"
    for group in (said.get("hooks") or {}).get("PermissionRequest") or []:
        for handler in group.get("hooks") or []:
            if _is_ours(handler, folder):
                if group.get("matcher") in (None, "", "*") and not any(handler.get(name) for name in ("if", "async", "asyncRewake")):
                    return "ok"
                found = "unknown"
    return found


def questions(folder: Path, listens: bool, home: Path | None = None) -> str:
    """Whether the questions of a new session of Claude Code come to this host. A project can still say otherwise for itself."""
    if not listens:
        return "off"
    home, sure = home or Path.home(), True
    for file in _of_others(home):
        try:
            said = _read(file)
        except (FileNotFoundError, NotADirectoryError):
            continue
        except STRANGE:
            sure = False
            continue
        if _locks(said):
            return "off"
        if said and file.name == "remote-settings.json":
            sure = False   # the copy of what a company sends has no written form: only a lock in it is certain
    try:
        said = _read(home / ".claude" / "settings.json")
        if said.get("disableAllHooks") is True:
            return "off"
        found = _calls(said, folder)
    except FileNotFoundError:
        return "off"
    except STRANGE:
        return "unknown"
    return "unknown" if found == "ok" and not sure else found


def report(kovan, program: str | None, folder: Path, listens: bool, ways: dict[str, str]) -> dict:
    """[ways]: the states of the addresses that the owner serves."""
    states = {"kovan": core(kovan), "claude": claude(program), "questions": questions(folder, listens),
              **{way: ways.get(way, "unused") for way in ("wifi", "tailscale")}}
    return {"checks": [{"id": id, "state": state} for id, state in states.items()], "kovan_version": version(kovan)}
