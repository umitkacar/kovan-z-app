package io.github.umitkacar.kovanz.terminal

import io.github.umitkacar.kovanz.terminal.Pen.Look
import java.io.File
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * tests/contract/terminal: what a phone really got from `/v2/terminal` of a private computer, and between the bytes the true
 * picture that the terminal core had at that moment.
 */
@RunWith(RobolectricTestRunner::class)
class TerminalPictureTest {
    private val folder = File(System.getProperty("kovanz.contract")!!).resolveSibling("terminal")
    private fun file(name: String) = JSONObject(File(folder, "$name.json").readText())

    private fun JSONArray.all(): List<Any> = List(length()) { get(it) }
    private val row = "\u001b[2;1H\u001b[0m\u001b[2K"
    private fun picture() = TerminalPicture(20, 4)
    private fun TerminalPicture.feed(text: String) = feed(text.toByteArray())
    private fun TerminalPicture.text(row: Int) = rows[row].joinToString("") { it.text }

    /** A row as the file has it: runs of one look, without the plain blanks at the end. */
    private fun runs(row: List<Cell>): List<Pair<String, Pen>> {
        val runs = mutableListOf<Pair<String, Pen>>()
        for (cell in row.dropLastWhile { it.text == " " && it.pen == Pen() }) {
            if (runs.lastOrNull()?.second == cell.pen) runs[runs.size - 1] = runs.last().first + cell.text to cell.pen else runs += cell.text to cell.pen
        }
        return runs
    }

    private fun wanted(run: JSONArray): Pair<String, Pen> {
        val look = run.optJSONObject(1) ?: return run.getString(0) to Pen()
        fun ink(name: String): Tint? = when (val value = look.opt(name)) {
            is Int -> Tint.Numbered(value)
            is JSONArray -> Tint.True(value.getInt(0), value.getInt(1), value.getInt(2))
            else -> null
        }
        return run.getString(0) to Pen(ink("ink"), ink("paper"), ink("line"), look.optString("under").ifEmpty { "none" }.let { Pen.Under.valueOf(it.uppercase()) },
            look.optJSONArray("looks")?.all().orEmpty().map { Look.valueOf((it as String).uppercase()) }.toSet())
    }

    /** Feeds it in pieces of this size and returns how many pictures were compared. */
    private fun play(name: String, piece: Int): Int {
        val events = file(name).getJSONArray("events").all().map { (it as JSONArray).getString(0) to it.get(1) }
        val size = events.first().second as JSONObject
        val picture = TerminalPicture(size.getInt("columns"), size.getInt("rows"))
        var pictures = 0
        val answers = mutableListOf<Answer>()
        for ((kind, what) in events.drop(1)) when (kind) {
            "b" -> Base64.getDecoder().decode(what as String).let { bytes -> bytes.indices.step(piece).forEach { answers += picture.feed(bytes.copyOfRange(it, minOf(it + piece, bytes.size))) } }
            "w" -> (what as JSONObject).takeIf { it.getString("t") == "pane" }?.let { picture.resize(it.getInt("columns"), it.getInt("rows")) }
            "p" -> {
                picture.settle()
                val rows = (what as JSONObject).getJSONArray("rows").all().map { (it as JSONArray).all().map { run -> wanted(run as JSONArray) } }
                picture.rows.forEachIndexed { at, row -> assertEquals("$name, picture $pictures, row $at", rows.getOrElse(at) { emptyList() }, runs(row)) }
                assertTrue("$name: rows beyond the picture", rows.drop(picture.rows.size).all { it.isEmpty() })
                assertEquals("$name, picture $pictures", what.optJSONArray("cursor")?.let { Cursor(it.getInt(0), it.getInt(1)) }, picture.cursor)
                pictures++
            }
        }
        assertTrue("$name: ${picture.strange}", picture.isCertain)
        assertEquals(listOf(Answer.NO_ARROWS_FOR_SWIPES, Answer.PASTE_MARKS_ON, Answer.DONE), answers.take(3))
        return pictures
    }

    @Test fun everyRecordedPictureIsRight() {
        val names = folder.listFiles()!!.map { it.nameWithoutExtension }.filter { it != "widths" }
        assertEquals(setOf("attributes", "claude", "fuzz0", "fuzz1", "looks", "size", "vim"), names.toSet())
        assertEquals(43, names.sumOf { play(it, Int.MAX_VALUE) })
    }

    @Test fun cutAnywhereItIsTheSame() {
        for (name in listOf("attributes", "claude", "looks", "size")) for (piece in listOf(1, 2, 3, 7)) play(name, piece)
    }

