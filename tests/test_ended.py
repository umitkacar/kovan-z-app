"""When an agent that is done had her last word: real processes that hold a real record open, and a real KOVAN."""

import os
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_happened  # noqa: E402
import test_terminal  # noqa: E402
from kovan_app import ask, ended  # noqa: E402

DAY = Path(".codex/sessions/2026/12/20")
NAME = "rollout-2026-12-20T20-59-22-0000.jsonl"


class TheRecord(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix="kend-")
        self.addCleanup(folder.cleanup)
        self.home = Path(folder.name).resolve()
        (self.home / DAY).mkdir(parents=True)

    def file(self, path, at_s):
        path = self.home / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("a word that nobody reads\n")
        os.utime(path, (at_s, at_s))
        return path

    def holding(self, *paths):
        held = [os.open(path, os.O_RDONLY) for path in paths]
        its = subprocess.Popen(["/bin/cat"], stdin=subprocess.PIPE, pass_fds=held)
        self.addCleanup(its.wait)
        self.addCleanup(its.stdin.close)
        for number in held:
            os.close(number)
        return "{}.{}".format(*ask.family(its.pid)[0])

    def test_it_is_when_her_open_record_was_written_last(self):
        old, new = self.file(DAY / NAME, 1_797_800_000), self.file(DAY / NAME.replace("0000", "0001"), 1_797_900_000)
        self.file(DAY / NAME.replace("0000", "0002"), 1_797_990_000)   # of somebody else: not open here
        self.assertEqual(ended.done_ms(self.holding(old)), 1_797_800_000_000)
        who = self.holding(old, new)
        self.assertEqual(ended.done_ms(who), 1_797_900_000_000, "the later one of two")
        with new.open("a") as record:
            record.write("another turn\n")
        self.assertGreater(ended.done_ms(who), 1_797_900_000_000, "a new end has another time")

    def test_nobody_knows_it(self):
        """No record, a file that only looks like one, a number that belongs to another program now, a program that is gone."""
        record = self.file(DAY / NAME, 1_797_800_000)
        for other in (self.file("notes.jsonl", 1), self.file(DAY / (NAME + ".bak"), 1), self.file("sessions/rollout-1.jsonl", 1)):
            self.assertIsNone(ended.done_ms(self.holding(other)), other)
        pid, started = self.holding(record).split(".")
        self.assertIsNone(ended.done_ms(f"{pid}.{int(started) + 1}"))
        gone = subprocess.Popen(["/bin/cat"], stdin=subprocess.PIPE)
        who = "{}.{}".format(*ask.family(gone.pid)[0])
        gone.stdin.close()
        gone.wait()
        self.assertIsNone(ended.done_ms(who))


@unittest.skipUnless(test_happened.KOVAN, "no KOVAN here")
class ThePhoneHearsIt(test_terminal.Live):
    def reach(self, name, state):
        end = time.monotonic() + 15
        while time.monotonic() < end:
            pane = next(s for s in self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"] if s["session"] == name)["panes"][0]
            if pane["state"] == state and pane.get("reach"):
                return pane["reach"]
            time.sleep(0.2)
        self.fail(f"she is {pane['state']} and not {state}")

    def test_only_of_one_that_is_done(self):
        """Both hold a record open and say by themselves how they are."""
        record = self.tmp / DAY / NAME
        record.parent.mkdir(parents=True)
        record.write_text("")
        os.utime(record, (1_797_800_000, 1_797_800_000))
        for state, at in (("done", 1_797_800_000_000), ("working", None)):
            # The shell stays: on Linux KOVAN holds a report for the program that made it, and an exec is another program.
            self.pane(state, f"exec 9<'{record}'; '{test_happened.KOVAN}' report codex {state}; read nothing")
            self.assertEqual(self.reach(state, state)["done_ms"], at)


if __name__ == "__main__":
    unittest.main()
