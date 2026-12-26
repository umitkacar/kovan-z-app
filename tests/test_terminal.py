"""Contract 2 against a real KOVAN on a private tmux server: signatures, pairing with a key, and the live terminal both ways.

The phone here signs with the system's openssl and speaks WebSocket over TLS by hand, so nothing of the server's own code
judges the server."""
import base64
import contextlib
import hashlib
import http.client
import io
import json
import os
import pty
import re
import secrets
import select
import shutil
import signal
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "server"))
from kovan_app import signed, terminal, tls  # noqa: E402
from kovan_app.http import make_server, serve_in_thread  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402
from kovan_app.screen import PaneGone, core_path  # noqa: E402
from kovan_app.store import Store  # noqa: E402
from kovan_app.terminal import (  # noqa: E402
    BINARY,
    PRESENT,
    PRESENT_S,
    SILENT_S,
    TYPED_MAX,
    UNDRAWN_MAX,
    Broken,
    Messages,
    Terminal,
    Typed,
    ending,
)

KOVAN = os.environ.get("KOVAN_BIN")
V2 = ROOT / "tests" / "contract" / "v2"


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()

signed.PATIENCE_S = 60   # a real phone asks again when the computer is busy; this one asks once, and many tests run beside it


class Phone:
    """A P-256 key made by openssl, and requests signed with it."""

    def __init__(self, folder, address, fingerprint):
        self.key, self.address, self.fingerprint, self.id = folder / f"{secrets.token_hex(4)}.pem", address, fingerprint, None
        subprocess.run(["/usr/bin/openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", str(self.key)],
                       check=True, capture_output=True)
        der = subprocess.run(["/usr/bin/openssl", "ec", "-in", str(self.key), "-pubout", "-outform", "DER"], check=True,
                             capture_output=True).stdout
        self.public = b64(der[-65:])
        self.context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        self.context.check_hostname, self.context.verify_mode = False, ssl.CERT_NONE
        self.ahead = 0   # how far this phone's clock is ahead, in milliseconds

    def now(self):
        return int(time.time() * 1000) + self.ahead

    def headers(self, method, target, body=b"", at=None, nonce=None):
        at, nonce = str(at or self.now()), nonce or b64(secrets.token_bytes(16))
        path, _, query = target.partition("?")
        text = "\n".join(["kovan-app-v2", self.fingerprint, method, path, query, at, nonce, hashlib.sha256(body).hexdigest()])
        done = subprocess.run(["/usr/bin/openssl", "dgst", "-sha256", "-sign", str(self.key)], input=text.encode(), check=True,
                              capture_output=True)
        return {"Kovan-Time": at, "Kovan-Nonce": nonce, "Kovan-Signature": b64(done.stdout),
                **({"Kovan-Device": self.id} if self.id else {})}

    def ask(self, method, target, body=None, headers=None):
        data = b"" if body is None else json.dumps(body).encode()
        conn = http.client.HTTPSConnection(*self.address, context=self.context, timeout=20)
        try:
            conn.request(method, target, data or None, self.headers(method, target, data) if headers is None else headers)
            reply = conn.getresponse()
            return reply.status, json.loads(reply.read())
        finally:
            conn.close()

    def open(self, pin, process, **more):
        return Line(self, pin, process, **more)


class Line:
    """One WebSocket, as an app has it."""

    def __init__(self, phone, pin, process, headers=None, answers=True, **more):
        query = "&".join(f"{k}={v}" for k, v in sorted({"pin": pin, "process": process, **more}.items()))
        target = f"/v2/terminal?{query}"
        plain = socket.create_connection(phone.address, 20)
        plain.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.sock, self.phone, self.answers = phone.context.wrap_socket(plain), phone, answers
        lines = {"Host": "x", "Upgrade": "websocket", "Connection": "Upgrade", "Sec-WebSocket-Version": "13",
                 "Sec-WebSocket-Key": base64.b64encode(os.urandom(16)).decode(), **(headers or phone.headers("GET", target))}
        self.sock.sendall((f"GET {target} HTTP/1.1\r\n" + "".join(f"{k}: {v}\r\n" for k, v in lines.items()) + "\r\n").encode())
        head = b""
        while b"\r\n\r\n" not in head:
            part = self.sock.recv(1)
            if not part:
                break
            head += part
        self.status = int(head.split()[1])
        self.buffer, self.picture, self.said, self.closed, self.total = b"", b"", [], None, 0
        self.pings, self.pinged = True, time.monotonic()

    def send(self, kind, data, size=None):
        mask, n = os.urandom(4), len(data) if size is None else size
        head = bytes([0x80 | kind]) + (bytes([0x80 | n]) if n < 126 else bytes([0x80 | 126]) + struct.pack("!H", n) if n < 65536
                                       else bytes([0x80 | 127]) + struct.pack("!Q", n))
        self.sock.sendall(head + mask + bytes(x ^ mask[i % 4] for i, x in enumerate(data)))

    def type(self, data, at=None):
        self.send(2, struct.pack("!Q", at or self.phone.now()) + data)

    def tell(self, **words):
        self.send(1, json.dumps(words).encode())

    def read(self, until=None, seconds=8):
        """Reads until the condition holds or the line has closed."""
        end = time.monotonic() + seconds
        while time.monotonic() < end and not (until and until(self)) and self.closed is None:
            if self.pings and time.monotonic() - self.pinged > 5:
                self.pinged = time.monotonic()
                with contextlib.suppress(OSError):
                    self.send(9, b"")
            if not self.sock.pending() and not select.select([self.sock], [], [], 0.05)[0]:
                continue
            try:
                data = self.sock.recv(65536)
            except (ssl.SSLError, ConnectionError):
                data = b""
            if not data:
                self.closed = self.closed or 0
                break
            self.buffer += data
            while self._one():
                pass
        return self

    def _one(self):
        b = self.buffer
        if len(b) < 2:
            return False
        n, at = b[1] & 127, 2
        if n > 125:
            wide = 2 if n == 126 else 8
            if len(b) < 2 + wide:
                return False
            n, at = int.from_bytes(b[2:2 + wide], "big"), 2 + wide
        if len(b) < at + n:
            return False
        kind, body, self.buffer = b[0] & 15, b[at:at + n], b[at + n:]
        if kind == 2:
            self.picture, self.total = self.picture + body, self.total + n
            if self.answers:   # the engine's answers to KOVAN's view, in their order
                for q in re.findall(rb"\x1b\[5n|\x1b\[\?2004\$p", body):
                    self.type(b"\x1b[0n" if q.endswith(b"5n") else b"\x1b[?2004;1$y")
        elif kind == 1:
            self.said.append(json.loads(body))
        elif kind == 8:
            self.closed = int.from_bytes(body[:2], "big") if body else 0
        return True

    def end(self):
        return next((w for w in self.said if w["t"] == "end"), None)

    def close(self):
        with contextlib.suppress(OSError):
            self.sock.close()


