"""Who may say no to a phone. One that hears "unauthorized" throws its key and its pairing away, so a computer that cannot tell
must not say it. Real keys, the system's openssl, and programs in its place that fail as it can fail."""

import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import signed, tls  # noqa: E402

REAL = tls.openssl()


def in_place_of_openssl(test, folder: Path, script: str) -> None:
    program = folder / "openssl"
    program.write_text("#!/bin/sh\n" + script)
    program.chmod(0o755)
    test.addCleanup(setattr, tls, "OPENSSL_CANDIDATES", tls.OPENSSL_CANDIDATES)
    tls.OPENSSL_CANDIDATES = (str(program),)


class Verified(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.tmp = Path(holder.name)
        key = self.tmp / "key"
        subprocess.run([REAL, "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", str(key)], check=True, capture_output=True)
        self.point = subprocess.run([REAL, "ec", "-in", str(key), "-pubout", "-outform", "DER"], check=True, capture_output=True).stdout[-65:]
        self.good = subprocess.run([REAL, "dgst", "-sha256", "-sign", str(key)], input=b"text", check=True, capture_output=True).stdout

    def test_yes_and_no(self):
        self.assertTrue(signed.verify(self.point, b"text", self.good))
        for text, signature in ((b"other", self.good), (b"text", self.good[:40]), (b"text", b"rubbish"), (b"text", b""),
                                (b"text", signed.KNOWN[2])):
            with self.subTest(text=text, signature=signature[:8]):
                self.assertFalse(signed.verify(self.point, text, signature))

    def test_an_openssl_that_cannot_say_yes_says_nothing(self):
        for name, script in (("ends with 1, as for a wrong signature", "exit 1\n"), ("is killed", "kill -9 $$\n"),
                             ("says yes to nobody", "echo 'Verification failure'; exit 1\n")):
            with self.subTest(name):
                in_place_of_openssl(self, self.tmp, script)
                for signature in (self.good, b"rubbish"):
                    self.assertRaises(signed.Unsure, signed.verify, self.point, b"text", signature)

    def test_no_openssl_and_no_room_for_a_process(self):
        self.addCleanup(setattr, tls, "OPENSSL_CANDIDATES", tls.OPENSSL_CANDIDATES)
        path, os.environ["PATH"] = os.environ["PATH"], str(self.tmp)
        self.addCleanup(os.environ.__setitem__, "PATH", path)
        tls.OPENSSL_CANDIDATES = ()
        self.assertRaises(signed.Unsure, signed.verify, self.point, b"text", self.good)
        in_place_of_openssl(self, self.tmp, "exit 0\n")
        (self.tmp / "openssl").write_bytes(b"\x7fELF that no system can run")
        self.assertRaises(signed.Unsure, signed.verify, self.point, b"text", self.good)

    def test_a_fault_of_one_moment(self):
        """It fails once and is well again: the good signature is good, and the wrong one is wrong."""
        in_place_of_openssl(self, self.tmp, f'if [ ! -e "{self.tmp}/once" ]; then touch "{self.tmp}/once"; exit 1; fi\nexec "{REAL}" "$@"\n')
        self.assertTrue(signed.verify(self.point, b"text", self.good))
        (self.tmp / "once").unlink()
        self.assertFalse(signed.verify(self.point, b"other", self.good))

    def test_nothing_stays_open(self):
        before = len(os.listdir("/dev/fd"))
        for text in (b"text", b"other"):
            signed.verify(self.point, text, self.good)
        in_place_of_openssl(self, self.tmp, "exit 1\n")
        self.assertRaises(signed.Unsure, signed.verify, self.point, b"text", self.good)
        self.assertEqual(len(os.listdir("/dev/fd")), before)


class Told(test_terminal.Live):
    def test_a_phone_keeps_its_place_while_the_computer_cannot_check(self):
        self.pane("work", "exec cat")
        self.assertEqual(self.phone.ask("GET", "/v2/agents")[0], 200)
        candidates = tls.OPENSSL_CANDIDATES
        in_place_of_openssl(self, self.tmp, "exit 1\n")
        for method, path, body in (("GET", "/v2/agents", None), ("POST", "/v2/stop", {"id": "x"}), ("GET", "/v2/check", None)):
            self.assertEqual(self.phone.ask(method, path, body), (503, {"version": 2, "error": "busy"}), path)
        tls.OPENSSL_CANDIDATES = candidates
        self.assertEqual(self.phone.ask("GET", "/v2/agents")[0], 200, "the same phone, with the same key")
        stranger = type(self.phone)(self.tmp, self.server.server_address, self.phone.fingerprint)
        stranger.id = self.phone.id   # another key for the same name
        self.assertEqual(stranger.ask("GET", "/v2/agents"), (401, {"version": 2, "error": "unauthorized"}))
        self.store.revoke(self.phone.id)
        self.assertEqual(self.phone.ask("GET", "/v2/agents"), (401, {"version": 2, "error": "unauthorized"}))


if __name__ == "__main__":
    unittest.main()
