package io.github.umitkacar.kovanz.outside

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/** A moment on both clocks of the phone: the one on the wall, which anybody can turn, and the one that only goes on and begins anew with each start. */
data class Moment(val wallMs: Long, val ticksMs: Long, /** Which start of the phone this is. Below zero: the phone does not say it. */ val start: Int) {
    /** How long before [now] it was. Null: nobody can say it, because the clock on the wall was turned back over a start of the phone. */
    fun ageMs(now: Moment): Long? = (if (start >= 0 && start == now.start) now.ticksMs - ticksMs else now.wallMs - wallMs).takeIf { it >= 0 }

    companion object {
        fun now(context: Context) = Moment(System.currentTimeMillis(), SystemClock.elapsedRealtime(), Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1))
    }
}

/** What is known of one computer outside the app: numbers and a time. No name, no question, no folder and no address. */
data class Word(
    /** Null: at least one. Who only listens hears no number. */ val waiting: Int?,
    /** Null: nobody has said it. */ val working: Int?,
    val at: Moment, val state: State = State.ANSWERS,
    /** How many of those who waited at the last reading had not asked: their turn had failed. Who only listens hears nothing of them. */ val failed: Int = 0,
) {
    enum class State { ANSWERS, /** It answers, and does not know of everybody what they do. */ PARTLY, /** The numbers are those of before. */ SILENT, /** They are, and they were not of everybody. */ SILENT_PARTLY, /** The computer has taken this phone off its list. */ OFF }

    val answers: Boolean get() = state == State.ANSWERS || state == State.PARTLY
    private val isPartly: Boolean get() = state == State.PARTLY || state == State.SILENT_PARTLY

    /** The computer does not answer any more. What was known of it, and what was not, stays. */
    internal fun silent() = copy(state = if (isPartly) State.SILENT_PARTLY else State.SILENT)

    /**
     * What stands there after this word when [before] stood there. The digit of the listening line speaks of questions alone, so a
     * "nobody" from there is no word about a turn that had failed, nor about what could not be read: both stay, as old as that reading.
     */
    internal fun after(before: Word?): Word = when {
        // Read anew, or off the list: nothing of before stays.
        before == null || working != null || state == State.OFF -> this
        before.failed == 0 && !before.isPartly -> this
        waiting == null -> copy(state = if (before.isPartly) State.PARTLY else state, failed = before.failed)
        // Somebody was heard to wait in between, and how old that reading is stands nowhere any more. No number then, and no comfort.
        before.working == null -> copy(state = State.PARTLY, failed = before.failed)
        else -> before.copy(waiting = before.failed, state = if (before.isPartly) State.PARTLY else State.ANSWERS)
    }

    companion object {
        fun read(waiting: Int, working: Int, at: Moment, isWhole: Boolean = true, failed: Int = 0) = Word(waiting, working, at, if (isWhole) State.ANSWERS else State.PARTLY, failed)
        fun heard(somebodyWaits: Boolean, at: Moment) = Word(if (somebodyWaits) null else 0, null, at)
    }
}

/** What can be said outside the app now, about all computers together. A number never comes without its age. */
sealed interface Outside {
    data object Unpaired : Outside

    /** Nothing that still counts. [wallMs]: when it was read last, if anybody can say it. */
    data class LongAgo(val wallMs: Long?) : Outside

    /** The app has a door: no number, and only that somebody waits, which the notice of the alerts says too. */
    data class Closed(/** How old that word is. Null: nobody was heard to wait. */ val heardMs: Long?) : Outside

    data class Known(
        /** Null: at least one. */ val waiting: Int?,
        /** Null: it was heard and not read. */ val working: Int?,
        /** That of the oldest part. */ val ageMs: Long,
        /** No computer answers: the numbers are those of before. */ val isSilent: Boolean,
        /** Computers that are not in the numbers. */ val notCounted: Int,
        /** Every computer that knows this phone is in the numbers, and knows of everybody what they do. Only then a zero says that nobody waits. */ val isWhole: Boolean = true,
    ) : Outside

    companion object {
        /** After that a number says nothing any more. */
        const val COUNTS_MS = 60 * 60_000L
        /** A comfort grows old sooner than an alarm: after that "nobody" is said of then, and not of now. */
        const val COMFORTS_MS = 10 * 60_000L

        /** [words]: by pairing. One of [pairings] without a word was never read. [isClosed]: the app has a door. */
        fun of(pairings: Collection<String>, words: Map<String, Word>, now: Moment, isClosed: Boolean = false): Outside {
            val all = pairings.map(words::get)
            if (all.all { it?.state == Word.State.OFF }) return Unpaired
            val aged = all.filterNotNull().filter { it.state != Word.State.OFF }.mapNotNull { word -> word.at.ageMs(now)?.let { word to it } }
            val counts = aged.filter { (_, age) -> age < COUNTS_MS }
            // Before anything with a number in it, whatever stands in the file.
            if (isClosed) return Closed(counts.filter { (word) -> word.answers && word.waiting == null }.minOfOrNull { it.second })
            if (counts.isEmpty()) return LongAgo(aged.minByOrNull { it.second }?.first?.at?.wallMs)
            val answers = counts.filter { (word) -> word.answers }
            val parts = answers.ifEmpty { counts }
            val isWhole = answers.count { (word) -> word.state == Word.State.ANSWERS } == all.count { it?.state != Word.State.OFF }
            return Known(sum(parts.map { it.first.waiting }), sum(parts.map { it.first.working }), parts.maxOf { it.second }, answers.isEmpty(), all.size - parts.size, isWhole)
        }

        /** Of a part that nobody knows, nobody knows the sum. */
        private fun sum(all: List<Int?>): Int? = if (null in all) null else all.filterNotNull().sum()
    }
}
