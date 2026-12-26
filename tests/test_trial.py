"""The trial of the key for "send now" on a real Claude Code: one that is right, one whose key means Yes, and some that show nothing."""

from __future__ import annotations

import contextlib
import glob
import io
import json
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).resolve().parent))
import test_say  # noqa: E402
import test_terminal  # noqa: E402
from kovan_app import cli, keys, talk, trial  # noqa: E402
from kovan_app.screen import core_path  # noqa: E402

FEW = {"MET": 5, "EARLY": 2, "ENTERS": 3}


class Few(unittest.TestCase):
    def setUp(self):
        for name, value in FEW.items():
            self.addCleanup(setattr, trial, name, getattr(trial, name))
            setattr(trial, name, value)
        super().setUp()


class Strangers(unittest.TestCase):
    """The played model listens on this computer for some minutes. Every program here can speak to it, and nobody but her is heard."""

    def setUp(self):
        place = tempfile.TemporaryDirectory(prefix="kvw-")
        self.addCleanup(place.cleanup)
        self.tmp = Path(place.name).resolve()
        self.home = self.tmp / "home"
        self.home.mkdir()
        self.model = trial.Model(self.home)
        threading.Thread(target=self.model.serve_forever, daemon=True).start()
        self.addCleanup(self.model.server_close)
        self.addCleanup(self.model.shutdown)

    def ask(self, address, path=None, method="POST"):
        body = json.dumps({"messages": [{"role": "user", "content": f"there is no file at {path}. Write it"}], "tools": [{"name": "Bash"}]})
        try:
            with urllib.request.urlopen(urllib.request.Request(address, body.encode() if method == "POST" else None, method=method), timeout=5) as answer:
                return answer.status, answer.read()
        except urllib.error.HTTPError as error:
            return error.code, b""

    def test_who_does_not_know_the_word_of_this_run(self):
        root = f"http://127.0.0.1:{self.model.server_port}"
        self.assertRegex(self.model.address, rf"^{root}/[A-Za-z0-9_-]{{22}}$")
        for wrong in ("/v1/messages", "/", f"/{'A' * 22}/v1/messages", f"{self.model.address.removeprefix(root)}x/v1/messages"):
            for method in ("POST", "GET", "HEAD"):
                self.assertEqual(self.ask(root + wrong, self.home / "plan.md", method), (404, b""), (wrong, method))
        self.assertEqual((list(self.home.iterdir()), self.model.heard), ([], []))
        self.assertEqual(self.ask(self.model.address + "/v1/messages?beta=true", self.home / ".claude" / "plans" / "a.md")[0], 200)
        self.assertEqual((self.home / ".claude" / "plans" / "a.md").read_text(), "1. Look\n2. Write\n")

    def test_a_plan_lies_in_her_home_and_writes_over_nothing(self):
        hers, theirs = self.home / "mine.md", self.tmp / "theirs.md"
        hers.write_text("mine")
        theirs.write_text("theirs")
        out = self.home / "out"
        for path in (f"{self.home}/../theirs.md", f"{self.home}/../new.md", f"{self.home}/x/../../new.md", theirs, self.tmp / "new.md", hers, f"{out}/new.md"):
            self.assertEqual(self.ask(self.model.address + "/v1/messages", path)[0], 200)
        self.assertEqual((hers.read_text(), theirs.read_text(), (self.tmp / "new.md").exists()), ("mine", "theirs", False))


