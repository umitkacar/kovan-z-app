"""Files that an agent gives to the person: what is taken, from where, by whom, and how it goes again."""

import contextlib
import hashlib
import http.client
import io
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_say  # noqa: E402
import test_terminal  # noqa: E402
from kovan_app import given  # noqa: E402
from kovan_app.kovan import KovanError  # noqa: E402

V2 = Path(__file__).parent / "contract" / "v2"
PROGRAM = Path(__file__).parent.parent / "server" / "kovan-app"
PDF = b"%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF\n"
PNG = bytes.fromhex("89504e470d0a1a0a0000000d4948445200000001000000010806000000"
                    "1f15c4890000000d49444154789c6360000002000001e221bc330000000049454e44ae426082")


class Taken(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.home = Path(holder.name).resolve() / "home"
        self.home.mkdir()
        old = {k: os.environ.get(k) for k in ("HOME", "TMPDIR")}
        self.addCleanup(lambda: [os.environ.pop(k, None) if v is None else os.environ.__setitem__(k, v) for k, v in old.items()])
        os.environ["HOME"] = str(self.home)
        self.addCleanup(setattr, given, "temporary", given.temporary)
        self.temporary = self.home.parent / "temporary"
        self.temporary.mkdir()
        given.temporary = lambda: [str(self.temporary)]   # this test itself lives in a real one
        self.now = 1_000_000_000_000
        (self.home / "state").mkdir()
        self.store = given.Given(self.home / "state", lambda: self.now)

    def file(self, name, data=PDF):
        path = self.home / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        return str(path)

    def why(self, path):
        with self.assertRaises(given.Refused) as refused:
            self.store.take("s", path)
        self.assertIn(str(refused.exception), given.WHY)
        return str(refused.exception)

    def content(self, id):
        with self.store.read(id) as (_, _, file):
            return file.read()

    def test_what_is_in_it_and_not_its_name(self):
        for name, data, kind in (("a.pdf", PDF, "pdf"), ("photo.pdf", PNG, "png"), ("notes.md", "Günaydın\r\n".encode(), "text"),
                                 ("list.csv", b"a,b\n", "text"), ("no-ending", PDF, "pdf")):
            with self.subTest(name):
                its = self.store.take("s", self.file(name, data))
                self.assertEqual((its["name"], its["kind"], its["size"]), (name, kind, len(data)))
        for name, data in (("a.zip", b"PK\x03\x04rest"), ("a.pdf", b"\x7fELF\x02\x01\x01\x00\x00"), ("page.html", b"<html>hi</html>"), ("a.SVG", b"<svg/>"),
                           ("empty.txt", b""), ("photo.png", PNG[:30]), ("binary.txt", b"a\x00b")):
            with self.subTest(name, data=data[:8]):
                self.assertEqual(self.why(self.file(name, data)), "kind")
        self.assertEqual(self.why(self.file("long.txt", b"a" * (given.TEXT_MAX + 1))), "size")
        self.assertEqual(self.why(self.file("large.pdf", PDF + b" " * given.SIZE_MAX)), "size")

    def test_from_where(self):
        self.store.take("s", self.file("work/garden/a.pdf"))
        (self.temporary / "a.pdf").write_bytes(PDF)
        self.store.take("s", str(self.temporary / "a.pdf"))
        for name in (".ssh/key.pdf", "work/.git/a.pdf", ".hidden.pdf", "Library/a.pdf"):
            with self.subTest(name):
                self.assertEqual(self.why(self.file(name)), "place")
        # Links of a test, in its own folder: a way that goes through one leads to where the file really stands.
        os.symlink(self.home / ".ssh", self.home / "work" / "innocent")
        self.assertEqual(self.why(str(self.home / "work" / "innocent" / "key.pdf")), "place")
        os.symlink(self.home / "work" / "garden" / "a.pdf", self.home / "work" / "link.pdf")
        self.assertEqual(self.why(str(self.home / "work" / "link.pdf")), "file")
        self.assertEqual(self.why(str(self.home / "work" / "garden" / ".." / ".." / ".ssh" / "key.pdf")), "place")
        os.mkfifo(self.home / "pipe.pdf")
        for path, why in (("pipe.pdf", "file"), ("work", "file"), ("nothing.pdf", "missing")):
            self.assertEqual(self.why(str(self.home / path)), why, path)
        elsewhere = self.home.parent / "elsewhere.pdf"
        elsewhere.write_bytes(PDF)
        self.assertEqual(self.why(str(elsewhere)), "place")
        self.assertEqual(self.why("/etc/hosts"), "file", "it is somebody else's")

    def test_a_copy_of_that_moment(self):
        path = self.file("a\u202egnp.\x07pdf")
        self.store.take("s", path)
        one, = self.store.of("s")
        self.assertEqual((one["name"], one["sha256"]), ("agnp.pdf", hashlib.sha256(PDF).hexdigest()))
        Path(path).write_bytes(b"something else")
        self.assertEqual(self.content(one["id"]), PDF)
        self.assertNotIn(str(self.home), json.dumps(one))
        copy, = (self.home / "state" / "given").iterdir()
        self.assertEqual((copy.stat().st_mode & 0o777, copy.parent.stat().st_mode & 0o777), (0o600, 0o700))
        self.assertEqual((self.home / "state" / "given.json").stat().st_mode & 0o777, 0o600)

    def test_the_folders_for_files_of_the_moment(self):
        with tempfile.NamedTemporaryFile(suffix=".pdf") as file:
            place = Path(os.path.realpath(file.name))
            self.assertFalse(given.is_for_the_phone(place), "not in the one that this test has set")
            self.doCleanups()
            self.assertTrue(given.is_for_the_phone(place), "in a real one")

    def test_when_the_computer_cannot_keep_it(self):
        self.addCleanup(setattr, given, "FREE_MIN", given.FREE_MIN)
        given.FREE_MIN = 10**18
        self.assertEqual(self.why(self.file("a.pdf")), "room")
        given.FREE_MIN = 0
        (self.home / "state" / "given").rmdir()
        (self.home / "state" / "given").write_text("a file stands where the folder should be")
        self.assertEqual(self.why(self.file("a.pdf")), "room")
        (self.home / "state" / "given").unlink()
        self.store.take("s", self.file("a.pdf"))
        (self.home / "state" / "given.json").write_text("{ no list")
        self.assertEqual(self.store.of("s"), [])
        self.store.take("s", self.file("b.pdf"))
        self.store.sweep(now=True)
        self.assertEqual(([f["name"] for f in self.store.of("s")], len(list((self.home / "state" / "given").iterdir()))), (["b.pdf"], 1))

    def test_a_sweep_while_she_gives(self):
        real, folder = self.store._open, self.home / "state" / "given"

        def swept():
            self.store._open = real
            given.Given(self.home / "state", lambda: self.now).sweep(now=True)
            return real()
        self.store._open = swept   # between the copy and its line in the list
        self.assertEqual(self.store.take("s", self.file("a.pdf"))["name"], "a.pdf")
        self.assertEqual([f["name"] for f in self.store.of("s")], ["a.pdf"])
        left = folder / f"{'0' * 16}.part"
        left.write_bytes(PDF)
        self.store.sweep(now=True)
        self.assertTrue(left.exists())
        os.utime(left, (time.time() - 2 * given.SWEEP_S,) * 2)
        self.store.sweep(now=True)
        self.assertFalse(left.exists(), "what a stop in the middle has left")

    @unittest.skipUnless(os.getuid(), "root may do everything")
    def test_when_nothing_can_be_written(self):
        os.chmod(self.home / "state", 0o500)
        self.addCleanup(os.chmod, self.home / "state", 0o700)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            self.assertEqual(self.why(self.file("a.pdf")), "room")
        self.assertIn("a file that an agent gives", said.getvalue(), "the owner can read the reason")

    def test_how_many_and_for_how_long(self):
        for name, value in (("KEPT", 3), ("ROOM", 5 * len(PDF)), ("FREE_MIN", 0)):
            self.addCleanup(setattr, given, name, getattr(given, name))
            setattr(given, name, value)
        for n in range(5):
            self.now += 1
            self.store.take("one", self.file(f"{n}.pdf"))
        self.assertEqual([f["name"] for f in self.store.of("one")], ["2.pdf", "3.pdf", "4.pdf"], "the last ones of a talk")
        for n in range(3):
            self.now += 1
            self.store.take("two", self.file(f"b{n}.pdf"))
        self.assertEqual(([f["name"] for f in self.store.of("one")], len(self.store.of("two"))), (["3.pdf", "4.pdf"], 3), "the room of all")
        folder = self.home / "state" / "given"
        (folder / f"{'0' * 16}.part").write_bytes(b"left")
        os.utime(folder / f"{'0' * 16}.part", (time.time() - 2 * given.SWEEP_S,) * 2)
        (folder / "of somebody.txt").write_bytes(b"stays")
        self.now += given.KEEP_MS - 1   # the last one is a moment younger than seven days, the one before it just as old
        self.store.sweep(now=True)
        self.assertEqual([f["name"] for f in self.store.of("two")], ["b1.pdf", "b2.pdf"])
        self.now += 10
        self.store.sweep(now=True)
        self.assertEqual((self.store.of("one"), self.store.of("two"), [f.name for f in folder.iterdir()]), ([], [], ["of somebody.txt"]))

    def test_two_read_and_a_third_waits(self):
        self.store.take("s", self.file("a.pdf"))
        id = self.store.of("s")[0]["id"]
        with self.store.read(id) as first, self.store.read(id):
            with self.assertRaises(given.Busy), self.store.read(id):
                pass
            self.store.forget(id)
            self.assertEqual(first[2].read(), PDF, "who has it open reads it to its end")
        self.assertEqual(self.store.of("s"), [])
        for _ in range(3):
            with self.assertRaises(given.Gone), self.store.read(id):
                pass


AGENT = """
import json, os, subprocess, sys, time
folder = sys.argv[1]
while True:
    if os.path.exists(folder + "/go.json"):
        its = json.load(open(folder + "/go.json")); os.unlink(folder + "/go.json")
        done = subprocess.run(["/bin/sh", "-c", its["line"]], capture_output=True, text=True, cwd=folder)
        open(folder + "/done.tmp", "w").write(json.dumps([done.returncode, done.stdout, done.stderr])); os.rename(folder + "/done.tmp", folder + "/done.json")
    time.sleep(0.05)
"""


class FromAnAgent(test_terminal.Live):
    """The command as an agent runs it, with a shell in between, and the phone that sees the file."""

    def setUp(self):
        super().setUp()
        (self.tmp / "agent.py").write_text(AGENT)
        self.who_is = self.pane("work", f"exec {sys.executable} -I {self.tmp}/agent.py {self.tmp}")
        self.session = str(uuid.uuid4())
        sessions = self.tmp / ".claude" / "sessions"
        sessions.mkdir(parents=True)
        (sessions / f"{self.who_is[1].split('.')[0]}.json").write_text(json.dumps(test_terminal.note(self.who_is[1], self.session)))
        record = self.tmp / ".claude" / "projects" / "p"
        record.mkdir(parents=True)
        (record / f"{self.session}.jsonl").write_text("")
        (self.tmp / "Ders 2.pdf").write_bytes(PDF)
        self.command = f'"{sys.executable}" -B "{PROGRAM}" --state-dir "{self.store.dir}" give '

    def runs(self, line):
        (self.tmp / "go.tmp").write_text(json.dumps({"line": line}))
        os.rename(self.tmp / "go.tmp", self.tmp / "go.json")
        end = time.monotonic() + 20
        while not (self.tmp / "done.json").exists() and time.monotonic() < end:
            time.sleep(0.05)
        said = json.loads((self.tmp / "done.json").read_text())
        (self.tmp / "done.json").unlink()
        return said

    def given(self):
        status, body = self.phone.ask("GET", f"/v2/talk?pin={self.who_is[0]}&process={self.who_is[1]}")
        self.assertEqual(status, 200, body)
        return body["data"]["given"]

    def load(self, target, headers=None):
        conn = http.client.HTTPSConnection(*self.phone.address, context=self.phone.context, timeout=20)
        self.addCleanup(conn.close)
        conn.request("GET", target, headers=self.phone.headers("GET", target, b"") if headers is None else headers)
        reply = conn.getresponse()
        return reply.status, dict(reply.getheaders()), reply.read()

    def test_from_her_hand_to_the_phone(self):
        self.assertEqual(self.given(), [])
        code, out, err = self.runs(self.command + '"Ders 2.pdf"')
        self.assertEqual((code, err), (0, ""), out)
        self.assertIn("Given to the phone: Ders 2.pdf (pdf, 1 kB)", out)
        one, = self.given()
        example = json.loads((V2 / "talk.json").read_text())["reply"]["body"]["data"]["given"][0]
        self.assertEqual((set(one), one["name"], one["kind"], one["size"]), (set(example), "Ders 2.pdf", "pdf", len(PDF)))
        (self.tmp / "Ders 2.pdf").unlink()
        status, headers, data = self.load(f"/v2/given?id={one['id']}")
        self.assertEqual((status, headers["Content-Type"], headers["Cache-Control"], hashlib.sha256(data).hexdigest()),
                         (200, "application/pdf", "no-store", one["sha256"]))
        self.assertEqual(self.load(f"/v2/given?id={one['id']}", headers={})[0], 401)
        for bad in ("", "?id=", "?id=../x", f"?id={one['id']}&x=1", f"?id={one['id'].upper()}A"):
            self.assertEqual(self.load(f"/v2/given{bad}")[0], 400, bad)
        self.assertEqual(self.load(f"/v2/given?id={'0' * 32}")[0], 404)
        for _ in range(2):
            self.assertEqual(self.phone.ask("POST", "/v2/given/forget", {"id": one["id"]}), (200, {"version": 2, "result": "forgotten"}))
        self.assertEqual((self.given(), self.load(f"/v2/given?id={one['id']}")[0]), ([], 404))
        self.assertEqual(self.phone.ask("POST", "/v2/given/forget", {"id": "x"})[0], 400)

    def test_what_she_reads_when_it_is_refused(self):
        (self.tmp / ".secret").mkdir()
        (self.tmp / ".secret" / "a.pdf").write_bytes(PDF)
        code, out, err = self.runs(self.command + '"Ders 2.pdf" .secret/a.pdf nothing.pdf')
        self.assertEqual((code, out.count("Given"), err.count("Not given")), (1, 1, 2), (out, err))
        self.assertIn("a.pdf: files from hidden folders", err)
        code, out, err = self.runs(self.command + "a b c d e")
        self.assertEqual((code, err), (1, "Not given: at most 4 files at once.\n"))
        self.assertEqual([f["name"] for f in self.given()], ["Ders 2.pdf"])

    def test_nobody_else_can_give(self):
        done = subprocess.run(["/bin/sh", "-c", self.command + '"Ders 2.pdf"'], capture_output=True, text=True, cwd=self.tmp)
        self.assertEqual((done.returncode, done.stderr), (1, "Not given: only Claude Code in a pane of KOVAN can give a file to the phone.\n"))
        self.pane("shell", f'cd {self.tmp}; {self.command} "Ders 2.pdf" 2> said; exec sleep 60')
        end, said = time.monotonic() + 15, self.tmp / "said"
        while time.monotonic() < end and not (said.exists() and said.read_text()):
            time.sleep(0.1)
        self.assertIn("only Claude Code", said.read_text(), "a shell in a pane is no agent")
        self.assertEqual(self.given(), [])

    def test_a_give_that_nobody_reads_holds_nobody_up(self):
        """It uses the socket of the questions, and never waits there."""
        for line in (b'{"kovan_app": "give"}\n', b'{"kovan_app": "give", "paths": "x"}\n', b'{"kovan_app": "give", "paths": ["relative.pdf"]}\n'):
            with socket.socket(socket.AF_UNIX) as sock:
                sock.settimeout(5)
                sock.connect(str(self.store.dir / "ask.sock"))
                sock.sendall(line)
                self.assertEqual(json.loads(sock.makefile("rb").readline()), {"error": "missing"})
                self.assertEqual(sock.recv(1), b"", "it closes at once")
        self.assertEqual(self.server.desk.waiting, {})

    def test_when_the_last_phone_goes_the_files_go(self):
        self.runs(self.command + '"Ders 2.pdf"')
        self.assertEqual(len(list((self.store.dir / "given").iterdir())), 1)
        other = self.paired()
        for phone, left in ((other, 1), (self.phone, 0)):
            subprocess.run([sys.executable, "-B", str(PROGRAM), "--state-dir", str(self.store.dir), "revoke", phone.id], check=True, capture_output=True)
            self.assertEqual(len(list((self.store.dir / "given").iterdir())), left)

    def test_when_kovan_does_not_answer(self):
        self.server.desk.give = lambda family, paths: self.server.RequestHandlerClass.given.from_agent(family, paths, self.silent)
        self.assertEqual(self.runs(self.command + '"Ders 2.pdf"'), [1, "", "Not given: KOVAN does not answer on this computer.\n"])

    @staticmethod
    def silent():
        raise KovanError("no server running")

    def test_without_a_host(self):
        self.server.desk.close()
        self.assertEqual(self.runs(self.command + '"Ders 2.pdf"'), [2, "", "Not given: kovan-app does not run on this computer.\n"])

    @unittest.skipUnless(os.getuid(), "root may do everything")
    def test_in_a_sandbox(self):
        os.chmod(self.store.dir / "ask.sock", 0)
        self.assertIn("Does a sandbox stand in the way?", self.runs(self.command + '"Ders 2.pdf"')[2])

    def test_how_she_learns_it(self):
        code, out, err = self.runs(self.command + "--print claude")
        self.assertEqual(code, 0)
        its = re.search(r"`(\S+) -B ", out)[1]
        self.assertTrue(os.path.isabs(its), "an agent's shell may find an older Python first")
        self.assertEqual(os.path.realpath(its), os.path.realpath(sys.executable))
        self.assertIn(" give FILE", out)
        self.assertIn("CLAUDE.md yourself", err)


if __name__ == "__main__":
    unittest.main()
