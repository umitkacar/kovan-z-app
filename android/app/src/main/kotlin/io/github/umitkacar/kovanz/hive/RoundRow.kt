package io.github.umitkacar.kovanz.hive

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.Command
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OnCommand
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkRoom
import kotlinx.coroutines.delay

/** The way through [many] who need the person, one after the other. */
@Composable
internal fun GoesThrough(many: Int, begin: () -> Unit) = Box(Modifier.testTag("go-through")) { Way(pluralStringResource(R.plurals.go_through, many, many), R.drawable.ic_hand, begin, Modifier) }

/** An answer of mine that may not have arrived, or a message that is not hers yet: one that waits on the phone, or did not go, stands on her page alone, and nothing brings it from another one. What the computer keeps for her she gets, and that is no doubt. */
private val HerRoom.isInDoubt: Boolean
    get() = answering.phase is Answering.Phase.Sending || answering.phase == Answering.Phase.Unsure || talk.outgoing != null && talk.fate != TalkRoom.Fate.Sent || talk.kept.any { one -> talk.isWantedBack(one) || talk.fateOf(one).let { it != TalkRoom.Fate.Sent && it !is TalkRoom.Fate.AtTheComputer } }

/** It has left the phone for certain. One that goes only while her page stands there keeps its id, and is a message of now all the same. */
private val TalkRoom.Fate?.isGone: Boolean get() = this == null || this == TalkRoom.Fate.Sent || this is TalkRoom.Fate.AtTheComputer

/** Longer than for an answer to her question, or the words would change on a slow line with each reading. */
private const val LAST_WORD_MS = 15_000L

/** The phone comes out of a pocket with the reading of an hour ago, and until the first call has failed nothing else says that it is old. */
@Composable
private fun isOfNow(reading: HiveReading): Boolean {
    fun now() = reading.isOfNow(SystemClock.elapsedRealtime(), LAST_WORD_MS)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var isOfNow by remember(reading) { mutableStateOf(now()) }
    LaunchedEffect(reading, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { try { while (true) { isOfNow = now(); delay(1_000) } } finally { isOfNow = false } }
    }
    return isOfNow
}

/**
 * Over the field of the one whose turn it is: who comes behind her, and the way there. It stands there with either word from the first
 * drawing on, and is as high with every text, or the buttons of her question would move under a thumb.
 */
@Composable
internal fun RoundRow(round: Round, reading: HiveReading, room: HerRoom, /** On a computer that is not open. */ somebodyWaits: Boolean, goOn: (to: AgentId, mine: Round.Mine) -> Unit) {
    // Before anything can take the row away: what was written meanwhile has to count.
    val newest = room.talk.newest?.toString().orEmpty()
    val before = rememberSaveable(round.here?.agent?.pin, round.here?.agent?.process) { if (room.talk.newestFate.isGone) newest else "" }
    // Somebody writes on a low glass: the field and the talk have it alone.
    if (isShortOfRoom()) return
    val colors = LocalPalette.current
    val coming = if (reading.link == HiveReading.Link.LIVE) round.coming(reading) else emptyList()
    val next = coming.firstOrNull()
    // The computer has taken the answer, and the next reading will say what she does now.
    val mine = Round.Mine(room.isInDoubt, isAnswered = room.answering.phase is Answering.Phase.Sent, hasWritten = newest != before)
    val waits = mine.isInDoubt || round.isAsked && !mine.isAnswered
    val isOfNow = isOfNow(reading)
    val isOver = next == null && !round.isAsked && !mine.isInDoubt && isOfNow && round.isWhole(reading)
    // They wait, and nobody can say who they are: no page of the round is theirs.
    val unnamed = if (next != null || !isOfNow) 0 else HiveCall.waiting(reading.sessions).count { (_, pane) -> pane.reach?.agent == null }
    val isLast = next == null && !isOver && (round.isAsked || mine.isInDoubt) && isOfNow
    // One choice, and no `?.let { } ?: if`: that is two for Compose, and it would make anew what stands below whenever the first one comes or the last one goes.
    val words = when {
        next != null -> stringResource(R.string.round_comes_next, next.first.labels.getValue(next.second.id))
        unnamed > 0 -> pluralStringResource(R.plurals.agents_need_you, unnamed, unnamed)
        else -> stringResource(if (isOver) R.string.round_is_over else if (isLast) R.string.round_last_one else R.string.round_may_go_on)
    }
    val more = listOfNotNull(
        // The line is cut at its end, so what counts most stands first. What the person wrote goes nowhere with them.
        if (isOver && somebodyWaits) stringResource(R.string.agent_waits_elsewhere) else null,
        if (room.talk.draft.isNotEmpty() || room.talk.files.isNotEmpty()) stringResource(R.string.round_your_words_stay) else null,
        next?.let { (_, pane) -> stringResource(pane.look.word) },
        if (coming.size > 1) pluralStringResource(R.plurals.round_more, coming.size - 1, coming.size - 1) else null,
    ).joinToString(" · ")
    val hers = next?.second?.reach?.agent
    val act: (() -> Unit)? = if (hers != null) ({ goOn(hers, mine) }) else null
    val button = if (waits) R.string.round_later else R.string.round_next
    // One place for both words and for every name: what has just come there does not count yet.
    val counts = hasStoodAMoment(Triple(round.here?.agent, hers, button))
    OnCommand(Command.NEXT, act != null) { if (counts) act?.invoke() }
    LettersUpTo(BESIDE_THE_PAGE) { Row(Modifier.testTag("round").fillMaxWidth().padding(start = 18.dp, end = 6.dp).height(56.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(words, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (more.isNotEmpty()) Text(more, color = colors.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (act != null) Box(Modifier.testTag("round-goes").alpha(if (counts) 1f else 0.45f).clickable(counts, role = Role.Button, onClick = touched(act)).widthIn(64.dp).heightIn(48.dp).padding(horizontal = 12.dp), Alignment.Center) {
            Text(stringResource(button), color = colors.honey, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    } }
}
