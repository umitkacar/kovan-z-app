"""scripts/install-ios.sh: which phone it picks.

Run from the repository root:  python3 -m unittest tests.test_install_ios
The script runs for real. `xcrun` and `xcodebuild` are replaced, on PATH, by small programs that
print a recorded `devicectl list devices` table (two phones with the same name, as measured on the
Mac on 2026-12-20) and record that a build was started. No phone is touched.
"""

from __future__ import annotations

import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "install-ios.sh"
OLD = "00008101-000A000000000001"
NEW = "00008120-000B000000000002"
TABLE = f"""Name            Hostname   Identifier                         State                Model                            Fidelity
-------------   --------   --------------------------------   ------------------   ------------------------------   --------
Phone One                  00008110-000C000000000003 (UDID)   unavailable          iPhone 13 Pro Max (iPhone14,3)   physical
Owner's iPhone             {OLD} (UDID)   available (paired)   iPhone 12 Pro (iPhone13,3)       physical
Owner's iPhone             {NEW} (UDID)   connected            iPhone 14 Pro (iPhone15,2)       physical
"""


class PhoneSelection(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        bin_dir = Path(self.tmp.name) / "bin"
        bin_dir.mkdir()
        (Path(self.tmp.name) / "table.txt").write_text(TABLE)
        self.built = Path(self.tmp.name) / "built.txt"
        self._program(bin_dir / "xcrun", f'#!/bin/sh\ncat "{self.tmp.name}/table.txt"\n')
        # The build stops the script (exit 4) right after the phone is chosen.
        self._program(bin_dir / "xcodebuild", f'#!/bin/sh\necho "$@" > "{self.built}"\nexit 1\n')
        self.env = dict(os.environ, PATH=f"{bin_dir}:/usr/bin:/bin", KOVAN_IOS_DERIVED_DATA=str(Path(self.tmp.name) / "dd"), KOVAN_IOS_TEAM="ABCDE12345")

    @staticmethod
    def _program(path, text):
        path.write_text(text)
        path.chmod(stat.S_IRWXU)

    def run_script(self, *args):
        return subprocess.run(["bash", str(SCRIPT), *args], capture_output=True, text=True, env=self.env, timeout=60)

    def test_a_name_shared_by_two_phones_is_refused(self):
        run = self.run_script("--device", "Owner's iPhone")
        self.assertEqual(run.returncode, 3, run.stderr)
        self.assertIn("names more than one phone", run.stderr)
        self.assertIn(OLD, run.stderr)
        self.assertIn(NEW, run.stderr)
        self.assertFalse(self.built.exists(), "a build started for an ambiguous name")

    def test_no_device_with_two_phones_is_refused(self):
        run = self.run_script()
        self.assertEqual(run.returncode, 3, run.stderr)
        self.assertFalse(self.built.exists())

    def test_a_udid_picks_that_phone_even_while_connected(self):
        run = self.run_script("--device", NEW)
        self.assertEqual(run.returncode, 4, run.stderr)
        self.assertIn(f"phone {NEW}", run.stdout)
        self.assertIn(f"id={NEW}", self.built.read_text())
        self.assertIn("DEVELOPMENT_TEAM=ABCDE12345", self.built.read_text())

    def test_no_team_is_refused_before_a_build(self):
        for team in (None, "", "not-a-team"):
            env = dict(self.env)
            env.pop("KOVAN_IOS_TEAM")
            if team is not None:
                env["KOVAN_IOS_TEAM"] = team
            run = subprocess.run(["bash", str(SCRIPT), "--device", NEW], capture_output=True, text=True, env=env, timeout=60)
            self.assertEqual(run.returncode, 2, (team, run.stderr))
            self.assertIn("KOVAN_IOS_TEAM", run.stderr)
            self.assertFalse(self.built.exists(), "a build started without a team")

    def test_an_unavailable_phone_is_refused(self):
        run = self.run_script("--device", "00008110-000C000000000003")
        self.assertEqual(run.returncode, 3, run.stderr)
        self.assertFalse(self.built.exists())


if __name__ == "__main__":
    unittest.main()
