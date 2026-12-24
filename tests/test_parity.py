"""docs/parity.md says what a person can do from the phone, and every row that is out is proved by a test."""

import os
import re
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PAGE = ROOT / "docs" / "parity.md"
KOVAN = os.environ.get("KOVAN_BIN") or shutil.which("kovan")
TEST = re.compile(r"(server|ios) `(\w+)\.(\w+)`")


def rows(page: str) -> list[dict]:
    found = []
    for line in page.splitlines():
        cells = [cell.strip() for cell in line.strip().strip("|").split("|")]
        if line.startswith("|") and len(cells) == 5 and cells[1] != "How" and not cells[0].startswith("---"):
            found.append(dict(zip(("what", "how", "since", "where", "tests"), cells)))
    return found


def version(text: str) -> tuple[int, ...]:
    return tuple(int(part) for part in text.split("."))[:2]


def release_floor(project: str, requested: str | None) -> str:
    """Check at least the latest shipped version, even on a development build."""
    versions = ["0.5.2", project]
    if requested is not None:
        versions.append(requested)
    if not all(re.fullmatch(r"[0-9]+[.][0-9]+[.][0-9]+", value) for value in versions):
        raise ValueError("expected a three-part release version")
    return max(versions, key=lambda value: tuple(map(int, value.split("."))))


def known_tests() -> set[tuple[str, str, str]]:
    """(side, class, test) of every test in the repository."""
    found = set()
    for side, files, group, one in (
            ("server", (ROOT / "tests").glob("test_*.py"), r"^class (\w+)", r"^    def (test\w+)"),
            ("ios", (ROOT / "ios").glob("*/Tests/**/*.swift"), r"^(?:@\w+ )*final class (\w+)", r"^    func (test\w+)")):
        for path in files:
            current = ""
            for line in path.read_text(encoding="utf-8").splitlines():
                if match := re.match(group, line):
                    current = match[1]
                elif match := re.match(one, line):
                    found.add((side, current, match[1]))
    return found


def problems(table: list[dict], app: str, tests: set[tuple[str, str, str]]) -> list[str]:
    found = []
    for row in table:
        what, how, named = row["what"], row["how"], TEST.findall(row["tests"])
        if how in ("PC", "Never"):
            if not row["where"]:
                found.append(f"{what}: no reason")
            continue
        if how not in ("OWN", "LIVE") or not re.fullmatch(r"\d+\.\d+", row["since"]):
            found.append(f"{what}: not OWN, LIVE, PC or Never with a version")
            continue
        if version(row["since"]) <= version(app) and not named:
            found.append(f"{what}: {row['since']} is out and no test proves it")
        if not named and row["tests"] != "planned":
            found.append(f"{what}: {row['tests']!r} is neither a test nor \"planned\"")
        if len(named) != row["tests"].count("`") // 2:
            found.append(f"{what}: a name in {row['tests']!r} is no test")
        found += [f"{what}: there is no test {side} {group}.{one}" for side, group, one in named if (side, group, one) not in tests]
    return found


def commands(text: str) -> set[str]:
    """The commands in the output of `kovan --help`."""
    found = set()
    for line in text.splitlines():
        if match := re.match(r"  kovan (.+)", line):
            rest = re.sub(r"^(\[[^\]]*\] *|-[LSt] \S+ +)+", "", match[1])
            if word := re.match(r"[a-z][a-z-]+(?= |$)", rest):
                found.add(word[0])
    return found


class Parity(unittest.TestCase):
    def setUp(self):
        self.table = rows(PAGE.read_text(encoding="utf-8"))
        project = re.search(r'MARKETING_VERSION: "([\d.]+)"', (ROOT / "ios" / "project.yml").read_text(encoding="utf-8"))[1]
        # The App Store archive overrides project.yml on the xcodebuild line.
        # An older local project must never weaken the released feature floor.
        self.app = release_floor(project, os.environ.get("KOVAN_TEST_RELEASE_VERSION"))
        self.tests = known_tests()

    def test_release_floor_covers_features_shipped_after_the_project_default(self):
        self.assertEqual(release_floor("0.2.0", None), "0.5.2")
        self.assertEqual(release_floor("0.2.0", "0.4.1"), "0.5.2")
        self.assertEqual(release_floor("0.6.0", None), "0.6.0")
        self.assertEqual(release_floor("0.2.0", "0.10.1"), "0.10.1")
        for wrong in ("", "release", "0.6", "0.8.7alpha"):
            with self.assertRaises(ValueError):
                release_floor("0.2.0", wrong)
        recent = next(r for r in self.table if r["how"] == "OWN" and r["since"] == "0.5")
        self.assertTrue(problems([recent | {"tests": "planned"}], self.app, self.tests))

    def test_every_row_that_is_out_names_a_real_test(self):
        self.assertGreater(len(self.table), 50)
        self.assertGreater(len(self.tests), 100)
        self.assertEqual(problems(self.table, self.app, self.tests), [])

    def test_no_row_twice(self):
        names = [row["what"] for row in self.table]
        self.assertEqual(sorted(names), sorted(set(names)))

    def test_the_check_sees_each_kind_of_fault(self):
        good = {"what": "x", "how": "OWN", "since": "0.2", "where": "Hive", "tests": "server `A.test_a`"}
        tests = {("server", "A", "test_a")}
        self.assertEqual(problems([good], "0.2.0", tests), [])
        self.assertEqual(problems([good | {"since": "0.3", "tests": "planned"}], "0.2.0", tests), [])
        for change in ({"tests": "planned"}, {"tests": ""}, {"tests": "server `A.test_b`"}, {"tests": "ios `A.test_a`"}, {"tests": "server `A.test_a`, ios `.test_a`"},
                       {"since": "0.3", "tests": "later"}, {"how": "PC", "where": ""}, {"how": "Soon"}, {"since": ""}):
            with self.subTest(change=change):
                self.assertNotEqual(problems([good | change], "0.2.0", tests), [])
        self.assertEqual(len(problems([good | {"since": "0.3", "tests": "planned"}], "0.3.0", tests)), 1)

    def test_every_command_of_kovan_has_a_row(self):
        if not (KOVAN and os.path.isabs(KOVAN)):
            self.skipTest("no kovan on this computer")
        done = subprocess.run([KOVAN, "--help"], capture_output=True, text=True, timeout=30)
        offered = commands(done.stdout + done.stderr)
        self.assertGreater(len(offered), 25)
        self.assertEqual(offered - {row["what"].strip("`") for row in self.table}, set())


if __name__ == "__main__":
    unittest.main()
