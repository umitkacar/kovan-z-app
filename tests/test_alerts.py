"""An alert for a phone that sleeps. The seal against the examples of its RFC and against Apple's own library; then the real
host with a real KOVAN and a stand-in for Apple's address, which this test puts there. No key of Apple is used or needed."""

import base64
import contextlib
import io
import json
import os
import secrets
import shlex
import shutil
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import uuid
from datetime import UTC, datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_ask  # noqa: E402
from kovan_app import alerts, cli, seal  # noqa: E402
from test_agents import without_tests  # noqa: E402

HERE = Path(__file__).resolve().parent
V2 = HERE / "contract" / "v2"
APP = "io.github.example.kovan"
KEY_ID, TEAM = (secrets.token_hex(5).upper() for _ in range(2))   # new ones, so that no other program names them
SWIFT = r"""
import CryptoKit
import Foundation
let all = try JSONSerialization.jsonObject(with: Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1]))) as! [[String: String]]
func raw(_ d: [String: String], _ name: String) -> Data { Data(base64Encoded: d[name]!)! }
var opened = 0, shut = 0
for d in all {
    let box = try ChaChaPoly.SealedBox(combined: raw(d, "nonce") + raw(d, "sealed")), key = SymmetricKey(data: raw(d, "key"))
    if (try? ChaChaPoly.open(box, using: key, authenticating: raw(d, "bound"))) == raw(d, "text") { opened += 1 }
    if (try? ChaChaPoly.open(box, using: key, authenticating: raw(d, "bound") + Data([0]))) == nil { shut += 1 }
}
print(opened, shut)
"""


def unsealed(key, kovan):
    """What the phone finds in it. The host cannot open one, so the test does it with the same stream."""
    key, nonce, sealed = alerts.raw(key), alerts.raw(kovan["n"]), alerts.raw(kovan["s"], 8_192)
    text = seal.stream(key, 1, nonce, sealed[:-16])
    assert seal.seal(key, nonce, text, f"kovan-app-alert-1\n{kovan['k']}".encode()) == sealed
    return text


class Sealed(unittest.TestCase):
    def test_every_example_of_the_rfc(self):
        all, h = json.loads((HERE / "seal-rfc8439.json").read_text()), bytes.fromhex
        self.assertEqual({k: len(v) for k, v in all.items() if k != "about"}, {"block": 5, "stream": 3, "tag": 11, "tag_key": 3, "whole": 2})
        for v in all["block"]:
            self.assertEqual(seal.block(h(v["key"]), v["counter"], h(v["nonce"])).hex(), v["out"])
        for v in all["stream"]:
            self.assertEqual(seal.stream(h(v["key"]), v["counter"], h(v["nonce"]), h(v["text"])).hex(), v["out"])
        for v in all["tag"]:
            self.assertEqual(seal.tag(h(v["key"]), h(v["text"])).hex(), v["out"])
        for v in all["tag_key"]:
            self.assertEqual(seal.block(h(v["key"]), 0, h(v["nonce"]))[:32].hex(), v["out"])
        for v in all["whole"]:
            self.assertEqual(seal.seal(h(v["key"]), h(v["nonce"]), h(v["text"]), h(v["bound"])).hex(), v["out"])

    @unittest.skipUnless(sys.platform == "darwin" and shutil.which("xcrun"), "NOT RUN: Apple's CryptoKit is on a Mac only")
    def test_apples_own_library_opens_a_hundred_of_them(self):
        e = lambda data: base64.b64encode(data).decode()  # noqa: E731
        lengths = [*range(70), *range(alerts.SIZE - 27, alerts.SIZE + 1), 255, 1_024]
        all = []
        for length in lengths:
            key, nonce, text, bound = secrets.token_bytes(32), secrets.token_bytes(12), secrets.token_bytes(length), secrets.token_bytes(length % 41)
            all.append({"key": e(key), "nonce": e(nonce), "text": e(text), "bound": e(bound), "sealed": e(seal.seal(key, nonce, text, bound))})
        with tempfile.TemporaryDirectory(prefix="kv2-") as folder:
            (Path(folder) / "all.json").write_text(json.dumps(all))
            (Path(folder) / "open.swift").write_text(SWIFT)
            done = subprocess.run(["xcrun", "swift", f"{folder}/open.swift", f"{folder}/all.json"], capture_output=True, text=True, timeout=120)
        self.assertEqual(done.stdout.split(), ["100", "100"], done.stderr[-500:])

    def test_the_example_of_the_contract(self):
        example = json.loads((V2 / "alert.json").read_text())
        text = unsealed(example["key"], example["payload"]["kovan"])
        self.assertEqual((len(text), json.loads(text)), (alerts.SIZE, example["text"]))
        self.assertEqual(text, alerts.fitted({k: v for k, v in example["text"].items() if k != "v"}))
        mine = {"key": example["key"], "key_id": example["payload"]["kovan"]["k"]}
        ours = alerts.payload(mine, {k: v for k, v in example["text"].items() if k != "v"}, 1, False)
        self.assertEqual((ours["aps"], set(ours["kovan"])), (example["payload"]["aps"], set(example["payload"]["kovan"])))
        self.assertEqual(json.loads(unsealed(example["key"], ours["kovan"])), example["text"])


