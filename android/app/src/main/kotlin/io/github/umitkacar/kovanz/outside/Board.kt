package io.github.umitkacar.kovanz.outside

import android.content.Context
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.link.Computers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * What the open app tells the outside: each new number at once, and the time of the last reading when the person leaves. For the main
 * thread; it writes on another one, in order. While no bee stands outside nothing is written.
 */
class Board(context: Context) {
    private val app = context.applicationContext
    private val words = Words(app)
    /** The last reading of each pairing, and what the outside knows of it. */
    private val last = mutableMapOf<String, Word>()
    private val told = mutableMapOf<String, Word>()

    /** [tally]: what the hive says of the same [sessions]. Who waits is counted by [HiveCall], for a turn that has failed waits too. */
    fun read(pairing: String, sessions: List<Session>, tally: HiveStory.Tally = HiveStory().read(sessions, 0).tally) =
        read(pairing, tally.copy(waiting = HiveCall.count(sessions, tally)), HiveCall.isWhole(sessions), HiveCall.waiting(sessions).count { (_, pane) -> pane.hasFailed })

    internal fun read(pairing: String, tally: HiveStory.Tally, isWhole: Boolean = true, failed: Int = 0) = says(pairing, Word.read(tally.waiting, tally.working, Moment.now(app), isWhole, failed))

    /** It does not answer, or not with a reading. What it said before keeps its time. */
    fun silent(pairing: String) {
        val before = last[pairing] ?: return later(app) { words.silent(pairing) }
        if (before.answers) says(pairing, before.silent())
    }

    fun off(pairing: String) { if (last[pairing]?.state != Word.State.OFF) says(pairing, Word(null, null, Moment.now(app), Word.State.OFF)) }

    private fun says(pairing: String, word: Word) {
        last[pairing] = word
        // Every three seconds the same number is no news.
        if (told[pairing]?.copy(at = word.at) != word) tells(pairing, word)
    }

    /** The person leaves the app: the numbers are as old as the last reading, and not as the last change. */
    fun leaves() { for ((pairing, word) in last) if (told[pairing] != word) tells(pairing, word) }

    private fun tells(pairing: String, word: Word) {
        if (!HomeBee.isWanted(app)) return
        told[pairing] = word
        later(app) { words.put(pairing, word) }
    }

    /** Whoever is not paired any more is not spoken of either. */
    fun pairingsChanged() { last.clear(); told.clear(); later(app) { Computers(app).keys()?.let(words::sweep) } }

    /** Here at once, and not later: the numbers go before the door is written down, and come only after it is taken away ([Words.door]). */
    fun door(isThere: Boolean) {
        if (words.isClosed == isThere) return
        last.clear()
        told.clear()
        words.door(isThere)
        later(app) {}
    }

    companion object {
        /** One after the other, and longer than any page: the app may be left in the same moment. */
        @OptIn(ExperimentalCoroutinesApi::class)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        /** Another one only for a test. */
        internal var later: (Context, () -> Unit) -> Unit = { context, write -> begin(context, write) }
        private fun begin(context: Context, write: () -> Unit): Job = scope.launch { write(); HomeBee.show(context) }

        /** The listening service has an answer: somebody waits there, or nobody. While the app is before the person it knows more than this one digit, but not sooner: where it has read nobody, somebody may have begun to wait since. Behind a door no reading is written down, so there this digit is all. */
        fun heard(context: Context, pairing: String, somebodyWaits: Boolean, isAppInFront: Boolean) {
            if (!HomeBee.isWanted(context)) return
            val word = Word.heard(somebodyWaits, Moment.now(context))
            later(context) {
                val words = Words(context)
                if (!isAppInFront || words.isClosed || somebodyWaits && words.all()[pairing]?.run { answers && waiting != 0 } != true) words.put(pairing, word)
            }
        }

        /** Nobody listens there any more. */
        fun unheard(context: Context, pairing: String, isAppInFront: Boolean) { if (!isAppInFront && HomeBee.isWanted(context)) later(context) { Words(context).silent(pairing) } }
    }
}
