package io.github.umitkacar.kovanz.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The rules of the iPhone app's LayoutTests, with their numbers. */
@RunWith(RobolectricTestRunner::class)
class TerminalLayoutTest {
    private fun layout(columns: Int, rows: Int) = TerminalLayout(Dots(7f, 14f), Dots(393f, 560f), columns, rows)
    private fun cells(text: String) = text.map { Cell(it.toString(), 1, Pen()) }

    @Test fun theBeginningOfTheLinesStaysWhileTheCursorFits() = assertEquals(Dots.ZERO, layout(200, 50).showing(Cursor(5, 10), Dots(300f, 0f)))

    @Test fun theCursorCanAlwaysBeSeen() {
        val wide = layout(200, 50)
        for (column in 0 until 200 step 7) for (row in 0 until 50 step 3) for (start in listOf(Dots.ZERO, Dots(1007f, 140f), Dots(400f, 70f))) {
            val at = wide.showing(Cursor(row, column), start)
            assertTrue("$column,$row", column * 7f >= at.x && column * 7f + 7 <= at.x + 393 && row * 14f >= at.y && row * 14f + 14 <= at.y + 560)
            assertTrue("$column,$row", at.x >= 0 && at.y >= 0 && at.x + 393 <= wide.content.x && at.y + 560 <= wide.content.y)
        }
    }

    @Test fun aPlaceInSightIsNotMoved() = Dots(500f, 100f).let { assertEquals(it, layout(200, 50).showing(Cursor(40, 100), it)) }

    @Test fun aSmallPictureStaysInItsCorner() {
        assertEquals(Dots.ZERO, layout(20, 5).within(Dots(50f, 50f)))
        assertEquals(TextPlace(4, 19), layout(20, 5).place(Dots(390f, 500f), Dots.ZERO))
    }

    @Test fun theWheelTakesOnlyWhatTheGlassLeft() {
        val wheel = Wheel()
        assertEquals("the glass went along", 0, wheel.move(0f, 10f))
        assertEquals(0, wheel.move(29f, 10f))
        assertEquals("three lines are one step", 1, wheel.move(1f, 10f))
        assertEquals(-2, wheel.move(-75f, 10f))
        assertEquals("the rest is kept", -1, wheel.move(-15f, 10f))
        assertEquals(20, wheel.move(100_000f, 10f))
        assertEquals(0, wheel.move(100f, 0f))
    }

    @Test fun aPathIsOneWordAndTheEndOfASentenceIsNot() {
        fun word(text: String, at: Int) = text.substring(Marked.word(cells(text), at))
        assertEquals("~/work/app/Main.swift:42", word("see ~/work/app/Main.swift:42 now", 9))
        assertEquals("bağlanıyor", word("Yeniden bağlanıyor.", 10))
        assertEquals("origin/main", word("(origin/main)", 3))
        assertEquals("no word: only that place", " ", word("a  b", 1))
        assertEquals("both halves of a wide letter", 0..3, Marked.word(listOf(Cell("日", 2, Pen()), Cell("本", 2, Pen()), Cell(" ", 1, Pen())), 1))
        assertEquals(7..7, Marked.word(cells("a"), 7))
    }

    @Test fun anEndThatPassesTheOtherTakesItsPart() {
        val begun = Marked.of(TextPlace(3, 10), TextPlace(3, 14))
        val (down, one) = begun.moved(Marked.End.LAST, TextPlace(5, 2))
        assertEquals(Marked.End.LAST, one)
        val (up, other) = down.moved(one, TextPlace(1, 9))
        assertEquals(Marked.End.FIRST, other)
        assertEquals(TextPlace(1, 9) to TextPlace(3, 10), up.first to up.last)
        assertEquals("one letter is left", Marked.End.LAST, up.moved(Marked.End.FIRST, TextPlace(3, 10)).second)
    }

    @Test fun whatIsCopiedIsWhatWasSeen() {
        val rows = listOf(cells("one two   "), cells("three"), listOf(Cell("日", 2, Pen()), Cell("x", 1, Pen(looks = setOf(Pen.Look.HIDDEN))), Cell("a\u200b", 1, Pen())))
        assertEquals("two\nthree\n日", Marked.of(TextPlace(0, 4), TextPlace(2, 0)).text(rows))
        assertEquals("a hidden letter and one that cannot be seen are blanks", "日 a", Marked.of(TextPlace(2, 1), TextPlace(2, 3)).text(rows))
    }

    @Test fun theGlassFollowsTheCursorUntilAFingerMovesIt() {
        val state = GlassState()
        val wide = layout(200, 50)
        state.lay(wide, Cursor(49, 0))
        assertEquals("the last line with nothing below it", 140f, state.offset.y)
        state.beginDrag()
        assertEquals("the glass went along", 0, state.drag(Dots(0f, 100f)))
        state.lay(wide, Cursor(49, 0))
        assertEquals("held", 40f, state.offset.y)
        assertEquals("what is left of the way looks back", 1, state.drag(Dots(0f, 40f + 42f)))
        state.follow(Cursor(49, 0))
        assertEquals(140f, state.offset.y)
    }

    @Test fun aFingerThatMarksTurnsNoWheel() {
        val state = GlassState().apply { lay(layout(56, 40), Cursor(0, 0)) }
        val glass = Glass(56, listOf(cells("some words")) + List(39) { emptyList<Cell>() }, null)
        state.mark(Dots(40f, 5f), glass)
        assertEquals("words", state.marked?.text(glass.rows))
        state.beginDrag()
        assertEquals(0, state.drag(Dots(0f, 500f)))
        state.lay(layout(80, 40), null)
        assertEquals("the letters stand elsewhere now", null, state.marked)
    }

    @Test fun theColoursAreThoseOfTheIPhoneApp() {
        fun colour(n: Int) = Integer.toHexString(TerminalColours.argb(Tint.Numbered(n)))
        assertEquals(listOf("ff000000", "ffc23621", "ffe9ebeb", "ff000000", "ff00005f", "ffffffff", "ff080808", "ffeeeeee"), listOf(0, 1, 15, 16, 17, 231, 232, 255).map(::colour))
        assertEquals("ff0a141e", Integer.toHexString(TerminalColours.argb(Tint.True(10, 20, 30))))
    }
}
