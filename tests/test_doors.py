"""One computer, more than one address: at home and outside, with one memory behind all of them."""

import contextlib
import errno
import http.client
import json
import os
import shutil
import signal
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "server"))

from kovan_app import doors as doors_module  # noqa: E402
from kovan_app import tls  # noqa: E402
from kovan_app.cli import named_hosts, nothing_here_message  # noqa: E402
from kovan_app.doors import Doors, OneServer, is_home, network_of  # noqa: E402
from kovan_app.http import Server, address_is_here, lan_address, make_handler, serve_in_thread, tailnet_address  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402
from kovan_app.store import Store  # noqa: E402

from tests import test_say  # noqa: E402

LAN = lan_address()


class Rules(unittest.TestCase):
    def test_only_a_router_gives_an_address_that_changes(self):
        self.assertTrue(is_home("192.168.0.20") and is_home("10.0.0.7") and is_home("172.16.0.9"))
        self.assertFalse(is_home("100.100.1.2") or is_home("127.0.0.1"))

    def test_the_network_is_its_router_and_not_its_number(self):
        if LAN is None:
            self.skipTest("NOT RUN: this computer is in no private network")
        name = network_of(LAN)
        self.assertRegex(name, r"^\d+\.\d+\.\d+\.\d+ [0-9a-f:]{11,17}$")
        self.assertEqual(name, network_of(LAN))
        self.assertIsNone(network_of("172.31.255.1"), "an address that is not here is in no network")

    def test_hosts_as_a_person_names_them(self):
        self.assertEqual(named_hosts(["127.0.0.1", "192.168.0.20"]), ["127.0.0.1", "192.168.0.20"])
        self.assertEqual(named_hosts(None), [tailnet_address()] if tailnet_address() else [])
        for wrong in ("0.0.0.0", "8.8.8.8", "home"):
            with self.assertRaises(ValueError):
                named_hosts(["127.0.0.1", wrong])
        if LAN:
            self.assertEqual(named_hosts(["lan"]), [LAN])
        self.assertIn("192.168.255.254 is not an address of this computer", nothing_here_message(["192.168.255.254"]))


class OnlyOne(unittest.TestCase):
    def test_a_second_serve_on_the_same_folder_is_refused(self):
        with tempfile.TemporaryDirectory(dir="/tmp") as name:
            first = OneServer(Path(name))
            with self.assertRaisesRegex(RuntimeError, "runs already"):
                OneServer(Path(name))
            first.leave()
            OneServer(Path(name)).leave()


class World:
    """Which addresses this computer has at the moment, and in which network. The sockets are real."""

    def __init__(self, here, lan=None, network="router a"):
        self.here, self.lan, self.network = set(here), lan, network


def free_on(*hosts) -> int:
    """A port that is free on all of them. An address that comes later wants the very port of the first one, and on a busy computer
    somebody else may have it there."""
    for _ in range(50):
        with contextlib.ExitStack() as held:
            port = 0
            try:
                for host in hosts:
                    one = held.enter_context(socket.socket())
                    one.bind((host, port))
                    port = one.getsockname()[1]
                return port
            except OSError as error:
                if error.errno != errno.EADDRINUSE:
                    return 0   # not an address of this computer: the test wants to see what the doors say about it
    raise AssertionError("no port that is free on all of them")


