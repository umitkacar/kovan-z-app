package io.github.umitkacar.kovanz.contract

/**
 * A table as an agent wrote it: its cells are her words, still with their marks. Every row has as many cells as [heads]. What is not
 * certainly a table is none, and stays the code that it is on the iPhone.
 */
data class TalkTable(val heads: List<String>, val sides: List<Side>, val rows: List<List<String>>) {
    enum class Side { START, CENTER, END }

    val cells: Int get() = heads.size * (rows.size + 1)

    /** [isClosed]: a bar stands at the end of the line too. */
    private class Row(val cells: List<String>, val isClosed: Boolean)

    companion object {
        /** One column would be a frame around single words, and could be taken for a button of the app. */
        private const val FEWEST_COLUMNS = 2
        private const val MOST_COLUMNS = 12
        /** Of all tables of one text together. Every cell is laid out as soon as the text comes onto the glass. */
        const val MOST_CELLS = 300
        /** A file that she gives can be a megabyte in two lines. */
        private const val MOST_LETTERS = 65_536
        /** Of one row. For the ear each is an action beside "Copy", and Compose ends the app at 32 of them on one element. */
        private const val MOST_ADDRESSES = 30
        private val dashes = Regex(":?-+:?")

        /** Of [lines] that each begin with a bar. One of more than [mostCells], the head counted, is none. [isTheEnd]: nothing follows them, so the last one may have been cut in the middle. */
        fun of(lines: List<String>, isTheEnd: Boolean, mostCells: Int = MOST_CELLS): TalkTable? {
            if (lines.size < 2 || lines.size - 1 > mostCells || lines.sumOf { it.length } > MOST_LETTERS) return null
            val heads = row(lines[0])
            val under = row(lines[1]).cells
            if (heads.cells.size !in FEWEST_COLUMNS..MOST_COLUMNS || under.size != heads.cells.size || !under.all(dashes::matches)) return null
            if (heads.cells.size * (lines.size - 1) > mostCells) return null
            val rows = lines.drop(2).mapIndexed { n, line ->
                val row = row(line)
                val missing = heads.cells.size - row.cells.size
                val isCut = isTheEnd && n == lines.size - 3 && heads.isClosed && !row.isClosed
                if (missing < 0 || missing > 0 && !isCut) return null
                row.cells + List(missing) { "" }
            }
            return TalkTable(heads.cells, under.map(::side), rows).takeIf { (listOf(heads.cells) + rows).all { row -> addressesIn(row).size <= MOST_ADDRESSES } }
        }

        /** Each of them once, out of the words without their marks, as they stand on the glass. */
        fun addressesIn(row: List<String>): List<WebAddress> = row.flatMap { cell -> WebAddress.all(TalkText.inline(cell).joinToString("") { it.text }).map { it.address } }.distinct()

        private fun side(dashes: String) = if (!dashes.endsWith(':')) Side.START else if (dashes.startsWith(':')) Side.CENTER else Side.END

        /** A bar behind a backslash and one inside code are letters of a cell. */
        private fun row(line: String): Row {
            val cells = mutableListOf<String>()
            val cell = StringBuilder()
            val neverClosed = mutableSetOf<Int>()
            var at = 1
            while (at < line.length) {
                val end = when (line[at]) {
                    '\\' -> minOf(at + 2, line.length)
                    '`' -> codeEnd(line, at, neverClosed)
                    else -> at + 1
                }
                val piece = line.substring(at, end)
                at = end
                if (piece == "|") { cells += cell.trim().toString(); cell.clear() }
                // Markdown has this one sign for a bar in a table, in code too.
                else cell.append(piece.replace("\\|", "|"))
            }
            val isClosed = cell.isBlank()
            if (!isClosed) cells += cell.trim().toString()
            return Row(cells, isClosed)
        }

        /** Behind the marks that close the code which begins at [at], or behind its own marks when nothing closes them. So many marks are [neverClosed] any more, and are not looked for again. */
        private fun codeEnd(line: String, at: Int, neverClosed: MutableSet<Int>): Int {
            fun behind(from: Int): Int { var end = from; while (end < line.length && line[end] == '`') end++; return end }
            val open = behind(at)
            if (open - at in neverClosed) return open
            var next = open
            while (next < line.length) {
                val end = behind(next)
                if (end - next == open - at) return end
                next = maxOf(end, next + 1)
            }
            neverClosed += open - at
            return open
        }
    }
}
