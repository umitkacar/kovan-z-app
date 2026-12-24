"""One line for many calls: what far from home takes longer than the answer is the handshake. Real host, real TLS, real signatures."""

import contextlib
import http.client
import io
import json
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import cli  # noqa: E402
from kovan_app import http as host


class LineStaysOpen(test_terminal.Live):
    def setUp(self):
        super().setUp()
        self.line = http.client.HTTPSConnection(*self.phone.address, context=self.phone.context, timeout=20)
        self.addCleanup(self.line.close)
        self.line.auto_open = 0   # one line, and never a second one without a word
        self.line.connect()

    def call(self, target="/v2/check", headers=None, body=None, method="GET"):
        self.line.request(method, target, body, headers or self.phone.headers(method, target, body or b""))
        reply = self.line.getresponse()
        return reply.status, json.loads(reply.read())

    def ended(self, within=3.0):
        """Whether the host has ended this line."""
        self.line.sock.settimeout(within)
        try:
            return self.line.sock.recv(1) == b""
        except ConnectionResetError:   # what it had not read any more
            return True
        except TimeoutError:
            return False

    def test_many_calls_and_one_handshake(self):
        for target in ("/v2/check", "/v2/agents", "/v2/happened", "/v2/machines", "/v2/nothing", "/v2/agents"):
            self.assertEqual(self.call(target)[0], 404 if target == "/v2/nothing" else 200, target)
        self.assertFalse(self.ended(0.5))

    def test_whoever_does_not_prove_itself_has_no_line_left(self):
        good = self.phone.headers("GET", "/v2/check")
        self.assertEqual(self.call(headers=good)[0], 200)
        self.assertEqual(self.call(headers=good), (401, {"version": 2, "error": "repeated"}), "each call on the line is judged like a first one")
        self.assertTrue(self.ended())

    def test_a_phone_that_is_taken_off_has_no_line_either(self):
        self.assertEqual(self.call()[0], 200)
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store.dir), "revoke", self.phone.id]), 0)
        self.assertEqual(self.call(), (401, {"version": 2, "error": "unauthorized"}))
        self.assertTrue(self.ended())

    def test_a_quiet_line_ends_and_gives_its_place_back(self):
        self.addCleanup(setattr, host, "KEPT_S", host.KEPT_S)
        host.KEPT_S = 1
        self.assertEqual(self.call()[0], 200)
        self.assertFalse(self.ended(0.4))
        self.assertTrue(self.ended(4))
        guests, until = self.server.RequestHandlerClass.guests, time.monotonic() + 5
        while guests.lines and time.monotonic() < until:
            time.sleep(0.05)
        self.assertEqual(guests.lines, {})

    def test_a_call_that_has_begun_keeps_the_longer_time(self):
        self.addCleanup(setattr, host, "KEPT_S", host.KEPT_S)
        host.KEPT_S = 1
        self.assertEqual(self.call()[0], 200)
        words = "GET /v2/check HTTP/1.1\r\nHost: x\r\n" + "".join(f"{k}: {v}\r\n" for k, v in self.phone.headers("GET", "/v2/check").items())
        self.line.sock.sendall(words[:40].encode())
        body = json.dumps({"id": "x"}).encode()   # and one whose body comes late
        time.sleep(0.3)
        self.line.sock.sendall((words[40:] + "\r\n").encode())
        reply = http.client.HTTPResponse(self.line.sock)
        reply.begin()
        self.assertEqual((reply.status, json.loads(reply.read())["version"]), (200, 2))
        head = "POST /v2/stop HTTP/1.1\r\nHost: x\r\n" + f"Content-Length: {len(body)}\r\n" + "".join(
            f"{k}: {v}\r\n" for k, v in self.phone.headers("POST", "/v2/stop", body).items()) + "\r\n"
        self.line.sock.sendall(head.encode())
        time.sleep(1.6)
        self.line.sock.sendall(body)
        reply = http.client.HTTPResponse(self.line.sock)
        reply.begin()
        self.assertEqual((reply.status, json.loads(reply.read())["error"]), (400, "bad_request"))

    def test_what_stands_behind_a_reading_is_no_second_call(self):
        """A reading with a body: nobody here sends one, and its body must not be taken for the next call."""
        self.assertEqual(self.call(body=b"GET /v2/check HTTP/1.1\r\n\r\n", headers=self.phone.headers("GET", "/v2/check"))[0], 200)
        self.assertTrue(self.ended())

    def test_a_phone_that_wants_no_second_call(self):
        self.assertEqual(self.call(headers={**self.phone.headers("GET", "/v2/check"), "Connection": "close"})[0], 200)
        self.assertTrue(self.ended())


if __name__ == "__main__":
    unittest.main()
