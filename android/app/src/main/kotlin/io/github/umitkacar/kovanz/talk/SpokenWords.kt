package io.github.umitkacar.kovanz.talk

/** Spoken words on their way into a field: what stood there stays, and what was heard comes behind it (SpokenWords of the iPhone app). */
data class SpokenWords(private val before: String, private val said: String = "", private val now: String = "") {
    /**
     * The recogniser says again and again what it has heard so far. After a pause it either goes on with the whole or begins anew:
     * both are taken, and nothing that was said gets lost or stands there twice.
     */
    fun hear(text: String, isPause: Boolean = false): SpokenWords {
        val heard = text.trim()
        if (heard.isEmpty()) return this
        val rest = if (said.isNotEmpty() && (heard == said || heard.startsWith("$said "))) heard.drop(said.length).trim() else heard
        return if (isPause) copy(said = join(said, rest), now = "") else copy(now = rest)
    }

    val hasWords get() = said.isNotEmpty() || now.isNotEmpty()

    /** What stands in the field now. */
    val draft get() = if (hasWords) join(before, join(said, now)) else before

    private fun join(a: String, b: String) = if (a.isEmpty() || b.isEmpty()) a + b else if (a.last().isWhitespace()) a + b else "$a $b"
}
