package io.github.umitkacar.kovanz.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What the asking for the older lines of a terminal brought. */
sealed interface LinesRead {
    data class There(val lines: Lines) : LinesRead
    /** An older computer keeps them to itself. */
    data object None : LinesRead
    /** She has ended, or another program is in her place. Asking again would not bring her back. */
    data object Ended : LinesRead
    /** One reading at a time for each phone. */
    data object Busy : LinesRead
    data object Lost : LinesRead

    companion object {
        fun of(reply: Reply): LinesRead = when (reply.refusal?.kind) {
            null -> try { There(Lines.of(reply)) } catch (_: NotTheContract) { Lost }
            Refusal.Kind.NOT_FOUND -> None
            Refusal.Kind.AGENT_ENDED, Refusal.Kind.CHANGED, Refusal.Kind.REFUSED -> Ended
            Refusal.Kind.BUSY -> Busy
            else -> Lost
        }
    }
}

/** It throws nothing but the end of the page (cancellation). */
fun interface LinesWay { suspend fun lines(agent: AgentId): LinesRead }

/**
 * One field for the talk and the terminal of one agent (SearchPage of the iPhone app at 38a59a30, what is not drawing). The
 * computer hands over what it has, the search is made here, and nothing of either is kept: what a person looks for never leaves
 * the phone. The page drops this room when it closes and when the app leaves the front. For the main thread only.
 *
 * [head] says who and when over a message, in the language on the screen.
 */
class SearchRoom(
    private val agent: AgentId, private val talkWay: TalkWay, private val linesWay: LinesWay,
    private val head: (TalkItem) -> String, side: Side, private val away: CoroutineContext = Dispatchers.Default, private val pauseMs: Long = 1_000,
) {
    enum class Side { TALK, TERMINAL }

    sealed interface Phase {
        data object Reading : Phase
        data class There(val old: OldLines) : Phase
        /** There is no record of this talk, or the computer keeps the terminal's lines to itself. */
        data object None : Phase
        data object Ended : Phase
        /** The computer does not answer. */
        data object Broken : Phase
    }

    var side by mutableStateOf(side)
        private set
    var talk by mutableStateOf<Phase>(Phase.Reading)
        private set
    var terminal by mutableStateOf<Phase>(Phase.Reading)
        private set
    /** Earlier messages are still on their way. */
    var goesOn by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    /** The place that the person opened out of the whole text. */
    var opened by mutableStateOf<OldLines.Place?>(null)
        private set
    private var found by mutableStateOf<Map<Side, List<OldLines.Place>>>(emptyMap())

    /** Without older lines of a terminal there is one side, and no choice between two. */
    val hasTerminal: Boolean get() = terminal != Phase.None
    fun phase(side: Side) = if (side == Side.TALK) talk else terminal
    fun lines(side: Side): OldLines? = (phase(side) as? Phase.There)?.old
    fun places(side: Side): List<OldLines.Place> = found[side].orEmpty()
    /** How many lines hold it. */
    fun count(side: Side): Int = places(side).sumOf { it.found.size }

    fun show(side: Side) { this.side = side; opened = null }
    fun open(place: OldLines.Place?) { opened = place }
    /** The letters as they are typed. Call [search] a moment later: they come faster than anybody reads. */
    fun type(text: String) { query = text; opened = null }

    suspend fun readTalk() {
        talk = Phase.Reading
        found = found - Side.TALK
        if (side == Side.TALK) opened = null
        val first = when (val read = talkWay.latest(agent)) {
            is TalkRead.Page -> read.page
            TalkRead.NoTalk, TalkRead.Changed -> { talk = Phase.None; return }
            TalkRead.Lost -> { talk = Phase.Broken; return }
        }
        var items = first.items
        var hasMore = first.hasMore
        show(items, hasMore)
        search()
        if (!hasMore) return
        goesOn = true
        try {
            while (hasMore && items.size < MOST) {
                // Another record ends the reading back: two talks are never joined. What is there already stays.
                val page = (talkWay.older(agent, items.firstOrNull()?.id ?: break) as? TalkRead.Page)?.page ?: break
                if (page.source != first.source || page.items.isEmpty()) break
                val known = items.mapTo(HashSet()) { it.id }
                val new = page.items.filter { it.id !in known }
                // A computer that sends the same page again would be asked without end. Whether there is more, nobody knows then.
                if (new.isEmpty()) break
                items = new + items
                hasMore = page.hasMore
            }
            // Once and not page by page: whoever reads already is moved one time at most.
            show(items, hasMore)
        } finally { goesOn = false }
        search()
    }

    private suspend fun show(items: List<TalkItem>, hasMore: Boolean) {
        val new = withContext(away) { OldLines.ofTalk(items, hasMore, head) }
        // Earlier messages stand before the first line, and every place moves down by them.
        lines(Side.TALK)?.let { old ->
            val count = new.lines.size - old.lines.size
            found = found + (Side.TALK to places(Side.TALK).map { it.moved(count) })
            if (side == Side.TALK) opened = opened?.moved(count)
        }
        talk = Phase.There(new)
    }

    suspend fun readTerminal() {
        terminal = Phase.Reading
        for (attempt in 1..TRIES) {
            val read = linesWay.lines(agent)
            if (read == LinesRead.Busy && attempt < TRIES) { delay(pauseMs); continue }
            terminal = when (read) {
                is LinesRead.There -> Phase.There(withContext(away) { OldLines(read.lines) })
                LinesRead.None -> Phase.None
                LinesRead.Ended -> Phase.Ended
                LinesRead.Busy, LinesRead.Lost -> Phase.Broken
            }
            break
        }
        if (!hasTerminal) show(Side.TALK)
        search()
    }

    /** Looks on both sides. A result for older letters or older lines is thrown away. */
    suspend fun search() {
        val (wanted, one, other) = Triple(query, lines(Side.TALK), lines(Side.TERMINAL))
        val now = withContext(away) { mapOf(Side.TALK to one?.places(wanted).orEmpty(), Side.TERMINAL to other?.places(wanted).orEmpty()) }
        if (wanted == query && one === lines(Side.TALK) && other === lines(Side.TERMINAL)) found = now
    }

    companion object {
        /** So many messages, and what comes with the last page. Each page of them is a question to the computer. */
        internal const val MOST = 1_000
        internal const val TRIES = 3
    }
}
