"""android/tools/screens.py takes pictures of the app's pages on an emulator. What needs no emulator is tested here."""
import contextlib
import importlib.util
import io
import json
import re
import tempfile
import unittest
from pathlib import Path
from xml.sax.saxutils import quoteattr

ROOT = Path(__file__).resolve().parents[1]
FILE = ROOT / "android/tools/screens.py"
spec = importlib.util.spec_from_file_location("android_screens", FILE)
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)


class AndroidScreens(unittest.TestCase):
    def walk(self, language):
        return tool.Walk(tool.Glass("echo", tool.APP), Path("."), "phone", language, "day", None)

    def test_every_word_it_looks_for_is_a_text_of_the_app(self):
        source = FILE.read_text(encoding="utf-8")
        asked = set(re.findall(r'(?:words\[|self\.go\(|self\.there\()"(\w+)"', source))
        for pictured in re.findall(r"self\.picture\(([^\n]*)\)\n", source):
            asked.update(word for word in re.findall(r'"([a-z_]+)"', pictured) if word != "large")
        asked.update(tool.NOT_READ)
        self.assertGreater(len(asked), 30)
        for language in tool.LANGUAGES:
            self.assertEqual(set(), {name for name in asked if not self.walk(language).words.get(name)})

    def test_the_last_choice_of_the_question_stands_in_the_sample(self):
        sample = json.loads((ROOT / "ios/KovanKit/Sources/KovanKit/Resources/sample-hive.json").read_text(encoding="utf-8"))
        asks = next(one["question"] for one in sample["agents"] if "question" in one)
        self.assertEqual([tool.FOR_GOOD], [one["label"] for one in asks["choices"] if one["role"] == "always"])

    def test_every_page_has_its_picture_in_its_leg(self):
        source = FILE.read_text(encoding="utf-8")
        for leg, pages in tool.LEGS.items():
            body = source.split(f"    def {leg}(self)")[1].split("\n    def ")[0]
            self.assertEqual(list(pages), re.findall(r'self\.picture\("([^"]+)"', body), leg)
        self.assertEqual(len(tool.PAGES), len(set(tool.PAGES)))

    def test_every_picture_has_a_line_in_both_languages(self):
        rows = [line.split("\t") for line in FILE.with_suffix(".tsv").read_text(encoding="utf-8").splitlines()]
        self.assertEqual(["page", "en", "tr"], rows[0])
        self.assertEqual(list(tool.PAGES), [row[0] for row in rows[1:]])
        for page, *lines in rows[1:]:
            self.assertEqual(2, len(set(lines)), page)
            for line in lines:
                self.assertTrue(line.endswith(".") and len(line) <= 140, f"{page}: {len(line)}")

    def test_a_phone_is_refused_and_nothing_is_touched(self):
        """The command answers, and it is no emulator."""
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stderr(io.StringIO()) as said:
            touched = Path(folder, "touched")
            self.assertEqual(65, tool.main(["--adb", f"sh -c 'echo \"$@\" >> {touched}' adb", "--out", folder]))
            self.assertEqual(["shell getprop ro.boot.qemu", "shell getprop ro.kernel.qemu"], touched.read_text().splitlines())
        self.assertIn("no emulator", said.getvalue())

    def test_a_half_started_emulator_and_one_without_the_app_are_left_alone(self):
        for answers, code, why in ((r"shell\ getprop\ ro.boot.qemu) echo 1;;", 75, "not finished"), (r"shell\ getprop*) echo 1;;", 66, "does not stand")):
            with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stderr(io.StringIO()) as said:
                self.assertEqual(code, tool.main(["--adb", f"sh -c 'case \"$*\" in {answers} esac' adb", "--out", folder]))
            self.assertIn(why, said.getvalue())

    def test_a_page_that_could_not_read_something_gets_no_picture(self):
        for language in tool.LANGUAGES:
            with tempfile.TemporaryDirectory() as folder:
                walk, taken, glass = self.walk(language), Path(folder, "taken"), Path(folder, "glass.xml")
                walk.glass.adb = ["sh", "-c", f'case "$*" in *screencap*) echo >> {taken};; *) cat {glass};; esac', "adb"]

                def shows(*texts):
                    glass.write_text("<hierarchy>" + "".join(f"<node text={quoteattr(text)} bounds='[0,0][9,9]'/>" for text in texts) + "</hierarchy>", encoding="utf-8")
                bar = walk.words["only_a_sample"]
                shows(bar)
                walk.is_read("26-terminal")
                for word in tool.NOT_READ:
                    # A row says all its texts in one.
                    shows(bar, "her terminal, " + walk.words[word])
                    with self.assertRaisesRegex(tool.NotThere, "26-terminal: the page says", msg=word):
                        walk.is_read("26-terminal")
                with self.assertRaisesRegex(tool.NotThere, "the page says"):
                    walk.picture("26-terminal")
                self.assertFalse(taken.exists())

    def test_there_is_no_command_by_itself(self):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            tool.main(["--out", "."])

    def test_where_the_words_stand(self):
        dump = ('UI dumped\n<?xml version="1.0"?><hierarchy rotation="0"><node text="" content-desc="List" bounds="[0,10][100,30]">'
                '<node text="Tasks &amp; more" content-desc="" bounds="[200,100][300,200]"/><node text="gone" bounds="[5,5][5,5]"/></node></hierarchy>')
        self.assertEqual([("List", (50, 20)), ("Tasks & more", (250, 150))], tool.places(dump))
        self.assertEqual([], tool.places("ERROR: could not get idle state."))

    def test_what_google_play_does_not_take(self):
        for width, height, _ in tool.SIZES.values():
            self.assertEqual([], tool.faults((width, height), (width, height), 1))
        self.assertEqual(1, len(tool.faults((1080, 1920), (1080, 1920), tool.MOST_BYTES + 1)))
        self.assertEqual(1, len(tool.faults((1080, 2600), (1080, 2600), 1)))
        self.assertEqual(1, len(tool.faults((720, 1280), (720, 1280), 1)))
        self.assertEqual(1, len(tool.faults((1920, 1080), (1080, 1920), 1)))


if __name__ == "__main__":
    unittest.main()
