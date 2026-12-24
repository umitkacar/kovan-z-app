"""The host forgets the session of the agent that has started it. A real host as a process of its own, a real KOVAN without a server,
a phone that starts the first agent, and what is there then: in the surroundings of the server and in those of the agent."""

import json
import os
import subprocess
import sys
import tempfile
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import of_a_session, tasks  # noqa: E402
from kovan_app.screen import core_path  # noqa: E402
from kovan_app.store import Store  # noqa: E402

KOVAN = test_terminal.KOVAN
VALUE = "of-another-session"
STAY = ("CLAUDE_CODE_OAUTH_TOKEN", "CLAUDE_CODE_OAUTH_REFRESH_TOKEN", "CODEX_ACCESS_TOKEN", "CLAUDE_CONFIG_DIR", "CODEX_HOME",
        "CLAUDE_CODE_EFFORT_LEVEL", "CODEX_SANDBOX")
NEW = "CLAUDE_CODE_OF_TOMORROW_TOKEN"
# Folders below /tmp are no projects for a person. Here they are, as in the other tests of the tasks.
HOST = "import sys; sys.path.insert(0, sys.argv.pop(1)); from kovan_app import cli, tasks; tasks.TEMPORARY = (); sys.exit(cli.main())"


class TheNames(unittest.TestCase):
    def test_what_goes_what_stays_and_what_is_said(self):
        its = {**dict.fromkeys((*of_a_session.NAMES, *STAY, NEW, "HOME", "MY_TOKEN"), "x"), "GIT_EDITOR": "true"}
        self.assertEqual(of_a_session.leave_behind(its), [NEW])
        self.assertEqual(set(its), {*STAY, NEW, "HOME", "MY_TOKEN"})
        self.assertEqual(of_a_session.leave_behind(its), [NEW], "a second time changes nothing")

    def test_the_editor_of_a_person_stays(self):
        for editor in ("vim", "true --wait", "/usr/bin/true", ""):
            its = {"GIT_EDITOR": editor}
            of_a_session.leave_behind(its)
            self.assertEqual(its, {"GIT_EDITOR": editor})

    def test_every_end_is_said(self):
        self.assertEqual(len(set(of_a_session.NAMES)), 30)
        for end in of_a_session.ENDS:
            for begin in ("CLAUDE_NEW", "CODEX_NEW"):
                self.assertEqual(of_a_session.leave_behind({begin + end: "x"}), [begin + end])
        self.assertEqual(of_a_session.leave_behind({"CLAUDE_\x1b[2J_TOKEN": "x"}), [], "nothing that a window would obey")


@unittest.skipUnless(KOVAN and os.path.isabs(KOVAN), "NOT RUN: needs KOVAN_BIN")
class AHostThatAnAgentHasStarted(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix="kof-", dir="/tmp", ignore_cleanup_errors=True)
        self.addCleanup(folder.cleanup)
        self.tmp = Path(folder.name).resolve()
        self.sock = str(self.tmp / "s")
        self.addCleanup(self.tmux, "kill-server")
        for name in ("bin", "garden", ".claude/projects/garden", "config"):
            (self.tmp / name).mkdir(parents=True)
        (self.tmp / ".claude/projects/garden/a.jsonl").write_text(json.dumps({"cwd": str(self.tmp / "garden")}) + "\n")
        (self.tmp / "config/projects/garden").mkdir(parents=True)
        claude = self.tmp / "bin" / "claude"
        claude.write_text('#!/bin/sh\nenv > "$HOME/hers.new" && mv "$HOME/hers.new" "$HOME/hers"\nexec cat\n')
        claude.chmod(0o755)

    def tmux(self, *args):
        return subprocess.run([str(core_path(KOVAN)), "-f", "/dev/null", "-S", self.sock, *args], capture_output=True, text=True,
                              timeout=20, check=False).stdout

    def host(self, **more):
        its = {"PATH": f"{self.tmp}/bin:/usr/bin:/bin", "HOME": str(self.tmp), "TMUX_TMPDIR": str(self.tmp), "SHELL": "/bin/sh", **more}
        log = self.tmp / "log"
        with log.open("w") as out:
            serve = subprocess.Popen([sys.executable, "-B", "-c", HOST, str(test_terminal.ROOT / "server"), "--state-dir", str(self.tmp / "state"),
                                      "serve", "--host", "127.0.0.1", "--port", "0", "--kovan", KOVAN, "-S", self.sock],
                                     env=its, stdin=subprocess.DEVNULL, stdout=out, stderr=out)
        self.addCleanup(serve.wait, 10)
        self.addCleanup(serve.terminate)
        end = time.monotonic() + 20
        while "Ctrl-C stops" not in log.read_text() and time.monotonic() < end and serve.poll() is None:
            time.sleep(0.05)
        self.assertIn("serving https://127.0.0.1:", log.read_text())
        return log

    def phone(self):
        endpoint = json.loads((self.tmp / "state" / "endpoint.json").read_text())
        phone = test_terminal.Phone(self.tmp, (endpoint["host"], endpoint["port"]), endpoint["fingerprint"])
        store = Store(self.tmp / "state")
        code, _ = store.new_code()
        claim = phone.ask("POST", "/v2/pair", {"code": code, "device_name": "My iPhone", "key": phone.public})[1]["claim"]
        store.answer(code, True)
        phone.id = phone.ask("POST", "/v2/pair", {"code": code, "claim": claim}, headers={})[1]["device_id"]
        return phone

    def test_nothing_of_that_session_reaches_the_agents_of_the_phone(self):
        stay = {**dict.fromkeys(STAY, "the-persons-own"), "CLAUDE_CONFIG_DIR": str(self.tmp / ".claude"), "CODEX_HOME": str(self.tmp)}
        log = self.host(**dict.fromkeys((*of_a_session.NAMES, NEW), VALUE), **stay, GIT_EDITOR="true")
        self.assertEqual(self.tmux("list-sessions"), "", "no server yet")
        status, body = self.phone().ask("POST", "/v2/agents/new", {
            "id": str(uuid.uuid4()), "project": tasks.project_id(str(self.tmp / "garden"))})
        self.assertEqual(status, 200, (body, log.read_text()))
        hers, end = self.tmp / "hers", time.monotonic() + 15
        while not hers.exists() and time.monotonic() < end:
            time.sleep(0.05)
        for where, lines in (("the server", self.tmux("show-environment", "-g")), ("the agent", hers.read_text())):
            there = dict(line.split("=", 1) for line in lines.splitlines() if "=" in line)
            self.assertIn("HOME", there, where)
            self.assertEqual([name for name in (*of_a_session.NAMES, "GIT_EDITOR") if name in there], [], where)
            self.assertEqual({name: there.get(name) for name in stay}, stay, where)
        said = log.read_text()
        self.assertEqual(said.count(NEW), 1, said)
        self.assertNotIn(VALUE, said, "a value is never said")
        self.assertEqual([name for name in (*of_a_session.NAMES, *STAY) if name in said], [])


if __name__ == "__main__":
    unittest.main()
