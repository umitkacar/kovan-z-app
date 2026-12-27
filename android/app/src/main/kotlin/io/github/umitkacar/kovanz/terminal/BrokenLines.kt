package io.github.umitkacar.kovanz.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the person has marked, for the clipboard. A line that the edge of the window has broken is one line again: pasted into a shell its
 * two rows would be two commands. For that the computer is asked, once and for a second at most. Without its word each row stays a line.
 */
internal suspend fun OpenTerminal.textOf(marked: Marked, glass: Glass): String = marked.text(glass.rows, goOn(glass.mayGoOn(marked.first.row..<marked.last.row), glass))

/** The line to which this [row] belongs, for whoever hears the rows one by one. */
internal suspend fun OpenTerminal.lineOf(row: Int, glass: Glass): WholeLine {
    val may = glass.mayGoOn(0..<glass.rows.lastIndex).toSet()
    val surely = goOn(rowsAround(row, may).let { it.first..<it.last }.toList(), glass)
    val rows = rowsAround(row, surely.keys)
    return WholeLine(Marked.of(TextPlace(rows.first, 0), TextPlace(rows.last, glass.columns - 1)).text(glass.rows, surely).trim(), rows.last - rows.first + 1)
}

internal class WholeLine(val text: String, val rows: Int)

/** With its neighbours, as long as each of them is one of those that [goOn] in the next. */
private fun rowsAround(row: Int, goOn: Set<Int>): IntRange {
    var first = row
    var last = row
    while (first - 1 in goOn) first--
    while (last in goOn) last++
    return first..last
}

private suspend fun OpenTerminal.goOn(among: List<Int>, glass: Glass): Map<Int, String> {
    // A program that draws the whole screen breaks its lines itself, and behind another width the marks of the edge are wrong there.
    val whole = if (among.isEmpty()) null else withTimeoutOrNull(ASKS_MS) { wholeLines() }?.takeUnless { it.isScreenOnly }
    return if (whole == null) emptyMap() else withContext(Dispatchers.Default) { glass.goOn(among, whole.lines) }
}

private const val ASKS_MS = 1_000L

/**
 * The rows in [among] that may go on in the next one: the row is full to the edge, or it lacks one column there and the next row begins at once.
 * That column is a blank between two words, or a wide letter had no room in it. The picture alone does not say whether the edge broke the
 * line or the program did, so nobody joins them for this.
 */
internal fun Glass.mayGoOn(among: IntRange): List<Int> = among.filter { row ->
    val next = letters(row + 1).text
    next.isNotEmpty() && letters(row).width.let { it == columns || it == columns - 1 && !next.startsWith(" ") }
}

/**
 * Of those that [mayGoOn] the ones that surely do, each with what stands between it and the next row: nothing, or the blank at the edge.
 * [lines]: what the computer has read back, where the breaks of the edge are taken out. A break that stays is seen and a wrong join is not, so
 * any doubt leaves it: the two rows have to stand in one line, whole and one behind the other, and nowhere as two lines.
 */
internal fun Glass.goOn(among: List<Int>, lines: List<String>): Map<Int, String> = among.mapNotNull { row ->
    val one = letters(row)
    val next = letters(row + 1)
    val between = if (one.width == columns) listOf("") else if (rows[row + 1].first().width == 2) listOf(" ", "") else listOf(" ")
    // Whoever reaches the edge can go on in a third row, also below the glass.
    val found = between.firstOrNull { gap -> lines.any { holds(it, one.text + gap + next.text, goesOn = next.width >= columns - 1) } }
    val areTwo = lines.indices.any { it > 0 && lines[it - 1].endsWith(one.text) && lines[it].startsWith(next.text) }
    if (found == null || areTwo) null else row to found
}.toMap()

/** Whether [line] has the [two] rows. Before them there are whole rows of it or nothing, and behind them nothing, unless it [goesOn]. */
private fun Glass.holds(line: String, two: String, goesOn: Boolean): Boolean {
    var at = line.indexOf(two)
    while (at >= 0) {
        val isWholeBefore = line.take(at).codePoints().map(SignWidth::of).sum() % columns == 0
        if (isWholeBefore && (goesOn || at + two.length == line.length)) return true
        at = line.indexOf(two, at + 1)
    }
    return false
}

/** A row up to the last letter that is seen in it. [width]: so many columns that takes. */
private class Letters(val text: String, val width: Int)

private fun Glass.letters(row: Int): Letters {
    fun seen(cell: Cell) = if (cell.text.isEmpty() || Pen.Look.HIDDEN in cell.pen.looks) " ".repeat(cell.width) else cell.text
    val cells = rows.getOrElse(row) { emptyList() }.dropLastWhile { seen(it).isBlank() }
    return Letters(cells.joinToString("") { seen(it) }, cells.sumOf { it.width })
}
