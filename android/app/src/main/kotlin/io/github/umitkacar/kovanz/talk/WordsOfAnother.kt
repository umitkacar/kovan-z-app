package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.TalkText

/**
 * What one agent wrote, on its way to another one. Whoever gets it could take it for an order of the person, so each line of it has the sign
 * of a quotation, and [head], a sentence of the app, says before them whose words they are. Nothing from outside stands without that sign.
 */
internal class WordsOfAnother private constructor(
    /** The sentence of the app before them. */ val head: String,
    /** Without the sign, each of them one line for certain. The first says who and when. */ private val lines: List<String>,
    /** So many signs that nobody sees became a blank. */ val hidden: Int = 0,
    /** So many names of files in the words, or what looks like one, got a blank. */ val parted: Int = 0,
) {
    /** As they go, letter for letter. The page shows this and nothing else. */
    val marked: String get() = lines.joinToString("\n") { if (it.isEmpty()) MARK else "$MARK $it" }

    /** Who wrote them, and when. */
    val who: String get() = lines.first().removeSuffix(":")
    /** Hers alone, as they are to be read. */
    val plain: String get() = lines.joinToString("\n")
    /** So many letters are hers. The line that says who and when is the app's. */
    val letters: Int get() = hers.codePointCount(0, hers.length)
    /** How they begin, without a line that is empty. */
    val beginning: String get() = lines.drop(1).filter { it.isNotBlank() }.take(2).joinToString("\n")
    private val hers: String get() = lines.drop(1).joinToString("\n")

    /** With what the person says to it, [own]. Null: they say nothing that can be seen, and then these words alone would be the order. */
    fun message(own: String): String? = own.trim().takeIf { TalkText.clean(it).isNotBlank() }?.let { whole(it) }

    /** So many bytes more than one message can have. Zero or less: it goes. */
    fun over(own: String): Int = whole(own.trim()).encodeToByteArray().size - MOST

    /** So many letters at the end of [own] have no room. */
    fun tooMany(own: String): Int {
        var rest = over(own)
        return own.trim().codePoints().toArray().reversed().takeWhile { sign -> (rest > 0).also { rest -= String(Character.toChars(sign)).encodeToByteArray().size } }.size
    }

    /** As they lie in a note while the person writes. [read] makes both of it again. */
    fun noted(draft: String): String = whole(draft)

    /** There is room for a sentence of the person too. */
    val fits: Boolean get() = over("") <= -OWN

    // The empty line ends the quotation: behind it a ">" of the person is their own.
    private fun whole(own: String) = "$head\n$marked\n\n$own"

    /** A message, taken apart again. [before]: what stood over it. In a talk the computer has put it there. */
    class Read(val before: String, val words: WordsOfAnother, val own: String) {
        /** Nothing would be lost if it became a card and a line in the field again. In a note [before] can only be the person's. */
        val isAllThere: Boolean get() = before.isBlank() && isClean
        /** The app writes nothing else. Letters from outside can have the same shape, and with signs that nobody sees they stay letters. */
        private val isClean get() = words.plain.let { TalkText.fileToCopy(it) == it }
    }

    companion object {
        /** Bytes of one message, as the computer counts them (server/kovan_app/say.py). */
        const val MOST = 16_384
        /** So many of them are kept for the person. */
        const val OWN = 1_000
        private const val MARK = ">"

        /** Claude Code may read the file whose name stands behind such a sign, also in the middle of a message. In the address of a mail a letter stands before it. */
        private val namesAFile = Regex("(?<![\\p{L}\\p{M}\\p{N}])[@＠](?=\\S)")

        /**
         * [words] of the agent [name], who wrote them [at] this time. Null: nothing can be seen in them. The order counts: what is cleaned
         * can be another line or another word than before, so the signs are the last to come.
         */
        fun of(head: String, name: String, at: String, words: String): WordsOfAnother? {
            val written = TalkText.plainEnds(words)
            val seen = TalkText.fileToCopy(written)
            if (seen.isBlank()) return null
            val who = TalkText.seen(name)
            val all = (if (who.isEmpty()) "$at:" else "$who, $at:") + "\n" + seen.trim('\n')
            return WordsOfAnother(head, all.replace(namesAFile, "$0 ").split('\n'), changed(written, seen), namesAFile.findAll(seen).count())
        }

        /** Each sign has become one sign. */
        private fun changed(before: String, now: String): Int {
            val (old, new) = before.codePoints().toArray() to now.codePoints().toArray()
            return old.indices.count { old[it] != new[it] }
        }

        /**
         * A message that came back, or that stands in a talk. [heads]: in each language of the app. Null: there is none of them in it. The
         * sign alone says nothing, for people quote too. One with the head of an older version is not found, and stays letters. [isDraft]:
         * out of a note, where the person has not ended their line, and each blank of it is theirs.
         */
        fun read(message: String, heads: Collection<String>, isDraft: Boolean = false): Read? {
            val all = message.split('\n')
            val at = all.indexOfFirst { it in heads }
            if (at < 0) return null
            val marked = all.drop(at + 1).takeWhile { it.startsWith(MARK) }
            if (marked.isEmpty()) return null
            val own = all.drop(at + 1 + marked.size).joinToString("\n")
            return Read(all.take(at).joinToString("\n"), WordsOfAnother(all[at], marked.map { it.removePrefix(MARK).removePrefix(" ") }), if (isDraft) own.removePrefix("\n") else own.trim())
        }
    }
}
