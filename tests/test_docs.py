"""The pages for people: every link leads somewhere, every quoted message is one the app or the server really shows,
and the two languages have the same steps."""

import json
import re
import unicodedata
import subprocess
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PAIRS = (("README.md", "README.tr.md"), ("docs/start.md", "docs/tr/start.md"),
         ("docs/troubleshooting.md", "docs/tr/troubleshooting.md"), ("docs/pairing.md", "docs/tr/pairing.md"),
         ("docs/run-on-mac.md", "docs/tr/run-on-mac.md"), ("docs/run-on-linux.md", "docs/tr/run-on-linux.md"))
# Messages of the shell, not ours.
NOT_OURS = {"command not found: kovan-app"}


def pages() -> list[Path]:
    listed = subprocess.run(["git", "ls-files", "-co", "--exclude-standard", "*.md"], cwd=ROOT, capture_output=True, text=True, check=True)
    return [ROOT / name for name in listed.stdout.split("\n") if name]


def anchors(page: Path) -> set[str]:
    found = set()
    for line in re.sub(r"```.*?```", "", page.read_text(encoding="utf-8"), flags=re.S).splitlines():
        if match := re.match(r"#+ (.+)", line):
            # As GitHub makes an anchor: lower case, punctuation out, marks kept ("İ" becomes "i" with its dot, U+0307).
            text = "".join(c for c in match[1].lower() if c.isalnum() or c in "-_ " or unicodedata.category(c).startswith("M"))
            found.add(text.strip().replace(" ", "-"))
    return found


def quoted(page: Path) -> list[str]:
    """The messages in the first column of the tables on a troubleshooting page."""
    found = []
    for line in page.read_text(encoding="utf-8").splitlines():
        if match := re.match(r"\| (?:``(.+?)``|`(.+?)`) \|", line):
            found.append(match[1] or match[2])
    return found


def said(language: str) -> str:
    """Everything the server prints, and everything the app shows in one language."""
    server = "\n".join(p.read_text(encoding="utf-8") for p in [ROOT / "server" / "kovan-app", *(ROOT / "server" / "kovan_app").glob("*.py")])
    server = re.sub(r'"\s*\n\s*f?"', "", server) # a text written over two lines of code
    strings = json.loads((ROOT / "ios" / "KovanApp" / "Localizable.xcstrings").read_text(encoding="utf-8"))["strings"]
    app = [key if language == "en" else entry["localizations"]["tr"].get("stringUnit", {}).get("value", "") for key, entry in strings.items()]
    return "\n".join([server, *app])