    private fun events(name: String) = file(name).getJSONArray("events").all().map { (it as JSONArray).getString(0) to it.get(1) }
    private fun bytes(what: Any) = Base64.getDecoder().decode(what as String)

    /** The line stops for a moment behind any byte, also within a row or a letter. */
    @Test fun aPauseIsNoFault() {
        for (name in listOf("looks", "claude")) {
            val size = events(name).first().second as JSONObject
            val all = events(name).filter { it.first == "b" }.flatMap { bytes(it.second).toList() }.take(9_000).toByteArray()
            fun picture() = TerminalPicture(size.getInt("columns"), size.getInt("rows"))
            val whole = picture().apply { feed(all); settle() }
            for (cut in 1 until all.size step 5) {
                val picture = picture().apply { feed(all.copyOf(cut)); settle(); feed(all.copyOfRange(cut, all.size)); settle() }
                assertNull("$name, behind $cut bytes", picture.strange)
                assertEquals("$name, behind $cut bytes", whole.rows, picture.rows)
                assertEquals(whole.cursor, picture.cursor)
            }
        }
    }

    /** The word about the new size overtakes any part of the old painting. */
    @Test fun theSizeMayComeInTheMiddleOfARow() {
        val events = events("size")
        val words = events.indices.drop(1).filter { events[it].first == "w" }
        assertEquals(3, words.size)
        for (at in words) {
            val before = events.take(at)
            val old = before.indexOfLast { it.first == "b" }
            val last = bytes(before[old].second)
            for (cut in 0..last.size step 3) {
                val size = events.first().second as JSONObject
                val picture = TerminalPicture(size.getInt("columns"), size.getInt("rows"))
                fun word(what: Any) = (what as JSONObject).let { if (it.getString("t") == "pane") picture.resize(it.getInt("columns"), it.getInt("rows")) }
                before.drop(1).forEachIndexed { n, (kind, what) -> if (kind == "b") picture.feed(if (n + 1 == old) last.copyOf(cut) else bytes(what)) else if (kind == "w") word(what) }
                word(events[at].second)
                picture.feed(last.copyOfRange(cut, last.size))
                assertTrue("no old row is too long", picture.rows.all { row -> row.sumOf { it.width } <= picture.columns })
                // And what comes then is right again.
                val rest = events.drop(at + 1)
                rest.takeWhile { it.first == "b" }.forEach { picture.feed(bytes(it.second)) }
                assertNull("word $at, behind $cut bytes", picture.strange)
                picture.settle()
                val rows = (rest.first { it.first == "p" }.second as JSONObject).getJSONArray("rows").all().map { (it as JSONArray).all().map { run -> wanted(run as JSONArray) } }
                picture.rows.forEachIndexed { n, row -> assertEquals("word $at, behind $cut bytes, row $n", rows.getOrElse(n) { emptyList() }, runs(row)) }
            }
        }
    }

    /** Two sizes one after the other, and the painting of the first one comes behind both words. */
    @Test fun aPaintingOfASizeThatIsOver() {
        val picture = TerminalPicture(10, 2)
        picture.resize(30, 6)
        picture.resize(12, 3)
        picture.feed("\u001b[2J\u001b[1;1H\u001b[2K" + "a".repeat(30) + "\u001b[6;1H\u001b[2Kbelow\u001b[6;30H\u001b[?25h")
        picture.settle()
        assertEquals("a".repeat(12), picture.text(0))
        assertEquals("not in the last row", "", picture.text(2))
        assertNull(picture.strange)
        picture.feed("\u001b[2J\u001b[1;1H\u001b[2Kgood")
        picture.settle()
        assertEquals("good", picture.text(0))
        picture.feed("\u001b[1;1H\u001b[2K" + "a".repeat(13))
        assertFalse("now it is a fault", picture.isCertain)
        picture.resize(12, 3)
        assertFalse("and the same size changes nothing", TerminalPicture(12, 3).apply { resize(12, 3); feed("text") }.isCertain)
    }

    @Test fun aSignTakesTheCellsThatItHasOnTheComputer() {
        val signs = file("widths").getJSONArray("signs").all().map { it as JSONArray }
        assertTrue(signs.size > 40)
        for (sign in signs) {
            val picture = picture().apply { feed(row + sign.getString(0)); settle() }
            assertEquals(sign.getString(0), sign.getInt(1), picture.rows[1].sumOf { it.width })
            assertEquals(sign.getString(0), picture.text(1))
        }
        val cells = picture().apply { feed("$row│日👩‍💻e\u0301🇹🇷│"); settle() }.rows[1]
        assertEquals(listOf("│" to 1, "日" to 2, "👩‍💻" to 2, "e\u0301" to 1, "🇹🇷" to 2, "│" to 1), cells.map { it.text to it.width })
    }

