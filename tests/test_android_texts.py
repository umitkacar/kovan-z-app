"""android/tools/texts.py carries the words of the iPhone app to Android."""
import contextlib
import importlib.util
import io
import shutil
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("android_texts", ROOT / "android/tools/texts.py")
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)


class AndroidTexts(unittest.TestCase):
    def setUp(self):
        self.catalog, self.res = tool.iphone(), tool.RES
        self.folder = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.folder)
        self.addCleanup(setattr, tool, "RES", self.res)

    @staticmethod
    def said(*words):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            return tool.main(list(words)), out.getvalue()

    def copied(self, old, new, where="values-tr"):
        """The real files, with one text of another day."""
        for name in ("values", "values-tr"):
            shutil.copytree(self.res / name, self.folder / name)
        file = self.folder / where / "strings.xml"
        text = file.read_text(encoding="utf-8")
        self.assertIn(old, text)
        file.write_text(text.replace(old, new), encoding="utf-8")
        tool.RES = self.folder

    def test_the_words_are_those_of_the_iphone(self):
        self.assertGreater(len(tool.texts("values")), 10)
        self.assertEqual([], list(tool.differs(self.catalog)), "a text of the iPhone has changed: python3 android/tools/texts.py fix")

    def test_a_plural_of_our_own_is_named_by_each_of_its_forms(self):
        """TextsTest wants it so, and says so only when the app has been built."""
        own = Path(self.folder / "only-here.txt")
        names = tool.OWN.read_text(encoding="utf-8").split()
        plural = next(n for n in names if n.endswith(".one")).removesuffix(".one")
        self.addCleanup(setattr, tool, "OWN", tool.OWN)
        tool.OWN = own
        for left, missing in (([plural], ["one", "other"]), ([plural + ".one"], ["other"])):
            own.write_text("\n".join([n for n in names if n.split(".")[0] != plural] + left), encoding="utf-8")
            self.assertEqual([(plural, form) for form in missing], sorted(d[0] for d in tool.differs(self.catalog)))

    def test_a_name_stands_once_in_each_language(self):
        """Two files with one name build no app, and only the build of Android would say so."""
        for where in ("values", "values-tr", "values-night"):
            names = [(e.tag, e.get("name")) for f in sorted((self.res / where).glob("*.xml")) for e in ET.parse(f).getroot()]
            self.assertTrue(names)
            self.assertEqual([], sorted({n for n in names if names.count(n) > 1}), where)

    def test_a_sign_without_its_backslash_is_named(self):
        """The words are the same, so nothing differs, and only the build of Android would say it."""
        self.assertEqual([], list(tool.bare()))
        self.copied("\\'", "'", "values")
        self.assertEqual([], list(tool.differs(self.catalog)))
        code, words = self.said()
        self.assertEqual(1, code)
        self.assertIn("' stands without its \\ in values\n", words)

    def test_which_signs_want_a_backslash(self):
        tool.RES = self.folder
        faults = {"Mac'te": "'", 'say "yes"': '"', "@home": "@", "?": "?", "two \\\\' of them": "'"}
        good = ["Mac\\'te", '\\"yes\\"', "\\@home", "\\?", "is it? me@home", "two\\nlines", ""]
        for here, there in (("values", "values-tr"), ("values-tr", "values")):
            for folder in (here, there):
                (self.folder / folder).mkdir(exist_ok=True)
            ones = "".join(f'<string name="f{i}">{text}</string><plurals name="p{i}"><item quantity="other">{text}</item></plurals>' for i, text in enumerate(faults))
            (self.folder / here / "a.xml").write_text(f"<resources>{ones}</resources>", encoding="utf-8")
            (self.folder / there / "a.xml").write_text("<resources>" + "".join(f'<string name="g{i}">{text}</string>' for i, text in enumerate(good)) + "</resources>", encoding="utf-8")
            wanted = [(here, name, sign) for i, sign in enumerate(faults.values()) for name in ((f"f{i}", ""), (f"p{i}", "other"))]
            self.assertEqual(wanted, list(tool.bare()))

    def test_it_ends_with_1_when_something_differs(self):
        self.assertEqual(0, self.said()[0])
        self.copied(">Kovan<", ">Eski kovan<")
        code, words = self.said()
        self.assertEqual(1, code)
        self.assertIn("hive: Turkish is 'Eski kovan', on the iPhone 'Kovan'", words)

    def test_an_english_text_that_left_the_iphone_is_named(self):
        self.copied(">Hive<", ">The hives<", "values")
        self.assertEqual([(("hive", ""), "The hives", "Kovan", None)], [d[:4] for d in tool.differs(self.catalog)])
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, tool.fix(self.catalog), "which text it is now, a person decides")

    def test_two_answers_are_no_answer(self):
        self.copied(">Kovan<", ">Eski kovan<")
        two = self.catalog | {"hive, elsewhere": ({"": "Hive"}, {"": "Arı kovanı"})}
        before = (self.folder / "values-tr/strings.xml").read_bytes()
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, tool.fix(two))
        self.assertEqual(before, (self.folder / "values-tr/strings.xml").read_bytes())

    def test_a_turkish_text_that_changed_is_taken_over(self):
        self.copied(">Kovan<", ">Eski kovan<")
        self.assertEqual([("hive", "")], [d[0] for d in tool.differs(self.catalog)])
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(1, tool.fix(self.catalog))
        self.assertEqual([], list(tool.differs(self.catalog)))
        self.assertEqual((self.res / "values-tr/strings.xml").read_bytes(), (self.folder / "values-tr/strings.xml").read_bytes())

    def test_android_says_some_things_in_its_own_words(self):
        self.assertEqual({"language", "files.one", "files.other"}, tool.only_here("files.one\nfiles.other\nlanguage\n"))
        names = tool.OWN.read_text(encoding="utf-8").splitlines()
        self.assertEqual(len(names), len(set(names)), "a name stands there twice")
        self.assertEqual(set(), tool.only_here("\n".join(names)) - {".".join(filter(None, name)) for name in tool.texts("values")}, "nobody has these texts any more")

    def test_arguments_and_signs(self):
        self.assertEqual("%d working", tool.android("%lld working"))
        self.assertEqual("%1$s and %2$d more", tool.android("%@ and %lld more"))
        self.assertEqual("%2$s, %1$s", tool.android("%2$@, %1$@"))
        self.assertEqual("Mac\\'te \\\"evet\\\" &amp; &lt;\\n", tool.written("Mac'te \"evet\" & <\n"))
        self.assertEqual("\\@home", tool.written("@home"))
        for text in ("Mac'te \"yes\" & <no>", "@home", "?", "two\nlines"):
            entry = ET.fromstring(f"<string>{tool.written(text)}</string>")
            self.assertEqual(text, tool.plain(entry.text))

    def test_every_text_of_every_page_can_be_written(self):
        """One name for one text inside a page, and both languages as files that Android's own reader would take."""
        pages = {file: tool.used(source, self.catalog) for file, source in tool.swift().items()}
        self.assertGreater(len(pages["TalkPieces"]), 30)
        self.assertIn("No KOVAN sessions on this computer.", pages["SessionsView"])
        for file, keys in pages.items():
            for language in (0, 1):
                root = ET.fromstring("<resources>" + "\n".join(tool.lines(key, self.catalog)[language] for key in keys) + "</resources>")
                names = [entry.get("name") for entry in root]
                self.assertEqual(sorted(set(names)), sorted(names), file)
                words = [e.text or "" for entry in root for e in ([entry] if entry.tag == "string" else entry)]
                self.assertTrue(all(map(str.strip, words)), f"{file}: a text without words")


if __name__ == "__main__":
    unittest.main()
