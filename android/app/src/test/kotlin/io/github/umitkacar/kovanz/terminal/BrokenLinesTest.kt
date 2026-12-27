package io.github.umitkacar.kovanz.terminal

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Rows of a window of ten columns, and what the computer reads back of them: as tmux 3.8a gave both. */
@RunWith(RobolectricTestRunner::class)
class BrokenLinesTest {
    private fun cells(row: String) = row.map { Cell(it.toString(), if (it == '日') 2 else 1, Pen()) }
    private fun glass(vararg rows: String) = Glass(10, rows.map(::cells), cursor = null)
    /** All of it marked and copied, when the computer reads back [lines]. */
    private fun Glass.copied(vararg lines: String): String {
        val last = rows.lastIndex
        return Marked.of(TextPlace(0, 0), TextPlace(last, columns - 1)).text(rows, goOn(mayGoOn(0..<last), lines.toList()))
    }

    @Test fun aLineThatTheEdgeHasBrokenIsOneAgain() {
        assertEquals("inside a word", "git commit --amend", glass("git commit", " --amend").copied("git commit --amend"))
        assertEquals("rm -r abcdefgh", glass("rm -r abcd", "efgh").copied("rm -r abcdefgh"))
        assertEquals("over three rows, with a line on both sides", "ls\nabcdefghijklmnopqrstuvw\nxy", glass("ls", "abcdefghij", "klmnopqrst", "uvw", "xy").copied("ls", "abcdefghijklmnopqrstuvw", "xy"))
        assertEquals("the blank at the edge belongs to it", "cp one.md two.md", glass("cp one.md ", "two.md").copied("cp one.md two.md"))
        assertEquals("a wide letter had no room there", "abcdefghi日x", glass("abcdefghi ", "日x").copied("abcdefghi日x"))
    }

    /** Or two commands would be one. */
    @Test fun twoLinesStayTwo() {
        val two = glass("rm -r abcd", "ls")
        assertEquals("a line of just this width", "rm -r abcd\nls", two.copied("rm -r abcd", "ls"))
        assertEquals("both stand there", "rm -r abcd\nls", two.copied("rm -r abcdls", "rm -r abcd", "ls"))
        assertEquals("no word of them", "rm -r abcd\nls", two.copied())
        assertEquals("the picture has moved on", "rm -r abcd\nls", two.copied("something else"))
        assertEquals("a part of another line", "rm -r abcd\nls", two.copied("# rm -r abcdls"))
        assertEquals("a longer one", "rm -r abcd\nls", two.copied("rm -r abcdls -l"))
    }

    /** Above the first row and below the last nobody sees whether the line goes on. */
    @Test fun aLineCanBeginAboveTheGlassAndEndBelowIt() {
        assertEquals("klmnopqrstuvwxyzabcd", glass("klmnopqrst", "uvwxyzabcd").copied("abcdefghijklmnopqrstuvwxyzabcdefgh"))
    }

    @Test fun onlyWhatReachesTheEdgeIsAskedFor() {
        val glass = glass("abcdefghij", "k", "", "abcdefghi ", "k", "abcdefghi ", " k", "abcdefgh  ", "k", "abcdefghij", "", "x")
        assertEquals(listOf(0, 3), glass.mayGoOn(0..10))
        assertEquals("the others are not marked", emptyList<Int>(), glass.mayGoOn(1..2))
    }

    /** What was not marked does not come along. */
    @Test fun onlyTheBreakGoes() {
        val glass = glass("cat abcdef", "ghij klm")
        assertEquals("abcdefghij", Marked.of(TextPlace(0, 4), TextPlace(1, 3)).text(glass.rows, glass.goOn(listOf(0), listOf("cat abcdefghij klm"))))
    }

    /** A hidden letter is a blank for whoever sees the picture, and the computer reads it back as a letter. */
    @Test fun behindAHiddenLetterNothingIsJoined() {
        val hidden = Cell("x", 1, Pen(looks = setOf(Pen.Look.HIDDEN)))
        val glass = Glass(10, listOf(cells("abcdefgh") + hidden + cells("i"), cells("klm")), cursor = null)
        assertEquals(emptyMap<Int, String>(), glass.goOn(glass.mayGoOn(0..0), listOf("abcdefghxiklm")))
    }
}
