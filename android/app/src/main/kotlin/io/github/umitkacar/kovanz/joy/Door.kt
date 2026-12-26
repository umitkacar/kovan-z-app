package io.github.umitkacar.kovanz.joy

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.Hexagon
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.link.HoneyWords
import io.github.umitkacar.kovanz.link.ON_HONEY

/**
 * The app behind its door. [gate] outlives a turn of the phone, so it belongs into the app's model. While it is closed [hive] is
 * not covered but not there at all: nothing of a talk, a question or a terminal can be seen, touched or read aloud. Where the
 * person was comes back with it.
 */
@Composable
fun BehindTheDoor(gate: AppGate, isNeeded: Boolean, owner: Owner, hive: @Composable () -> Unit) {
    val activity = LocalActivity.current
    val needed by rememberUpdatedState(isNeeded)
    fun knock(byItself: Boolean) { gate.ask(byItself)?.let { id -> owner.ask { gate.answer(id, it) } } }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (closesBehind(isTurning = activity?.isChangingConfigurations == true, isAsking = gate.isAsking, owner.asksOnAPageOfItsOwn)) gate.leave(needed)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { knock(byItself = true) }
    LaunchedEffect(isNeeded) { if (!isNeeded) gate.remove() }

    val kept = rememberSaveableStateHolder()
    if (gate.isOpen) kept.SaveableStateProvider("hive", hive) else DoorPage(gate.isAsking, remember(owner, gate.isAsking) { owner.sign }) { knock(byItself = false) }
}

/** Whether the door closes when the app leaves the front: not for a turn of the phone, and not for its own question. */
internal fun closesBehind(isTurning: Boolean, isAsking: Boolean, asksOnAPageOfItsOwn: Boolean) = !isTurning && !(isAsking && asksOnAPageOfItsOwn)

/** What a person sees while the door is closed (DoorView of the iPhone app): the queen sleeps, and one button wakes her. */
@Composable
internal fun DoorPage(isAsking: Boolean, sign: OwnerSign = OwnerSign.LOCK, open: () -> Unit) = AsleepPage(R.string.the_hive_is_closed, R.string.agents_go_on_working) {
    HoneyButton(!isAsking, press = open) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(sign.picture), null, Modifier.testTag("owner-${sign.name}").size(22.dp), ON_HONEY)
            HoneyWords(stringResource(R.string.open_the_hive))
        }
    }
}

/** The phone keeps its only pairing back: at first words alone, as on the iPhone. When it [stays] so, what a person can do. */
@Composable
internal fun UnreadPage(stays: Boolean, again: () -> Unit) = AsleepPage(R.string.one_moment, if (stays) R.string.pairing_not_readable else R.string.pairing_not_given_yet, isSpoken = true) {
    if (stays) HoneyButton(stringResource(R.string.try_again), press = again)
}

/** [isSpoken]: the words change by themselves, and whoever does not see them hears it. */
@Composable
private fun AsleepPage(title: Int, words: Int, isSpoken: Boolean = false, button: @Composable () -> Unit) {
    val colors = LocalPalette.current
    Column(
        Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing).padding(28.dp, 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The words may be as large as the person needs them: they move, and the button stays in reach.
        Column(Modifier.weight(1f).widthIn(max = 464.dp).verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
            Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(0.87f).background(Brush.verticalGradient(listOf(colors.cellLight, colors.cellFill)), Hexagon(24.dp)), Alignment.Center) {
                Image(painterResource(R.drawable.queen_asleep), null, Modifier.padding(28.dp).fillMaxSize())
            }
            Text(stringResource(title), Modifier.padding(top = 28.dp).semantics { heading() }, colors.textPrimary, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(stringResource(words), Modifier.padding(top = 10.dp).semantics { if (isSpoken) liveRegion = LiveRegionMode.Polite }, colors.textSecondary, fontSize = 17.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
        }
        Box(Modifier.widthIn(max = 464.dp).padding(top = 16.dp)) { button() }
    }
}