class Fitted(unittest.TestCase):
    def about(self, command, **more):
        return {"kind": "question", "agent": "a" * 80, "at_ms": 1797801000000, "pin": "4242.1797800000.0.0.0.4250", "process": "4260.1797800100000000",
                "question": {"hash": "7" * 32, "title": "Run this command?", "command": command, "command_cut": False, "command_altered": False,
                             "answerable": True, "detail": "her own words", "tool": "Bash", "source": "hook", "since_ms": 1, "kind": "permission",
                             "choices": [{"n": 1, "label": "Yes", "role": "allow"}, {"n": 2, "label": "No", "role": "deny"}], **more}}

    def test_always_the_same_length_and_no_yes_for_what_is_cut(self):
        for sign in ("a", "ğ", "🐝", '"', "\n", "\\"):
            size, last = len(json.dumps(sign, ensure_ascii=False).encode()) - 2, None
            for count in (0, 1, *range(alerts.SIZE // size - 1_000 // size, alerts.SIZE // size, max(1, 40 // size)), 8_192):
                about = self.about(sign * count)
                data = alerts.fitted(about)
                told = json.loads(data)["question"]
                self.assertEqual(len(data), alerts.SIZE)
                self.assertTrue((sign * count).startswith(told["command"]))
                whole = told["command"] == sign * count
                self.assertEqual((told["command_cut"], [c["role"] for c in told["choices"]]), (False, ["allow", "deny"]) if whole else (True, ["deny"]))
                self.assertFalse(last is False and whole, "a longer one fits and a shorter one did not")
                if not whole:
                    self.assertGreater(len(told["command"]) * size, 1_000, "as much as fits")
                self.assertNotIn(b"her own words", data)
                self.assertEqual(about, self.about(sign * count), "the question itself stays whole")
                last = whole
            self.assertFalse(last)
        self.assertEqual(len(alerts.fitted({**self.about("x", title='"' * 200), "agent": "🐝" * 80})), alerts.SIZE)


class Apple:
    """Apple's address, played by a server of this test. It takes HTTP/1.1; curl asks for 2 first."""

    def __init__(self, folder):
        self.got, self.answers, self.seen, self.guard = [], [], "", threading.Lock()
        self.quiet = 200   # what it says to those without a sound
        cert, key = folder / "apple.pem", folder / "apple-key.pem"
        subprocess.run(["/usr/bin/openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", str(key), "-out", str(cert), "-days", "2",
                        "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost"], check=True, capture_output=True)
        apple = self

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self):  # noqa: N802
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                if not apple.seen:
                    apple.seen = subprocess.run(["ps", "-Awwo", "command"], capture_output=True, text=True).stdout
                with apple.guard:
                    status, reason = apple.answers.pop(0) if apple.answers else \
                        (200, None) if apple.quiet == 200 or self.headers["apns-priority"] == "10" else (apple.quiet, "TooManyRequests")
                    apple.got.append({"path": self.path, "body": body, "status": status, **{k.lower(): v for k, v in self.headers.items()}})
                data = json.dumps({"reason": reason}).encode() if reason else b""
                self.send_response(status)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def log_message(self, *args):
                pass
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
        self.server.socket = context.wrap_socket(self.server.socket, server_side=True)
        self.address, self.cert = f"https://localhost:{self.server.server_address[1]}", str(cert)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()


def owners_key(folder):
    """A key made for this test, and the file that names it."""
    place = folder / "push"
    place.mkdir(mode=0o700)
    old = os.umask(0o077)
    try:
        subprocess.run(f"/usr/bin/openssl ecparam -name prime256v1 -genkey -noout | /usr/bin/openssl pkcs8 -topk8 -nocrypt -out {place}/mine.p8",
                       shell=True, check=True, capture_output=True)
        (place / "alerts.json").write_text(json.dumps({"key": "mine.p8", "key_id": KEY_ID, "team": TEAM, "app": APP}))
    finally:
        os.umask(old)
    return place / "alerts.json"


class Owner(unittest.TestCase):
    """The file that the owner names."""

    def setUp(self):
        its = tempfile.TemporaryDirectory(prefix="kv2-")
        self.addCleanup(its.cleanup)
        self.file = owners_key(Path(its.name))

    def why(self, file=None):
        said = io.StringIO()
        with contextlib.redirect_stderr(said):
            why = alerts.Sender(file or self.file).why
        self.assertEqual(said.getvalue().count("\n"), 1 if why == "no_key" else 0)
        for secret in (KEY_ID, TEAM, "mine.p8"):
            self.assertNotIn(secret, said.getvalue())
        return why

    def test_it_is_the_owners_alone(self):
        self.assertIsNone(self.why())
        self.assertEqual(alerts.Sender(None).why, "no_key")
        for path, mode, right in ((self.file, 0o640, 0o600), (self.file.parent / "mine.p8", 0o604, 0o600), (self.file.parent, 0o750, 0o700)):
            os.chmod(path, mode)
            self.assertEqual(self.why(), "no_key", path)
            os.chmod(path, right)
        self.assertEqual(self.why(self.file.parent / "nothing.json"), "no_key")
        self.assertIsNone(self.why())

    def test_what_stands_in_it(self):
        right = json.loads(self.file.read_text())
        for wrong in ({"key": "../push/mine.p8"}, {"key": ".."}, {"key": None}, {"key_id": "abcde12345"}, {"team": "short"}, {"app": 'x"\nurl = "y'},
                      {"key": "alerts.json"}, {"key": "gone.p8"}):
            self.file.write_text(json.dumps({**right, **wrong}))
            self.assertEqual(self.why(), "no_key", wrong)
        self.file.write_text(json.dumps({**right, "key": "other.p8"}))
        for curve, why in (("secp384r1", "no_key"), ("secp521r1", "no_key"), ("prime256v1", None)):
            old = os.umask(0o077)
            subprocess.run(["/usr/bin/openssl", "ecparam", "-name", curve, "-genkey", "-noout", "-out", self.file.parent / "other.p8"], check=True)
            os.umask(old)
            self.assertEqual(self.why(), why, curve)
        for text in ("[]", "{", ""):
            self.file.write_text(text)
            self.assertEqual(self.why(), "no_key", text)


class Looks(unittest.TestCase):
    """How often the host looks for somebody who waits, when a look ends in an error: a computer under load answers late."""

    def looks(self, errors: int, seconds: float) -> list[float]:
        """When it looked, with so many errors at the beginning."""
        at = []

        class Late(alerts.Alerts):
            def look(self):
                at.append(time.monotonic())
                if len(at) <= errors:
                    raise RuntimeError("late")
        its = tempfile.TemporaryDirectory(prefix="kv2-")
        self.addCleanup(its.cleanup)
        for name, value in (("PACE_S", 0.05), ("AGAIN_S", 0.8)):
            self.addCleanup(setattr, alerts, name, getattr(alerts, name))
            setattr(alerts, name, value)
        late = Late(Path(its.name), time.time, None, None, None)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            late.start()
            time.sleep(seconds)
            late.close()
            time.sleep(0.1)
        self.assertEqual(said.getvalue().count("RuntimeError: late"), min(errors, len(at)))
        return at

    def test_one_slow_answer_does_not_silence_it(self):
        at = self.looks(errors=1, seconds=0.7)
        self.assertGreater(len(at), 4)
        self.assertLess(at[1] - at[0], 0.4, "somebody may have begun to wait")

    def test_one_that_never_answers_is_asked_more_and_more_seldom(self):
        at = self.looks(errors=99, seconds=2.6)
        gaps = [b - a for a, b in zip(at, at[1:], strict=False)]
        self.assertLess(len(at), 9)
        self.assertGreater(gaps[-1], 0.7)
        self.assertLess(max(gaps), 1.2)


class Told(test_ask.Asking):
    locals().update(without_tests(test_ask.Asking))

    def setUp(self):
        super().setUp()
        for name, value in (("WAITED_S", 1.0), ("PACE_S", 0.1), ("AGAIN_S", 0.3), ("TRY_S", 0.5)):
            self.addCleanup(setattr, alerts, name, getattr(alerts, name))
            setattr(alerts, name, value)
        self.apple = Apple(self.tmp)
        self.addCleanup(self.apple.close)
        for name, value in (("APPLE", self.apple.address), ("AUTHORITY", self.apple.cert)):
            self.addCleanup(setattr, alerts, name, getattr(alerts, name))
            setattr(alerts, name, value)
        self.alerts = self.server.alerts
        self.file = owners_key(self.tmp)
        self.alerts.sender = alerts.Sender(self.file)
        self.key, self.key_id = (alerts.base64url(secrets.token_bytes(n)) for n in (32, 16))
        self.address = secrets.token_hex(32)
        self.posts, begin, post = [], time.monotonic(), alerts.Sender._post

        def noted(sender, *args):
            its = [round(time.monotonic() - begin, 1), None, "on its way"]
            self.posts.append(its)
            try:
                its[2] = post(sender, *args)
                return its[2]
            except Exception as error:
                its[2] = repr(error)[:200]
                raise
            finally:
                its[1] = round(time.monotonic() - begin, 1)
        self.addCleanup(setattr, alerts.Sender, "_post", post)
        alerts.Sender._post = noted
        self.since = begin

    def on(self, phone=None, **more):
        return (phone or self.phone).ask("POST", "/v2/alerts", {"address": self.address, "app": APP, "key": self.key, "key_id": self.key_id, **more})

    def state(self, state, why=None):
        return 200, {"version": 2, "alerts": {"state": state, "why": why, "passes": why not in ("no_key", "refused"), "by": None}}

    def now(self):
        return self.phone.ask("GET", "/v2/alerts")

    def comes(self, count, wait=30):
        """So many have come to Apple, and no more. One that is late on a busy computer is no fault, but it leaves a word about why."""
        begin = time.monotonic()
        while time.monotonic() < begin + wait and len(self.apple.got) < count:
            time.sleep(0.05)
        late = time.monotonic() - begin
        its = f"after {late:.1f} s, at {time.monotonic() - self.since:.1f}: posts (begin, end, answer) {self.posts}, sender {self.alerts.sender.why}, " \
              f"waits {len(self.alerts.waits)}, still {self.alerts.still}, pause {self.alerts.pause}, now {time.monotonic():.1f}"
        if late > 8:
            print(f"A LATE ALERT, {self.id()}: {its}", file=sys.stderr, flush=True)
        time.sleep(0.6)
        self.assertEqual(len(self.apple.got), count, its)
        return [(g, json.loads(unsealed(self.key, g["body"]["kovan"]))) for g in self.apple.got]

    def test_a_question_that_nobody_answers(self):
        alerts.WAITED_S = 3_600
        os.environ.update(CURL_HOME=str(self.tmp), HTTPS_PROXY="http://127.0.0.1:9")
        self.addCleanup(lambda: [os.environ.pop(n) for n in ("CURL_HOME", "HTTPS_PROXY")])
        (self.tmp / ".curlrc").write_text(f'trace-ascii = "{self.tmp}/trace"\n')
        self.assertEqual(self.now(), self.state("off"))
        example = json.loads((V2 / "alerts.json").read_text())
        self.assertEqual((self.on()[1], self.now()[1]), (example["reply"]["body"],) * 2)
        who = self.agent(test_ask.bash("swift test", description="Only the tests"))
        q = self.question()
        end = time.monotonic() + 8
        while not self.alerts.waits and time.monotonic() < end:
            time.sleep(0.05)
        time.sleep(1)
        self.assertEqual((len(self.alerts.waits), self.apple.got), (1, []), "it has not waited long enough")
        alerts.WAITED_S = 0
        (got, text), = self.comes(1)
        self.assertEqual((got["path"], got["apns-topic"], got["apns-push-type"], got["apns-priority"]), (f"/3/device/{self.address}", APP, "alert", "10"))
        self.assertAlmostEqual(int(got["apns-expiration"]), time.time() + 3_600, delta=20)
        self.assertEqual((text["kind"], text["agent"], text["pin"], text["process"]), ("question", "work", *who))
        self.assertEqual({k: q[k] for k in text["question"]}, text["question"])
        self.assertEqual(got["body"]["aps"], {"alert": {"loc-key": "alert.needs_you"}, "badge": 1, "mutable-content": 1, "sound": "default"})
        for word in ("work", "swift", q["hash"], who[0], who[1], "Only"):
            self.assertNotIn(word, json.dumps(got).replace("apns-push", ""), "Apple can read it")
        self.assertRegex(got["apns-collapse-id"], r"^[0-9a-f]{32}$")
        self.assertIn("curl -q -K -", self.apple.seen)
        for word in (self.address, got["authorization"], self.apple.address, KEY_ID, "mine.p8"):
            self.assertNotIn(word, self.apple.seen, "in the list of processes")
        self.assertFalse((self.tmp / "trace").exists(), "the owner's settings of curl")
        self.assertEqual(self.answer(who, q["hash"], 1), self.SENT)
        _, (over, text) = self.comes(2)
        self.assertEqual((text["kind"], "question" in text, over["apns-collapse-id"], over["apns-priority"]), ("over", False, got["apns-collapse-id"], "5"))
        self.assertEqual(over["body"]["aps"], {"alert": {"loc-key": "alert.needs_you"}, "badge": 0, "mutable-content": 1, "interruption-level": "passive"})
        self.assertEqual(over["authorization"], got["authorization"], "one word for an hour")
        self.assertNotEqual(over["body"]["kovan"]["n"], got["body"]["kovan"]["n"])
        self.assertEqual(len({len(json.dumps(g["body"]["kovan"])) for g in self.apple.got}), 1)

    def test_whether_a_phone_hears_of_what_waits(self):
        now, hour = int(time.time() * 1000), 3_600_000
        self.now()   # it has asked for something in this minute
        heard = lambda since, look: (setattr(self.alerts, "clock", lambda: look), self.alerts.heard(since))[1]   # noqa: E731
        self.assertTrue(heard(now, now + hour), "it has asked since")
        self.assertTrue(heard(now + hour, now + hour + alerts.COME_MS - 1), "it can still come")
        self.assertFalse(heard(now + hour, now + hour + alerts.COME_MS + 1), "it has not, and gets no alerts")
        self.alerts.clock = self.store.clock
        self.on()
        self.assertTrue(heard(now + hour, now + 3 * hour), "it gets alerts")
        self.store.revoke(self.phone.id)
        self.assertFalse(heard(now, now + hour), "there is none")

    def test_a_helpers_question_that_stood_back_is_told_again(self):
        """Her own question comes before it. When that one has its answer the helper's waits still, and a phone that sleeps must know."""
        alerts.WAITED_S = 0
        (self.tmp / "runs_on.py").write_text(test_ask.RUNS_ON)
        hook = f"exec {sys.executable} -B {test_ask.PROGRAM} --state-dir {self.phones} hook claude"
        who = self.pane("work", "stty -echo; exec " + shlex.join([sys.executable, "-I", str(self.tmp / "runs_on.py"), json.dumps(hook)]))
        self.on()

        def asks(command, **more):
            self.tmux("send-keys", "-t", "work", "-l", json.dumps({"tool_input": {"command": command}, **more}))
            self.tmux("send-keys", "-t", "work", "Enter")

        def told(command, times):
            end, found = time.monotonic() + 15, []
            while found.count(command) < times and time.monotonic() < end:
                time.sleep(0.1)
                texts = [json.loads(unsealed(self.key, g["body"]["kovan"])) for g in list(self.apple.got)]
                found = [text["question"]["command"] for text in texts if text["kind"] == "question"]
            self.assertEqual(found.count(command), times, found)
        asks("rm h", agent_id="a1")
        told("rm h", 1)
        asks("rm a")
        told("rm a", 1)
        q = self.question()
        self.assertEqual((q["command"], self.answer(who, q["hash"], 2)), ("rm a", self.SENT))
        told("rm h", 2)

    def test_the_word_for_apple_is_signed_with_the_owners_key(self):
        self.on()
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {}), (200, {"version": 2, "result": "sent"}))
        (got, text), = self.comes(1)
        self.assertEqual(text["kind"], "hello")
        head, body, signature = got["authorization"].removeprefix("bearer ").split(".")
        self.assertEqual(json.loads(alerts.raw(head)), {"alg": "ES256", "kid": KEY_ID})
        its = json.loads(alerts.raw(body))
        self.assertEqual((set(its), its["iss"]), ({"iss", "iat"}, TEAM))
        self.assertAlmostEqual(its["iat"], time.time(), delta=30)
        r, s = (int.from_bytes(alerts.raw(signature)[at:at + 32], "big") for at in (0, 32))
        parts = [(b"\x02" + bytes([n.bit_length() // 8 + 1]) + n.to_bytes(n.bit_length() // 8 + 1, "big")) for n in (r, s)]
        # The same signature as openssl writes it.
        (self.tmp / "der").write_bytes(b"\x30" + bytes([len(b"".join(parts))]) + b"".join(parts))
        subprocess.run(["/usr/bin/openssl", "ec", "-in", self.file.parent / "mine.p8", "-pubout", "-out", self.tmp / "pub"], check=True, capture_output=True)
        done = subprocess.run(["/usr/bin/openssl", "dgst", "-sha256", "-verify", self.tmp / "pub", "-signature", self.tmp / "der"],
                              input=f"{head}.{body}".encode(), capture_output=True)
        self.assertEqual(done.returncode, 0, done)

    def test_the_owner_names_the_file_when_the_host_starts(self):
        for mode, lines in ((0o600, 0), (0o644, 1)):
            os.chmod(self.file, mode)
            with (self.tmp / f"said{mode}").open("w+") as said:
                host = subprocess.Popen([sys.executable, "-B", test_ask.PROGRAM, "--state-dir", str(self.tmp / f"state{mode}"), "serve", "--host", "127.0.0.1",
                                         "--port", "0", "-S", str(self.sock), "--kovan", str(test_ask.test_terminal.KOVAN), "--alerts", str(self.file)],
                                        stdout=said, stderr=said)
                end = time.monotonic() + 20
                while time.monotonic() < end and "Ctrl-C stops" not in (text := Path(said.name).read_text()):
                    time.sleep(0.1)
                host.terminate()
                host.wait()
            self.assertIn("Ctrl-C stops", text)
            self.assertEqual(text.count("no alerts"), lines, text)
            self.assertNotIn(KEY_ID, text)

    def test_try_and_off(self):
        ready = lambda why: (409, {"version": 2, "error": "not_ready", "why": why})  # noqa: E731
        alerts.TRY_S = 60   # however slow this computer is
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {}), ready("off"))
        self.on()
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {})[1]["result"], "sent")
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {}), (503, {"version": 2, "error": "busy"}))
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/off", {}), self.state("off"))
        self.assertNotIn(self.address, (self.phones / "alerts.json").read_text())
        self.agent(test_ask.bash("x"))
        self.assertIsNotNone(self.question())
        time.sleep(1.5)
        self.comes(1)

    def test_whoever_switches_it_on_is_not_woken_at_once_for_what_stands_there(self):
        self.on()
        self.agent(test_ask.bash("x"))
        self.assertIsNotNone(self.question())
        self.comes(1)
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/off", {}), self.state("off"))
        time.sleep(1.2)   # longer than anybody has to wait
        self.on()
        time.sleep(0.5)
        self.assertEqual(len(self.apple.got), 1, "the person holds the phone in the hand and sees the question")
        self.comes(2)

    def test_what_is_no_address(self):
        for wrong in ({"address": "0F" * 32}, {"address": "0f" * 31}, {"address": "0f" * 101}, {"address": "0f" * 32 + '"\nurl="x'}, {"address": None},
                      {"app": ""}, {"app": 7}, {"key": self.key[:-2]}, {"key": self.key + "AA"}, {"key_id": "x"}, {"key_id": None}):
            self.assertEqual(self.on(**wrong), (400, {"version": 2, "error": "bad_request"}), wrong)
        self.assertEqual(self.on(app="dev.kovan.app"), self.state("unavailable", "other_app"))
        self.assertEqual(self.now(), self.state("off"))
        self.alerts.sender = alerts.Sender(None)
        self.assertEqual((self.on(), self.now()), (self.state("unavailable", "no_key"),) * 2)
        self.assertFalse(self.alerts.file.exists() and self.address in self.alerts.file.read_text())

    def test_what_apple_says(self):
        self.on()
        self.agent(test_ask.bash("x"))
        self.apple.answers += [(429, "TooManyRequests"), (503, "ServiceUnavailable"), (403, "ExpiredProviderToken")]
        self.comes(4)
        self.assertEqual([g["status"] for g in self.apple.got], [429, 503, 403, 200], "until it has come")
        self.assertNotEqual(self.apple.got[2]["authorization"], self.apple.got[3]["authorization"], "an old word is made anew")
        self.assertEqual(self.now(), self.state("on"))
        self.apple.answers.append((410, "Unregistered"))
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {}), (409, {"version": 2, "error": "not_ready", "why": "address"}))
        self.assertEqual(self.now(), self.state("unavailable", "address"))
        self.assertNotIn(self.address, self.alerts.file.read_text())
        self.address = secrets.token_hex(80)
        self.assertEqual(self.on(), self.state("on"))
        self.apple.answers.append((403, "InvalidProviderToken"))
        time.sleep(alerts.TRY_S)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {})[1]["why"], "refused")
        self.assertNotIn(KEY_ID, said.getvalue())
        self.assertEqual((self.now(), self.on()), (self.state("unavailable", "refused"),) * 2)
        self.assertEqual([g["status"] for g in self.apple.got], [429, 503, 403, 200, 410, 403])
        time.sleep(1.5)
        self.assertEqual(len(self.apple.got), 6, "and nothing more until the host starts anew")

    def test_a_refusal_stays_whatever_was_on_its_way(self):
        for late in ((200, ""), (0, ""), (429, "TooManyRequests")):
            sender = alerts.Sender(None)
            sender.file, sender.why = "the key's own file", None
            on_its_way, over = threading.Event(), threading.Event()

            def post(address, payload, place, quiet, late=late, on_its_way=on_its_way, over=over):
                if address == "first":
                    on_its_way.set()
                    over.wait(10)
                    return late
                return 403, "InvalidProviderToken"
            sender._post = post
            first = threading.Thread(target=sender.send, args=("first", {}, "a"))
            first.start()
            self.assertTrue(on_its_way.wait(10))
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(sender.send("second", {}, "b"), "refused")
            over.set()
            first.join(10)
            self.assertEqual(sender.why, "refused", late)

    def test_apple_is_out_of_reach_for_a_while(self):
        self.on()
        there, alerts.APPLE = alerts.APPLE, "https://localhost:9"
        self.agent(test_ask.bash("x"))
        end = time.monotonic() + 8
        while self.now() != self.state("unavailable", "no_way") and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual(self.now(), self.state("unavailable", "no_way"))
        alerts.APPLE = there
        self.comes(1)
        self.assertEqual(self.now(), self.state("on"))
        alerts.AUTHORITY = None
        time.sleep(alerts.TRY_S)
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {})[1]["result"], "unknown", "a certificate that nobody has signed")
        self.comes(1)

    def test_the_line_is_down_when_a_question_is_over(self):
        self.on()
        who = self.agent(test_ask.bash("x"))
        (got, _), = self.comes(1)
        there, alerts.APPLE = alerts.APPLE, "https://localhost:9"
        self.assertEqual(self.answer(who, self.question()["hash"], 1), self.SENT)
        end = time.monotonic() + 8
        while self.now() != self.state("unavailable", "no_way") and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual(self.now(), self.state("unavailable", "no_way"))
        alerts.APPLE = there
        _, (over, text) = self.comes(2)
        self.assertEqual((text["kind"], over["apns-collapse-id"], over["body"]["aps"]["badge"]), ("over", got["apns-collapse-id"], 0))
        self.assertEqual(self.alerts.endings, [])

    def test_an_end_that_is_never_taken_holds_up_no_question(self):
        self.on()
        self.apple.quiet = 429
        who = self.agent(test_ask.bash("x"))
        self.comes(1)
        self.assertEqual(self.answer(who, self.question()["hash"], 1), self.SENT)
        end = time.monotonic() + 15
        while len(self.apple.got) < 4 and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual({g["apns-priority"] for g in self.apple.got[1:]}, {"5"}, "it is tried again and again")
        with contextlib.redirect_stderr(io.StringIO()) as said:
            broken = {"about": None, "place": "x", "to": {self.phone.id}, "since": time.monotonic()}
            self.alerts.endings.insert(0, broken)
            while "an end: " not in said.getvalue() and time.monotonic() < end:
                time.sleep(0.05)
            time.sleep(0.6)
        self.assertIn("alerts, an end: ", said.getvalue())
        self.assertEqual(len(self.alerts.endings), 1, "the one that broke is dropped, the other one stays")
        before = len(self.apple.got)
        self.agent(test_ask.bash("y"), name="other")
        end = time.monotonic() + 15
        while time.monotonic() < end and not any(g["apns-priority"] == "10" for g in self.apple.got[before:]):
            time.sleep(0.05)
        self.assertTrue([g for g in self.apple.got[before:] if g["apns-priority"] == "10"], "a new question comes all the same")
        self.apple.quiet = 200
        end = time.monotonic() + 15
        while self.alerts.endings and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual(self.alerts.endings, [])

    def test_a_phone_that_goes_and_one_that_was_paired_anew(self):
        other = self.paired()
        self.assertEqual((self.on(), self.on(other)), (self.state("on"),) * 2)
        self.assertEqual(self.now(), self.state("off"), "one address is one phone")
        self.assertEqual(self.on(other, address="ab" * 32), self.state("on"))
        self.on()
        self.agent(test_ask.bash("x"))
        self.assertIsNotNone(self.question())
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store.dir), "revoke", other.id]), 0)
        (got, _), = self.comes(1)
        self.assertEqual(got["path"], f"/3/device/{self.address}")
        self.assertNotIn(other.id, self.alerts.file.read_text())
        self.store.revoke(self.phone.id)   # and before anything else of it is taken away
        self.agent(test_ask.bash("y"), name="more")
        time.sleep(3)
        self.comes(1)

    def test_a_phone_that_has_not_been_heard_of_for_two_weeks(self):
        """Any signed call is a sign of life, also one that writes."""
        self.on()

        def seen(days):
            with self.store._locked():
                data = self.store._read()
                data["devices"][0].update(last_seen_ms=None if days is None else self.store.clock() - round(days * 86_400_000), paired_ms=self.store.clock() - 86_400_000)
                self.store._write(data)

        look, self.alerts.look = self.alerts.look, lambda: None   # this test says when
        time.sleep(0.5)

        def stays():
            look()
            return "address" in json.loads(self.alerts.file.read_text())[self.phone.id]
        for days in (None, 13.9):
            seen(days)
            self.assertTrue(stays(), days)
        seen(14.1)
        self.assertEqual(self.phone.ask("POST", "/v2/tasks/drop", {"id": "0" * 8 + "-0000-4000-8000-" + "0" * 12})[0], 200)
        self.assertTrue(stays(), "it has called just now")
        seen(14.1)
        self.assertFalse(stays())
        self.assertEqual(self.now(), self.state("unavailable", "address"))
        self.assertEqual(self.on(), self.state("on"))

    def test_not_more_than_so_many_in_an_hour(self):
        self.addCleanup(setattr, alerts, "AN_HOUR", alerts.AN_HOUR)
        alerts.AN_HOUR = 2
        for n in range(3):
            self.agent(test_ask.bash(f"n{n}"), name=f"a{n}")
        for n in range(3):   # all three wait before the first alert goes: on a computer under load the third asked too late to be counted
            self.question(f"a{n}")
        self.on()
        self.assertEqual({text["agent"] for _, text in self.comes(2)} - {"a0", "a1", "a2"}, set())
        self.assertEqual(self.apple.got[-1]["body"]["aps"]["badge"], 3)

    def test_the_number_is_nought_when_nobody_waits(self):
        """One was told and one not yet, and both are answered between two looks."""
        self.on()
        asked = {name: self.agent(test_ask.bash(name), name=name) for name in ("one", "two")}
        found = {name: self.question(name) for name in asked}
        self.comes(2)
        look, self.alerts.look = self.alerts.look, lambda: None
        time.sleep(1)   # the last look is over
        for its in self.alerts.waits.values():
            if its["about"]["agent"] == "two":
                its["told"].clear()
        for name, who in asked.items():
            self.assertEqual(self.answer(who, found[name]["hash"], 2), self.SENT)
        self.alerts.look = look
        self.assertEqual(self.comes(3)[2][0]["body"]["aps"]["badge"], 0)

    def test_a_fault_does_not_end_the_watch(self):
        real, said = self.alerts._waiting, io.StringIO()
        self.on()

        def breaks():
            self.alerts._waiting = real
            raise RuntimeError("something new")
        with contextlib.redirect_stderr(said):
            self.alerts._waiting = breaks
            self.agent(test_ask.bash("x"))
            self.comes(1)
        self.assertIn("RuntimeError: something new", said.getvalue())

    def test_one_who_asks_in_her_terminal_alone(self):
        """No hook brings it: her own note says that she waits."""
        self.on()
        who = self.pane("work", "exec sleep 60")
        folder = self.tmp / ".claude" / "sessions"
        folder.mkdir(parents=True, exist_ok=True)
        note = folder / f"{who[1].split('.')[0]}.json"
        its = {**test_ask.test_terminal.note(who[1], "0" * 8 + "-0000-4000-8000-" + "0" * 12, "waiting"), "statusUpdatedAt": 1}
        note.write_text(json.dumps(its))
        (_, text), = self.comes(1)
        self.assertEqual((text["kind"], text["agent"], "question" in text), ("waiting", "work", False))
        note.write_text(json.dumps({**its, "status": "idle", "statusUpdatedAt": 2}))
        self.assertEqual(self.comes(2)[1][1]["kind"], "over")

    def one_in_a_record(self, name, session):
        """(process, a function that writes a row into her record and a status into her note)"""
        who = self.pane(name, "exec sleep 90")
        note = self.tmp / ".claude" / "sessions" / f"{who[1].split('.')[0]}.json"
        record = self.tmp / ".claude" / "projects" / "garden" / f"{session * 8}-0000-4000-8000-{'0' * 12}.jsonl"
        for file in (note, record):
            file.parent.mkdir(parents=True, exist_ok=True)

        def writes(status, *rows):
            with open(record, "a") as file:
                for row in rows:
                    file.write(json.dumps({"uuid": str(uuid.uuid4()), "message": {"content": "x"}, **row}) + "\n")
            its = {**test_ask.test_terminal.note(who[1], record.stem, status), "statusUpdatedAt": time.time_ns()}
            note.with_suffix(".tmp").write_text(json.dumps(its))
            note.with_suffix(".tmp").replace(note)
        return who, writes

    ERROR = {"type": "assistant", "isApiErrorMessage": True, "apiErrorStatus": 529, "message": {"content": "API Error: 529 at gateway.example.invalid"}}

    def test_one_who_has_stopped_at_an_error(self):
        self.on()
        who, writes = self.one_in_a_record("work", "1")
        writes("busy", {"type": "user"}, self.ERROR)   # Claude Code tries again by itself
        time.sleep(1.6)
        self.assertEqual((self.apple.got, self.alerts.still), ([], {}))
        writes("idle", {"type": "last-prompt"})
        (got, text), = self.comes(1)
        self.assertEqual({k: text[k] for k in text if k != "at_ms"}, {"v": 1, "kind": "stopped", "agent": "work", "pin": who[0], "process": who[1]})
        self.assertEqual((got["apns-priority"], got["body"]["aps"]["badge"], got["body"]["aps"]["sound"]), ("10", 1, "default"))
        writes("idle", {"type": "assistant", "isSidechain": True}, {"type": "user", "isMeta": True})
        self.comes(1)
        writes("idle", {"type": "user"})   # somebody has done something about it, and she has not begun yet
        _, (over, text) = self.comes(2)
        self.assertEqual((text["kind"], text["agent"], over["apns-collapse-id"], over["apns-priority"], over["body"]["aps"]["badge"]),
                         ("over", "work", got["apns-collapse-id"], "5", 0))
        writes("idle", {"type": "assistant"})   # a good turn
        time.sleep(1.6)
        self.comes(2)
        writes("idle", {"type": "user"}, self.ERROR)
        again = self.comes(3)[2]
        self.assertEqual((again[1]["kind"], again[0]["apns-priority"]), ("stopped", "10"), "it was over in between")

    def test_an_old_error_wakes_nobody_and_the_place_stays(self):
        """After a new start of the host she still stands there since yesterday."""
        self.on()
        _, writes = self.one_in_a_record("work", "1")
        writes("idle", {"type": "user"}, {**self.ERROR, "timestamp": "2026-01-02T03:04:05.000Z"})
        time.sleep(1.6)
        self.assertEqual((self.apple.got, len(self.alerts.still)), ([], 1), "she counts and makes no alert")
        _, other = self.one_in_a_record("other", "2")
        other("idle", {"type": "user"}, self.ERROR)
        (first, text), = self.comes(1)
        self.assertEqual((text["kind"], text["agent"], first["body"]["aps"]["badge"]), ("stopped", "other", 2))
        now = datetime.now(UTC).isoformat()
        writes("idle", {"type": "user"}, {**self.ERROR, "timestamp": now})
        self.assertEqual(self.comes(2)[1][1]["count"], 2)
        anew = alerts.Alerts(self.phones, self.store.clock, self.alerts.kovan, self.store, self.alerts.desk)
        with anew._open() as data:
            mine, = data.values()
        self.assertEqual(alerts.place(mine), first["apns-collapse-id"], "the next one takes the place of what lies there")
        self.assertNotEqual(alerts.place({"key": "another"}), alerts.place(mine))

    def test_one_who_fails_again_and_again_takes_no_question_its_place(self):
        alerts.WAITED_S = 0
        self.on()
        _, writes = self.one_in_a_record("work", "1")
        self.agent(test_ask.bash("x"), name="other", gap=0)
        self.question("other")
        self.comes(1)
        self.alerts.sent.clear()
        look, self.alerts.look = self.alerts.look, lambda: None
        time.sleep(0.5)
        self.apple.got.clear()
        for _ in range(20):
            writes("idle", {"type": "user"}, self.ERROR)
            look()
            writes("busy", {"type": "user"})
            look()
        self.assertEqual([g["apns-priority"] for g in self.apple.got], ["10", "5"] * alerts.STOPS + ["5", "5"] * (20 - alerts.STOPS))
        self.assertEqual(len({g["apns-collapse-id"] for g in self.apple.got}), 1, "one place on the lock screen")
        for its in self.alerts.waits.values():   # a question that nobody has been told of
            its["told"].clear()
        look()
        self.assertEqual((self.apple.got[-1]["apns-priority"], json.loads(unsealed(self.key, self.apple.got[-1]["body"]["kovan"]))["kind"]), ("10", "question"))

    def test_when_the_line_breaks_for_everybody(self):
        self.on()
        both = [self.one_in_a_record(name, session) for name, session in (("one", "1"), ("two", "2"), ("three", "3"))]
        look, self.alerts.look = self.alerts.look, lambda: None
        time.sleep(0.5)
        for _, writes in both[:2]:
            writes("idle", {"type": "user"}, self.ERROR)
        self.alerts.look = look
        (first, text), = self.comes(1)
        self.assertEqual({k: text[k] for k in text if k != "at_ms"}, {"v": 1, "kind": "stopped", "count": 2}, "no name: one would hide the other")
        both[2][1]("idle", {"type": "user"}, self.ERROR)
        second = self.comes(2)[1]
        self.assertEqual((second[1]["count"], second[0]["apns-collapse-id"], second[0]["apns-priority"]), (3, first["apns-collapse-id"], "5"), "without a sound")
        both[0][1]("busy", {"type": "user"})
        both[1][1]("busy", {"type": "user"})
        end = time.monotonic() + 8
        while time.monotonic() < end and "count" in json.loads(unsealed(self.key, self.apple.got[-1]["body"]["kovan"])):
            time.sleep(0.05)
        its = self.comes(len(self.apple.got))[-1]   # by way of 2, when a look falls between the two
        self.assertEqual((its[1]["kind"], its[1].get("agent"), "count" in its[1], its[0]["apns-priority"]), ("stopped", "three", False, "5"))
        self.assertEqual({len(json.dumps(g["body"]["kovan"])) for g in self.apple.got}, {len(json.dumps(first["body"]["kovan"]))}, "Apple cannot tell them apart")


if __name__ == "__main__":
    unittest.main()
