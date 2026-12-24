"""Two computers and one phone, on two real KOVANs. The phone is as careless as can be: it uses one key for both. Even then
nothing that was signed for one computer works at the other, and nothing of one is seen at the other."""

import contextlib
import io
import json
import subprocess
import sys
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import cli, tls  # noqa: E402
from kovan_app.http import make_server, serve_in_thread  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402
from kovan_app.store import Store  # noqa: E402

UNKNOWN = (401, {"version": 2, "error": "unauthorized"})


class Side:
    """One computer as this phone knows it."""


class TwoHosts(test_terminal.Live):
    def setUp(self):
        super().setUp()
        self.a = Side()
        self.a.sock, self.a.store, self.a.server, self.a.phone = self.sock, self.store, self.server, self.phone
        self.b = Side()
        self.b.sock = str(self.tmp / "other")
        self.addCleanup(self.on, self.b, "kill-server")
        folder = self.tmp / "phones-of-b"
        folder.mkdir(mode=0o700)
        cert, key = tls.ensure_certificate(folder)
        self.b.store = Store(folder)
        self.b.server = make_server("127.0.0.1", 0, self.b.store, Kovan(test_terminal.KOVAN, socket=self.b.sock), tls.server_context(cert, key),
                                    "test-mac", tls.fingerprint(cert))   # both computers have the same name
        serve_in_thread(self.b.server)
        self.addCleanup(self.b.server.server_close)
        self.addCleanup(self.b.server.shutdown)
        self.b.phone = self.known_at(self.b, self.a.phone)
        for side in (self.a, self.b):   # the same session and the same pane on both
            self.on(side, "new-session", "-d", "-s", "main", "-x", "100", "-y", "30", f"exec cat > {self.tmp}/typed-{'a' if side is self.a else 'b'}")

    def on(self, side, *args):
        return subprocess.run([str(test_terminal.core_path(test_terminal.KOVAN)), "-f", "/dev/null", "-S", side.sock, *args], capture_output=True,
                              text=True, timeout=20).stdout.rstrip("\n")

    def known_at(self, side, phone):
        """The phone, paired with this computer by the key that it has already."""
        its = object.__new__(test_terminal.Phone)
        its.__dict__.update(phone.__dict__, address=side.server.server_address, fingerprint=side.server.RequestHandlerClass.gate.fingerprint, id=None)
        code, _ = side.store.new_code()
        claim = {"code": code, "device_name": "My iPhone", "key": phone.public}
        status, body = its.ask("POST", "/v2/pair", claim)
        self.assertEqual(status, 202, body)
        side.store.answer(code, True)
        its.id = its.ask("POST", "/v2/pair", {"code": code, "claim": body["claim"]}, headers={})[1]["device_id"]
        return its

    def panes(self, side):
        status, body = side.phone.ask("GET", "/v2/agents")
        self.assertEqual(status, 200, body)
        return [p["reach"] for s in body["data"]["sessions"] for p in s["panes"]]

    def typed(self):
        return [(self.tmp / f"typed-{n}").read_bytes() for n in "ab"]

    def test_what_was_signed_for_one_is_nothing_to_the_other(self):
        a, b = self.a.phone, self.b.phone
        reach, = self.panes(self.a)
        for method, path, body in (("GET", "/v2/agents", None), ("POST", "/v2/agents/close", {
                "id": str(uuid.uuid4()), "pin": reach["pin"], "process": reach["process"], "moment": "0" * 16})):
            data = b"" if body is None else json.dumps(body).encode()
            for its in (a.id, b.id):   # also under the name by which the other one knows this very key
                self.assertEqual(b.ask(method, path, body, headers={**a.headers(method, path, data), "Kovan-Device": its}), UNKNOWN)
        self.assertEqual(b.ask("GET", "/v2/agents")[0], 200, "and signed for it the same call is good")

    def test_a_pane_of_one_is_none_of_the_other(self):
        first, second = self.panes(self.a), self.panes(self.b)
        self.assertEqual((len(first), len(second)), (1, 1))
        self.assertNotEqual((first[0]["pin"], first[0]["process"]), (second[0]["pin"], second[0]["process"]))
        body = {"id": str(uuid.uuid4()), "pin": first[0]["pin"], "process": first[0]["process"], "text": "for the first one"}
        status, said = self.b.phone.ask("POST", "/v2/say", body)
        self.assertEqual((status, said["error"] in ("agent_ended", "changed")), (409, True), said)
        self.assertEqual(self.typed(), [b"", b""])

    def test_one_takes_the_phone_off_and_the_other_does_not_mind(self):
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.a.store.dir), "revoke", self.a.phone.id]), 0)
        self.assertEqual(self.a.phone.ask("GET", "/v2/agents"), UNKNOWN)
        self.assertEqual(self.b.phone.ask("GET", "/v2/agents")[0], 200)


if __name__ == "__main__":
    unittest.main()