class WebSocketBytes(unittest.TestCase):
    @staticmethod
    def frame(kind, data, last=True, masked=True):
        mask = b"\x01\x02\x03\x04"
        head = bytes([(0x80 if last else 0) | kind, (0x80 if masked else 0) | min(len(data), 126)])
        head += struct.pack("!H", len(data)) if len(data) > 125 else b""
        return head + (mask + bytes(x ^ mask[i % 4] for i, x in enumerate(data)) if masked else data)

    def test_messages_come_whole_however_they_are_cut(self):
        data = self.frame(2, b"a" * 300) + self.frame(2, b"one", last=False) + self.frame(9, b"p") + self.frame(0, b"two") \
            + self.frame(1, "ğ".encode())
        want = [(2, b"a" * 300), (9, b"p"), (2, b"onetwo"), (1, "ğ".encode())]
        for step in (1, 7, len(data)):
            box, got = Messages(), []
            for at in range(0, len(data), step):
                got += box.take(data[at:at + step])
            self.assertEqual(got, want)

    def test_what_no_client_may_send_closes_with_its_number(self):
        f = self.frame
        for data, number in ((f(2, b"x", masked=False), 1002), (f(0, b"x"), 1002), (f(3, b"x"), 1002),
                             (f(2, b"x", last=False) + f(2, b"y"), 1002), (f(9, b"x", last=False), 1002), (f(9, b"x" * 126), 1002),
                             (bytes([0xC2, 0x81]) + b"1234x", 1002), (f(1, b"x" * 4097), 1009),
                             (bytes([0x82, 0xFF]) + struct.pack("!Q", 65537), 1009),
                             (f(2, b"x" * 40000, last=False) + f(0, b"x" * 40000), 1009)):
            with self.subTest(data=data[:6]), self.assertRaises(Broken) as broken:
                Messages().take(data)
            self.assertEqual(broken.exception.args[0], number)

    def test_the_last_sentence_of_the_view_becomes_a_word(self):
        self.assertEqual(ending("kovan: own-window foreground process changed or unavailable", True), ("agent_ended", None))
        self.assertEqual(ending("kovan: --own-window requires a single-pane window", False), ("refused", "split"))
        self.assertEqual(ending("kovan: --own-window requires a single-pane window", True), ("changed", None))
        self.assertEqual(ending("kovan: managed machine is monitor only", True), ("refused", "managed"))
        self.assertEqual(ending("something new", True), ("other", None))

    def test_a_computer_that_is_busy_is_not_an_old_one(self):
        """The phone leaves the live terminal for good when it hears of an old core. Only two sentences of KOVAN mean one."""
        for sentence in ("missing KOVAN tmux core; run make core",
                         "this tmux is 3.4. KOVAN shows what runs there, and opens it only on tmux 3.8 or newer or on its own server: kovan start"):
            for was_open in (True, False):
                self.assertEqual(ending(f"kovan: {sentence}", was_open), ("refused", "old_core"), sentence)
        for sentence in ("tmux client timed out", "tmux did not answer to its end; this computer is very busy", "unexpected answer from tmux",
                         "unexpected answer about the pane", "connection timed out", "invalid tmux inventory header",
                         "tmux source-file failed; check session, target and socket (tmux: server exited unexpectedly)",
                         "a sentence about tmux that nobody has written yet"):
            for was_open in (True, False):
                self.assertEqual(ending(f"kovan: {sentence}", was_open), ("moment", None), sentence)


class LongPaste(unittest.TestCase):
    def test_signs_of_life_that_wait_outside_are_not_missed(self):
        """The view takes nothing for a while and a megabyte waits: the phone is not read, and it is not silent."""
        here, there = socket.socketpair()
        self.addCleanup(here.close)
        self.addCleanup(there.close)
        master, slave = os.openpty()
        self.addCleanup(os.close, master)
        self.addCleanup(os.close, slave)
        looks = []

        def listed():
            looks.append(1)
            return len(looks) < 2
        line = Terminal(here, 0, None, None, lambda: None, lambda: None, listed)
        line.typed.add(line.clock(), b"\x1b[200~" + b"x" * TYPED_MAX)
        line.heard -= SILENT_S + 1
        self.assertEqual(line.carry(type("V", (), {"master": master})(), (80, 24)), "revoked", "and not silent")

    def test_a_look_without_an_answer_ends_it(self):
        """Not while the phone draws nothing: then nothing of the view is read, and no answer either."""
        for undrawn, want in ((0, "other"), (UNDRAWN_MAX, "revoked")):
            here, there = socket.socketpair()
            master, slave = os.openpty()
            looks = []

            def listed(looks=looks):
                looks.append(1)
                return len(looks) < 3
            line = Terminal(here, 0, None, None, lambda: None, lambda: None, listed)
            line.typed.asked, line.sent = 1, undrawn
            line.waits = time.monotonic() - PRESENT_S - 1
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(line.carry(type("V", (), {"master": master, "over": False})(), (80, 24)), want)
            here.close(), there.close(), os.close(master), os.close(slave)


class LastPicture(unittest.TestCase):
    def test_the_word_that_wipes_it_goes_nowhere_wherever_it_was_cut(self):
        whole = b"\x1b[?1049hpicture\x1b[?25h\x1b[?1049l"
        for cut in range(len(whole) + 1):
            line = Terminal(None, 0, None, None, lambda: None, None, None)
            pieces = [whole[:cut], whole[cut:], None]
            view = type("V", (), {"read": lambda self, pieces=pieces: pieces.pop(0)})()
            self.assertEqual([line.keep(view), line.keep(view), line.keep(view)], [True, True, False])
            got, at = b"", 0
            while at < len(line.to_phone):
                size = line.to_phone[at + 1]
                got, at = got + line.to_phone[at + 2:at + 2 + size], at + 2 + size
            self.assertEqual((got, line.sent), (whole[:-8], len(whole) - 8), cut)

    def test_present_counts_only_what_the_phone_gets(self):
        whole = b"old\x1b[?1049lmore" + PRESENT
        for cut in range(len(whole) + 1):
            line = Terminal(None, 0, None, None, lambda: None, None, None)
            pieces = [whole[:cut], whole[cut:], None]
            view = type("V", (), {"read": lambda self, pieces=pieces: pieces.pop(0)})()
            line.typed.asked = 1
            line.keep(view), line.keep(view), line.keep(view)
            self.assertEqual(re.findall(rb'"present","bytes":(\d+)', bytes(line.to_phone)), [b"%d" % (7 + len(PRESENT))], cut)

    def test_what_only_looks_like_it_comes_through(self):
        for data in (b"a\x1b[?1049", b"\x1b", b"\x1b[?104h"):
            line = Terminal(None, 0, None, None, lambda: None, None, None)
            pieces = [data, None]
            view = type("V", (), {"read": lambda self, pieces=pieces: pieces.pop(0)})()
            line.keep(view), line.keep(view)
            self.assertEqual(line.sent, len(data), data)


