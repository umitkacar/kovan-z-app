package io.github.umitkacar.kovanz.talk

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.umitkacar.kovanz.FOUND_MS
import io.github.umitkacar.kovanz.HEARD_MS
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.joy.LocalDance
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** The same news may come to the bees a moment later. */
private const val MOMENT_MS = 500L
/** So long a screen reader is led to other words when a button goes. */
private const val LED_MS = FOUND_MS + HEARD_MS
/** Long enough to be said, and then the ear does not find it on its way through the page. */
private const val SAID_MS = 5_000L
/** The same word twice is no change, and then the ear gets nothing the second time. */
private const val EMPTY_MS = 100L

/**
 * The eye sees that the line of her work has gone. The ear is told once that her turn is over, while the talk is in front: that she has
 * finished, or that the person has stopped her. A question and a failed turn have words of their own, and the bees say it themselves when they dance.
 */
@Composable
internal fun TurnIsOver(name: String, hers: Pane?, agent: AgentId, stopping: Stopping? = null) {
    val who = TalkText.seen(name)
    val isInFront by rememberUpdatedState(!LocalIsUnder.current && LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED))
    val dance by rememberUpdatedState(LocalDance.current?.show)
    var hasWorked by remember(agent) { mutableStateOf(false) }
    var said by remember(agent) { mutableStateOf<Int?>(null) }
    LaunchedEffect(agent, hers?.state, hers?.detail, isInFront) {
        when {
            hers == null || hers.hasFailed || hers.state == Pane.State.DOWN -> hasWorked = false
            hers.state == Pane.State.WORKING -> { hasWorked = true; said = null }
            // A question may be a part of her turn, and a doubt is no end.
            hers.state == Pane.State.BLOCKED || hers.state == Pane.State.UNKNOWN && !hers.holdsDraft -> said = null
            hasWorked && !isInFront -> hasWorked = false
            hasWorked -> {
                delay(MOMENT_MS)
                // A reading can be quicker than the word of the computer, which says whether she had finished.
                snapshotFlow { stopping?.phase }.first { it != Stopping.Phase.Sending }
                hasWorked = false
                if (stopping?.hasStoppedHer != true && dance?.who.let { it == null || it.size == 1 && TalkText.seen(it[0]) != who }) said = R.string.has_finished
            }
        }
    }
    // With what she goes on the line under her work says it.
    val isStopped = stopping != null && stopping.hasStoppedHer && stopping.goesOnWith == null
    // What was over before this page came is no news.
    var wasStopped by remember(agent) { mutableStateOf(isStopped) }
    LaunchedEffect(agent, isStopped) {
        val isNews = isStopped && !wasStopped
        wasStopped = isStopped
        if (!isNews) return@LaunchedEffect
        // The button has gone from under the finger, and what is said meanwhile would be cut off.
        delay(LED_MS)
        if (isInFront) said = R.string.stopped
    }
    LaunchedEffect(said) { if (said != null) { delay(SAID_MS); said = null } }
    val words = said?.let { stringResource(it, who) }
    Box(Modifier.testTag("over").size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; if (words != null) contentDescription = words })
}

/**
 * Most messages stand in her talk before their line has said that they were sent, and then the line goes away without a word. The eye
 * sees where the message stands now. The ear is told once, and not when the line has said it, nor of one that the person has back.
 */
@Composable
internal fun HasArrived(room: TalkRoom) {
    val words = stringResource(R.string.sent)
    var last by remember(room) { mutableStateOf(room.newest to room.newestFate) }
    var times by remember(room) { mutableIntStateOf(0) }
    var isSaid by remember(room) { mutableStateOf(false) }
    LaunchedEffect(room, room.newest, room.newestFate) {
        val old = last
        last = room.newest to room.newestFate
        if (old != last && old != room.newest to TalkRoom.Fate.Sent && room.newestFate == null && room.isNewestThere) times += 1
    }
    LaunchedEffect(room, times) {
        if (times == 0) return@LaunchedEffect
        isSaid = false
        delay(EMPTY_MS)
        isSaid = true
        delay(SAID_MS)
        isSaid = false
    }
    Box(Modifier.testTag("arrived").size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; if (isSaid) contentDescription = words })
}
