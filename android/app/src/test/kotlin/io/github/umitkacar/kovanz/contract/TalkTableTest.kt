package io.github.umitkacar.kovanz.contract

import io.github.umitkacar.kovanz.contract.TalkTable.Side.CENTER
import io.github.umitkacar.kovanz.contract.TalkTable.Side.END
import io.github.umitkacar.kovanz.contract.TalkTable.Side.START
import io.github.umitkacar.kovanz.contract.TalkText.Block.Code
import io.github.umitkacar.kovanz.contract.TalkText.Block.Paragraph
import io.github.umitkacar.kovanz.talk.columnWidths
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TalkTableTest {
    private fun table(vararg lines: String) = TalkTable.of(lines.toList(), isTheEnd = false)
    /** The cells of one row below a head of so many columns, or null when it is no table. */
    private fun cells(columns: Int, line: String) = table("|h".repeat(columns) + "|", "|-".repeat(columns) + "|", line)?.rows?.single()

    @Test fun whatAnAgentWrites() {
        assertEquals(TalkTable(listOf("name", "n", "state", "x"), listOf(START, END, CENTER, START), listOf(listOf("**a**", "1", "", "é"))),
            table("| name | n | state | x |", "|:-----|--:|:-:|---|", "| **a** | 1 |  | é |"))
        assertEquals("without a bar at the end", listOf("a", "b"), table("| h | i", "|---|---", "| a | b")?.rows?.single())
        assertEquals("a head alone", emptyList<Any>(), table("| h | i |", "|---|---|")?.rows)
    }

    @Test fun aBarCanBeALetter() {
        assertEquals(listOf("a | b", "c"), cells(2, "| a \\| b | c |"))
        assertEquals(listOf("`x | y`", "c"), cells(2, "| `x | y` | c |"))
        assertEquals("in code too", listOf("`x | y`", "c"), cells(2, "| `x \\| y` | c |"))
        assertEquals(listOf("``x ` | y``", "c"), cells(2, "| ``x ` | y`` | c |"))
        assertEquals("a mark that nothing closes is a sign", listOf("5` high", "c"), cells(2, "| 5` high | c |"))
        assertEquals("a backslash that stands for itself", listOf("a \\\\", "c"), cells(2, "| a \\\\| c |"))
        assertEquals(listOf("a", "c \\"), cells(2, "| a | c \\"))
    }

    @Test fun whatIsNotCertainIsNone() {
        assertNull("no line of dashes", table("| a | b |", "| c | d |"))
        assertNull("too few", cells(3, "| a | b |"))
        assertNull("too many", cells(1, "| a | b |"))
        assertNull(table("| a | b |", "|---|", "| c | d |"))
        assertNull(table("| a | b |", "|---| :: |"))
        assertNull(table("|", "|"))
        assertNull(table("| a | b |"))
        assertNull("a frame around one word could be a button", table("| Allow |", "|---|"))
        assertNull(table("| Allow |", "|---|", "| Deny |"))
        fun of(columns: Int, rows: Int) = TalkTable.of(listOf("|a".repeat(columns) + "|", "|-".repeat(columns) + "|") + List(rows) { "|b".repeat(columns) + "|" }, isTheEnd = false)
        assertNotNull("300 cells, the head counted", of(12, 24))
        assertNull(of(12, 25))
        assertNull(of(13, 1))
        assertNotNull(of(2, 149))
        assertNull(of(2, 150))
        assertNull("a file of a megabyte", table("| a | b |", "|---|---|", "| ${"b".repeat(65_536)} | c |"))
    }

    /** For the ear each address of a row is an action beside "Copy", and Compose ends the app at 32 of them on one element. */
    @Test fun aRowHasNoMoreAddressesThanAnEarCanTake() {
        fun addresses(count: Int) = (1..count).joinToString(" ") { "https://example.org/$it" }
        fun of(vararg cells: String) = table("| a | b |", "|---|---|", "| " + cells.joinToString(" | ") + " |")
        assertNotNull(of(addresses(30), "c"))
        assertNull(of(addresses(31), "c"))
        assertNull("all cells of the row count together", of(addresses(20), addresses(31).substringAfter("/20 ")))
        assertNotNull("the same one is one action", of(addresses(30), addresses(30)))
        assertNull("as they stand on the glass, without the marks", of(addresses(31).replace("http", "ht**tp**"), "c"))
        assertNull("the first row too", table("| ${addresses(31)} | b |", "|---|---|", "| c | d |"))
        assertNotNull("each row for itself", table("| a | b |", "|---|---|", "| ${addresses(30)} | c |", "| ${addresses(60).substringAfter("/30 ")} | d |"))
    }

    /** The bound is far more than they need, for a computer that has much to do. */
    @Test(timeout = 6_000) fun marksThatNothingClosesTakeNoLongTime() {
        val cell = "\\``x".repeat(16_000)
        repeat(8) { assertEquals(cell, table("| a | b |", "|---|---|", "| $cell | c |")!!.rows.single().first()) }
    }

    /** A long answer or a file that she gives can hold many tables, and all are laid out at once. */
    @Test fun allTablesOfATextHaveOneMeasure() {
        fun table(rows: Int) = "| a | b |\n|---|---|\n" + "| c | d |\n".repeat(rows) + "\n"
        fun drawn(text: String) = TalkText.blocks(text).map { (it as Code).table != null }
        assertEquals("100 cells each", listOf(true, true, true), drawn(table(49).repeat(3)))
        assertEquals("the fourth stays the code that it was, and a small one behind it too", listOf(true, true, true, false, false), drawn(table(49).repeat(3) + table(49) + table(1)))
        assertEquals("one that is too large takes nothing from the others", listOf(false, true), drawn(table(200) + table(49)))
    }

    /** The computer cuts a very long answer wherever it is, and one that is still being written ends in the middle too. */
    @Test fun aTableThatGrowsStaysATable() {
        val text = "| a | b | c |\n|---|---|---|\n| one | `two` | three |\n| four | five | six |"
        val begin = text.indexOf("| one")
        for (end in begin until text.length) {
            val now = text.take(end)
            // A row that has ended too early cannot be told from one that is wrong.
            if (now.last() == '|' && now.substringAfterLast('\n').count { it == '|' } in 1..3 || now.endsWith("| ")) continue
            assertNotNull(now, (TalkText.blocks(now).single() as Code).table)
        }
        assertEquals(listOf("four", "fi", ""), (TalkText.blocks(text.substringBefore("ve |")).single() as Code).table!!.rows.last())
        assertNull("only the last line can be cut", (TalkText.blocks(text.substringBefore("ve |") + "\n\nMore.").first() as Code).table)
        assertNull("nor one that ends", (TalkText.blocks("| a | b |\n|---|---|\n| c |").single() as Code).table)
        assertNull("nor one of a table that closes no line", (TalkText.blocks("| a | b\n|---|---\n| c").single() as Code).table)
    }

    @Test fun theBlockIsTheSameCodeAsBefore() {
        val text = "| a | b |\n|---|---|\n| c | d |"
        assertEquals(listOf(Paragraph("So:"), Code(null, text), Paragraph("Done.")), TalkText.blocks("So:\n$text\nDone.").map { if (it is Code) it.copy(table = null) else it })
        assertNull("code between marks stays code", (TalkText.blocks("```\n$text\n```").single() as Code).table)
    }

    /** Whatever the cells hold: a table is drawn with every letter of its source, or not at all. */
    @Test fun noLetterIsLost() {
        val random = Random(7)
        val pieces = listOf("a", "Ğ", "1", " ", "|", "\\", "`", "``", "*", "_", "\\|", "[x](https://a.example/b)", "https://a.example/c_d", "é", "😀", "<br>")
        var tables = 0
        repeat(20_000) {
            val columns = random.nextInt(2, 4)
            fun line() = "|" + List(columns) { List(random.nextInt(0, 5)) { pieces.random(random) }.joinToString("") }.joinToString("|") + "|"
            val lines = listOf(line(), "|" + "-|".repeat(columns), line())
            val table = TalkTable.of(lines, isTheEnd = false) ?: return@repeat
            tables++
            fun letters(text: String) = text.filter { it.isLetterOrDigit() || it.isSurrogate() }
            for ((source, cells) in listOf(lines[0] to table.heads, lines[2] to table.rows.single())) {
                assertEquals(columns, cells.size)
                assertEquals(source, letters(source), letters(cells.joinToString("")))
                // Between two cells stands a bar, and no other one is taken away.
                assertTrue(source, source.count { it == '|' } - cells.sumOf { cell -> cell.count { it == '|' } } in columns..columns + 1)
                for (cell in cells) assertTrue(cell, letters(TalkText.inline(cell).joinToString("") { it.text }).length >= letters(cell).length)
            }
        }
        assertTrue("$tables tables", tables > 5_000)
    }

    @Test fun eachColumnGetsWhatItNeeds() {
        assertEquals("all fit", listOf(50, 30), columnWidths(listOf(50, 30), 100, 60))
        assertEquals("the rest goes to the long one", listOf(20, 80), columnWidths(listOf(20, 500), 100, 60))
        assertEquals("and no more than it needs", listOf(10, 70), columnWidths(listOf(10, 70), 100, 60))
        assertEquals("wider than the page", listOf(60, 60, 5), columnWidths(listOf(500, 500, 5), 100, 60))
        assertEquals(listOf(32, 34, 34), columnWidths(listOf(32, 90, 80), 100, 30).let { listOf(it[0], it[1], it[2]) }.also { assertEquals(100, it.sum()) })
    }
}