class LateKeys(unittest.TestCase):
    def setUp(self):
        self.now = 10_000
        self.typed = Typed(lambda: self.now)

    def take(self):
        data = self.typed.next()
        out = None if data is None else bytes(data)
        if data:
            data.clear()
        return out

    def test_a_key_that_waited_here_is_late_too(self):
        self.typed.add(self.now, b"first")
        self.typed.add(self.now, b"1\r")
        self.assertEqual(self.take(), b"first")
        self.now += 2001
        self.assertIsNone(self.take())
        self.typed.add(self.now - 2001, b"1")
        self.typed.add(self.now, b"\r")
        self.assertIsNone(self.take())
        self.assertEqual((self.take(), len(self.typed)), (b"", 0), "nothing behind a late key is typed")
        self.typed.add(self.now - 2000, b"in time")
        self.assertEqual((self.take(), len(self.typed)), (b"in time", 0))

    def test_a_slow_opening_gives_late_keys_no_more_time(self):
        # The opening was 5 seconds on its way, so the clocks seem to be 5 seconds apart. The first quick key shows that they
        # are not.
        line = Terminal(None, 5000, None, None, None, None, None, clock=lambda: self.now)
        line.hear(BINARY, struct.pack("!Q", self.now - 10) + b"a", None)
        self.assertEqual(bytes(line.typed.next()), b"a")
        line.typed.now.clear()
        line.hear(BINARY, struct.pack("!Q", self.now - 2100) + b"1", None)
        self.assertIsNone(line.typed.next())

    def test_a_paste_that_has_begun_goes_on_wherever_it_was_cut(self):
        whole = b"\x1b[200~" + b"x" * 30 + b"\x1b[201~"
        for cut in range(6, len(whole)):
            typed = self.typed = Typed(lambda: self.now)
            typed.add(self.now, whole[:cut])
            typed.add(self.now, whole[cut:])
            typed.add(self.now, b"1\r")
            self.assertEqual(self.take(), whole[:cut])
            self.now += 60_000
            self.assertEqual(self.take(), whole[cut:], cut)
            self.assertIsNone(self.take(), "the key behind it is late")

    def test_a_key_from_before_the_present_picture_is_late(self):
        self.typed.looks(False)
        self.typed.add(self.now, b"a")
        self.assertEqual((self.take(), self.take()), (b"\x1b[2t", b"a"), "that is KOVAN's to judge")
        self.typed.looks(True)
        self.typed.looks(True)
        self.assertEqual((self.take(), self.take()), (b"\x1b[1t", b"\x1b[1t"))
        self.typed.add(self.now, b"\x1b[0n")
        self.assertEqual(self.take(), b"\x1b[0n", "the engine is no person")
        self.typed.present()
        self.typed.add(self.now, b"\r")
        self.assertIsNone(self.take(), "one answer is still to come")
        self.now += 100
        self.typed.present()
        self.typed.add(self.now - 1, b"\r")
        self.assertIsNone(self.take(), "pressed before the picture")
        self.typed.add(self.now, b"y")
        self.assertEqual(self.take(), b"y")

    def test_a_look_waits_for_the_end_of_a_paste(self):
        self.typed.add(self.now, b"\x1b[200~half")
        self.typed.looks(False)
        self.typed.looks(True)
        self.assertEqual((self.take(), self.take()), (b"\x1b[200~half", b""))
        self.typed.add(self.now, b" and half\x1b[201~")
        self.typed.add(self.now, b"\r")
        self.assertEqual([self.take() for _ in range(3)], [b" and half\x1b[201~", b"\x1b[2t", b"\x1b[1t"])
        self.assertIsNone(self.take())

    def test_the_answer_is_found_wherever_it_was_cut(self):
        whole = b"old" + PRESENT + b"more" + PRESENT + b"!"
        for cut in range(len(whole) + 1):
            line, pieces = Terminal(None, 0, None, None, lambda: None, None, None), [whole[:cut], whole[cut:]]
            view = type("V", (), {"read": lambda self: pieces.pop(0)})()
            line.typed.asked = 2
            line.keep(view)
            line.keep(view)
            said = re.findall(rb'"present","bytes":(\d+)', bytes(line.to_phone))
            self.assertEqual([int(n) for n in said], [3 + len(PRESENT), 7 + 2 * len(PRESENT)], cut)
            self.assertEqual(line.typed.asked, 0)

    def test_an_answer_of_the_engine_is_never_late(self):
        for answer in (b"\x1b[0n", b"\x1b[?2004;1$y", b"\x1b[?1007;2$y\x1b[0n", b"\x1b[12;40R"):
            self.typed.add(0, answer)
            self.assertEqual(self.take(), answer)
        for key in (b"\x1b[A", b"\x1b[0n1", b"y", b"\x1b[1;5C"):
            self.typed.add(0, key)
            self.assertIsNone(self.take(), key)


class Signatures(unittest.TestCase):
    """The gate with the vectors, which come from another signer."""

    def setUp(self):
        v = json.loads((V2 / "signature.json").read_text())
        self.v, self.now = v, v["now_ms"]
        self.gate = signed.Gate(v["fingerprint"], lambda: self.now)
        self.key = signed.point(v["public_key"])

    def check(self, r, who="p", **change):
        headers = {"Kovan-Time": str(self.v["now_ms"]), "Kovan-Nonce": self.v["nonce"], "Kovan-Signature": r["signature"], **change}
        return self.gate.check(who, self.key, headers, r["method"], r["path"] + ("?" + r["query"] if r["query"] else ""),
                               hashlib.sha256(r["body"].encode()).hexdigest())

    def word(self, *args, **change):
        with self.assertRaises(signed.Refused) as refused:
            self.check(*args, **change)
        return refused.exception.word

    def test_the_vectors_pass_once(self):
        for n, r in enumerate(self.v["requests"]):
            self.assertEqual(self.check(r, who=f"p{n}"), self.v["now_ms"])
            self.assertEqual(self.word(r, who=f"p{n}"), "repeated")

    def test_a_claim_leaves_no_word(self):
        for _ in range(2):
            self.check(self.v["requests"][0], who=None)
        self.assertEqual(self.gate.words, {})

    def test_each_part_is_signed(self):
        r = self.v["requests"][2]
        for change in ({"method": "GET"}, {"path": "/v2/stop"}, {"query": "a=1"}, {"body": r["body"].replace("Test", "test")}):
            self.assertEqual(self.word({**r, **change}), "unauthorized", change)
        self.assertEqual(self.word(r, **{"Kovan-Time": str(self.now + 1)}), "unauthorized")
        self.assertEqual(self.word(r, **{"Kovan-Nonce": b64(b"x" * 16)}), "unauthorized")
        for missing in ("Kovan-Time", "Kovan-Nonce", "Kovan-Signature"):
            self.assertEqual(self.word(r, **{missing: ""}), "unauthorized")
        self.gate.fingerprint = "f" * 64
        self.assertEqual(self.word(r), "unauthorized", "another computer")

    def test_a_bad_signature_learns_nothing_and_leaves_nothing(self):
        r = self.v["requests"][0]
        self.now += 10**9
        self.assertEqual(self.word({**r, "path": "/v2/x"}), "unauthorized", "not clock")
        self.assertEqual(self.gate.words, {})
        self.assertEqual(self.word(r), "clock")
        self.assertEqual(self.gate.words, {})

    def test_the_window_has_two_sides_and_the_start_is_a_border(self):
        r, given = self.v["requests"][0], self.v["now_ms"]
        for away, word in ((30_000, None), (30_001, "clock"), (-30_000, None), (-30_001, "clock")):
            self.now = given + away
            self.gate.words.clear()
            if word:
                self.assertEqual(self.word(r), word)
            else:
                self.check(r)
        self.now, self.gate.started = given, given + 1
        self.gate.words.clear()
        self.assertEqual(self.word(r), "repeated")

    def test_only_a_point_of_the_curve_is_a_key(self):
        good = signed.raw(self.v["public_key"])
        for bad in (good[:-1] + bytes([good[-1] ^ 1]), good[:64], b"\x02" + good[1:33], b"\x04" + bytes(64), b"\x04" + b"\xff" * 64):
            self.assertIsNone(signed.point(b64(bad)))
        self.assertIsNone(signed.point(None))
        self.assertIsNone(signed.point(self.v["public_key"] + "="))


