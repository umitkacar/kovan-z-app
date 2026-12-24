"""android/tools/calls.py names what cannot compile after branches came together. Each kind stands here in a small tree of its own."""
import contextlib
import importlib.util
import io
import shutil
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("android_calls", ROOT / "android/tools/calls.py")
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)

HIVE = """package io.github.umitkacar.kovanz.hive

/** How it stands: Row(name). */
data class Reading(val names: List<String>, val readAtMs: Long? = null) {
    val isOld: Boolean get() = readAtMs == null
    fun off() = Reading(emptyList())
}

internal fun Row(name: String, isUnseen: Boolean, /** (a, b) */ isOpen: Boolean = false, open: (() -> Unit)?) = Unit
internal fun OldReading(reading: Reading, helps: Boolean = true) = Unit
"""
BOARD = """package io.github.umitkacar.kovanz.board

import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.Reading
import io.github.umitkacar.kovanz.hive.Row

class Room(private val way: String) {
    val board = "${way.let { "a \\" ${it.length} }" }}, Row()"
    val phase = 1
}

fun Page(reading: Reading, room: Room, close: () -> Unit) {
    // Row() is not called here.
    Row("ada", true) { close() }
    Row(isUnseen = false, name = "a, b", open = null)
    OldReading(reading, helps = reading.isOld)
    text(R.string.hive)
}
"""


