package io.github.umitkacar.kovanz.several

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Work
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.talk.AnswerTo
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkReading
import io.github.umitkacar.kovanz.talk.TalkWay
import java.util.UUID
import kotlinx.coroutines.delay

/**
 * What agents have said to messages of mine that they have. Their talks are read one behind the other, and only while the page is open. No
 * word of it goes to the disk. For the main thread only.
 */
internal class Answers(private val way: TalkWay, /** A clock that only goes on. */ private val steadyMs: () -> Long = SystemClock::elapsedRealtime) {
    /** One message to one agent. [talk]: the talk for which it was written; null: nobody knows it. */
    data class Mine(val id: UUID, val agent: AgentId, val talk: String?)
    sealed interface Found {
        data class Told(val answer: AnswerTo) : Found
        /** The message is not in the talk that she has now. What she says there is no answer to it. */
        data object BegunAnew : Found
        data object NotRead : Found
    }
    /** [stands]: how she stood when her talk was asked for. Null: nobody has seen her since. [isLost]: the computer did not answer. */
    private data class Read(val found: Found, val talk: TalkReading?, val stands: Any?, val atMs: Long, val isLost: Boolean = false)

    private var all by mutableStateOf(emptyMap<UUID, Read>())
    private var itself by mutableStateOf<TalkItem?>(null)
    /** Her last words to it when the page was left the last time. Null: it was not open yet. */
    private var seen: Map<UUID, String?>? = null
    /** Each has been asked for once since the page is open. */
    var isWhole by mutableStateOf(false)
        private set

    /** Null: nobody has looked yet. */
    operator fun get(id: UUID): Found? = all[id]?.found
    fun answer(id: UUID): AnswerTo? = (this[id] as? Found.Told)?.answer
    /** The message itself, as it came back in one of the talks: it is the same in all. Null: none of those [ids] was found yet. */
    fun asked(ids: List<UUID>): TalkItem? = itself?.takeIf { it.said in ids }
    /** She has answered since the person looked here the last time. */
    fun isNew(id: UUID): Boolean = seen?.let { before -> answer(id)?.takeIf { it.state == AnswerTo.State.ANSWERED }?.let { it.words.last().id != before[id] } } == true

    /** The page is closed. What stood there is not new the next time. */
    fun leaves() {
        if (all.isNotEmpty()) seen = seen.orEmpty() + all.keys.associateWith(::lastSeen)
        isWhole = false
    }

    /** Whoever is out of sight can have answered already, and these words were seen. */
    private fun lastSeen(id: UUID): String? = answer(id)?.takeIf { it.state == AnswerTo.State.ANSWERED || it.state == AnswerTo.State.PERHAPS_MORE }?.words?.last()?.id

    /** Ends with the page. [mine]: null while something is being sent, for the calls go one behind the other. */
    suspend fun reads(mine: () -> List<Mine>?, hive: () -> HiveReading) {
        while (true) {
            mine()?.let { round(it, hive) }
            delay(PACE_MS)
        }
    }

    internal suspend fun round(mine: List<Mine>, hive: () -> HiveReading) {
        val ids = mine.map { it.id }.toSet()
        if (!ids.containsAll(all.keys)) all = all.filterKeys { it in ids }
        for (one in mine) {
            // Of now and not of the beginning of the round: the look at her has to be older than the reading of her talk.
            val now = hive()
            // Each further call would wait for an answer that does not come.
            if (now.link != HiveReading.Link.LIVE) return mine.forEach(::unsees)
            val pane = now.sessions.firstNotNullOfOrNull { session -> session.panes.firstOrNull { it.reach?.agent == one.agent } }
            if (pane == null) unsees(one) else if (isDue(one, pane)) read(one, pane, now.seenMs)
        }
        isWhole = true
    }

    private fun isDue(one: Mine, pane: Pane): Boolean {
        val before = all[one.id] ?: return true
        if (before.stands != pane.stands) return true
        val canChange = when (val found = before.found) {
            is Found.Told -> found.answer.state in open
            Found.BegunAnew -> false
            Found.NotRead -> true
        }
        return (canChange || before.isLost) && steadyMs() - before.atMs >= AGAIN_MS
    }

    private suspend fun read(one: Mine, pane: Pane, seenMs: Long?) {
        val before = all[one.id]?.talk
        var doing: Work? = null
        var talk = before
        /** False: the talk is another one now. */
        fun takes(page: TalkPage): Boolean {
            val next = talk?.newer(page, 0) ?: return false
            talk = next
            doing = page.doing
            return true
        }
        var answer = before?.cursor?.let { way.newer(one.agent, it) }
        while (answer is TalkRead.Page && takes(answer.page) && answer.page.items.size >= PAGE) answer = talk?.cursor?.let { way.newer(one.agent, it) }
        if (answer == null || answer == TalkRead.Changed || answer is TalkRead.Page && talk?.source != answer.page.source) {
            talk = null
            answer = way.latest(one.agent)
            (answer as? TalkRead.Page)?.let { talk = TalkReading().latest(it.page, 0); doing = it.page.doing }
        }
        if (answer !is TalkRead.Page) return loses(one, pane)
        // A long turn can have pushed the message off the first page.
        var steps = 0
        while (talk?.items.orEmpty().none { it.said == one.id } && talk?.hasMore == true && steps++ < MOST_BACK) {
            val first = talk?.items?.firstOrNull() ?: break
            val page = (way.older(one.agent, first.id) as? TalkRead.Page)?.page ?: return loses(one, pane)
            if (page.source != talk?.source) return keep(one, Read(Found.NotRead, null, pane.stands, steadyMs()))
            talk = talk?.older(page)
        }
        val told = AnswerTo.of(talk?.items.orEmpty(), doing, one.id, pane, seenMs)
        // The name of the talk alone says nothing: the first word of a new conversation gives it another one.
        // Nor does it where the search has given up: the message can stand further back.
        val isElsewhere = told.state == AnswerTo.State.NOT_THERE && talk?.hasMore != true && one.talk != null && one.talk != talk?.source
        keep(one, Read(if (isElsewhere) Found.BegunAnew else Found.Told(told), talk, pane.stands, steadyMs()))
    }
    private fun keep(one: Mine, read: Read) {
        all = all + (one.id to read)
        if (all.keys.none { it == itself?.said }) itself = read.talk?.items?.firstOrNull { it.said == one.id && !it.text.isNullOrBlank() }
    }

    /** What was read stays, but it is no end any more: something can have come that nobody has read. */
    private fun loses(one: Mine, pane: Pane) {
        val before = all[one.id]
        val items = before?.talk?.items.orEmpty()
        val found = if (before?.found is Found.Told) Found.Told(AnswerTo.of(items, null, one.id, pane, seenMs = null)) else Found.NotRead
        keep(one, Read(found, before?.talk, pane.stands, steadyMs(), isLost = true))
    }

    private fun unsees(one: Mine) {
        val before = all[one.id] ?: return
        val told = (before.found as? Found.Told)?.answer ?: return
        val now = told.unseen()
        if (now !== told) keep(one, before.copy(found = Found.Told(now), stands = null))
    }

    private companion object {
        /** Something can still come without her standing otherwise. */
        val open = setOf(AnswerTo.State.NOT_YET, AnswerTo.State.AT_WORK, AnswerTo.State.SO_FAR, AnswerTo.State.PERHAPS_MORE)
        const val PACE_MS = 1_000L
        const val AGAIN_MS = 10_000L
        /** So many come at most behind a mark; then the computer is asked again. */
        const val PAGE = 200
        const val MOST_BACK = 10
    }
}