class Moving(unittest.TestCase):
    """Two addresses that every computer in a network really has: the loopback, which plays the one that goes away, and its
    own. The rule for which address can change is widened to the loopback for that."""

    def setUp(self):
        if LAN is None:
            self.skipTest("NOT RUN: this computer is in no private network")
        self.tmp = Path(tempfile.mkdtemp(prefix="kvd-", dir="/tmp"))
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.tmp.chmod(0o700)
        cert, key = tls.ensure_certificate(self.tmp)
        self.pin, self.context = tls.fingerprint(cert), tls.server_context(cert, key)
        self.handler = make_handler(Store(self.tmp), Kovan("/usr/bin/false"), "test-mac", self.pin)
        self.said, self.changes = [], 0
        old = doors_module.is_home
        doors_module.is_home = lambda host: host.startswith("127.") or old(host)
        self.addCleanup(setattr, doors_module, "is_home", old)

    def make(self, world, *hosts):
        doors = Doors(list(hosts), free_on(*hosts), self.handler, self.context, changed=self.changed, say=self.said.append,
                      is_here=lambda host: host in world.here, lan=lambda: world.lan, network=lambda host: world.network)
        self.addCleanup(doors.close)
        return doors

    def changed(self):
        self.changes += 1

    def answers(self, host, port) -> bool:
        context = ssl.create_default_context()
        context.check_hostname, context.verify_mode = False, ssl.CERT_NONE
        with contextlib.suppress(OSError):
            with contextlib.closing(http.client.HTTPSConnection(host, port, context=context, timeout=2)) as call:
                call.request("GET", "/v1/health")
                return call.getresponse().status == 401
        return False

    def test_it_answers_at_both_addresses(self):
        doors = self.make(World({"127.0.0.1", LAN}), "127.0.0.1", LAN)
        self.assertTrue(doors.open())
        self.assertTrue(self.answers("127.0.0.1", doors.port) and self.answers(LAN, doors.port))
        self.assertEqual(doors.addresses(), [{"host": LAN, "port": doors.port}], "nobody outside can use the loopback")

    def test_another_address_from_the_same_router_is_followed(self):
        world = World({"127.0.0.1"})
        doors = self.make(world, "127.0.0.1")
        doors.open()
        world.here, world.lan = {LAN}, LAN
        doors.look()
        self.assertEqual(doors.hosts(), [LAN])
        self.assertTrue(self.answers(LAN, doors.port))
        self.assertFalse(self.answers("127.0.0.1", doors.port))
        self.assertEqual((self.changes, len(self.said)), (1, 1))
        self.assertIn(f"127.0.0.1 is {LAN} now", self.said[0])

    def test_in_a_strange_network_nothing_opens_by_itself(self):
        world = World({"127.0.0.1"})
        doors = self.make(world, "127.0.0.1")
        doors.open()
        world.here, world.lan, world.network = {LAN}, LAN, "router of a hotel"
        for _ in range(12):
            doors.look()
        self.assertEqual(doors.hosts(), [])
        self.assertFalse(self.answers(LAN, doors.port))
        self.assertIn("no phone reaches it now", self.said[0])
        # Home again, with the old address or a new one.
        world.network = "router a"
        doors.look()
        self.assertEqual(doors.hosts(), [LAN])

    def test_the_same_number_from_a_strange_router_is_closed(self):
        world = World({"127.0.0.1"})
        doors = self.make(world, "127.0.0.1")
        doors.open()
        world.network = None    # between two networks nobody knows
        for _ in range(12):
            doors.look()
        self.assertEqual(doors.hosts(), ["127.0.0.1"])
        world.network = "router of a hotel"
        for _ in range(10):
            doors.look()
        self.assertEqual(doors.hosts(), [])
        self.assertIn("another network", self.said[-1])
        world.network = "router a"
        doors.look()
        self.assertEqual(doors.hosts(), ["127.0.0.1"])

    def test_a_network_without_a_name_is_never_followed(self):
        world = World({"127.0.0.1"}, network=None)
        doors = self.make(world, "127.0.0.1")
        doors.open()
        world.here, world.lan = {LAN}, LAN
        for _ in range(4):
            doors.look()
        self.assertEqual(doors.hosts(), [])

        # And the same number of somebody else's router does not open what was open here.
        world.here, world.network = {"127.0.0.1"}, "router of a hotel"
        for _ in range(6):
            doors.look()
        self.assertEqual(doors.hosts(), [])
        self.assertIn("start serve again", self.said[0])

    def test_a_router_that_gets_its_name_later_is_kept(self):
        world = World({"127.0.0.1"}, network=None)
        doors = self.make(world, "127.0.0.1")
        doors.open()
        world.network = "router a"
        doors.look()
        world.here = set()
        doors.look()
        doors.look()
        self.assertEqual(doors.hosts(), [])
        world.here, world.network = {"127.0.0.1"}, "router of a hotel"
        doors.look()
        self.assertEqual(doors.hosts(), [])
        world.network = "router a"
        doors.look()
        self.assertEqual(doors.hosts(), ["127.0.0.1"])

    def test_an_address_that_is_gone_for_a_moment_stays_open(self):
        world = World({"127.0.0.1"})
        doors = self.make(world, "127.0.0.1")
        doors.open()
        world.here = set()
        doors.look()
        self.assertEqual(doors.hosts(), ["127.0.0.1"])
        world.here = {"127.0.0.1"}
        doors.look()
        self.assertEqual((self.said, self.changes), ([], 0))
        self.assertTrue(self.answers("127.0.0.1", doors.port))

    def test_a_home_address_that_was_not_there_at_the_start_waits_for_a_person(self):
        world = World({LAN}, network="router of a hotel")
        doors = self.make(world, "127.0.0.1", LAN)
        self.assertTrue(doors.open())
        world.here.add("127.0.0.1")
        for _ in range(6):
            doors.look()
        self.assertEqual(doors.hosts(), [LAN])

    def test_an_address_like_tailscale_opens_when_it_comes(self):
        doors_module.is_home = is_home   # the loopback plays an address that no router gives out
        world = World({LAN})
        doors = self.make(world, "127.0.0.1", LAN)
        doors.open()
        world.here.add("127.0.0.1")
        doors.look()
        self.assertEqual(doors.hosts(), ["127.0.0.1", LAN])
        self.assertTrue(self.answers("127.0.0.1", doors.port))

    def test_without_any_address_it_does_not_start(self):
        self.assertFalse(self.make(World(set()), "127.0.0.1").open())


