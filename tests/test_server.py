"""kovan-app server tests against a real KOVAN on a private tmux socket, real TLS and real HTTP. No mocks.

Run from the repository root:  KOVAN_BIN=/abs/path/to/kovan python3 -m unittest discover -s tests -t .
Tests that need KOVAN or the macOS QR decoder are skipped, with the reason, when those are missing."""

from __future__ import annotations

import contextlib
import errno
import fcntl
import hashlib
import http.client
import io
import json
import os
import pty
import pwd
import re
import select
import shutil
import signal
import socket
import ssl
import struct
import subprocess
import sys
import tempfile
import termios
import threading
import time
import unittest
from pathlib import Path
from socketserver import BaseRequestHandler
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))

from kovan_app import cli, tls  # noqa: E402
from kovan_app import http as web  # noqa: E402
from kovan_app.cli import (  # noqa: E402
    CODE_LENGTH,
    fit_name,
    pairing_link,
)
from kovan_app.doors import OneServer  # noqa: E402
from kovan_app.http import (  # noqa: E402
    LINES_EACH,
    LINES_MAX,
    Guests,
    Server,
    address_is_here,
    bind_error_means_gone,
    check_bind_address,
    make_handler,
    make_server,
    serve_in_thread,
)
from kovan_app.kovan import SESSION_UNAVAILABLE, Kovan  # noqa: E402
from kovan_app.qr import QR  # noqa: E402
from kovan_app.store import MAX_BAD_CODES, PAIRING_TTL_MS, Store  # noqa: E402

KOVAN = os.environ.get("KOVAN_BIN") or shutil.which("kovan")
SWIFT = shutil.which("swift")
DECODER = ROOT / "tests" / "tools" / "qr_decode.swift"
READ_VERBS = {"--version", "inbox", "list", "preview", "flow"}
def core_path(kovan: Path) -> Path:
    """The tmux KOVAN runs as its core, exactly as KOVAN's src/main.rs core_path resolves it from the executable:
    an installed <prefix>/bin/kovan uses <prefix>/lib/kovan/tmux; a build uses core/tmux beside it or one level up."""
    directory = kovan.parent
    if directory.name == "bin":
        return directory.parent / "lib" / "kovan" / "tmux"
    direct = directory / "core" / "tmux"
    return direct if direct.is_file() else directory.parent / "core" / "tmux"


CORE = core_path(Path(KOVAN).resolve()) if KOVAN and os.path.isabs(KOVAN) else None


def kovan_has_preview() -> bool:
    """kovan-app serves /v1/preview, which needs KOVAN's `preview %ID --json` (KOVAN J3, after 0.9.0-alpha.2)."""
    done = subprocess.run([KOVAN, "--help"], capture_output=True, text=True, timeout=30)
    return "preview %ID" in done.stdout + done.stderr


NEW_ENOUGH = bool(KOVAN and os.path.isabs(KOVAN)) and kovan_has_preview()
TOO_OLD = "NOT RUN: this KOVAN has no `preview %ID` verb (KOVAN J3); see test_kovan_is_new_enough"


def stop_tmux_server(test: unittest.TestCase, socket: str, env: dict) -> None:
    """KOVAN has no kill-server verb: stop the private test server with KOVAN's bundled tmux, then prove it is gone.
    A server left running holds ptys; enough of them and nobody on the Mac can open a terminal."""
    done = subprocess.run([str(CORE), "-S", socket, "kill-server"], env=env, capture_output=True, text=True, timeout=30)
    alive = subprocess.run([str(CORE), "-S", socket, "list-sessions"], env=env, capture_output=True, timeout=30)
    test.assertNotEqual(alive.returncode, 0, f"tmux server on {socket} still running: {done.stderr.strip()}")


def start_demo(test: unittest.TestCase, socket: str, env: dict) -> None:
    """Start KOVAN's session demo on a private socket; the cleanup that stops it is registered first."""
    if not (CORE and CORE.is_file() and os.access(CORE, os.X_OK)):
        test.fail(f"KOVAN's bundled tmux not found at {CORE}: tests would leave servers they cannot stop")
    test.addCleanup(stop_tmux_server, test, socket, env)
    started = subprocess.run([KOVAN, "-S", socket, "start", "--detach", "demo"], env=env, capture_output=True, timeout=30)
    test.assertEqual(started.returncode, 0, started.stderr)
CONTRACT = ROOT / "tests" / "contract"


def short_tmp(prefix: str) -> Path:
    """tmux sockets need a short path (macOS 104-byte limit), so the test root lives under /tmp."""
    path = Path(tempfile.mkdtemp(prefix=prefix, dir="/tmp"))
    os.chmod(path, 0o700)
    return path


def decode_png(png: bytes, tmp: Path) -> list[str]:
    image = tmp / "qr.png"
    image.write_bytes(png)
    done = subprocess.run([SWIFT, str(DECODER), str(image)], capture_output=True, text=True, timeout=120)
    return done.stdout.splitlines() if done.returncode == 0 else []


def setUpModule():
    """A shell starts a background job with Ctrl-C ignored, and every child inherits that: the tests that press
    Ctrl-C would wait until their time is over. A handler of our own is not inherited, so the children get the default."""
    before = signal.signal(signal.SIGINT, signal.default_int_handler)
    unittest.addModuleCleanup(signal.signal, signal.SIGINT, before)


@unittest.skipUnless(SWIFT, "NOT RUN: swift (macOS CoreImage decoder) not found")
class QrDecodes(unittest.TestCase):
    def setUp(self):
        self.tmp = short_tmp("kaqr-")
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def test_macos_decodes_every_size_we_use(self):
        link = ("kovan://pair?v=1&host=100.101.102.103&port=8765&fp=" + "0123456789abcdef" * 4
                + "&code=" + "A" * 43 + "&name=" + "studio-mac")
        for payload in (b"HELLO", link.encode(), b"x" * 213):
            with self.subTest(size=len(payload)):
                symbol = QR(payload)
                self.assertEqual(decode_png(symbol.png(), self.tmp), [payload.decode()], f"version {symbol.version}")

    def test_too_long_is_refused(self):
        with self.assertRaises(ValueError):
            QR(b"x" * 214)


class StoreRules(unittest.TestCase):
    def setUp(self):
        self.tmp = short_tmp("kast-")
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.time = [1_000_000]
        self.store = Store(self.tmp / "state", clock=lambda: self.time[0])

    def paired(self, name="phone"):
        code, _ = self.store.new_code()
        claim = self.store.redeem(code, name)["claim"]
        self.assertTrue(self.store.answer(code, True))
        return code, claim, self.store.redeem(code, claim=claim)

    def test_no_token_before_the_person_confirms(self):
        code, _ = self.store.new_code()
        first = self.store.redeem(code, "phone")
        self.assertEqual(first["status"], "waiting")
        self.assertRegex(first["confirm_code"], r"^[0-9]{6}$")
        self.assertEqual(self.store.pending(code), {"state": "claimed", "device_name": "phone",
                                                    "confirm_code": first["confirm_code"], "device_id": None, "types": False})
        self.assertEqual(self.store.redeem(code, claim=first["claim"]), {"status": "waiting"})
        self.assertEqual(self.store.devices(), [], "nothing is paired while the question is open")
        self.assertIsNone(self.store.redeem(code, "other phone"), "a second phone cannot take a claimed code")
        self.assertIsNone(self.store.redeem(code, claim="wrong-claim"))
        self.assertTrue(self.store.answer(code, True))
        done = self.store.redeem(code, claim=first["claim"])
        self.assertEqual(done["status"], "paired")
        self.assertEqual(len(done["token"]), 43)
        self.assertIsNone(self.store.redeem(code, claim=first["claim"]), "a code works once")
        receipt = self.store.pending(code)   # kept until expiry so `pair` reports this code's own device
        self.assertEqual((receipt["state"], receipt["device_id"]), ("used", done["device_id"]))
        self.assertIsNone(self.store.redeem(code, "late phone"), "a used code never pairs again")

    def test_cancel_after_yes_but_before_the_token_gives_nothing(self):
        """The person answered y, then pressed Ctrl-C before the phone collected its token: no token, no device."""
        code, _ = self.store.new_code()
        claim = self.store.redeem(code, "phone")["claim"]
        self.assertTrue(self.store.answer(code, True))
        before = self.store.devices()
        self.assertEqual(self.store.cancel(code), "confirmed")
        self.assertIsNone(self.store.redeem(code, "phone", claim))
        self.assertEqual(self.store.devices(), before)

    def test_every_claim_draws_its_own_confirm_code(self):
        """The 6 digits only prove which phone is asking if they cannot be predicted: each claim draws a fresh code."""
        codes = []
        for _ in range(20):
            code, _ = self.store.new_code()
            codes.append(self.store.redeem(code, "phone")["confirm_code"])
        self.assertTrue(all(len(c) == 6 and c.isdigit() for c in codes), codes)
        self.assertGreaterEqual(len(set(codes)), 15, f"20 claims gave only {len(set(codes))} distinct codes: {codes}")

    def test_denied_or_expired_codes_give_nothing(self):
        code, _ = self.store.new_code()
        claim = self.store.redeem(code, "phone")["claim"]
        self.assertTrue(self.store.answer(code, False))
        self.assertIsNone(self.store.redeem(code, claim=claim))
        self.assertEqual(self.store.devices(), [])
        late, _ = self.store.new_code()
        claim = self.store.redeem(late, "phone")["claim"]
        self.time[0] += PAIRING_TTL_MS + 1
        self.assertFalse(self.store.answer(late, True), "an expired code cannot be confirmed")
        self.assertIsNone(self.store.redeem(late, claim=claim), "an expired code is refused")
        self.assertEqual(PAIRING_TTL_MS, 5 * 60 * 1000)

    def test_a_stranger_without_the_code_stops_no_pairing(self):
        good, _ = self.store.new_code()
        for _ in range(MAX_BAD_CODES + 1):
            self.assertIsNone(self.store.redeem("wrong", "x"))
        self.assertEqual(self.store.redeem(good, "phone")["status"], "waiting")

    def test_an_unknown_code_writes_nothing_unless_an_old_one_goes(self):
        file = self.tmp / "state" / "devices.json"
        self.store.new_code()
        before = os.stat(file)
        self.assertIsNone(self.store.redeem("wrong", "x"))
        self.assertEqual((os.stat(file).st_ino, os.stat(file).st_mtime_ns), (before.st_ino, before.st_mtime_ns))
        self.time[0] += PAIRING_TTL_MS + 1
        self.assertIsNone(self.store.redeem("wrong", "x"))
        self.assertEqual(json.loads(file.read_text())["codes"], [])

    def test_all_doors_count_together(self):
        handler = make_handler(self.store, None, "studio")
        doors = [Server(("127.0.0.1", 0), handler, None) for _ in range(3)]
        for door in doors:
            self.addCleanup(door.server_close)
        for n in range(LINES_MAX):
            self.assertTrue(doors[n % 3].verify_request(None, (f"10.0.{n % 9}.1", 1)))
        for door in doors:
            self.assertFalse(door.verify_request(None, ("192.168.0.9", 1)))
        doors[0].guests.go("10.0.0.1")
        self.assertTrue(doors[2].verify_request(None, ("192.168.0.9", 1)), "a place that is free at one is free at all")

    def test_a_known_code_with_wrong_claims_is_cancelled(self):
        good, _ = self.store.new_code()
        claim = self.store.redeem(good, "phone")["claim"]
        for _ in range(MAX_BAD_CODES):
            self.assertIsNone(self.store.redeem(good, claim="wrong"))
        self.assertIsNone(self.store.redeem(good, claim=claim))
        self.assertIsNone(self.store.pending(good))

    def test_only_digests_are_stored_and_revoke_works(self):
        code, claim, paired = self.paired("My\x00 iPhone")
        raw = (self.tmp / "state" / "devices.json").read_text()
        self.assertNotIn(paired["token"], raw)
        self.assertNotIn(code, raw)
        self.assertNotIn(claim, raw)
        self.assertEqual(oct((self.tmp / "state" / "devices.json").stat().st_mode & 0o777), "0o600")
        self.assertEqual(self.store.authenticate(paired["token"])["name"], "My iPhone")
        self.assertTrue(self.store.revoke(paired["device_id"]))
        self.assertIsNone(self.store.authenticate(paired["token"]))

    def test_an_open_state_dir_is_refused(self):
        open_dir = self.tmp / "open"
        open_dir.mkdir(mode=0o755)
        os.chmod(open_dir, 0o755)
        with self.assertRaises(PermissionError):
            Store(open_dir)


