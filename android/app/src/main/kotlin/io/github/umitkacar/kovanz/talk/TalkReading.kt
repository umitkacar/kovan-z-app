package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Work

/**
 * What the phone has read of a talk with one agent, and whether it is of now (the reading half of TalkRoom of the iPhone
 * app). It asks nobody: whoever talks to the computer hands the pages in.
 */
data class TalkReading(
    val items: List<TalkItem> = emptyList(),
    val phase: Phase = Phase.LOADING,
    /** There is more before the first item. */
    val hasMore: Boolean = false,
    /** What she is doing, from the last reading of the end of the talk. Show [activity], not this. */
    private val doing: Work? = null,
    /** The first item that is new to me. It keeps its place while the talk is open. */
    val firstUnread: String? = null,
    /** When the computer last answered. Null: never. */
    val readAtMs: Long? = null,
    /** The record the items come from, and where the next reading goes on. */
    val source: String? = null,
    val cursor: String? = null,
    /** The last item I had on the screen. The phone keeps it together with [source]. */
    val lastRead: String? = null,
) {
    enum class Phase {
        LOADING, READY,
        /** There is no record of the talk that is hers for certain. */
        NO_TALK,
        /** The computer did not answer. What was read stays. */
        LOST,
    }

    /** The end of the talk, read without a place to go on from. */
    fun latest(page: TalkPage, atMs: Long): TalkReading {
        val same = page.source == source
        val fresh = page.items.distinctBy { it.id }
        // A place that is not on this page is older than the page: everything on it is new.
        val unread = if (same && lastRead != null && fresh.lastOrNull()?.id != lastRead) {
            fresh.drop(fresh.indexOfFirst { it.id == lastRead } + 1).firstOrNull { it.who == TalkItem.Who.AGENT }?.id
        } else null
        return settled(page, fresh, atMs).copy(source = page.source, hasMore = page.hasMore, firstUnread = unread, lastRead = lastRead.takeIf { same })
    }

    /** What came after [cursor]. Null: the talk is another one now, and two talks are never joined. Read the latest then. */
    fun newer(page: TalkPage, atMs: Long): TalkReading? = if (page.source != source) null else settled(page, items.with(page.items), atMs)

    /** What was said before the first item. */
    fun older(page: TalkPage): TalkReading = if (page.source != source) this else copy(items = page.items.with(items), hasMore = page.hasMore && page.items.isNotEmpty())

    fun lost() = copy(phase = Phase.LOST)
    fun withoutTalk() = copy(phase = Phase.NO_TALK)

    /** I have this item on the screen. The place never goes back. */
    fun seen(id: String): TalkReading {
        val place = items.indexOfFirst { it.id == id }
        return if (place < 0 || place <= items.indexOfFirst { it.id == lastRead }) this else copy(lastRead = id)
    }

    sealed interface Activity {
        /** She works, and has not taken a tool in hand yet. */
        data object Thinking : Activity
        data class Doing(val work: Work) : Activity
    }

    /** What to show as going on now. Null also when it is not certain: an old reading or a question. Then a moving line would be a lie. */
    fun activity(isWorking: Boolean, asks: Boolean): Activity? =
        if (!isWorking || asks || phase != Phase.READY) null else doing?.let(Activity::Doing) ?: Activity.Thinking

    private fun settled(page: TalkPage, items: List<TalkItem>, atMs: Long) = copy(items = items, phase = Phase.READY, doing = page.doing, cursor = page.cursor, readAtMs = atMs)

    /** An id stands for one item, also when the computer sends it twice. */
    private fun List<TalkItem>.with(more: List<TalkItem>) = (this + more).distinctBy { it.id }
}
