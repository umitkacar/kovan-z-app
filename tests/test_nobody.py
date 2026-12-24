"""A KOVAN without any session: after each start of the computer it is so. The hive is empty and nothing is broken, and the first
agent can be started from the phone. On a real KOVAN whose server does not run when the tests begin."""

import json
import os
import signal
import subprocess
import sys
import threading
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_tasks  # noqa: E402
import test_terminal  # noqa: E402
from kovan_app import tasks  # noqa: E402
from kovan_app.kovan import Kovan, KovanError  # noqa: E402

KOVAN = test_terminal.KOVAN


def program(path: Path, text: str) -> str:
    path.write_text(text)
    path.chmod(0o755)
    return str(path)


class Nobody(test_tasks.Given):
    locals().update({name: None for name in dir(test_tasks.Given) if name.startswith("test_")})

    def with_kovan(self, kovan):
        self.server.RequestHandlerClass.kovan = self.tasks.kovan = kovan

    def ready(self):
        self.known()
        self.starter()

    def start_one(self, id=None):
        return self.phone.ask("POST", "/v2/agents/new", {"id": id or str(uuid.uuid4()), "project": tasks.project_id(str(self.garden))})

    def all_sessions(self):
        return sorted(self.tmux("list-sessions", "-F", "#{session_name}").split())

    def test_an_empty_hive_is_no_error(self):
        self.known()
        for name in ("no socket", "a socket that nobody listens on"):
            with self.subTest(name):
                status, body = self.phone.ask("GET", "/v2/agents")
                self.assertEqual((status, body["data"]["sessions"]), (200, []))
                inbox = body["data"]["inbox"]
                self.assertEqual((inbox["complete"], inbox["errors"], inbox["items"]), (True, [], []))
                status, body = self.phone.ask("GET", "/v2/projects")
                self.assertEqual((status, [p["agents"] for p in body["data"]["projects"]]), (200, [0]))
                self.assertEqual(self.phone.ask("GET", "/v2/happened")[0], 200)
                checks = {c["id"]: c["state"] for c in self.phone.ask("GET", "/v2/check")[1]["data"]["checks"]}
                self.assertEqual(checks["kovan"], "ok")
            who = self.pane("work", "exec cat")
            self.tmux("kill-server")
            time.sleep(0.3)
        self.assertEqual(self.phone.ask("GET", f"/v2/lines?pin={who[0]}&process={who[1]}"), (409, {"version": 2, "error": "changed"}),
                         "her pane is gone; KOVAN did not fail")
        self.assertEqual(self.all_sessions(), [], "a reading begins nothing")

    def test_a_kovan_that_fails_is_not_called_empty(self):
        closed = self.tmp / "closed"
        closed.mkdir()
        (closed / "s").touch()
        os.chmod(closed, 0)
        self.addCleanup(os.chmod, closed, 0o700)
        # An update has moved it while this host runs. Without an answer iOS sends the same signed call again by itself, and the phone shows "repeated".
        for name, kovan in (("a program that is not there any more", Kovan(str(self.tmp / "gone" / "bin" / "kovan"), socket=self.sock)),
                            ("no right to look", Kovan(KOVAN, socket=str(closed / "s"))),
                            ("a program that says nothing", Kovan(program(self.tmp / "silent", "#!/bin/sh\nexit 3\n"), socket=self.sock))):
            with self.subTest(name):
                self.with_kovan(kovan)
                self.assertFalse(kovan.empty() and name == "no right to look")
                self.assertEqual(self.phone.ask("GET", "/v2/agents"), (502, {"version": 2, "error": "kovan_failed"}))

    def test_the_first_one_is_started_from_the_phone(self):
        self.ready()
        os.environ.update(TMUX="/x,1,0", TMUX_PANE="%9", KOVAN_BIN=KOVAN, KOVAN_SECRET_OF_THE_HOST="x")
        status, body = self.start_one()
        self.assertEqual(status, 200, body)
        self.assertEqual(self.all_sessions(), ["kovan-garden", "main"])
        end = time.monotonic() + 10
        while time.monotonic() < end and not body["agent"]:
            body = {"agent": next((a for a in ({"name": p["session"]} for p in self.kovan.panes()) if a["name"] == "kovan-garden"), None)}
        self.assertEqual(body["agent"]["name"], "kovan-garden")
        self.assertEqual(os.path.realpath(self.tmux("display-message", "-p", "-t", "main", "#{pane_current_path}")), os.path.realpath(self.tmp))
        names = {line.split("=")[0] for line in self.tmux("show-environment", "-g").splitlines()}
        self.assertIn("HOME", names)
        self.assertEqual([n for n in names if n.startswith("KOVAN_") or n in ("TMUX", "TMUX_PANE")], [], "nothing of the host's own")
        self.assertEqual(len(self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]), 2)

    def test_a_task_starts_it_too_and_a_task_for_somebody_does_not(self):
        self.ready()
        self.assertEqual(self.new("For her.", agent=("1.2.3.4.5.6", "7.8")), (409, {"version": 2, "error": "agent_ended"}))
        time.sleep(0.5)
        self.assertEqual(self.all_sessions(), [])
        id = self.new("One.")[1]["task"]["id"]
        self.task(id, "working", wait=15)
        self.assertEqual(self.all_sessions(), ["kovan-garden", "main"])

    def test_many_wishes_in_one_moment(self):
        self.ready()
        same, got = str(uuid.uuid4()), []
        ids = [same, same, str(uuid.uuid4()), str(uuid.uuid4())]
        threads = [threading.Thread(target=lambda i=i: got.append(self.start_one(i)[0])) for i in ids]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join()
        self.assertEqual(got, [200] * 4)
        self.assertEqual(self.all_sessions(), ["kovan-garden", "kovan-garden-2", "kovan-garden-3", "main"], "one of each id, one main")

    def test_a_server_that_begins_between_two_questions(self):
        """The first question finds no server, another wish begins one, and the second question finds it not empty."""
        self.ready()
        empty = Kovan.empty
        self.addCleanup(setattr, Kovan, "empty", empty)

        def begun_meanwhile(kovan):
            Kovan.empty = empty
            kovan.begin()
            return empty(kovan)
        Kovan.empty = begun_meanwhile
        self.assertEqual(self.start_one()[0], 200)
        self.assertEqual(self.all_sessions(), ["kovan-garden", "main"])

    def test_a_name_that_is_taken_meanwhile(self):
        """Two starts in one moment read the same list of names. Here the list is an old one for everybody."""
        self.ready()
        core = self.tmp / "core"   # its core lies beside the program
        core.mkdir()
        program(core / "tmux", f"""#!/bin/sh
case " $* " in *" list-sessions "*) echo main; exit 0;; esac
exec "{test_terminal.core_path(KOVAN)}" "$@"
""")
        self.with_kovan(Kovan(program(self.tmp / "old-list", f'#!/bin/sh\nexec "{KOVAN}" "$@"\n'), socket=self.sock))
        for _ in range(3):
            self.assertEqual(self.start_one()[0], 200)
        self.assertEqual(self.all_sessions(), ["kovan-garden", "kovan-garden-2", "kovan-garden-3", "main"])

    def test_a_start_that_fails_leaves_nothing(self):
        self.ready()
        id = str(uuid.uuid4())
        self.with_kovan(Kovan(program(self.tmp / "broken", f"""#!/bin/sh
case " $* " in *" start "*) echo "kovan: no more room" >&2; exit 1;; esac
exec "{KOVAN}" "$@"
"""), socket=self.sock))
        core = self.tmp / "core"   # its core lies beside the program
        core.mkdir()
        program(core / "tmux", f'#!/bin/sh\nexec "{test_terminal.core_path(KOVAN)}" "$@"\n')
        self.assertEqual(self.start_one(id), (502, {"version": 2, "error": "kovan_failed"}))
        with self.tasks.book.open(write=False) as data:
            self.assertEqual(data.get("opened", []), [])
        self.with_kovan(self.kovan)
        self.assertEqual(self.start_one(id)[0], 200, "the same id may try again")
        self.assertEqual(self.all_sessions(), ["kovan-garden", "main"])

    def test_a_host_that_falls_in_between(self):
        """The id stands in the book before KOVAN is begun, so nobody is started twice."""
        self.ready()
        id, begin = str(uuid.uuid4()).upper(), Kovan.begin
        self.addCleanup(setattr, Kovan, "begin", begin)

        def falls(its):
            begin(its)
            raise SystemExit
        Kovan.begin = falls
        with self.assertRaises(SystemExit):
            self.tasks.new_agent(self.phone.id, id, tasks.project_id(str(self.garden)))
        Kovan.begin = begin
        self.assertEqual(self.start_one(id), (200, {"version": 2, "agent": None}))
        self.assertEqual(self.all_sessions(), ["main"])
        self.assertEqual(self.start_one()[0], 200)
        self.assertEqual(self.all_sessions(), ["kovan-garden", "main"])

    def test_a_server_that_others_lead_is_never_begun(self):
        self.ready()
        os.environ["KOVAN_ACTIVITY_FILE"] = str(self.tmp / "feed.json")
        self.assertEqual(self.start_one()[0], 502)
        self.assertEqual(self.all_sessions(), [])
        with self.assertRaises(KovanError):
            self.kovan.begin()

    def test_the_server_of_kovan_itself(self):
        """Named kovan it is the one that a plain `kovan start` makes, with KOVAN's own settings; the owner finds it there."""
        said = self.tmp / "said"
        Kovan(program(self.tmp / "writes", f'#!/bin/sh\necho "$@" >> "{said}"\n'), server="kovan").begin()
        Kovan(program(self.tmp / "writes", f'#!/bin/sh\necho "$@" >> "{said}"\n'), server="other").begin()
        self.assertEqual(said.read_text().splitlines(), ["start --detach main", "-L other start --detach main"])
        its = Kovan(KOVAN, server="kovan")
        self.addCleanup(subprocess.run, [str(test_terminal.core_path(KOVAN)), "-L", "kovan", "kill-server"], capture_output=True)
        self.assertTrue(its.empty())
        its.begin()
        self.assertEqual([p["session"] for p in its.panes()], ["main"])

    def test_it_goes_on_when_the_host_is_killed(self):
        code = f"import time; from kovan_app.kovan import Kovan; Kovan({KOVAN!r}, socket={self.sock!r}).begin(); print('begun', flush=True); time.sleep(60)"
        host = subprocess.Popen([sys.executable, "-B", "-c", code], stdout=subprocess.PIPE, text=True, start_new_session=True,
                                env={**os.environ, "PYTHONPATH": str(Path(__file__).parent.parent / "server")})
        self.addCleanup(host.stdout.close)
        self.assertEqual(host.stdout.readline(), "begun\n")
        os.killpg(host.pid, signal.SIGKILL)
        host.wait(10)
        time.sleep(0.5)
        self.assertEqual(self.all_sessions(), ["main"])

    def test_an_old_kovan_stays_old(self):
        checks = {c["id"]: c["state"] for c in self.phone.ask("GET", "/v2/check")[1]["data"]["checks"]}
        self.assertEqual(checks["kovan"], "ok")
        (self.tmp / "core").mkdir()
        program(self.tmp / "core" / "tmux", f'#!/bin/sh\nexec "{test_terminal.core_path(KOVAN)}" "$@"\n')
        self.with_kovan(Kovan(program(self.tmp / "old", "#!/bin/sh\necho 'kovan snapshot [--json] [--names] [--clients]'\nexit 1\n"), socket=self.sock))
        checks = {c["id"]: c["state"] for c in self.phone.ask("GET", "/v2/check")[1]["data"]["checks"]}
        self.assertEqual(checks["kovan"], "old", "without a session its help is all that can be asked")


if __name__ == "__main__":
    unittest.main()