class Docs(unittest.TestCase):
    def test_every_link_leads_somewhere(self):
        checked = 0
        for page in pages():
            text = re.sub(r"```.*?```", "", page.read_text(encoding="utf-8"), flags=re.S)
            for target in re.findall(r'(?:\]\(|src="|srcset=")([^)"\s]+)', text):
                if re.match(r"[a-z]+:", target):
                    continue
                name, _, anchor = target.partition("#")
                other = (page.parent / name).resolve() if name else page
                with self.subTest(page=page.name, target=target):
                    self.assertTrue(other.exists())
                    if anchor:
                        self.assertIn(anchor, anchors(other))
                checked += 1
        self.assertGreater(checked, 40)

    def test_every_message_is_one_that_is_really_shown(self):
        for name, language in (("docs/troubleshooting.md", "en"), ("docs/tr/troubleshooting.md", "tr")):
            messages = quoted(ROOT / name)
            self.assertGreater(len(messages), 10)
            everything = said(language)
            for message in messages:
                with self.subTest(page=name, message=message):
                    self.assertTrue(message in NOT_OURS or all(part in everything for part in message.split(" ... ")))

    def test_an_example_is_no_address_of_a_real_home(self):
        """192.168.0.x stands for a home here. The gate before a publication stops at the range that routers really give."""
        found = subprocess.run(["git", "grep", "--untracked", "-nIE", r"192\.168\.1\.[0-9]|10\.10\.10\.[0-9]"], cwd=ROOT, capture_output=True, text=True)
        self.assertEqual((found.returncode, found.stdout), (1, ""))

    def test_a_line_can_be_pasted_as_it_stands(self):
        """The shell of a Mac takes a # in a typed line for a word: `kovan-app serve -L kovan   # with Tailscale` was refused on every new
        Mac, and on Ubuntu it worked. What a line does stands beside the block and not in it."""
        for page in [ROOT / "README.md", ROOT / "README.tr.md", *(ROOT / "docs").glob("*.md"), *(ROOT / "docs/tr").glob("*.md")]:
            for block in re.findall(r"^```(?:sh|bash|console|zsh)\n(.*?)^```", page.read_text(encoding="utf-8"), re.S | re.M):
                for line in block.splitlines():
                    self.assertNotRegex(line, r"(^|\s)#", f"{page.relative_to(ROOT)}: {line}")

    def test_what_ends_with_the_app_store_stands_between_its_marks(self):
        """Until the store has the app, a stranger has to read first that a Mac with Xcode is needed. On the day that it is there, all of
        it goes in one stroke: everything between the marks."""
        first, last = "<!-- until the App Store has it -->", "<!-- /until the App Store has it -->"
        marked = 0
        for page in [ROOT / "README.md", ROOT / "README.tr.md", *(p for p in (ROOT / "docs").rglob("*.md") if not p.name.startswith(("contract", "privacy")))]:
            text = page.read_text(encoding="utf-8")
            self.assertEqual(text.count(first), text.count(last), page.name)
            marked += text.count(first)
            self.assertNotIn("App Store", re.sub(f"{first}.*?{last}", "", text, flags=re.S), page.name)
        self.assertEqual(marked, 4, "the first page and the start page, in both languages")

    def test_every_word_of_the_program_says_what_it_does(self):
        said = subprocess.run([sys.executable, "-B", str(ROOT / "server/kovan-app"), "--help"], capture_output=True, text=True, check=True).stdout
        found = re.findall(r"^    (\w+)(?:  +| *\n +)(\S.*)", said, re.M)
        self.assertEqual([word for word, _ in found][:2], ["serve", "pair"], said)
        program = (ROOT / "server/kovan_app/cli.py").read_text(encoding="utf-8")
        self.assertEqual(sorted(word for word, _ in found), sorted(re.findall(r'sub\.add_parser\("(\w+)"', program)))

    def test_the_program_says_its_version(self):
        said = subprocess.run([sys.executable, "-B", str(ROOT / "server/kovan-app"), "--version"], capture_output=True, text=True, check=True).stdout
        self.assertRegex(said, r"\Akovan-app [0-9]+\.[0-9]+\.[0-9]+\n\Z")

    def test_the_privacy_page_says_as_much_in_both_languages(self):
        """The two stand in one file, below one another. A paragraph in one of them alone was read by nobody who reads the other."""
        english, turkish = (ROOT / "docs/privacy.md").read_text(encoding="utf-8").split("\n# Gizlilik\n")

        def shape(text: str) -> list[bool]:   # of each paragraph: whether it has a head of its own
            blocks = [b.strip() for b in text.split("\n\n") if b.strip()]
            return [b.startswith("**") for b in blocks if not b.startswith(("# ", "[", "---"))]
        self.assertGreater(len(shape(english)), 15)
        self.assertEqual(shape(english), shape(turkish), "a paragraph stands in one language only, or in another place")

    def test_both_languages_have_the_same_parts(self):
        def shape(page: Path) -> tuple:
            text = page.read_text(encoding="utf-8")
            commands = [line.split("#")[0].strip() for block in re.findall(r"```sh\n(.*?)```", text, flags=re.S) for line in block.splitlines()]
            return len(re.findall(r"^#+ ", re.sub(r"```.*?```", "", text, flags=re.S), flags=re.M)), commands
        for english, turkish in PAIRS:
            with self.subTest(page=english):
                self.assertEqual(shape(ROOT / english), shape(ROOT / turkish))
        self.assertEqual(text_rows(PAIRS[2][0]), text_rows(PAIRS[2][1]))


def text_rows(name: str) -> int:
    return sum(line.startswith("| ") for line in (ROOT / name).read_text(encoding="utf-8").splitlines())


if __name__ == "__main__":
    unittest.main()