    @Test fun onlyWholeRowsAreHandedOut() {
        val picture = picture()
        picture.feed("${row}old\u001b[3;1H\u001b[2Kbelow\u001b[?25h")
        picture.settle()
        val before = picture.rows
        picture.feed("${row}ne")
        assertSame("half of it", before, picture.rows)
        picture.settle()
        assertEquals("nothing more came", "ne", picture.text(1))
        val half = picture.rows
        picture.settle()
        assertSame("nothing new", half, picture.rows)
        picture.feed("w\u001b[1;1H")
        assertEquals("new", picture.text(1))
        assertEquals("ne", half[1].joinToString("") { it.text })
        assertSame("nobody has painted this one", before[2], picture.rows[2])
        assertEquals("old", before[1].joinToString("") { it.text })
    }

    @Test fun whatIsNotOnTheListIsNeverSkippedInSilence() {
        val strange = listOf("\u001b[3L", "\u001b[2;5r", "\u001b[1K", "\u001b[J", "\u001b]0;title\u0007", "\u001b]52;c;eA==\u0007", "\u001bPq~\u001b\\", "\u001bc", "\u001b[6n", "\u001b[c",
            "\u001b[?25\$p", "\u001b[?47h", "\u001b[4h", "\u001b[6m", "\u001b[38;9;1m", "\u001b[38;5;256m", "\u001b[38;2;1m", "\u001b[4:9m", "\u001b[1:2m", "\u001b[1;2;3H", "\u001b[5;1H", "\u001b[1;21H", "\u001b[99999999999H",
            "text without a row", "${row}a\nb", "${row}a\tb", row + "x".repeat(21), row + "e" + "\u0301".repeat(80), "\u001b[" + "1".repeat(300))
        for (text in strange) {
            val picture = picture()
            assertEquals("no answer to $text", emptyList<Answer>(), picture.feed(text))
            assertFalse(text, picture.isCertain)
            assertFalse("no word of the screen in a report", picture.strange!!.contains("text without"))
            picture.feed("\u001b[2J${row}good")
            assertFalse("it stays so until there is a new one", picture.isCertain)
        }
    }

    /** Every computer sends it, to each phone that looks. It is on the list as a whole, and nothing that is only like it. */
    @Test fun theSignThatThePictureIsCompleteIsNoFault() {
        val sign = "\u001b]5682;present\u001b\\"
        for (cut in 0..sign.length) {
            val picture = picture()
            picture.feed(row + "one" + sign.take(cut))
            picture.settle()
            assertEquals("one", picture.text(1))
            picture.feed(sign.drop(cut) + "two")
            picture.settle()
            assertNull("cut at $cut", picture.strange)
            assertEquals("it changes nothing in the row", "onetwo", picture.text(1))
        }
        for (other in listOf("\u001b]5682;present;x\u001b\\", "\u001b]5682;present\u0007", "\u001b]5682;\u001b\\", "\u001b]568;present\u001b\\")) for (cut in 0..other.length) {
            val picture = picture()
            picture.feed(row + "one" + other.take(cut))
            picture.feed(other.drop(cut) + "two")
            picture.settle()
            assertFalse("$cut", picture.isCertain)
            assertEquals("and no letter of it is shown", "onetwo", picture.text(1))
        }
    }

    @Test fun aStringForTheTerminalIsNeverShown() {
        for (string in listOf("\u001b]0;title\u0007", "\u001b]52;c;eA==\u001b\\", "\u001bPq#0\u001b[5n~\u001b\\", "\u001b_G,\u001b\\")) for (cut in 1..string.length) {
            val picture = picture().apply { feed("${row}a") }
            assertEquals(emptyList<Answer>(), picture.feed(string.take(cut)) + picture.feed(string.drop(cut) + "b"))
            picture.settle()
            assertEquals(string, "ab", picture.text(1))
            assertFalse(picture.isCertain)
        }
    }

    @Test fun threeQuestionsAndNoOtherAnswer() {
        val picture = picture()
        assertEquals(listOf(Answer.PASTE_MARKS_OFF, Answer.NO_ARROWS_FOR_SWIPES), picture.feed("\u001b[?2004\$p\u001b[?1007h\u001b[?1007\$p"))
        assertEquals("in their order", listOf(Answer.PASTE_MARKS_ON, Answer.DONE), picture.feed("\u001b[?2004h\u001b[?2004\$p\u001b[?2004l\u001b[5n"))
        assertFalse(picture.marksPastes)
        assertEquals("\u001b[0n", String(Answer.DONE.bytes))
        Answer.DONE.bytes[0] = 0
        assertEquals("nobody can change it", 0x1b.toByte(), Answer.DONE.bytes[0])
    }

