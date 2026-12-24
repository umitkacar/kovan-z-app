"""The same project on two computers: the word that a phone compares, and that the address behind it goes nowhere."""

import json
import subprocess
import sys
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_changes  # noqa: E402
import test_say  # noqa: E402
import test_terminal  # noqa: E402
from kovan_app import alike_projects  # noqa: E402
from kovan_app.alike_projects import Projects, look, word  # noqa: E402
from test_changes import GIT, git  # noqa: E402

KEY = "ghp_never-to-be-seen"
SAME = "TTNCqQHpNMHIhg7HbzFdgg"   # of git.example.com/a/b; both computers and every version must make this one


class Word(unittest.TestCase):
    def test_one_address_however_it_is_written(self):
        for address in ("git@git.example.com:a/b.git", "git.example.com:a/b", f"https://user:{KEY}@git.example.com/a/b", "https://GIT.example.com/A/B.GIT/",
                        "ssh://git@git.example.com:22/a/b/", "https://git.example.com:8443/a/b.git?x=1#y", "git+ssh://git@git.example.com//a/b"):
            self.assertEqual(word(address), SAME, address)
        for address in ("git@git.example.com:a/c.git", "git@example.com:a/b.git", "https://git.example.com/a/b/c"):
            self.assertNotIn(word(address), (SAME, None), address)

    def test_what_is_no_address_of_a_computer(self):
        for address in ("", "/srv/git/b.git", "../b", "~/b", "file:///srv/b", "ext::sh -c x", "C:\\b", "https://git.example.com/", "https:///b", ":b"):
            self.assertIsNone(word(address), address)


@unittest.skipUnless(GIT, "NOT RUN: no git here")
class Look(unittest.TestCase):
    new, no_folder_is_left, program, trapped = (getattr(test_changes.Read, name) for name in ("new", "no_folder_is_left", "program", "trapped"))

    def setUp(self):
        test_changes.Read.setUp(self)
        # Behind five seconds the host says that it does not know, and a full computer needs longer.
        self.addCleanup(setattr, alike_projects, "TIME_S", alike_projects.TIME_S)
        alike_projects.TIME_S = 60.0

    def its(self):
        return look(self.work, self.home)

    def test_two_copies_on_two_branches(self):
        self.assertIsNone(self.its(), "no remote, so nobody can tell")
        git(self.work, "remote", "add", "origin", f"https://me:{KEY}@git.example.com/a/b.git")
        self.assertEqual(self.its(), {"same": SAME, "branch": "main", "open": False})
        (self.work / "fresh.txt").write_text("x\n")
        self.assertEqual(self.its()["open"], False, "a new file is not looked for")
        (self.work / "a.txt").write_text("changed\n")
        self.assertEqual(self.its()["open"], True)
        git(self.work, "add", "a.txt")
        self.assertEqual(self.its()["open"], True, "staged is not committed")
        self.work = self.work / "sub"
        self.assertEqual(self.its()["open"], True, "it is about the project and not about her folder")
        self.work = self.home / "other"
        git(self.home, "clone", "-q", str(self.home / "garden"), str(self.work))
        self.assertIsNone(self.its(), "its remote is a folder")
        git(self.work, "remote", "set-url", "origin", "git@git.example.com:A/b")
        git(self.work, "checkout", "-q", "--detach")
        self.assertEqual(self.its(), {"same": SAME, "branch": None, "open": False})

    def test_which_remote(self):
        git(self.work, "remote", "add", "fork", "git@git.example.com:me/b")
        only = self.its()["same"]
        self.assertNotEqual(only, SAME)
        git(self.work, "remote", "add", "upstream", "git@git.example.com:a/b")
        self.assertIsNone(self.its(), "two, and none has the usual name")
        git(self.work, "remote", "add", "origin", "git@git.example.com:a/b")
        self.assertEqual(self.its()["same"], SAME)

    def test_a_short_name_of_the_owner(self):
        (self.home / ".gitconfig").write_text('[url "git@git.example.com:"]\n\tinsteadOf = mine:\n')
        git(self.work, "remote", "add", "origin", "mine:a/b")
        self.assertEqual(self.its()["same"], SAME)

    def test_nothing_is_started_and_nothing_is_written(self):
        git(self.work, "remote", "add", "origin", "git@git.example.com:a/b")
        self.trapped(self.work)
        for name in ("remote.origin.uploadpack", "remote.origin.proxy"):
            git(self.work, "config", name, self.program(name))
        (self.work / "a.txt").write_text("changed\n")
        git(self.work, "status", ok=False)
        self.assertTrue(self.hits.exists(), "the traps do work: a plain git walks into them")
        self.hits.unlink()

        def all():
            return {str(f): (f.stat().st_mtime_ns, f.stat().st_size) for f in self.work.rglob("*")}
        before = all()
        self.assertEqual(self.its(), {"same": SAME, "branch": "main", "open": True})
        self.assertEqual((all(), self.hits.exists()), (before, False))

    def test_a_folder_that_takes_too_long_is_not_known(self):
        git(self.work, "remote", "add", "origin", "git@git.example.com:a/b")
        alike_projects.TIME_S = 0.0
        self.assertIsNone(look(self.work, self.home))

    def test_while_somebody_commits(self):
        """Her git holds the lock of the index: we do not wait for it, and we take none."""
        git(self.work, "remote", "add", "origin", "git@git.example.com:a/b")
        (self.work / ".git" / "index.lock").write_text("")
        self.assertEqual(self.its()["open"], False)
        self.assertEqual((self.work / ".git" / "index.lock").read_text(), "")

    def test_a_reading_does_not_wait_and_a_slow_folder_is_left_alone(self):
        self.addCleanup(setattr, alike_projects, "SLOW_S", alike_projects.SLOW_S)
        git(self.work, "remote", "add", "origin", "git@git.example.com:a/b")
        projects = Projects()
        self.addCleanup(projects.close)
        self.assertIsNone(projects.of(None))
        began = time.monotonic()
        self.assertIsNone(projects.of("1.1"))
        self.assertLess(time.monotonic() - began, 0.1)
        until = time.monotonic() + 10
        while projects.of("1.1") is None and time.monotonic() < until:
            time.sleep(0.05)
        self.assertEqual(projects.of("1.1"), {"same": SAME, "branch": "main", "open": False})
        soon = projects.seen[self.work][0] - time.monotonic()
        self.assertTrue(20 < soon <= alike_projects.EVERY_S, soon)
        (self.work / "a.txt").write_text("changed\n")
        with projects.lock:
            due, its, at = projects.seen[self.work]
            projects.seen[self.work] = (due, its, at - 100)
        self.assertEqual(projects.of("1.1"), {"same": SAME, "branch": "main", "open": None}, "an old look says nothing about the files")
        with projects.lock:
            projects.seen[self.work] = (0.0, None, 0.0)
        alike_projects.SLOW_S = -1   # git has worked for longer than that; Linux counts in steps of 10 ms, and a quick git counts as none
        while projects.of("1.1") is None and time.monotonic() < until:
            time.sleep(0.05)
        self.assertLess(projects.seen[self.work][0] - time.monotonic(), alike_projects.EVERY_S + 1, "once can be the work of another program")
        with projects.lock:
            projects.seen[self.work] = (0.0, None, 0.0)
        while projects.of("1.1") is None and time.monotonic() < until + 10:
            time.sleep(0.05)
        self.assertGreater(projects.seen[self.work][0] - time.monotonic(), 500, "twice is the folder")

    def test_a_busy_computer_makes_no_slow_folder(self):
        """The clock runs on while git waits for its turn: that says nothing about the folder."""
        git(self.work, "remote", "add", "origin", "git@git.example.com:a/b")
        real = alike_projects.look
        self.addCleanup(setattr, alike_projects, "look", real)
        alike_projects.look = lambda folder, home: (time.sleep(1.3), real(folder, home))[1]
        projects, until = Projects(), time.monotonic() + 15
        self.addCleanup(projects.close)
        while projects.of("1.1") is None and time.monotonic() < until:
            time.sleep(0.05)
        self.assertLess(projects.seen[self.work][0] - time.monotonic(), alike_projects.EVERY_S + 1)

    def test_when_nobody_asks_any_more_nobody_looks(self):
        self.addCleanup(setattr, alike_projects, "ASKED_S", alike_projects.ASKED_S)
        alike_projects.ASKED_S = 0.5
        projects = Projects()
        projects.of("1.1")
        self.assertIn("kovan-app-projects", [t.name for t in threading.enumerate()])
        until = time.monotonic() + 15
        while projects.works and time.monotonic() < until:
            time.sleep(0.1)
        self.assertEqual((projects.works, projects.asked), (False, {}))


