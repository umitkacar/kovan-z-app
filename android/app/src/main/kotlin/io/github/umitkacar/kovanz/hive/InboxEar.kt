package io.github.umitkacar.kovanz.hive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.FOUND_MS
import io.github.umitkacar.kovanz.HEARD_MS
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.talk.OneBack
import io.github.umitkacar.kovanz.talk.isAsked
import io.github.umitkacar.kovanz.talk.sentence
import io.github.umitkacar.kovanz.talk.whose
import io.github.umitkacar.kovanz.terminal.isReadAloud
import kotlinx.coroutines.delay

/** Long enough to be said, and then the ear does not find it on its way through the page. */
private const val SAID_MS = 5_000L
/** So long a screen reader is led. */
private const val LED_MS = FOUND_MS + HEARD_MS

/**
 * Where a screen reader goes on when what stood under its frame leaves the Inbox: at the next row of the same head, else at the head,
 * else at the next head. Android would put the frame anywhere, and the row there opens another talk.
 */
internal class InboxEar {
    /** A row, a button of a head or a head, in the order of the page. [head]: under which one it stands; its own key for a head. */
    data class One(val key: String, val head: String, val item: Inbox.Item? = null, val back: OneBack? = null, /** False: only its leaving counts, and there are no words of its own to go to. */ val takes: Boolean = true) { val isHead: Boolean get() = key == head }

    /** From [left] on, in the page as it was then. */
    internal class Way(val left: One, val was: List<One>, /** By the person, behind a question. */ val isRemoved: Boolean = false) { var isOpen = true }

    private val rooms = mutableMapOf<String, EarsRoom>()
    internal val place = EarsPlace()
    internal var led by mutableStateOf<String?>(null)
    internal var before = emptyList<One>()
    /** The person has just removed this one. The frame stood in the window of the question, and on no row. */
    internal var removed: String? = null
    /** The same one, until it is said what came of that: its row stays when she may have it. */
    internal var removal by mutableStateOf<String?>(null)
    internal var way by mutableStateOf<Way?>(null)

    internal fun room(key: String) = rooms.getOrPut(key) { EarsRoom() }
    internal fun forgetsAllBut(keys: Set<String>) { rooms.keys.retainAll(keys) }

    fun watches(key: String): Modifier = room(key).watched

    /** For the words themselves, before they are made one stop. */
    fun of(key: String): Modifier = room(key).watched.leadsTheEar(place.takeIf { led == key })

    companion object {
        /** Where to go on, the best one first. What is not on the glass takes no frame, so there is more than one. */
        internal fun goesOn(way: Way, now: List<One>): List<String> {
            val stand = now.map { it.key }.toSet()
            val at = way.was.indexOf(way.left)
            val (above, below) = way.was.take(at).reversed() to way.was.drop(at + 1)
            fun List<One>.hers() = filter { it.head == way.left.head && !it.isHead }
            val passed = above.filter { it.isHead }.map { it.key }.toSet() + way.left.head
            val heads = now.filter { it.isHead && it.key !in passed }
            return (below.hers() + above.filter { it.key == way.left.head } + above.hers() + heads + above).filter { it.takes }.map { it.key }.distinct().filter { it in stand }
        }
    }
}

/** [all]: what stands on the page now. */
@Composable
internal fun LeadsOnInTheInbox(ear: InboxEar, all: List<InboxEar.One>, /** What the person wanted to remove had left already, and nothing was removed. */ hadGone: Boolean) {
    val view = LocalView.current
    val hands = LocalInputModeManager.current
    val isHeard = isReadAloud()
    val keys = all.map { it.key }
    // As in [LeadsTheEarOn]: a moment later the row has gone, and nobody knows where the frame stood.
    val way = remember(keys) {
        val gone = if (isHeard) ear.before.filter { it.key !in keys } else emptyList()
        val removed = ear.removed.takeIf { !hadGone }
        val left = gone.firstOrNull { it.key == removed } ?: gone.firstOrNull { ear.room(it.key).holdsTheFrame(view) == true }
        if (left != null) InboxEar.Way(left, ear.before, left.key == removed) else ear.way?.takeIf { it.isOpen }
    }
    // Its row can go some looks later still, and that is no removal either.
    SideEffect { ear.before = all; ear.forgetsAllBut(keys.toSet()); if (hadGone) ear.removed = null }
    // One that the computer is asked for first goes later, and the frame is back on the page by then.
    LaunchedEffect(keys) { ear.removed = null }
    LaunchedEffect(way, keys) {
        if (way == null) return@LaunchedEffect
        // It stays when the list changes again: the word is still to come.
        ear.way = way
        if (!way.isOpen) return@LaunchedEffect
        // The list has moved up then, and says what is on the glass.
        repeat(2) { withFrameNanos {} }
        val next = InboxEar.goesOn(way, all).firstOrNull { ear.room(it).isOnTheGlass }
        if (next == null) { way.isOpen = false; return@LaunchedEffect }
        ear.led = next
        ear.place.takes(hands) { way.isOpen = false }
    }
}

/** What has become of the one who stood under the frame: she has been seen, or how she is now, or that the person has removed it. Nothing of whoever is not in this reading. [removed]: the last one that they removed, while its row stands there. */
@Composable
internal fun SaysWhoLeftTheInbox(ear: InboxEar, reading: HiveReading, removed: OneBack? = null) {
    var said by remember { mutableStateOf<Pair<InboxEar.Way, String>?>(null) }
    val way = ear.way
    val words = if (way?.isRemoved == true) listOfNotNull(way.left.back?.whose()?.takeIf { it.isNotEmpty() }, stringResource(R.string.removed)).joinToString(": ") else way?.left?.item?.let { item -> reading.page(item)?.let { (session, pane) ->
        val stands = if (reading.end(item)?.let(reading.seen::holds) == true) R.string.seen else pane.look.word
        "${session.labels.getValue(pane.id)}: ${stringResource(stands)}"
    } }
    LaunchedEffect(way) {
        // What is said while the reader is led would be cut off.
        if (way == null || words == null) return@LaunchedEffect
        delay(LED_MS)
        said = way to words
        delay(SAID_MS)
        said = null
    }
    // The row stays, and nobody is led anywhere. So the words come to whoever has just closed the question.
    var stays by remember { mutableStateOf<String?>(null) }
    val outcome = removed?.takeIf { it.one.removal != null && !it.isAsked }?.let { listOfNotNull(it.whose().takeIf(String::isNotEmpty), stringResource(it.sentence)).joinToString(": ") }
    LaunchedEffect(outcome) {
        // Its row was put away while that was said.
        if (outcome == null) { stays = null; return@LaunchedEffect }
        delay(LED_MS)
        stays = outcome
        delay(SAID_MS)
        stays = null
        // From now on it goes as every other row does.
        ear.removed = null
        ear.removal = null
    }
    Box(Modifier.testTag("inbox-says").size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; (stays ?: said?.takeIf { it.first === way }?.second)?.let { contentDescription = it } })
}
