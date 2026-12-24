package io.github.umitkacar.kovanz.outside

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * The last [Word] of each computer, written down so that it can be shown while the app is closed. An entry is known by the name of the
 * key of its pairing, as in the alerts: a new pairing with the same computer has none. With a door no number stands here. The app and
 * the listening service each make one of these, so they share one lock. Reads and writes files.
 */
class Words(private val kept: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences("outside", Context.MODE_PRIVATE))

    /** The app has a door. It stands in the same file as the numbers, so that one writing takes them away and keeps new ones out. */
    val isClosed: Boolean get() = kept.getBoolean(DOOR, false)

    /**
     * To be called before a door is written down and after one is taken away, and at each start of the app: whatever ends between the
     * two, no number lies behind a door.
     */
    fun door(isThere: Boolean) = synchronized(lock) { if (isThere != isClosed) kept.edit(commit = true) { if (isThere) { clear(); putBoolean(DOOR, true) } else remove(DOOR) } }

    fun all(): Map<String, Word> = kept.all.mapNotNull { (pairing, text) -> (text as? String)?.let(::word)?.let { pairing to it } }.toMap()

    /** False: it changes nothing. It is older than what stands there, or it was read and there is a door: only what was heard passes that, as in the notice of the alerts. */
    fun put(pairing: String, word: Word): Boolean = synchronized(lock) {
        if (isClosed && word.working != null) return false
        val before = one(pairing)
        if (before != null && before.at.start == word.at.start && before.at.ticksMs > word.at.ticksMs) return false
        write(pairing, word.after(before))
        true
    }

    /** The computer does not answer. What it said before stays, with its time. */
    fun silent(pairing: String): Unit = synchronized(lock) { one(pairing)?.takeIf { it.answers }?.let { write(pairing, it.silent()) } }

    /** The computer does not know this phone any more. None of its numbers stays. */
    fun off(pairing: String, at: Moment) = synchronized(lock) { write(pairing, Word(null, null, at, Word.State.OFF)) }

    /** What belongs to no pairing goes. */
    fun sweep(pairings: Set<String>) = synchronized(lock) { kept.edit(commit = true) { for (gone in kept.all.keys - pairings - DOOR) remove(gone) } }

    private fun one(pairing: String) = kept.getString(pairing, null)?.let(::word)

    private fun write(pairing: String, word: Word) = kept.edit(commit = true) {
        putString(pairing, listOf(word.state.name, word.waiting ?: NOBODY_SAYS, word.working ?: NOBODY_SAYS, word.at.wallMs, word.at.ticksMs, word.at.start, word.failed).joinToString(" "))
    }

    /** Null: damaged, and so as if it had never been read. */
    private fun word(text: String): Word? {
        val parts = text.split(' ')
        // An app before this one wrote six.
        if (parts.size !in 6..7) return null
        val state = Word.State.entries.find { it.name == parts[0] } ?: return null
        val numbers = parts.drop(1).map { if (it == NOBODY_SAYS) null else it.toLongOrNull() ?: return null }
        if (numbers.take(2).any { it != null && it !in 0..Int.MAX_VALUE }) return null
        val (waiting, working, wall, ticks, start) = numbers
        val failed = if (numbers.size < 6) 0L else numbers[5]?.takeIf { it in 0..Int.MAX_VALUE } ?: return null
        return Word(waiting?.toInt(), working?.toInt(), Moment(wall ?: return null, ticks ?: return null, start?.toInt() ?: return null), state, failed.toInt())
    }

    private companion object {
        const val NOBODY_SAYS = "-"
        const val DOOR = "door"
        val lock = Any()
    }
}
