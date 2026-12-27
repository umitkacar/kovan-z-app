package io.github.umitkacar.kovanz.terminal

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach

/** Shells and other programs are none. It decides the words, not the rights: only an agent is a she. */
val Pane.isAgent: Boolean get() = !agent.isNullOrEmpty()

/**
 * What a page may do with the pane that it was opened on, after each reading.
 *
 * The page of an agent belongs to her program. That of a plain shell belongs to the pane: `ls` in front is no end of it.
 */
class OpenedPane(opened: AgentId, pane: Pane?, isShell: Boolean) {
    private val place = pane?.takeIf { it.reach?.pin == opened.pin }

    /** The pane while the opened program is still in it. A reading without a certain program is a doubt and not an end:
     *  she stays, and nothing can be typed. Messages, answers and stops go by this one alone. */
    val hers: Pane? = place?.takeIf { it.reach?.agent == null || it.reach.agent == opened }

    /** Who may type in the terminal. Null: it closes. */
    val terminal: Reach? = (if (isShell) place else hers)?.reach

    /**
     * A key in the terminal may answer a question. No only when the computer has read that she asks nothing. Words that wait in her
     * field and a turn that failed say so for Claude Code alone, whose questions the computer hears from herself: over another program the
     * same words can stand while its question does. A shell asks nothing, but an agent may have begun in it.
     */
    val mayAsk: Boolean = (if (isShell) place else hers)?.let { pane ->
        pane.reach?.asks == true || pane.isAgent && (pane.state == Pane.State.BLOCKED || pane.state == Pane.State.UNKNOWN && !(pane.agent == CLAUDE_CODE && (pane.holdsDraft || pane.hasFailed)))
    } != false

    /** What the head of the page shows. When an agent begins in a shell, the page does not take her face or her state. */
    val shown: Pane? = when {
        !isShell -> hers
        hers == null && place?.isAgent == true -> Pane(place.id, place.name, null, Pane.State.UNKNOWN, null, false, null, place.window)
        else -> place
    }
}

/** KOVAN's word for it. */
internal const val CLAUDE_CODE = "claude"
