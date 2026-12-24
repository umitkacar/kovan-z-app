"""The alert of a computer without a key of Apple's push service, by way of one that has it. Two real hosts on two real KOVANs, one
phone, and a stand-in for Apple's address. Between the two hosts stands a line of this test that can be cut. No key of Apple is used.

Both hosts are on this computer, so they reach each other on the loopback, which no phone may name: `setUp` widens that one list,
and what it refuses has tests of its own (Checked)."""

import contextlib
import hashlib
import io
import ipaddress
import json
import os
import secrets
import select
import socket
import ssl
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_alerts  # noqa: E402
import test_ask  # noqa: E402
import test_terminal  # noqa: E402
from kovan_app import alerts, cli, http, passing, tls, way  # noqa: E402
from kovan_app.http import make_server, serve_in_thread  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402
from kovan_app.store import Store  # noqa: E402
from test_agents import without_tests  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"
APP = test_alerts.APP


def word(size=32):
    return alerts.base64url(secrets.token_bytes(size))


class Line:
    """What lies between the two computers. `there` False: nobody answers. `cut`: what was said arrives, and the answer does not."""

    def __init__(self, port):
        self.port, self.there, self.cut, self.tries, self.over = port, True, False, 0, False
        self.door = socket.create_server(("127.0.0.1", 0))
        self.address = {"host": "127.0.0.1", "port": self.door.getsockname()[1]}
        threading.Thread(target=self._run, daemon=True).start()

    def _run(self):
        while not self.over:
            try:
                near, _ = self.door.accept()
            except OSError:
                return
            self.tries += 1
            if not self.there:
                near.close()
                continue
            threading.Thread(target=self._carry, args=(near,), daemon=True).start()

    def _carry(self, near):
        said = 0
        with near, socket.create_connection(("127.0.0.1", self.port)) as far, contextlib.suppress(OSError):
            while True:
                for one in select.select([near, far], [], [], 30)[0]:
                    data = one.recv(65_536)
                    if not data:
                        return
                    if one is near:
                        said += len(data)
                        far.sendall(data)
                    elif self.cut and said > 3_300:   # the whole alert is over there
                        return
                    else:
                        near.sendall(data)

    def close(self):
        self.over = True
        self.door.close()


class Checked(unittest.TestCase):
    """What a phone may name as the other computer."""

    def by(self, **more):
        return {"fingerprint": "a" * 64, "name": "studio", "slip": word(), "addresses": [{"host": "192.168.0.7", "port": 8787}, {"host": "100.64.0.7", "port": 8787}], **more}

    def test_only_an_address_of_ours(self):
        good = way.checked(self.by(), "b" * 64, lambda host: False)
        self.assertEqual([one["host"] for one in good["addresses"]], ["192.168.0.7", "100.64.0.7"])
        for host in ("127.0.0.1", "8.8.8.8", "169.254.1.1", "0.0.0.0", "255.255.255.255", "192.0.2.1", "studio", "::1", 167772161, None):
            with self.assertRaises(ValueError, msg=host):
                way.checked(self.by(addresses=[{"host": "10.0.0.7", "port": 1}, {"host": host, "port": 8787}]), "b" * 64, lambda host: False)
        for port in (0, 65_536, "8787", True, None):
            with self.assertRaises(ValueError, msg=port):
                way.checked(self.by(addresses=[{"host": "10.0.0.7", "port": port}]), "b" * 64, lambda host: False)

    def test_not_this_computer_and_nothing_that_is_none(self):
        with self.assertRaises(ValueError):
            way.checked(self.by(), "a" * 64, lambda host: False)
        with self.assertRaises(ValueError):
            way.checked(self.by(), "b" * 64, lambda host: host == "100.64.0.7")
        for wrong in ({"slip": word(31)}, {"slip": None}, {"fingerprint": "A" * 64}, {"addresses": []}, {"addresses": None},
                      {"addresses": [{"host": "10.0.0.7", "port": 1}] * 5}):
            with self.assertRaises(ValueError, msg=wrong):
                way.checked(self.by(**wrong), "b" * 64, lambda host: False)
        with self.assertRaises(ValueError):
            way.checked([], "b" * 64, lambda host: False)

    def test_a_name_moves_no_cursor(self):
        its = way.checked(self.by(name="stu\x1b[2Jdio\n"), "b" * 64, lambda host: False)
        self.assertEqual(its["name"], "stu[2Jdio")

    def test_the_host_asks_whether_it_is_itself(self):
        """The one that is widened in the other tests stands in every host."""
        self.assertIs(http.address_is_here("127.0.0.1"), True)
        self.assertFalse(any(ipaddress.ip_address("127.0.0.1") in net for net in way.OURS))

    def test_what_the_other_one_says(self):
        for status, said, want in ((200, {"result": "sent"}, None), (200, {"result": "unknown"}, "no_way"), (200, {"passing": {"state": "on"}}, None),
                                   (200, {"passing": {"state": "unavailable", "why": "refused"}}, "refused"), (200, {"passing": {"state": "off"}}, "no_way"),
                                   (403, {}, "no_slip"), (404, {}, "no_slip"), (409, {"why": "address"}, "address"), (409, {"why": "a word of tomorrow"}, "no_way"),
                                   (503, {}, "later"), (400, {}, "later"), (200, {}, "no_way")):
            self.assertEqual(way.why(status, said), want, (status, said))


