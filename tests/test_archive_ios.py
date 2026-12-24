"""scripts/archive-ios.sh: from what it makes an archive, and under which identity.

The script runs for real in a small repository of its own. `xcodebuild` is a program that records its call and stops, so
nothing is built, signed or registered."""

import os
import plistlib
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

    def test_a_repair_that_main_holds_is_archived(self):
        """Cut from the main that people have, while the present one has gone on."""
        def commit(name):
            (self.work / name).write_text("x")
            self.git("add", ".")
            self.git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-qm", name)
        def bring():   # fetched from the other side: a push would ask the hooks of whoever runs this test
            subprocess.run(["git", "-C", str(self.tmp / "origin.git"), "fetch", "-q", str(self.work), "main:main"], check=True)
        self.git("checkout", "-q", "-b", "repair")
        commit("repair")
        self.git("checkout", "-q", "main")
        commit("more")
        bring()
        self.git("checkout", "-q", "repair")
        self.assertEqual(self.run_script("0.4.0", "1").returncode, 3, "nobody has brought it to main")
        self.git("checkout", "-q", "main")
        self.git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "merge", "-q", "--no-ff", "-m", "both", "repair")
        bring()
        self.git("checkout", "-q", "repair")
        self.assertEqual(self.run_script("0.4.0", "1").returncode, 4, "it went on to xcodebuild, which stops here")
        self.assertTrue((self.tmp / "call").exists())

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
        self.assertIn("KOVAN_ENTITLEMENTS=KovanApp-Store.entitlements", call)
        # The same numbers from the same commit are never written over.
        self.assertIn("take the next BUILD", self.run_script("0.4.0", "16", str(self.tmp / "out")).stderr)

    def test_who_may_have_what(self):
        """Alerts are a right of paid teams: a build for one's own phone goes without. The extension reads its own keys alone."""
        def rights(name):
            return plistlib.loads((ROOT / "ios" / f"{name}.entitlements").read_bytes())
        own, shared = "$(AppIdentifierPrefix)$(KOVAN_APP_ID)", "$(AppIdentifierPrefix)$(KOVAN_APP_ID).alerts"
        self.assertEqual(rights("KovanApp"), {"keychain-access-groups": [own, shared]}, "what names no group is written into the first")
        self.assertEqual(rights("KovanApp-Store"), {**rights("KovanApp"), "aps-environment": "development"})
        self.assertEqual(rights("KovanAlert"), {"keychain-access-groups": [shared]})
        project = (ROOT / "ios" / "project.yml").read_text()
        self.assertIn("KOVAN_ENTITLEMENTS: KovanApp.entitlements", project)
        self.assertIn("PRODUCT_BUNDLE_IDENTIFIER: $(KOVAN_APP_ID).alert", project)


if __name__ == "__main__":
    unittest.main()