class AndroidCalls(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        self.writes("hive/Hive.kt", HIVE)
        self.writes("board/Board.kt", BOARD)
        self.writes("../../../../../res/values/strings.xml", '<resources>\n    <string name="hive">Hive</string>\n</resources>\n')

    def place(self, name, where="main"):
        return (self.root / f"android/app/src/{where}/kotlin/io/github/umitkacar/kovanz" / name).resolve()

    def writes(self, name, text, where="main"):
        file = self.place(name, where)
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text, encoding="utf-8")

    def changes(self, name, old, new):
        text = self.place(name).read_text(encoding="utf-8")
        self.assertEqual(1, text.count(old), old)
        self.writes(name, text.replace(old, new))

    def said(self):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            code = tool.main([], self.root)
        lines = [line.replace("android/app/src/main/kotlin/io/github/umitkacar/kovanz/", "") for line in out.getvalue().splitlines()]
        self.assertEqual(1 if len(lines) > 1 else 0, code)
        return lines[:-1]

    def only(self, *words):
        """One fault, and all of [words] in it."""
        found = self.said()
        self.assertEqual(1, len(found), found)
        for word in words:
            self.assertIn(word, found[0])

    def test_the_app_of_today_is_whole(self):
        tree = tool.Tree(ROOT)
        self.assertGreater(len(tree.files), 300)
        self.assertEqual([], tree.faults())

    def test_a_whole_tree_is_not_blamed(self):
        self.assertEqual([], self.said())

    def test_an_empty_tree_is_no_whole_one(self):
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(1, tool.main([], Path(folder)))

    # ---- the calls

    def test_a_parameter_that_came_and_the_old_call(self):
        self.changes("hive/Hive.kt", "helps: Boolean = true)", "helps: Boolean = true, isWide: Boolean)")
        self.only("board/Board.kt:17:", "OldReading(): does not get isWide", "hive/Hive.kt:10")

    def test_a_parameter_that_went_and_the_old_call(self):
        self.changes("board/Board.kt", 'Row("ada", true)', 'Row("ada", true, false, null)')
        self.only("board/Board.kt:15:", "Row(): takes no block behind it")
        self.changes("board/Board.kt", "null) { close() }", "null, 1)")
        self.only("Row(): takes 4, and gets more")

    def test_a_parameter_with_another_name(self):
        self.changes("hive/Hive.kt", "helps: Boolean", "offers: Boolean")
        self.only("board/Board.kt:17:", "has no parameter helps")

    def test_a_property_of_another_type(self):
        """As in the two pages that went on giving the time when the word about an old reading wanted the reading."""
        self.changes("board/Board.kt", "OldReading(reading, ", "OldReading(reading.readAtMs, ")
        self.only("board/Board.kt:17:", "reading is a Reading, and reading.readAtMs is a Long")

    def test_a_class_with_two_constructors_takes_both(self):
        self.changes("board/Board.kt", "    val phase = 1\n", "    val phase = 1\n    constructor(way: Int, more: Int) : this(\"$way\")\n")
        self.changes("board/Board.kt", "    // Row()", "    Room(\"a\"); Room(1, 2)\n    // Row()")
        self.assertEqual([], self.said())
        self.changes("board/Board.kt", "Room(1, 2)", "Room(1, 2, 3)")
        self.only("Room():")

    def test_a_name_that_the_file_has_for_itself_is_left_alone(self):
        self.changes("board/Board.kt", "    // Row()", "    fun OldReading(one: Long?, helps: Boolean) = Unit\n    // Row()")
        self.changes("board/Board.kt", "OldReading(reading, ", "OldReading(reading.readAtMs, ")
        self.assertEqual([], self.said())

    # ---- the names

    def test_a_name_that_stands_twice_in_a_class(self):
        self.changes("board/Board.kt", "    val phase = 1\n", "    val phase = 1\n    var board: Int = 2; private set\n")
        self.only("board/Board.kt:11:", "board stands here a second time; the first is in line 9")

    def test_a_property_of_the_head_and_of_the_body(self):
        self.changes("board/Board.kt", "val phase", "val way")
        self.only("board/Board.kt:10:", "way stands here a second time")

    def test_the_same_name_with_other_parameters_or_in_another_class_is_no_second_one(self):
        self.changes("board/Board.kt", "    val phase = 1\n", "    fun a(one: Int) = 1\n    fun a(one: Long) = 1\n    class Inner { val board = 1 }\n    companion object { val board = 1 }\n")
        self.assertEqual([], self.said())
        self.changes("board/Board.kt", "one: Long", "other: Int")
        self.only("a stands here a second time")

    def test_a_class_that_two_files_of_a_package_have(self):
        self.writes("board/More.kt", "package io.github.umitkacar.kovanz.board\n\nclass Room\n")
        self.only("Room stands in", "too")
        self.writes("board/More.kt", "package io.github.umitkacar.kovanz.board\n\nprivate class Other\n")
        self.assertEqual([], self.said())

    def test_a_function_that_two_files_of_a_package_have(self):
        """As the word of the contract that was private in one file and not in the other: whoever calls it there has two."""
        self.changes("board/Board.kt", "class Room(", "private fun String.need(name: String) = name\n\nclass Room(")
        self.writes("board/More.kt", "package io.github.umitkacar.kovanz.board\n\ninternal fun String.need(name: String) = name\n")
        self.only("need stands in", "too")
        self.writes("board/More.kt", "package io.github.umitkacar.kovanz.board\n\nprivate fun String.need(name: String) = name\n")
        self.assertEqual([], self.said())
        self.writes("board/More.kt", "package io.github.umitkacar.kovanz.board\n\ninternal fun Int.need(name: String) = name\ninternal fun String.need(at: Int) = at\n")
        self.assertEqual([], self.said())

    def test_a_private_class_is_not_alone_in_its_package(self):
        self.changes("board/Board.kt", "class Room(", "private class Seat\n\nclass Room(")
        self.writes("board/More.kt", "package io.github.umitkacar.kovanz.board\n\nprivate class Seat\n")
        self.only("Seat stands in", "too")

    def test_a_property_on_a_thing_without_its_import(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "internal val Reading.isEmpty: Boolean get() = names.isEmpty()\ninternal val Reading.isAlone: Boolean get() = names.size == 1\n\ninternal fun Row(")
        self.changes("board/Board.kt", "helps = reading.isOld", "helps = reading.isAlone")
        self.only("board/Board.kt:17:", ".isAlone has no import", "kovanz.hive")
        self.changes("board/Board.kt", "import io.github.umitkacar.kovanz.hive.Row\n", "import io.github.umitkacar.kovanz.hive.Row\nimport io.github.umitkacar.kovanz.hive.isAlone\n")
        self.assertEqual([], self.said())

    def test_a_property_that_a_class_has_too_is_left_alone(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "internal val Reading.phase: Int get() = 1\n\ninternal fun Row(")
        self.changes("board/Board.kt", "    text(R", "    room.phase\n    text(R")
        self.assertEqual([], self.said())

    def test_a_variable_of_a_function_is_no_property_of_a_class(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "internal val Reading.isAlone: Boolean get() = names.size == 1\n\nfun other() { var isAlone = true }\n\ninternal fun Row(")
        self.changes("board/Board.kt", "helps = reading.isOld", "helps = reading.isAlone")
        self.only(".isAlone has no import")

    def test_an_import_that_leads_nowhere(self):
        self.changes("board/Board.kt", "import io.github.umitkacar.kovanz.hive.Row\n", "import io.github.umitkacar.kovanz.hive.Row\nimport io.github.umitkacar.kovanz.hive.Gone\n")
        self.only("board/Board.kt:7:", "nothing is called Gone")

    def test_an_import_that_is_not_there(self):
        self.changes("board/Board.kt", "import io.github.umitkacar.kovanz.hive.Reading\n", "")
        self.only("Reading has no import", "kovanz.hive.Reading")

    def test_the_import_of_a_library_that_is_not_there(self):
        self.changes("hive/Hive.kt", "/** How", "import java.util.UUID\n\nval one = UUID(1, 2)\n\n/** How")
        self.assertEqual([], self.said())
        self.changes("board/Board.kt", "val phase = 1", "val phase = UUID(1, 2)")
        self.only("board/Board.kt:10:", "UUID has no import", "java.util.UUID")

    # ---- texts and pictures

    def test_a_text_and_a_picture_that_are_not_there(self):
        self.changes("board/Board.kt", "R.string.hive", "R.string.hives")
        self.only("board/Board.kt:18:", "there is no string hives")
        self.changes("board/Board.kt", "R.string.hives", "android.R.string.paste")
        self.assertEqual([], self.said())
        self.writes("../../../../../AndroidManifest.xml", '<manifest>\n<!-- android:icon="@mipmap/none" -->\n<application android:icon="@drawable/ic_bee" />\n</manifest>\n')
        self.only("AndroidManifest.xml:3:", "there is no drawable ic_bee")

    def test_what_a_test_brings_is_not_there_for_the_app(self):
        self.writes("board/Helps.kt", "package io.github.umitkacar.kovanz.board\n\nfun Helps(one: Int) = one\n", "test")
        self.changes("board/Board.kt", "    // Row()", "    Row(\"a\", true, open = null)\n    // Row()")
        self.writes("board/PageTest.kt", "package io.github.umitkacar.kovanz.board\n\nfun a() = Helps(1)\nfun b() = Room()\n", "test")
        self.only("board/PageTest.kt:4:", "Room(): does not get way")

    # ---- how a file is read

    def test_words_and_comments_are_no_code(self):
        code = 'a("}, ${b("x${c}")} \\" ") // d(\n/* e /* f */ g */ h(\'"\') i("""j" ${k} "")""")'
        self.assertEqual(['a', 'b', 'c', 'h', 'i', 'k'], tool.re.findall("[a-z]", tool.bare(code)))
        self.assertEqual(len(code), len(tool.bare(code)))
        self.assertEqual(code.count("\n"), tool.bare(code).count("\n"))

    def test_where_arguments_end(self):
        self.assertEqual(["a", "{ b, c -> d }", 'e(f, g)', "h < i", "j > k"], tool.pieces("a, { b, c -> d }, e(f, g), h < i, j > k"))
        self.assertEqual(3, len(tool.pieces("listSaver<A, B>({ it }), b, c")))
        self.assertEqual(["a: Map<B, C>", "d: (E, F) -> G = { x, y -> z }"], tool.pieces("a: Map<B, C>, d: (E, F) -> G = { x, y -> z }", of_types=True))


if __name__ == "__main__":
    unittest.main()
