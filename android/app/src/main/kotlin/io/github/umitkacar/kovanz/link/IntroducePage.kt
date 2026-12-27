package io.github.umitkacar.kovanz.link

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.Command
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OnCommand
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.link.IntroductionRoom.Failure
import io.github.umitkacar.kovanz.link.IntroductionRoom.Phase

/** One more computer without a QR code: the open one brings the phone there (IntroducePage of the iPhone app). Says first whom the person trusts with it. */
@Composable
internal fun IntroducePage(phase: Phase, /** As the owner of the open computer calls it. */ name: String, /** How the open one is called here. */ from: String, /** What the new one is called here. */ named: (PairedComputer) -> String, begin: () -> Unit, goOn: () -> Unit, open: (PairedComputer) -> Unit, close: () -> Unit) {
    val colors = LocalPalette.current
    val there = TalkText.seen(name)
    // While it runs nobody leaves by a slip of the thumb.
    BackHandler { if (!phase.isBusy) close() }
    for (command in Command.entries) OnCommand(command, act = null)
    Box(Modifier.testTag("introduce").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.add_a_computer), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Column(Modifier.fillMaxWidth().background(colors.cellFill, RoundedCornerShape(22.dp)).padding(16.dp), Arrangement.spacedBy(16.dp)) {
                when (phase) {
                    Phase.Idle -> {
                        val said = stringResource(R.string.from_one_to_the_other, from, there)
                        Text("$from → $there", Modifier.clearAndSetSemantics { contentDescription = said }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.whom_you_trust, there, from, there, from, there), color = colors.textPrimary, fontSize = 15.sp, lineHeight = 21.sp)
                        HoneyButton(stringResource(R.string.add_this_one, there), press = begin)
                    }
                    Phase.AsksOwner -> Waits(stringResource(R.string.waits_for_the_owner))
                    Phase.Calls -> Waits(stringResource(R.string.one_calls_the_other, from, there))
                    Phase.Pairs -> Waits(stringResource(R.string.pairing_runs))
                    is Phase.SameName -> {
                        Said(stringResource(R.string.known_name_new_certificate), colors.honey)
                        HoneyButton(stringResource(R.string.pair), press = goOn)
                    }
                    is Phase.Done -> Done(phase.computer, named(phase.computer), open)
                    is Phase.Failed -> {
                        Said(words(phase.failure, from, there), colors.danger)
                        if (mayHelp(phase.failure)) HoneyButton(stringResource(R.string.add_this_one, there), press = begin)
                    }
                }
            }
            if (!phase.isBusy) PlainButton(stringResource(R.string.close), close)
        }
    }
}

@Composable
private fun Said(words: String, color: Color) = Text(withCode(words), Modifier.testTag("said").semantics { liveRegion = LiveRegionMode.Polite }, color, fontSize = 17.sp, lineHeight = 23.sp)

@Composable
private fun Waits(words: String) = Row(Modifier.fillMaxWidth().heightIn(60.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    CircularProgressIndicator(Modifier.size(24.dp).clearAndSetSemantics {}, LocalPalette.current.honey, 2.dp)
    Text(words, color = LocalPalette.current.textPrimary, fontSize = 17.sp)
}

@Composable
private fun ColumnScope.Done(computer: PairedComputer, name: String, open: (PairedComputer) -> Unit) {
    val colors = LocalPalette.current
    Text(stringResource(R.string.is_on_this_phone, name), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SelectionContainer { Text(beginning(computer.id), Modifier.testTag("signs"), colors.textPrimary, fontSize = 17.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold) }
        Text(stringResource(R.string.same_signs_there), color = colors.textSecondary, fontSize = 13.sp)
    }
    HoneyButton(stringResource(R.string.open_its_hive)) { open(computer) }
}

/** Whether the same wish can end otherwise. */
internal fun mayHelp(failure: Failure) = when (failure) {
    Failure.Known, Failure.NoRoom, Failure.NotAllowed -> false
    is Failure.Not -> failure.why != Refusal.Why.ITSELF && failure.why != Refusal.Why.NO_NAME
    else -> true
}

@Composable
private fun words(failure: Failure, from: String, there: String): String {
    @Composable fun one(@StringRes id: Int, vararg names: String) = stringResource(id, *names)
    return when (failure) {
        Failure.NoLock -> one(R.string.no_lock_nobody_brought, there)
        Failure.NotYou -> one(R.string.nothing_was_asked)
        is Failure.Not -> when (failure.why) {
            Refusal.Why.NO_NAME -> one(R.string.does_not_know_it_any_more, from, there)
            Refusal.Why.NO_WAY -> one(R.string.no_way_there, from, there)
            Refusal.Why.OFF -> one(R.string.introductions_are_off, there)
            Refusal.Why.ITSELF -> one(R.string.the_same_computer)
            else -> one(R.string.no_host_there, there)
        }
        Failure.Busy -> one(R.string.brings_somebody_else, from)
        Failure.NotAllowed -> one(R.string.phone_may_not, from)
        Failure.NoAnswer -> one(R.string.named_one_did_not_answer, from)
        Failure.Known -> one(R.string.known_nothing_changed)
        Failure.NoRoom -> one(R.string.eight_are_the_most)
        is Failure.OutOfReach -> one(if (failure.mayBeListed) R.string.out_of_reach_perhaps_listed else R.string.out_of_reach, there)
        Failure.Refused -> one(R.string.time_was_over, there)
        Failure.NotSaved -> one(R.string.not_kept, there)
        is Failure.NoKey -> one(when (failure.why) {
            NoSignature.Why.NO_SCREEN_LOCK -> R.string.needs_screen_lock
            NoSignature.Why.NOT_RELEASED -> R.string.unlock_once
            else -> R.string.could_not_sign
        })
    }
}