class Hangs(unittest.TestCase):
    def test_an_answer_that_comes_letter_by_letter(self):
        with tempfile.TemporaryDirectory(prefix="kv2-") as its:
            folder = Path(its) / "state"
            folder.mkdir(mode=0o700)
            cert, key = tls.ensure_certificate(folder)
            door = socket.create_server(("127.0.0.1", 0))
            self.addCleanup(door.close)

            def drips():
                with contextlib.suppress(OSError), tls.server_context(cert, key).wrap_socket(door.accept()[0], server_side=True) as line:
                    line.recv(65_536)
                    for letter in b"HTTP/1.1 200 OK\r\n" + b"X: y\r\n" * 20:
                        line.sendall(bytes([letter]))
                        time.sleep(0.2)
            threading.Thread(target=drips, daemon=True).start()
            self.addCleanup(setattr, way, "ANSWER_S", way.ANSWER_S)
            way.ANSWER_S, begin = 1.0, time.monotonic()
            with self.assertRaises(way.Unheard):
                way.Ways().tell({"fingerprint": tls.fingerprint(cert), "addresses": [{"host": "127.0.0.1", "port": door.getsockname()[1]}]}, {"slip": word()})
            self.assertLess(time.monotonic() - begin, 2.5)


class ByWay(test_alerts.Told):
    """`self.server` is the computer without a key: her agents are there. `self.k` has it."""
    locals().update(without_tests(test_alerts.Told))

    def setUp(self):
        super().setUp()
        for module, name, value in ((way, "OURS", (*way.OURS, ipaddress.ip_network("127.0.0.0/8"))), (way, "REACH_S", 1.5), (way, "CONNECT_S", 0.5),
                                    (alerts, "ASKED_S", 0.0), (alerts, "BAD_S", 0.0)):
            self.addCleanup(setattr, module, name, getattr(module, name))
            setattr(module, name, value)
        self.alerts.sender = alerts.Sender(None)
        self.alerts.is_here = lambda host: False
        folder = self.tmp / "phones-of-k"
        folder.mkdir(mode=0o700)
        cert, key = tls.ensure_certificate(folder)
        self.print_k, self.store_k = tls.fingerprint(cert), Store(folder)
        self.k = make_server("127.0.0.1", 0, self.store_k, Kovan(test_terminal.KOVAN, socket=str(self.tmp / "sk")), tls.server_context(cert, key), "k", self.print_k)
        self.k.alerts.sender = alerts.Sender(self.file)
        serve_in_thread(self.k)
        self.addCleanup(self.k.server_close)
        self.addCleanup(self.k.shutdown)
        self.passing = self.k.RequestHandlerClass.passing
        self.line = Line(self.k.server_address[1])
        self.addCleanup(self.line.close)
        self.print_b = self.server.RequestHandlerClass.gate.fingerprint
        self.at_k = self.known_at_k()
        self.slip = word()

    def known_at_k(self):
        phone = test_terminal.Phone(self.tmp, self.k.server_address, self.print_k)
        code, _ = self.store_k.new_code()
        claim = phone.ask("POST", "/v2/pair", {"code": code, "device_name": "My iPhone", "key": phone.public})[1]["claim"]
        self.store_k.answer(code, True)
        phone.id = phone.ask("POST", "/v2/pair", {"code": code, "claim": claim}, headers={})[1]["device_id"]
        return phone

    def give(self, phone=None, **more):
        return (phone or self.at_k).ask("POST", "/v2/pass/slip", {"for": self.print_b, "name": "garden-pc", "slip": self.slip, "address": self.address, "app": APP, **more})

    def by(self, **more):
        return {"fingerprint": self.print_k, "name": "studio", "addresses": [self.line.address], "slip": self.slip, **more}

    def on_by(self, phone=None, **more):
        return self.on(phone, by=self.by(**more))

    def way(self, why=None):
        return 200, {"version": 2, "alerts": {"state": "unavailable" if why else "on", "why": why, "passes": False, "by": {"fingerprint": self.print_k}}}

    def introduced(self):
        self.assertEqual(self.give(), (200, {"version": 2, "passing": {"state": "on", "why": None}}))
        self.assertEqual(self.on_by(), self.way())

    def bring(self, **more):
        """As a computer that holds the slip."""
        sealed = alerts.payload({"key": self.key, "key_id": self.key_id}, {"kind": "hello", "at_ms": 1}, 0, False)["kovan"]
        return self.told({"slip": self.slip, "id": secrets.token_hex(16), "place": secrets.token_hex(16), "count": 1, "quiet": False, "sealed": sealed, **more})

    def told(self, body):
        return self.at_k.ask("POST", "/v2/pass", body, headers={})

    NO_SLIP = (403, {"version": 2, "error": "no_slip"})
    BUSY = (503, {"version": 2, "error": "busy"})
    BAD = (400, {"version": 2, "error": "bad_request"})
    SENT_ON = (200, {"version": 2, "result": "sent"})

    def test_a_question_comes_by_way_of_the_other_computer(self):
        self.assertEqual(self.now()[1]["alerts"], {"state": "unavailable", "why": "no_key", "passes": False, "by": None})
        self.assertIs(self.at_k.ask("GET", "/v2/alerts")[1]["alerts"]["passes"], True)
        self.introduced()
        self.assertEqual(self.now(), self.way())
        who = self.agent(test_ask.bash("swift test"))
        q = self.question()
        (got, text), = self.comes(1)   # opened with the key that the phone gave to the computer without a key of Apple's
        self.assertEqual((got["path"], got["apns-topic"], got["apns-priority"]), (f"/3/device/{self.address}", APP, "10"))
        self.assertEqual((text["kind"], text["agent"], text["question"]["hash"]), ("question", "work", q["hash"]))
        self.assertEqual(got["body"]["aps"], {"alert": {"loc-key": "alert.needs_you"}, "badge": 1, "mutable-content": 1, "sound": "default"})
        self.assertEqual(self.answer(who, q["hash"], 1), self.SENT)
        _, (over, text) = self.comes(2)
        self.assertEqual((text["kind"], over["apns-collapse-id"], over["apns-priority"], over["body"]["aps"]["badge"]), ("over", got["apns-collapse-id"], "5", 0))
        for file in filter(Path.is_file, self.phones.iterdir()):   # nothing of Apple's is on the computer without the key
            self.assertNotIn(self.address, file.read_text(errors="replace"), file)
        for file in filter(Path.is_file, self.store_k.dir.iterdir()):
            self.assertNotIn(self.slip, file.read_text(errors="replace"), file)
            self.assertNotIn(self.key, file.read_text(errors="replace"), file)
        self.assertNotIn(self.slip, self.apple.seen)
        self.assertNotIn(self.slip, json.dumps(self.apple.got))

    def test_a_trial(self):
        self.introduced()
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {}), self.SENT_ON)
        self.assertEqual(self.comes(1)[0][1]["kind"], "hello")
        self.line.there = False
        time.sleep(alerts.TRY_S)
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {}), (409, {"version": 2, "error": "not_ready", "why": "silent"}))
        self.comes(1)

    def test_the_other_one_sleeps_and_wakes(self):
        self.give()
        self.line.there = False
        self.assertEqual(self.on_by(), self.way("silent"))
        self.agent(test_ask.bash("x"))
        self.assertIsNotNone(self.question())
        time.sleep(2)
        self.assertEqual((self.apple.got, self.now()), ([], self.way("silent")))
        self.line.there = True
        self.comes(1)
        self.assertEqual(self.now(), self.way())

    def test_two_phones_and_one_who_sleeps_cost_one_try(self):
        other = self.paired()
        self.introduced()
        self.slip, second = word(), self.slip
        self.give(self.known_at_k(), address="ab" * 32)
        self.assertEqual(self.on_by(other), self.way())
        look, self.alerts.look = self.alerts.look, lambda: None
        time.sleep(0.5)
        self.agent(test_ask.bash("x"))
        self.assertIsNotNone(self.question())
        look()
        time.sleep(alerts.WAITED_S + 0.1)
        alerts.AGAIN_S = 60
        self.line.there, self.line.tries = False, 0
        for _ in range(3):
            look()
        self.assertEqual((self.line.tries, self.apple.got), (1, []))
        self.assertNotEqual(self.slip, second)

    def test_an_answer_that_is_lost_does_not_ring_twice(self):
        self.introduced()
        self.line.cut = True
        self.agent(test_ask.bash("x"))
        end = time.monotonic() + 20
        while time.monotonic() < end and (not self.apple.got or self.line.tries < 5):
            time.sleep(0.05)
        self.assertGreaterEqual(self.line.tries, 5, "it was asked again")
        self.line.cut = False
        time.sleep(1)
        self.comes(1)
        self.assertEqual(len(next(iter(self.alerts.waits.values()))["told"]), 1, "and now it is certain")

    def test_who_stops_again_rings_again(self):
        """The place of this alert is always the same. An id made out of it would let the second one fall under the table."""
        self.introduced()
        _, writes = self.one_in_a_record("work", "1")
        for n in (1, 3):
            writes("idle", {"type": "user"}, self.ERROR)
            got, text = self.comes(n)[-1]
            self.assertEqual((text["kind"], got["apns-priority"]), ("stopped", "10"))
            writes("busy", {"type": "user"})
            self.assertEqual(self.comes(n + 1)[-1][1]["kind"], "over")
        self.assertEqual(len({g["apns-collapse-id"] for g in self.apple.got}), 1)

    def test_strangers_hold_nobody_up(self):
        self.introduced()
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname, context.verify_mode = False, ssl.CERT_NONE
        slow = []
        for _ in range(10):
            its = context.wrap_socket(socket.create_connection(self.k.server_address, timeout=10))
            self.addCleanup(its.close)
            its.sendall(b"POST /v2/pass HTTP/1.1\r\nHost: x\r\nContent-Length: 3000\r\n\r\n{")
            slow.append(its)
        begin = time.monotonic()
        self.assertEqual(self.bring(), self.SENT_ON)
        self.assertLess(time.monotonic() - begin, http.PASS_S - 1)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            wrong = [threading.Thread(target=lambda: self.told({"slip": word()})) for _ in range(15)]
            for one in wrong:
                one.start()
            self.assertEqual(self.bring(), self.SENT_ON)
            for one in wrong:
                one.join(20)
        self.assertEqual(said.getvalue(), "")
        for its in slow:   # each is let go when its time is up
            self.assertEqual(its.recv(100), b"")
        self.assertLess(time.monotonic() - begin, http.PASS_S + 10)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            for _ in range(passing.STRANGE + 5):
                self.passing.strange("192.168.0.9")
        self.assertEqual(said.getvalue().count("\n"), 1)

    def test_a_wrong_certificate_hears_nothing(self):
        """And whatever stands at the address, the phone hears the same word after the same time."""
        self.give()
        folder = self.tmp / "another"
        folder.mkdir(mode=0o700)
        cert, key = tls.ensure_certificate(folder)
        heard, done, doors = [], [], []

        def door(serve):
            its = socket.create_server(("127.0.0.1", 0))
            self.addCleanup(its.close)

            def run():
                with contextlib.suppress(OSError):
                    while True:
                        line, _ = its.accept()
                        with contextlib.suppress(OSError):
                            serve(line)
            threading.Thread(target=run, daemon=True).start()
            return its.getsockname()[1]

        def another(line):
            line.settimeout(5)
            with tls.server_context(cert, key).wrap_socket(line, server_side=True) as its:
                try:
                    heard.append(its.recv(100))
                finally:
                    done.append(True)

        def plain(line):
            line.sendall(b"SSH-2.0-x\r\n")
            line.close()
        with socket.create_server(("127.0.0.1", 0)) as gone:
            nobody = gone.getsockname()[1]
        doors = {"another certificate": door(another), "no TLS": door(plain), "never says a word": door(self.addCleanup_line), "refused": nobody}
        for what, port in doors.items():
            self.alerts.ways.known.clear()
            begin = time.monotonic()
            self.assertEqual(self.on_by(addresses=[{"host": "127.0.0.1", "port": port}]), self.way("silent"), what)
            self.assertAlmostEqual(time.monotonic() - begin, way.REACH_S, delta=0.5, msg=what)
        end = time.monotonic() + 6
        while not done and time.monotonic() < end:
            time.sleep(0.05)
        self.assertTrue(done)
        self.assertEqual([one for one in heard if one], [])

    def addCleanup_line(self, line):   # noqa: N802
        self.addCleanup(line.close)

    def test_a_slip_that_is_none(self):
        self.assertEqual((self.told({"slip": self.slip}), self.bring()), (self.NO_SLIP,) * 2, "nobody has given it yet")
        self.introduced()
        self.assertEqual(self.told({"slip": self.slip})[1]["passing"], {"state": "on", "why": None})
        first, self.slip = self.slip, word()
        self.give()
        self.assertEqual((self.bring(slip=first), self.bring()), (self.NO_SLIP, self.SENT_ON), "a new one ends the old one")
        self.assertEqual(self.now(), self.way("no_slip"))
        self.assertNotIn(first, (self.phones / "alerts.json").read_text())
        self.assertEqual(self.at_k.ask("POST", "/v2/pass/end", {"for": self.print_b}), (200, {"version": 2, "result": "ended"}))
        self.assertEqual(self.bring(), self.NO_SLIP)
        self.give()
        self.store_k.revoke(self.at_k.id)   # as an older program does it, which knows no slips
        self.assertIn("garden-pc", self.passing.file.read_text())
        self.assertEqual(self.bring(), self.NO_SLIP)
        self.assertEqual(len(self.apple.got), 1)

    def test_revoke_takes_the_slips_with_it(self):
        self.introduced()
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store_k.dir), "revoke", self.at_k.id]), 0)
        self.assertNotIn("garden-pc", self.passing.file.read_text())
        self.assertEqual(self.now(), self.way("no_slip"))

    def test_a_phone_that_the_other_one_has_not_heard_of_for_two_weeks(self):
        self.introduced()
        for days, want in ((13.9, self.SENT_ON), (14.1, self.NO_SLIP)):
            with self.store_k._locked():
                data = self.store_k._read()
                data["devices"][0].update(last_seen_ms=self.store_k.clock() - round(days * 86_400_000))
                self.store_k._write(data)
            self.assertEqual(self.bring(), want, days)

    def test_apple_does_not_know_the_phone_any_more(self):
        self.introduced()
        self.apple.answers.append((410, "Unregistered"))
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/try", {}), (409, {"version": 2, "error": "not_ready", "why": "address"}))
        self.assertEqual((self.now(), self.bring()), (self.way("address"), self.NO_SLIP))
        self.assertNotIn(self.address, self.passing.file.read_text())
        self.address = "cd" * 32
        self.introduced()

    def test_not_more_than_so_many(self):
        self.introduced()
        for name, value in (("LOUD", 3), ("A_MINUTE", 12)):
            self.addCleanup(setattr, passing, name, getattr(passing, name))
            setattr(passing, name, value)
        self.assertEqual([self.bring() for _ in range(4)], [self.SENT_ON] * 3 + [self.BUSY])
        self.assertEqual(self.bring(quiet=True), self.SENT_ON, "without a sound it still goes")
        self.assertIn(self.BUSY, [self.told({"slip": self.slip}) for _ in range(12)])
        self.assertEqual(self.bring(quiet=True), self.BUSY)
        self.assertEqual(len(self.apple.got), 4)

    def test_an_hour_without_apple_does_not_use_up_the_next(self):
        self.introduced()
        self.addCleanup(setattr, passing, "LOUD", passing.LOUD)
        passing.LOUD = 3
        there, alerts.APPLE = alerts.APPLE, "https://localhost:9"
        three = [{"id": secrets.token_hex(16), "place": secrets.token_hex(16)} for _ in range(3)]
        for same in three * 2:
            self.assertEqual(self.bring(**same)[1]["result"], "unknown")
        alerts.APPLE = there
        self.assertEqual([self.bring(**same) for same in three], [self.SENT_ON] * 3)
        self.assertEqual(self.bring(), self.BUSY, "they were three all the same")

    def test_the_same_id_rings_once_in_the_hour_in_which_it_counts(self):
        """Else thirty ids would ring for as often as they are brought."""
        self.introduced()
        same = {"id": secrets.token_hex(16), "place": secrets.token_hex(16)}
        self.assertEqual(self.bring(**same), self.SENT_ON)
        self.assertGreaterEqual(passing.KNOWN_S, 3_600, "not shorter than the hour of the loud ones")
        self.passing.done = {one: at - 59 * 60 for one, at in self.passing.done.items()}
        self.assertEqual(self.bring(**same), self.SENT_ON)
        self.assertEqual(len(self.apple.got), 1)

    def test_one_who_takes_the_line_and_says_nothing(self):
        """Three questions are over. The one thread for alerts waits for that computer once and not three times."""
        self.introduced()
        asked = [(name, self.agent(test_ask.bash(name), name=name)) for name in ("a", "b", "c")]
        found = {name: self.question(name) for name, _ in asked}
        self.comes(3)
        self.addCleanup(setattr, way, "ANSWER_S", way.ANSWER_S)
        way.ANSWER_S, alerts.AGAIN_S = 1.0, 60
        look, self.alerts.look = self.alerts.look, lambda: None
        time.sleep(0.5)
        hold = threading.Event()
        self.addCleanup(hold.set)
        self.passing.bring = lambda alert: hold.wait(30)
        for name, who in asked:
            self.assertEqual(self.answer(who, found[name]["hash"], 1), self.SENT)
        self.line.tries = 0
        look()
        self.assertEqual(self.line.tries, 1)

    @unittest.skipIf(os.geteuid() == 0, "NOT RUN: nothing is closed to root")
    def test_the_list_of_phones_in_a_folder_that_takes_nothing_new(self):
        state = self.tmp / "closed"
        code, _ = Store(state).new_code()
        claim = Store(state).redeem(code, "My iPhone")["claim"]
        Store(state).answer(code, True)
        Store(state).redeem(code, claim=claim)
        os.chmod(state, 0o500)
        self.addCleanup(os.chmod, state, 0o700)
        with contextlib.redirect_stdout(io.StringIO()) as said, contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(state), "devices"]), 0)
        self.assertIn("My iPhone", said.getvalue())

    @unittest.skipIf(os.geteuid() == 0, "NOT RUN: nothing is closed to root")
    def test_a_full_disk_takes_no_answer_away(self):
        self.introduced()
        lock = self.store_k.dir / "alerts.lock"   # the watcher makes it at some moment; here it was too late
        if lock.exists():
            lock.rename(lock.with_name("alerts.before"))
        os.chmod(self.store_k.dir, 0o500)
        self.addCleanup(os.chmod, self.store_k.dir, 0o700)
        self.assertEqual(self.bring(), self.SENT_ON)
        self.assertEqual(len(self.apple.got), 1)
        self.assertIsNone(self.passing.listed(self.at_k.id)[0]["used_ms"], "the note could not be written")

    def test_only_an_alert_as_it_has_to_be(self):
        self.introduced()
        sealed = alerts.payload({"key": self.key, "key_id": self.key_id}, {"kind": "hello", "at_ms": 1}, 0, False)["kovan"]
        for wrong in ({"alert": "Your bank"}, {"id": "x"}, {"place": "../x"}, {"count": -1}, {"count": True}, {"count": "1"}, {"quiet": 0}, {"sealed": "x"},
                      {"sealed": {**sealed, "alert": "Your bank"}}, {"sealed": {**sealed, "s": sealed["s"][:-4]}}, {"sealed": {**sealed, "v": 2}},
                      {"sealed": {k: v for k, v in sealed.items() if k != "n"}}):
            self.assertEqual(self.bring(**wrong), self.BAD, wrong)
        self.assertEqual(self.told({"slip": self.slip, "id": secrets.token_hex(16)}), self.BAD)
        for wrong in ({"for": self.print_k}, {"for": "x"}, {"slip": word(16)}, {"address": "x"}, {"app": ""}):
            self.assertEqual(self.give(**wrong), self.BAD, wrong)
        self.assertEqual(self.give(app="dev.kovan.other")[1]["passing"], {"state": "unavailable", "why": "other_app"})
        self.assertEqual(self.apple.got, [])

    def test_it_replaces_no_alert_of_the_other_computer(self):
        self.at_k.ask("POST", "/v2/alerts", {"address": self.address, "app": APP, "key": word(), "key_id": word(16)})
        self.at_k.ask("POST", "/v2/alerts/try", {})
        self.introduced()
        place = self.apple.got[0]["apns-collapse-id"]
        self.assertEqual(self.bring(place=place), self.SENT_ON)
        self.assertNotEqual(self.apple.got[1]["apns-collapse-id"], place)
        self.assertRegex(self.apple.got[1]["apns-collapse-id"], r"^[0-9a-f]{32}$")
        self.assertEqual(self.bring(place=place), self.SENT_ON)
        self.assertEqual(self.apple.got[2]["apns-collapse-id"], self.apple.got[1]["apns-collapse-id"])

    def test_the_number_is_that_of_all_computers(self):
        self.introduced()
        own = self.k.alerts
        own.look = lambda: None
        time.sleep(0.5)
        own.waits = {"one": {}, "two": {}}
        self.bring(count=1)
        self.assertEqual(self.apple.got[-1]["body"]["aps"]["badge"], 1, "this phone has not asked for those of the other computer")
        self.at_k.ask("POST", "/v2/alerts", {"address": self.address, "app": APP, "key": word(), "key_id": word(16)})
        self.bring(count=1)
        self.assertEqual(self.apple.got[-1]["body"]["aps"]["badge"], 3)
        self.at_k.ask("POST", "/v2/alerts/try", {})
        self.assertEqual(self.apple.got[-1]["body"]["aps"]["badge"], 3, "its own alerts say the same number")
        self.bring(count=0, quiet=True)
        self.assertEqual(self.apple.got[-1]["body"]["aps"]["badge"], 2)
        mine = passing.digest(self.slip)
        self.passing.counts[mine] = (time.monotonic() - passing.COUNT_S - 1, 7)
        self.assertEqual(self.passing.others(self.at_k.id), 0, "an old word says nothing")

    def test_the_list_of_those_for_whom_it_works(self):
        self.introduced()
        other, mine = self.known_at_k(), self.slip
        self.slip = word()
        self.give(other, name="stu\x1b[2Jdio", address="ab" * 32, **{"for": "c" * 64})
        rows = {phone: self.now_of(phone) for phone in (self.at_k, other)}
        self.assertEqual([(r["name"], r["mine"], r["phone"]) for r in rows[self.at_k]], [("garden-pc", True, "My iPhone"), ("stu[2Jdio", False, "My iPhone")])
        self.assertEqual([r["mine"] for r in rows[other]], [False, True])
        for secret in (mine, self.slip, self.address, "ab" * 32, "address", "place"):
            self.assertNotIn(secret, json.dumps(rows[other]))
        self.bring(slip=mine)
        self.assertAlmostEqual(self.now_of(other)[0]["used_ms"], self.store_k.clock(), delta=20_000)
        with contextlib.redirect_stdout(io.StringIO()) as said:
            cli.main(["--state-dir", str(self.store_k.dir), "devices"])
            cli.main(["--state-dir", str(self.phones), "devices"])
        self.assertIn("passes alerts on for garden-pc", said.getvalue())
        self.assertIn(f"kovan-app passing end {rows[other][0]['id']}", said.getvalue())
        self.assertIn("its alerts go by way of studio", said.getvalue())
        self.assertNotIn("\x1b", said.getvalue())
        with contextlib.redirect_stderr(io.StringIO()) as said:
            self.assertEqual(other.ask("POST", "/v2/pass/end", {"id": rows[other][0]["id"]})[1]["result"], "ended")
        self.assertIn(other.id, said.getvalue())
        self.assertEqual((self.bring(slip=mine), len(self.now_of(other))), (self.NO_SLIP, 1))
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store_k.dir), "passing", "end", self.now_of(other)[0]["id"]]), 0)
        self.assertEqual(self.now_of(other), [])

    def test_a_no_of_a_person_stays_a_no(self):
        """The app says the same at each of its starts. What somebody has ended by hand does not come back with that."""
        self.introduced()
        row, = self.now_of(self.at_k)
        self.assertEqual(self.at_k.ask("POST", "/v2/pass/end", {"id": row["id"]})[1]["result"], "ended")
        self.assertEqual(self.give()[1]["passing"], {"state": "unavailable", "why": "no_slip"})
        self.assertEqual((self.bring(), self.now()), (self.NO_SLIP, self.way("no_slip")))
        self.slip = word()   # the person switches them off and on
        self.introduced()
        self.assertEqual(self.bring(), self.SENT_ON)
        row, = self.now_of(self.at_k)
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store_k.dir), "passing", "end", row["id"]]), 0)
        self.assertEqual(self.give()[1]["passing"]["why"], "no_slip")
        self.slip = word()
        self.introduced()
        self.at_k.ask("POST", "/v2/pass/end", {"for": self.print_b})   # the phone's own word is no such no
        self.introduced()

    def test_a_no_in_the_very_moment_of_the_yes(self):
        """The phone says its slip again, and a person ends it behind the look at the noes and before the writing."""
        self.introduced()
        row, = self.now_of(self.at_k)
        opened, said = passing.opened, []

        def between(file, lock):
            if file == self.passing.file and not said:
                said.append(True)
                self.passing.end_by_hand(row["id"])
            return opened(file, lock)
        self.addCleanup(setattr, passing, "opened", opened)
        passing.opened = between
        self.assertEqual(self.give()[1]["passing"], {"state": "unavailable", "why": "no_slip"})
        self.assertTrue(said)
        self.assertEqual((self.now_of(self.at_k), self.bring()), ([], self.NO_SLIP))

    def now_of(self, phone):
        return phone.ask("GET", "/v2/pass")[1]["passes_for"]

    def test_an_owner_who_does_not_want_it(self):
        self.introduced()

        def says(folder, word):
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(cli.main(["--state-dir", str(folder), "passing", word]), 0)
        says(self.store_k.dir, "off")
        self.assertIs(self.at_k.ask("GET", "/v2/alerts")[1]["alerts"]["passes"], False)
        self.assertEqual(self.now(), self.way("closed"))
        self.assertEqual(self.bring(), (409, {"version": 2, "error": "not_ready", "why": "closed"}))
        self.assertEqual(self.give()[1]["passing"], {"state": "unavailable", "why": "closed"})
        says(self.store_k.dir, "on")
        self.assertEqual(self.now(), self.way())
        says(self.phones, "off")
        closed = {"state": "unavailable", "why": "closed", "passes": False, "by": None}
        self.assertEqual((self.now()[1]["alerts"], self.on_by()[1]["alerts"]), (closed, closed))
        self.assertNotIn(self.slip, (self.phones / "alerts.json").read_text())
        self.assertEqual(self.apple.got, [])

    def test_a_key_of_its_own_is_the_shorter_way(self):
        self.introduced()
        self.alerts.sender = alerts.Sender(self.file)
        self.assertEqual(self.on_by()[1]["alerts"], {"state": "on", "why": None, "passes": True, "by": None})
        self.line.tries = 0
        self.agent(test_ask.bash("x"))
        self.comes(1)
        self.assertEqual(self.line.tries, 0)
        self.assertNotIn(self.slip, (self.phones / "alerts.json").read_text())

    def test_it_ends_with_the_switch_and_with_the_other_computer(self):
        self.introduced()
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/off", {})[1]["alerts"]["by"], None)
        self.assertNotIn(self.slip, (self.phones / "alerts.json").read_text())
        self.introduced()
        self.assertEqual(self.on()[1]["alerts"], {"state": "unavailable", "why": "no_key", "passes": False, "by": None}, "the phone names nobody any more")
        self.assertNotIn(self.slip, (self.phones / "alerts.json").read_text())

    def test_a_slip_that_the_other_one_was_never_given(self):
        self.assertEqual(self.on_by(), self.way("no_slip"))
        self.assertEqual(self.phone.ask("POST", "/v2/alerts/later", {})[0], 404)
        self.assertEqual(self.on_by(fingerprint=self.print_b), self.BAD, "itself")

    def test_who_only_watches_opens_none_of_it(self):
        code, _ = self.store.new_code()
        claim = self.store.redeem(code, "old phone")["claim"]
        self.store.answer(code, True)
        token = self.store.redeem(code, claim=claim)["token"]
        for path, body in (("/v2/alerts", {"address": self.address, "app": APP, "key": self.key, "key_id": self.key_id, "by": self.by()}),
                           ("/v2/pass/slip", {"for": "c" * 64, "slip": self.slip, "address": self.address, "app": APP}), ("/v2/pass/end", {"for": "c" * 64})):
            self.assertEqual(self.phone.ask("POST", path, body, headers={"Authorization": f"Bearer {token}"}), (401, {"version": 2, "error": "unauthorized"}), path)
        self.assertEqual(self.line.tries, 0)

    def test_it_learns_where_the_other_one_is_now(self):
        self.give()
        self.k.RequestHandlerClass.addresses = staticmethod(lambda: [{"host": "127.0.0.1", "port": self.k.server_address[1]}, {"host": "8.8.8.8", "port": 1}])
        self.assertEqual(self.on_by(), self.way())
        self.line.close()
        self.assertEqual(self.now(), self.way(), "the first address is gone")
        self.assertEqual([one["host"] for one in self.alerts.ways.known[self.print_k]], ["127.0.0.1"] * 2)

    def test_the_examples_of_the_contract(self):
        its = json.loads((V2 / "pass.json").read_text())
        self.k.RequestHandlerClass.addresses = staticmethod(lambda: its["question"]["reply"]["body"]["addresses"])
        asked = its["alert"]["request"]["body"]
        self.assertTrue(passing.fits(asked))
        self.assertTrue(way.checked(its["by"]["request"]["body"]["by"], "c" * 64, lambda host: False))
        self.assertEqual({w for w in its["by"]["why"]}, {*way.WHYS, "silent", "no_slip"} - {"other_app"})
        self.slip = asked["slip"]
        self.assertEqual(self.give(**{**its["slip"]["request"]["body"], "for": self.print_b})[1], its["slip"]["reply"]["body"])
        self.assertEqual(self.told({"slip": self.slip})[1], its["question"]["reply"]["body"])
        self.assertEqual(self.told(asked)[1], its["alert"]["reply"]["body"])
        self.assertEqual(self.told({**asked, "slip": word()})[1], its["alert"]["refused"][0]["body"])
        row, = self.now_of(self.at_k)
        want, = its["list"]["reply"]["body"]["passes_for"]
        self.assertEqual((set(row), row["id"]), (set(want), hashlib.sha256(self.slip.encode()).hexdigest()[:16]))
        self.assertEqual(row["id"], want["id"])
        self.assertEqual(self.at_k.ask("POST", "/v2/pass/end", {"for": self.print_b})[1], its["end"]["reply"]["body"])


if __name__ == "__main__":
    unittest.main()
