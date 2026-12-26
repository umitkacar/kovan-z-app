"""Every text of the iOS app exists in English and in Turkish.

Apple's own tool (`xcrun xcstringstool extract`) lists the texts in the Swift sources; each must be in
ios/KovanApp/Localizable.xcstrings with a Turkish entry. A text that a person can read but the tool cannot
find (a plain String) is caught by the second list. Needs Xcode; skipped by name where there is none.

A new text: write it in English as Text("...") or String(localized: "..."), add it to the catalog with its
Turkish, run this test. Texts that are not for translation (names, codes, terminal lines) are Text(verbatim:).
"""

import json
import plistlib
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

APP = Path(__file__).resolve().parents[1] / "ios" / "KovanApp"
CATALOG = APP / "Localizable.xcstrings"
LANGUAGES = ("en", "tr")
PLACEHOLDER = re.compile(r"%(?:(\d+)\$)?(@|lld|arg|\(\w+\))")

# Whole files without a Turkish side, each with the reason and an end.
NOT_YET = {"FlowView.swift": "the Flow tab leaves the app in 0.3"}

# Literals with a space or a capital letter that no person reads.
NOT_A_TEXT = {"turn failed", 
    "Kod ekranda.",                                                 # spoken in the language of an answer, which
    "The code is on the screen.",                                   # is not always the one of the app
    "kovan-app pair",  # a command
    "KOVAN",                                                        # the name
    "Use ",                                                         # the start of a title the host writes for a tool
    "no picture named %arg in Bees.xcassets",                       # stops a developer's build of the pictures
    "no picture %arg in %arg; set KOVAN_PICTURES",                  # the same, outside the app
}

# Small words in the code that no person reads: names of pictures, tags and states as KOVAN sends them.
IDENTIFIERS = {"assigning", "blocked", "cell", "checkmark", "clock", "dance", "desktopcomputer", "doc", "en", "end", "exclamationmark", "eye", "faceid",
               "hexagon", "hive", "house", "idle", "keyboard", "kovan", "late", "list", "lproj", "magnifyingglass", "minus", "mov", "nosign", "pane",
               "paperclip", "photo", "qrcode", "queen", "return", "running", "terminal", "touchid", "tr", "txt", "xmark"}


def has_tool() -> bool:
    return shutil.which("xcrun") is not None and subprocess.run(
        ["xcrun", "--find", "xcstringstool"], capture_output=True).returncode == 0


def key_shape(key: str) -> str:
    """The quick extraction does not know the type of an argument, the compiler does: compare without it."""
    return PLACEHOLDER.sub("%", key)


def values(entry: dict, language: str) -> list[dict]:
    """The string units of one language, with every plural form."""
    side = entry.get("localizations", {}).get(language, {})
    if "stringUnit" in side:
        return [side["stringUnit"]]
    return [form["stringUnit"] for form in side.get("variations", {}).get("plural", {}).values()]


def arguments(text: str) -> list[str]:
    """The arguments of a text in the order of the call, however the language places them."""
    found = [(int(m.group(1) or i), m.group(2)) for i, m in enumerate(PLACEHOLDER.finditer(text), 1)]
    return [kind for _, kind in sorted(found)]


def problems(catalog: dict, extracted: dict[str, str], potential: dict[str, str]) -> list[str]:
    """Everything that would show a person the wrong language. Empty when all is well."""
    strings, found = catalog["strings"], []
    known = {key_shape(key) for key in strings}
    for key in sorted(extracted):
        if key_shape(key) not in known:
            found.append(f"not in the catalog: {key!r} ({extracted[key]})")
    used = {key_shape(key) for key in extracted}
    for key, entry in sorted(strings.items()):
        if key_shape(key) not in used:
            found.append(f"in the catalog, but nowhere in the app: {key!r}")
        turkish = values(entry, "tr")
        if not turkish or any(u.get("state") != "translated" or not u.get("value", "").strip() for u in turkish):
            found.append(f"no Turkish: {key!r}")
        for language in LANGUAGES:
            for unit in values(entry, language):
                if re.search(r"[%\s]", key) and arguments(unit["value"]) != arguments(key):
                    found.append(f"other arguments in {language}: {key!r}")
    for text in sorted(potential):
        words = PLACEHOLDER.sub("", text).strip()
        readable = re.search(r"[A-Za-z]", words) and (" " in words or re.match(r"[A-Za-z][a-z]+$", words))
        if readable and text not in NOT_A_TEXT | IDENTIFIERS and key_shape(text) not in known:
            found.append(f"a person may read this, and it cannot be translated: {text!r} ({potential[text]})")
    return found


