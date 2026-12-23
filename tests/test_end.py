"""The end of a terminal: its reason reaches a phone that goes on typing, and it is the true one. On a real KOVAN."""

import contextlib
import sys
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402

# Asks for paste marks, gives them up at the first key, and lives on for as long as it was told.
GIVES_UP = r"""
import os, sys, time, tty
tty.setraw(0)
os.write(1, b"\x1b[?2004hREADY")
os.read(0, 1)
os.write(1, b"\x1b[?2004l")
time.sleep(float(sys.argv[1]))
"""


class End(test_terminal.Live):
    def opened(self, who):
        line = self.phone.open(*who)
        self.addCleanup(line.close)
        line.read(lambda its: b"READY" in its.picture or its.end(), 8)
        self.assertIsNone(line.end())
        return line

    def types_on(self, line, stop, size=1):
        """A person who has not seen yet that it is over."""
        with contextlib.suppress(OSError):
            while not stop.is_set():
                line.type(b"x" * size)
                time.sleep(0.002)

    def test_it_reaches_whoever_types_on(self):
        for n in range(4):
            line, stop = self.opened(self.pane(f"w{n}", "printf READY; exec cat")), threading.Event()
            typist = threading.Thread(target=self.types_on, args=(line, stop))
            typist.start()
            time.sleep(0.2)
            self.tmux("kill-session", "-t", f"w{n}")
            time.sleep(0.8)   # the phone is slow to read as well
            with contextlib.suppress(OSError):
                line.read(None, 3)
            stop.set()
            typist.join()
            self.assertIn((line.end() or {}).get("why"), ("agent_ended", "changed"), n)
            self.assertEqual(line.closed, 1000, n)

    def test_the_last_window_of_all(self):
        """Without its server KOVAN speaks of tmux, and that is no old KOVAN."""
        for _ in range(4):
            line = self.opened(self.pane("work", "printf READY; exec cat"))
            line.type(b"\x04")
            line.read(lambda its: its.end(), 6)
            self.assertEqual(line.end(), {"t": "end", "why": "agent_ended"})
            self.tmux("kill-server")
            time.sleep(0.3)

    def test_it_listens_for_a_moment(self):
        """A computer that closes over unread keys throws away what is still on its way to the phone (seen on Linux)."""
        line = self.opened(self.pane("work", "printf READY; exec cat"))
        self.tmux("kill-session", "-t", "work")
        line.read(None, 6)
        self.assertEqual(line.closed, 1000)
        for _ in range(40):
            line.type(b"x" * 1_000)
            time.sleep(0.01)

    def test_nobody_holds_it_by_typing_on(self):
        line, stop = self.opened(self.pane("work", "printf READY; exec cat")), threading.Event()
        typist = threading.Thread(target=self.types_on, args=(line, stop, 4_000))
        self.tmux("kill-session", "-t", "work")
        begin = time.monotonic()
        typist.start()
        terminals = self.server.RequestHandlerClass.terminals
        while any(terminals.values()) and time.monotonic() < begin + 12:
            time.sleep(0.05)
        stop.set()
        typist.join()
        self.assertLess(time.monotonic() - begin, 8)

    def reason(self, lives, beside=False):
        if beside:
            self.pane("beside", "exec cat")
        (self.tmp / "gives_up.py").write_text(GIVES_UP)
        line = self.opened(self.pane("work", f"exec {sys.executable} -I {self.tmp}/gives_up.py {lives}"))
        line.type(b"\x1b[200~" + b"a long paste " * 20 + b"\x1b[201~")
        with contextlib.suppress(OSError):
            for _ in range(30):
                line.type(b"\x1b[200~" + b"and more of it " * 20 + b"\x1b[201~")
                time.sleep(0.01)
        line.read(lambda its: its.end(), 6)
        return line.end()

    def test_a_program_that_ends_has_not_changed_its_paste_mode(self):
        """Beside another window, and as the last one, with which the terminal server goes."""
        for lives, beside in ((0.05, True), (0.05, False), (0.6, True)):
            self.assertEqual(self.reason(lives, beside), {"t": "end", "why": "agent_ended"}, (lives, beside))
            self.tmux("kill-server")
            time.sleep(0.3)

    def test_a_program_that_lives_on_has(self):
        self.assertEqual(self.reason(30), {"t": "end", "why": "mode"})


if __name__ == "__main__":
    unittest.main()
