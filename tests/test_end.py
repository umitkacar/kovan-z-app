"""The end of a terminal: its reason reaches a phone that goes on typing, and it is the true one. On a real KOVAN."""

import contextlib
import errno
import json
import os
import socket
import ssl
import struct
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import terminal as its, tls  # noqa: E402
from kovan_app.terminal import BINARY, Terminal, View  # noqa: E402

# Asks for paste marks, gives them up at the first key, and lives on for as long as it was told.
GIVES_UP = r"""
import os, sys, time, tty
tty.setraw(0)
os.write(1, b"\x1b[?2004hREADY")
os.read(0, 1)
os.write(1, b"\x1b[?2004l")
time.sleep(float(sys.argv[1]))
"""


WAIT_S = 30   # these tests ask why it ended and not how soon; a computer without free memory can stand still for seconds


def told(line):
    """What the phone has got, for whoever has to find out why no end came."""
    return f"closed {line.closed}, said {line.said[-3:]}, picture ends in {line.picture[-120:]!r}"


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
            line.read(lambda its: its.end(), WAIT_S)
            self.assertEqual(line.end(), {"t": "end", "why": "agent_ended"}, told(line))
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
        line.read(lambda its: its.end(), WAIT_S)
        self.assertIsNotNone(line.end(), told(line))
        return line.end()

    def test_a_program_that_ends_has_not_changed_its_paste_mode(self):
        """Beside another window, and as the last one, with which the terminal server goes."""
        for lives, beside in ((0.05, True), (0.05, False), (0.6, True)):
            self.assertEqual(self.reason(lives, beside), {"t": "end", "why": "agent_ended"}, (lives, beside))
            self.tmux("kill-server")
            time.sleep(0.3)

    def test_a_program_that_lives_on_has(self):
        self.assertEqual(self.reason(30), {"t": "end", "why": "mode"})


class WhileAKeyIsOnItsWay(unittest.TestCase):
    """The view ends after the host has seen that it may write, and before it writes. Under a heavy load that is a wide gap; here
    the look in between waits for the end. A real view in a real pseudo terminal, without KOVAN. A Mac refuses the write (EIO),
    and the host once took that for a phone that is gone: it said nothing, and the phone saw a broken line."""

    def told(self, last_words):
        with tempfile.TemporaryDirectory() as folder:
            cert, key = tls.ensure_certificate(Path(folder))
            context = tls.server_context(cert, key)
        near, far = socket.socketpair()
        client, sides = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT), []
        client.check_hostname, client.verify_mode = False, ssl.CERT_NONE
        hands = threading.Thread(target=lambda: sides.append(context.wrap_socket(near, server_side=True)))
        hands.start()
        phone = client.wrap_socket(far)
        hands.join()
        self.addCleanup(phone.close)
        self.addCleanup(sides[0].close)

        ended = Path(tempfile.mkdtemp()) / "ended"
        looks = []

        def holds():
            until = time.monotonic() + 5
            while not ended.exists() and time.monotonic() < until:
                time.sleep(0.005)
            time.sleep(0.1)   # and the system has taken the terminal away
            looks.append(ended.exists())
            return True

        script = f'printf READY; read -r _ < "{ended}.go"; echo "kovan: {last_words}" >&2; : > "{ended}"; exit 1'
        os.mkfifo(f"{ended}.go")
        terminal = Terminal(sides[0], 0, None, lambda: (["/bin/sh", "-c", script], 80, 24), lambda: None, lambda: (80, 24),
                            lambda: True, holds=holds)
        runs = threading.Thread(target=terminal.run)
        runs.start()
        phone.settimeout(8)
        got = b""
        while b"READY" not in got:
            got += phone.recv(65_536)
        body, mask = struct.pack("!Q", int(time.time() * 1000)) + b"x", os.urandom(4)
        phone.sendall(bytes([0x80 | BINARY, 0x80 | len(body)]) + mask + bytes(c ^ mask[i % 4] for i, c in enumerate(body)))
        time.sleep(0.3)   # the key has arrived, and the host stands between its look and its write
        Path(f"{ended}.go").write_text("\n")
        with contextlib.suppress(OSError):
            while b'"end"' not in got and (part := phone.recv(65_536)):
                got += part
        runs.join(8)
        self.assertEqual(looks[:1], [True], "the view ended in the gap")
        start = got.find(b'{"t":"end"')
        return json.JSONDecoder().raw_decode(got[start:].decode("utf-8", "replace"))[0] if start >= 0 else None

    def test_the_reason_is_said_all_the_same(self):
        self.assertEqual(self.told("the program in this pane has ended"), {"t": "end", "why": "agent_ended"})
        self.assertEqual(self.told("target moved, closed"), {"t": "end", "why": "changed"})

    def test_a_phone_that_is_behind_with_drawing_is_told_as_well(self):
        """The host reads nothing for such a phone, so nothing told it that the view was over: it tried the key again and again, as fast
        as it could. Linux takes a key for a view that has ended, so the answer of a Mac is put in here."""
        write, says, most, tries = View.write, os.write, its.WAITING_MAX, []

        def as_on_a_mac(view, data):
            if view.child.poll() is None:
                return write(view, data)
            tries.append(data)
            its.WAITING_MAX = 0   # from here on the phone draws nothing

            def refuses(*_):
                raise OSError(errno.EIO, os.strerror(errno.EIO))
            os.write = refuses
            try:
                return write(view, data)
            finally:
                os.write = says
        self.addCleanup(setattr, View, "write", write)
        self.addCleanup(setattr, its, "WAITING_MAX", most)
        View.write = as_on_a_mac
        self.assertEqual(self.told("the program in this pane has ended"), {"t": "end", "why": "agent_ended"})
        self.assertEqual(len(tries), 1)

    def test_a_dead_view_takes_nothing_and_says_so_when_it_is_read(self):
        view = View(["/usr/bin/true"], 80, 24)
        self.addCleanup(view.close)
        view.child.wait(5)
        time.sleep(0.1)
        view.write(b"x")
        self.assertIsNone(view.read())


if __name__ == "__main__":
    unittest.main()
