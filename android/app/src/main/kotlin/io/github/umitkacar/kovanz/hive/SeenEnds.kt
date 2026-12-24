package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import org.json.JSONArray
import org.json.JSONException

/**
 * Which ends the person has seen on one computer (SeenEnds of the iPhone app). An agent stays done until somebody gives her new work,
 * for days if need be; her end is news only once. The mark is the phone's and tells the computer nothing. In a doubt nobody has seen it.
 */
data class SeenEnds(/** The agent, and when she had her last word. The next end has another time, an earlier one too when the clock was set back. */ private val ends: Map<AgentId, Long> = emptyMap()) {
    fun holds(pane: Pane): Boolean = end(pane)?.let { (agent, atMs) -> ends[agent] == atMs } == true

    /** With the ends of [panes]. Those who are not there any more leave the book: it never grows beyond the hive. */
    fun with(panes: List<Pane>, among: List<Session>): SeenEnds {
        val new = panes.mapNotNull(::end).filter { (agent, atMs) -> ends[agent] != atMs }
        if (new.isEmpty()) return this
        // Who stands in no reading, or in one with a hole, may be there all the same.
        val isWhole = among.isNotEmpty() && among.none { it.isUnavailable }
        val there = among.flatMap { it.panes }.mapNotNull { end(it)?.first }.toSet()
        return SeenEnds(ends.filterKeys { !isWhole || it in there } + new)
    }

    /** As it is kept. */
    val written: String get() = JSONArray(ends.map { (agent, atMs) -> JSONArray(listOf(agent.pin, agent.process, atMs)) }).toString()

    companion object {
        /** A book that cannot be read is an empty one: then all of it is news again. */
        fun read(written: String): SeenEnds = try {
            val all = JSONArray(written)
            SeenEnds((0 until all.length()).associate { i -> all.getJSONArray(i).run { AgentId(getString(0), getString(1)) to getLong(2) } })
        } catch (_: JSONException) { SeenEnds() }

        /** Her end, when it can be known again. Without a time nobody could tell the next one from it, so it is never marked. */
        private fun end(pane: Pane): Pair<AgentId, Long>? {
            if (pane.state != Pane.State.DONE) return null
            return (pane.reach?.agent ?: return null) to (pane.reach.doneMs ?: return null)
        }
        fun canMark(pane: Pane): Boolean = end(pane) != null
    }
}
