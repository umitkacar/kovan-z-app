package io.github.umitkacar.kovanz.hive

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.link.Notice

/**
 * What is known of the computer's agents, and whether it is of now. A computer that does not answer changes only the [link]: the last reading
 * stays. One that says that nothing is new changes only the [times]: the reading is the very same object then, and no page is composed anew.
 */
data class HiveReading(
    val sessions: List<Session> = emptyList(),
    val link: Link = Link.STARTING,
    /** Null: the computer has never answered. */
    val times: Times? = null,
    /** Null: the computer sent none that can be read. */
    val inbox: Inbox? = null,
    /** Which ends the person has seen on this computer. It stays while the readings change. */
    val seen: SeenEnds = SeenEnds(),
    /** What came in the place of a reading. Null unless the link is [Link.FAILING]. */
    val fault: Notice? = null,
    /** The card over all pages says it already. */
    val isNamed: Boolean = false,
) {
    enum class Link { STARTING, LIVE, /** Nobody answers. */ UNREACHABLE, /** There is no reading, and it is not the silence of the computer: it has answered with an error, or this phone could not ask. */ FAILING, /** The computer has taken this phone off its list. */ OFF }

    /** The times of a reading, which go on while nothing is new. Whatever shows one of them is composed anew for it, and nothing else. */
    class Times(readAtMs: Long, beganMs: Long? = null, agedMs: Long = 0) {
        var readAtMs by mutableLongStateOf(readAtMs)
            private set
        var beganMs by mutableStateOf(beganMs)
            private set
        /** How long ago the computer made the lists, by its own clock. The ages in them were those of that moment. */
        var agedMs by mutableLongStateOf(agedMs)
            private set

        internal fun goOn(readAtMs: Long, beganMs: Long?, agedMs: Long) {
            this.readAtMs = readAtMs
            this.beganMs = beganMs
            this.agedMs = agedMs
        }
    }

    val isRead: Boolean get() = times != null
    /** When the computer last answered. Null: never. */
    val readAtMs: Long? get() = times?.readAtMs
    /** When this reading was asked for, on the clock that only goes on. What the computer said later than that is not in it. */
    val beganMs: Long? get() = times?.beganMs

    fun read(sessions: List<Session>, atMs: Long, beganMs: Long? = null, inbox: Inbox? = null, agedMs: Long = 0) =
        HiveReading(sessions.keeping(this.sessions), Link.LIVE, Times(atMs, beganMs, agedMs), inbox?.with(sessions), seen)
    /** The computer says that nothing is new: this very reading, unless it was an old one. */
    fun again(atMs: Long, beganMs: Long? = null, agedMs: Long = 0): HiveReading {
        times?.goOn(atMs, beganMs, agedMs)
        return if (link == Link.LIVE) this else copy(link = Link.LIVE, fault = null, isNamed = false)
    }
    fun lost() = copy(link = Link.UNREACHABLE, fault = null, isNamed = false)
    fun failed(fault: Notice, isNamed: Boolean) = copy(link = Link.FAILING, fault = fault, isNamed = isNamed)
    /** For a page with a call of its own that brought no newer reading ([isOld]). Whether the computer is there, the hive knows better. */
    fun beside(isOld: Boolean, fault: Notice?, readAtMs: Long?): HiveReading =
        if (this.isOld || !isOld) this else (fault?.let { failed(it, isNamed = false) } ?: lost()).copy(times = readAtMs?.let { Times(it) })
    /** What is shown is the last reading, and none of now. */
    val isOld: Boolean get() = link == Link.UNREACHABLE || link == Link.FAILING
    /** It says how it is now, and not how it was. [nowMs]: on the clock of [beganMs]. While a line is only silent, [link] does not know it yet. */
    fun isOfNow(nowMs: Long, withinMs: Long = OF_NOW_MS): Boolean = link == Link.LIVE && beganMs?.let { nowMs - it <= withinMs } == true
    /** Nothing of its hive is shown any more. */
    fun off() = HiveReading(link = Link.OFF, seen = seen)

    /** Her session and her pane in this same reading. Null for a handoff, and for whoever is not in it. */
    fun page(item: Inbox.Item): Pair<Session, Pane>? {
        if (!item.isPane) return null
        val session = sessions.firstOrNull { it.name == item.session } ?: return null
        return session.panes.firstOrNull { it.id == item.id }?.let { session to it }
    }

    /** Her pane, when this item says no more than that she is done and the person can mark it as seen. Whoever waits never goes this way. */
    fun end(item: Inbox.Item): Pane? = if (item.isWaiting || item.state != "done") null else page(item)?.second?.takeIf(SeenEnds::canMark)

    /** Good to know, and nobody waits: without the ends that the person has seen. */
    val news: List<Inbox.Item> get() = inbox?.items.orEmpty().filter { item -> !item.isWaiting && end(item)?.let(seen::holds) != true }

    /** The dot of something not seen yet. Whoever is no news in the Inbox has none in the hive either. */
    fun isUnseen(pane: Pane): Boolean = pane.isUnseen && !seen.holds(pane)

    /** When the computer looked, by its own clock. Null: nobody can say it. */
    val seenMs: Long? get() = inbox?.capturedMs?.let { it + (times?.agedMs ?: 0) }

    /** How old this item is by now, by the computer's own clock. Null: nobody can say it. */
    fun age(item: Inbox.Item): Long? = item.ageMs?.let { it + (times?.agedMs ?: 0) } ?: sinceDone(item)

    /** How long ago she had her last word, by the computer's own clock. Null: nobody can say it. A time to come is none. */
    fun sinceDone(item: Inbox.Item): Long? {
        if (item.state != "done") return null
        val at = page(item)?.second?.reach?.doneMs ?: return null
        return seenMs?.let { it - at }?.takeIf { it >= 0 }
    }

    companion object {
        /** The pause of three seconds between two readings, and time for the answer. With less, a good line would count as an old one before each reading. */
        const val OF_NOW_MS = 5_000L
    }
}