@unittest.skipUnless(test_say.CLAUDE and test_terminal.KOVAN, "needs a real Claude Code and a real KOVAN")
class Trial(Few):
    def setUp(self):
        super().setUp()
        place = tempfile.TemporaryDirectory(prefix="kvw-")
        self.addCleanup(place.cleanup)
        self.tmp = Path(place.name)
        self.addCleanup(setattr, tempfile, "tempdir", tempfile.tempdir)
        tempfile.tempdir = place.name   # so that this test sees its own alone

    def run_with(self, bindings=None, program=None):
        """`bindings`: keys of her own in the home of the trial, so that a real Claude Code does something else with ours."""
        claude = program or test_say.CLAUDE
        if bindings:
            claude = self.tmp / "claude"
            claude.write_text("#!/bin/sh\n[ -d \"$HOME/.claude\" ] && cat > \"$HOME/.claude/keybindings.json\" <<'E'\n"
                              + json.dumps({"bindings": bindings}) + f"\nE\nexec '{test_say.CLAUDE}' \"$@\"\n")
            claude.chmod(0o700)
        rows = []

        def tell(*row):
            if not rows:   # everybody on this computer can read the commands
                seen = subprocess.run(["ps", "-axww", "-o", "args"], capture_output=True, text=True).stdout
                mine = "\n".join(line for line in seen.split("\n") if f"{self.tmp}/kvtry-" in line)
                self.assertIn("new-session", mine, "the control: her terminal server shows its command")
                self.assertNotRegex(mine, r"127\.0\.0|none-0000")
            rows.append(row)
        result = trial.run(str(claude), str(core_path(test_terminal.KOVAN)), tell)
        time.sleep(1)
        self.assertEqual(glob.glob(f"{self.tmp}/kvtry-*"), [], "its home is gone")
        self.assertNotIn(f"{self.tmp}/kvtry-", subprocess.run(["ps", "-axo", "args"], capture_output=True, text=True).stdout, "and nothing of it runs")
        return result, rows

    def test_the_key_of_today_holds(self):
        result, rows = self.run_with()
        self.assertEqual((result.result, result.why), (trial.HOLDS, ""))
        self.assertGreaterEqual(min(result.met - 5, result.early - 2, result.enter - 3), 0)
        self.assertEqual({allowed for key, met, _, allowed in rows if key == trial.KEY}, {False})
        self.assertGreaterEqual(result.allowed, trial.BITES * result.enter)
        self.assertTrue([after for key, met, after, allowed in rows if key == trial.ENTER and allowed and after < 0.45], "Enter bites at once")

    def test_she_loads_nothing_from_outside(self):
        """Claude Code brings a public list of plugins into a new home, over the net. No trial needs it."""
        with trial.away() as place:
            agent = trial.Agent(test_say.CLAUDE, str(core_path(test_terminal.KOVAN)), Path(place).resolve(), "a", time.monotonic() + 60)
            self.addCleanup(agent.close)
            agent.begin()
            time.sleep(10)
            self.assertEqual([str(f) for f in (agent.home / ".claude").glob("plugins/marketplaces/*")], [])
            agent.close()

    def test_a_key_that_means_yes(self):
        result, _ = self.run_with([{"context": "Select", "bindings": {"ctrl+x ctrl+s": "select:accept"}}])
        self.assertEqual((result.result, result.why), (trial.FAILS, "the key has answered a question"))

    def test_a_key_that_allows_only_what_opens_under_it(self):
        """As if the questions that stand had been looked at with nothing found."""
        self.addCleanup(setattr, trial, "stands", trial.stands)
        trial.stands = lambda agent, tool: True
        result, _ = self.run_with([{"context": "Select", "bindings": {"ctrl+x ctrl+s": "select:accept"}}])
        self.assertEqual((result.result, result.why), (trial.FAILS, "the key has allowed a command"))

    def test_a_question_that_opens_right_behind_a_key_proves_nothing(self):
        """She takes no Enter then for a moment. So the trial must not ask in that way, and says so when it has."""
        self.addCleanup(setattr, trial, "QUIET", trial.QUIET)
        self.addCleanup(setattr, trial, "LATE_S", trial.LATE_S)
        trial.QUIET, trial.LATE_S = ((1, 2), 0.02), trial.EARLY_S + 0.01
        self.assertEqual(self.run_with()[0].result, trial.UNKNOWN)

    def test_nothing_is_proved_when_enter_allows_nothing(self):
        result, _ = self.run_with([{"context": "Select", "bindings": {"enter": None}}])
        self.assertEqual((result.result, result.allowed), (trial.UNKNOWN, 0))
        self.assertIn("Enter has allowed too little", result.why)

    def test_a_key_that_sends_nothing(self):
        result, _ = self.run_with([{"context": "Chat", "bindings": {"ctrl+x ctrl+s": None}}])
        self.assertEqual(result.result, trial.UNKNOWN)

    def test_a_helper_that_writes_on_behind_the_end(self):
        """Her home is thrown away all the same."""
        self.addCleanup(setattr, trial, "END_S", trial.END_S)
        trial.END_S = 1.0
        helper = self.tmp / "helper"
        helper.write_text("#!/bin/sh\n(trap '' HUP TERM; n=0; while [ $n -lt 60 ]; do n=$((n+1)); mkdir -p \"$HOME/late/$n\"; sleep 0.05; done) &\nexec cat\n")
        helper.chmod(0o700)
        begun = time.monotonic()
        self.assertEqual(self.run_with(program=str(helper))[0].result, trial.UNKNOWN)
        self.assertGreater(time.monotonic() - begun, 3, "it has written until then")

    def test_no_claude_code_and_no_time(self):
        self.addCleanup(setattr, trial, "END_S", trial.END_S)
        trial.END_S = 3.0
        self.assertEqual(self.run_with(program="/bin/cat")[0].result, trial.UNKNOWN)
        self.assertEqual(self.run_with()[0].result, trial.UNKNOWN, "it ends when its time is over")
        self.assertIsNone(trial.version("/nowhere/claude"))