@unittest.skipUnless(GIT and test_say.CLAUDE, "NOT RUN: no git or no Claude Code here (CLAUDE_BIN)")
class WithClaudeCode(test_terminal.Live):
    status, until, asks_first, start = (getattr(test_say.ClaudeCode, name) for name in ("status", "until", "asks_first", "start"))

    def test_the_phone_gets_the_word_and_nobody_the_address(self):
        _who, work = self.start()
        env = {"PATH": "/usr/bin:/bin", "HOME": str(self.tmp), "GIT_CONFIG_NOSYSTEM": "1"}
        for args in (("init", "-q", "-b", "garden"), ("remote", "add", "origin", f"https://me:{KEY}@git.example.com/a/b.git")):
            subprocess.run([GIT, *args], cwd=work, env=env, check=True, timeout=20)
        self.addCleanup(self.server.projects.close)
        until, answers, project = time.monotonic() + 20, [], None
        while project is None and time.monotonic() < until:
            status, body = self.phone.ask("GET", "/v2/agents")
            self.assertEqual(status, 200)
            answers.append(json.dumps(body))
            reach = body["data"]["sessions"][0]["panes"][0]["reach"]
            self.assertIn("project", reach)
            project = reach["project"]
            time.sleep(0.2)
        self.assertEqual(project, {"same": SAME, "branch": "garden", "open": False})
        told = "".join(answers) + "".join(f.read_text(errors="replace") for f in Path(self.store.dir).rglob("*") if f.is_file())
        for secret in (KEY, "git.example.com"):
            self.assertNotIn(secret, told)
        example = json.loads((test_changes.V2 / "agents.json").read_text())["reply"]["body"]["data"]["sessions"][0]["panes"]
        self.assertEqual({frozenset(p["reach"]["project"]) for p in example if p["reach"]["project"]}, {frozenset(project)})


if __name__ == "__main__":
    unittest.main()
