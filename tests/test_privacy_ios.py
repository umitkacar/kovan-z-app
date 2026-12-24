"""PrivacyInfo.xcprivacy against programs that really use what it is about. The store refuses an app that leaves a kind out, and only then
says so. The programs are made here by the compiler, so the check reads them as it reads the archive."""

import importlib.util
import plistlib
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "privacy-ios.py"
STAT = "#include <sys/stat.h>\nint main(void) { struct stat s; return stat(\"/\", &s); }\n"
CLOCK = "#include <mach/mach_time.h>\nint main(void) { return (int)mach_absolute_time(); }\n"


def reasons(*kinds: str) -> bytes:
    return plistlib.dumps({"NSPrivacyAccessedAPITypes": [
        {"NSPrivacyAccessedAPIType": f"NSPrivacyAccessedAPICategory{kind}", "NSPrivacyAccessedAPITypeReasons": ["X"]} for kind in kinds]})


@unittest.skipUnless(sys.platform == "darwin" and shutil.which("clang"), "NOT RUN: needs a Mac's compiler")
class Reasons(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.app = Path(holder.name) / "One.app"

    def program(self, bundle: Path, source: str):
        bundle.mkdir(parents=True, exist_ok=True)
        (bundle / "Info.plist").write_bytes(plistlib.dumps({"CFBundleExecutable": "one"}))
        subprocess.run(["clang", "-x", "c", "-", "-o", str(bundle / "one")], input=source, text=True, check=True)

    def check(self):
        run = subprocess.run([sys.executable, str(SCRIPT), str(self.app)], capture_output=True, text=True, check=False)
        return run.returncode, run.stdout + run.stderr

    def test_a_kind_without_a_reason_is_named(self):
        self.program(self.app, STAT)
        self.assertEqual(self.check()[0], 1, "no file at all")
        (self.app / "PrivacyInfo.xcprivacy").write_bytes(reasons("UserDefaults"))
        code, said = self.check()
        self.assertEqual((code, "uses stat" in said, "CategoryFileTimestamp is missing" in said), (1, True, True), said)
        (self.app / "PrivacyInfo.xcprivacy").write_bytes(reasons("FileTimestamp"))
        self.assertEqual(self.check(), (0, ""))

    def test_an_extension_answers_for_itself(self):
        self.program(self.app, STAT)
        (self.app / "PrivacyInfo.xcprivacy").write_bytes(reasons("FileTimestamp", "SystemBootTime"))
        self.program(self.app / "PlugIns" / "Two.appex", CLOCK)
        code, said = self.check()
        self.assertEqual((code, "Two.appex: uses mach_absolute_time" in said), (1, True), said)


class OurFile(unittest.TestCase):
    def test_what_it_says(self):
        spec = importlib.util.spec_from_file_location("privacy_ios", SCRIPT)
        script = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(script)
        self.assertEqual(script.declared(ROOT / "ios" / "KovanApp"), {"UserDefaults": ["CA92.1"], "FileTimestamp": ["C617.1"]})
        self.assertIn('python3 "$root/scripts/privacy-ios.py" "$app" || fail', (ROOT / "scripts" / "archive-ios.sh").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