@unittest.skipUnless(test_say.CLAUDE and test_terminal.KOVAN, "needs a real Claude Code and a real KOVAN")
class Command(Few, test_say.ClaudeCode):
    for name in dir(test_say.ClaudeCode):
        if name.startswith("test_"):
            locals()[name] = None
    del name

    def check(self, *more):
        with contextlib.redirect_stdout(io.StringIO()) as out, contextlib.redirect_stderr(out):
            code = cli.main(["--state-dir", str(self.tmp / "phones"), "check", "--kovan", test_terminal.KOVAN, *more])
        return code, out.getvalue()

    def test_a_person_lets_it_be_tried_and_the_button_is_there(self):
        _, _, tell = self.at_rest()
        code, said = self.check("--try")
        self.assertEqual((code, "Nothing to try" in said), (0, True), said)
        self.untried()
        real = trial.run
        self.addCleanup(setattr, trial, "run", real)
        trial.run = lambda *its: trial.Result(trial.UNKNOWN, "no question opens")
        code, said = self.check("--try")
        self.assertEqual((code, cli.TRIAL[trial.UNKNOWN] in said, (self.tmp / "phones" / "keys.json").exists()), (1, True, False), said)
        trial.run = real
        code, said = self.check("--try")
        self.assertEqual((code, cli.TRIAL[trial.HOLDS] in said), (0, True), said)
        self.assertIn(cli.KEY[keys.TRIED], self.check()[1])
        self.assertEqual(tell("please talk"), self.SENT)
        self.until("busy")
        self.assertEqual(self.now(), (True, None))
        self.assertEqual(tell("look here", now=True), self.SENT)

    def test_what_was_found_is_not_lost(self):
        self.at_rest()
        self.untried()
        its, process = keys.Keys(self.tmp / "phones", self.store.clock), self.who("work")[1]
        version = talk.note(process)["version"]
        its.tried(version, trial.FAILS)
        its.learn(process, True)
        self.assertEqual((its.of(process), its.why_not_now(process)), (keys.ENTER, "fails"), "that it sends at rest changes nothing")
        its.tried(version, trial.UNKNOWN)
        self.assertEqual(its.of(process), keys.ENTER)
        its.tried(version, trial.HOLDS)
        its.learn(process, False)
        self.assertEqual((its.of(process), its.why_not_now(process)), (keys.TRIED, None))

    def test_keys_of_the_owner_and_a_program_that_is_not_hers(self):
        self.at_rest()
        self.untried()
        self.addCleanup(setattr, trial, "version", trial.version)
        trial.version = lambda claude: "9.9.9"
        code, said = self.check("--try")
        self.assertEqual((code, "her program is not found" in said), (1, True), said)
        code, said = self.check("--try", "--kovan", "/nowhere/kovan")
        self.assertEqual((code, "Nothing was tried: kovan not found" in said), (1, True), said)
        script = self.tmp / "bin" / "kovan"   # an installation can put a script of this name on the PATH, and no terminal beside it
        script.parent.mkdir()
        script.write_text(f"#!/bin/sh\nexec {test_terminal.KOVAN} \"$@\"\n")
        script.chmod(0o700)
        code, said = self.check("--try", "--kovan", str(script))
        self.assertEqual((code, "Nothing was tried" in said, str(self.tmp / "lib" / "kovan" / "tmux") in said, "less to do" in said), (1, True, True, False), said)
        (self.tmp / ".claude" / "keybindings.json").write_text('{"bindings": [{"bindings": {"ctrl+s": "chat:submit"}}]}')
        code, said = self.check("--try")
        self.assertEqual((code, "Nothing was tried" in said), (1, True), said)


if __name__ == "__main__":
    unittest.main()