def note(process, session, status="idle"):
    """What Claude Code writes about herself, for the process of a stand-in."""
    pid = int(process.split(".")[0])
    if sys.platform == "linux":
        start = Path(f"/proc/{pid}/stat").read_text().rpartition(")")[2].split()[19]
    else:
        start = subprocess.run(["ps", "-o", "lstart=", "-p", str(pid)], capture_output=True, text=True,
                               env={"TZ": "UTC", "LC_ALL": "C"}).stdout.strip()
    return {"pid": pid, "sessionId": session, "procStart": start, "status": status}


def tmux(sock, *args):
    """What the terminal server at `sock` answers. "kill-server" comes back when every program in the panes is gone: a shell that ends
    writes its history into the home of the test, and so into a folder that somebody has just taken away."""
    def ask(*args):
        return subprocess.run([str(core_path(KOVAN)), "-f", "/dev/null", "-S", str(sock), *args], capture_output=True, text=True, timeout=20).stdout
    if args != ("kill-server",):
        return ask(*args)
    left = {int(pid): name for pid, name in (row.split(" ", 1) for row in ask("list-panes", "-a", "-F", "#{pane_pid} #{pane_current_command}").splitlines())}
    said, end = ask(*args), time.monotonic() + 10
    while left:
        for pid in list(left):
            try:
                os.kill(pid, 0)
            except ProcessLookupError:
                del left[pid]
        if left and time.monotonic() > end:
            raise AssertionError(f"still there behind the end of its terminal: {left}")
        time.sleep(0.02)
    return said


@unittest.skipUnless(KOVAN and os.path.isabs(KOVAN), "NOT RUN: needs KOVAN_BIN, a KOVAN with an own view on this system")
class Live(unittest.TestCase):
    """A real KOVAN with its own server, the host, and a paired phone."""

    def setUp(self):
        holder = tempfile.TemporaryDirectory(prefix="kvt-", dir="/tmp")
        self.addCleanup(holder.cleanup)
        self.tmp = Path(holder.name)
        old = dict(os.environ)
        self.addCleanup(lambda: (os.environ.clear(), os.environ.update(old)))
        for name in ("TMUX", "TMUX_PANE", "KOVAN_ACTIVITY_FILE"):
            os.environ.pop(name, None)
        os.environ.update(HOME=str(self.tmp), XDG_STATE_HOME=str(self.tmp / "state"), TMUX_TMPDIR=str(self.tmp))
        self.sock = str(self.tmp / "s")
        self.addCleanup(self.tmux, "kill-server")
        self.kovan = Kovan(KOVAN, socket=self.sock)
        (self.tmp / "phones").mkdir(mode=0o700)
        self.store = Store(self.tmp / "phones")
        cert, key = tls.ensure_certificate(self.tmp / "phones")
        self.server = make_server("127.0.0.1", 0, self.store, self.kovan, tls.server_context(cert, key), "test-mac",
                                  tls.fingerprint(cert))
        serve_in_thread(self.server)
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.phone = self.paired()

    def tmux(self, *args):
        return tmux(self.sock, *args).rstrip("\n")

    def paired(self, allow=True):
        phone = Phone(self.tmp, self.server.server_address, self.server.RequestHandlerClass.gate.fingerprint)
        code, _ = self.store.new_code()
        status, body = phone.ask("POST", "/v2/pair", {"code": code, "device_name": "My iPhone", "key": phone.public})
        self.assertEqual((status, body["status"]), (202, "waiting"), body)
        self.assertTrue(self.store.pending(code)["types"])
        self.store.answer(code, allow)
        status, body = phone.ask("POST", "/v2/pair", {"code": code, "claim": body["claim"]}, headers={})
        if allow:
            self.assertEqual((status, set(body)), (200, {"version", "device_id", "server_name"}))
            phone.id = body["device_id"]
        else:
            self.assertEqual((status, body["error"]), (403, "pairing_refused"))
        return phone

    def pane(self, name, command, columns=100, rows=30):
        self.tmux("new-session", "-d", "-s", name, "-x", str(columns), "-y", str(rows), "-c", str(self.tmp), command)
        time.sleep(0.4)
        return self.who(name)

    def who(self, name):
        seen = json.loads(subprocess.run([KOVAN, "-S", self.sock, "snapshot", "--names"], capture_output=True).stdout)
        from kovan_app.kovan import pin_text, process_text
        row = next(p for p in seen["panes"] if p["session"] == name)
        return pin_text(row["pin"]), process_text(row["process"])

    def person(self, name):
        """Somebody at the computer, before the session of this name. Gives what types there."""
        fd, theirs = pty.openpty()
        its = subprocess.Popen([str(core_path(KOVAN)), "-f", "/dev/null", "-S", self.sock, "attach", "-t", name], stdin=theirs, stdout=theirs,
                               stderr=theirs, env={**os.environ, "TERM": "xterm-256color"}, start_new_session=True)
        os.close(theirs)

        def drawn():
            with contextlib.suppress(OSError):
                while os.read(fd, 65_536):
                    pass
        reader = threading.Thread(target=drawn, daemon=True)
        reader.start()

        def leaves():
            its.kill()
            its.wait()
            reader.join(5)
            os.close(fd)
        self.addCleanup(leaves)
        time.sleep(1.2)   # to have come counts as well, by the second
        return lambda data: os.write(fd, data)

    def line(self, *who, phone=None, **more):
        line = (phone or self.phone).open(*who, **more)
        self.addCleanup(line.close)
        return line

    def ready(self, *who, sees=b"READY", **more):
        line = self.line(*who, **more).read(lambda x: sees in x.picture)
        self.assertEqual(line.status, 101)
        self.assertIn(sees, line.picture, line.said)
        time.sleep(0.2)
        line.read(seconds=0.1)
        return line

    def got(self, name, want, seconds=4):
        end = time.monotonic() + seconds
        while time.monotonic() < end and (self.tmp / name).read_bytes() != want:
            time.sleep(0.05)
        self.assertEqual((self.tmp / name).read_bytes(), want)


