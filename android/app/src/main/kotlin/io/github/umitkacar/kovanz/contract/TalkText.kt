package io.github.umitkacar.kovanz.contract

import android.icu.lang.UCharacter
import android.icu.lang.UCharacterCategory
import android.icu.lang.UProperty

/**
 * What an agent wrote, made ready for the screen. Her text is data: it can carry signs that hide or turn words, and
 * markdown that shows one thing and means another. Nothing here opens or runs anything.
 */
object TalkText {
    sealed interface Block {
        data class Paragraph(val text: String) : Block
        data class Heading(val text: String) : Block
        /** [mark] is the bullet or the number as written; [level] counts the indentation from 0. */
        data class Item(val mark: String, val level: Int, val text: String) : Block
        data class Quote(val text: String) : Block
        /** Code, and tables too: both need their columns, so they scroll sideways and never wrap. */
        data class Code(val language: String?, val text: String) : Block
        data object Line : Block
    }

    /** A run of letters with one look. */
    data class Span(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false)

    private class Fence(val mark: String, val indent: Int, val language: String?) { val lines = mutableListOf<String>() }

    fun blocks(raw: String): List<Block> {
        val out = mutableListOf<Block>()
        val words = mutableListOf<String>() // the lines of the open paragraph
        val table = mutableListOf<String>()
        var fence: Fence? = null

        fun closeParagraph() {
            if (words.isNotEmpty()) out += Block.Paragraph(words.joinToString("\n"))
            words.clear()
        }
        fun closeTable() {
            // One line with a bar in it is a sentence, not a table.
            if (table.size > 1) {
                closeParagraph()
                out += Block.Code(null, table.joinToString("\n"))
            } else words += table
            table.clear()
        }

        for (line in clean(raw.replace("\r\n", "\n").replace('\r', '\n')).split('\n')) {
            val indent = line.takeWhile { it == ' ' }.length
            val text = line.trim()
            val open = fence
            if (open != null) {
                if (text.startsWith(open.mark) && text.all { it == open.mark[0] }) {
                    out += Block.Code(open.language, open.lines.joinToString("\n"))
                    fence = null
                } else open.lines += line.drop(minOf(indent, open.indent))
                continue
            }
            if (text.startsWith("|")) {
                table += text
                continue
            }
            closeTable()
            val mark = fenceMark(text)
            val heading = heading(text)
            val item = item(text)
            val last = out.lastOrNull()
            when {
                mark != null -> {
                    closeParagraph()
                    fence = Fence(mark, indent, text.drop(mark.length).trim().ifEmpty { null })
                }
                text.isEmpty() -> closeParagraph()
                isLine(text) -> { closeParagraph(); out += Block.Line }
                heading != null -> { closeParagraph(); out += Block.Heading(heading) }
                text.startsWith(">") -> {
                    val open = words.isNotEmpty()
                    closeParagraph()
                    val quoted = text.drop(1).trim()
                    if (last is Block.Quote && !open) out[out.lastIndex] = Block.Quote(last.text + "\n" + quoted) else out += Block.Quote(quoted)
                }
                item != null -> { closeParagraph(); out += Block.Item(item.first, minOf(indent / 2, 4), item.second) }
                words.isEmpty() && indent > 0 && last is Block.Item -> out[out.lastIndex] = last.copy(text = last.text + "\n" + text)
                else -> words += text
            }
        }
        closeTable()
        // An answer that is still being written, or was cut, can end inside a code block.
        fence?.let { out += Block.Code(it.language, it.lines.joinToString("\n")) }
        closeParagraph()
        return out
    }

    private fun fenceMark(text: String): String? {
        for (sign in "`~") {
            val mark = text.takeWhile { it == sign }
            // Three signs open a block; more signs on the same line mean code inside a sentence.
            if (mark.length >= 3 && sign !in text.drop(mark.length)) return mark
        }
        return null
    }

    private fun isLine(text: String): Boolean {
        val signs = text.filter { it != ' ' }
        return signs.length >= 3 && signs[0] in "-*_" && signs.all { it == signs[0] }
    }

    private fun heading(text: String): String? {
        val level = text.takeWhile { it == '#' }.length
        return if (level in 1..6 && text.getOrNull(level) == ' ') text.drop(level).trim() else null
    }

    private fun item(text: String): Pair<String, String>? {
        if (text.isNotEmpty() && text[0] in "-*+•" && text.getOrNull(1) == ' ') return "•" to text.drop(2).trim()
        val digits = text.takeWhile { it in '0'..'9' }.length
        if (digits !in 1..3 || text.getOrNull(digits)?.let { it in ".)" } != true || text.getOrNull(digits + 1) != ' ') return null
        return text.take(digits + 1) to text.drop(digits + 2).trim()
    }

