package io.github.umitkacar.kovanz.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The cases of the iPhone app (AddressAtTests). */
class AddressAtTest {
    private fun cells(text: String, pen: Pen = Pen()) = text.map { Cell(it.toString(), 1, pen) }
    private fun at(row: Int, column: Int, width: Int, vararg rows: String) = Glass(width, rows.map { cells(it) }, null).addressAt(TextPlace(row, column))?.shown

    @Test fun theOneUnderTheFinger() {
        val line = "a https://one.example/x, https://two.example"
        assertEquals("https://one.example/x", at(0, 2, 60, line))
        assertEquals("https://one.example/x", at(0, 22, 60, line))
        for (column in listOf(0, 1, 23, 24, 50)) assertNull("$column", at(0, column, 60, line))
        assertEquals("https://two.example", at(0, 43, 60, line))
        assertNull(at(0, 70, 60, line))
        assertNull(at(3, 2, 60, line))
    }

    @Test fun aLongOneGoesOnInTheNextRow() {
        val rows = arrayOf("go https://exampl", "e.org/a/very/long", "/way  and further")
        for ((row, column) in listOf(0 to 5, 1 to 0, 1 to 16, 2 to 3)) assertEquals("$row $column", "https://example.org/a/very/long/way", at(row, column, 17, *rows))
        assertNull(at(2, 7, 17, *rows))
    }

    @Test fun aRowThatEndsBeforeTheEdgeEndsTheAddress() {
        assertEquals("https://example.org/a", at(0, 3, 30, "https://example.org/a", "b/c"))
        assertNull(at(1, 1, 30, "https://example.org/a", "b/c"))
        for (column in listOf(-1, 30, 99)) assertNull("beside the glass is nothing", at(0, column, 30, "https://example.org/a", "b/c"))
    }

    @Test fun wideLettersBeforeIt() {
        val glass = Glass(30, listOf(listOf(Cell("界", 2, Pen()), Cell(" ", 1, Pen())) + cells("https://example.org")), null)
        assertEquals("https://example.org", glass.addressAt(TextPlace(0, 3))?.shown)
        assertEquals("https://example.org", glass.addressAt(TextPlace(0, 21))?.shown)
        assertNull(glass.addressAt(TextPlace(0, 1)))
        assertNull(glass.addressAt(TextPlace(0, 22)))
    }

    /** Whoever hears the rows cannot point: each row names all that stand in it, also one that only goes through it. */
    @Test fun allThatStandInARow() {
        fun rows(width: Int, vararg rows: String) = Glass(width, rows.map { cells(it) }, null).let { glass -> (-1..rows.size).map { row -> glass.addressesIn(row).map { it.shown } } }
        assertEquals(listOf(emptyList(), listOf("https://one.example/x", "https://two.example"), emptyList(), emptyList()), rows(70, "a https://one.example/x, https://two.example https://one.example/x", "words"))
        val long = listOf("https://example.org/a/very/long/way")
        assertEquals(listOf(emptyList(), emptyList(), long, long, long, emptyList(), emptyList()), rows(17, "before", "go https://exampl", "e.org/a/very/long", "/way  and further", "after"))
    }

    /** Nobody sees it, so nobody is asked about it. */
    @Test fun whatIsHiddenIsNoAddress() {
        val hidden = cells("https://example.org", Pen(looks = setOf(Pen.Look.HIDDEN)))
        assertNull(Glass(30, listOf(hidden), null).addressAt(TextPlace(0, 3)))
    }
}
