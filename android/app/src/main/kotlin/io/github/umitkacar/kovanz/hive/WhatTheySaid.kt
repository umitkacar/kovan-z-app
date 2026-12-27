package io.github.umitkacar.kovanz.hive

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.several.LastWords
import io.github.umitkacar.kovanz.talk.TalkRead

/**
 * What the agents of all computers said at the ends that the person has not seen. Names and words of computers that are not open are here and
 * nowhere else in the app: in memory alone, while the page stands and the app is in front. For the main thread only.
 */
class WhatTheySaid(/** A clock that only goes on, also while the phone sleeps. */ private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    /** One end of one agent. The next one has another time. Without a time nobody can tell the two apart. */
    data class End(val agent: AgentId, val doneMs: Long?)

    sealed interface Words {
        /** They are asked for. */
        data object Asked : Words
        /** She stands behind the first [MOST], and the person can ask for them. */
        data object Later : Words
        data object Lost : Words
        /** Only her terminal has them. */
        data object NoTalk : Words
        /** Her talk is here from its beginning, and no word of hers is in it. */
        data object None : Words
        data class Said(val text: String, val isCut: Boolean, /** A mark stands in it, or its end is not here. */ val mayAsk: Boolean) : Words

        companion object {
            /** What she had said when she came to this [end]. A message to her that came later has begun another turn, and what she says in that one is not of this end. */
            fun of(read: TalkRead, end: End): Words {
                val page = (read as? TalkRead.Page)?.page ?: return if (read == TalkRead.NoTalk) NoTalk else Lost
                val items = if (end.doneMs == null) page.items else page.items.takeWhile { it.who == TalkItem.Who.AGENT || it.atMs <= end.doneMs }.filter { it.atMs <= end.doneMs + APART_MS }
                val last = LastWords.of(TalkRead.Page(page.copy(items = items)))
                val text = last.text ?: return Lost
                // Without a word of hers here, one that came later may be the one of this end.
                return if (text.isBlank()) { if (page.items.any { it.who == TalkItem.Who.AGENT && !it.text.isNullOrBlank() }) Lost else None } else Said(text, isCut = items.any { it.id == last.id && it.isCut }, mayAsk = last.isQuestion)
            }
        }
    }

    data class One(val end: End, val session: String, val name: String, val words: Words, /** She waits for the person by now. */ val needsYou: Boolean = false, /** She has finished once more while her row stood here. */ val isAgain: Boolean = false, /** Long words, and the person has unfolded them. */ val isWhole: Boolean = false, /** She was not there when the person wanted to go to her. */ val isGone: Boolean = false, /** When her words came. */ internal val cameMs: Long? = null)

    /** What a computer has told since the page opened. */
    enum class Told { NOTHING_YET, ALL, /** Something there could not be read. */ A_PART, SILENT, /** It answers, and has something to tell first. */ UNCLEAR }

    /** [pairing]: a computer that is paired anew is another one. */
    data class Of(val pairing: String, val told: Told = Told.NOTHING_YET, val ones: List<One> = emptyList(), /** So many agents wait there for the person. */ val waiting: Int = 0, internal val there: Set<AgentId>? = null)

    /** In the order in which they stood when the page opened. Empty: there is no page. */
    var all by mutableStateOf(emptyList<Of>())
        private set
    /** By pairing: an answer counts when it was asked for from then on. */
    private var sinceMs = emptyMap<String, Long>()
    private var read = emptyList<Read>()
    /** By pairing: none of them is written twice, for the person may have taken that back in between. */
    private var taken by mutableStateOf(emptySet<Pair<String, End>>())
    /** To her, or without an [end] to whoever waits on this computer. */
    data class Way(val pairing: String, val end: End?)
    /** The person has tapped, and the app is on its way there. */
    var way by mutableStateOf<Way?>(null)
        private set
    fun goes(to: Way) { way = to }
    /** That way has come to its end. Another one may have begun meanwhile. */
    fun hasGone(to: Way) { if (way == to) way = null }

    fun begin(pairings: List<String>) {
        stop()
        sinceMs = pairings.associateWith { nowMs() }
        all = pairings.map(::Of)
    }
    fun stop() {
        sinceMs = emptyMap()
        read = emptyList()
        taken = emptySet()
        way = null
        all = emptyList()
    }
    private fun change(pairing: String, to: (Of) -> Of) { all = all.map { if (it.pairing == pairing) to(it) else it } }
    private fun changeOne(pairing: String, end: End, to: (One) -> One) = change(pairing) { of -> of.copy(ones = of.ones.map { if (it.end == end) to(it) else it }) }
    private fun counts(pairing: String, beganMs: Long) = sinceMs[pairing]?.let { beganMs >= it } == true

    /** The app has left the front. What was read of the [others] goes at once, and they are asked anew. */
    fun leavesTheFront(others: Set<String>) {
        sinceMs = sinceMs.mapValues { (pairing, ms) -> if (pairing in others) nowMs() else ms }
        all = all.map { if (it.pairing in others) Of(it.pairing) else it }
    }
    /** An answer that was asked for at [beganMs]. One from before the page opened says nothing here. */
    fun hears(pairing: String, sessions: List<Session>, seen: SeenEnds, beganMs: Long) {
        if (!counts(pairing, beganMs)) return
        val panes = sessions.filterNot { it.isUnavailable }.flatMap { session -> session.panes.map { session to it } }
        val now = panes.mapNotNull { (_, pane) -> pane.reach?.agent?.let { it to pane } }.toMap()
        val ended = panes.filter { (_, pane) -> seen.isNews(pane) }
        val news = ended.mapNotNull { (session, pane) -> pane.reach?.agent?.let { One(End(it, pane.reach.doneMs), session.name, session.labels.getValue(pane.id), if (pane.reach.hasTalk) Words.Asked else Words.NoTalk) } }.distinctBy { it.end.agent }
        // Whoever has finished and cannot be named is not on the page, so it is not all.
        val isWhole = HiveCall.isWhole(sessions) && ended.none { (_, pane) -> pane.reach?.agent == null }
        change(pairing) { of ->
            val stay = of.ones.map { old ->
                val next = news.firstOrNull { it.end.agent == old.end.agent && it.end != old.end } ?: old
                // Without a time before, it may be the same end.
                val one = if (next === old) old else next.copy(words = if (old.words == Words.Later) old.words else next.words, isAgain = old.isAgain || old.end.doneMs != null)
                one.copy(needsYou = now[old.end.agent]?.waits ?: (old.needsYou && !isWhole), isGone = one.isGone && old.end.agent !in now)
            }
            val come = news.filter { one -> stay.none { it.end.agent == one.end.agent } }.sortedByDescending { it.end.doneMs ?: Long.MIN_VALUE }
            val room = (MOST - stay.size).coerceAtLeast(0)
            of.copy(told = if (isWhole) Told.ALL else Told.A_PART, waiting = HiveCall.count(sessions), there = SeenEnds.among(sessions),
                ones = stay + come.mapIndexed { i, one -> if (i >= room && one.words == Words.Asked) one.copy(words = Words.Later) else one })
        }
    }
    fun isSilent(pairing: String, beganMs: Long) { if (counts(pairing, beganMs)) change(pairing) { it.copy(told = Told.SILENT) } }
    fun isUnclear(pairing: String, beganMs: Long) { if (counts(pairing, beganMs)) change(pairing) { it.copy(told = Told.UNCLEAR) } }
    /** Whose words are to be asked for there, in the order of the page. */
    fun wanted(pairing: String): List<End> = all.firstOrNull { it.pairing == pairing }?.ones.orEmpty().filter { it.words == Words.Asked }.map { it.end }
    /** The person asks for the words of one that are not here. */
    fun shows(pairing: String, end: End) = changeOne(pairing, end) { if (it.words == Words.Later || it.words == Words.Lost) it.copy(words = Words.Asked) else it }
    fun unfolds(pairing: String, end: End) = changeOne(pairing, end) { it.copy(isWhole = true) }
    /** Her program does not run there any more. */
    fun isGone(pairing: String, end: End) = changeOne(pairing, end) { it.copy(isGone = true) }
    /** The person is here again: whoever could not be read is asked for once more. */
    fun asksAgain() { all = all.map { of -> of.copy(ones = of.ones.map { if (it.words == Words.Lost) it.copy(words = Words.Asked) else it }) } }
    /** Whoever is not among [pairings] any more was taken off or paired anew. */
    fun are(pairings: Set<String>) {
        sinceMs = sinceMs.filterKeys { it in pairings }
        if (all.any { it.pairing !in pairings }) all = all.filter { it.pairing in pairings }
    }
    /** Her talk, as it was asked for at this [end]. When she has finished again meanwhile, it is not of the end that stands here. */
    fun reads(pairing: String, end: End, read: TalkRead) = changeOne(pairing, end) { it.copy(words = Words.of(read, end), cameMs = nowMs()) }
    /** What the person has read on one computer. [there]: whoever has finished there, by the numbers of the computer alone. Null: something there could not be read. */
    class Read(val pairing: String, val ends: Map<AgentId, Long>, val there: Set<AgentId>?)

    /** The end of her words has stood on the glass for [MOMENT_MS]. */
    fun hasStood(pairing: String, end: End) = reads(pairing) { it.end == end && (it.words == Words.None || it.words is Words.Said && !it.words.isCut) }
    /** By the press of the person: every row whose words stood there a moment before it. */
    fun allSeen() {
        val before = nowMs() - MOMENT_MS
        for (of in all) reads(of.pairing) { one -> (one.words == Words.None || one.words is Words.Said) && one.cameMs?.let { it <= before } == true }
    }
    private fun reads(pairing: String, those: (One) -> Boolean) {
        val of = all.firstOrNull { it.pairing == pairing } ?: return
        val new = of.ones.filter(those).map { it.end }.filter { (pairing to it) !in taken }
        val ends = new.mapNotNull { end -> end.doneMs?.let { end.agent to it } }.toMap()
        if (ends.isEmpty()) return
        taken = taken + new.map { pairing to it }
        read = read + Read(pairing, ends, of.there)
    }
    /** Words stand there that nobody has marked yet. */
    val hasUnseen: Boolean get() = all.any { of -> of.ones.any { (it.words == Words.None || it.words is Words.Said) && it.end.doneMs != null && (of.pairing to it.end) !in taken } }
    /** What was read since the last time, each end once. */
    fun takesRead(): List<Read> = read.also { read = emptyList() }

    /** Every computer has told all since the page opened, and every word that was asked for has come. */
    val isAll: Boolean get() = all.isNotEmpty() && all.all { of -> of.told == Told.ALL && of.ones.none { it.words == Words.Asked || it.words == Words.Later || it.words == Words.Lost } }

    companion object {
        /** So many of one computer are read by themselves. */
        const val MOST = 20
        /** Her last text and her record that she rests are written one after the other. */
        private const val APART_MS = 2_000L
        /** Shorter than that nobody has read it. */
        const val MOMENT_MS = 600L
    }
}
