"""The letters of the iPhone's pages can be read by day and by night: no grey of iOS, which is made for white, on our cream."""

import re
import unittest
from pathlib import Path

APP = Path(__file__).resolve().parent.parent / "ios" / "KovanApp"
NAMED = re.compile(r'static let (\w+) = adaptive\(light: 0x(\w{6}), dark: 0x(\w{6})\)')
SMALL = 4.5   # to one: what small letters need (WCAG 1.4.3)


def light(colour: str) -> float:
    parts = [int(colour[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    return sum(w * (p / 12.92 if p <= 0.04045 else ((p + 0.055) / 1.055) ** 2.4) for w, p in zip((0.2126, 0.7152, 0.0722), parts, strict=True))


def contrast(one: str, other: str) -> float:
    low, high = sorted((light(one), light(other)))
    return (high + 0.05) / (low + 0.05)


def blocks(text: str, word: str):
    """(line, what stands between the braces) of every `word: { … }`."""
    for found in re.finditer(rf"\b{word}: \{{", text):
        end, deep = found.end(), 1
        while deep:
            deep += {"{": 1, "}": -1}.get(text[end], 0)
            end += 1
        yield text.count("\n", 0, found.start()) + 1, text[found.end():end - 1].strip()


class Letters(unittest.TestCase):
    def setUp(self):
        self.pages = {p.name: p.read_text(encoding="utf-8") for p in sorted(APP.glob("*.swift"))}
        self.assertGreater(len(self.pages), 20)

    def test_the_colours_of_small_letters(self):
        colours = {name: (day, night) for name, day, night in NAMED.findall(self.pages["Theme.swift"].replace("private ", ""))}
        for letters in ("textPrimary", "textSecondary", "honey", "coral", "leaf"):
            for ground in ("background", "cellFill"):
                for when in (0, 1):
                    with self.subTest(letters=letters, ground=ground, when=("day", "night")[when]):
                        self.assertGreaterEqual(contrast(colours[letters][when], colours[ground][when]), SMALL)

    def test_the_head_and_the_foot_of_a_list_have_a_colour_of_ours(self):
        seen, pale = 0, []
        for name, text in self.pages.items():
            for word in ("header", "footer"):
                for line, inner in blocks(text, word):
                    seen += 1
                    inner = re.sub(r"\A(?://[^\n]*\n\s*)+", "", inner)   # what somebody says about it has no colour
                    if not re.match(r"(?:if [^{\n]*\{ )?Quiet \{", inner) and "foregroundStyle(" not in inner and not re.match(r"head\b", inner):
                        pale.append(f"{name}:{line} {word}: {inner[:60]}")
        self.assertGreater(seen, 25)
        self.assertEqual(pale, [])

    def test_what_stands_behind_a_name_has_one_too(self):
        found = [f"{name}: {line.strip()[:90]}" for name, text in self.pages.items() for line in text.splitlines()
                 if re.search(r'LabeledContent\("[^"]+", value:', line)]
        self.assertEqual(found, [])

    def test_the_card_in_settings_says_the_whole_name_of_the_computer(self):
        """Two of one name are told apart by their address, which stands at the end."""
        card = self.pages["SettingsView.swift"].split("struct ComputerCard")[1].split("struct ConnectionDetails")[0]
        self.assertIn("model.names[pairing.computer]", card)
        self.assertNotIn("lineLimit", card)


if __name__ == "__main__":
    unittest.main()
