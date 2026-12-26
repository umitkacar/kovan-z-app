package io.github.umitkacar.kovanz.search

import android.icu.lang.UCharacter
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkText
import java.text.BreakIterator
import java.text.Normalizer

/**
 * What was said to her or stood in her terminal, oldest line first, to be searched on the phone (OldLines of the iPhone app at
 * 38a59a30). It lives as long as a page shows it and is never written down. Making one folds every line: not on the main thread.
 */
class OldLines(
    raw: List<String>,
    /** There were older ones, and only the computer has them. */
    val hasMore: Boolean,
    /** Her program draws the whole screen by itself, and its older lines never reach the terminal. */
    val isScreenOnly: Boolean = false,
    /** The computer has shortened long messages, so their ends are not here. */
    val hasCutMessages: Boolean = false,
) {
    constructor(lines: Lines) : this(lines.lines, lines.hasMore, lines.isScreenOnly)

    /** Cleaned, because a program can print anything, and none longer than [LONGEST]. */
    val lines: List<String> = raw.flatMap { pieces(TalkText.clean(it).replace('\n', ' ')) }
    /** The lines as they are searched, made once. */
    private val folded = lines.map(::fold)

    /** One place in the text: the lines that hold what was looked for, with a few around them. */
    data class Place(val around: IntRange, val found: List<Int>) {
        /** The same place after so many lines came before the first one. */
        fun moved(by: Int) = Place(around.first + by..around.last + by, found.map { it + by })
    }

    /** Newest first: what a person looks for is seldom long ago. Places that touch are one, up to a height. */
    fun places(query: String, around: Int = 2): List<Place> {
        val wanted = fold(query.trim())
        if (wanted.isEmpty()) return emptyList()
        val places = mutableListOf<Place>()
        folded.forEachIndexed { index, line ->
            if (wanted !in line) return@forEachIndexed
            val near = maxOf(0, index - around)..minOf(lines.lastIndex, index + around)
            val last = places.lastOrNull()
            if (last == null || last.around.last + 1 < near.first) {
                places += Place(near, listOf(index))
            } else if (last.around.count() < WIDEST) {
                places[places.lastIndex] = Place(last.around.first..near.last, last.found + index)
            } else if (index in last.around) {
                places[places.lastIndex] = Place(last.around, last.found + index)
            } else {
                places += Place(last.around.last + 1..near.last, listOf(index)) // no line stands twice
            }
        }
        return places.asReversed()
    }

    companion object {
        /** A program can print a megabyte in one line, and no page draws that in one piece. */
        const val LONGEST = 1_000
        /** So many lines of one place are drawn together. A word of every line would else be one place of thousands. */
        const val WIDEST = 12

        /**
         * The words of a talk, each message under a line that says who and when. Of her work between them the steps are here: a
         * file name or a command often stands nowhere else.
         */
        fun ofTalk(items: List<TalkItem>, hasMore: Boolean, head: (TalkItem) -> String): OldLines {
            val lines = mutableListOf<String>()
            for (item in items) {
                val text = item.text
                if (text != null) {
                    if (lines.isNotEmpty()) lines += ""
                    lines += head(item)
                    lines += text.split("\n")
                } else {
                    item.work?.steps?.forEach { lines += "› ${it.title}" }
                }
            }
            return OldLines(lines, hasMore, hasCutMessages = items.any { it.text != null && it.isCut })
        }

        /** Broken after a blank where there is one, so that a word stays whole, and never inside a sign. */
        internal fun pieces(line: String): List<String> {
            if (line.length <= LONGEST) return listOf(line)
            val signs = BreakIterator.getCharacterInstance().apply { setText(line) }
            val pieces = mutableListOf<String>()
            var from = 0
            while (line.length - from > LONGEST) {
                val end = from + LONGEST
                val blank = line.lastIndexOf(' ', end - 1) + 1
                val whole = if (signs.isBoundary(end)) end else signs.preceding(end)
                // A sign that is longer than a line has no end that could be waited for.
                val cut = if (blank > from + LONGEST / 2) blank else if (whole > from) whole else end
                pieces += line.substring(from, cut)
                from = cut
            }
            return pieces + line.substring(from)
        }

        /** Where it stands in a line, for the colour behind it. Each range covers whole signs. */
        fun ranges(query: String, line: String): List<IntRange> {
            val wanted = fold(query.trim())
            if (wanted.isEmpty()) return emptyList()
            // Folding can make one letter into two, so each folded letter remembers whose it is.
            val letters = StringBuilder()
            val owners = mutableListOf<IntRange>()
            val signs = BreakIterator.getCharacterInstance().apply { setText(line) }
            var from = signs.first()
            var to = signs.next()
            while (to != BreakIterator.DONE) {
                for (letter in fold(line.substring(from, to))) { letters.append(letter); owners += from until to }
                from = to
                to = signs.next()
            }
            val found = mutableListOf<IntRange>()
            var place = letters.indexOf(wanted)
            while (place >= 0) {
                found += owners[place].first..owners[place + wanted.length - 1].last
                place = letters.indexOf(wanted, place + wanted.length)
            }
            return found
        }

        /** So much of a line is seen at once also in large letters on a narrow glass, and so much stands before the word where it is cut. */
        private const val SEEN = 32
        private const val BEFORE = 16

        /** [line] from shortly before the first place on, where only its beginning can be seen. What is seen there anyway stays as it is. */
        fun near(query: String, line: String): String {
            val first = ranges(query, line).firstOrNull() ?: return line
            if (first.last < SEEN) return line
            val blank = line.indexOf(' ', maxOf(0, first.first - BEFORE))
            return "… " + line.substring(if (blank in 0 until first.first) blank + 1 else first.first)
        }

        private val marks = Regex("\\p{M}+")

        /** As a person types on a phone: large and small letters are one, and so are ı, i, I and İ, ş and s, ü and u. */
        internal fun fold(text: String): String {
            if (text.all { it.code in 32..126 }) return text.lowercase(java.util.Locale.ROOT)
            return UCharacter.foldCase(Normalizer.normalize(text, Normalizer.Form.NFKD).replace(marks, ""), true).replace('ı', 'i')
        }
    }
}
