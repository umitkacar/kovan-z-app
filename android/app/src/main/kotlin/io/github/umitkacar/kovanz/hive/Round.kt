package io.github.umitkacar.kovanz.hive

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session

/**
 * The person goes through everybody who needs them, one after the other, each on her own page. It leads and decides nothing: it never goes on
 * by itself, and nothing is sent by it. The order is that of the beginning, and whoever comes later stands behind. It lives in memory alone.
 */
class Round {
    enum class Need { ASKS, FAILED, DONE }

    /** She is her pin and process: another program in her pane is somebody else. */
    data class Stop(val agent: AgentId, /** Null: she needs nothing any more. */ val need: Need?, /** Tells one end of hers from the next. */ private val doneMs: Long? = null, /** Something of mine is not certain there, whatever she herself needs. */ val isInDoubt: Boolean = false)

    /** What the person did on the page that they leave. */
    data class Mine(/** An answer or a message that is not certain. */ val isInDoubt: Boolean = false, /** The computer has taken the answer to her question. */ val isAnswered: Boolean = false, /** A message went to her from there. */ val hasWritten: Boolean = false)

    /** What is still to be known of a computer when the person goes to another one: whom they have looked at, and where something of theirs is in doubt. */
    data class Left(val looked: Set<Stop> = emptySet(), val doubts: List<AgentId> = emptyList())

    /** Whose page stands before the person. Null: there is no round. */
    var here by mutableStateOf<Stop?>(null)
        private set
    private var line by mutableStateOf(emptyList<Stop>())
    /** An error or an end that was looked at. It stands there for hours, and one look is enough. */
    private var passed by mutableStateOf(emptySet<Stop>())
    /** They were put off or are in doubt, and come once more. */
    private var again by mutableStateOf(emptySet<AgentId>())
    /** The person has spoken to her in her terminal since her page came. */
    private var hasEntered = false

    /** She asks still, for all that is known. */
    val isAsked: Boolean get() = here?.need == Need.ASKS

    /** Those who are still to come and can be opened now. */
    fun coming(reading: HiveReading): List<Pair<Session, Pane>> = reading.known().let { there -> line.mapNotNull { there[it.agent] } }

    /** Whoever comes next here was put off before. */
    fun comesAgain(reading: HiveReading): Boolean = coming(reading).firstOrNull()?.second?.reach?.agent in again

    /**
     * Nothing else waits for the person, and that is certain: everything was read, the computer knows who is in each pane, and the Inbox has
     * nothing that no page of the round shows. [line] alone does not say it: a reading is drawn once before it is heard.
     */
    fun isWhole(reading: HiveReading): Boolean {
        return reading.link == HiveReading.Link.LIVE && line.isEmpty() && waiting(reading).all { it == here || it in passed } &&
            isOnPages(reading, passed.map { it.agent } + listOfNotNull(here?.agent))
    }

    /** [left]: the person was here before, in this same way over all computers. Null: nobody needs the person. */
    fun begin(reading: HiveReading, left: Left = Left()): Pair<Session, Pane>? {
        val found = stops(reading, left)
        passed = left.looked
        again = emptySet()
        hasEntered = false
        here = found.firstOrNull()?.copy(isInDoubt = false)
        line = found.drop(1)
        return here?.let { reading.known()[it.agent] }
    }

    /** Enter went to her terminal. That counts as a message, but whoever only reads there has said nothing. */
    fun entered(agent: AgentId) { if (agent == here?.agent) hasEntered = true }

    fun end() { here = null; line = emptyList(); passed = emptySet(); again = emptySet() }

    /** The person goes to another computer. Who is only put off waits there still, and the computer says so itself. */
    fun leave(mine: Mine = Mine()): Left {
        here?.let { lays(it, mine) }
        return Left(passed, line.filter { it.isInDoubt }.map { it.agent }).also { end() }
    }

    /** An old reading says nothing about who waits, and one with a hole nothing about whoever is not in it. */
    fun hears(reading: HiveReading) {
        val left = here ?: return
        if (reading.link != HiveReading.Link.LIVE) return
        val found = waiting(reading)
        val now = found.associateBy { it.agent }
        val there = reading.known()
        fun isThrough(agent: AgentId) = agent !in now && (agent in there || reading.isWithout(agent))
        here = now[left.agent] ?: if (isThrough(left.agent)) left.copy(need = null) else left
        // A doubt can only be looked at while she is there.
        val still = line.filter { !isThrough(it.agent) || it.isInDoubt && it.agent in there }.map { now[it.agent]?.copy(isInDoubt = it.isInDoubt) ?: it }
        passed = passed.filter { it in found || !isThrough(it.agent) }.toSet()
        val known = still.map { it.agent }.toSet() + left.agent
        line = still + found.filter { it.agent !in known && it !in passed }
        again = again.filter { one -> still.any { it.agent == one } }.toSet()
    }

