"""A second computer, introduced by the first. Two hosts of this test, and between them a real sshd of this test on a port of its
own, with keys made here. Nothing of the owner's ssh is used or touched."""

import contextlib
import io
import json
import os
import shlex
import shutil
import socket
import subprocess
import sys
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import cli, machines, tls  # noqa: E402
from kovan_app.doors import OneServer  # noqa: E402
from kovan_app.http import make_server, serve_in_thread  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402
from kovan_app.store import Store, private_dir  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"
LAUNCHER = Path(__file__).resolve().parent.parent / "server" / "kovan-app"
SSHD, KEYGEN = next((p for p in ("/usr/sbin/sshd", "/usr/bin/sshd") if os.access(p, os.X_OK)), None), shutil.which("ssh-keygen")
UNKNOWN = (401, {"version": 2, "error": "unauthorized"})


def no(why):
    return 409, {"version": 2, "error": "not_introduced", "why": why}


class Card(unittest.TestCase):
    """The answer of the second computer."""

    GOOD = {"host": "100.64.0.9", "port": 8765, "fingerprint": "ab" * 32, "code": "A" * 43, "name": "studio-mac"}
    WORD = "0" * 32

    def said(self, its, word=WORD, before=b"", after=b""):
        return before + f"{machines.proof(word)} {json.dumps(its)}\n".encode() + after

    def why(self, said):
        with self.assertRaises(machines.NotIntroduced) as found:
            machines.card(said, self.WORD)
        return str(found.exception)

    def test_one_line_and_strictly(self):
        example = json.loads((V2 / "introduce.json").read_text())["reply"]["body"]["introduced"]
        self.assertEqual((machines.card(self.said(self.GOOD), self.WORD), set(self.GOOD)), (self.GOOD, set(example)))
        self.assertEqual(machines.card(self.said(self.GOOD, before=b"Welcome\n{}\n", after=b"bye\n"), self.WORD), self.GOOD)
        self.assertEqual(self.why(self.said({"why": "off"})), "off")
        asked = json.dumps({"v": 1, "word": self.WORD}).encode()
        for said in (b"", b"no json", asked, f"{self.WORD} {json.dumps(self.GOOD)}\n".encode(), self.said(self.GOOD, "1" * 32), self.said(self.GOOD)[65:], self.said([]), self.said({"why": "no_host"}),
                     *(f"{machines.proof(self.WORD)} {deep}\n".encode() for deep in ("[" * 16_000, '{"a":' * 3_000)),
                     *(self.said({**self.GOOD, **wrong}) for wrong in (
                         {"host": "8.8.8.8"}, {"host": "127.0.0.1"}, {"host": "studio"}, {"host": "fd00::1"}, {"host": "169.254.1.1"}, {"host": "0.0.0.0"}, {"host": "255.255.255.255"}, {"host": 167772161}, {"host": "192.0.2.1"},
                         {"host": "172.32.0.1"}, {"host": "100.128.0.1"}, {"host": None}, {"port": "8765"}, {"port": 0},
                         {"port": True}, {"fingerprint": "AB" * 32}, {"fingerprint": "ab" * 31}, {"code": "A" * 42}, {"code": "A" * 42 + "!"}, {"name": None}))):
            self.assertEqual(self.why(said), "no_host", said[:90])
        for host in ("10.0.0.1", "172.16.0.1", "192.168.0.9", "100.127.255.1"):
            self.assertEqual(machines.card(self.said({**self.GOOD, "host": host}), self.WORD)["host"], host)
        self.assertNotIn("\u202e", machines.card(self.said({**self.GOOD, "name": "st\u202eudio"}), self.WORD)["name"])

    def test_the_owners_file(self):
        import tempfile
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "machines.toml"

            def read(text, mode=0o600):
                file.write_text(text)
                file.chmod(mode)
                return machines.named(file)
            good = '[[machine]]\nname = "here"\nserver = "kovan"\n[[machine]]\nname = "studio"\nssh = "me@build-host"\nprogram = "/opt/kovan/bin/kovan"\ninput = true\n'
            self.assertEqual(read(good), {"studio": "me@build-host"}, "only one that is reached by ssh")
            self.assertEqual((read(""), read("[[machine]]\nname='a'\n")), ({}, {}))
            for watched in ("", "input = false", 'input = "true"', "input = 1", "input = true\noperator = true", 'input = true\noperator = "no"'):
                only = f'[[machine]]\nname = "watched"\nssh = "w"\n{watched}\n'
                self.assertEqual(read(only + good), {"studio": "me@build-host"}, f"a computer to be watched: {watched}")
                with self.assertRaises(ValueError, msg="its name is taken all the same"):
                    read(only + good.replace("studio", "Watched"))
            self.assertEqual(read(good.replace("input = true", "input = true\noperator = false")), {"studio": "me@build-host"})
            row = '[[machine]]\nname = "{}"\nssh = "{}"\ninput = true\n'
            for bad in ("[[", row.format("a b", "x"), row.format("a", "-oProxyCommand=x"), row.format("a", "a b"), row.format("a", "x;y"), row.format("a", "me@-x"),
                        row.format("a", "x") + row.format("A", "y"), "".join(row.format(f"m{n}", f"h{n}") for n in range(17)), "#" * 70_000):
                with self.assertRaises(ValueError, msg=bad[:60]):
                    read(bad)
            with self.assertRaises(Exception):   # noqa: B017 - whoever else can write it could name another computer
                read(good, 0o644)


