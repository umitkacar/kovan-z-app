"""kovan-app server tests against a real KOVAN on a private tmux socket, real TLS and real HTTP. No mocks.

Run from the repository root:  KOVAN_BIN=/abs/path/to/kovan python3 -m unittest discover -s tests -t .
Tests that need KOVAN or the macOS QR decoder are skipped, with the reason, when those are missing."""

from __future__ import annotations

import contextlib
import hashlib
import http.client
import io
import json
import os
import pty
import pwd
import select
import shutil
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))

from kovan_app import tls  # noqa: E402
from kovan_app.http import check_bind_address, make_server, serve_in_thread  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402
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
                                                    "confirm_code": first["confirm_code"]})
        self.assertEqual(self.store.redeem(code, claim=first["claim"]), {"status": "waiting"})
        self.assertEqual(self.store.devices(), [], "nothing is paired while the question is open")
        self.assertIsNone(self.store.redeem(code, "other phone"), "a second phone cannot take a claimed code")
        self.assertIsNone(self.store.redeem(code, claim="wrong-claim"))
        self.assertTrue(self.store.answer(code, True))
        done = self.store.redeem(code, claim=first["claim"])
        self.assertEqual(done["status"], "paired")
        self.assertEqual(len(done["token"]), 43)
        self.assertIsNone(self.store.redeem(code, claim=first["claim"]), "a code works once")
        self.assertIsNone(self.store.pending(code))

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

    def test_bad_codes_cancel_every_pending_code(self):
        good, _ = self.store.new_code()
        for _ in range(MAX_BAD_CODES):
            self.assertIsNone(self.store.redeem("wrong", "x"))
        self.assertIsNone(self.store.redeem(good, "phone"), "after 5 wrong codes the pending code is gone")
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


class BindAddress(unittest.TestCase):
    def test_private_only(self):
        for host in ("127.0.0.1", "10.1.2.3", "172.16.0.9", "192.168.20.20", "100.64.0.7", "100.127.255.1"):
            self.assertEqual(check_bind_address(host), host)
        for host in ("0.0.0.0", "8.8.8.8", "100.128.0.1", "172.32.0.1", "localhost", "::1", ""):
            with self.subTest(host=host), self.assertRaises(ValueError):
                check_bind_address(host)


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
        response = conn.getresponse()
        presented = hashlib.sha256(conn.sock.getpeercert(binary_form=True)).hexdigest()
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
        for path in ("/v1/preview?session=demo&pane=0", "/v1/preview?session=-x&pane=%250",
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

if __name__ == "__main__":
    unittest.main()