class NoRoomLeft(unittest.TestCase):
    """The owner's disk is full. A folder that takes nothing new stands for it: the same error at the same place."""

    @unittest.skipIf(os.getuid() == 0, "NOT RUN: root writes everywhere")
    def test_a_phone_is_known_all_the_same(self):
        folder = short_tmp("kafull-")
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        self.addCleanup(os.chmod, folder, 0o700)
        store = Store(folder)
        code, _ = store.new_code()
        claim = store.redeem(code, "phone")["claim"]
        store.answer(code, True)
        paired = store.redeem(code, claim=claim)
        os.chmod(folder, 0o500)
        said = io.StringIO()
        with contextlib.redirect_stderr(said):
            for _ in range(3):
                phone = store.authenticate(paired["token"])
                store.touch(phone["id"])
        self.assertEqual(said.getvalue().count("nothing can be written"), 1, "said once, and not with every call")
        self.assertIsNone(store.devices()[0]["last_seen_ms"])
        os.chmod(folder, 0o700)
        store.touch(phone["id"])
        self.assertIsNotNone(store.devices()[0]["last_seen_ms"], "there is room again")

    @unittest.skipIf(os.getuid() == 0, "NOT RUN: root writes everywhere")
    def test_a_second_phone_that_has_nothing_to_write(self):
        """It was here a moment ago. That nothing had to be written for it does not say that there is room again."""
        folder, now = short_tmp("kafull-"), [1_000_000]
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        self.addCleanup(os.chmod, folder, 0o700)
        store, ids = Store(folder, clock=lambda: now[0]), []
        for _ in range(2):
            code, _ = store.new_code()
            claim = store.redeem(code, "phone")["claim"]
            store.answer(code, True)
            ids.append(store.redeem(code, claim=claim)["device_id"])
        store.touch(ids[0])
        now[0] += 59_000
        store.touch(ids[1])
        now[0] += 2_000
        os.chmod(folder, 0o500)
        said = io.StringIO()
        with contextlib.redirect_stderr(said):
            for n in range(40):
                store.touch(ids[n % 2])
        self.assertEqual(said.getvalue().count("nothing can be written"), 1)


class BindAddress(unittest.TestCase):
    def test_private_only(self):
        for host in ("127.0.0.1", "10.1.2.3", "172.16.0.9", "192.168.20.20", "100.64.0.7", "100.127.255.1"):
            self.assertEqual(check_bind_address(host), host)
        for host in ("0.0.0.0", "8.8.8.8", "100.128.0.1", "172.32.0.1", "localhost", "::1", ""):
            with self.subTest(host=host), self.assertRaises(ValueError):
                check_bind_address(host)


class Lines(unittest.TestCase):
    def test_one_address_cannot_take_every_line(self):
        class Quiet(BaseRequestHandler):
            guests = Guests()

            def handle(self):
                self.request.recv(1)

        class Plain(Server):   # the count comes before TLS
            def get_request(self):
                return self.socket.accept()

            def finish_request(self, request, client_address):
                Quiet(request, client_address, self)

            def service_actions(self):
                pass
        server = Plain(("127.0.0.1", 0), Quiet, None)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)

        def line():
            one = socket.create_connection(server.server_address, timeout=5)
            self.addCleanup(one.close)
            return one

        def count(want):
            end = time.monotonic() + 5
            while sum(server.guests.lines.values()) != want and time.monotonic() < end:
                time.sleep(0.01)
            self.assertEqual(sum(server.guests.lines.values()), want)
        held = [line() for _ in range(LINES_EACH)]
        count(LINES_EACH)
        self.assertEqual(line().recv(1), b"", "one more is closed at once")
        held.pop().close()
        count(LINES_EACH - 1)
        held.append(line())
        count(LINES_EACH)
        for one in held:
            one.close()
        count(0)
        self.assertEqual(server.guests.lines, {})

    def test_the_limit_of_files(self):
        child = ("import resource, sys\nfrom kovan_app.http import more_files\n"
                 "soft, hard = (int(n) for n in sys.argv[1:])\nresource.setrlimit(resource.RLIMIT_NOFILE, (soft, hard))\n"
                 "more_files()\nprint(*resource.getrlimit(resource.RLIMIT_NOFILE))\n")
        for soft, hard, then in ((256, 2048, 1024), (256, 512, 512), (1024, 1024, 1024), (1500, 2048, 1500)):
            with self.subTest(soft=soft, hard=hard):
                done = subprocess.run([sys.executable, "-B", "-c", child, str(soft), str(hard)], env={"PATH": "/usr/bin:/bin",
                                      "PYTHONPATH": str(ROOT / "server")}, capture_output=True, text=True, timeout=30, check=False)
                self.assertEqual(done.stdout.split(), [str(then), str(hard)], done.stderr)


ABSENT = "192.0.2.123"   # TEST-NET-1 (RFC 5737): never configured on a computer


class AddressStillHere(unittest.TestCase):
    """A listening socket outlives its address (DHCP moved the LAN address): serve must notice it by itself."""

    def test_a_present_address_and_an_absent_one(self):
        self.assertTrue(address_is_here("127.0.0.1"))
        self.assertFalse(address_is_here(ABSENT))

    def test_only_eaddrnotavail_means_the_address_is_gone(self):
        self.assertTrue(bind_error_means_gone(errno.EADDRNOTAVAIL))
        for code in (errno.EACCES, errno.EADDRINUSE, errno.EMFILE, errno.EPERM, None):
            with self.subTest(code=code):
                self.assertFalse(bind_error_means_gone(code), "this error says nothing about the address")

    def test_another_os_error_is_not_taken_for_an_absent_address(self):
        """A real EMFILE: a child process lowers its open-file limit and fills it, then checks an absent address.
        The probe cannot even make its socket, so nothing is known about the address and serve must keep running."""
        child = ("import errno, resource, sys\n"
                 "from kovan_app.http import address_is_here\n"
                 "resource.setrlimit(resource.RLIMIT_NOFILE, (64, resource.getrlimit(resource.RLIMIT_NOFILE)[1]))\n"
                 "held = []\n"
                 "try:\n"
                 "    while True:\n"
                 "        held.append(open('/dev/null'))\n"
                 "except OSError as error:\n"
                 "    full = error.errno\n"
                 f"print(errno.errorcode[full], address_is_here({ABSENT!r}))\n")
        done = subprocess.run([sys.executable, "-B", "-c", child], env={"PATH": "/usr/bin:/bin",
                              "PYTHONPATH": str(ROOT / "server")}, capture_output=True, text=True, timeout=30,
                              check=False)
        self.assertEqual((done.returncode, done.stdout.split()), (0, ["EMFILE", "True"]), done.stderr)


