package io.github.umitkacar.kovanz.sample

import io.github.umitkacar.kovanz.terminal.SignWidth
import java.text.BreakIterator

/**
 * A terminal of the sample as KOVAN's own view paints one: go to a row, wipe it, write it. The picture of the app knows nothing else.
 * The script is written for a whole terminal, which breaks a long line and scrolls by itself.
 */
internal class SampleScreen(private val columns: Int, private val rows: Int) {
    private var shown = emptyList<String>()
    private var place = ""
    private var last: String? = null

    /** What a picture with the text before still needs in order to show this one. Empty: nothing has changed. */
    fun paint(text: String): String {
        // It is asked ten times a second, and mostly nothing has changed.
        if (text == last) return ""
        last = text
        val page = Page().apply { read(text) }
        val next = page.rows.takeLast(rows).map { it.toString() }
        val cursor = "\u001b[${next.size};${minOf(page.taken + 1, columns)}H"
        val sent = buildString {
            for (row in 0 until maxOf(next.size, shown.size)) {
                val now = next.getOrElse(row) { "" }
                if (now != shown.getOrElse(row) { "" }) append("\u001b[${row + 1};1H").append(PLAIN).append(WIPE).append(now)
            }
            if (isNotEmpty() || cursor != place) append(cursor)
        }
        shown = next
        place = cursor
        return sent
    }

    private inner class Page {
        val rows = mutableListOf(StringBuilder())
        /** Cells of the last row that are taken. */
        var taken = 0
            private set
        /** Where the line begins that is being written: a long one has more than one row. */
        private var first = 0
        /** The colours of now. Every row names them again, for it may be painted alone. */
        private var pen = ""

        private fun nextRow() {
            rows += StringBuilder(pen)
            taken = 0
        }

        fun read(text: String) {
            val signs = BreakIterator.getCharacterInstance().apply { setText(text) }
            var at = 0
            while (at < text.length) {
                val isControl = text.startsWith("\u001b[", at)
                var end = if (isControl) at + 2 else signs.following(at)
                if (isControl) {
                    while (end < text.length && text[end] !in '@'..'~') end++
                    end = minOf(end + 1, text.length)
                }
                text.substring(at, end).let { if (isControl) obey(it) else write(it) }
                at = end
            }
        }

        private fun obey(control: String) {
            when {
                control.endsWith("m") -> {
                    pen = if (control == PLAIN) "" else pen + control
                    rows.last().append(control)
                }
                control == WIPE -> {
                    rows.subList(first, rows.size).clear()
                    nextRow()
                }
                // The rest of the row in the colours of now.
                control == "\u001b[K" -> {
                    rows.last().append(" ".repeat(columns - taken))
                    taken = columns
                }
            }
        }

        private fun write(cluster: String) {
            // A joiner with nothing behind it would join the next sign, and the one after it, until the picture takes no more.
            val sign = cluster.trimEnd(JOINER)
            if (sign.endsWith("\n")) {
                nextRow()
                first = rows.lastIndex
            } else if (sign != "\r") {
                val width = width(sign)
                if (width == 0) return
                val isKnown = sign.length <= LONGEST_SIGN && sign.none { it.isISOControl() }
                val cells = if (isKnown) width else 1
                if (taken + cells > columns) nextRow()
                rows.last().append(if (isKnown) sign else "\ufffd")
                taken += cells
            }
        }
    }

    /** Counted as the picture of the app counts. Never too few: a row that is too long would end it. 0: there is nothing to see. */
    private fun width(sign: String): Int {
        val parts = sign.codePoints().toArray()
        if (parts.all { SignWidth.of(it) == 0 }) return 0
        var cells = 0
        var before = 0
        for (part in parts) {
            val own = SignWidth.of(part)
            cells = when {
                // At the head of a row there is nothing that it could join.
                cells == 0 -> maxOf(own, 1)
                before == JOINER.code || part in SKINS && cells == 2 -> cells
                part == AS_PICTURE && cells == 1 || part in FLAGS && before in FLAGS && cells == 1 -> 2
                else -> cells + own
            }
            before = part
        }
        return cells
    }

    private companion object {
        const val JOINER = '\u200d'
        val SKINS = 0x1f3fb..0x1f3ff
        val FLAGS = 0x1f1e6..0x1f1ff
        const val PLAIN = "\u001b[0m"
        const val WIPE = "\u001b[2K"
        /** Makes a picture of the sign before it, which then takes one cell more. */
        const val AS_PICTURE = 0xfe0f
        const val LONGEST_SIGN = 32
    }
}
