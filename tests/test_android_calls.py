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

    def test_a_parameter_that_came_behind_the_block(self):
        self.changes("hive/Hive.kt", "open: (() -> Unit)?)", "open: (() -> Unit)? = null, isWhole: Boolean = true)")
        self.only("board/Board.kt:15:", "Row(): gives the block behind it to isWhole, a Boolean", "hive/Hive.kt:9")
        self.changes("board/Board.kt", "true) { close() }", "true, open = { close() })")
        self.assertEqual([], self.said())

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

    def test_a_function_of_the_same_class(self):
        """As in the talk: its search had one more parameter, and one of the two calls in the file went on without it."""
        room = "    private var missing = 0\n    fun reads(one: String) = if (one.isEmpty()) one else missing(one)\n    private fun missing(one: String): String = one + missing\n    val phase = 1\n"
        self.changes("board/Board.kt", "    val phase = 1\n", room)
        self.assertEqual([], self.said())
        self.changes("board/Board.kt", "missing(one: String)", "missing(one: String, isBefore: Boolean)")
        self.only("board/Board.kt:11:", "missing(): does not get isBefore", "line 12")
        self.changes("board/Board.kt", "else missing(one)", "else missing(one, isBefore = true)")
        self.assertEqual([], self.said())
        self.changes("board/Board.kt", "isBefore = true", "isBehind = true")
        self.only("missing(): has no parameter isBehind")

    def test_a_function_within_a_function_and_one_of_the_companion(self):
        self.changes("board/Board.kt", "    // Row()", "    fun goes(one: Int, two: Int) = one\n    listOf(1).forEach { goes(it) }\n    // Row()")
        self.only("board/Board.kt:15:", "goes(): does not get two", "line 14")
        self.changes("board/Board.kt", "goes(it)", "goes(it, 2)")
        self.changes("board/Board.kt", "    val phase = 1\n", "    val phase = made()\n    companion object { private fun made(way: Int) = way }\n")
        self.only("board/Board.kt:10:", "made(): does not get way", "line 11")

    def test_a_name_that_can_mean_something_else_is_left_alone(self):
        for good in (
            # Another one of the same class takes it, or one of a class that this file speaks of.
            "    fun a() = goes(1)\n    fun goes(one: Int) = one\n    fun goes(one: Int, two: Int) = one\n",
            "    fun a(one: Reading) = goes(1)\n    fun goes(one: Int, two: Int) = one\n",
            # A block, a value that nobody knows, and a thing whose own function it is.
            "    fun a(goes: (Int) -> Unit) = goes(1)\n    fun goes(one: Int, two: Int) = one\n",
            "    fun a() { val goes = way.other; goes(1) }\n    fun goes(one: Int, two: Int) = one\n",
            "    fun a() = with(way) { goes(1) }\n    fun goes(one: Int, two: Int) = one\n",
            # It has the default of the one that it replaces.
            "    fun a() = goes(1)\n    override fun goes(one: Int, two: Int) = one\n",
            # Kotlin has one of this name too, and the word of a property is no call.
            "    val b: Int get() = 1\n    fun a() = check(b == 1)\n    fun check(one: Int, two: Int) = one\n    fun get(id: Int) = id\n",
            # It stands in a class beside this one.
            "    fun a() = goes(1)\n    class Inner { fun goes(one: Int, two: Int) = one }\n",
        ):
            with self.subTest(good=good):
                self.writes("hive/Hive.kt", HIVE.replace("    fun off()", "    fun goes(one: Int) = one\n    fun off()") if "Reading" in good else HIVE)
                self.writes("board/Board.kt", BOARD.replace("    val phase = 1\n", good))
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

    def test_a_drawn_thing_on_a_thing_without_its_import(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "internal fun Reading.Turns(name: String) = Unit\n\ninternal fun Row(")
        self.changes("board/Board.kt", "    text(R", "    reading.Turns(\"ada\")\n    text(R")
        self.only("board/Board.kt:18:", ".Turns has no import", "kovanz.hive")
        # A word of an enum, or a class within a class.
        self.changes("board/Board.kt", "reading.Turns(\"ada\")", "Way.Turns")
        self.assertEqual([], self.said())

    def test_a_function_that_is_called_by_its_name_without_its_import(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "internal fun namesOf(all: List<String>) = all\n\ninternal fun Row(")
        self.changes("board/Board.kt", "    text(R", "    text(namesOf(reading.names))\n    text(R")
        self.only("board/Board.kt:18:", "namesOf has no import", "kovanz.hive")
        for way in ("hive.namesOf", "hive.*"):
            self.changes("board/Board.kt", "import io.github.umitkacar.kovanz.hive.Row\n", f"import io.github.umitkacar.kovanz.hive.Row\nimport io.github.umitkacar.kovanz.{way}\n")
            self.assertEqual([], self.said())
            self.changes("board/Board.kt", f"import io.github.umitkacar.kovanz.{way}\n", "")

    def test_a_function_of_the_same_package_or_of_the_file_needs_none(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "internal fun namesOf(all: List<String>) = all\n\ninternal fun Row(")
        self.writes("hive/More.kt", "package io.github.umitkacar.kovanz.hive\n\nfun all() = namesOf(emptyList())\n")
        self.writes("tasks/Tasks.kt", "package io.github.umitkacar.kovanz.tasks\n\nprivate fun namesOf(n: Int) = n\n\nfun all() = namesOf(1)\n")
        self.assertEqual([], self.said())

    def test_a_function_that_a_thing_or_a_library_has_too_is_left_alone(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "internal fun text(id: Int) = id\ninternal fun way(id: Int) = id\n\ninternal fun Row(")
        self.changes("board/Board.kt", "import io.github.umitkacar.kovanz.R\n", "import androidx.compose.text\nimport io.github.umitkacar.kovanz.R\n")
        self.writes("tasks/Tasks.kt", "package io.github.umitkacar.kovanz.tasks\n\nopen class Task { fun way(n: Int) = n }\n")
        self.writes("board/More.kt", "package io.github.umitkacar.kovanz.board\n\nimport io.github.umitkacar.kovanz.tasks.Task\n\nclass Mine : Task() { val here = way(1) }\n")
        self.assertEqual([], self.said())

    def test_a_reference_to_a_function_on_a_thing_inside_a_class(self):
        self.changes("board/Board.kt", "    val phase = 1\n", "    private fun Reading.first(n: Int) = names[n]\n    fun all(one: Reading) = listOf(1).map(one::first)\n")
        self.only("board/Board.kt:11:", "::first stands on a thing")
        self.changes("board/Board.kt", "map(one::first)", "map { one.first(it) }")
        self.assertEqual([], self.said())
        # Outside of every class it can be referred to.
        self.changes("board/Board.kt", "fun Page(", "private fun Reading.last(n: Int) = names[n]\nfun all(one: Reading) = listOf(1).map(one::last)\n\nfun Page(")
        self.assertEqual([], self.said())

    def test_a_reference_that_compose_may_keep_for_ever(self):
        """Enter gave no task for a day: the page had kept the function of the moment in which nothing was written."""
        def page(rows: str) -> None:
            self.writes("board/Enter.kt", "package io.github.umitkacar.kovanz.board\n\n@Composable\nfun Field(ready: Boolean, press: () -> Unit) {\n" + rows + "}\n\n@Composable\nfun Button(press: () -> Unit) = Unit\nfun plain(press: () -> Unit) = Unit\n")
        page("    fun enters() { if (ready) press() }\n    Button(::enters)\n")
        self.only("board/Enter.kt:6:", "::enters reads press, ready", "write { enters() }")
        page("    val isLong = ready\n    fun goes() = isLong\n    fun enters() { goes() }\n    Button(press = ::enters)\n")
        self.only("board/Enter.kt:8:", "::enters reads isLong")
        page("    val kept = remember(ready) { ready }\n    fun enters() { kept }\n    Button(::enters)\n")
        self.only("::enters reads kept")
        for good in (
            "    fun enters() { if (ready) press() }\n    Button { enters() }\n",
            # What Compose keeps for it is read when it is called.
            "    var isLong by remember { mutableStateOf(false) }\n    val room = remember { Any() }\n    fun enters() { isLong = room == null }\n    Button(::enters)\n",
            # A value of its own with the same name.
            "    fun enters(ready: Boolean) { val press = ready }\n    Button(::enters)\n",
            # Asked at once, or handed to one who keeps nothing.
            "    fun enters() = ready\n    listOf(1).any(::enters)\n    plain(::enters)\n    Modifier.clickable(onClick = ::enters)\n",
        ):
            with self.subTest(good=good):
                page(good)
                self.assertEqual([], self.said())

    def test_what_a_person_has_judged_is_no_free_pass(self):
        """The list says what a function may read. The name alone would forgive it whatever it reads later."""
        page = """package io.github.umitkacar.kovanz.several

@Composable
fun Write(place: Any, choice: Any) {
    val focus = LocalFocusManager.current
    val number = choice.hashCode()
    fun goesOn() { focus.clear(); choice.look(place) }
    HoneyButton(::goesOn)
}

@Composable
fun HoneyButton(press: () -> Unit) = Unit
"""
        self.writes("several/SeveralPage.kt", page)
        self.assertEqual([], self.said())
        self.changes("several/SeveralPage.kt", "{ focus.clear();", "{ if (number > 0) focus.clear();")
        self.only("several/SeveralPage.kt:8:", "::goesOn reads number,")
        # The same name in another file is another function.
        self.writes("several/SeveralPage.kt", "package io.github.umitkacar.kovanz.several\n")
        self.writes("board/SeveralPage.kt", page.replace("kovanz.several", "kovanz.board"))
        self.only("board/SeveralPage.kt:8:", "::goesOn reads choice, focus, place")

    def test_a_value_that_is_not_there_yet(self):
        """Every talk that was opened fell for an evening: its note was read before the place that it is read into was made."""
        def room(rows: str) -> None:
            self.writes("board/Made.kt", "package io.github.umitkacar.kovanz.board\n\nclass Made(private val way: String) {\n    init { reads() }\n" + rows + "}\n")
        room("    private fun reads() { unseen += way }\n    private var unseen = emptySet<String>()\n")
        self.only("board/Made.kt:6:", "unseen stands below init in line 4", "reads() there uses it before")
        room("    private fun reads() { if (way.isEmpty()) looks() }\n    private fun looks() = this.unseen.size\n    private val unseen by lazy { listOf(way) }\n")
        self.only("board/Made.kt:7:", "reads() there uses it by looks() before")
        for good in (
            # Nobody can say when this one is called.
            "    private fun reads() { way.listen { unseen += way } }\n    private var unseen = emptySet<String>()\n",
            # It keeps nothing, so it is there at once.
            "    private fun reads() = unseen\n    private val unseen: Int get() = way.length\n",
            # Another thing's value, one of its own and one that nobody reads there.
            "    private fun reads() { way.unseen; val late = 1; late }\n    private val unseen = 1\n    private val left = 2\n",
        ):
            with self.subTest(good=good):
                room(good)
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

    # ---- a question that is asked only sometimes

    def test_a_question_to_compose_within_brackets_behind_an_and(self):
        self.changes("hive/Hive.kt", "internal fun Row(", "@Composable\n@ReadOnlyComposable\ninternal fun isLarge(): Boolean = true\n\ninternal fun Row(")
        self.changes("board/Board.kt", "import io.github.umitkacar.kovanz.hive.Row\n", "import io.github.umitkacar.kovanz.hive.Row\nimport io.github.umitkacar.kovanz.hive.isLarge\n")
        self.changes("board/Board.kt", "    text(R", "    val isLast = !reading.isOld && (room.phase == 1 || isLarge())\n    text(R")
        self.only("board/Board.kt:19:", "isLarge is asked only sometimes")
        for asked in ("!reading.isOld && isLarge()", "!reading.isOld && (isLarge())", "(room.phase == 1 || isLarge()) && !reading.isOld", "isLarge().let { !reading.isOld && (room.phase == 1 || it) }"):
            self.changes("board/Board.kt", "!reading.isOld && (room.phase == 1 || isLarge())", asked)
            self.assertEqual([], self.said(), asked)
            self.changes("board/Board.kt", asked, "!reading.isOld && (room.phase == 1 || isLarge())")

    def test_a_choice_behind_an_elvis_is_a_second_one(self):
        """As in the row of the round: with somebody next Compose had one group there, and with nobody two."""
        self.changes("hive/Hive.kt", "internal fun Row(", "@Composable\ninternal fun wordOf(n: Int): String = \"$n\"\n\ninternal fun Row(")
        self.changes("board/Board.kt", "import io.github.umitkacar.kovanz.hive.Row\n", "import io.github.umitkacar.kovanz.hive.Row\nimport io.github.umitkacar.kovanz.hive.wordOf\n")
        first = "val words = reading.readAtMs?.let { wordOf(1) }\n        ?: if (room.phase > 0) wordOf(2)\n        else wordOf(3)"
        self.changes("board/Board.kt", "    text(R", f"    {first}\n    text(R")
        self.only("board/Board.kt:19:", "wordOf stands in a second choice")
        for asked in (
            # One choice, or none that asks Compose.
            "val words = when { reading.readAtMs != null -> wordOf(1); room.phase > 0 -> wordOf(2); else -> wordOf(3) }",
            "val words = reading.readAtMs?.let { wordOf(1) } ?: wordOf(if (room.phase > 0) 2 else 3)",
            "val words = reading.readAtMs?.let { wordOf(1) }\n        ?: if (room.phase > 0) \"2\" else \"3\"\n    wordOf(4)",
            "val words = reading.readAtMs?.let { \"$it\" } ?: if (room.phase > 0) wordOf(2) else wordOf(3)",
        ):
            self.changes("board/Board.kt", first, asked)
            self.assertEqual([], self.said(), asked)
            self.changes("board/Board.kt", asked, first)
        self.changes("board/Board.kt", first, "val words = reading.readAtMs?.let { wordOf(1) } ?: when (room.phase) { 1 -> wordOf(2); else -> wordOf(3) }")
        self.only("board/Board.kt:19:", "wordOf stands in a second choice")

    def test_what_android_asks_of_compose_counts_too(self):
        self.changes("board/Board.kt", "    text(R", "    val isLast = reading.isOld || (room.phase == 1 && LocalConfiguration.current.fontScale > 1f)\n    text(R")
        self.only("board/Board.kt:18:", "LocalConfiguration.current is asked only sometimes")
        self.changes("board/Board.kt", "LocalConfiguration.current.fontScale > 1f", "reading.names.isEmpty()")
        self.assertEqual([], self.said())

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
