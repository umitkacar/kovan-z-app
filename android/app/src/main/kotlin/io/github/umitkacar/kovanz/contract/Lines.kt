package io.github.umitkacar.kovanz.contract

import org.json.JSONArray

/**
 * What stood in a terminal at one moment: the answer to `GET /v2/lines`. It is read whole or not at all, because a search says
 * what is not there. The search is this phone's: what a person looks for does not go to the computer.
 */
data class Lines(
    /** Oldest first, as they came: clean them before they are shown. */
    val lines: List<String>,
    /** There are older ones, so a search has not seen all. */
    val hasMore: Boolean,
    /** Her program keeps nothing that scrolls away: this is the present screen, and older lines are not to be had here. */
    val isScreenOnly: Boolean,
    val atMs: Long,
) {
    companion object {
        fun of(reply: Reply): Lines = reply.data.let { data ->
            val lines = data.opt("lines") as? JSONArray ?: throw NotTheContract("lines")
            fun yesOrNo(name: String) = data.opt(name) as? Boolean ?: throw NotTheContract(name)
            Lines(List(lines.length()) { lines.opt(it) as? String ?: throw NotTheContract("a line") }, yesOrNo("more"), yesOrNo("alternate"), reply.body.needNumber("captured_ms"))
        }
    }
}