/** Whoever is as she was before stays the very same object: then her row and her cell are not composed anew every three seconds. */
private fun List<Session>.keeping(before: List<Session>): List<Session> {
    val known = before.associateBy { it.id }
    return map { session ->
        val then = known[session.id] ?: return@map session
        if (then == session) return@map then
        val panes = then.panes.associateBy { it.id }
        session.copy(panes = session.panes.map { pane -> panes[pane.id]?.takeIf { it == pane } ?: pane })
    }
}

/**
 * With everybody who waits for the person here and does not stand in KOVAN's list as one who waits; as on the iPhone she comes behind the
 * others. She stands there once: what KOVAN says of her beside that, news for example, goes away as long as she waits.
 */
private fun Inbox.with(sessions: List<Session>): Inbox {
    val calling = sessions.flatMap { session -> session.panes.filter { it.waits }.map { (session.name to it.id) to it } }.toMap()
    fun word(pane: Pane) = if (pane.hasFailed) Inbox.TURN_FAILED else ASKS
    fun of(item: Inbox.Item) = if (item.isPane) calling[item.session to item.id] else null
    // How long she has waited for another reason says nothing about this one.
    val told = items.filter { it.isWaiting || of(it) == null }.map { item -> of(item)?.let(::word)?.takeIf { it != item.state }?.let { item.copy(state = it, ageMs = null) } ?: item }
    val named = told.filter { it.isPane }.map { it.session to it.id }.toSet()
    val more = calling.filterKeys { it !in named }.map { (place, pane) -> Inbox.Item("pane", word(pane), place.first, pane.id, pane.name, pane.task, ageMs = null, needsReview = false, from = null, to = null) }
    return copy(items = told + more)
}

/** KOVAN's word for whoever waits for an answer. */
private const val ASKS = "blocked"
