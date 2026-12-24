"""The alert's extension is built from a few files of the kit, named one by one in ios/project.yml. A file of the kit that begins
to need another one builds in the kit and in the app, and breaks the extension alone, where no test of the kit looks. So its
files are read by the compiler here as they are named: by themselves."""

import re
import shutil
import subprocess
import unittest
from pathlib import Path

IOS = Path(__file__).resolve().parents[1] / "ios"


def sources() -> list[Path]:
    """The Swift files of the extension, as project.yml names them."""
    target = re.search(r"^  KovanAlert:\n(.*?)^    settings:", (IOS / "project.yml").read_text(), re.M | re.S).group(1)
    named = [IOS / path for path in re.findall(r"path: ([\w/.+-]+)", target)]
    return [file for path in named for file in (sorted(path.rglob("*.swift")) if path.is_dir() else [path]) if file.suffix == ".swift"]


def sdk() -> str | None:
    if not shutil.which("xcrun"):
        return None
    found = subprocess.run(["xcrun", "--sdk", "iphoneos", "--show-sdk-path"], capture_output=True, text=True)
    return found.stdout.strip() if found.returncode == 0 else None


class Extension(unittest.TestCase):
    def test_every_named_file_is_there_and_in_the_project(self):
        project = (IOS / "KovanApp.xcodeproj/project.pbxproj").read_text()
        shared = [file for file in sources() if "KovanKit" in file.parts]
        self.assertGreater(len(shared), 3)
        for file in sources():
            self.assertTrue(file.is_file(), file)
        for file in shared:
            self.assertIn(f"/* {file.name} in Sources */,", project, "xcodegen was not run after project.yml was changed")

    @unittest.skipUnless(sdk(), "needs Xcode with the SDK of the iPhone")
    def test_its_files_need_no_other_file(self):
        minimum = re.search(r'iOS: "?([\d.]+)', (IOS / "project.yml").read_text()).group(1)
        run = subprocess.run(["xcrun", "--sdk", "iphoneos", "swiftc", "-typecheck", "-parse-as-library", "-module-name", "KovanAlert",
                              "-application-extension", "-target", f"arm64-apple-ios{minimum}", *map(str, sources())],
                             capture_output=True, text=True, timeout=120)
        errors = [line.removeprefix(str(IOS) + "/") for line in run.stderr.splitlines() if ": error: " in line]
        self.assertEqual((run.returncode, errors), (0, []), "name the file that is missing in ios/project.yml under KovanAlert, then run xcodegen")


class Delegate(unittest.TestCase):
    def test_ios_gets_its_word_back_by_the_handler(self):
        """The 'async' form of these methods ends on a thread of its own, and UIKit ends an app that says 'done' from there: a tap on
        an alert crashed it on a phone, and neither the compiler nor a test of the kit says a word about it."""
        its = "\n".join(file.read_text() for file in sorted((IOS / "KovanApp").rglob("*.swift")))
        heads = re.findall(r"func userNotificationCenter\((.*?)\{\n", its, re.S)
        self.assertEqual(len(heads), 2, "willPresent and didReceive")
        for head in heads:
            self.assertIn("withCompletionHandler done: @escaping", head)
            self.assertNotIn(" async", head)

    def test_a_tap_gives_the_word_back_once_at_the_end_on_the_main_actor(self):
        """The form of the head alone would let a word through that is missing, doubled, too early or on another thread."""
        its = (IOS / "KovanApp" / "AlertPost.swift").read_text()
        tap = re.search(r"func userNotificationCenter\([^{}]*didReceive response:[^{}]*\{\n(.*?)\n    \}\n", its, re.S)
        body = re.sub(r"//[^\n]*", "", tap.group(1))
        self.assertRegex(body, r"Task \{ @MainActor in\s+defer \{ done\(\) \}")
        self.assertEqual(len(re.findall(r"\bdone\(", body)), 1)


if __name__ == "__main__":
    unittest.main()
