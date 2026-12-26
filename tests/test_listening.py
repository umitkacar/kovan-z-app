"""The line of a phone that listens by itself: one key that opens one door, and one digit behind it."""
import ast
import contextlib
import hashlib
import http.client
import io
import itertools
import json
import os
import re
import secrets
import subprocess
import sys
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_ask
import test_terminal
from kovan_app import alerts, cli, listening, signed
from kovan_app.kovan import KovanError
from test_agents import without_tests
from test_terminal import b64

ROOT = Path(__file__).resolve().parents[1]
V2 = ROOT / "tests" / "contract" / "v2"


class Ear(test_terminal.Phone):
    """The other key of a phone, the one that works while it is locked."""

    purpose = listening.PURPOSE

    def headers(self, method, target, body=b"", at=None, nonce=None):
        at, nonce = str(at or self.now()), nonce or b64(secrets.token_bytes(16))
        path, _, query = target.partition("?")
        text = "\n".join([self.purpose, self.fingerprint, method, path, query, at, nonce, hashlib.sha256(body).hexdigest()])
        done = subprocess.run(["/usr/bin/openssl", "dgst", "-sha256", "-sign", str(self.key)], input=text.encode(), check=True, capture_output=True)
        return {"Kovan-Time": at, "Kovan-Nonce": nonce, "Kovan-Signature": b64(done.stdout), "Kovan-Device": self.id}

    def hear(self, turn=None, **more):
        """Status, body and the whole head, since nothing of it may tell one state from the other."""
        target = "/v2/listen" + (f"?turn={turn}" if turn else "")
        conn = http.client.HTTPSConnection(*self.address, context=self.context, timeout=30)
        try:
            conn.request("GET", target, headers=self.headers("GET", target, **more))
            reply = conn.getresponse()
            raw = reply.read()
            return reply.status, json.loads(raw), (len(raw), [(k, len(v)) for k, v in reply.getheaders()])
        finally:
            conn.close()


def paths() -> set[str]:
    """Every path of the contract that the host knows, out of its own source: a new one is in this test at once."""
    source = (ROOT / "server" / "kovan_app" / "http.py").read_text()
    return {n.value for n in ast.walk(ast.parse(source)) if isinstance(n, ast.Constant) and isinstance(n.value, str) and re.fullmatch(r"/v2/[a-z/]*[a-z]", n.value)}


