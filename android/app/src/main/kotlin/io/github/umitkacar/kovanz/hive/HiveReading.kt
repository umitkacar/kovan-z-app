package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.link.Notice

/** What is known of the computer's agents, and whether it is of now. A computer that does not answer changes only the [link]: the last reading stays. */
data class HiveReading(
    val sessions: List<Session> = emptyList(),
    val link: Link = Link.STARTING,
    /** When the computer last answered. Null: never. */
    val readAtMs: Long? = null,
    /** When this reading was asked for, on the clock that only goes on. What the computer said later than that is not in it. */
    val beganMs: Long? = null,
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

    fun read(sessions: List<Session>, atMs: Long, beganMs: Long? = null, inbox: Inbox? = null) = HiveReading(sessions, Link.LIVE, atMs, beganMs, inbox?.with(sessions), seen)
    fun lost() = copy(link = Link.UNREACHABLE, fault = null, isNamed = false)
    fun failed(fault: Notice, isNamed: Boolean) = copy(link = Link.FAILING, fault = fault, isNamed = isNamed)
    /** For a page with a call of its own that brought no newer reading ([isOld]). Whether the computer is there, the hive knows better. */
    fun beside(isOld: Boolean, fault: Notice?, readAtMs: Long?): HiveReading =
        if (this.isOld || !isOld) this else (fault?.let { failed(it, isNamed = false) } ?: lost()).copy(readAtMs = readAtMs)
    /** What is shown is the last reading, and none of now. */
    val isOld: Boolean get() = link == Link.UNREACHABLE || link == Link.FAILING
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

    /** How long ago she had her last word, by the computer's own clock. Null: nobody can say it. A time to come is none. */
    fun sinceDone(item: Inbox.Item): Long? {
        if (item.state != "done") return null
        val at = page(item)?.second?.reach?.doneMs ?: return null
        return inbox?.capturedMs?.minus(at)?.takeIf { it >= 0 }
    }
}

/**
 * With everybody who has a question here and does not stand in KOVAN's list as one who waits; as on the iPhone she comes behind the others.
 * She stands there once: what KOVAN says of her beside that, news for example, goes away as long as her question is there.
 */
private fun Inbox.with(sessions: List<Session>): Inbox {
    val calling = sessions.flatMap { session -> session.panes.filter { it.isAgent && it.state == Pane.State.BLOCKED }.map { (session.name to it.id) to it } }.toMap()
    fun calls(item: Inbox.Item) = item.isPane && (item.session to item.id) in calling
    // How long she has waited for another reason says nothing about the question.
    val told = items.filter { it.isWaiting || !calls(it) }.map { if (it.state == ASKS || !calls(it)) it else it.copy(state = ASKS, ageMs = null) }
    val named = told.filter { it.isPane }.map { it.session to it.id }.toSet()
    val more = calling.filterKeys { it !in named }.map { (place, pane) -> Inbox.Item("pane", ASKS, place.first, pane.id, pane.name, pane.task, ageMs = null, needsReview = false, from = null, to = null) }
    return copy(items = told + more)
}

/** KOVAN's word for whoever waits for an answer. */
private const val ASKS = "blocked"
