"""Whoever's work is inside the app is named there, in the words that they ask for."""

import re
import unittest
from pathlib import Path

IOS = Path(__file__).parent.parent / "ios"
TEXTS = IOS / "KovanApp" / "Licences"


def foreign() -> set[str]:
    """Every package from outside that one of ours names. What such a package needs in its turn is looked at by hand when it changes."""
    manifests = [p for p in IOS.glob("*/Package.swift")]
    return {Path(url).name.removesuffix(".git") for p in manifests for url in re.findall(r'\.package\(url:\s*"([^"]+)"', p.read_text())}


class Licences(unittest.TestCase):
    def test_everybody_is_named(self):
        self.assertIn("SwiftTerm", foreign(), "the manifests are written in another way now: this test sees nothing")
        self.assertEqual({p.stem for p in TEXTS.glob("*.txt")}, foreign())

    def test_in_their_own_words(self):
        for file in TEXTS.glob("*.txt"):
            text = file.read_text(encoding="utf-8")
            self.assertRegex(text, r"Copyright \(c\) \d{4}")
            self.assertIn("The above copyright notice and this permission notice shall be", text, file.name)
            own = IOS / "KovanTerminal" / ".build" / "checkouts" / file.stem / "LICENSE"
            if own.exists():   # only where somebody has built it
                self.assertIn(own.read_text(encoding="utf-8").strip(), text, "their text has changed")

    def test_the_text_was_read_at_the_version_that_is_inside(self):
        manifest = (IOS / "KovanTerminal" / "Package.swift").read_text()
        self.assertIn('SwiftTerm.git", revision: "2ac12e98beadedc67cd56e622285a38f369075b8"', manifest,
                      "read its LICENSE again and what its files say of their origin, then change this line")

    def test_those_whose_code_swiftterm_took_over(self):
        text = (TEXTS / "SwiftTerm.txt").read_text(encoding="utf-8")
        for name in ("Miguel de Icaza", "The xterm.js authors", "Mitchell Hashimoto, Ghostty contributors", "Hayaki Saito"):
            self.assertRegex(text, rf"Copyright \(c\) [\d-]+,? {re.escape(name)}")


if __name__ == "__main__":
    unittest.main()
