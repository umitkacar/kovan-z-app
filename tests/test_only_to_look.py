"""A KOVAN whose owner lets nobody type from outside: the phone has to know it before a person has written something."""

import json
import os
import shutil
import sys
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app.terminal import View, ending  # noqa: E402


class OnlyToLook(test_terminal.Live):
    def setUp(self):
        super().setUp()
        source = Path(test_terminal.KOVAN).resolve().parent.parent
        for part in ("bin/kovan", "lib/kovan/tmux"):   # an installation of its own, for the rule stands beside the program
            (self.tmp / "its" / part).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source / part, self.tmp / "its" / part)
        object.__setattr__(self.kovan, "program", str(self.tmp / "its/bin/kovan"))
        self.rule = self.tmp / "its/lib/kovan/activity.toml"
        self.tmux("-f", "/dev/null", "new-session", "-d", "-s", "work", "-x", "100", "-y", "30", "cat")

    def refusal(self):
        session, = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]
        return session["panes"][0]["reach"]["refusal"]

    def says(self):
        """What KOVAN itself says when somebody wants to type."""
        reach = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]
        view = View(*self.kovan.view(reach["pin"], reach["process"]))
        self.addCleanup(view.close)
        end = test_terminal.time.monotonic() + 1.5
        while view.child.poll() is None and test_terminal.time.monotonic() < end:
            test_terminal.time.sleep(0.05)
        return ending(view.last_words(), False)[1] if view.child.poll() is not None else None

    def test_the_phone_knows_what_kovan_would_say(self):
        its = f'socket = "{self.tmux("display-message", "-p", "#{socket_path}")}"\nfile = "/nowhere"\n'
        for rule, refusal in ((None, None), (its, "managed"), ('socket = "/another"\nfile = "/nowhere"\n', None), ("not toml [", "managed"), (its + "more = 1\n", "managed")):
            self.rule.unlink(missing_ok=True)
            if rule is not None:
                self.rule.write_text(rule)
            with self.subTest(rule=rule):
                self.assertEqual((self.refusal(), self.says()), (refusal, refusal))

    def test_no_stop_is_offered_where_no_key_arrives(self):
        """A phone takes the button from her turn. The key goes the same way as any other, and KOVAN refuses it."""
        reach = lambda: self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]   # noqa: E731
        who = reach()
        folder = self.tmp / ".claude" / "sessions"
        folder.mkdir(parents=True)
        (folder / f"{who['process'].split('.')[0]}.json").write_text(json.dumps(
            {**test_terminal.note(who["process"], str(uuid.uuid4()), "busy"), "statusUpdatedAt": 5000, "startedAt": 1000}))
        turn = reach()["turn"]
        self.assertIsNotNone(turn)
        self.rule.write_text("not toml [")
        status, body = self.phone.ask("POST", "/v2/stop", {"id": str(uuid.uuid4()), "pin": who["pin"], "process": who["process"], "turn": turn})
        self.assertEqual((status, body.get("refusal")), (409, "managed"), body)
        self.assertEqual((reach()["refusal"], reach()["turn"]), ("managed", None))

    def test_a_feed_named_by_the_surroundings(self):
        os.environ["KOVAN_ACTIVITY_FILE"] = str(self.tmp / "feed.json")
        self.assertEqual(self.refusal(), "managed")


if __name__ == "__main__":
    unittest.main()
