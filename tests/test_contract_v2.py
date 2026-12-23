"""The vectors of contract 2 agree with themselves: the signed text, the key and the signature, read by the system's openssl.
And no refusal of the host is missing in them or in the contract."""
import ast
import base64
import hashlib
import json
import os
import pwd
import subprocess
import tempfile
import unittest
from pathlib import Path

V2 = Path(__file__).resolve().parent / "contract" / "v2"
# SubjectPublicKeyInfo of a P-256 key, up to the 65 bytes of the point.
SPKI = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d030107034200")


def raw(text):
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def verifies(point, text, signature):
    with tempfile.TemporaryDirectory(prefix="kv2-") as folder:
        der = base64.encodebytes(SPKI + point).decode()
        (Path(folder) / "key").write_text(f"-----BEGIN PUBLIC KEY-----\n{der}-----END PUBLIC KEY-----\n")
        (Path(folder) / "signature").write_bytes(signature)
        done = subprocess.run(["/usr/bin/openssl", "dgst", "-sha256", "-verify", f"{folder}/key", "-signature",
                               f"{folder}/signature"], input=text.encode(), capture_output=True, timeout=30)
        return done.returncode == 0


class ContractTwo(unittest.TestCase):
    def test_each_signed_request_is_what_the_text_says(self):
        v = json.loads((V2 / "signature.json").read_text())
        point = raw(v["public_key"])
        self.assertEqual((len(point), point[0], len(raw(v["nonce"]))), (65, 4, 16))
        for r in v["requests"]:
            with self.subTest(path=r["path"]):
                body = hashlib.sha256(r["body"].encode()).hexdigest()
                self.assertEqual(r["text"], "\n".join(["kovan-app-v2", v["fingerprint"], r["method"], r["path"], r["query"],
                                                      str(v["now_ms"]), v["nonce"], body]))
                self.assertTrue(verifies(point, r["text"], raw(r["signature"])))
                self.assertFalse(verifies(point, r["text"] + " ", raw(r["signature"])))

    def test_the_claim_is_signed_with_the_key_it_brings(self):
        v, claim = json.loads((V2 / "signature.json").read_text()), json.loads((V2 / "pair-claim.json").read_text())
        body = claim["signed"]["body"]
        self.assertEqual(json.loads(body), claim["request"]["body"])
        self.assertEqual(claim["signed"]["text"].split("\n")[2:4], ["POST", "/v2/pair"])
        self.assertEqual(claim["signed"]["text"].split("\n")[-1], hashlib.sha256(body.encode()).hexdigest())
        self.assertTrue(verifies(raw(json.loads(body)["key"]), claim["signed"]["text"], raw(claim["signed"]["signature"])))
        self.assertEqual(raw(json.loads(body)["key"]), raw(v["public_key"]))

    def test_every_refusal_of_the_host_is_in_the_contract_and_has_an_example(self):
        """A phone that does not know a word cannot do the right thing with it."""
        host, words = V2.parents[2] / "server" / "kovan_app", {"unauthorized"}

        def literal(node):
            if isinstance(node, ast.IfExp):
                return literal(node.body) | literal(node.orelse)
            return {node.value} if isinstance(node, ast.Constant) else set()
        for file, name, place in (("http.py", "_error2", 1), ("signed.py", "Refused", 0)):
            for node in ast.walk(ast.parse((host / file).read_text())):
                if isinstance(node, ast.Call) and getattr(node.func, "attr", getattr(node.func, "id", None)) == name:
                    words |= set().union(*map(literal, node.args[place:place + 1]))
        self.assertGreater(len(words), 15, "the host is written in another way now: this test sees nothing")
        page = (V2.parents[2] / "docs" / "contract-v2.md").read_text()
        examples = "".join(p.read_text() for p in V2.glob("*.json"))
        self.assertEqual([w for w in sorted(words) if f"{w}`" not in page], [], "not in the contract")
        self.assertEqual([w for w in sorted(words) if f'"error": "{w}"' not in examples], [], "no example")

    def test_no_personal_data(self):
        text = "".join(p.read_text() for p in V2.glob("*.json"))
        user = pwd.getpwuid(os.getuid()).pw_name
        for marker in (user, "/Users/", "/home/", "/tmp/"):
            self.assertNotIn(marker, text)


if __name__ == "__main__":
    unittest.main()