    /**
     * Bold, italic and code inside one block. A link becomes its words and its address, both readable and neither one a
     * button. Only the plain forms are markdown here: a link without words, one with a title, a definition and an entity
     * are shown as they were written, because each of them can hide something.
     */
    fun inline(raw: String): List<Span> {
        val text = clean(raw)
        val out = Inline(text, Span(""), 0).read()
        return if (keepsEveryWord(out.joinToString("") { it.text }, text)) out else listOf(Span(text))
    }

    /** True when the letters and digits of [source] are all in [shown], in the same order. */
    private fun keepsEveryWord(shown: String, source: String): Boolean {
        var at = 0
        for (wanted in source) {
            if (!wanted.isLetterOrDigit() && !wanted.isSurrogate()) continue
            at = shown.indexOf(wanted, at) + 1
            if (at == 0) return false
        }
        return true
    }

    private class Inline(private val text: String, private val look: Span, private val depth: Int) {
        private val out = mutableListOf<Span>()
        private val plain = StringBuilder()
        /** Where a code span that begins here ends, and how many ticks it has. */
        private val codeEnd = IntArray(text.length)
        private val ticks = IntArray(text.length)
        /** The bracket that closes the one here, or 0. */
        private val closing = IntArray(text.length)
        /** Marks that nothing closes any more. Without this a long answer full of them would take very long. */
        private val neverClosed = mutableSetOf<String>()

        init { findCode(); findBrackets() }

        private fun run(at: Int, sign: Char): Int { var end = at; while (end < text.length && text[end] == sign) end++; return end - at }

        private fun findCode() {
            val runs = mutableListOf<Pair<Int, Int>>()
            var at = 0
            while (at < text.length) {
                val count = run(at, '`')
                if (count > 0) runs += at to count
                at += maxOf(count, 1)
            }
            val next = mutableMapOf<Int, Int>() // number of ticks to the nearest such run behind
            val partner = IntArray(runs.size)
            for (i in runs.indices.reversed()) { partner[i] = next[runs[i].second] ?: -1; next[runs[i].second] = i }
            var i = 0
            while (i < runs.size) {
                val (start, count) = runs[i]
                ticks[start] = count
                if (partner[i] >= 0) codeEnd[start] = runs[partner[i]].first + count
                i = if (partner[i] >= 0) partner[i] + 1 else i + 1
            }
        }

        private fun findBrackets() {
            val open = ArrayDeque<Int>()
            var at = 0
            while (at < text.length) {
                if (codeEnd[at] > 0) { at = codeEnd[at]; continue }
                when (text[at]) {
                    '\\' -> at++
                    '[' -> open.addLast(at)
                    ']' -> open.removeLastOrNull()?.let { closing[it] = at }
                }
                at++
            }
        }

        private fun isWord(at: Int) = text.getOrNull(at)?.isLetterOrDigit() == true
        private fun isGap(at: Int) = text.getOrNull(at)?.isWhitespace() != false

        private fun flush() {
            if (plain.isNotEmpty()) out += look.copy(text = plain.toString())
            plain.clear()
        }

        private fun inner(from: Int, to: Int, look: Span) {
            flush()
            out += Inline(text.substring(from, to), look, depth + 1).read()
        }

        fun read(): List<Span> {
            var at = 0
            while (at < text.length) {
                at = code(at) ?: link(at) ?: address(at) ?: emphasis(at) ?: sign(at)
            }
            flush()
            return out
        }

        private fun sign(at: Int): Int {
            val isEscape = text[at] == '\\' && text.getOrNull(at + 1)?.let { it in "\\`*_[]()<>#+-.!|~" } == true
            plain.append(text[if (isEscape) at + 1 else at])
            return at + if (isEscape) 2 else 1
        }

        private fun code(at: Int): Int? {
            if (ticks[at] == 0) return null
            if (codeEnd[at] == 0) { // a mark that never closes is only a sign
                plain.append(text, at, at + ticks[at])
                return at + ticks[at]
            }
            val words = text.substring(at + ticks[at], codeEnd[at] - ticks[at])
            val padded = words.length > 2 && words.first() == ' ' && words.last() == ' ' && words.isNotBlank()
            flush()
            out += look.copy(text = if (padded) words.substring(1, words.length - 1) else words, code = true)
            return codeEnd[at]
        }

        /** `[words](address)`, and the same for a picture. */
        private fun link(at: Int): Int? {
            val start = if (text[at] == '!') at + 1 else at
            if (text.getOrNull(start) != '[' || closing[start] == 0 || depth > 7) return null
            val end = closing[start]
            if (text.getOrNull(end + 1) != '(') return null
            var close = end + 2
            var open = 0
            while (close < text.length && close - end < 2048 && !text[close].isWhitespace() && (text[close] != ')' || open > 0)) {
                if (text[close] == '(') open++ else if (text[close] == ')') open--
                close++
            }
            val words = text.substring(start + 1, end)
            if (text.getOrNull(close) != ')' || close == end + 2 || words.none { it.isLetterOrDigit() } || entity.containsMatchIn(words)) return null
            val address = text.substring(end + 2, close)
            inner(start + 1, end, look)
            if (words != address) plain.append(" (").append(address).append(')')
            return close + 1
        }

