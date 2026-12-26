package io.github.umitkacar.kovanz.joy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.agents.Ending
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.Stopping
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate

/**
 * What became of something that the person did, for the hand and for the ear. Here alone stands which of them has which touch and which
 * sound. What the hive does by itself is not here: see [feels] and Dance.
 */
enum class Outcome(val touch: Touch?, val tone: Tone?) {
    /** An answer, a message or a stop is where it should be. */
    ARRIVED(Touch.GOOD, Tone.InSet.SENT),
    /** It is not, or nobody knows. */
    MISSED(Touch.LOOK, Tone.InSet.FAILED),
    /** A stop that does not go from here now: the sentence says why, and nothing is in doubt. */
    REFUSED(null, Tone.InSet.FAILED),
    BEGAN(Touch.GOOD, null),
    CLOSED(Touch.GOOD, null),
    /** She does something else than the card says. */
    MOVED_ON(Touch.LOOK, null),
    /** The six digits are there, and the person compares them. */
    DIGITS(Touch.GOOD, null);

    companion object {
        fun of(now: Answering.Phase): Outcome? = when (now) {
            is Answering.Phase.Sent -> ARRIVED
            is Answering.Phase.Failed, is Answering.Phase.Unsigned, Answering.Phase.Unsure -> MISSED
            Answering.Phase.Ready, is Answering.Phase.Sending -> null
        }

        /** One that shows up in the talk at once is never [Fate.Sent]. [Fate.Unsure] is asked for again by itself, so it says nothing yet. */
        fun of(old: Fate?, now: Fate?): Outcome? = when (now) {
            Fate.Sent -> ARRIVED
            null -> ARRIVED.takeIf { old == Fate.Sending || old == Fate.Unsure }
            is Fate.Failed, Fate.Uncertain -> MISSED
            is Fate.Waiting, is Fate.AtTheComputer, Fate.Sending, Fate.Unsure -> null
        }

        /** Over, or a question: she and her question show that. */
        fun of(now: Stopping.Phase): Outcome? = when (now) {
            Stopping.Phase.Stopped -> ARRIVED
            Stopping.Phase.Unsure, Stopping.Phase.GoesOn -> MISSED
            is Stopping.Phase.Failed -> when (now.why) {
                StopResult.LATE -> MISSED
                StopResult.OVER, StopResult.QUESTION -> null
                else -> REFUSED
            }
            else -> null
        }

        fun of(now: Beginning.Phase): Outcome? = BEGAN.takeIf { now is Beginning.Phase.Began }
        fun of(now: Ending.Phase): Outcome? = when (now) {
            Ending.Phase.Over -> CLOSED
            Ending.Phase.MovedOn -> MOVED_ON
            else -> null
        }
    }
}

/** The voice of the hive. Null: a page that stands alone is silent. */
val LocalSounds = staticCompositionLocalOf<Sounds?> { null }

/** The hand and the ear hear once what [now] has become. What stood there when the page came is old, and so is that of another [whose]. */
@Composable
internal fun <T> Tells(now: T, whose: Any? = null, outcome: (old: T, now: T) -> Outcome?) {
    val page = LocalView.current
    val sounds = LocalSounds.current
    var last by remember(whose) { mutableStateOf(now) }
    LaunchedEffect(whose, now) {
        val old = last
        if (old == now) return@LaunchedEffect
        last = now
        val end = outcome(old, now) ?: return@LaunchedEffect
        end.touch?.let(page::feels)
        end.tone?.let { sounds?.play(it) }
    }
}

/** [act] with the click of a touch: the honey button, a page that opens, another choice. */
@Composable
internal fun touched(act: () -> Unit): () -> Unit {
    val sounds = LocalSounds.current
    return { sounds?.touch(); act() }
}