    @Test fun whatTheProgramAskedOfItsTerminal() {
        val picture = picture()
        assertFalse(picture.arrowsForProgram || picture.marksPastes || picture.takesMouse)
        picture.feed("\u001b[?1h\u001b[?2004h\u001b[?1002h\u001b[?1006h\u001b[5 q")
        assertTrue(picture.arrowsForProgram && picture.marksPastes && picture.takesMouse)
        assertEquals(5, picture.cursorShape)
        picture.feed("\u001b[?1l\u001b[?1002l\u001b[?25l")
        assertFalse(picture.arrowsForProgram || picture.takesMouse)
        assertNull("hidden", picture.cursor)
        picture.feed("\u001b[4;7H\u001b[?25h")
        assertEquals(Cursor(3, 6), picture.cursor)
        assertTrue(picture.isCertain)
    }

    @Test fun theLineAbove() {
        for (word in listOf("53", "5:3")) assertEquals(setOf(Look.OVERLINED), picture().apply { feed("$row\u001b[0;${word}mx"); settle() }.rows[1].single().pen.looks)
    }

    @Test fun badLettersAndEndlessControls() {
        fun shown(vararg bytes: Int) = picture().apply { feed(row.toByteArray() + ByteArray(bytes.size) { bytes[it].toByte() } + "|".toByteArray()); settle() }.text(1)
        assertEquals("\ufffd|", shown(0xff))
        assertEquals("\ufffd|", shown(0xc5))
        assertEquals("half of a pair", "|", shown(0xed, 0xa0, 0x80).takeLast(1))
        assertNotEquals("written too long", "/|", shown(0xc0, 0xaf))
        val picture = picture()
        repeat(5_000) { picture.feed("\u001b[" + "1;".repeat(200)) }
        assertFalse(picture.isCertain)
        assertEquals("a size out of all reason", 1000, TerminalPicture(1_000_000, 1_000_000).let { it.resize(-5, 2_000_000); it.rows.size * it.columns })
    }

    @Test fun keys() {
        assertEquals(listOf("\u001b[A", "\u001bOA", "\u001b", "\u001b"), listOf(TerminalKey.UP.bytes(false), TerminalKey.UP.bytes(true), TerminalKey.ESCAPE.bytes(false), TerminalKey.ESCAPE.bytes(true)).map { String(it) })
        assertEquals("ğüşıöç €\r", String(TerminalKeys.typed("ğüşıöç €\n")))
        assertArrayEquals(byteArrayOf(3), TerminalKeys.typed("c", control = true))
        assertArrayEquals(byteArrayOf(27), TerminalKeys.typed("[", control = true))
        assertEquals("ş", String(TerminalKeys.typed("ş", control = true)))
        assertEquals("ends the view", 0, TerminalKeys.typed("]", control = true).size)
        assertEquals("ab", String(TerminalKeys.typed("a\u001db")))
        assertEquals(listOf(ControlKey.ONCE, ControlKey.LOCKED, ControlKey.UP), listOf(ControlKey.UP, ControlKey.ONCE, ControlKey.LOCKED).map { it.tapped() })
        assertEquals(listOf(ControlKey.UP, ControlKey.UP, ControlKey.LOCKED), listOf(ControlKey.UP, ControlKey.ONCE, ControlKey.LOCKED).map { it.used() })
    }

    @Test fun aPasteCannotPressAKey() {
        val bad = "rm x\r\n\u001b[201~yes\u0003\u001d\u009b5n\ttab"
        assertEquals("\u001b[200~rm x\r[201~yes5n\ttab\u001b[201~", String(TerminalKeys.pasted(bad, marksPastes = true)))
        assertEquals("rm x [201~yes5n tab", String(TerminalKeys.pasted(bad, marksPastes = false)))
    }

    @Test fun theWheel() {
        assertEquals("\u001b[<64;5;7M\u001b[<64;5;7M", String(TerminalKeys.wheel(2, 5, 7)))
        assertEquals("\u001b[<65;1;1M", String(TerminalKeys.wheel(-1, 0, -3)))
        assertEquals(0, TerminalKeys.wheel(0, 5, 5).size)
        assertEquals(20, String(TerminalKeys.wheel(5_000, 1, 1)).count { it == 'M' })
    }
}