@unittest.skipUnless(KOVAN and os.path.isabs(KOVAN), "NOT RUN: needs KOVAN_BIN, a KOVAN with an own view on this system")
class LiveTerminal(Live):
    def test_a_program_that_ends_late_leaves_no_folder(self):
        its = Live()
        try:
            its.setUp()
            its.pane("late", "trap 'sleep 0.7; mkdir -p \"$HOME\"; echo x > \"$HOME/history\"; exit' HUP TERM; while :; do sleep 0.1; done")
        finally:
            its.doCleanups()
        time.sleep(1.5)
        self.assertFalse(its.tmp.exists(), "it has written into its home behind the test")

    def test_colours_come_and_turkish_letters_go_byte_for_byte(self):
        who = self.pane("work", r"stty raw -echo; printf '\033[32mREADY\033[0m'; exec cat > in")
        line = self.ready(*who)
        self.assertEqual(line.said[0], {"t": "open", "columns": 100, "rows": 30, "fits": True})
        self.assertRegex(line.picture, rb"\x1b\[[0-9;]*32mREADY")
        text = "ğüşıöç ĞÜŞİÖÇ €\r".encode()
        line.type(text)
        self.got("in", text)

    def test_agents_say_who_can_be_reached(self):
        alone = self.pane("alone", "printf READY; exec cat", 120, 35)
        self.pane("split", "exec cat")
        self.tmux("split-window", "-d", "-t", "split", "cat")
        # KOVAN's own sidebar is no neighbour.
        self.pane("side", "exec cat")
        side = self.tmux("split-window", "-h", "-d", "-P", "-F", "#{pane_id}", "-t", "side", "-l", "20", "exec cat")
        self.tmux("set-option", "-p", "-t", side, "@kovan-sidebar", "1")
        status, body = self.phone.ask("GET", "/v2/agents")
        self.assertEqual((status, body["version"], set(body["data"])), (200, 2, {"sessions", "inbox"}), body)
        by_name = {s["session"]: s["panes"] for s in body["data"]["sessions"]}
        reach = by_name["alone"][0]["reach"]
        self.assertEqual((reach["pin"], reach["process"], reach["refusal"], reach["columns"], reach["rows"]), (*alone, None, 120, 35))
        self.assertEqual([p["reach"]["refusal"] for p in by_name["split"]], ["split", "split"])
        self.assertEqual([p["reach"]["refusal"] for p in by_name["side"] if p["id"] != side], [None])
        self.ready(reach["pin"], reach["process"])
        want = json.loads((V2 / "agents.json").read_text())["reply"]["body"]["data"]["sessions"][0]["panes"][0]
        self.assertEqual(set(by_name["alone"][0]), set(want))
        self.assertEqual(set(reach), set(want["reach"]))

    def test_the_sidebar_on_the_left_hides_nobody(self):
        """KOVAN puts it before her pane. A second session with the same windows counts nobody twice."""
        who = self.pane("work", "printf READY; exec cat", 120, 35)
        side = self.tmux("split-window", "-h", "-b", "-d", "-P", "-F", "#{pane_id}", "-t", "work", "-l", "26", "exec cat")
        self.tmux("set-option", "-p", "-t", side, "@kovan-sidebar", "1")
        self.pane("three", "exec cat")
        for _ in range(2):
            self.tmux("split-window", "-b", "-d", "-t", "three", "exec cat")
        self.tmux("new-session", "-d", "-t", "work", "-s", "again")
        sessions = {s["session"]: s["panes"] for s in self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]}
        for name in ("work", "again"):
            hers = next(p for p in sessions[name] if p["id"] != side)
            self.assertEqual((hers["reach"]["pin"].split(".")[4], hers["reach"]["process"], hers["reach"]["refusal"], hers["reach"]["columns"]),
                             (who[0].split(".")[4], who[1], None, 93), name)
        self.assertEqual([p["reach"]["refusal"] for p in sessions["three"]], ["split"] * 3)
        self.ready(*who)

    def test_an_agent_that_waits_shows_her_question(self):
        """A stand-in for Claude Code: its name and the words of its real permission prompt."""
        # A copy of a program of the system does not run on macOS, so this one is made here.
        (self.tmp / "claude.c").write_text("""#include <stdio.h>
int main(void) { fputs(" Bash command\\n\\n   swift test\\n   Run the tests\\n\\n Do you want to proceed?\\n"
    " \\342\\235\\257 1. Yes\\n   2. No\\n\\n Esc to cancel", stdout); fflush(stdout); getchar(); return 0; }""")
        if not shutil.which("cc") or subprocess.run(["cc", "-o", str(self.tmp / "claude"), str(self.tmp / "claude.c")], capture_output=True).returncode:
            self.skipTest("NOT RUN: no C compiler")
        self.pane("work", f"exec {self.tmp}/claude")
        end = time.monotonic() + 5   # a new program may not have drawn yet
        while (pane := self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0])["state"] != "blocked" \
                and time.monotonic() < end:
            time.sleep(0.1)
        self.assertEqual(pane["state"], "blocked", pane)
        self.assertIn("Do you want to proceed?", "\n".join(pane["reach"]["screen"]))
        self.assertIsNone(pane["reach"]["question"])

    def test_the_talk_of_an_agent_is_hers(self):
        """A stand-in for Claude Code: the process in the pane is real, and so is the way to its record."""
        who = self.pane("work", "exec cat")
        other = self.pane("other", "exec cat")
        pid = int(who[1].split(".")[0])
        session = "6f1c2d34-5b6a-4c7d-8e9f-0123456789ab"
        folder = self.tmp / ".claude" / "projects" / "-w"
        folder.mkdir(parents=True)
        (self.tmp / ".claude" / "sessions").mkdir()
        file = self.tmp / ".claude" / "sessions" / f"{pid}.json"
        file.write_text(json.dumps(note(who[1], session)))
        log = folder / f"{session}.jsonl"
        log.write_text(json.dumps({"type": "user", "origin": {"kind": "human"}, "timestamp": "2026-12-23T08:00:00Z",
                                   "message": {"content": "Günaydın"}}) + "\n")

        def ask(pin, process, **more):
            query = "&".join(f"{k}={v}" for k, v in sorted({"pin": pin, "process": process, **more}.items()))
            return self.phone.ask("GET", f"/v2/talk?{query}")
        status, body = ask(*who)
        self.assertEqual((status, [i["text"] for i in body["data"]["items"]]), (200, ["Günaydın"]), body)
        cursor = body["data"]["cursor"]
        self.assertEqual(ask(*who, after=cursor)[1]["data"]["items"], [])
        panes = {s["session"]: s["panes"][0]["reach"]["talk"] for s in self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]}
        self.assertEqual(panes, {"work": True, "other": False})
        self.assertEqual(ask(*other), (409, {"version": 2, "error": "no_talk"}))
        self.assertEqual(ask(who[0], other[1]), (409, {"version": 2, "error": "agent_ended"}))
        self.assertEqual(ask(*who, after="x")[1]["error"], "changed")
        self.assertEqual(ask(*who, after=cursor, before="1-0")[0], 400)
        self.assertEqual(ask("x", who[1])[0], 400)
        self.assertEqual(self.phone.ask("GET", f"/v2/talk?pin={who[0]}&process={who[1]}", headers={})[0], 401)
        # Another talk in the same program.
        fresh = session.replace("6f", "7f")
        (folder / f"{fresh}.jsonl").write_text("")
        file.write_text(json.dumps(note(who[1], fresh)))
        self.assertEqual(ask(*who, after=cursor)[1]["error"], "changed")
        self.tmux("kill-session", "-t", "work")
        self.assertEqual(ask(*who)[1]["error"], "changed")

    def test_no_server_is_said_and_names_nothing(self):
        status, body = self.phone.ask("GET", "/v2/agents")
        self.assertEqual((status, body["data"]["sessions"]), (200, []), "nobody is there, and that is no failure")
        self.assertNotIn(str(self.tmp), json.dumps(body))
        self.assertEqual(self.phone.ask("GET", "/v2/nothing"), (404, {"version": 2, "error": "not_found"}))
        self.assertEqual(self.phone.ask("GET", "/v2/agents", headers={})[0], 401)

    def test_what_is_typed_is_seen_soon(self):
        line = self.ready(*self.pane("work", "stty -echoctl; printf READY; exec cat"))
        times = []
        for n in range(20):
            word = b"w%02d" % n
            line.picture, begin = b"", time.monotonic()
            line.type(word)
            line.read(lambda x, word=word: word in x.picture, 3)
            self.assertIn(word, line.picture)
            times.append(time.monotonic() - begin)
        self.assertLess(sorted(times)[10], 0.25)

    def test_the_pane_keeps_its_size_and_the_phone_follows_it(self):
        who = self.pane("work", "printf READY; exec cat", 140, 40)
        small = self.ready(*who, columns=45, rows=20)
        whole = self.ready(*who)
        self.assertEqual(self.tmux("display-message", "-p", "-t", "work", "#{pane_width}x#{pane_height}"), "140x40")
        self.assertNotIn(b"\x1b[45;1H", whole.picture)
        self.tmux("resize-window", "-t", "work", "-x", "160", "-y", "45")
        whole.read(lambda x: b"\x1b[45;1H" in x.picture, 4)
        self.assertIn({"t": "pane", "columns": 160, "rows": 45}, whole.said)
        self.assertIn(b"\x1b[45;1H", whole.picture, "the view has the new rows")
        small.read(seconds=0.3)
        self.assertNotIn(b"\x1b[21;1H", small.picture, "a phone that named its size keeps it")
        small.tell(t="size", columns=60, rows=25)
        small.read(seconds=0.5)
        self.assertIsNone(small.end())
        self.assertEqual(self.tmux("display-message", "-p", "-t", "work", "#{pane_width}x#{pane_height}"), "160x45")

    def test_an_agent_that_ended_gets_nothing_and_says_so(self):
        who = self.pane("work", "/bin/bash --noprofile --norc -i")
        self.tmux("send-keys", "-t", "work", "sleep 300", "Enter")
        time.sleep(0.6)
        agent = self.who("work")
        self.assertNotEqual(agent[1], who[1])
        line = self.ready(*agent, sees=b"sleep 300")
        self.tmux("send-keys", "-t", "work", "C-c")
        with contextlib.suppress(OSError):
            for _ in range(20):
                line.type(b"touch LATE\r")
                time.sleep(0.05)
        line.read(lambda x: x.end())
        self.assertEqual((line.end(), line.closed), ({"t": "end", "why": "agent_ended"}, 1000))
        time.sleep(0.3)
        self.assertFalse((self.tmp / "LATE").exists())
        self.assertEqual(self.line(*agent).read(lambda x: x.end()).end()["why"], "agent_ended", "and nobody opens it again")

    def test_the_last_picture_of_an_agent_that_ended_stays(self):
        line = self.ready(*self.pane("work", "printf READY; exec sleep 300"))
        self.tmux("kill-session", "-t", "work")
        self.assertEqual(line.read(lambda x: x.end()).end(), {"t": "end", "why": "agent_ended"})
        self.assertIn(b"\x1b[?1049h", line.picture)
        self.assertIn(b"\x1b[?25h", line.picture.partition(b"READY")[2], "the rest of its goodbye comes")
        self.assertNotIn(b"\x1b[?1049l", line.picture)

    def test_a_tmux_that_stands_still_ends_nobody(self):
        """KOVAN cannot look then and leaves. The phone hears of a broken line, which it takes up again by itself, and of no end."""
        who = self.pane("work", "stty raw -echo; printf READY; exec cat > in")
        line, server = self.ready(*who), int(self.tmux("display-message", "-p", "#{pid}"))
        said = io.StringIO()
        with contextlib.redirect_stderr(said):
            os.kill(server, signal.SIGSTOP)
            try:
                line.read(lambda x: x.end(), 20)
            finally:
                os.kill(server, signal.SIGCONT)
        self.assertEqual((line.end(), line.closed), (None, 1001), said.getvalue())
        self.assertRegex(said.getvalue(), r"kovan-app: \d\d:\d\d:\d\d /v2/terminal: .*timed out")
        again = self.ready(*who)
        again.type(b"still here\r")
        self.got("in", b"still here\r")

    def test_a_late_key_is_not_typed(self):
        who = self.pane("work", "stty raw -echo; printf READY; exec cat > in")
        line = self.ready(*who)
        line.type(b"1\r", at=self.phone.now() - 5000)
        self.assertEqual(line.read(lambda x: x.end()).end(), {"t": "end", "why": "late"})
        self.got("in", b"")

    def test_an_enter_behind_a_late_key_goes_nowhere(self):
        line = self.ready(*self.pane("work", "stty raw -echo; printf READY; exec cat > in"))
        now, sent = self.phone.now(), b""
        for at, key in ((now - 2200, b"1"), (now - 1700, b"\r")):
            mask, body = os.urandom(4), struct.pack("!Q", at) + key
            sent += bytes([0x82, 0x80 | len(body)]) + mask + bytes(x ^ mask[i % 4] for i, x in enumerate(body))
        line.sock.sendall(sent)   # both in one piece, as a line that was held gives them out
        self.assertEqual(line.read(lambda x: x.end()).end(), {"t": "end", "why": "late"})
        time.sleep(1)
        self.got("in", b"")

    def test_no_key_goes_before_the_view_is_bound(self):
        """A KOVAN that starts slowly, as on a busy computer. While it starts, the agent ends and another program comes."""
        slow = self.tmp / "slow" / "bin"
        slow.mkdir(parents=True)
        (slow / "kovan").write_text(f'#!/bin/sh\ncase "$*" in *machine-join*) sleep 1.2;; esac\nexec {KOVAN} "$@"\n')
        (slow / "kovan").chmod(0o755)
        self.pane("work", "/bin/bash --noprofile --norc -i")
        self.tmux("send-keys", "-t", "work", "sleep 300", "Enter")
        time.sleep(0.6)
        agent, test = self.who("work"), self

        class Slow(Kovan):
            def pane_size(self, pin):
                return Kovan(KOVAN, socket=test.sock).pane_size(pin)
        self.server.RequestHandlerClass.kovan = Slow(str(slow / "kovan"), socket=self.sock)
        line = self.line(*agent)
        line.type(b"for the first one\r")
        time.sleep(0.5)
        self.tmux("send-keys", "-t", "work", "C-c")
        self.tmux("send-keys", "-t", "work", "cat > in", "Enter")
        self.assertIn(line.read(lambda x: x.end()).end()["why"], ("agent_ended", "changed"))
        time.sleep(0.5)
        self.got("in", b"")

    def test_whoever_looks_again_types_only_at_the_present_picture(self):
        who = self.pane("work", "stty raw -echo; tty > name; printf READY; exec cat > in")
        line = self.ready(*who)
        tty = (self.tmp / "name").read_text().strip()
        line.tell(t="seen", seen=False)
        time.sleep(0.3)
        Path(tty).write_text("\r\nQUESTION")
        line.read(seconds=0.5)
        self.assertNotIn(b"QUESTION", line.picture, "nobody looks")
        line.tell(t="seen", seen=True)
        line.read(lambda x: any(s["t"] == "present" for s in x.said))
        said = [s for s in line.said if s["t"] == "present"]
        self.assertEqual(len(said), 1, line.said)
        self.assertIn(b"QUESTION", line.picture[:said[0]["bytes"]], "the picture of now stands before the answer")
        self.assertTrue(line.picture[:said[0]["bytes"]].endswith(PRESENT))
        line.type(b"y")
        self.got("in", b"y")
        # A key that was pressed at the old picture, together with the look.
        line.tell(t="seen", seen=False)
        time.sleep(0.3)
        line.tell(t="seen", seen=True)
        line.type(b"\r")
        self.assertEqual(line.read(lambda x: x.end()).end(), {"t": "end", "why": "late"})
        time.sleep(0.5)
        self.got("in", b"y")

    def test_the_phone_may_have_another_time(self):
        self.phone.ahead = 20_000
        who = self.pane("work", "stty raw -echo; printf READY; exec cat > in")
        line = self.ready(*who)
        line.type(b"now")
        self.got("in", b"now")
        line.type(b"old", at=self.phone.now() - 5000)
        self.assertEqual(line.read(lambda x: x.end()).end()["why"], "late")
        self.got("in", b"now")

    def test_the_byte_that_leaves_the_view_is_dropped(self):
        line = self.ready(*self.pane("work", "stty raw -echo; printf READY; exec cat > in"))
        line.type(b"a\x1db")
        self.got("in", b"ab")
        self.assertIsNone(line.read(seconds=0.4).end())

    def test_a_large_paste_arrives_whole_as_one(self):
        who = self.pane("work", r"stty raw -echo; printf '\033[?2004hREADY'; exec cat > in")
        line = self.ready(*who)
        text = b"\x1b[200~" + b"".join(b"line %05d of a paste\r" % n for n in range(4000)) + b"\x1b[201~"
        for at in range(0, len(text), 60_000):
            line.type(text[at:at + 60_000])
        end = time.monotonic() + 40   # KOVAN hands it on in small pieces
        while time.monotonic() < end and (self.tmp / "in").stat().st_size < len(text) and not line.end():
            line.read(seconds=0.05)
        self.got("in", text, 1)
        self.assertIsNone(line.end())

    def test_a_key_behind_a_long_paste_is_late(self):
        line = self.ready(*self.pane("work", r"stty raw -echo; printf '\033[?2004hREADY'; exec cat > in"))
        """The paste has begun in time. How long it takes depends on the computer, so the key's time is short and not the paste long."""
        line.type(b"\x1b[200~" + b"x" * 1_000)
        end = time.monotonic() + 60
        while time.monotonic() < end and not (self.tmp / "in").stat().st_size:
            time.sleep(0.02)
        self.addCleanup(setattr, terminal, "LATE_MS", terminal.LATE_MS)
        terminal.LATE_MS = 50
        for part in (b"x" * 59_000, b"\x1b[201~", b"1\r"):
            line.type(part)
        self.assertEqual(line.read(lambda x: x.end(), 60).end(), {"t": "end", "why": "late"})
        while time.monotonic() < end and (self.tmp / "in").stat().st_size < 60_012:
            time.sleep(0.1)
        time.sleep(0.5)
        got = (self.tmp / "in").read_bytes()
        self.assertEqual((got[-6:], len(got)), (b"\x1b[201~", 60_012), "the paste is whole and nothing stands behind it")

    def test_a_session_has_the_name_that_its_owner_gave_it(self):
        """Nobody is missing in the hive because of a name: not with Turkish letters, a blank, or a sign that means something
        to a shell or to the terminal core."""
        names = ["bahçe", "my garden", "$x", "-lead", "=x", "{last}", "a;b", "🐝", "x" * 80]
        for name in names:
            self.pane(name, f"printf 'I am {names.index(name)}'; exec cat")
        sessions = {s["session"]: s for s in self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]}
        self.assertEqual(set(sessions), set(names))
        for name in names:
            pane, = sessions[name]["panes"]
            self.assertEqual((pane["reach"]["pin"], pane["reach"]["process"], pane["reach"]["refusal"]), (*self.who(name), None))
            want = f"I am {names.index(name)}"
            self.assertIn(want, self.kovan.preview(name, pane["id"], 5)["lines"][0])
            self.assertIn(want, json.dumps(self.kovan.screen(name, pane["id"], "", None, 0)))
        other = sessions["my garden"]["panes"][0]["id"]
        with self.assertRaises(PaneGone):
            self.kovan.screen("bahçe", other, "", None, 0)

    def test_no_key_reaches_a_program_that_came_between_the_look_and_the_view(self):
        self.pane("work", "/bin/bash --noprofile --norc -i")
        self.tmux("send-keys", "-t", "work", "sleep 300", "Enter")
        time.sleep(0.6)
        agent, test = self.who("work"), self

        class Swapped(Kovan):
            def view(self, pin, process, **more):
                found = super().view(pin, process, **more)
                test.tmux("send-keys", "-t", "work", "C-c")
                test.tmux("send-keys", "-t", "work", "cat > in", "Enter")
                time.sleep(0.6)
                return found
        self.server.RequestHandlerClass.kovan = Swapped(KOVAN, socket=self.sock)
        line = self.line(*agent)
        with contextlib.suppress(OSError):
            line.type(b"for the other one\r")
        self.assertEqual(line.read(lambda x: x.end()).end(), {"t": "end", "why": "agent_ended"})
        self.assertEqual(line.picture, b"")
        self.got("in", b"")

    def test_who_cannot_be_reached_is_named(self):
        pin, process = self.pane("work", "printf READY; exec cat")
        self.assertEqual(self.line(pin, "1.1").read(lambda x: x.end()).end(), {"t": "end", "why": "agent_ended"})
        other = pin.split(".")
        other[4] = "77"
        self.assertEqual(self.line(".".join(other), process).read(lambda x: x.end()).end(), {"t": "end", "why": "changed"})
        open_line = self.ready(pin, process)
        self.tmux("split-window", "-d", "-t", "work", "cat")
        self.assertEqual(open_line.read(lambda x: x.end()).end(), {"t": "end", "why": "changed"})
        self.assertEqual(self.line(pin, process).read(lambda x: x.end()).end(), {"t": "end", "why": "refused", "refusal": "split"})

    def test_four_and_not_five(self):
        who = self.pane("work", "printf READY; exec cat")
        lines = [self.ready(*who) for _ in range(4)]
        self.assertEqual(self.line(*who).read(lambda x: x.end()).end(), {"t": "end", "why": "refused", "refusal": "too_many"})
        self.ready(*who, phone=self.paired())
        lines[0].close()
        time.sleep(0.8)
        self.ready(*who)

    def test_a_phone_that_was_taken_off_the_list_loses_its_terminal(self):
        line = self.ready(*self.pane("work", "printf READY; exec cat"))
        begin = time.monotonic()
        self.store.revoke(self.phone.id)
        self.assertEqual(line.read(lambda x: x.end(), 5).end(), {"t": "end", "why": "revoked"})
        self.assertLess(time.monotonic() - begin, 2)
        self.assertEqual(self.phone.ask("GET", "/v2/terminal")[0], 401)

    def test_a_word_just_before_the_app_closes_is_typed(self):
        line = self.ready(*self.pane("work", "stty raw -echo; printf READY; exec cat > in"))
        line.type(b"y" * 3000 + b"\r")
        line.send(8, struct.pack("!H", 1000))
        line.close()
        self.got("in", b"y" * 3000 + b"\r", 15)

    def test_a_silent_phone_loses_its_terminal(self):
        lively, silent = (self.ready(*self.pane(name, "printf READY; exec cat")) for name in ("one", "two"))
        silent.pings = False
        begin = time.monotonic()
        threading.Thread(target=silent.read, args=(None, 25), daemon=True).start()
        lively.read(lambda x: silent.closed is not None, 25)
        self.assertEqual((silent.closed, silent.end()), (0, None), "a line that broke has no word")
        self.assertTrue(13 < time.monotonic() - begin < 22)
        self.assertIsNone(lively.closed)

    def test_no_view_stays_behind(self):
        who = self.pane("work", r"printf '\033[?2004hREADY'; exec cat > in")
        line = self.ready(*who)
        line.type(b"\x1b[200~half of a paste")
        time.sleep(0.3)
        line.sock.shutdown(socket.SHUT_RDWR)
        line.close()
        for _ in range(80):
            left = subprocess.run(["pgrep", "-f", f"machine-join {who[0]}"], capture_output=True, text=True).stdout
            if not left:
                break
            time.sleep(0.05)
        self.assertEqual(left, "")
        self.assertEqual(self.server.RequestHandlerClass.terminals[self.phone.id], 0)

    def test_a_program_that_floods_waits_for_the_phone(self):
        who = self.pane("work", "while :; do head -c 30000 /dev/urandom | base64 | tr -d '\n' | fold -w 380; echo; done", 400, 100)
        line = self.line(*who).read(lambda x: x.total > 262_144, 15)
        self.assertGreater(line.total, 262_144)
        stopped = line.read(seconds=1).total
        self.assertLessEqual(stopped, 262_144 + 32_768)
        self.assertEqual(line.read(seconds=1).total, stopped)
        line.tell(t="drawn", bytes=stopped)
        line.read(lambda x: x.total > stopped, 5)
        self.assertGreater(line.total, stopped)
        self.assertIsNone(line.end())

    def test_before_the_upgrade_only_these_two(self):
        pin, process = self.pane("work", "printf READY; exec cat")
        target = f"/v2/terminal?pin={pin}&process={process}"
        self.assertEqual(self.phone.ask("GET", target)[0], 400, "no upgrade was asked for")
        self.assertEqual(self.phone.ask("GET", target, headers={})[1], {"version": 2, "error": "unauthorized"})
        stranger = Phone(self.tmp, self.server.server_address, self.phone.fingerprint)
        stranger.id = self.phone.id
        self.assertEqual(self.line(pin, process, phone=stranger).status, 401)
        self.assertEqual(self.line(pin, process, columns=10, rows=30).status, 400)
        self.assertEqual(self.line(pin + ";kill-server", process).status, 400)
        headers = self.phone.headers("GET", target)
        self.assertEqual(self.line(pin, process, headers=headers).status, 101)
        self.assertEqual(self.phone.ask("GET", target, headers=headers)[1], {"version": 2, "error": "repeated"})
        old = self.phone.headers("GET", target, at=self.phone.now() - 60_000)
        status, body = self.phone.ask("GET", target, headers=old)
        self.assertEqual((status, body["error"], abs(body["now_ms"] - self.phone.now()) < 5000), (401, "clock", True))

    def test_a_pairing_that_is_over_says_so(self):
        """The person said no; and the one good answer is given once, so a phone that lost it hears that this is over."""
        example = json.loads((Path(__file__).parent / "contract" / "v2" / "pair-refused.json").read_text())["reply"]
        for allow, first in ((False, 403), (True, 200)):
            phone = Phone(self.tmp, self.server.server_address, self.phone.fingerprint)
            code, _ = self.store.new_code()
            claim = phone.ask("POST", "/v2/pair", {"code": code, "device_name": "My iPhone", "key": phone.public})[1]["claim"]
            self.store.answer(code, allow)
            answers = [phone.ask("POST", "/v2/pair", {"code": code, "claim": claim}, headers={}) for _ in range(2)]
            self.assertEqual(answers[0][0], first)
            self.assertEqual(answers[1], (example["status"], example["body"]))

    def test_pairing_needs_the_key_that_it_brings(self):
        self.paired(allow=False)
        phone, other = (Phone(self.tmp, self.server.server_address, self.phone.fingerprint) for _ in range(2))
        code, _ = self.store.new_code()
        body = {"code": code, "device_name": "x", "key": phone.public}
        self.assertEqual(other.ask("POST", "/v2/pair", body)[0], 401)
        self.assertEqual(phone.ask("POST", "/v2/pair", {**body, "key": phone.public[:-2] + "AA"})[0], 400)
        self.assertEqual(self.store.pending(code)["state"], "open", "a wrong claim does not use the code")
        self.assertEqual(phone.ask("POST", "/v1/pair", {"code": code, "device_name": "old"}, headers={})[1]["status"], "waiting")
        self.assertFalse(self.store.pending(code)["types"])

    def test_a_token_opens_nothing_here_and_a_key_opens_nothing_there(self):
        code, _ = self.store.new_code()
        claim = self.phone.ask("POST", "/v1/pair", {"code": code, "device_name": "old"}, headers={})[1]["claim"]
        self.store.answer(code, True)
        old = self.phone.ask("POST", "/v1/pair", {"code": code, "claim": claim}, headers={})[1]
        bearer = {"Authorization": "Bearer " + old["token"]}
        self.assertEqual(self.phone.ask("GET", "/v1/health", headers=bearer)[0], 200)
        self.assertEqual(self.phone.ask("GET", "/v2/terminal", headers={**bearer, "Kovan-Device": old["device_id"]})[0], 401)
        self.assertEqual(self.phone.ask("GET", "/v1/health")[0], 401)


if __name__ == "__main__":
    unittest.main()
