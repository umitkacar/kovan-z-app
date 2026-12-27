package io.github.umitkacar.kovanz.terminal

import io.github.umitkacar.kovanz.contract.TalkText

/** The place of one letter in the picture, counted from zero. */
data class TextPlace(val row: Int, val column: Int) : Comparable<TextPlace> {
    override fun compareTo(other: TextPlace) = compareValuesBy(this, other, TextPlace::row, TextPlace::column)
}

/** What the person has marked, both ends included. */
class Marked private constructor(val first: TextPlace, val last: TextPlace) {
    enum class End { FIRST, LAST }

    operator fun contains(place: TextPlace) = place in first..last
    override fun equals(other: Any?) = other is Marked && other.first == first && other.last == last
    override fun hashCode() = 31 * first.hashCode() + last.hashCode()

    /** Moves one end. When it passes the other one they change their parts: the finger goes on with the end it holds. */
    fun moved(end: End, to: TextPlace): Pair<Marked, End> {
        val fixed = if (end == End.FIRST) last else first
        return of(fixed, to) to if (to < fixed) End.FIRST else End.LAST
    }

    /** The marked text, a line for each row. Signs that are not seen do not go into the clipboard. [goOn]: as [Glass.goOn] says it. */
    fun text(rows: List<List<Cell>>, goOn: Map<Int, String> = emptyMap()): String = (first.row..last.row).joinToString("") { row ->
        var column = 0
        val before = if (row == first.row) "" else goOn[row - 1] ?: "\n"
        before + rows.getOrElse(row) { emptyList() }.filter { cell ->
            val place = TextPlace(row, column)
            column += cell.width
            // A wide letter belongs to it with either half.
            place in this || TextPlace(row, column - 1) in this
        }.joinToString("") { if (Pen.Look.HIDDEN in it.pen.looks) " ".repeat(it.width) else it.text }.let(TalkText::clean).trimEnd()
    }

    companion object {
        fun of(one: TextPlace, other: TextPlace) = if (one < other) Marked(one, other) else Marked(other, one)

        /** The word at this place, or the one letter when it is none. A path, an address or a number is one word: that is what a
         *  person wants out of a terminal. */
        fun word(row: List<Cell>, at: Int): IntRange {
            val starts = row.runningFold(0) { sum, cell -> sum + cell.width }
            val here = row.indices.firstOrNull { at >= starts[it] && at < starts[it + 1] } ?: return at..at
            fun columns(from: Int, to: Int) = starts[from]..<starts[to + 1]
            if (!belongs(row[here])) return columns(here, here)
            var low = here
            var high = here
            while (low > 0 && belongs(row[low - 1])) low--
            while (high + 1 < row.size && belongs(row[high + 1])) high++
            // The point or colon at the end of a sentence is not a part of its last word.
            while (high > low && row[high].text in ENDS) high--
            return columns(low, high)
        }

        private fun belongs(cell: Cell): Boolean {
            val sign = cell.text.ifEmpty { return false }.codePointAt(0)
            return Character.isLetterOrDigit(sign) || (sign < 0x80 && sign.toChar() in "-_./~:@%+=#?&\\")
        }

        private val ENDS = setOf(".", ":", "?")
    }
}
