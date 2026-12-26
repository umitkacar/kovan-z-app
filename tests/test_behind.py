"""Claude Code behind a small program that has started her: real processes, and a note as she writes it."""
import contextlib
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parents[1] / "server"))
from kovan_app import ask, behind, kovan, talk  # noqa: E402

SESSION = "0f4b1c8e-1111-4222-8333-444455556666"
# Starts as many as it is told, each with its own words, and waits: the first program of a pane.
STARTER = """
import json, subprocess, sys, time
kids = []
for wait, own_group in json.loads(sys.argv[1]):
    time.sleep(wait)
    kids.append(subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"], start_new_session=own_group))
print(json.dumps([kid.pid for kid in kids]), flush=True)
time.sleep(60)
"""


def starts(pid):
    return ask.family(pid)[0][1]


class Behind(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.home = Path(holder.name)
        (self.home / ".claude" / "sessions").mkdir(parents=True)

    def starter(self, *kids):
        """A program with these children: how long it waits before each, and whether the child has a group of its own."""
        first = subprocess.Popen([sys.executable, "-c", STARTER, json.dumps(kids)], stdout=subprocess.PIPE, text=True, start_new_session=True)
        pids = json.loads(first.stdout.readline())
        first.stdout.close()

        def end():
            for pid in (first.pid, *pids):
                with contextlib.suppress(ProcessLookupError):
                    os.kill(pid, signal.SIGKILL)
            first.wait(10)
        self.addCleanup(end)
        return first.pid, pids

    def writes(self, pid, **change):
        begun = starts(pid)
        when = str(begun) if sys.platform == "linux" else time.strftime("%a %b %d %H:%M:%S %Y", time.gmtime(begun // 1_000_000))
        (self.home / ".claude" / "sessions" / f"{pid}.json").write_text(json.dumps(
            {"pid": pid, "sessionId": SESSION, "procStart": when, "kind": "interactive", "status": "idle", "statusUpdatedAt": 5, **change}))

    def hers(self, pid):
        try:
            return talk.note(f"{pid}.{starts(pid)}", self.home)["pid"]
        except talk.NoTalk:
            return None

    def test_she_speaks_for_the_one_that_has_started_her(self):
        first, (she,) = self.starter((0, False))
        self.assertIsNone(self.hers(first), "nobody has written a note yet")
        self.writes(she)
        self.assertEqual((self.hers(first), self.hers(she)), (she, she))
        self.writes(first)
        self.assertEqual(self.hers(first), first, "a note of its own goes before")
        self.assertEqual(behind.behind(first, starts(first) + 1), [], "another process that has got its number")

    def test_a_helper_is_not_her(self):
        first, (helper,) = self.starter((0, True))
        self.writes(helper)
        self.assertIsNone(self.hers(first), "a group of its own: it has not the keys of the pane")
        first, (she,) = self.starter((0, False))
        self.writes(she, kind="print")
        self.assertIsNone(self.hers(first), "nobody sits before that one")
        soon = behind.SOON_S
        self.addCleanup(setattr, behind, "SOON_S", soon)
        behind.SOON_S = 1
        first, (late,) = self.starter((2.5, False))
        self.writes(late)
        self.assertIsNone(self.hers(first), "started later, so by somebody who was at work already")
        behind.SOON_S = soon
        self.assertEqual(self.hers(first), late)

    def test_what_is_strange_is_no_proof(self):
        first, (one, two) = self.starter((0, False), (0, False))
        self.writes(one)
        self.assertEqual(self.hers(first), one)
        self.writes(two)
        self.assertIsNone(self.hers(first), "two of them, and nobody knows which")
        first, (she,) = self.starter((0, False))
        self.writes(she)
        (self.home / ".claude" / "sessions" / f"{first}.json").write_text("{")
        self.assertIsNone(self.hers(first), "its own note cannot be read: that is not the same as none")
        self.writes(first, sessionId="../../x")
        self.assertIsNone(self.hers(first))

    def test_she_is_not_closed_from_here(self):
        was = os.environ["HOME"]
        self.addCleanup(os.environ.__setitem__, "HOME", was)
        os.environ["HOME"] = str(self.home)
        first, (she,) = self.starter((0, False))
        self.writes(she)
        about = {pid: kovan.about_her(f"{pid}.{starts(pid)}") for pid in (first, she)}
        self.assertEqual([about[pid]["closes"] for pid in (first, she)], [False, True])
        self.assertEqual(about[first]["moment"], about[she]["moment"])
        self.assertTrue(kovan.is_claude_code(f"{first}.{starts(first)}"))


if __name__ == "__main__":
    unittest.main()
