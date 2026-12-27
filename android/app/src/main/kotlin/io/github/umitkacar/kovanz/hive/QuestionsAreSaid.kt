package io.github.umitkacar.kovanz.hive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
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
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.FOUND_MS
import io.github.umitkacar.kovanz.HEARD_MS
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

/** Whoever stood at the question before is led to the next one within this time, and hears it there. */
private const val LED_MS = FOUND_MS + HEARD_MS
/** Long enough to be said, and then the ear does not find it on its way through the page. */
private const val SAID_MS = 5_000L
/** The same words twice are no change, and then the ear gets nothing the second time. */
private const val EMPTY_MS = 100L

/** The two places where a question stands whole: at the head of the hive, and in her talk. */
internal class QuestionRooms {
    val inTheHive = EarsRoom()
    val inHerTalk = EarsRoom()
}

/** Null: nobody wants to know whether the ear is there. */
internal val LocalQuestionRooms = staticCompositionLocalOf<QuestionRooms?> { null }

/**
 * The eye sees a question come down at the head of the hive, or a row turn red. The ear is told once who asks, on whatever page of the
 * computer it is, and is led nowhere. What she asks is not said here: it is heard at its place, and only there a yes begins to count.
 * [atTheHead]: whose question the hive shows, by session and pane. [onHerPage]: whose page is open.
 */
@Composable
internal fun QuestionsAreSaid(reading: HiveReading, rooms: QuestionRooms, atTheHead: Pair<String, String>?, onHerPage: Pair<String, String>?) {
    val isInFront by rememberUpdatedState(!LocalIsUnder.current && LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED))
    val now by rememberUpdatedState(reading)
    val view = LocalView.current
    val known = remember { KnownQuestions() }
    val coming = remember { Channel<List<NewQuestion>>(Channel.UNLIMITED) }
    var said by remember { mutableStateOf<List<NewQuestion>>(emptyList()) }
    val head by rememberUpdatedState(atTheHead)
    val page by rememberUpdatedState(onHerPage)
    LaunchedEffect(reading.sessions, reading.link) {
        if (reading.link == HiveReading.Link.LIVE) known.read(reading.sessions).let { if (it.isNotEmpty()) coming.trySend(it) }
    }
    LaunchedEffect(Unit) {
        for (ones in coming) {
            delay(LED_MS)
            fun isHeard(one: NewQuestion) = one.place == head && rooms.inTheHive.holdsTheFrame(view) == true || one.place == page && rooms.inHerTalk.holdsTheFrame(view) == true
            val still = ones.filter { now.link == HiveReading.Link.LIVE && it.isStillAsked(now.sessions) && !isHeard(it) }
            if (!isInFront || still.isEmpty()) continue
            said = still
            delay(SAID_MS)
            said = emptyList()
            delay(EMPTY_MS)
        }
    }
    val first = said.firstOrNull()?.name
    val words = when {
        first == null -> null
        said.size == 1 -> stringResource(R.string.agent_needs_you, first)
        else -> stringResource(R.string.agent_and_more_need_you, first, said.size - 1)
    }
    Box(Modifier.testTag("asks-now").size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; if (words != null) contentDescription = words })
}

/** [place]: by session and pane. */
internal class NewQuestion(val place: Pair<String, String>, val name: String, val hash: String?) {
    fun isStillAsked(sessions: List<Session>): Boolean = sessions.any { of ->
        of.panes.any { of.id to it.id == place && it.isAgent && it.state == Pane.State.BLOCKED && !it.reach?.question?.hash.isAnother(hash) }
    }
}

/** Which questions were there in a reading before. What could not be read for a moment is not new when it comes back. */
internal class KnownQuestions {
    private class Known(val agent: AgentId?, val hash: String?)
    /** By session and pane. Null: nothing was read yet, and what stands there when a person comes is no news. */
    private var known: Map<Pair<String, String>, Known>? = null

    fun read(sessions: List<Session>): List<NewQuestion> {
        val before = known
        val next = mutableMapOf<Pair<String, String>, Known>()
        val new = mutableListOf<NewQuestion>()
        for (session in sessions) {
            if (session.isUnavailable) { next += before.orEmpty().filterKeys { it.first == session.id }; continue }
            for (pane in session.panes) {
                val place = session.id to pane.id
                val old = before?.get(place)
                val isInDoubt = pane.state == Pane.State.UNKNOWN && !pane.hasFailed && !pane.holdsDraft
                if (!pane.isAgent) continue
                if (pane.state != Pane.State.BLOCKED) { if (isInDoubt && old != null) next[place] = old; continue }
                val hash = pane.reach?.question?.hash
                val agent = pane.reach?.agent
                if (before != null && (old == null || agent.isAnother(old.agent) || hash.isAnother(old.hash))) new += NewQuestion(place, session.labels.getValue(pane.id), hash)
                next[place] = Known(agent ?: old?.agent, hash ?: old?.hash)
            }
        }
        known = next
        return new
    }
}

/** Two that are both known and differ. */
private fun <T : Any> T?.isAnother(than: T?): Boolean = this != null && than != null && this != than