class Listens(test_ask.Asking):
    """No phone has the alerts of Apple on in any of these."""
    locals().update(without_tests(test_ask.Asking))

    def setUp(self):
        for module, name, value in ((alerts, "WAITED_S", 1.0), (listening, "PACE_S", 0.1), (listening, "HOLD_S", 2.0), (listening, "CALLS", 1_000)):
            self.addCleanup(setattr, module, name, getattr(module, name))
            setattr(module, name, value)
        super().setUp()
        self.ear = self.listens(self.phone)
        self.line = self.server.listening

    def listens(self, phone):
        ear = Ear(self.tmp, phone.address, phone.fingerprint)
        ear.id = phone.id
        with contextlib.redirect_stdout(io.StringIO()) as said:
            self.assertEqual(phone.ask("POST", "/v2/listen/on", {"listen_key": ear.public}), (200, {"version": 2, "listens": True}))
        self.said = said.getvalue()
        return ear

    def later(self, ear=None, turn=None):
        """A call that waits, in a thread of its own."""
        got = []
        call = threading.Thread(target=lambda: got.append((*(ear or self.ear).hear(turn), time.monotonic())), daemon=True)
        call.start()
        return call, got

    def test_a_question_comes_through_and_goes(self):
        """The usual house with an Android phone alone: the alerts are off, and one line is open."""
        status, body, _ = self.ear.hear()
        self.assertEqual((status, set(body), body["waits"]), (200, {"turn", "waits"}, 0))
        self.assertRegex(body["turn"], r"^[A-Za-z0-9_-]{22}$")
        call, got = self.later(turn=body["turn"])
        who = self.agent(test_ask.bash("rm x"))
        q = self.question()
        begun = time.monotonic()
        call.join(20)
        status, now, _, at = got[0]
        while now["waits"] == 0 and time.monotonic() - begun < 20:   # the first one may have ended with its time
            status, now, _ = self.ear.hear(now["turn"])
            at = time.monotonic()
        self.assertEqual((status, now["waits"]), (200, 1))
        self.assertGreater(at - begun, 0.5, "it has not waited long enough")
        self.assertNotEqual(now["turn"], body["turn"])
        for hidden in ("rm x", "work", q["hash"], who[0], who[1]):
            self.assertNotIn(hidden, json.dumps(now))
        self.assertEqual(self.answer(who, q["hash"], 2), self.SENT)
        status, then, _ = self.ear.hear(now["turn"])
        self.assertEqual((status, then["waits"]), (200, 0))
        self.assertNotIn(then["turn"], (body["turn"], now["turn"]))

    def test_nothing_of_the_answer_tells_the_state_but_the_digit(self):
        heads = []
        for waits in (0, 1):
            self.line.look = lambda: None
            with self.line.news:
                self.line.waits, self.line.turn, self.line.seen = waits, listening.word(), time.monotonic()
            status, body, head = self.ear.hear()
            self.assertEqual((status, body["waits"]), (200, waits))
            heads.append(head)
        self.assertEqual(heads[0], heads[1])
        example = json.loads((V2 / "listen.json").read_text())
        self.assertEqual(len(json.dumps(example["reply"]["body"])), len(json.dumps(body)))
        self.assertEqual(set(example["reply"]["body"]), set(body))

    def test_a_hundred_changes_have_a_hundred_names(self):
        waits, names = [False], []
        self.line.who.look = lambda: {"x": {"kind": "question"}} if waits[0] else {}
        self.line.who.long = lambda name: True
        for _ in range(100):
            waits[0] = not waits[0]
            self.line.look()
            names.append(self.line.turn)
        self.assertEqual(len(set(names)), 100)
        numbers = [int.from_bytes(signed.raw(n), "big") for n in names]
        self.assertEqual(len({b - a for a, b in itertools.pairwise(numbers)}), 99, "no step comes twice")
        status, body, _ = self.ear.hear("AAAAAAAAAAAAAAAAAAAAAA")
        self.assertEqual((status, body["turn"]), (200, names[-1]), "a word that the host does not know")

    def test_somebody_new_is_news_though_the_digit_stays(self):
        """A question may stand for hours. A permission that comes meanwhile must be heard, and an answer to one of two must not ring."""
        there = {}
        self.line.who.look = lambda: dict(there)
        self.line.who.long = lambda name: there.get(name, {}).get("long", False)

        def state(**its):
            there.clear()
            there.update({name: {"kind": kind, "long": long} for name, (kind, long) in its.items()})
            self.line.look()
            return self.line.turn, self.line.waits
        hours, new = ("question", True), ("waiting", True)
        first = state(a=hours)
        self.assertEqual(first[1], 1)
        self.assertEqual(state(a=hours), first, "nothing has happened")
        self.assertEqual(state(a=hours, b=("waiting", False)), first, "she has not waited long enough")
        self.assertEqual(state(a=hours, c=("stopped", True)), first, "an error is no question")
        call, got = self.later(turn=first[0])
        time.sleep(0.3)
        second = state(a=hours, b=new)
        call.join(1)
        self.assertEqual([g[1] for g in got], [{"turn": second[0], "waits": 1}], "the call that waits hears it at once")
        self.assertNotEqual(second[0], first[0])
        self.assertEqual(state(a=hours, b=new), second)
        self.assertEqual(state(a=hours), second, "one of two has got her answer")
        third = state(a=hours, b=new)
        self.assertEqual((third[1], third[0] == second[0]), (1, False), "she waits anew")
        fourth = state(d=new)
        self.assertEqual((fourth[1], fourth[0] == third[0]), (1, False), "another one in the place of both")
        self.assertEqual(state()[1], 0)

    def test_the_same_state_comes_after_a_while(self):
        turn = self.ear.hear()[1]["turn"]
        begun = time.monotonic()
        self.assertEqual(self.ear.hear(turn)[1], {"turn": turn, "waits": 0})
        self.assertGreaterEqual(time.monotonic() - begun, 1.9)

    def test_neither_key_opens_the_door_of_the_other(self):
        known = paths()
        self.assertGreater(len(known), 25, "the host is written in another way now: this test sees nothing")
        self.assertIn("/v2/listen", known)
        wrong = (401, {"version": 2, "error": "unauthorized"})
        # The door between two computers looks at no key at all: this one is a stranger there, like anybody without a slip.
        stranger = (403, {"version": 2, "error": "no_slip"})
        for purpose in (listening.PURPOSE, signed.PURPOSE):
            self.ear.purpose = purpose
            for path in sorted(known - {"/v2/listen", "/v2/pair", "/v2/file"}):
                for method, body in (("GET", None), ("POST", {"id": "x"})):
                    status, said = self.ear.ask(method, path, body)
                    if (method, path) == ("POST", "/v2/pass"):
                        self.assertEqual((status, said), stranger)
                        continue
                    self.assertTrue((status, said) == wrong or method == "POST" and status == 404, (purpose, method, path, status, said))
            data = b"x" * 10
            conn = http.client.HTTPSConnection(*self.ear.address, context=self.ear.context, timeout=20)
            conn.request("POST", "/v2/file", data, {**self.ear.headers("POST", "/v2/file", data), "Kovan-Digest": hashlib.sha256(data).hexdigest()})
            self.assertIn(conn.getresponse().status, (400, 401))
            conn.close()
        self.assertEqual(self.ear.hear()[:2], wrong, "the right key with the purpose of the other")
        self.assertEqual(self.phone.ask("GET", "/v2/listen"), wrong)
        self.ear.purpose = listening.PURPOSE
        acts = Ear(self.tmp, self.phone.address, self.phone.fingerprint)
        acts.id, acts.key = self.phone.id, self.phone.key
        self.assertEqual(acts.hear()[:2], wrong, "the key that acts with the purpose of the other")
        self.assertEqual(self.ear.hear()[0], 200)

    def test_the_time_and_the_word_count_here_too(self):
        self.ear.ahead = 31_000
        status, body, _ = self.ear.hear()
        self.assertEqual((status, body["error"], abs(body["now_ms"] - time.time() * 1000) < 5_000), (401, "clock", True))
        self.ear.ahead = 0
        nonce = b64(secrets.token_bytes(16))
        self.assertEqual(self.ear.hear(nonce=nonce)[0], 200)
        self.assertEqual(self.ear.hear(nonce=nonce)[1]["error"], "repeated")
        self.assertEqual(self.ear.hear(at=self.line.gate.started - 1)[1]["error"], "repeated")

    def test_whoever_holds_this_key_cannot_shut_the_other_one_out(self):
        now = int(time.time() * 1000)
        self.line.gate.words[self.phone.id] = {str(n): now for n in range(signed.NONCES_MAX)}
        self.assertEqual(self.ear.hear()[1]["error"], "repeated")
        self.assertEqual(self.phone.ask("GET", "/v2/agents")[0], 200)

    def test_how_it_ends(self):
        def ends(how, word="unauthorized"):
            turn = self.ear.hear()[1]["turn"]
            listening.HOLD_S = 20
            call, got = self.later(turn=turn)
            time.sleep(0.5)
            begun = time.monotonic()
            how()
            call.join(10)
            self.assertLess(time.monotonic() - begun, 4, "the open line hears of it")
            self.assertEqual(got[0][:2], (401, {"version": 2, "error": word}))
            self.assertEqual(self.ear.hear()[1]["error"], word)
        ends(lambda: self.assertEqual(self.phone.ask("POST", "/v2/listen/off", {}), (200, {"version": 2, "listens": False})))
        self.ear = self.listens(self.phone)
        with contextlib.redirect_stdout(io.StringIO()):
            ends(lambda: self.assertEqual(cli.main(["--state-dir", str(self.phones), "revoke", "--listening", self.phone.id]), 0))
            self.assertEqual(self.phone.ask("GET", "/v2/agents")[0], 200, "it stays paired")
            old, self.ear = self.ear, self.listens(self.phone)
            self.assertEqual(old.hear()[1]["error"], "unauthorized", "a new key takes the place of the old one")
            ends(lambda: self.assertEqual(cli.main(["--state-dir", str(self.phones), "revoke", self.phone.id]), 0))
        self.assertNotIn(self.ear.public, (self.phones / "store.json").read_text() if (self.phones / "store.json").exists() else "")

    def test_the_newer_call_ends_the_older(self):
        turn = self.ear.hear()[1]["turn"]
        listening.HOLD_S = 6
        first, got = self.later(turn=turn)
        time.sleep(0.5)
        second, also = self.later(turn=turn)
        first.join(3)
        self.assertFalse(first.is_alive(), "it holds its place no longer")
        self.assertEqual(got, [], "and hears nothing")
        self.assertEqual(len(self.line.lines), 1)
        second.join(10)
        self.assertEqual(also[0][:2], (200, {"turn": turn, "waits": 0}))
        self.assertEqual(self.line.lines, {})

    def test_a_phone_that_hangs_up_leaves_its_place(self):
        turn = self.ear.hear()[1]["turn"]
        listening.HOLD_S = 60
        target = f"/v2/listen?turn={turn}"
        conn = http.client.HTTPSConnection(*self.ear.address, context=self.ear.context, timeout=20)
        conn.request("GET", target, headers=self.ear.headers("GET", target))
        end = time.monotonic() + 5
        while not self.line.lines and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual(len(self.line.lines), 1)
        conn.sock.close()
        conn.close()
        end = time.monotonic() + 5
        while self.line.lines and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual(self.line.lines, {})

    def test_not_too_many_and_not_too_often(self):
        listening.LINES = 1
        self.addCleanup(setattr, listening, "LINES", 8)
        other = self.listens(self.paired())
        turn = self.ear.hear()[1]["turn"]
        call, got = self.later(turn=turn)
        time.sleep(0.5)
        self.assertEqual(other.hear(turn)[:2], (503, {"version": 2, "error": "busy", "why": "full"}))
        call.join(10)
        self.assertEqual(got[0][0], 200)
        self.assertEqual(other.hear()[0], 200)
        listening.CALLS = 3
        self.line.calls.clear()
        self.assertEqual([self.ear.hear()[0] for _ in range(4)], [200, 200, 200, 429])
        self.assertEqual(other.hear()[0], 200, "each phone for itself")

    def test_who_stopped_at_an_error_does_not_wait(self):
        """One digit cannot say two things."""
        real = self.line.who.look
        self.line.who.look = lambda: {**real(), "1.1": {"kind": "stopped"}}
        self.line.who.long = lambda name, its=self.line.who.long: name == "1.1" or its(name)
        time.sleep(0.5)
        self.assertEqual(self.ear.hear()[1]["waits"], 0)
        self.agent(test_ask.bash("x"))
        self.question()
        turn, end = None, time.monotonic() + 20
        while (now := self.ear.hear(turn)[1])["waits"] == 0 and time.monotonic() < end:
            turn = now["turn"]
        self.assertEqual(now["waits"], 1, "a question behind it comes through")

    def test_nobody_listens_and_nobody_is_asked(self):
        self.ear.hear()
        time.sleep(0.5)
        asked, real = [], self.line.who.look
        self.line.who.look = lambda: asked.append(1) or real()
        time.sleep(0.6)
        self.assertEqual(asked, [])

    def test_what_was_known_before_a_pause_is_not_told(self):
        """Somebody waited, and she was answered while no phone listened. The next call hears how it is, not how it was."""
        who = self.agent(test_ask.bash("x"))
        q, turn, end = self.question(), None, time.monotonic() + 20
        while (now := self.ear.hear(turn)[1])["waits"] == 0 and time.monotonic() < end:
            turn = now["turn"]
        self.assertEqual(now["waits"], 1)
        time.sleep(0.5)   # the last look is over, and nobody listens
        self.assertEqual(self.answer(who, q["hash"], 2), self.SENT)
        with self.line.news:
            self.assertEqual((self.line.lines, self.line.waits), ({}, 1))
            self.line.over = True   # its own watch stands still: only the call itself can look
            self.line.news.notify_all()
        time.sleep(0.3)
        self.line.over = False
        self.assertEqual(self.ear.hear()[1]["waits"], 0)

    def test_a_kovan_that_does_not_answer(self):
        """The phone is told that this is not a matter of places: it asks again, and need not name another phone."""
        self.ear.hear()
        time.sleep(0.5)
        real = self.line.who.look

        def silent():
            raise KovanError("kovan: tmux client timed out")
        self.line.who.look, self.line.seen = silent, float("-inf")
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(self.ear.hear()[:2], (503, {"version": 2, "error": "busy", "why": "late"}))
        self.line.who.look = real
        self.assertEqual(self.ear.hear()[0], 200)

    def test_a_kovan_that_falls_silent_while_a_call_waits(self):
        """What was known before is not said as if it were heard now. A pause that is shorter ends no call."""
        def silent():
            raise KovanError("kovan: tmux client timed out")
        turn, real = self.ear.hear()[1]["turn"], self.line.who.look
        self.addCleanup(setattr, listening, "SILENT_S", listening.SILENT_S)
        listening.HOLD_S, listening.SILENT_S = 3, 1.5
        with contextlib.redirect_stderr(io.StringIO()):
            call, got = self.later(turn=turn)
            time.sleep(0.4)
            self.line.who.look = silent
            time.sleep(0.6)
            self.line.who.look = real
            call.join(20)
            self.assertEqual(got[0][:2], (200, {"turn": turn, "waits": 0}))
            listening.HOLD_S = 8
            call, got = self.later(turn=turn)
            time.sleep(0.4)
            self.line.who.look = silent
            call.join(20)
        self.assertEqual(got[0][:2], (503, {"version": 2, "error": "busy", "why": "late"}))

    def test_what_the_person_sees_at_the_computer(self):
        self.assertIn(f"kovan-app revoke --listening {self.phone.id}", self.said)
        self.assertIn("My iPhone", self.said)
        self.ear.hear()
        with contextlib.redirect_stdout(io.StringIO()) as said:
            cli.main(["--state-dir", str(self.phones), "devices"])
            cli.main(["--state-dir", str(self.phones), "devices", "--json"])
        self.assertRegex(said.getvalue(), r"listens since \d{4}-\d\d-\d\d \d\d:\d\d.*last heard \d{4}")
        self.assertNotIn(self.ear.public, said.getvalue())

    def test_listening_is_no_sign_of_life(self):
        before = self.store.phone(self.phone.id)["last_seen_ms"]
        real, self.store.clock = self.store.clock, lambda: before + 600_000
        self.addCleanup(setattr, self.store, "clock", real)
        self.ear.hear()
        its = self.store.phone(self.phone.id)
        self.assertEqual((its["last_seen_ms"], its["listens"]["heard_ms"]), (before, before + 600_000))

    @unittest.skipIf(os.getuid() == 0, "NOT RUN: root writes everywhere")
    def test_a_full_disk_does_not_make_it_deaf(self):
        """That it was heard cannot be written down. It is answered all the same, and the owner is told once."""
        self.addCleanup(os.chmod, self.phones, 0o700)
        os.chmod(self.phones, 0o500)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            for _ in range(3):
                status, body, _ = self.ear.hear()
                self.assertEqual((status, body.get("waits")), (200, 0))
        self.assertEqual(said.getvalue().count("nothing can be written"), 1)
        self.assertIsNone(self.line.store.devices()[0]["listens"]["heard_ms"])
        os.chmod(self.phones, 0o700)
        self.ear.hear()
        self.assertIsNotNone(self.line.store.devices()[0]["listens"]["heard_ms"], "there is room again")

    def test_what_is_no_key(self):
        for wrong in (None, "", 7, self.ear.public[:-2], b64(b"\x04" + bytes(64)), self.phone.public):
            self.assertEqual(self.phone.ask("POST", "/v2/listen/on", {"listen_key": wrong}), (400, {"version": 2, "error": "bad_request"}), wrong)
        self.assertEqual(self.ear.hear()[0], 200, "the one that was there stays")
        # The same key with its last sign written in another way: the two bits behind the last byte are nobody's.
        signs = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        own = self.phone.public
        for sign in signs:
            again = own[:-1] + sign
            if signed.raw(again) == signed.raw(own):
                self.assertEqual(self.phone.ask("POST", "/v2/listen/on", {"listen_key": again})[0], 400, sign)

    def test_a_longer_path_takes_no_alerts_away(self):
        """What ends with "off" is not yet the switch of Apple's alerts."""
        with self.server.alerts._open() as data:
            data[self.phone.id] = {"address": "0f" * 32, "key": "x", "key_id": "y"}
        for path in ("/v2/alerts/listen/off", "/v2/alerts/whatever", "/v2/alerts/off/off", "/v2/listen/whatever", "/v2/listen/on/off"):
            self.assertEqual(self.phone.ask("POST", path, {})[0], 404, path)
        self.assertEqual(self.phone.ask("POST", "/v2/listen/off", {})[0], 200)
        self.assertIn(self.phone.id, json.loads((self.phones / "alerts.json").read_text()))


if __name__ == "__main__":
    unittest.main()
