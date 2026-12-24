package io.github.umitkacar.kovanz.terminal

import io.github.umitkacar.kovanz.contract.WebAddress

/** The address under a finger. */
internal fun Glass.addressAt(place: TextPlace): WebAddress? = around(place.row) { own, start, found ->
    // How many signs stand before the finger. Null: it is beside the row.
    val under = if (place.column in own.indices) start + own.take(place.column).sumOf { it.length } else null
    found.firstOrNull { under != null && under in it.range }?.address
}

/** All addresses that stand in this row, whole or in part: for whoever hears the rows and has no place to point at. */
internal fun Glass.addressesIn(row: Int): List<WebAddress> = around(row) { own, start, found ->
    val end = start + own.sumOf { it.length }
    found.filter { it.range.first < end && it.range.last >= start }.map { it.address }.distinct()
}

/**
 * Reads a row with its neighbours: [look] gets its letters by column, how many signs stand before it, and all addresses around. A long
 * one goes on in the next row: the terminal has broken it at its edge, and the last cell of one row and the first of the next are both full.
 */
private fun <T> Glass.around(at: Int, look: (own: List<String>, start: Int, found: List<WebAddress.Found>) -> T): T {
    /** One text for each column; the second column of a wide letter is empty. */
    fun letters(row: Int): List<String> {
        val out = ArrayList<String>(columns)
        for (cell in rows.getOrNull(row) ?: return emptyList()) {
            out += if (cell.text.isEmpty() || Pen.Look.HIDDEN in cell.pen.looks) " " else cell.text
            repeat(cell.width - 1) { out += "" }
        }
        while (out.size < columns) out += " "
        return out
    }
    fun isFull(letter: String?) = letter != null && letter != " "
    val own = letters(at)
    if (own.isEmpty()) return look(own, 0, emptyList())
    val lines = ArrayDeque(listOf(own))
    var before = 0
    while (before < MOST_ROWS && isFull(lines.first().first())) {
        val row = letters(at - before - 1)
        if (!isFull(row.lastOrNull())) break
        lines.addFirst(row)
        before++
    }
    var after = 0
    while (after < MOST_ROWS && isFull(lines.last().last())) {
        val row = letters(at + after + 1)
        if (!isFull(row.firstOrNull())) break
        lines.addLast(row)
        after++
    }
    return look(own, lines.take(before).sumOf { line -> line.sumOf { it.length } }, WebAddress.all(lines.flatten().joinToString("")))
}

/** So many rows are looked at in each direction. */
private const val MOST_ROWS = 12
