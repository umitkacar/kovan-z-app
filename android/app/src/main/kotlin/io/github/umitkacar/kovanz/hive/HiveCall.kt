package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText

/** Who calls the person and what she asks: the one thing the hive says before anything else (HiveCall of the iPhone app). */
data class HiveCall(
    val session: String, val pane: String, val name: String,
    /** What she asks, in her own words. Null when nobody could read it; the terminal shows it. */
    val asks: String?,
    val question: Question?,
    /** Null: the computer is not certain which program runs there. */
    val agent: AgentId?,
    /** How many others wait too. */
    val others: Int,
    /** She asks nothing: her last turn has failed. */
    val hasFailed: Boolean = false,
) {
    companion object {
        /**
         * The call to show for a reading. Whoever is shown stays until she no longer waits, so that a question never changes under
         * the thumb because another agent began to wait as well. Whoever asks comes before a turn that has failed, also before one that is shown.
         *
         * [isSettling]: she got her answer a moment ago (Answering.settlesForMs). As long as the computer names no question she does not wait
         * anew: her card stays as it is, unless somebody else waits.
         */
        fun next(shown: HiveCall?, sessions: List<Session>, isSettling: (AgentId) -> Boolean = { false }): HiveCall? {
            val (settling, waiting) = waiting(sessions).partition { (_, pane) -> pane.reach?.let { !it.asks && it.agent?.let(isSettling) == true } == true && !pane.hasFailed }
            if (waiting.isEmpty()) return shown?.takeIf { !it.hasFailed && settling.any { (session, pane) -> session.id == it.session && pane.id == it.pane && pane.reach?.agent == it.agent } }?.copy(others = 0)
            val first = waiting.filterNot { (_, pane) -> pane.hasFailed }.ifEmpty { waiting }
            val (session, pane) = first.firstOrNull { (session, pane) -> session.id == shown?.session && pane.id == shown.pane } ?: first.firstOrNull() ?: return null
            val reach = pane.reach
            if (pane.hasFailed) return HiveCall(session.id, pane.id, session.labels.getValue(pane.id), null, null, reach?.agent, waiting.size - 1, hasFailed = true)
            return HiveCall(session.id, pane.id, session.labels.getValue(pane.id), reach?.question?.let { TalkText.cleanLine(it.title) } ?: lastQuestion(reach?.screen.orEmpty()),
                reach?.question, reach?.agent, waiting.size - 1)
        }

        /** Everybody who waits for the person, whether she asks or her last turn has failed. */
        fun waiting(sessions: List<Session>): List<Pair<Session, Pane>> = sessions.filterNot { it.isUnavailable }.flatMap { session ->
            session.panes.filter { it.waits }.map { session to it }
        }

        /** How many of them are said outside the hive. [story]: it still knows of whoever waited in a session that cannot be read now, and she is not lost. */
        fun count(sessions: List<Session>, story: HiveStory.Tally = HiveStory.Tally()): Int = maxOf(waiting(sessions).size, story.waiting)

        /** False: a session or an agent among them could not be read, so that nobody waits there is only what the others say. */
        fun isWhole(sessions: List<Session>): Boolean = sessions.none { one -> one.isUnavailable || one.panes.any { it.isAgent && !it.waits && it.state == Pane.State.UNKNOWN && !it.holdsDraft } }

        /** The last line of her screen that asks something. A guess would put words in her mouth, so without a question mark there is none. */
        private fun lastQuestion(screen: List<String>): String? = screen.asReversed().map { line -> TalkText.cleanLine(line).trim { it.isWhitespace() || it in '\u2500'..'\u257F' || it in "|>❯●*" } }
            .firstOrNull { it.length > 1 && it.endsWith('?') }
    }
}
