"""Who runs behind a program that has started her and waits.

Where Claude Code may use the screen of a Mac, a small program of hers stands first in the pane, and she herself runs as its child (seen with
2.1.356). KOVAN names the first one, and the note about her session bears the number of the child."""
from __future__ import annotations

import ctypes
import os
import struct
import sys
from pathlib import Path

SOON_S = 10          # she comes at once; what an agent starts later is a helper of hers
CHILDREN_MAX = 256


def behind(pid: int, started: int) -> list[tuple[int, int]]:
    """The children that this very process has started at once and in its own group, so that they have the keys and the glass of the pane. Each
    with its start as KOVAN counts it. What an agent runs has a group of its own."""
    me = about(pid)
    if me is None or me[2] != started:
        return []
    found = []
    for child in children(pid):
        its = about(child)
        if its and its[0] == pid and its[1] == me[1] and 0 <= its[2] - started <= SOON_S * a_second():
            found.append((child, its[2]))
    return found


def about(pid: int) -> tuple[int, int, int] | None:
    """Its parent, its group, its start."""
    if sys.platform == "linux":
        try:
            fields = Path(f"/proc/{pid}/stat").read_text().rpartition(")")[2].split()
        except OSError:
            return None
        return int(fields[1]), int(fields[2]), int(fields[19])
    info = ctypes.create_string_buffer(136)                          # struct proc_bsdinfo
    if ctypes.CDLL(None).proc_pidinfo(pid, 3, 0, info, 136) != 136:
        return None
    seconds, more = struct.unpack_from("=QQ", info, 120)
    return struct.unpack_from("=I", info, 16)[0], struct.unpack_from("=I", info, 100)[0], seconds * 1_000_000 + more


def children(pid: int) -> list[int]:
    if sys.platform == "linux":
        try:
            return [int(one) for one in Path(f"/proc/{pid}/task/{pid}/children").read_text().split()[:CHILDREN_MAX]]
        except OSError:
            return []
    room = (ctypes.c_int * CHILDREN_MAX)()
    size = ctypes.CDLL(None).proc_listpids(6, pid, room, ctypes.sizeof(room))   # PROC_PPID_ONLY
    return [one for one in room[:max(size, 0) // 4] if one]


def a_second() -> int:
    return os.sysconf("SC_CLK_TCK") if sys.platform == "linux" else 1_000_000
