"""Changes in a linked worktree of git, and beside a rebase. Such a tree may not be made on every computer of ours, so these run only
where the word below is given."""

import os
import sys
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import test_changes  # noqa: E402
from test_agents import without_tests  # noqa: E402
from test_changes import changes, git  # noqa: E402


@unittest.skipUnless(os.environ.get("KOVAN_APP_LINKED_TREES") == "1" and test_changes.GIT, "NOT RUN: KOVAN_APP_LINKED_TREES=1 allows linked worktrees")
class Linked(test_changes.Read):
    locals().update(without_tests(test_changes.Read))

    def setUp(self):
        super().setUp()
        self.main = self.work
        self.work = self.home / "linked"
        git(self.main, "worktree", "add", "-q", "-b", "side", str(self.work))

    def test_a_branch_and_an_index_of_its_own(self):
        (self.main / "a.txt").write_text("main only\n")
        (self.main / "sub" / "b.txt").unlink()
        (self.work / "a.txt").write_text("one\nSIDE\n")
        (self.work / "new.txt").write_text("fresh\n")
        (self.work / "staged.txt").write_text("staged\n")
        git(self.work, "add", "staged.txt")
        self.assertEqual((self.read()["branch"], self.states()), ("side", {"a.txt": "changed", "new.txt": "new", "staged.txt": "new"}))
        self.assertEqual([row["text"] for p in self.read("a.txt")["pieces"] for row in p["lines"] if row["mark"] == "+"], ["SIDE"])
        self.work = self.main
        self.assertEqual(self.states(), {"a.txt": "changed", "sub/b.txt": "deleted"})

    def test_a_commit_of_its_own_and_a_folder_below(self):
        (self.work / "a.txt").write_text("committed on the side\n")
        git(self.work, "commit", "-qam", "Side flies")
        (self.work / "sub" / "b.txt").write_text("x\n")
        self.assertEqual((self.states(), self.read()["base"]["title"]), ({"sub/b.txt": "changed"}, "Side flies"))
        self.work = self.work / "sub"
        self.assertEqual(self.states(), {"b.txt": "changed"})

    def test_traps_also_in_the_settings_of_the_tree(self):
        self.trapped(self.main)
        git(self.main, "config", "extensions.worktreeConfig", "true")
        git(self.work, "config", "--worktree", "core.fsmonitor", self.program("treemonitor"))
        (self.work / ".gitattributes").write_text("* filter=evil diff=evil\n")
        (self.work / "a.txt").write_text("one\nSIDE\n")
        git(self.work, "status", "--porcelain", ok=False)
        self.assertIn("treemonitor", self.hits.read_text(), "a plain git walks into it")
        self.hits.unlink()

        def there():
            return {str(p): (p.lstat().st_mtime_ns, p.lstat().st_size) for tree in (self.work, self.main) for p in tree.rglob("*")}
        before = there()
        self.assertEqual(self.states(), {"a.txt": "changed", ".gitattributes": "new"})
        self.assertTrue(self.read("a.txt")["pieces"])
        self.assertFalse(self.hits.exists() and self.hits.read_text())
        self.assertEqual(there(), before)

    def test_a_split_index_no_branch_and_files_to_ignore(self):
        git(self.work, "update-index", "--split-index")
        git(self.work, "checkout", "-q", "--detach")
        (self.main / ".git" / "info" / "exclude").write_text("never.txt\n")
        (self.work / "never.txt").write_text("x\n")
        (self.work / "a.txt").write_text("d\n")
        self.assertEqual((self.read()["branch"], self.states()), (None, {"a.txt": "changed"}))

    def test_the_main_tree_is_gone(self):
        self.main.rename(self.home / "moved")
        self.assertEqual(self.why(), "no_repository")

    def test_stopped_in_a_conflict(self):
        (self.main / "a.txt").write_text("main\n")
        git(self.main, "commit", "-qam", "m")
        (self.work / "a.txt").write_text("side\n")
        git(self.work, "commit", "-qam", "s")
        git(self.work, "rebase", "main", ok=False)
        its = self.read()
        self.assertEqual((its["branch"], its["base"]["title"], self.states()), (None, "m", {"a.txt": "changed"}))
        self.assertIn("side", [row["text"] for p in self.read("a.txt")["pieces"] for row in p["lines"]])

    def test_a_rebase_beside_the_readers(self):
        for n in range(12):
            (self.work / f"s{n}.txt").write_text(f"{n}\n")
            git(self.work, "add", ".")
            git(self.work, "commit", "-qm", f"s{n}")
        git(self.main, "commit", "-q", "--allow-empty", "-m", "onto")
        base = git(self.main, "rev-parse", "main~1"), git(self.main, "rev-parse", "main")
        stop, bad, done, whys = threading.Event(), [], [0], []

        def hers():
            while not stop.is_set():
                try:
                    git(self.work, "rebase", "-q", "--force-rebase", "--onto", base[done[0] % 2 == 0], "side~12", "side")
                    done[0] += 1
                except AssertionError as error:
                    bad.append(error)
                    git(self.work, "rebase", "--abort", ok=False)
        thread = threading.Thread(target=hers)
        thread.start()
        try:
            end = time.monotonic() + 20
            while time.monotonic() < end:
                try:
                    self.read()
                except changes.Unread as why:
                    whys.append(str(why))
        finally:
            stop.set()
            thread.join()
        self.assertEqual((bad, self.states()), ([], {}))
        self.assertNotIn("no_repository", whys, "there is one")
        self.assertGreater(done[0], 0)


if __name__ == "__main__":
    unittest.main()
