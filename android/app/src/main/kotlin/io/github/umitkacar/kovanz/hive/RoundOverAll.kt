package io.github.umitkacar.kovanz.hive

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.link.There

/**
 * The way of the person through everybody who needs them, over all their computers: one computer after the other, to its end, and never to and fro.
 * On each of them the [Round] leads. Before each stands a page without any question. It decides nothing, goes on only by a tap, and lives in memory alone.
 */
class RoundOverAll(/** A clock that only goes on, also while the phone sleeps. */ private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    sealed interface Place {
        val computer: String
        data class On(override val computer: String) : Place
        /** On the page before it. Only what was asked for from [sinceMs] on says anything there. */
        data class Before(override val computer: String, val sinceMs: Long) : Place
    }

    /** What the page before a computer says of it. */
    sealed interface Word {
        data object Asking : Word
        /** [many] need the person. With [doubts] more nothing is the matter but that something of the person may not have arrived. */
        data class Some(val many: Int, val doubts: Int = 0) : Word
        /** Somebody was quicker, and everything there was read. */
        data object Nobody : Word
        /** Nobody who has a page, and somebody may wait there all the same. */
        data object Perhaps : Word
        data object Silent : Word
        /** It has something to tell first. */
        data object Unclear : Word
    }

    /** What the end of the round may say. */
    sealed interface End {
        /** The others are asked once more: that nobody waits has to be of now. */
        data object Asking : End
        data object All : End
        data class Open(val seen: Int, val of: Int, val rest: List<Pair<String, There>>) : End
    }

    /** What is on its way here, and would be broken off with the line of this computer. */
    enum class Held { ANSWER, FILES, OTHERS }

    /** One of them. [of]: which answer, or which of the others. Each has its own time. */
    data class OnItsWay(val held: Held, val of: Any? = null)

    /**
     * One that the person was on. So many are still counted there, and there is nothing to go to: whoever [asks] and has no page, and those that have [failed]
     * and were looked at, or have no page either. [isOnPages]: nothing else waited there, and that was certain.
     */
    private class Visit(val left: Round.Left, val asks: Int, val failed: Int, val isOnPages: Boolean) {
        /** Somebody has come since. A question in the place of an error is one more, though the number is the same. */
        fun hasMore(there: There.Some) = there.many - there.failed > asks || there.failed > failed
    }

    /** Null: there is no round over several computers. */
    var place by mutableStateOf<Place?>(null)
        private set
    /** In the order in which they were left. */
    private var visits by mutableStateOf(emptyMap<String, Visit>())
    private var endsSinceMs by mutableStateOf<Long?>(null)
    /** The first one of the computer that has just come. The page before it stays until the hive stands at her: what was open there before never shows. */
    var leadsTo by mutableStateOf<Pair<Session, Pane>?>(null)
        private set
    private var heldSinceMs = emptyMap<OnItsWay, Long>()
    /** Where in the window the button of the row stood when it was seen last. The next one has the same place. */
    internal var buttonAt: Rect? = null

    fun begin(here: String) {
        // The hive may have waited for something already, and its time goes on.
        val since = heldSinceMs
        stop()
        heldSinceMs = since
        place = Place.On(here)
    }

    fun stop() {
        place = null
        visits = emptyMap()
        endsSinceMs = null
        leadsTo = null
        heldSinceMs = emptyMap()
    }

    fun arrived() { leadsTo = null }

    /** Which of [those] the change waits for. For an answer no longer than [HOLDS_MS] from its own beginning: then nobody knows whether it arrived. Files can be taken away by the person. */
    fun holds(those: Set<OnItsWay>): Held? {
        heldSinceMs = those.associateWith { heldSinceMs[it] ?: nowMs() }
        return those.filter { it.held == Held.FILES || nowMs() - heldSinceMs.getValue(it) < HOLDS_MS }.minOfOrNull { it.held }
    }

    /** Which one this is on the way, of so many. */
    fun step(others: Int): Pair<Int, Int> = (visits.keys - place?.computer).size + 1 to others + 1

    /** Where it goes from here. First the ones that were not visited, in the order of the list, then those where somebody was put off, is in doubt or has come since. */
    fun next(others: List<Pair<String, There>>): String? {
        val known = others.toMap()
        return others.firstOrNull { (id, there) -> id !in visits && there is There.Some }?.first
            ?: visits.entries.firstOrNull { (id, visit) -> known[id]?.let { it is There.Some && visit.hasMore(it) || visit.left.doubts.isNotEmpty() && it.hasAnswered } == true }?.key
    }

    /**
     * By a tap: [to] is the one whose name stood there. What is in doubt goes along, for the room of an agent goes with its computer.
     * False: that one is not the next any more, and nothing has changed.
     */
    fun leave(to: String, round: Round, reading: HiveReading, others: List<Pair<String, There>>, mine: Round.Mine = Round.Mine()): Boolean {
        val from = (place as? Place.On)?.computer ?: return false
        if (to == from || next(others) != to) return false
        visits = visits - from + (from to visit(round.leave(mine), reading))
        goesTo(to)
        return true
    }

    /** From the page before a computer to the next one: nobody waits there, or it does not answer. One that was silent was not visited, and comes when it answers. */
    fun pass(to: String, reading: HiveReading, others: List<Pair<String, There>>): Boolean {
        val from = (place as? Place.Before)?.computer ?: return false
        if (to == from || next(others.filter { it.first != from }) != to) return false
        passes(from, reading)
        goesTo(to)
        return true
    }

    private fun passes(from: String, reading: HiveReading) {
        if (word(reading) == Word.Nobody || word(reading) == Word.Perhaps) visits = visits - from + (from to visit(Round.Left(visits[from]?.left?.looked.orEmpty()), reading))
    }

    private fun visit(left: Round.Left, reading: HiveReading): Visit {
        val (failed, asks) = HiveCall.waiting(reading.sessions).map { it.second }.filter { it.reach?.agent == null }.partition { it.hasFailed }
        return Visit(left, asks.size, failed.size + Round.waiting(reading).count { it.need == Round.Need.FAILED && it in left.looked }, asks.isEmpty() && failed.isEmpty() && Round.isOnPages(reading))
    }

    private fun goesTo(to: String) {
        endsSinceMs = null
        leadsTo = null
        heldSinceMs = emptyMap()
        place = Place.Before(to, nowMs())
    }

    /** The person was away on the page before a computer, or at the end: what was read before says nothing any more. */
    fun comesBack() {
        (place as? Place.Before)?.let { place = it.copy(sinceMs = nowMs()) }
        if (endsSinceMs != null) endsSinceMs = nowMs()
    }

    /** [reading]: of the computer that is open, which has to be the one of the page. Null: the person is not on such a page. */
    fun word(reading: HiveReading): Word? {
        val before = place as? Place.Before ?: return null
        if (reading.link == HiveReading.Link.OFF) return Word.Unclear
        val beganMs = reading.beganMs?.takeIf { it >= before.sinceMs }
        // One lost call is no silence: what was read here a moment ago still counts.
        if (beganMs == null || nowMs() - beganMs > LAST_WORD_MS) return when {
            // Another page has lain over this one for a while, and nobody has asked meanwhile.
            beganMs != null && reading.link == HiveReading.Link.LIVE || nowMs() - before.sinceMs < PATIENCE_MS -> Word.Asking
            reading.link == HiveReading.Link.FAILING -> Word.Unclear
            else -> Word.Silent
        }
        val (doubts, need) = Round.stops(reading, visits[before.computer]?.left ?: Round.Left()).partition { it.need == null }
        val hasNoPage = HiveCall.waiting(reading.sessions).any { (_, pane) -> pane.reach?.agent == null }
        return if (need.size + doubts.size > 0) Word.Some(need.size, doubts.size) else if (hasNoPage || !Round.isOnPages(reading)) Word.Perhaps else Word.Nobody
    }

    /** By a tap on that page. Null: nobody is there to go to, and nothing has changed. */
    fun goOn(round: Round, reading: HiveReading): Pair<Session, Pane>? {
        if (word(reading) !is Word.Some) return null
        val here = checkNotNull(place).computer
        val first = round.begin(reading, visits[here]?.left ?: Round.Left()) ?: return null
        place = Place.On(here)
        leadsTo = first
        return first
    }

    /** Nobody is left here and nobody comes next. From now on the others are asked once more. */
    fun nears(isIt: Boolean) {
        if (!isIt) endsSinceMs = null else if (endsSinceMs == null && place != null) endsSinceMs = nowMs()
    }

    /** [others]: what is known of them by answers that were asked for since then. Null: it is not at its end. */
    fun end(others: (sinceMs: Long) -> List<Pair<String, There>>): End? {
        val all = others(endsSinceMs ?: return null)
        if (all.any { it.second == There.Unknown }) return End.Asking
        val rest = rest(all)
        return if (rest.isEmpty()) End.All else End.Open(all.size + 1 - rest.size, all.size + 1, rest)
    }

    /** Those of which nobody can say that nothing waits there any more. */
    fun rest(others: List<Pair<String, There>>): List<Pair<String, There>> = others.mapNotNull { (id, there) ->
        val visit = visits[id]
        when {
            there == There.Nobody -> null
            there is There.Some && there.isWhole && visit != null && visit.isOnPages && visit.left.doubts.isEmpty() && !visit.hasMore(there) -> null
            else -> id to there
        }
    }

    companion object {
        /** So long as for a touch on an alert. */
        const val PATIENCE_MS = 12_000L
        /** A line that says nothing holds nobody for good. */
        const val HOLDS_MS = 30_000L

        private val There.hasAnswered: Boolean get() = this is There.Some || this == There.Nobody || this == There.Perhaps

        /** How many need the person, and on how many computers. */
        data class Needed(val agents: Int, val computers: Int)

        /** [here]: so many on the open one. Null: there is nothing to go through. One agent alone on another computer is worth the way. */
        fun needed(here: Int, others: List<There>): Needed? {
            val there = others.filterIsInstance<There.Some>()
            val all = Needed(here + there.sumOf { it.many }, there.size + if (here > 0) 1 else 0)
            return all.takeIf { it.agents >= Round.FROM || there.isNotEmpty() }
        }
    }
}

/** What the pages of the open computer need of the way over all of them. */
class RoundFurther(
    val all: RoundOverAll, /** The open computer. */ val here: String,
    /** The others in the order of the list, with who waits there. Without a moment: as far as that is not too old. */ val there: (sinceMs: Long?) -> List<Pair<String, There>>,
    val name: (id: String) -> String, val held: () -> Set<RoundOverAll.OnItsWay>,
    /** To another computer. What is in doubt is asked for in the step of the change, and not at the tap. */ val goes: (to: String, mine: () -> Round.Mine) -> Unit,
    /** Writes down what stands in the fields of this computer. False: the disk does not have all of it. */ val keeps: () -> Boolean,
    /** Asks the others now. */ val asks: suspend () -> Unit,
)
