package io.github.umitkacar.kovanz.terminal

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What is compared are the dots on the glass. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalPainterTest {
    private val painter = TerminalPainter(24f, 2f)
    private val high = painter.cell.y.toInt()

    /** The dots of each row. */
    private fun rows(glass: Glass): List<List<Int>> {
        val wide = ceil(glass.columns * painter.cell.x).toInt()
        val picture = Bitmap.createBitmap(wide, high * glass.rows.size, Bitmap.Config.ARGB_8888)
        painter.draw(Canvas(picture), glass, Dots(0f, 0f), wide.toFloat(), picture.height.toFloat(), null, isAwake = true)
        return glass.rows.indices.map { row -> IntArray(wide * high).also { picture.getPixels(it, 0, wide, 0, row * high, wide, high) }.toList() }
    }

    private fun glass(middle: String, cursor: Cursor? = null) = Glass(10, listOf("rm -r /all", null, "rm -r /all").map { row -> List(10) { Cell(row?.get(it)?.toString() ?: middle, 1, Pen()) } }, cursor)

    /** Whoever is sent to the terminal has to read there what stands in it. */
    @Test fun aRowNeverPaintsOverAnother() {
        val plain = rows(glass("e"))
        for ((name, cell) in listOf("above" to "e" + "\u033F".repeat(30), "below" to "e" + "\u0323".repeat(30), "both" to "e" + "\u0301\u0332".repeat(15), "a high sign" to "\uD834\uDD1F", "a high word" to "\uFDFD")) {
            for (cursor in listOf(null, Cursor(1, 4))) {
                val now = rows(glass(cell, cursor))
                assertNotEquals("$name is drawn, or this shows nothing", plain[1], now[1])
                for (row in listOf(0, 2)) assertEquals("$name, cursor $cursor, row $row: dots that are not its own", 0, plain[row].indices.count { plain[row][it] != now[row][it] })
            }
        }
    }

    @Test fun aRingRoundALetterStaysInItsPlace() {
        fun row(middle: String) = Glass(9, listOf(List(9) { Cell(if (it == 4) middle else "m", 1, Pen()) }), null)
        val plain = rows(row("a"))[0]
        val now = rows(row("a\u20DD\u20DE\u20E2"))[0]
        assertNotEquals("it is drawn, or this shows nothing", plain, now)
        val wide = plain.size / high
        val place = (4 * painter.cell.x).toInt()..ceil(5 * painter.cell.x).toInt()
        assertEquals("dots of its neighbours", 0, plain.indices.count { it % wide !in place && plain[it] != now[it] })
    }

    /** Also where the picture stands between two dots. */
    @Test fun aFrameHasNoGapBetweenTwoRows() {
        // From the smallest letters of a terminal that is made to fit to the largest.
        for (size in 9..48) for (sign in listOf("\u2502", "\u2503", "\u2588")) for (offset in listOf(0f, 0.5f, 3.3f)) {
            val painter = TerminalPainter(size.toFloat(), 2f)
            val high = painter.cell.y.toInt()
            val glass = Glass(1, List(4) { listOf(Cell(sign, 1, Pen())) }, null)
            val wide = ceil(painter.cell.x).toInt()
            val picture = Bitmap.createBitmap(wide, high * 3, Bitmap.Config.ARGB_8888)
            painter.draw(Canvas(picture), glass, Dots(0f, offset), wide.toFloat(), picture.height.toFloat(), null, isAwake = true)
            val paper = Ink.paper.toArgb()
            assertEquals("$sign, letters of $size, offset $offset: lines without ink", emptyList<Int>(), (high / 2 until high * 5 / 2).filter { y -> (0 until wide).all { picture.getPixel(it, y) == paper } })
        }
    }
}