def extract(files: list[Path]) -> tuple[dict[str, str], dict[str, str]]:
    """(texts the app looks up, other literals that might be meant as one), each with its place in the sources."""
    tables: dict[str, dict[str, str]] = {}
    with tempfile.TemporaryDirectory() as folder:
        subprocess.run(["xcrun", "xcstringstool", "extract", "--modern-localizable-strings", "--SwiftUI", "--SwiftUI-Text",
                        "--all-potential-swift-keys", "-o", folder, *map(str, files)],
                       check=True, capture_output=True, timeout=120)
        for path in Path(folder).glob("*.stringsdata"):
            data = json.loads(path.read_text(encoding="utf-8"))
            for table, rows in data["tables"].items():
                for row in rows:
                    line = row.get("location", {}).get("startingLine", 0)
                    tables.setdefault(table, {})[row["key"]] = f"{Path(data['source']).name}:{line}"
    return tables.get("Localizable", {}), tables.get("__PotentialKeys", {})


@unittest.skipUnless(has_tool(), "needs Xcode's xcstringstool")
class Texts(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        files = sorted(p for p in APP.glob("**/*.swift") if p.name not in NOT_YET)
        cls.catalog = json.loads(CATALOG.read_text(encoding="utf-8"))
        cls.extracted, cls.potential = extract(files)

    def test_every_text_has_a_turkish_entry(self):
        self.assertGreater(len(self.extracted), 100, "the extraction found next to nothing: it did not work")
        self.assertGreater(len(self.potential), 20)
        self.assertEqual(problems(self.catalog, self.extracted, self.potential), [])

    def test_the_check_sees_each_kind_of_fault(self):
        def with_change(change):
            catalog = json.loads(json.dumps(self.catalog))
            change(catalog["strings"])
            return "\n".join(problems(catalog, self.extracted, self.potential))

        self.assertIn("not in the catalog: 'Settings'", with_change(lambda s: s.pop("Settings")))
        self.assertIn("no Turkish: 'Settings'", with_change(lambda s: s["Settings"]["localizations"].pop("tr")))
        self.assertIn("no Turkish: 'Settings'", with_change(
            lambda s: s["Settings"]["localizations"]["tr"]["stringUnit"].update(state="needs_review")))
        self.assertIn("nowhere in the app: 'Old text'", with_change(lambda s: s.update({"Old text": s["Settings"]})))
        self.assertIn("other arguments in tr: 'State: %@'", with_change(
            lambda s: s["State: %@"]["localizations"]["tr"]["stringUnit"].update(value="Durum")))
        for text in ("A plain sentence", "paused"):
            self.assertIn(f"cannot be translated: {text!r}",
                          "\n".join(problems(self.catalog, self.extracted, self.potential | {text: "X.swift:1"})))

    def test_every_state_word_is_translated(self):
        """A state is chosen at run time, so the app would show an untranslated one in English without a sign."""
        look = (APP.parent / "KovanKit" / "Sources" / "KovanKit" / "PaneLook.swift").read_text(encoding="utf-8")
        words = re.findall(r'\(word, tone, bee\) = \("([^"]+)"', look)
        self.assertGreaterEqual(len(words), 6)
        switch = (APP / "Words.swift").read_text(encoding="utf-8")
        for word in words:
            self.assertIn(word, self.extracted)
            self.assertRegex(switch, rf'case "{word}".*localized: "{word}"')

    def test_no_state_word_goes_to_the_screen_untranslated(self):
        """`PaneLook.word` is an English identifier: a person reads it only through Words or a StateBadge."""
        for path in sorted(APP.glob("**/*.swift")):
            for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
                if re.search(r"Text\(.*\.word\b", line):
                    self.assertIn("Words.", line, f"{path.name}:{number}")

    def test_times_and_numbers_follow_the_chosen_language(self):
        """`.current` and `formatted()` keep the language of the start: `AppLanguage.now.locale` is the one on the screen."""
        for path in sorted(APP.glob("**/*.swift")):
            if path.name in NOT_YET | {"AppLanguage.swift": ""}:
                continue
            for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
                if re.search(r"\.formatted\(|with: \.current|Locale\.current|bundle: \.main", line):
                    self.assertIn("AppLanguage.now.locale", line, f"{path.name}:{number}")

    def test_titles_of_pages_follow_the_chosen_language(self):
        """`navigationTitle("...")` asks the main bundle, which keeps the language of the start: 'Settings' stood over a Turkish page
        until the app was started anew (seen on a phone)."""
        found = [f"{file.name}:{number}" for file in sorted(APP.glob("*.swift")) for number, line in enumerate(file.read_text(encoding="utf-8").splitlines(), 1)
                 if 'navigationTitle("' in line]
        self.assertEqual(found, [])

    def test_the_red_of_a_page_is_the_apps_own(self):
        """The red that iOS gives a destructive button is 2.8 to 1 on the wax by day. In a question of the system it is right."""
        pale = []
        for path in APP.glob("*.swift"):
            lines = path.read_text().split("\n")
            for n, line in enumerate(lines):
                if re.search(r'Button\("[^"]+", role: \.destructive', line) and not re.search(r"\.(confirmationDialog|alert)\(|confirmationDialog\(", "\n".join(lines[max(0, n - 3):n])):
                    pale.append(f"{path.name}:{n + 1}")
        self.assertEqual([], pale, 'Button(role: .destructive) { } label: { Text("...").foregroundStyle(Theme.danger) }')

    def test_verbatim_is_not_for_sentences(self):
        """`verbatim:` is for names, codes and terminal lines. Two words in a row are a text for a person."""
        for path in sorted(APP.glob("**/*.swift")):
            if path.name in NOT_YET:
                continue
            for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
                for literal in re.findall(r'verbatim: "((?:[^"\\]|\\.)*)"', line):
                    plain = re.sub(r"\\\((?:[^()]|\([^()]*\))*\)", "", literal)
                    self.assertNotRegex(plain, r"[A-Za-z]{2,} +[A-Za-z]{2,}", f"{path.name}:{number}")

    def test_no_capital_letters_without_a_language(self):
        """"bitti".uppercased() is BITTI; Turkish writes BİTTİ. Words.capitals() knows the language."""
        for path in sorted(APP.glob("**/*.swift")):
            for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
                self.assertNotRegex(line, r"\.uppercased\(\)|\.capitalized\b|\.textCase\(", f"{path.name}:{number}")

    def test_permission_texts_and_their_english_agree(self):
        catalog = json.loads((APP / "InfoPlist.xcstrings").read_text(encoding="utf-8"))["strings"]
        project = (APP.parent / "project.yml").read_text(encoding="utf-8")
        asked = dict(re.findall(r'INFOPLIST_KEY_(NS\w+UsageDescription): "(.+)"', project))
        info = plistlib.loads((APP.parent / "KovanApp-Info.plist").read_bytes())
        asked.update({k: v for k, v in info.items() if k.endswith("UsageDescription")})
        asked["CFBundleDisplayName"] = re.search(r"INFOPLIST_KEY_CFBundleDisplayName: (.+)", project).group(1)
        self.assertEqual(set(catalog), set(asked))
        for key, english in asked.items():
            self.assertEqual([u["value"] for u in values(catalog[key], "en")], [english])
            self.assertTrue(all(u["value"].strip() for u in values(catalog[key], "tr")) and values(catalog[key], "tr"), key)

    def test_the_app_has_one_name_in_each_language(self):
        """Hive-Z in English, Kovan-Z in Turkish. KOVAN is the program on the computer."""
        for name in ("Localizable", "InfoPlist"):
            for key, entry in json.loads((APP / f"{name}.xcstrings").read_text(encoding="utf-8"))["strings"].items():
                english = [key] + [u["value"] for u in values(entry, "en")]
                turkish = [u["value"] for u in values(entry, "tr")]
                self.assertFalse([t for t in english if "Kovan-Z" in t] + [t for t in turkish if "Hive-Z" in t], key)
                self.assertEqual("Hive-Z" in " ".join(english), "Kovan-Z" in " ".join(turkish), key)

    def test_the_extension_of_the_alerts_speaks_turkish_too(self):
        """It is a program of its own with words of its own, and it is told nothing by the app."""
        ios = APP.parent
        words = json.loads((ios / "KovanAlertWords" / "Localizable.xcstrings").read_text())["strings"]
        said = {t for p in (ios / "KovanAlert").glob("*.swift") for t in re.findall(r'String\(localized: "([^"]+)"', p.read_text())}
        self.assertEqual({re.sub(r"\\\([^)]*\)", "%lld", text) for text in said}, set(words), "only numbers stand inside a sentence here")
        for key, one in words.items():
            self.assertTrue(one["localizations"]["tr"]["stringUnit"]["value"], key)
            # Written out, or the package has a Turkish folder alone, and iOS may take that for everybody.
            self.assertEqual(one["localizations"]["en"]["stringUnit"]["value"], key)
        self.assertRegex((ios / "project.yml").read_text(), r"KovanAlertWords/Localizable\.xcstrings, buildPhase: resources")


if __name__ == "__main__":
    unittest.main()
