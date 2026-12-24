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
) {
    companion object {
        /**
         * The call to show for a reading. Whoever is shown stays until she no longer waits, so that a question never changes under
         * the thumb because another agent began to wait as well.
         */
        fun next(shown: HiveCall?, sessions: List<Session>): HiveCall? {
            val waiting = sessions.filterNot { it.isUnavailable }.flatMap { session ->
                session.panes.filter { it.isAgent && it.state == Pane.State.BLOCKED }.map { session to it }
            }
            val (session, pane) = waiting.firstOrNull { (session, pane) -> session.id == shown?.session && pane.id == shown.pane } ?: waiting.firstOrNull() ?: return null
            val reach = pane.reach
            return HiveCall(session.id, pane.id, session.labels.getValue(pane.id), reach?.question?.let { TalkText.cleanLine(it.title) } ?: lastQuestion(reach?.screen.orEmpty()),
                reach?.question, reach?.agent, waiting.size - 1)
        }

        /** The last line of her screen that asks something. A guess would put words in her mouth, so without a question mark there is none. */
        private fun lastQuestion(screen: List<String>): String? = screen.asReversed().map { line -> TalkText.cleanLine(line).trim { it.isWhitespace() || it in '\u2500'..'\u257F' || it in "|>❯●*" } }
            .firstOrNull { it.length > 1 && it.endsWith('?') }
    }
}
