"""The words for the store fit into its fields, in both languages."""

import json
import re
import unittest
from pathlib import Path

STORE = Path(__file__).resolve().parents[1] / "store"
# Apple's limits, in letters.
FIELDS = {"name": 30, "subtitle": 30, "keywords": 100, "promotional_text": 170, "description": 4000}
NAMES = {"en-US": "Hive-Z", "tr": "Kovan-Z"}
# Guideline 2.3.7: no names of other products among the keywords.
OTHERS = ("claude", "codex", "anthropic", "openai", "tailscale", "herdr", "orca")


def text(language: str, field: str) -> str:
    return (STORE / language / f"{field}.txt").read_text(encoding="utf-8").strip()


class Store(unittest.TestCase):
    def test_every_field_is_there_and_fits(self):
        for language in NAMES:
            self.assertEqual({p.stem for p in (STORE / language).glob("*.txt")}, set(FIELDS))
            for field, most in FIELDS.items():
                with self.subTest(language=language, field=field):
                    self.assertTrue(1 < len(text(language, field)) <= most, len(text(language, field)))

    def test_each_language_has_its_own_name(self):
        for language, name in NAMES.items():
            self.assertEqual(text(language, "name"), name)
            self.assertIn(name, text(language, "description"))
            for other in set(NAMES.values()) - {name}:
                self.assertNotIn(other, "\n".join(text(language, field) for field in FIELDS))

    def test_keywords(self):
        for language in NAMES:
            words = text(language, "keywords").split(",")
            self.assertEqual(words, [word.strip() for word in words], "a blank after a comma costs a letter")
            self.assertEqual(len(words), len(set(words)))
            self.assertFalse([w for w in words if any(other in w.lower() for other in OTHERS)])
            self.assertLessEqual(len(",".join(words).encode()), 100, "Apple counts bytes here: a Turkish letter has two")
            self.assertFalse([w for w in words if len(w) < 3])

    def test_both_descriptions_have_the_same_parts(self):
        def shape(language: str) -> list[bool]:
            return [line == line.upper() and len(line) < 40 for line in text(language, "description").splitlines() if line]
        self.assertEqual(shape("en-US"), shape("tr"))
        self.assertGreaterEqual(sum(shape("tr")), 5)

    def test_one_owner_everywhere(self):
        """Apple wants the year and the owner, and adds the sign by itself."""
        owner = (STORE / "copyright.txt").read_text(encoding="utf-8").strip()
        self.assertRegex(owner, r"^20\d\d \S")
        self.assertIn(f"Copyright {owner}\n", (STORE.parent / "NOTICE").read_text(encoding="utf-8"))

    def test_the_note_for_the_reviewer(self):
        """It fits, and every button and agent that it names is in the app."""
        note = (STORE / "review_notes.txt").read_text(encoding="utf-8")
        self.assertLessEqual(len(note.encode()), 4000)
        words = json.loads((STORE.parent / "ios/KovanApp/Localizable.xcstrings").read_text())["strings"]
        hive = json.loads((STORE.parent / "ios/KovanKit/Sources/KovanKit/Resources/sample-hive.json").read_text())
        there = {*words, *(agent["name"] for agent in hive["agents"])}
        self.assertEqual([said for said in re.findall(r'"([^"]+)"', note) if said not in there], [])
        self.assertIn(f'"Changes in this folder" for "{next(iter(hive["changes"]))}"', note)
        self.assertIn(f'"{next(a["name"] for a in hive["agents"] if a.get("gives"))}" has a file', note)


if __name__ == "__main__":
    unittest.main()
