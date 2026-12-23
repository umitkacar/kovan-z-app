"""scripts/archive-ios.sh: from what it makes an archive, and under which identity.

The script runs for real in a small repository of its own. `xcodebuild` is a program that records its call and stops, so
nothing is built, signed or registered."""

import os
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


class Archive(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.tmp = Path(holder.name)
        self.work = self.tmp / "work"
        (self.work / "scripts").mkdir(parents=True)
        shutil.copy(ROOT / "scripts" / "archive-ios.sh", self.work / "scripts")
        self.git("init", "-q", "-b", "main")
        self.git("add", ".")
        self.git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-qm", "one")
        subprocess.run(["git", "clone", "-q", "--bare", "--no-hardlinks", str(self.work), str(self.tmp / "origin.git")], check=True)
        self.git("remote", "add", "origin", str(self.tmp / "origin.git"))
        stub = self.tmp / "bin" / "xcodebuild"
        stub.parent.mkdir()
        stub.write_text(f'#!/bin/sh\nprintf "%s\\n" "$@" > "{self.tmp}/call"\nexit 1\n')
        stub.chmod(0o700)

    def git(self, *args):
        subprocess.run(["git", "-C", str(self.work), *args], check=True, capture_output=True)

    def run_script(self, *args, team="ABCDE12345"):
        env = {"PATH": f"{self.tmp}/bin:/usr/bin:/bin", "HOME": str(self.tmp), "KOVAN_IOS_TEAM": team}
        return subprocess.run(["bash", str(self.work / "scripts" / "archive-ios.sh"), *args], env=env, capture_output=True,
                              text=True, timeout=30, check=False)

    def test_wrong_numbers_and_no_team_are_refused(self):
        for args, team in ((["0.4"], "ABCDE12345"), (["0.4", "1"], "ABCDE12345"), (["0.4.0", "0"], "ABCDE12345"),
                           (["0.4.0", "1b"], "ABCDE12345"), (["0.4.0", "1"], "")):
            self.assertEqual(self.run_script(*args, team=team).returncode, 2, args)
        self.assertFalse((self.tmp / "call").exists())

    def test_only_what_is_on_main_is_archived(self):
        (self.work / "note").write_text("x")
        self.assertIn("not clean", self.run_script("0.4.0", "1").stderr)
        self.git("add", ".")
        self.git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-qm", "two")
        run = self.run_script("0.4.0", "1")
        self.assertEqual((run.returncode, "origin/main is" in run.stderr), (3, True), run.stderr)
        self.assertFalse((self.tmp / "call").exists())

    def test_the_store_has_an_identity_of_its_own(self):
        run = self.run_script("0.4.0", "16", str(self.tmp / "out"))
        self.assertEqual(run.returncode, 4, run.stderr)
        call = (self.tmp / "call").read_text().split("\n")
        self.assertIn("KOVAN_APP_ID=io.github.umitkacar.kovanz", call)
        self.assertTrue({"MARKETING_VERSION=0.4.0", "CURRENT_PROJECT_VERSION=16", "archive"} <= set(call))
        self.assertFalse([word for word in call if word.startswith("PRODUCT_BUNDLE_IDENTIFIER")], "every package would get it")
        project = (ROOT / "ios" / "project.yml").read_text()
        self.assertTrue(re.search(r"KOVAN_APP_ID: dev\.kovan\.app\n\s+PRODUCT_BUNDLE_IDENTIFIER: \$\(KOVAN_APP_ID\)", project))
        self.assertNotIn("upload", " ".join(call))
        # The same numbers from the same commit are never written over.
        self.assertIn("take the next BUILD", self.run_script("0.4.0", "16", str(self.tmp / "out")).stderr)


if __name__ == "__main__":
    unittest.main()