    /**
     * By the tap of the person, and only so: [to] is the one whose name stood on the row. Whoever still asks, or where something is in doubt, comes once
     * more behind the others, but not she whose question is answered. Null: that one is not the next any more, and nothing has changed.
     */
    fun goOn(reading: HiveReading, to: AgentId, mine: Mine = Mine()): Pair<Session, Pane>? {
        val left = here ?: return null
        val there = reading.known()
        val next = line.firstOrNull { it.agent in there }?.takeIf { it.agent == to } ?: return null
        line = line - next
        again = again - next.agent
        lays(left, mine)
        here = next.copy(isInDoubt = false)
        return there[next.agent]
    }

    /** What becomes of the one that the person leaves. */
    private fun lays(left: Stop, mine: Mine) {
        val comesAgain = mine.isInDoubt || left.need == Need.ASKS && !mine.isAnswered
        // Her next question would look the same here, and so would the next error behind a message: what is answered is not remembered.
        if (!comesAgain && left.need != Need.ASKS && !mine.hasWritten && !hasEntered) passed = passed + left
        hasEntered = false
        if (!comesAgain) return
        line = line + left.copy(isInDoubt = mine.isInDoubt)
        again = again + left.agent
    }

    companion object {
        /** With fewer there is nothing to go through. */
        const val FROM = 2

        /** Everybody who needs the person and can be opened: first whoever asks, then the errors, then the ends that nobody has seen. Among those of one kind the longest wait comes first. */
        fun waiting(reading: HiveReading): List<Stop> {
            val ages = reading.inbox?.items.orEmpty().filter { it.isPane }.associate { (it.session to it.id) to reading.age(it) }
            return reading.sessions.filterNot { it.isUnavailable }.flatMap { session -> session.panes.mapNotNull { pane -> reading.stop(pane)?.let { it to ages[session.name to pane.id] } } }
                .sortedWith(compareBy<Pair<Stop, Long?>> { it.first.need }.thenByDescending { it.second ?: -1L }).map { it.first }.distinctBy { it.agent }
        }

        /** Everything was read, the computer knows who is in each pane, and whatever waits in the Inbox is on the page of one of [those]. A handoff is on none. */
        fun isOnPages(reading: HiveReading, those: List<AgentId> = waiting(reading).map { it.agent }): Boolean {
            val inbox = reading.inbox ?: return false
            return inbox.isComplete && inbox.calls.all { it.isPane && !it.needsReview && reading.page(it)?.second?.reach?.agent in those } &&
                HiveCall.isWhole(reading.sessions) && reading.sessions.all { session -> session.panes.none { it.isAgent && it.reach?.agent == null } }
        }

        /** As [waiting], without those that were looked at in an earlier visit, and with those where something is in doubt since then. */
        fun stops(reading: HiveReading, left: Left): List<Stop> {
            val found = waiting(reading).filter { it !in left.looked }
            val there = reading.known()
            return found.map { it.copy(isInDoubt = it.agent in left.doubts) } + left.doubts.filter { one -> one in there && found.none { it.agent == one } }.map { Stop(it, need = null, isInDoubt = true) }
        }

        private fun HiveReading.stop(pane: Pane): Stop? {
            val agent = pane.reach?.agent ?: return null
            return when {
                pane.hasFailed && pane.waits -> Stop(agent, Need.FAILED, pane.reach.doneMs)
                pane.waits -> Stop(agent, Need.ASKS)
                seen.isNews(pane) -> Stop(agent, Need.DONE, pane.reach.doneMs)
                else -> null
            }
        }

        private fun HiveReading.known(): Map<AgentId, Pair<Session, Pane>> =
            sessions.filterNot { it.isUnavailable }.flatMap { session -> session.panes.mapNotNull { pane -> pane.reach?.agent?.let { it to (session to pane) } } }.toMap()

        /** She has ended: every session was read, and in no pane of hers the program is a doubt. */
        internal fun HiveReading.isWithout(agent: AgentId): Boolean = sessions.none { session -> session.isUnavailable || session.panes.any { it.reach?.pin == agent.pin && it.reach.agent == null } }
    }
}
