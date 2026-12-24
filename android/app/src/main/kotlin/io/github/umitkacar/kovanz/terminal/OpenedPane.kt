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

    /** What the head of the page shows. When an agent begins in a shell, the page does not take her face or her state. */
    val shown: Pane? = when {
        !isShell -> hers
        hers == null && place?.isAgent == true -> Pane(place.id, place.name, null, Pane.State.UNKNOWN, null, false, null, place.window)
        else -> place
    }
}