        /** An address keeps its signs: `_` and `~` in it are no marks. */
        private fun address(at: Int): Int? {
            if (isWord(at - 1)) return null
            if (text[at] == '<') {
                val found = bracketed.matchAt(text, at) ?: return null
                plain.append(found.groupValues[1])
                return found.range.last + 1
            }
            if (text[at] != 'h') return null
            val found = bare.matchAt(text, at) ?: return null
            plain.append(found.value)
            return found.range.last + 1
        }

        /** `__init__.py` and `2*3*4` are names and sums here, not bold and italic. */
        private fun emphasis(at: Int): Int? {
            val sign = text[at]
            if (sign != '*' && sign != '_') return null
            val count = run(at, sign)
            val opens = when {
                isGap(at + count) || depth > 7 -> false
                sign == '_' -> count == 1 && !isWord(at - 1)
                count == 1 -> !(isWord(at - 1) && isWord(at + 1))
                else -> count <= 3
            }
            val mark = text.substring(at, at + count)
            val end = if (opens && mark !in neverClosed) close(at + count, mark) else null
            if (end == null) {
                if (opens) neverClosed += mark
                plain.append(mark)
                return at + count
            }
            inner(at + count, end, look.copy(bold = look.bold || count > 1, italic = look.italic || count != 2))
            return end + count
        }

        private fun close(from: Int, mark: String): Int? {
            var at = from
            while (at < text.length) {
                if (codeEnd[at] > 0) { at = codeEnd[at]; continue }
                if (text[at] == '\\') { at += 2; continue }
                val count = run(at, mark[0])
                if (count == mark.length && !isGap(at - 1) && at > from) {
                    val isInName = if (mark == "_") isWord(at + 1) else mark == "*" && isWord(at - 1) && isWord(at + 1)
                    if (!isInName) return at
                }
                at += maxOf(count, 1)
            }
            return null
        }

        private companion object {
            val entity = Regex("&#?\\w+;")
            val bracketed = Regex("<((?:https?://|mailto:)[^\\s<>]+)>")
            val bare = Regex("https?://[^\\s<>*`]+")
        }
    }

    /** [cleanLine] for text of many lines: line breaks stay, a tab becomes spaces, and the two joiners that belong to an emoji stay with it. */
    fun clean(text: String): String = buildString(text.length) {
        var before = 0
        text.codePoints().forEach { sign ->
            when {
                sign == '\n'.code -> append('\n')
                sign == '\t'.code -> append("    ")
                (sign == 0xFE0F || sign == 0x200D) && belongsToAnEmoji(before) -> appendCodePoint(sign)
                isUnsafe(sign) -> append(' ')
                else -> appendCodePoint(sign)
            }
            before = sign
        }
    }

    private fun belongsToAnEmoji(before: Int) = before == 0xFE0F || (before > 0xFF && UCharacter.hasBinaryProperty(before, UProperty.EMOJI))

    /** One line for the screen, such as a name: every sign that is not seen, or that turns the order of the letters, becomes a space. */
    fun cleanLine(text: String?): String = buildString {
        text.orEmpty().codePoints().forEach { if (isUnsafe(it)) append(' ') else appendCodePoint(it) }
    }

    /** A name as it looks: [cleanLine] with one blank where there are several. Two names are the same when this is the same. */
    fun seen(name: String?): String = cleanLine(name).trim().replace(blanks, " ")

    private val blanks = Regex("[\\s\\p{Z}]+")

    /**
     * Unicode is asked, so no list of numbers grows old here. What it has not given out counts too: nobody knows how that looks.
     * For the same reason an emoji that is newer than the phone's Android becomes a space there, and a name keeps its other letters.
     */
    internal fun isUnsafe(sign: Int) = UCharacter.hasBinaryProperty(sign, UProperty.DEFAULT_IGNORABLE_CODE_POINT) ||
        when (UCharacter.getType(sign).toByte()) {
            UCharacterCategory.CONTROL, UCharacterCategory.FORMAT, UCharacterCategory.PRIVATE_USE, UCharacterCategory.SURROGATE, UCharacterCategory.UNASSIGNED,
            UCharacterCategory.LINE_SEPARATOR, UCharacterCategory.PARAGRAPH_SEPARATOR -> true
            // An empty letter for the blind, and marks for notes and for objects that are not there.
            else -> sign == 0x2800 || sign in 0xFFF9..0xFFFC
        }
}
