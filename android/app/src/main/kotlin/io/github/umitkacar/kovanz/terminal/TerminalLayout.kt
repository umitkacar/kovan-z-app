package io.github.umitkacar.kovanz.terminal

import kotlin.math.max
import kotlin.math.min

/** Two measures in dots of the glass. */
data class Dots(val x: Float, val y: Float) {
    companion object { val ZERO = Dots(0f, 0f) }
}

/** Which part of the picture is on the glass. [cell] is one letter at its present size, [visible] the glass. */
data class TerminalLayout(val cell: Dots, val visible: Dots, val columns: Int, val rows: Int) {
    val content get() = Dots(columns * cell.x, rows * cell.y)
    private val end get() = Dots(max(0f, content.x - visible.x), max(0f, content.y - visible.y))

    /** As near to [at] as the picture goes. */
    fun within(at: Dots) = Dots(at.x.coerceIn(0f, end.x), at.y.coerceIn(0f, end.y))

    /** The smallest move after which the cursor can be seen, with a little room around it. */
    fun showing(cursor: Cursor, from: Dots) = Dots(
        along(from.x, cursor.column * cell.x, cell.x, 3 * cell.x, visible.x, end.x),
        along(from.y, cursor.row * cell.y, cell.y, 2 * cell.y, visible.y, end.y),
    )

    private fun along(now: Float, place: Float, cell: Float, room: Float, glass: Float, end: Float): Float {
        // The beginning of the lines is what a person reads: stay there whenever the cursor fits.
        if (end <= 0f || place + cell + room <= glass) return 0f
        var next = now
        if (place - room < next) next = place - room
        if (place + cell + room > next + glass) next = place + cell + room - glass
        return next.coerceIn(0f, end)
    }

    /** The letter under a point of the glass. Beside the text it is the nearest one. */
    fun place(point: Dots, offset: Dots): TextPlace = TextPlace(
        ((point.y + offset.y) / cell.y).toInt().coerceIn(0, rows - 1), ((point.x + offset.x) / cell.x).toInt().coerceIn(0, columns - 1),
    )

    companion object {
        /** How many letters a glass has room for. */
        fun room(cell: Dots, glass: Dots) = max(2, (glass.x / cell.x).toInt()) to max(1, (glass.y / cell.y).toInt())

        /** The size of the letters with which [columns] fill the glass: not so small that they are only a pattern, and not blown up. */
        fun whole(columns: Int, glassDp: Float, letterOfOne: Float) = min(max(glassDp / (columns * letterOfOne), SMALLEST_WHOLE), LARGEST_WHOLE)

        /** Below eleven nobody reads a terminal at arm's length. */
        val LETTERS = 11f..22f
        const val LETTER = 12f
        private const val SMALLEST_WHOLE = 8f
        private const val LARGEST_WHOLE = 15f
    }
}

/** A finger that goes on where the picture ends looks back in the pane: three lines are one step of the wheel. */
class Wheel {
    /** The way of the finger that the glass did not follow, down is positive. */
    private var rest = 0f

    fun begin() { rest = 0f }

    /** [left]: what the glass did not take of the finger's way. Returns steps to older lines; negative ones lead to newer lines. */
    fun move(left: Float, line: Float): Int {
        if (line <= 0f) return 0
        rest += left
        val steps = (rest / (3 * line)).toInt()
        rest -= steps * 3 * line
        // One jump of a finger is not the whole history.
        return steps.coerceIn(-20, 20)
    }
}
