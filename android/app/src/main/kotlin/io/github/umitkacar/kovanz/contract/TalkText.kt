package io.github.umitkacar.kovanz.contract

import android.icu.lang.UCharacter
import android.icu.lang.UCharacterCategory
import android.icu.lang.UProperty
import android.icu.text.Normalizer2
import java.util.BitSet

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
        /** Code, and tables too: both need their columns, so they scroll sideways and never wrap. [table]: the same lines, where they can be drawn as one. */
        data class Code(val language: String?, val text: String, val table: TalkTable? = null) : Block
        data object Line : Block
    }

    /** A run of letters with one look. */
    data class Span(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false)

    private class Fence(val mark: String, val indent: Int, val language: String?) { val lines = mutableListOf<String>() }

    fun blocks(raw: String): List<Block> {
        val out = mutableListOf<Block>()
        val words = mutableListOf<String>() // the lines of the open paragraph
        val table = mutableListOf<String>()
        var cellsLeft = TalkTable.MOST_CELLS
        var fence: Fence? = null

        fun closeParagraph() {
            if (words.isNotEmpty()) out += Block.Paragraph(words.joinToString("\n"))
            words.clear()
        }
        fun closeTable(isTheEnd: Boolean = false) {
            // One line with a bar in it is a sentence, not a table.
            if (table.size > 1) {
                closeParagraph()
                val drawn = TalkTable.of(table, isTheEnd, cellsLeft)
                cellsLeft -= drawn?.cells ?: 0
                out += Block.Code(null, table.joinToString("\n"), drawn)
            } else words += table
            table.clear()
        }

        for (line in clean(plainEnds(raw)).split('\n')) {
            val indent = line.takeWhile { it == ' ' }.length
            val text = line.trim()
            val open = fence
            if (open != null) {
                if (closes(text, open.mark)) {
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
        closeTable(isTheEnd = true)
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

    private fun closes(text: String, mark: String) = text.startsWith(mark) && text.all { it == mark[0] }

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

    /** [cleanLine] for text of many lines: line breaks stay, a tab becomes spaces, and a picture stays as it came. Whether a yes may be given is asked of the same words. */
    fun clean(text: String): String = clean(text, "    ")

    /** Every kind of line break as one: what is left of another kind would be a blank at the end of the line. */
    internal fun plainEnds(text: String) = text.replace("\r\n", "\n").replace('\r', '\n')

    /** [clean] for the clipboard. In a box of code a tab stays the tab that it was: a Makefile does not run with blanks. */
    fun toCopy(text: String): String {
        var mark: String? = null
        return plainEnds(text).split('\n').joinToString("\n") { line ->
            val seen = clean(line)
            val words = seen.trim()
            val open = mark
            if (open == null) seen.also { mark = fenceMark(words) }
            else if (closes(words, open)) seen.also { mark = null }
            else clean(line, "\t")
        }
    }

    /** The whole of a file for the clipboard. No box stands around it, so every tab counts. */
    fun fileToCopy(text: String): String = clean(text, "\t")

    private fun clean(text: String, tab: String): String {
        // Only a picture that holds one of the two has to be told from the words around it.
        if (text.none { it == AS_PICTURE || it == JOINER }) return words(text, tab)
        val out = StringBuilder(text.length)
        var from = 0
        var at = 0
        while (at < text.length) {
            val end = endOfPicture(text, at)
            if (end == null) { at += Character.charCount(text.codePointAt(at)); continue }
            out.append(words(text.substring(from, at), tab)).append(text, at, end)
            from = end
            at = end
        }
        return out.append(words(text.substring(from), tab)).toString()
    }

    private fun words(text: String, tab: String) = withoutPiles(buildString(text.length) {
        text.codePoints().forEach { sign ->
            when {
                sign == '\n'.code -> append('\n')
                sign == '\t'.code -> append(tab)
                isUnsafe(sign) -> append(' ')
                else -> appendCodePoint(sign)
            }
        }
    })

    /** Behind the picture that begins at [at] and holds a sign which nobody sees: two or more joined to one, a key, or one that could be a letter as well. */
    private fun endOfPicture(text: String, at: Int): Int? {
        val sign = text.codePointAt(at)
        val next = at + Character.charCount(sign)
        if (sign < 0x80) return (next + 2).takeIf { (sign in '0'.code..'9'.code || sign == '#'.code || sign == '*'.code) && text.startsWith("$AS_PICTURE\u20E3", next) }
        if (isUnsafe(sign)) return null
        var end: Int? = null
        if (BEFORE[sign]) {
            var here = behindItsLook(text, next)
            while (text.getOrNull(here) == JOINER && here + 1 < text.length) {
                val joined = text.codePointAt(here + 1)
                // One that this phone does not know yet it would draw as something else.
                if (!BEHIND[joined] || isUnsafe(joined)) break
                here = behindItsLook(text, here + 1 + Character.charCount(joined))
                end = here
            }
        }
        return end ?: (next + 1).takeIf { PICTURES[sign] && text.getOrNull(next) == AS_PICTURE }
    }

    /** That it is a picture, or the colour of a skin. */
    private fun behindItsLook(text: String, at: Int) = when {
        text.getOrNull(at) == AS_PICTURE -> at + 1
        at < text.length && text.codePointAt(at) in 0x1F3FB..0x1F3FF -> at + 2
        else -> at
    }

    /** One line for the screen, such as a name: every sign that is not seen, or that turns the order of the letters, becomes a space. */
    fun cleanLine(text: String?): String = withoutPiles(buildString {
        text.orEmpty().codePoints().forEach { if (isUnsafe(it)) append(' ') else appendCodePoint(it) }
    })

    /**
     * So many a letter can bear when it is put together, and the computer counts the same (server/kovan_app/ask.py): marks for any script;
     * those with a class, which pile up above and below; and all of them, with those that have a place of their own beside the letter.
     */
    private const val MARKS_FOR_ANY = 1
    private const val MARKS_PILED = 3
    private const val MARKS_IN_ALL = 6
    /** The vowels of Thai and Lao have no class and stand in one place above the letter, and the long a of Tibetan goes down with each. Two signs hold it with another. */
    private const val MARKS_OF_THAI_OR_LAO = 2
    private const val LONG_A_OF_TIBETAN = 2
    /** Khmer and Chakma hang a letter under the one before it. A true word hangs two there. */
    private const val LETTERS_HUNG = 2
    /** More than Unicode puts together with any letter. */
    private const val A_HEAP = 32

    /**
     * Marks on one letter stand one on the other, and the line beside it is where they end. A letter with more of them than people write
     * loses them all: each one becomes a space, so that nobody takes it for the plain letter.
     */
    private fun withoutPiles(written: String): String {
        if (written.none { it.code > 0x2FF && isMark(it.code) || it.isSurrogate() }) return written
        val text = withoutChains(written)
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val start = at
            // A mark without a letter before it stands on nothing.
            if (!isMark(text.codePointAt(at))) at += Character.charCount(text.codePointAt(at))
            val marks = at
            while (at < text.length && isMark(text.codePointAt(at))) at += Character.charCount(text.codePointAt(at))
            if (at == marks) { out.append(text, start, at); continue }
            val letter = text.substring(start, at)
            if (isAPile(letter)) letter.codePoints().forEach { if (isMark(it)) out.append(' ') else out.appendCodePoint(it) } else out.append(letter)
        }
        return out.toString()
    }

    /** Each letter of such a chain has one mark alone, and still the chain goes over the next line. Without its hooks it stands side by side. */
    private fun withoutChains(text: String): String {
        if (text.none { it == '\u17D2' || it == '\uD804' }) return text
        val signs = text.codePoints().toArray()
        var at = 0
        while (at < signs.size) {
            val start = at
            var hung = 0
            while (at + 1 < signs.size && isHook(signs[at]) && isHung(signs[at + 1])) {
                hung++
                at += 2
                while (at < signs.size && isMarkOfTheHung(signs[at])) at++
            }
            if (hung > LETTERS_HUNG) for (its in start until at) if (isHook(signs[its])) signs[its] = ' '.code
            if (hung == 0) at++
        }
        return String(signs, 0, signs.size)
    }

    private fun isHook(sign: Int) = sign == 0x17D2 || sign == 0x11133

    private fun isHung(sign: Int) = sign in 0x1780..0x17B3 || sign in 0x11103..0x11126 || sign == 0x11144 || sign == 0x11147

    private fun isMarkOfTheHung(sign: Int) = sign in 0x17B6..0x17D1 || sign == 0x17DD ||
        sign in 0x11100..0x11102 || sign in 0x11127..0x11132 || sign == 0x11134 || sign in 0x11145..0x11146

    /** It is counted on the letter as Unicode puts it together: whoever types the same word in pieces has written the same. */
    private fun isAPile(letter: String): Boolean {
        val written = letter.codePoints().filter(::isMark).count()
        // Unicode is not asked about a heap: to sort it can take very long.
        if (written > A_HEAP) return true
        val signs = Normalizer2.getNFCInstance().normalize(letter).codePoints().toArray()
        val marks = signs.filter(::isMark)
        val forAny = marks.count(::isForAnyScript)
        val isALetter = UCharacter.isLetter(signs[0])
        return forAny > (if (isALetter || UCharacter.isDigit(signs[0])) MARKS_FOR_ANY else 0) || marks.count { UCharacter.getCombiningClass(it) > 0 } > MARKS_PILED || marks.size > MARKS_IN_ALL ||
            marks.count { it in 0xE01..0xEFF } > MARKS_OF_THAI_OR_LAO || marks.count(::isALongA) > LONG_A_OF_TIBETAN ||
            // The marks of a script stand on its own letters.
            marks.size > forAny && (!isALetter || signs[0] < 0x80) || marks.any { UCharacter.getType(it).toByte() == UCharacterCategory.ENCLOSING_MARK }
    }

    private fun isALongA(sign: Int) = sign == 0x0F71 || sign == 0x0F77 || sign == 0x0F79

    private fun isMark(sign: Int) = when (UCharacter.getType(sign).toByte()) {
        UCharacterCategory.NON_SPACING_MARK, UCharacterCategory.COMBINING_SPACING_MARK, UCharacterCategory.ENCLOSING_MARK -> true
        else -> false
    }

    private fun isForAnyScript(sign: Int) = sign in 0x300..0x36F || sign in 0x483..0x489 || sign in 0x1AB0..0x1AFF || sign in 0x1DC0..0x1DFF || sign in 0x20D0..0x20FF || sign in 0xFE20..0xFE2F

    /** A name as it looks: [cleanLine] with one blank where there are several. Two names are the same when this is the same. */
    fun seen(name: String?): String = cleanLine(name).trim().replace(blanks, " ")

    private val blanks = Regex("[\\s\\p{Z}]+")

    /**
     * One of these alone, or on its own letter, is drawn over the line beside it. The computer has the same list, word for word
     * (server/kovan_app/ask.py), measured in the fonts of macOS and Android: old scripts, signs of chant and of music, and a few letters of living ones.
     */
    private const val HIGH_RANGES =
        "08E8 1058-1059 105E-105F 1886 1B6B-1B73 1BE8 1BED-1BEE 1BF1 1C2F-1C32 1C36 1CD0-1CFF 2DE0-2DE1 2DE3-2DE6 " +
        "2DE8-2DE9 2DEB 2DEF-2DFF 302A-302D A8E0-A8FF A983 A988 A98A-A98B A98E A999 A9B8-A9BB A9BD-A9BE A9C0 A9C3-A9C5 " +
        "A9D2-A9D3 AA31 11180 111BD-111BE 114BF-114C0 115B2-115B5 115DC-115DD 11C92-11CA7 11CA9-11CB0 11CB2 12031 " +
        "1D100-1D1FF 1E8D0-1E8D6"
    private val HIGH = signs(HIGH_RANGES)

    private const val AS_PICTURE = '\uFE0F'
    private const val JOINER = '\u200D'
    /**
     * The pictures of Unicode 15 that hold a sign which nobody sees: the first says that the one before it is a picture and no letter, the
     * second joins two to one. There they hide nothing. The computer has the same three lists, word for word (server/kovan_app/ask.py).
     */
    private const val AS_A_PICTURE =
        "203C 2049 2122 2139 2194-2199 21A9-21AA 231A-231B 2328 23CF 23E9-23F3 23F8-23FA 24C2 25AA-25AB 25B6 25C0 25FB-25FE 2600-2604 260E 2611 " +
        "2614-2615 2618 261D 2620 2622-2623 2626 262A 262E-262F 2638-263A 2640 2642 2648-2653 265F-2660 2663 2665-2666 2668 267B 267E-267F " +
        "2692-2697 2699 269B-269C 26A0-26A1 26A7 26AA-26AB 26B0-26B1 26BD-26BE 26C4-26C5 26C8 26CE-26CF 26D1 26D3-26D4 26E9-26EA 26F0-26F5 " +
        "26F7-26FA 26FD 2702 2705 2708-270D 270F 2712 2714 2716 271D 2721 2728 2733-2734 2744 2747 274C 274E 2753-2755 2757 2763-2764 2795-2797 " +
        "27A1 27B0 27BF 2934-2935 2B05-2B07 2B1B-2B1C 2B50 2B55 3030 303D 3297 3299 1F004 1F170-1F171 1F17E-1F17F 1F202 1F21A 1F22F 1F237 " +
        "1F30D-1F30F 1F315 1F31C 1F321 1F324-1F32C 1F336 1F378 1F37D 1F393 1F396-1F397 1F399-1F39B 1F39E-1F39F 1F3A7 1F3AC-1F3AE 1F3C2 1F3C4 " +
        "1F3C6 1F3CA-1F3CE 1F3D4-1F3E0 1F3ED 1F3F3 1F3F5 1F3F7 1F408 1F415 1F41F 1F426 1F43F 1F441-1F442 1F446-1F449 1F44D-1F44E 1F453 1F46A " +
        "1F47D 1F4A3 1F4B0 1F4B3 1F4BB 1F4BF 1F4CB 1F4DA 1F4DF 1F4E4-1F4E6 1F4EA-1F4ED 1F4F7 1F4F9-1F4FB 1F4FD 1F508 1F50D 1F512-1F513 " +
        "1F549-1F54A 1F550-1F567 1F56F-1F570 1F573-1F579 1F587 1F58A-1F58D 1F590 1F5A5 1F5A8 1F5B1-1F5B2 1F5BC 1F5C2-1F5C4 1F5D1-1F5D3 " +
        "1F5DC-1F5DE 1F5E1 1F5E3 1F5E8 1F5EF 1F5F3 1F5FA 1F610 1F687 1F68D 1F691 1F694 1F698 1F6AD 1F6B2 1F6B9-1F6BA 1F6BC 1F6CB 1F6CD-1F6CF " +
        "1F6E0-1F6E5 1F6E9 1F6F0 1F6F3"
    private const val BEFORE_A_JOINER =
        "2640 2642 26D3 26F9 2764 1F344 1F34B 1F3C3-1F3C4 1F3CA-1F3CC 1F3F3-1F3F4 1F408 1F415 1F426 1F43B 1F441 1F466-1F469 1F46E-1F471 1F473 " +
        "1F477 1F481-1F482 1F486-1F487 1F48B 1F575 1F62E 1F635-1F636 1F642 1F645-1F647 1F64B 1F64D-1F64E 1F6A3 1F6B4-1F6B6 1F91D 1F926 1F935 " +
        "1F937-1F939 1F93C-1F93E 1F9AF 1F9B8-1F9B9 1F9BC-1F9BD 1F9CD-1F9CF 1F9D1-1F9D2 1F9D4 1F9D6-1F9DF 1FAF1"
    private const val BEHIND_A_JOINER =
        "2194-2195 2620 2640 2642 2695-2696 26A7 2708 2744 2764 27A1 2B1B 1F308 1F32B 1F33E 1F373 1F37C 1F384 1F393 1F3A4 1F3A8 1F3EB 1F3ED " +
        "1F466-1F469 1F48B 1F4A5 1F4A8 1F4AB 1F4BB-1F4BC 1F525 1F527 1F52C 1F5E8 1F680 1F692 1F7E9 1F7EB 1F91D 1F9AF-1F9B3 1F9BA 1F9BC-1F9BD " +
        "1F9D1-1F9D2 1FA79 1FAF2"
    private val PICTURES = signs(AS_A_PICTURE)
    private val BEFORE = signs(BEFORE_A_JOINER)
    private val BEHIND = signs(BEHIND_A_JOINER)

    private fun signs(ranges: String) = BitSet().apply { for (its in ranges.split(' ')) its.split('-').map { it.toInt(16) }.let { set(it.first(), it.last() + 1) } }

    /**
     * Unicode is asked, so no list of numbers grows old here. What it has not given out counts too: nobody knows how that looks.
     * For the same reason an emoji that is newer than the phone's Android becomes a space there, and a name keeps its other letters.
     */
    internal fun isUnsafe(sign: Int) = UCharacter.hasBinaryProperty(sign, UProperty.DEFAULT_IGNORABLE_CODE_POINT) ||
        when (UCharacter.getType(sign).toByte()) {
            UCharacterCategory.CONTROL, UCharacterCategory.FORMAT, UCharacterCategory.PRIVATE_USE, UCharacterCategory.SURROGATE, UCharacterCategory.UNASSIGNED,
            UCharacterCategory.LINE_SEPARATOR, UCharacterCategory.PARAGRAPH_SEPARATOR -> true
            // An empty letter for the blind, marks for notes and for objects that are not there, and what alone is drawn over the line beside it.
            else -> sign == 0x2800 || sign in 0xFFF9..0xFFFC || HIGH[sign]
        }
}
