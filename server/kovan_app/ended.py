"""When an agent that is done had her last word.

KOVAN says that she is done, and not since when. Codex leaves "Goal achieved" on her screen for days, so a phone could not tell
an end that its person has seen from a new one. Each of the two programs keeps a record of its own; only its TIME is read here,
never a word in it."""

from __future__ import annotations

import contextlib
import ctypes
import os
import re
import stat
import struct
import sys

from . import ask, talk

# The record that Codex holds open while she runs: ~/.codex/sessions/2026/12/20/rollout-….jsonl, or below her CODEX_HOME.
RECORD = re.compile(r"/sessions/\d{4}/\d\d/\d\d/rollout-[^/]+\.jsonl\Z")
FILES_MAX = 4096


def open_files(pid: int) -> list[str]:
    """The paths of the files that a process of this person holds open. Empty when nobody may say so."""
    if sys.platform == "linux":
        found = []
        with contextlib.suppress(OSError):
            for entry in os.scandir(f"/proc/{pid}/fd"):
                with contextlib.suppress(OSError):
                    found.append(os.readlink(entry.path))
        return found
    room = ctypes.create_string_buffer(8 * FILES_MAX)                       # struct proc_fdinfo: number, kind
    size = ask.libc().proc_pidinfo(pid, 1, ctypes.c_uint64(0), room, len(room))   # PROC_PIDLISTFDS
    found = []
    for number, kind in struct.iter_unpack("=iI", room.raw[:max(size, 0) // 8 * 8]):
        info = ctypes.create_string_buffer(1200)                            # struct vnode_fdinfowithpath
        if kind == 1 and ask.libc().proc_pidfdinfo(pid, number, 2, info, 1200) == 1200:   # a file; PROC_PIDFDVNODEPATHINFO
            found.append(os.fsdecode(info.raw[176:].split(b"\0", 1)[0]))
    return found


def done_ms(process: str) -> int | None:
    """None when it cannot be known: then nobody may take the end for one that was seen."""
    pid, started = (int(part) for part in process.split("."))
    if ask.family(pid)[:1] != [(pid, started)]:
        return None
    with contextlib.suppress(talk.NoTalk):   # Claude Code says it herself
        at = talk.note(process).get("statusUpdatedAt")
        return at if type(at) is int else None
    times = []
    for path in open_files(pid):
        if RECORD.search(path):
            with contextlib.suppress(OSError):
                its = os.stat(path, follow_symlinks=False)
                if stat.S_ISREG(its.st_mode) and its.st_uid == os.getuid():
                    times.append(its.st_mtime_ns // 1_000_000)
    return max(times, default=None)
