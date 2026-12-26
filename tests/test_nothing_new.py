"""GET /v2/agents with the word of the last answer: one line when nothing is new, by a new reading of KOVAN each time."""

from __future__ import annotations

import json
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import test_say  # noqa: E402
import test_terminal  # noqa: E402

V2 = Path(__file__).parent / "contract" / "v2"


class NothingNew(test_terminal.Live):
    def agent(self):
        test_say.Disturbed.agent(self)
        self.rests()

    def rests(self):
        """The terminal gives a window its name a moment behind its start. That is something new, and rightly so."""
        seen, end = None, time.monotonic() + 10
        while time.monotonic() < end:
            now = self.asked()[1]
            if now["state"] == seen:
                return now
            seen = now["state"]
            time.sleep(0.7)
        self.fail(f"the list does not come to rest: {now}")

    def asked(self, state=None, phone=None):
        status, body = (phone or self.phone).ask("GET", "/v2/agents" + (f"?state={state}" if state is not None else ""))[:2]
        return status, body

    def test_one_line_while_nothing_happens_and_all_when_something_has(self):
        self.agent()
        status, whole = self.asked()
        self.assertEqual((status, set(whole) - {"addresses"}), (200, {"version", "captured_ms", "state", "data"}))
        self.assertRegex(whole["state"], r"^[A-Za-z0-9_-]{22}$")
        time.sleep(0.01)
        status, same = self.asked(whole["state"])
        self.assertEqual((status, same), (200, {"version": 2, "captured_ms": same["captured_ms"], "state": whole["state"], "same": True}))
        self.assertGreater(same["captured_ms"], whole["captured_ms"], "the phone sees that it has been looked at anew")
        example = json.loads((V2 / "agents.json").read_text())["same"]["reply"]["body"]
        self.assertEqual({k: type(v) for k, v in example.items()}, {k: type(v) for k, v in same.items()})
        self.assertEqual(self.asked()[1]["data"]["sessions"], whole["data"]["sessions"], "whoever sends no word gets all")
        note = json.loads(self.note.read_text())
        self.note.write_text(json.dumps({**note, "status": "busy", "statusUpdatedAt": int(time.time() * 1000)}))
        status, new = self.asked(whole["state"])
        self.assertEqual((status, "same" in new, new["state"] == whole["state"]), (200, False, False))
        self.assertIsNotNone(new["data"]["sessions"][0]["panes"][0]["reach"]["turn"])

    def test_a_handoff_grows_older_and_is_the_same(self):
        self.agent()
        self.tmux("new-window", "-d", "-t", "work", "exec cat")
        hers, other = self.tmux("list-panes", "-s", "-t", "work", "-F", "#{pane_id}").split()

        def kovan(*words):
            done = subprocess.run([test_terminal.KOVAN, "-S", self.sock, "-t", "work", *words], capture_output=True, text=True)
            self.assertEqual(done.returncode, 0, done.stderr)
            return done.stdout
        kovan("task", hers, "Mend the gate")
        id = json.loads(kovan("handoff", hers, other, "--note", "Please go on.", "--json"))["id"]
        first = self.rests()
        handed = [one for one in first["data"]["inbox"]["items"] if one["kind"] == "handoff"]
        self.assertEqual(len(handed), 1, first["data"]["inbox"])
        time.sleep(0.3)
        self.assertIn("same", self.asked(first["state"])[1])
        later = [one for one in self.asked()[1]["data"]["inbox"]["items"] if one["kind"] == "handoff"]
        self.assertGreater(later[0]["age_ms"], handed[0]["age_ms"], "whoever gets all sees the age of now")
        kovan("cancel", id)
        self.assertIn("data", self.asked(first["state"])[1], "it is gone, and that is something new")

    def test_the_word_is_of_one_phone_and_of_one_run_of_the_host(self):
        self.agent()
        mine, other = self.asked()[1]["state"], self.paired()
        self.assertIn("data", self.asked(mine, other)[1])
        self.assertNotEqual(self.asked(phone=other)[1]["state"], mine)
        self.assertIn("same", self.asked(mine)[1])
        self.server.RequestHandlerClass.word_key = b"of the next run"
        self.assertIn("data", self.asked(mine)[1])

    def test_a_kovan_that_has_died_is_not_the_same_as_before(self):
        self.agent()
        state = self.asked()[1]["state"]
        self.server.RequestHandlerClass.kovan = test_terminal.Kovan("/nowhere/kovan", socket=self.sock)
        self.assertEqual(self.asked(state), (502, {"version": 2, "error": "kovan_failed"}))

    def test_what_is_no_word(self):
        for wrong in ("", "x", "A" * 21, "A" * 23, "A" * 21 + "%0A", "A" * 21 + "."):
            self.assertEqual(self.asked(wrong), (400, {"version": 2, "error": "bad_request"}), wrong)
        self.assertIn("data", self.asked("A" * 22)[1], "a word that the host does not know")