@unittest.skipUnless(SSHD and KEYGEN, "NOT RUN: no sshd here")
class Introduced(test_terminal.Live):
    def setUp(self):
        super().setUp()
        self.home = self.tmp / "home-of-b"
        self.state = self.home / ".local" / "state" / "kovan-app"
        self.state.parent.mkdir(parents=True)
        private_dir(self.state)
        cert, key = tls.ensure_certificate(self.state)
        self.store_b = Store(self.state)
        self.b = make_server("127.0.0.1", 0, self.store_b, Kovan(test_terminal.KOVAN, socket=str(self.tmp / "sb")), tls.server_context(cert, key),
                             "studio-mac", tls.fingerprint(cert))
        serve_in_thread(self.b)
        self.addCleanup(self.b.server_close)
        self.addCleanup(self.b.shutdown)
        self.card = {"host": "192.168.0.20", "port": self.b.server_address[1], "fingerprint": tls.fingerprint(cert), "name": "studio-mac"}
        (self.state / "endpoint.json").write_text(json.dumps({**self.card, "pid": 1}))
        self.running = OneServer(self.state)
        self.addCleanup(lambda: self.running and self.running.leave())
        machines.put_program(self.state, LAUNCHER)
        self.sshd()
        self.file = self.tmp / "machines.toml"
        self.file.write_text('[[machine]]\nname = "studio"\nssh = "way-to-b"\ninput = true\n')
        self.file.chmod(0o600)
        self.machines = self.server.RequestHandlerClass.machines
        self.machines.file = self.file

    def sshd(self):
        """It is entered as this very user, and every session begins in the home of the second computer."""
        ssh = self.tmp / "ssh"
        ssh.mkdir(mode=0o700)
        for name in ("host", "mine"):
            subprocess.run([KEYGEN, "-q", "-t", "ed25519", "-N", "", "-f", str(ssh / name)], check=True)
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        self.wrapper, self.ssh = ssh / "session", ssh
        self.session('cd "$B" && exec /bin/sh -c "$SSH_ORIGINAL_COMMAND"')
        shutil.copyfile(ssh / "mine.pub", ssh / "allowed")
        (ssh / "sshd").write_text(f"Port {port}\nListenAddress 127.0.0.1\nHostKey {ssh}/host\nAuthorizedKeysFile {ssh}/allowed\nStrictModes no\nUsePAM no\n"
                                  f"PasswordAuthentication no\nKbdInteractiveAuthentication no\nPidFile none\nForceCommand {self.wrapper}\n")
        (ssh / "known").write_text(f"[127.0.0.1]:{port} {(ssh / 'host.pub').read_text()}")
        (ssh / "config").write_text(f"Host way-to-b\n HostName 127.0.0.1\n Port {port}\n IdentityFile {ssh}/mine\n IdentitiesOnly yes\n"
                                    f" UserKnownHostsFile {ssh}/known\n GlobalKnownHostsFile /dev/null\n")
        os.environ["KOVAN_SSH_CONFIG"] = str(ssh / "config")
        os.environ.pop("SSH_AUTH_SOCK", None)
        daemon = subprocess.Popen([SSHD, "-D", "-e", "-f", str(ssh / "sshd")], stdout=subprocess.DEVNULL, stderr=(ssh / "log").open("w"))
        self.addCleanup(daemon.wait)
        self.addCleanup(daemon.terminate)
        end = time.monotonic() + 15
        while time.monotonic() < end:
            with contextlib.suppress(OSError), socket.create_connection(("127.0.0.1", port), 1):
                return
            time.sleep(0.05)
        self.fail((ssh / "log").read_text())

    def session(self, line):
        self.wrapper.write_text(f"#!/bin/sh\nB={shlex.quote(str(self.home))}\n{line}\n")
        self.wrapper.chmod(0o755)

    def ask(self, name="studio", id=None, phone=None):
        return (phone or self.phone).ask("POST", "/v2/machines/introduce", {"id": id or str(uuid.uuid4()), "name": name})

    def pair(self, its, claim=None, key=None, version=2):
        """The phone at the second computer, with a key that it makes for it."""
        phone = test_terminal.Phone(self.tmp, self.b.server_address, its["fingerprint"])
        body = {"code": its["code"], "device_name": "My iPhone", **({"key": phone.public} if version == 2 else {})}
        status, said = phone.ask("POST", f"/v{version}/pair", body, **({} if version == 2 else {"headers": {}}))
        if status != 202:
            return phone, status, said
        status, said = phone.ask("POST", "/v2/pair", {"code": its["code"], "claim": said["claim"]}, headers={})
        phone.id = said.get("device_id")
        return phone, status, said

    def run_there(self, *args, state=None):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = cli.main(["--state-dir", str(state or self.state), *args])
        return code, out.getvalue() + err.getvalue()

    def test_the_whole_way(self):
        self.assertEqual(self.phone.ask("GET", "/v2/machines")[1]["data"], {"machines": [{"name": "studio"}]})
        id = str(uuid.uuid4())
        status, body = self.ask(id=id)
        self.assertEqual((status, {k: body["introduced"][k] for k in self.card}), (200, self.card))
        self.assertEqual(self.ask(id=id), (200, body), "the same wish")
        self.assertEqual(self.ask("other", id=id)[0], 400, "the same id for another computer")
        phone, status, said = self.pair(body["introduced"])
        self.assertEqual((status, said["server_name"]), (200, "studio-mac"))
        self.assertEqual(phone.ask("GET", "/v2/agents")[0], 200, "nobody has pressed a key there")
        self.assertEqual(self.pair(body["introduced"])[1], 403, "the code counts once")
        by = self.store_b.devices()[0]["introduced_by"]
        self.assertEqual((by["name"], by["fingerprint"]), ("test-mac", self.server.RequestHandlerClass.gate.fingerprint))
        self.assertIn(f"introduced by test-mac ({cli.in_fours(by['fingerprint'])})", self.run_there("devices")[1])
        for file in (*self.phones_files(), self.ssh / "log"):
            self.assertNotIn(body["introduced"]["code"], file.read_text(errors="replace"), file)
        code, said = self.run_there("revoke", self.phone.id, state=self.store.dir)
        self.assertEqual((code, "studio" in said, "may stand there" in said), (0, True, True), said)
        self.assertEqual(phone.ask("GET", "/v2/agents")[0], 200, "taking it off here does not take it off there")
        self.assertEqual(self.run_there("revoke", "--introduced-by", "nobody")[0], 1)
        self.assertEqual(self.run_there("revoke", "--introduced-by", "test-mac")[0], 0)
        self.assertEqual(phone.ask("GET", "/v2/agents"), UNKNOWN)

    def phones_files(self):
        return [p for p in Path(self.store.dir).rglob("*") if p.is_file()]

    def test_a_born_code_is_worth_little(self):
        its = self.ask()[1]["introduced"]
        self.assertEqual(self.pair(its, version=1)[1], 403, "not for a phone without a key")
        self.assertEqual(self.pair(its)[1], 200)
        clock = self.store_b.clock
        self.addCleanup(setattr, self.store_b, "clock", clock)
        for late, want in ((88_000, 200), (91_000, 403)):
            self.store_b.clock = clock
            its = self.ask()[1]["introduced"]
            self.store_b.clock = lambda late=late: clock() + late
            self.assertEqual(self.pair(its)[1], want, late)

    def test_an_open_qr_code_is_another_one(self):
        code, _ = self.store_b.new_code()
        first, second = (self.ask()[1]["introduced"] for _ in range(2))
        self.assertEqual((self.pair(first)[1], self.pair(second)[1]), (403, 200), "one at a time for each computer that introduces")
        phone, status, said = self.pair({**second, "code": code})
        self.assertEqual((status, said["status"]), (202, "waiting"), "the one of the QR code still asks a person")
        self.assertEqual([d.get("introduced_by", {}).get("name") for d in self.store_b.devices()], ["test-mac"])

    def test_all_that_no_person_has_confirmed(self):
        self.assertEqual(self.run_there("revoke", "--introduced")[0], 0)
        code, _ = self.store_b.new_code()
        phone = test_terminal.Phone(self.tmp, self.b.server_address, self.card["fingerprint"])
        claim = phone.ask("POST", "/v2/pair", {"code": code, "device_name": "by hand", "key": phone.public})[1]["claim"]
        self.store_b.answer(code, True)
        phone.ask("POST", "/v2/pair", {"code": code, "claim": claim}, headers={})
        for name in ("one", "two"):
            self.machines.name = name
            self.pair(self.ask()[1]["introduced"])
        self.assertEqual(len(self.store_b.devices()), 3)
        self.assertEqual(self.run_there("revoke", "--introduced")[0], 0)
        self.assertEqual([d["name"] for d in self.store_b.devices()], ["by hand"])
        for wrong in ((), ("x", "--introduced"), ("--introduced", "--introduced-by", "x")):
            self.assertEqual(self.run_there("revoke", *wrong)[0], 2)

    def test_why_not(self):
        self.assertEqual(self.ask("somebody"), no("no_name"))
        self.assertEqual(json.loads((V2 / "not-introduced.json").read_text())["why"], ["no_name", "no_way", "no_host", "off", "itself"])
        self.assertIn("no computer can", self.run_there("introductions", "off")[1])
        self.assertEqual(self.ask(), no("off"))
        self.assertIn("can introduce", self.run_there("introductions", "on")[1])
        fingerprint, self.machines.fingerprint = self.machines.fingerprint, self.card["fingerprint"]
        self.assertEqual(self.ask(), no("itself"))
        self.machines.fingerprint = fingerprint
        self.running.leave()
        self.running = None
        self.assertEqual(self.ask(), no("no_host"), "the host there has ended")
        machines.take_program(self.state)
        self.assertEqual(self.ask(), no("no_host"), "and has taken its program along")
        self.assertEqual(self.store_b.devices(), [])

    def test_ssh_that_would_have_to_ask(self):
        known = (self.ssh / "known").read_text()
        (self.ssh / "known").write_text("")
        self.assertEqual(self.ask(), no("no_way"), "a host key that nobody has seen")
        self.assertEqual((self.ssh / "known").read_text(), "", "and it is not learned")
        (self.ssh / "known").write_text(known)
        (self.ssh / "allowed").write_text("")
        self.assertEqual(self.ask(), no("no_way"), "a password would be needed")

    def test_what_the_owner_has_set_for_their_own_use_of_ssh(self):
        """A command of their own for that computer, and a line that stays open for the next one."""
        config = self.ssh / "config"
        config.write_text(config.read_text() + f" RemoteCommand echo mine\n RequestTTY force\n ControlMaster auto\n ControlPath {self.ssh}/line\n ControlPersist 60\n")
        self.assertEqual(self.ask()[0], 200)
        self.assertFalse((self.ssh / "line").exists(), "no line of ours stays open")

    def test_a_computer_that_allows_another_command_only(self):
        for line in ("cat", "echo Welcome; cat", "echo hello", "exit 3"):
            self.session(line)
            self.assertEqual(self.ask(), no("no_host"), line)
        self.session("yes")
        begun = time.monotonic()
        self.assertEqual(self.ask(), no("no_host"), "one that never stops talking")
        self.assertLess(time.monotonic() - begun, 6, "is not heard to its end")
        self.session('echo "Welcome to B"; cd "$B" && /bin/sh -c "$SSH_ORIGINAL_COMMAND"; echo bye')
        self.assertEqual(self.ask()[0], 200, "a shell that greets is no hindrance")

    def test_a_computer_that_does_not_answer(self):
        self.addCleanup(setattr, machines, "WAIT_S", machines.WAIT_S)
        machines.WAIT_S = 1.0
        self.session("sleep 30")
        begun = time.monotonic()
        self.assertEqual(self.ask(), no("no_way"))
        self.assertLess(time.monotonic() - begun, 5)
        self.machines.under_way = True
        self.assertEqual(self.ask(), (503, {"version": 2, "error": "busy"}))
        self.machines.under_way = False

    def test_a_phone_that_goes_meanwhile_gets_nothing(self):
        real = self.machines._ask
        self.machines._ask = lambda way: (real(way), self.store.revoke(self.phone.id))[0]
        self.assertEqual(self.ask(), UNKNOWN)

    def test_no_secret_stands_in_the_list_of_processes(self):
        self.session(f'ps -Awwo command > {self.tmp}/seen; cd "$B" && exec /bin/sh -c "$SSH_ORIGINAL_COMMAND"')
        its = self.ask()[1]["introduced"]
        seen = (self.tmp / "seen").read_text()
        self.assertIn(machines.PROGRAM, seen)
        self.assertNotIn(its["code"], seen)
        self.assertNotIn(self.server.RequestHandlerClass.gate.fingerprint, seen)

    def test_without_a_file_nobody_is_introduced(self):
        self.machines.file = None
        self.assertEqual((self.phone.ask("GET", "/v2/machines")[1]["data"], self.ask()), ({"machines": []}, no("no_name")))
        self.machines.file = self.file
        self.file.chmod(0o644)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            self.assertEqual(self.ask(), no("no_name"))
        self.assertIn("nobody can be introduced", said.getvalue())
        for name in ("way-to-b", "../x", "-oProxyCommand=x", None, ""):
            self.assertIn(self.ask(name)[0], (400, 409), name)
        for typed in (b"", b"hello\n", b'{"v":1}', b"x" * 99_999):   # by a person, or by something else
            done = subprocess.run([sys.executable, "-B", str(LAUNCHER), "--state-dir", str(self.state), "introduce"], input=typed, capture_output=True)
            self.assertEqual((done.returncode, done.stdout), (2, b""), typed[:9])
        self.assertEqual(self.store_b._read()["codes"], [])


if __name__ == "__main__":
    unittest.main()