CONFIRM_CHILD = """
import os, sys
from pathlib import Path
from kovan_app.cli import confirm_phone
from kovan_app.store import Store, now_ms
offset = Path(os.environ["OFFSET"])
said = []
def clock():
    if not said:   # the loop has begun: from here on Ctrl-C is its own
        said.append(print("ready", flush=True))
    return now_ms() + int(offset.read_text() or 0)
store = Store(Path(os.environ["STATE"]), clock=clock)
sys.exit(confirm_phone(store, os.environ["CODE"], float(os.environ["POLL"])))
"""


class PairResult(unittest.TestCase):
    """`pair`'s confirm loop (confirm_phone) in its own process, as `kovan-app pair` runs it, against the real store;
    the person's answer goes in on stdin after the question. OFFSET moves only the child's clock (a code's expiry)."""

    def setUp(self):
        self.tmp = short_tmp("kapr-")
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.store = Store(self.tmp / "state")
        self.offset = self.tmp / "offset"
        self.offset.write_text("0")

    def confirm(self, code, poll_s=0.02):
        env = {"PATH": "/usr/bin:/bin", "HOME": str(self.tmp), "PYTHONPATH": str(ROOT / "server"),
               "STATE": str(self.tmp / "state"), "OFFSET": str(self.offset), "CODE": code, "POLL": str(poll_s)}
        proc = subprocess.Popen([sys.executable, "-B", "-c", CONFIRM_CHILD], env=env, stdin=subprocess.PIPE,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        self.addCleanup(lambda: proc.poll() is None and proc.kill())
        self.assertEqual(proc.stdout.readline().strip(), "ready")
        return proc

    def wait_state(self, code, state):
        end = time.monotonic() + 10
        while (self.store.pending(code) or {}).get("state") != state:
            self.assertLess(time.monotonic(), end, f"{code[:4]}... never reached {state}")
            time.sleep(0.02)

    def two_claims(self):
        a, _ = self.store.new_code()
        b, _ = self.store.new_code()
        return a, self.store.redeem(a, "Alpha")["claim"], b, self.store.redeem(b, "Beta")["claim"]

    def test_pair_names_its_own_phone_when_another_pairs_first(self):
        a, claim_a, b, claim_b = self.two_claims()
        proc = self.confirm(a)
        self.assertIn('"Alpha"', proc.stdout.readline())
        self.assertTrue(self.store.answer(b, True))
        beta = self.store.redeem(b, "Beta", claim_b)       # Beta completes while Alpha's question is open
        proc.stdin.write("y\n")
        proc.stdin.flush()
        self.wait_state(a, "confirmed")
        alpha = self.store.redeem(a, "Alpha", claim_a)
        said = proc.communicate(timeout=10)[0]
        self.assertEqual(proc.returncode, 0, said)
        self.assertIn(f"as {alpha['device_id']}", said)
        self.assertNotIn(beta["device_id"], said)

    def test_pair_names_its_own_phone_when_another_pairs_right_after(self):
        a, claim_a, b, claim_b = self.two_claims()
        proc = self.confirm(a, poll_s=1.0)   # slow polls: Beta lands before `pair` looks again
        self.assertIn('"Alpha"', proc.stdout.readline())
        self.assertTrue(self.store.answer(b, True))
        proc.stdin.write("y\n")
        proc.stdin.flush()
        self.wait_state(a, "confirmed")
        alpha = self.store.redeem(a, "Alpha", claim_a)
        beta = self.store.redeem(b, "Beta", claim_b)
        said = proc.communicate(timeout=10)[0]
        self.assertEqual(proc.returncode, 0, said)
        self.assertIn(f"as {alpha['device_id']}", said)
        self.assertNotIn(beta["device_id"], said)

    def test_pair_names_nobody_when_its_phone_never_collects(self):
        a, _, b, claim_b = self.two_claims()
        proc = self.confirm(a)
        self.assertIn('"Alpha"', proc.stdout.readline())
        proc.stdin.write("y\n")
        proc.stdin.flush()
        self.wait_state(a, "confirmed")
        self.assertTrue(self.store.answer(b, True))
        beta = self.store.redeem(b, "Beta", claim_b)       # another phone completes; Alpha never comes back
        self.offset.write_text(str(PAIRING_TTL_MS + 1000))   # Alpha's code expires for the waiting `pair`
        said = proc.communicate(timeout=10)[0]
        self.assertEqual(proc.returncode, 1, said)
        self.assertIn("did not finish", said)
        self.assertNotIn(beta["device_id"], said)

    def test_ctrl_c_before_the_scan_closes_the_code(self):
        code, _ = self.store.new_code()
        proc = self.confirm(code)
        proc.send_signal(signal.SIGINT)
        said = proc.communicate(timeout=10)[0]
        self.assertEqual(proc.returncode, 130, said)
        self.assertIn("the code no longer works", said)
        self.assertEqual(self.store.pending(code)["state"], "denied")
        self.assertIsNone(self.store.redeem(code, "late phone"), "a phone scanning after Ctrl-C is refused")

    def test_ctrl_c_at_the_question_refuses_the_waiting_phone(self):
        code, _ = self.store.new_code()
        claim = self.store.redeem(code, "phone")["claim"]
        proc = self.confirm(code)
        self.assertIn('"phone"', proc.stdout.readline())
        proc.send_signal(signal.SIGINT)
        said = proc.communicate(timeout=10)[0]
        self.assertEqual(proc.returncode, 130, said)
        self.assertFalse(self.store.answer(code, True), "a late yes cannot revive it")
        self.assertIsNone(self.store.redeem(code, "phone", claim), "the phone gets no token")
        self.assertEqual(self.store.devices(), [])


QR_ENDPOINT = {"host": "100.101.102.103", "port": 65535, "fingerprint": "0" * 64}   # the longest port


PAIR_CHILD = """
import os, signal, sys
from argparse import Namespace
from pathlib import Path
from kovan_app.cli import cmd_pair
where, event = sys.argv[2], sys.argv[3]
def trace(frame, seen, arg):
    if frame.f_code.co_name == where and seen == event:
        sys.settrace(None)
        os.kill(os.getpid(), signal.SIGINT)   # the person presses Ctrl-C exactly here
        return None
    return trace
sys.settrace(trace)
sys.exit(cmd_pair(Namespace(png=None), Path(sys.argv[1])))
"""


class PairCtrlCBeforeTheLoop(unittest.TestCase):
    """Real `cmd_pair` on a terminal (pty), a real SIGINT in the gap between making the code and the wait loop."""

    def interrupt_at(self, where, event):
        tmp = short_tmp("kapc-")
        self.addCleanup(shutil.rmtree, tmp, True)
        store = Store(tmp / "state")
        (tmp / "state" / "endpoint.json").write_text(json.dumps(
            {"host": "127.0.0.1", "port": 45000, "name": "fixture", "fingerprint": "0" * 64}))
        self.addCleanup(OneServer(tmp / "state").leave)   # a server runs
        master, slave = pty.openpty()
        self.addCleanup(os.close, master)
        try:
            done = subprocess.run([sys.executable, "-B", "-c", PAIR_CHILD, str(tmp / "state"), where, event],
                                  stdin=slave, capture_output=True, text=True, timeout=30, check=False,
                                  env={"PATH": "/usr/bin:/bin", "HOME": str(tmp),
                                       "PYTHONPATH": str(ROOT / "server")})
        finally:
            os.close(slave)
        self.assertEqual(done.returncode, 130, done.stderr[-500:])
        self.assertIn("the code no longer works", done.stdout)
        self.assertEqual([c.get("state", "open") for c in store._read()["codes"]], ["denied"])

    def test_right_after_the_code_is_made(self):
        self.interrupt_at("new_code", "return")

    def test_as_the_wait_loop_is_entered(self):
        self.interrupt_at("confirm_phone", "call")


WALLED = """
import sys
from pathlib import Path
from kovan_app import cli
cli.WALL = Path(sys.argv[1])   # Ubuntu's own file is root's; the test writes one that looks the same
sys.exit(cli.main(sys.argv[2:]))
"""


class Wall(unittest.TestCase):
    """A firewall that drops a phone makes no noise at this end: the phone says 'Computer unreachable', and here nothing is said."""

    def said(self, text, hosts):
        folder = short_tmp("kapf-")
        self.addCleanup(shutil.rmtree, folder, True)
        if text is not None:
            (folder / "ufw.conf").write_text(text)
        there, cli.WALL = cli.WALL, folder / "ufw.conf"
        self.addCleanup(setattr, cli, "WALL", there)
        return cli.behind_a_wall(hosts, 18765)

    def test_it_is_named_when_it_is_on_and_only_for_the_network_at_home(self):
        ubuntu = "# /etc/ufw/ufw.conf\n#\n\n# Set to yes to start on boot.\nENABLED={}\n\nLOGLEVEL=low\n"
        for text, hosts, lines in ((ubuntu.format("yes"), ["192.168.0.20"], 1), (ubuntu.format('"YES"'), ["10.0.0.7"], 1),
                                   (ubuntu.format("yes"), ["100.101.102.103", "192.168.0.20"], 1),
                                   (ubuntu.format("no"), ["192.168.0.20"], 0), ("# ENABLED=yes\nENABLED=no\n", ["192.168.0.20"], 0),
                                   (None, ["192.168.0.20"], 0), (ubuntu.format("yes"), ["100.101.102.103"], 0),
                                   (ubuntu.format("yes"), ["127.0.0.1"], 0), (ubuntu.format("yes"), [], 0)):
            with self.subTest(text=text, hosts=hosts):
                said = self.said(text, hosts)
                self.assertEqual(len(said), lines)
                self.assertTrue(all("port 18765," in line for line in said), "the port of this server, not the usual one")


class PairNeedsRoom(unittest.TestCase):
    """Seen on a new Ubuntu: a window of 80 x 24 showed the lower half of the code, and nothing said so."""

    def pair(self, columns, lines, server=True, wall=None):
        tmp = short_tmp("kapw-")
        self.addCleanup(shutil.rmtree, tmp, True)
        self.store = Store(tmp / "state")
        (tmp / "state" / "endpoint.json").write_text(json.dumps(
            {"host": "192.168.0.20", "port": 8765, "name": "Çalışma Odası", "fingerprint": "ab" * 32}))
        if server:
            self.addCleanup(OneServer(tmp / "state").leave)
        self.master, slave = pty.openpty()
        self.addCleanup(os.close, self.master)
        self.size(columns, lines)
        program = [str(ROOT / "server" / "kovan-app")] if wall is None else ["-c", WALLED, str(wall)]
        proc = subprocess.Popen([sys.executable, "-B", *program, "--state-dir", str(tmp / "state"), "pair"],
                                stdin=slave, stdout=slave, stderr=slave, close_fds=True,
                                env={"PATH": "/usr/bin:/bin", "HOME": str(tmp), "PYTHONPATH": str(ROOT / "server")})
        os.close(slave)
        self.addCleanup(proc.wait, 10)
        self.addCleanup(lambda: proc.poll() is None and proc.kill())
        return proc

    def size(self, columns, lines):
        fcntl.ioctl(self.master, termios.TIOCSWINSZ, struct.pack("HHHH", lines, columns, 0, 0))

    def read(self, text, seconds=20):
        """What the terminal shows up to this text. Decoded as a whole: a letter may come in two pieces."""
        out, end = b"", time.monotonic() + seconds
        while text.encode() not in out and time.monotonic() < end:
            if select.select([self.master], [], [], 0.2)[0]:
                try:
                    out += os.read(self.master, 65536)
                except OSError:   # the program has ended, on Linux
                    break
        self.assertIn(text, out.decode(errors="replace"))
        return out.decode()

    def test_the_line_about_the_firewall_has_its_room_too(self):
        """It stands below the code from the start: a line that came later would push the top of the code out of the window."""
        folder = short_tmp("kapf-")
        self.addCleanup(shutil.rmtree, folder, True)
        heights = {}
        for on in ("no", "yes"):
            (folder / on).write_text(f"ENABLED={on}\n")
            self.pair(80, 24, wall=folder / on)
            heights[on] = int(re.search(r"wide and (\d+) high", self.read("Now 80 x 24"))[1])
            self.size(80, heights[on])
            shown = self.read("(Ctrl-C cancels)")
            self.assertIn("\u2580", shown)
            self.assertEqual("This computer's firewall is on. If the phone does not reach port 8765," in shown.replace("\r\n", " "), on == "yes", shown[-600:])
        self.assertGreater(heights["yes"], heights["no"])

    def test_it_says_how_large_and_draws_it_when_it_fits(self):
        proc = self.pair(80, 24)
        said = self.read("Now 80 x 24")
        width, height = map(int, re.search(r"Make it (\d+) wide and (\d+) high", said).groups())
        self.assertNotIn("\u2580", said, "no half of a code")
        self.assertEqual(self.store._read()["codes"], [], "its minutes have not begun")
        self.size(80, height - 1)
        self.assertNotIn("\u2580", self.read(f"Now 80 x {height - 1}"))
        self.size(80, height)
        shown = self.read("Waiting for the phone... (Ctrl-C cancels)\r\n")
        shown = re.sub(r"\x1b\[[0-9;]*[mK]", "", shown[shown.index("\x1b[97;"):])
        rows = re.split("\r+\n", shown)   # macOS writes the end of a line twice when its terminal is full
        self.assertEqual({len(r) for r in rows if "\u2580" in r}, {width})
        self.assertLessEqual(sum(max(1, -(-len(r) // 80)) for r in rows), height, "all of it stands in the window at once")
        self.assertEqual(len(self.store._read()["codes"]), 1)
        proc.send_signal(signal.SIGINT)
        self.read("the code no longer works")

    def test_ctrl_c_while_it_waits_for_room(self):
        proc = self.pair(80, 24)
        self.read("Now 80 x 24")
        proc.send_signal(signal.SIGINT)
        self.read("pairing cancelled")
        self.assertEqual((proc.wait(10), self.store._read()["codes"]), (130, []))

    def test_a_window_that_does_not_say_its_size(self):
        self.pair(0, 0)
        self.assertNotIn("too small", self.read("Waiting for the phone"))

    def test_no_server_no_code(self):
        """endpoint.json stays when a server ends: the code would lead the phone to nobody."""
        proc = self.pair(120, 60, server=False)
        said = self.read("leave it open")
        self.assertNotIn("\u2580", said)
        self.assertEqual((proc.wait(10), self.store._read()["codes"]), (2, []))


class NameFitsTheQr(unittest.TestCase):

    def test_a_short_name_is_kept_and_a_long_turkish_one_is_cut_at_a_letter(self):
        self.assertEqual(fit_name({**QR_ENDPOINT, "name": "Demo"}), "Demo")
        self.assertEqual(fit_name({**QR_ENDPOINT, "name": "Çalışma Odası"}), "Çalışma Odası")
        for long in ("İstanbul Çalışma İstasyonu", "Ş" * 64):
            with self.subTest(name=long):
                name = fit_name({**QR_ENDPOINT, "name": long})
                self.assertTrue(long.startswith(name) and 0 < len(name) < len(long), name)
                QR(pairing_link({**QR_ENDPOINT, "name": name}, "A" * CODE_LENGTH).encode("utf-8"))

    @unittest.skipUnless(SWIFT, "NOT RUN: swift (macOS QR decoder) not found")
    def test_the_cut_link_decodes_with_every_pairing_field_whole(self):
        tmp = short_tmp("kaqn-")
        self.addCleanup(shutil.rmtree, tmp, True)
        endpoint = {**QR_ENDPOINT, "name": "İstanbul Çalışma İstasyonu"}
        endpoint["name"] = fit_name(endpoint)
        code = Store(tmp / "state").new_code()[0]
        link = pairing_link(endpoint, code)
        self.assertEqual(decode_png(QR(link.encode("utf-8")).png(), tmp), [link])
        fields = {k: v[0] for k, v in parse_qs(urlsplit(link).query).items()}
        self.assertEqual((fields["host"], fields["port"], fields["fp"], fields["code"], fields["name"]),
                         ("100.101.102.103", "65535", "0" * 64, code, endpoint["name"]))


    @unittest.skipUnless(KOVAN and os.path.isabs(KOVAN), "NOT RUN: set KOVAN_BIN to an installed kovan")
    def test_serve_advertises_the_name_the_qr_can_hold(self):
        tmp = short_tmp("kasn-")
        self.addCleanup(shutil.rmtree, tmp, True)
        long = "İstanbul Çalışma İstasyonu"
        serve = subprocess.Popen([sys.executable, "-B", str(ROOT / "server" / "kovan-app"), "--state-dir",
                                  str(tmp / "state"), "serve", "--host", "127.0.0.1", "--port", "0", "--kovan", KOVAN,
                                  "--name", long], env={"PATH": "/usr/bin:/bin", "HOME": str(tmp)},
                                 stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
        self.addCleanup(serve.stdout.close)
        self.addCleanup(serve.wait, 10)
        self.addCleanup(serve.terminate)
        self.assertIn("serving https://127.0.0.1:", serve.stdout.readline())
        endpoint = json.loads((tmp / "state" / "endpoint.json").read_text(encoding="utf-8"))
        self.assertTrue(long.startswith(endpoint["name"]) and endpoint["name"] != long, endpoint["name"])
        self.assertIn(f'shortened to "{endpoint["name"]}"', serve.stdout.readline())
        QR(pairing_link(endpoint, "A" * CODE_LENGTH).encode("utf-8"))


class SessionErrorStaysOnTheComputer(unittest.TestCase):
    """A real program in KOVAN's place: `inbox` names one session, `list` fails with a message naming a local path."""

    def test_the_phone_gets_a_fixed_text_and_the_terminal_gets_kovans(self):
        tmp = short_tmp("kase-")
        self.addCleanup(shutil.rmtree, tmp, True)
        program = tmp / "kovan"
        program.write_text("#!/bin/sh\n"
                           "case \"$*\" in\n"
                           "  *inbox*) echo '{\"sessions\": [{\"name\": \"work\", \"id\": \"$1\"}]}' ;;\n"
                           "  *list*) echo 'kovan: cannot read /Users/someone/private/socket' >&2; exit 1 ;;\n"
                           "esac\n")
        program.chmod(0o700)
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            rows = Kovan(str(program)).sessions()
        self.assertEqual([(r["session"], r["unavailable"], r["error"]) for r in rows],
                         [("work", True, SESSION_UNAVAILABLE)])
        self.assertNotIn("someone", json.dumps(rows))
        self.assertIn("session work: kovan: cannot read /Users/someone/private/socket", err.getvalue())


class RefusedCalls(unittest.TestCase):
    """A body that nobody reads must not be taken for the next call. Real TLS, no KOVAN: these calls end before it is asked."""

    def setUp(self):
        folder = short_tmp("kaline-")
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        store = Store(folder / "phones")
        self.server = Server(("127.0.0.1", 0), make_handler(store, Kovan("/nowhere/kovan"), "x"),
                             tls.server_context(*tls.ensure_certificate(store.dir)))
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        serve_in_thread(self.server)

    def two(self, path: str, body: bytes) -> tuple[int, str, int]:
        """This call, the word of its answer, and what a good call gets that the client sends behind it."""
        context = ssl.create_default_context()
        context.check_hostname, context.verify_mode = False, ssl.CERT_NONE
        line = http.client.HTTPSConnection(*self.server.server_address, context=context, timeout=10)
        self.addCleanup(line.close)
        line.request("POST", path, body)
        first = line.getresponse()
        word = json.loads(first.read())["error"]
        line.request("GET", "/v1/health")
        behind = line.getresponse()
        self.assertEqual(json.loads(behind.read())["error"], "unauthorized")
        return first.status, word, behind.status

    def test_a_call_of_a_newer_phone(self):
        self.assertEqual(self.two("/v2/of-tomorrow", b'{"id":"x"}'), (404, "not_found", 401))

    def test_a_body_that_is_too_long(self):
        self.assertEqual(self.two("/v2/stop", b"x" * 200_000), (400, "bad_request", 401))

    def test_a_body_that_never_comes(self):
        """It is not waited for as long as for a phone on a slow way."""
        self.addCleanup(setattr, web, "UNWANTED_S", web.UNWANTED_S)
        web.UNWANTED_S = 0.5
        context = ssl.create_default_context()
        context.check_hostname, context.verify_mode = False, ssl.CERT_NONE
        begun = time.monotonic()
        with socket.create_connection(self.server.server_address, 20) as plain, context.wrap_socket(plain) as line:
            line.sendall(b"POST /v2/of-tomorrow HTTP/1.1\r\nHost: x\r\nContent-Length: 100\r\n\r\n")
            self.assertTrue(line.recv(65_536).startswith(b"HTTP/1.1 404"))
        self.assertLess(time.monotonic() - begun, 10)

    def test_a_text_that_is_too_long_is_called_so(self):
        """The phone says then that nothing was sent. With any other word it asks twenty times and says that it may have arrived."""
        for path in ("/v2/say", "/v2/tasks"):
            self.assertEqual(self.two(path, json.dumps({"text": "x" * 200_000}).encode()), (400, "bad_text", 401), path)


class TlsCertificate(unittest.TestCase):
    def setUp(self):
        self.tmp = short_tmp("katl-")
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def test_new_certificate_names_its_curve(self):
        cert, key = tls.ensure_certificate(self.tmp)
        text = subprocess.run([tls.openssl(), "x509", "-in", str(cert), "-noout", "-text"], capture_output=True,
                              text=True).stdout
        self.assertIn("ASN1 OID: prime256v1", text, "Apple's TLS refuses explicit curve parameters")
        self.assertEqual((oct(cert.stat().st_mode & 0o777), oct(key.stat().st_mode & 0o777)), ("0o600", "0o600"))
        self.assertEqual(tls.ensure_certificate(self.tmp), (cert, key))
        self.assertEqual(tls.fingerprint(cert), tls.fingerprint(tls.ensure_certificate(self.tmp)[0]), "kept, not remade")

    def test_an_explicit_curve_certificate_is_replaced(self):
        cert, key = self.tmp / "cert.pem", self.tmp / "key.pem"
        subprocess.run([tls.openssl(), "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
                        "-pkeyopt", "ec_param_enc:explicit", "-nodes", "-keyout", str(key), "-out", str(cert),
                        "-days", "1", "-subj", "/CN=old"], check=True, capture_output=True)
        self.assertFalse(tls.named_curve(cert), "control: the old certificate has explicit parameters")
        old = tls.fingerprint(cert)
        tls.ensure_certificate(self.tmp)
        self.assertTrue(tls.named_curve(cert))
        self.assertNotEqual(tls.fingerprint(cert), old)
        self.assertEqual(len(list(self.tmp.glob("cert.explicit-curve-*.pem"))), 1, "the old one is set aside")
        self.assertEqual(len(list(self.tmp.glob("key.explicit-curve-*.pem"))), 1)


class Launcher(unittest.TestCase):
    @unittest.skipUnless(os.access("/usr/bin/python3", os.X_OK), "NOT RUN: no /usr/bin/python3")
    def test_old_python_or_libressl_is_refused(self):
        probe = subprocess.run(["/usr/bin/python3", "-c", "import ssl,sys;print(sys.version_info >= (3, 11) and "
                                "not ssl.OPENSSL_VERSION.startswith('LibreSSL'))"], capture_output=True, text=True)
        if probe.stdout.strip() != "False":
            self.skipTest("NOT RUN: /usr/bin/python3 is a supported Python here")
        tmp = short_tmp("kala-")
        self.addCleanup(shutil.rmtree, tmp, True)
        done = subprocess.run(["/usr/bin/python3", str(ROOT / "server" / "kovan-app"), "--state-dir", str(tmp / "state"),
                               "serve", "--host", "127.0.0.1", "--port", "0"], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.returncode, 2)
        self.assertIn("needs Python 3.11+ built with OpenSSL", done.stderr)


@unittest.skipUnless(KOVAN and os.path.isabs(KOVAN), "NOT RUN: set KOVAN_BIN to an installed kovan")
class KovanVersion(unittest.TestCase):
    def test_kovan_is_new_enough(self):
        self.assertTrue(NEW_ENOUGH, f"{KOVAN} has no `preview %ID` verb: kovan-app needs a KOVAN with KOVAN J3 "
                                    "(built from KOVAN main); the live tests are skipped for this one")


class CoreLayouts(unittest.TestCase):
    """core_path follows KOVAN's own rule for both layouts (plain files in a temp root; nothing is run)."""

    def setUp(self):
        self.tmp = short_tmp("kaco-")
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def touch(self, relative):
        path = self.tmp / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("")
        return path

    def test_installed_prefix(self):
        kovan = self.touch("prefix/bin/kovan")
        self.touch("prefix/core/tmux")   # a decoy: an installed kovan never uses core/
        self.assertEqual(core_path(kovan), self.tmp / "prefix/lib/kovan/tmux")

    def test_build_with_core_beside(self):
        kovan = self.touch("target/release/kovan")
        self.touch("target/release/core/tmux")
        self.assertEqual(core_path(kovan), self.tmp / "target/release/core/tmux")

    def test_build_with_core_one_level_up(self):
        kovan = self.touch("target/release/kovan")
        self.assertEqual(core_path(kovan), self.tmp / "target/core/tmux")


class RecordingKovan(Kovan):
    """The real Kovan runner; it also records every argument list, so the test can prove nothing but reads ran."""
    calls: list

    def run(self, args, ok=(0,)):
        self.calls.append(list(args))
        return super().run(args, ok)


@unittest.skipUnless(KOVAN and os.path.isabs(KOVAN), "NOT RUN: set KOVAN_BIN to an installed kovan")
class LiveBase(unittest.TestCase):
    """A real KOVAN (session demo, Flow project alpha) behind a real kovan-app server on loopback."""

    def setUp(self):
        if not NEW_ENOUGH:
            self.skipTest(TOO_OLD)
        self.tmp = short_tmp("kasv-")
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.env = {"PATH": "/usr/bin:/bin", "HOME": str(self.tmp), "TMUX_TMPDIR": str(self.tmp)}
        self.socket = str(self.tmp / "s")
        for key, value in self.env.items():   # the server's kovan calls inherit this private HOME and socket dir
            self.addCleanup(os.environ.__setitem__, key, os.environ[key]) if key in os.environ else \
                self.addCleanup(os.environ.pop, key, None)
            os.environ[key] = value
        start_demo(self, self.socket, self.env)
        submitted = subprocess.run([KOVAN, "-S", self.socket, "flow", "alpha", "submit", "t1", "me", "review",
                                    "Read the notes"], env=self.env, capture_output=True, timeout=30)
        self.assertEqual(submitted.returncode, 0, submitted.stderr)
        state = self.tmp / "state"
        self.store = Store(state)
        cert, key = tls.ensure_certificate(state)
        self.fingerprint = tls.fingerprint(cert)
        self.kovan = RecordingKovan(KOVAN, socket=self.socket)
        self.kovan.calls = []
        self.server = make_server("127.0.0.1", 0, self.store, self.kovan, tls.server_context(cert, key), "test-mac")
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        serve_in_thread(self.server)
        self.port = self.server.server_address[1]

    def request(self, method, path, body=None, token=None):
        """As the phone does it: no CA, no hostname; the presented certificate must hash to the pinned value."""
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        conn = http.client.HTTPSConnection("127.0.0.1", self.port, context=context, timeout=20)
        headers = {"Authorization": f"Bearer {token}"} if token else {}
        raw = json.dumps(body).encode() if body is not None else None
        if raw is not None:
            headers["Content-Type"] = "application/json"
        conn.request(method, path, body=raw, headers=headers)
        presented = hashlib.sha256(conn.sock.getpeercert(binary_form=True)).hexdigest()   # a refused call ends the line with its answer
        response = conn.getresponse()
        self.assertEqual(presented, self.fingerprint, "the presented certificate is the pinned one")
        data = json.loads(response.read() or b"null")
        conn.close()
        return response.status, data

    def pair(self):
        """The phone's steps over HTTPS; the person's "y" is the store's own answer() call, as kovan-app pair makes it."""
        code, _ = self.store.new_code()
        status, body = self.request("POST", "/v1/pair", {"code": code, "device_name": "test phone"})
        self.assertEqual((status, body["status"]), (202, "waiting"), body)
        claim = body["claim"]
        self.assertEqual(self.request("POST", "/v1/pair", {"code": code, "claim": claim})[0], 202)
        self.assertTrue(self.store.answer(code, True))
        status, body = self.request("POST", "/v1/pair", {"code": code, "claim": claim})
        self.assertEqual(status, 200, body)
        return body["token"], body["device_id"], code


class LiveServer(LiveBase):
    def test_projects_come_from_the_flow_ledger(self):
        token, _, _ = self.pair()
        self.assertEqual(self.request("GET", "/v1/projects", token=token)[1]["data"], ["alpha"])
        ledger = Kovan.flow_ledger()
        self.assertTrue(str(ledger).startswith(str(self.tmp)), "the private HOME's ledger, written by KOVAN itself")
        self.assertEqual(self.request("GET", "/v1/flow?project=alpha", token=token)[1]["data"]["jobs"][0]["id"], "t1")

    @unittest.skipUnless(SWIFT, "NOT RUN: swift (URLSession probe) not found")
    def test_apples_tls_accepts_the_server_and_enforces_the_pin(self):
        probe = ROOT / "tests" / "tools" / "urlsession_probe.swift"
        url = f"https://127.0.0.1:{self.port}/v1/health"

        def status(fp):
            return subprocess.run([SWIFT, str(probe), url, fp], capture_output=True, text=True, timeout=120).stdout.strip()

        self.assertEqual(status(self.fingerprint), "401", "URLSession completes TLS (the iPhone's stack)")
        self.assertEqual(status("0" * 64), "-1", "a different pinned value is refused")

    def test_project_names_are_filtered_and_the_ledger_must_be_a_file(self):
        token, _, _ = self.pair()
        ledger = Kovan.flow_ledger()
        data = json.loads(ledger.read_text())
        data["jobs"].append(dict(data["jobs"][0], project="-bad"))
        data["jobs"].append(dict(data["jobs"][0], project="a b"))
        data["jobs"].append(dict(data["jobs"][0], project="x" * 49))
        data["jobs"].append(dict(data["jobs"][0], project="ok\n"))
        ledger.write_text(json.dumps(data))   # hostile input KOVAN itself would never write
        self.assertEqual(self.request("GET", "/v1/projects", token=token)[1]["data"], ["alpha"])
        ledger.unlink()
        os.mkfifo(ledger, 0o600)   # a FIFO would block a plain open() forever; the server must refuse it first
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(self.request("GET", "/v1/projects", token=token)[0], 502)

    def test_flow_reads_workers_on_the_chosen_server(self):
        token, _, _ = self.pair()
        pane = json.loads(subprocess.run([KOVAN, "-S", self.socket, "-t", "demo", "list"], env=self.env,
                                         capture_output=True, text=True).stdout)[0]["id"]
        enrolled = subprocess.run([KOVAN, "-S", self.socket, "flow", "beta", "enroll", "w1", "review", pane],
                                  env=self.env, capture_output=True, timeout=30)
        self.assertEqual(enrolled.returncode, 0, enrolled.stderr)
        worker = self.request("GET", "/v1/flow?project=beta", token=token)[1]["data"]["workers"][0]
        self.assertEqual((worker["source"], worker["stale"]), ("pane", False), "read on -S, not the default server")
        self.assertNotEqual(worker["state"], "offline")

    def test_names_with_a_trailing_newline_are_refused(self):
        token, _, _ = self.pair()
        self.kovan.calls.clear()
        for path in ("/v1/preview?session=demo%0A&pane=%250", "/v1/preview?session=demo&pane=%250%0A",
                     "/v1/flow?project=alpha%0A"):
            with self.subTest(path=path):
                self.assertEqual(self.request("GET", path, token=token)[0], 400)
        self.assertEqual(self.kovan.calls, [])

    def test_every_read_needs_a_token(self):
        for path in ("/v1/health", "/v1/sessions", "/v1/inbox", "/v1/preview?session=demo&pane=%250", "/v1/flow?project=demo",
                     "/v1/projects", "/v1/nothing"):
            for token in (None, "not-a-token"):
                with self.subTest(path=path, token=token):
                    self.assertEqual(self.request("GET", path, token=token), (401, {"version": 1, "error": "unauthorized"}))
        self.assertEqual(self.kovan.calls, [], "no kovan command runs for an unauthenticated request")

    def test_pairing_refuses_a_wrong_or_reused_code(self):
        self.assertEqual(self.request("POST", "/v1/pair", {"code": "wrong", "device_name": "x"})[0], 403)
        token, _, code = self.pair()
        self.assertEqual(len(token), 43)
        self.assertEqual(self.request("POST", "/v1/pair", {"code": code, "device_name": "again"})[0], 403)
        self.assertEqual(self.request("POST", "/v1/elsewhere", {"code": code})[0], 404)

    def test_paired_phone_reads_kovan_json_and_revocation_is_immediate(self):
        token, device_id, _ = self.pair()
        status, health = self.request("GET", "/v1/health", token=token)
        self.assertEqual((status, health["data"]["server_name"], health["data"]["api"]), (200, "test-mac", 1))
        self.assertTrue(health["data"]["kovan_version"].startswith("kovan "))
        status, sessions = self.request("GET", "/v1/sessions", token=token)
        self.assertEqual(status, 200, sessions)
        self.assertEqual(sessions["version"], 1)
        demo = next(row for row in sessions["data"] if row["session"] == "demo")
        self.assertFalse(demo["unavailable"])
        pane = demo["panes"][0]
        self.assertRegex(pane["id"], r"^%\d+$")
        self.assertIn(pane["state"], {"working", "blocked", "idle", "done", "down", "unknown"})
        status, inbox = self.request("GET", "/v1/inbox", token=token)
        self.assertEqual((status, inbox["data"]["complete"]), (200, True))
        status, preview = self.request("GET", f"/v1/preview?session=demo&pane={pane['id'].replace('%', '%25')}&lines=5",
                                       token=token)
        self.assertEqual(status, 200, preview)
        self.assertEqual((preview["data"]["version"], preview["data"]["pane"]), (1, pane["id"]))
        self.assertLessEqual(len(preview["data"]["lines"]), 5)
        status, flow = self.request("GET", "/v1/flow?project=demo", token=token)
        self.assertEqual((status, flow["data"]["project"]), (200, "demo"))
        self.assertIsNotNone(self.store.devices()[0]["last_seen_ms"], "last use is recorded")
        verbs = {next(a for a in call if a in READ_VERBS) for call in self.kovan.calls}
        self.assertLessEqual(verbs, READ_VERBS, f"only read commands ran: {self.kovan.calls}")
        self.assertTrue(self.store.revoke(device_id))
        self.assertEqual(self.request("GET", "/v1/sessions", token=token)[0], 401)

    def test_bad_parameters_are_refused_before_kovan_runs(self):
        token, _, _ = self.pair()
        self.kovan.calls.clear()
        for path in ("/v1/preview?session=demo&pane=0", "/v1/preview?session=x%1b&pane=%250", "/v1/preview?session=&pane=%250",
                     "/v1/preview?session=demo&pane=%250&lines=501", "/v1/preview?session=demo&pane=%250&lines=x",
                     "/v1/preview?session=demo&pane=%250;send-keys", "/v1/flow?project=a%20b", "/v1/flow"):
            with self.subTest(path=path):
                self.assertEqual(self.request("GET", path, token=token)[0], 400)
        self.assertEqual(self.kovan.calls, [])
        self.assertEqual(self.request("GET", "/v1/unknown", token=token)[0], 404)

    def test_kovan_failure_is_502_without_kovans_message(self):
        token, _, _ = self.pair()
        terminal = io.StringIO()
        with contextlib.redirect_stderr(terminal):
            status, body = self.request("GET", "/v1/preview?session=demo&pane=%25999999", token=token)
        self.assertEqual((status, body), (502, {"version": 1, "error": "kovan_failed", "detail": "KOVAN is not available"}))
        self.assertIn("kovan-app: /v1/preview: ", terminal.getvalue(), "KOVAN's message stays on the computer")
        self.assertNotIn(self.socket, json.dumps(body))


def same_shape(vector, live, where="body"):
    """The live reply has every member the vector has, with the same JSON type; null in a vector matches anything.
    Arrays: the first element of each, when both have one. Values themselves may differ (times, ids, tokens)."""
    if vector is None:
        return []
    if isinstance(vector, bool) or isinstance(live, bool):
        return [] if type(vector) is type(live) else [f"{where}: {type(live).__name__} != bool"]
    if isinstance(vector, dict):
        if not isinstance(live, dict):
            return [f"{where}: not an object"]
        problems = [f"{where}.{k}: missing" for k in vector if k not in live]
        for k in vector:
            if k in live:
                problems += same_shape(vector[k], live[k], f"{where}.{k}")
        return problems
    if isinstance(vector, list):
        if not isinstance(live, list):
            return [f"{where}: not an array"]
        return same_shape(vector[0], live[0], f"{where}[0]") if vector and live else []
    kinds = {int: (int,), float: (int, float), str: (str,)}
    return [] if isinstance(live, kinds.get(type(vector), (type(vector),))) else \
        [f"{where}: {type(live).__name__} != {type(vector).__name__}"]


class LiveScreen(LiveBase):
    """GET /v1/screen on the same real KOVAN: a pane with colours, live, and nothing on the computer moves."""

    def tmux(self, *args):
        done = subprocess.run([str(CORE), "-S", self.socket, *args], env=self.env, capture_output=True, text=True, timeout=30)
        self.assertEqual(done.returncode, 0, done.stderr)
        return done.stdout.strip()

    def shell(self, script):
        """A pane of its own that runs `script` and stays."""
        pane = self.tmux("new-window", "-d", "-P", "-F", "#{pane_id}", "-t", "=demo:", "/bin/sh", "-c", script + "; exec cat")
        time.sleep(0.6)
        return pane

    def screen(self, token, pane, **query):
        extra = "".join(f"&{key}={value}" for key, value in query.items())
        return self.request("GET", f"/v1/screen?session=demo&pane={pane.replace('%', '%25')}{extra}", token=token)

    def test_colours_size_and_cursor(self):
        token, _, _ = self.pair()
        pane = self.shell(r"printf 'plain \033[31mred\nstill red\033[0m \303\274\304\237\304\261 end\n> '")
        status, body = self.screen(token, pane)
        self.assertEqual(status, 200, body)
        data = body["data"]
        self.assertEqual(f'{data["columns"]}x{data["rows"]}', self.tmux("display", "-p", "-t", pane, "#{pane_width}x#{pane_height}"))
        self.assertEqual(len(data["lines"]), data["rows"])
        self.assertTrue(data["lines"][0].startswith("plain \x1b[31mred"), data["lines"][0])
        self.assertTrue(data["lines"][1].startswith("\x1b[31mstill red"), "every line carries its own colours")
        self.assertIn("üğı end", data["lines"][1])
        self.assertEqual(data["cursor"], {"x": 2, "y": 2, "visible": True})

    def test_it_waits_for_a_change_and_brings_the_lines_that_scrolled_away(self):
        token, _, _ = self.pair()
        pane = self.shell("echo first")
        seen = self.screen(token, pane)[1]["data"]
        begin = time.monotonic()
        same = self.screen(token, pane, since=seen["mark"], history=seen["history"], wait=700)[1]["data"]
        self.assertEqual(same, {"mark": seen["mark"], "unchanged": True})
        self.assertGreater(time.monotonic() - begin, 0.6)
        count = seen["rows"] + 5
        threading.Timer(0.3, lambda: self.tmux("send-keys", "-t", pane, "-l", "\n".join(f"n{i}" for i in range(count)) + "\n")).start()
        begin, lines, history = time.monotonic(), [], seen["history"]
        mark = seen["mark"]
        while time.monotonic() - begin < 5 and not any(line.rstrip() == f"n{count - 1}" for line in lines):
            now = self.screen(token, pane, since=mark, history=history, wait=1500)[1]["data"]
            if "unchanged" in now:
                continue
            lines = [line for line in lines[:len(lines) - (seen["rows"] if lines else 0)]] + now["scrolled"] + now["lines"]
            mark, history = now["mark"], now["history"]
        text = [line.rstrip() for line in lines if line.rstrip()]
        self.assertEqual(text[0], "first")
        self.assertIn(f"n{count - 1}", text)
        self.assertEqual(sorted({int(t[1:]) for t in text if t[1:].isdigit()}), list(range(count)), "no line is missing")

    def test_looking_changes_nothing_on_the_computer(self):
        token, _, _ = self.pair()
        pane = self.shell("echo hello")
        look = lambda: self.tmux("list-panes", "-a", "-F", "#{pane_id} #{pane_width}x#{pane_height} #{pane_active} #{window_active} #{pane_in_mode}")  # noqa: E731
        before, clients = look(), self.tmux("list-clients")
        for _ in range(20):
            self.assertEqual(self.screen(token, pane)[0], 200)
        self.assertEqual((look(), self.tmux("list-clients")), (before, clients))

    def test_a_pane_that_is_gone_or_of_another_session_says_so(self):
        token, _, _ = self.pair()
        pane = self.shell("echo hello")
        other = self.tmux("new-session", "-d", "-P", "-F", "#{pane_id}", "-s", "other", "cat")
        self.assertEqual(self.screen(token, other), (410, {"version": 1, "error": "pane_gone"}))
        self.tmux("kill-pane", "-t", pane)
        self.assertEqual(self.screen(token, pane), (410, {"version": 1, "error": "pane_gone"}))
        self.assertEqual(self.request("GET", "/v1/screen?session=demo&pane=%251")[0], 401)

    def test_a_link_and_a_title_stay_on_the_computer(self):
        token, _, _ = self.pair()
        pane = self.shell(r"printf '\033]8;;https://example.invalid/x\033\\here\033]8;;\033\\ \033]52;c;aGk=\a done\n'")
        text = json.dumps(self.screen(token, pane)[1]["data"]["lines"])
        self.assertIn("here", text)
        self.assertNotIn("example.invalid", text)
        self.assertNotIn("]8;", text)
        self.assertNotIn("]52;", text)

    def test_bad_parameters_run_nothing(self):
        token, _, _ = self.pair()
        for query in ("session=x%1b&pane=%251", f"session={'x' * 257}&pane=%251", "session=demo&pane=1", "session=demo&pane=%251&since=xyz",
                      "session=demo&pane=%251&wait=-1", "session=demo&pane=%251&history=no", "session=demo&pane=%251&wait=99999999"):
            self.assertEqual(self.request("GET", f"/v1/screen?{query}", token=token)[0], 400, query)


class ContractVectors(LiveBase):
    """tests/contract/*.json is the wire contract the iOS app also reads. A wire change edits the vectors first."""

    def vector(self, name):
        return json.loads((CONTRACT / name).read_text())

    def check(self, name, status, body):
        reply = self.vector(name)["reply"]
        self.assertEqual(status, reply["status"], name)
        self.assertEqual(same_shape(reply["body"], body), [], name)
        if "error" in reply["body"]:
            self.assertEqual(body, reply["body"], f"{name}: error bodies are fixed text")

    def test_qr_vector_is_what_pair_prints(self):
        from kovan_app.cli import pairing_link
        qr = self.vector("qr.json")
        f = qr["fields"]
        self.assertEqual(pairing_link({"host": f["host"], "port": int(f["port"]), "fingerprint": f["fp"],
                                       "name": f["name"]}, f["code"]), qr["text"])
        self.assertEqual({k: v[0] for k, v in parse_qs(urlsplit(qr["text"]).query).items()}, f)

    def test_pairing_vectors(self):
        code, _ = self.store.new_code()
        claim_vector = self.vector("pair-claim.json")
        status, body = self.request("POST", "/v1/pair", {**claim_vector["request"]["body"], "code": code})
        self.check("pair-claim.json", status, body)
        claim = body["claim"]
        self.check("pair-waiting.json", *self.request("POST", "/v1/pair", {"code": code, "claim": claim}))
        self.store.answer(code, True)
        status, paired = self.request("POST", "/v1/pair", {"code": code, "claim": claim})
        self.check("pair-paired.json", status, paired)
        self.check("pair-refused.json", *self.request("POST", "/v1/pair", {"code": code, "claim": claim}))
        self.token = paired["token"]

    def test_read_vectors(self):
        self.test_pairing_vectors()
        names = sorted(p.name for p in CONTRACT.glob("*.json") if not p.name.startswith(("pair-", "qr")))
        self.assertEqual(names, ["bad-request.json", "flow.json", "health.json", "inbox.json", "kovan-failed.json",
                                 "not-found.json", "preview.json", "projects.json", "sessions.json",
                                 "unauthorized.json"])
        for name in names:
            request = self.vector(name)["request"]
            with self.subTest(vector=name), contextlib.redirect_stderr(io.StringIO()):
                self.check(name, *self.request(request["method"], request["path"],
                                               token=self.token if request["token"] else None))

    def test_vectors_hold_no_personal_data(self):
        text = "".join(p.read_text() for p in CONTRACT.glob("*.json"))
        user = os.environ.get("USER") or os.environ.get("LOGNAME") or pwd.getpwuid(os.getuid()).pw_name
        for marker in (user, "/Users/", "/home/", "/tmp/", str(self.tmp)):
            self.assertNotIn(marker, text)


@unittest.skipUnless(KOVAN and os.path.isabs(KOVAN) and SWIFT, "NOT RUN: needs KOVAN_BIN and swift")
class CommandLineEndToEnd(unittest.TestCase):
    """serve and pair as a person runs them: pair on a real terminal (pty), the QR read by macOS's decoder, the
    phone's requests over pinned HTTPS, and the person's y or n typed at the pair prompt."""

    def setUp(self):
        self.tmp = short_tmp("kacl-")
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.env = {"PATH": "/usr/bin:/bin", "HOME": str(self.tmp), "TMUX_TMPDIR": str(self.tmp)}
        sock = str(self.tmp / "s")
        start_demo(self, sock, self.env)
        self.launcher = [sys.executable, "-B", str(ROOT / "server" / "kovan-app"), "--state-dir", str(self.tmp / "state")]
        serve = subprocess.Popen([*self.launcher, "serve", "--host", "127.0.0.1", "--port", "0", "--kovan", KOVAN,
                                  "-S", sock, "--name", "e2e-mac"], env=self.env, stdout=subprocess.PIPE,
                                 stderr=subprocess.DEVNULL, text=True)
        self.addCleanup(serve.stdout.close)
        self.addCleanup(serve.wait, 10)
        self.addCleanup(serve.terminate)
        self.assertIn("serving https://127.0.0.1:", serve.stdout.readline())
        self.context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        self.context.check_hostname, self.context.verify_mode = False, ssl.CERT_NONE

    def test_a_script_that_calls_kovan(self):
        """No phone sees an agent then, and the host says so at its start."""
        script = self.tmp / "bin" / "kovan"
        script.parent.mkdir()
        script.write_text(f'#!/bin/sh\nexec "{KOVAN}" "$@"\n')
        script.chmod(0o700)
        for program, says in ((str(script), True), (KOVAN, False)):
            with self.subTest(program=program), open(self.tmp / "said", "w+") as said:
                state = str(self.tmp / f"state-{says}")
                serve = subprocess.Popen([*self.launcher[:3], "--state-dir", state, "serve", "--host", "127.0.0.1", "--port", "0", "--kovan", program,
                                          "-S", str(self.tmp / "s")], env=self.env, stdout=subprocess.PIPE, stderr=said, text=True)
                try:
                    while "Ctrl-C stops" not in (line := serve.stdout.readline()):
                        self.assertTrue(line, "it has ended")
                finally:
                    serve.terminate()
                    serve.wait(10)
                    serve.stdout.close()
                said.seek(0)
                self.assertEqual("no terminal core beside" in said.read(), says)

    def start_pair(self):
        """kovan-app pair on a pty, as in a terminal. Returns (process, pty fd, QR fields)."""
        master, slave = pty.openpty()
        png = self.tmp / f"pair-{time.monotonic_ns()}.png"
        proc = subprocess.Popen([*self.launcher, "pair", "--png", str(png)], env=self.env, stdin=slave, stdout=slave,
                                stderr=slave, close_fds=True)
        os.close(slave)
        self.addCleanup(os.close, master)
        self.addCleanup(lambda: proc.poll() is None and proc.kill())
        self.read_until(master, "Waiting for the phone")
        links = decode_png(png.read_bytes(), self.tmp)
        self.assertEqual(len(links), 1)
        link = urlsplit(links[0])
        self.assertEqual((link.scheme, link.netloc), ("kovan", "pair"))
        fields = {k: v[0] for k, v in parse_qs(link.query).items()}
        self.assertEqual((fields["v"], fields["host"], fields["name"]), ("1", "127.0.0.1", "e2e-mac"))
        return proc, master, fields

    @staticmethod
    def read_until(fd, text, seconds=20):
        out, end = "", time.time() + seconds
        while text not in out and time.time() < end:
            if select.select([fd], [], [], 0.2)[0]:
                try:
                    out += os.read(fd, 65536).decode(errors="replace")
                except OSError:
                    break
        if text not in out:
            raise AssertionError(f"{text!r} not seen; terminal showed: {out[-400:]!r}")
        return out

    def call(self, fields, method, path, body=None, token=None):
        conn = http.client.HTTPSConnection(fields["host"], int(fields["port"]), context=self.context, timeout=20)
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        conn.request(method, path, body=json.dumps(body).encode() if body else None, headers=headers)
        response = conn.getresponse()
        self.assertEqual(hashlib.sha256(conn.sock.getpeercert(True)).hexdigest(), fields["fp"], "pinned certificate")
        result = response.status, json.loads(response.read())
        conn.close()
        return result

    def test_person_allows_then_phone_reads_then_revoke(self):
        proc, master, fields = self.start_pair()
        status, body = self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "device_name": "e2e phone"})
        self.assertEqual((status, body["status"]), (202, "waiting"))
        claim, confirm = body["claim"], body["confirm_code"]
        shown = self.read_until(master, 'Allow "e2e phone" to pair with this computer? [y/N]')
        self.assertIn(f"Check that the phone shows {confirm[:3]} {confirm[3:]}.", shown, "the same code on both screens")
        self.assertEqual(self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "claim": claim})[0], 202,
                         "no token before the answer")
        os.write(master, b"y\n")
        for _ in range(50):
            status, body = self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "claim": claim})
            if status != 202:
                break
            time.sleep(0.2)
        self.assertEqual(status, 200, body)
        self.read_until(master, 'paired "e2e phone" as ')
        self.assertEqual(proc.wait(10), 0)
        status, sessions = self.call(fields, "GET", "/v1/sessions", token=body["token"])
        self.assertEqual(status, 200)
        self.assertIn("demo", [row["session"] for row in sessions["data"]])
        listed = subprocess.run([*self.launcher, "devices", "--json"], env=self.env, capture_output=True, text=True)
        device = json.loads(listed.stdout)
        self.assertEqual([d["name"] for d in device], ["e2e phone"])
        self.assertEqual(subprocess.run([*self.launcher, "revoke", device[0]["id"]], env=self.env,
                                        capture_output=True).returncode, 0)
        self.assertEqual(self.call(fields, "GET", "/v1/sessions", token=body["token"])[0], 401)

    def test_person_refuses(self):
        proc, master, fields = self.start_pair()
        claim = self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "device_name": "stranger"})[1]["claim"]
        self.read_until(master, 'Allow "stranger"')
        os.write(master, b"\n")   # Enter alone = the default, No
        self.read_until(master, 'refused "stranger"')
        self.assertEqual(proc.wait(10), 1)
        self.assertEqual(self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "claim": claim})[0], 403)
        listed = subprocess.run([*self.launcher, "devices", "--json"], env=self.env, capture_output=True, text=True)
        self.assertEqual(json.loads(listed.stdout), [])

    def test_keys_typed_before_the_question_do_not_answer_it(self):
        """Seen on a real Mac: Enter pressed while "Waiting for the phone..." refused the phone the instant it asked.
        A typed-ahead "y" would allow a phone whose code nobody checked. Only an answer typed after the question
        counts."""
        for typed in (b"\n", b"y\n"):
            with self.subTest(typed=typed):
                self.typed_ahead_then_allowed(typed)

    def typed_ahead_then_allowed(self, typed):
        proc, master, fields = self.start_pair()
        os.write(master, typed)   # pressed while waiting, before any phone asked
        time.sleep(0.5)
        status, body = self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "device_name": "e2e phone"})
        self.assertEqual(status, 202)
        claim = body["claim"]
        shown = self.read_until(master, 'Allow "e2e phone" to pair with this computer? [y/N]')
        time.sleep(1.5)
        ready = select.select([master], [], [], 0)[0]
        shown += os.read(master, 65536).decode(errors="replace") if ready else ""
        self.assertNotIn("refused", shown, "a key pressed before the question answered it")
        self.assertNotIn("paired", shown, "a key pressed before the question answered it")
        self.assertIsNone(proc.poll(), "pair must still wait for the person")
        self.assertEqual(self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "claim": claim})[0], 202,
                         "no token from a typed-ahead answer")
        os.write(master, b"y\n")
        for _ in range(50):
            status, body = self.call(fields, "POST", "/v1/pair", {"code": fields["code"], "claim": claim})
            if status != 202:
                break
            time.sleep(0.2)
        self.assertEqual(status, 200, body)
        self.read_until(master, 'paired "e2e phone" as ')
        self.assertEqual(proc.wait(10), 0)

    def test_pair_without_a_terminal_is_refused(self):
        try:
            done = subprocess.run([*self.launcher, "pair"], env=self.env, stdin=subprocess.DEVNULL,
                                  capture_output=True, text=True, timeout=20)
        except subprocess.TimeoutExpired:
            self.fail("pair without a terminal waited for an answer nobody can give")
        self.assertEqual(done.returncode, 2)
        self.assertIn("needs a terminal", done.stderr)

class ServeRefusesAnAbsentAddress(unittest.TestCase):
    def test_serve_exits_at_once_and_writes_no_endpoint(self):
        host = "192.168.255.254"
        if address_is_here(host):
            self.skipTest(f"NOT RUN: {host} is configured on this computer")
        tmp = short_tmp("kaab-")
        self.addCleanup(shutil.rmtree, tmp, True)
        done = subprocess.run([sys.executable, "-B", str(ROOT / "server" / "kovan-app"), "--state-dir",
                               str(tmp / "state"), "serve", "--host", host, "--port", "0"],
                              env={"PATH": "/usr/bin:/bin", "HOME": str(tmp)}, capture_output=True, text=True,
                              timeout=30, check=False)
        self.assertEqual(done.returncode, 2, done.stderr)
        self.assertIn(f"{host} is not an address of this computer", done.stderr)
        self.assertNotIn("Traceback", done.stderr)
        self.assertFalse((tmp / "state" / "endpoint.json").exists())


if __name__ == "__main__":
    unittest.main()