class OneMemory(test_say.Disturbed):
    """What came through one address counts at the other one too."""

    def setUp(self):
        super().setUp()
        first = self.server
        self.other = Server(("127.0.0.1", 0), first.RequestHandlerClass, first.context)
        serve_in_thread(self.other)
        self.addCleanup(self.other.server_close)
        self.addCleanup(self.other.shutdown)

    def at(self, server, *call, **more):
        self.phone.address = server.server_address
        return self.phone.ask(*call, **more)

    def test_a_signature_counts_once_on_all_addresses(self):
        self.agent("slow")
        headers = self.phone.headers("GET", "/v2/agents")
        self.assertEqual(self.at(self.server, "GET", "/v2/agents", headers=headers)[0], 200)
        for server in (self.server, self.other):
            status, body = self.at(server, "GET", "/v2/agents", headers=headers)
            self.assertEqual((status, body["error"]), (401, "repeated"))

    def test_one_door_that_closes_leaves_the_questions_open(self):
        doors = Doors(["127.0.0.1"], 0, self.server.RequestHandlerClass, self.server.context, say=lambda text: None)
        doors.open()
        doors.close()
        self.assertIsNotNone(self.server.RequestHandlerClass.desk.door)

    def test_the_same_message_through_the_other_address_is_typed_once(self):
        pin, process = self.agent("slow")
        body = {"id": str(uuid.uuid4()), "pin": pin, "process": process, "text": "only once"}
        answers = [self.at(server, "POST", "/v2/say", body)[1] for server in (self.server, self.other)]
        self.assertEqual(answers[0], answers[1])
        time.sleep(0.5)
        self.assertEqual(self.log().count(b"only once"), 1, self.log())


for inherited in dir(test_say.Disturbed):   # its own tests run in their own file
    if inherited.startswith("test_"):
        setattr(OneMemory, inherited, None)


class Command(unittest.TestCase):
    def test_serve_opens_what_is_here_and_waits_for_the_rest(self):
        absent = "192.168.255.254"
        if address_is_here(absent):
            self.skipTest(f"NOT RUN: {absent} is configured on this computer")
        kovan = shutil.which("true")
        with tempfile.TemporaryDirectory(dir="/tmp") as name:
            command = [sys.executable, "-B", str(ROOT / "server" / "kovan-app"), "--state-dir", f"{name}/state", "serve",
                       "--host", absent, "--host", "127.0.0.1", "--port", "0", "--kovan", kovan]
            serve = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                                     env={"PATH": "/usr/bin:/bin", "HOME": name},
                                     preexec_fn=lambda: signal.signal(signal.SIGINT, signal.SIG_DFL))   # also under "&"
            self.addCleanup(serve.communicate)
            self.addCleanup(serve.kill)
            lines = [serve.stdout.readline(), serve.stdout.readline()]
            self.assertIn(f"{absent} is not an address of this computer now; start serve again when it is", lines[0])
            self.assertIn("serving https://127.0.0.1:", lines[1])
            endpoint = json.loads(Path(name, "state", "endpoint.json").read_text())
            self.assertEqual((endpoint["host"], endpoint["pid"]), ("127.0.0.1", serve.pid))
            second = subprocess.run(command, capture_output=True, text=True, timeout=20, check=False,
                                    env={"PATH": "/usr/bin:/bin", "HOME": name})
            self.assertEqual(second.returncode, 2)
            self.assertIn("runs already", second.stderr)
            os.kill(serve.pid, signal.SIGINT)
            self.assertEqual(serve.wait(10), 0)

    def test_serve_says_that_a_firewall_is_on(self):
        """Where another computer has brought the phone nobody runs `pair`: only this window, or the journal, can say it."""
        with tempfile.TemporaryDirectory(dir="/tmp") as name:
            for on in ("no", "yes"):
                Path(name, on).write_text(f"ENABLED={on}\n")
                with self.subTest(on=on):
                    child = f"import sys; from pathlib import Path; from kovan_app import cli; cli.WALL = Path({str(Path(name, on))!r}); sys.exit(cli.main(sys.argv[1:]))"
                    serve = subprocess.Popen([sys.executable, "-B", "-c", child, "--state-dir", f"{name}/state-{on}", "serve", "--host", "192.168.255.254",
                                              "--host", "127.0.0.1", "--port", "0", "--kovan", shutil.which("true")], stdout=subprocess.PIPE,
                                             stderr=subprocess.STDOUT, text=True, env={"PATH": "/usr/bin:/bin", "HOME": name, "PYTHONPATH": str(ROOT / "server")})
                    self.addCleanup(serve.communicate)
                    self.addCleanup(serve.kill)
                    said = ""
                    while "Ctrl-C stops" not in said:   # its last line
                        line = serve.stdout.readline()
                        self.assertTrue(line, said)
                        said += line
                    self.assertEqual("This computer's firewall is on." in said, on == "yes", said)
                    serve.kill()
                    serve.wait()   # it writes into the folder until it has ended


if __name__ == "__main__":
    unittest.main()
