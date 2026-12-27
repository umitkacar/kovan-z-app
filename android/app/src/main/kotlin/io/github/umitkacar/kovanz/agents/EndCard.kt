package io.github.umitkacar.kovanz.agents

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NoForeignWindows
import io.github.umitkacar.kovanz.NotAllowed
import io.github.umitkacar.kovanz.OneLine
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.SafeStart
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.allowsOnlyInSight
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hive.CellBee
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.look
import io.github.umitkacar.kovanz.hive.worker
import io.github.umitkacar.kovanz.joy.Outcome
import io.github.umitkacar.kovanz.terminal.CLAUDE_CODE
import io.github.umitkacar.kovanz.joy.Tells
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.seesTheSightFree
import io.github.umitkacar.kovanz.talk.Covered

/** At the head of her page alone, never in a list: whoever closes her stands on her page. */
@Composable
internal fun MoreOfHer(/** What is not committed in her folder. */ changes: () -> Unit, /** Null: nobody can end her from here. */ close: (() -> Unit)?) = Box {
    val colors = LocalPalette.current
    val words = stringResource(R.string.more)
    var isOpen by remember { mutableStateOf(false) }
    Box(Modifier.testTag("more").size(48.dp).clickable(role = Role.Button) { isOpen = true }.semantics { contentDescription = words }, Alignment.Center) {
        Icon(painterResource(R.drawable.ic_more), null, Modifier.size(20.dp), colors.textPrimary)
    }
    DropdownMenu(isOpen, { isOpen = false }, containerColor = colors.cellLight) {
        DropdownMenuItem(
            { Text(stringResource(R.string.changes_in_this_folder), color = colors.textPrimary, fontSize = 17.sp) }, { isOpen = false; changes() }, Modifier.semantics { role = Role.Button },
            leadingIcon = { Icon(painterResource(R.drawable.ic_file), null, Modifier.size(20.dp), colors.textPrimary) },
        )
        if (close != null) DropdownMenuItem(
            { Text(stringResource(R.string.close_this_agent), color = colors.danger, fontSize = 17.sp) }, { isOpen = false; close() }, Modifier.semantics { role = Role.Button },
            leadingIcon = { Icon(painterResource(R.drawable.ic_clear), null, Modifier.size(20.dp), colors.danger) },
        )
    }
}

/**
 * The one question before she is closed: who she is, what she does now, what is lost and what stays (EndCard of the iPhone app).
 * [pane]: null when she is not in the last reading any more. [place]: her session, for a reading that does not name her folder.
 */
@Composable
internal fun EndCard(ending: Ending, name: String, place: String, pane: Pane?, end: () -> Unit, openTerminal: (() -> Unit)?, done: () -> Unit) {
    val colors = LocalPalette.current
    val phase = ending.phase
    val moment = pane?.reach?.moment
    Tells(phase, ending) { _, now -> Outcome.of(now) }
    // While the word is on its way nobody leaves it behind.
    Dialog({ if (phase != Ending.Phase.Sending) done() }) {
        NoForeignWindows()
        var held by remember { mutableStateOf<NotAllowed?>(null) }
        Column(
            Modifier.testTag("ending").seesTheSightFree { held = null }.widthIn(max = 480.dp).background(colors.background, RoundedCornerShape(28.dp)).verticalScroll(rememberScrollState()).padding(20.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Head(name, place, pane, isOpen = phase != Ending.Phase.Over && (phase !is Ending.Phase.Failed || phase.why == CloseResult.LATE))
            when {
                phase == Ending.Phase.Idle || phase is Ending.Phase.Asks -> {
                    Now(pane)
                    if (pane?.isBackground == true || pane?.reach?.runsBehind == true) Word(R.string.program_ends_with_her, colors.of(PaneLook.Tone.HONEY))
                    Word(R.string.her_talk_stays, colors.textSecondary)
                    held?.let { Covered(it) }
                    val start = remember { SafeStart() }
                    Column(start.answers) {
                        Box(start.yes) { Close(pane != null, R.string.she_rests_with_words_in_her_field.takeIf { pane?.keepsHerOpen == true }, Modifier.allowsOnlyInSight { held = it }, end) }
                        Box(start.no) { Plain(R.string.keep_her, done) }
                    }
                }
                phase == Ending.Phase.Sending -> Row(Modifier.testTag("closing").fillMaxWidth().heightIn(60.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp).clearAndSetSemantics {}, colors.honey, 2.dp)
                    Word(R.string.closing, colors.textSecondary)
                }
                phase == Ending.Phase.MovedOn || phase == Ending.Phase.Failed(CloseResult.LATE) -> {
                    Word(if (phase == Ending.Phase.MovedOn) R.string.she_has_moved_on else R.string.too_late_nothing_closed, colors.of(PaneLook.Tone.HONEY))
                    Now(pane)
                    Column {
                        HoneyButton(stringResource(R.string.look_again), moment != null) { moment?.let(ending::ask) }
                        Plain(R.string.keep_her, done)
                    }
                }
                phase == Ending.Phase.Over -> {
                    Word(R.string.closed_talk_stays, colors.textPrimary)
                    HoneyButton(stringResource(R.string.ok), press = done)
                }
                phase is Ending.Phase.Failed -> {
                    Word(phase.why.sentence, colors.danger)
                    Column {
                        if (phase.why == CloseResult.UNCERTAIN && openTerminal != null) HoneyButton(stringResource(R.string.open_the_terminal), press = openTerminal)
                        Plain(R.string.ok, done)
                    }
                }
            }
        }
    }
}

@Composable
private fun Head(name: String, place: String, pane: Pane?, /** The question still stands. */ isOpen: Boolean) = Row(Modifier.semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    val colors = LocalPalette.current
    CellBee(pane?.look ?: PaneLook.DOWN, pane?.worker ?: Worker.of(name))
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(if (isOpen) stringResource(R.string.close_her, name) else name, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        OneLine(cleanLine(pane?.reach?.folder ?: place), color = colors.textSecondary, fontSize = 15.sp)
        ComputerLine()
    }
}

/** What she does at this moment, and what that means for a closing. */
@Composable
private fun Now(pane: Pane?) = Column(Modifier.testTag("now").fillMaxWidth().background(LocalPalette.current.cellFill, RoundedCornerShape(22.dp)).padding(16.dp), Arrangement.spacedBy(6.dp)) {
    val colors = LocalPalette.current
    val warning = colors.of(PaneLook.Tone.HONEY)
    when (pane?.state) {
        null -> Word(R.string.not_there_now, colors.textSecondary)
        Pane.State.WORKING -> Word(R.string.ends_in_the_middle, warning)
        Pane.State.BLOCKED -> Word(R.string.question_goes_with_her, warning)
        Pane.State.IDLE, Pane.State.DONE -> Word(R.string.she_rests_now, colors.textPrimary)
        // Whoever cannot be read does not rest.
        Pane.State.DOWN -> Word(pane.look.word, colors.textSecondary)
        Pane.State.UNKNOWN -> when {
            // A turn that has failed has its own word.
            pane.hasFailed -> Word(pane.look.word, colors.textSecondary)
            pane.keepsHerOpen -> Word(R.string.she_rests_with_words_in_her_field, colors.textPrimary)
            else -> Word(R.string.not_known_whether_she_works, warning)
        }
    }
    pane?.task?.let { cleanLine(it) }?.takeIf { it.isNotBlank() }?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
}

/** Words that nobody has sent are never lost by a closing: the computer refuses it. A question of Codex can stand over her field, and nobody would know of it. */
private val Pane.keepsHerOpen get() = holdsDraft && agent == CLAUDE_CODE

@Composable
private fun Word(@StringRes words: Int, color: Color) = Text(stringResource(words), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color, fontSize = 15.sp)

@Composable
private fun Close(isThere: Boolean, /** Why it cannot be pressed now, for the ear. */ @StringRes waits: Int?, inSight: Modifier, press: () -> Unit) {
    val isOn = isThere && waits == null
    val why = waits?.let { stringResource(it) }
    Box(
        Modifier.testTag("close").then(inSight).fillMaxWidth().background(Color(0xFF9C1F4A).copy(alpha = if (isOn) 1f else 0.4f), RoundedCornerShape(16.dp)).clickable(isOn, role = Role.Button, onClick = press)
            .semantics { if (why != null) stateDescription = why }.heightIn(52.dp).padding(12.dp),
        Alignment.Center,
    ) { Text(stringResource(R.string.close), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun Plain(@StringRes words: Int, press: () -> Unit) = Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = press).heightIn(48.dp), Alignment.Center) {
    Text(stringResource(words), color = LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@get:StringRes private val CloseResult.sentence: Int get() = when (this) {
    CloseResult.DRAFT -> R.string.close_draft
    CloseResult.SCROLLED -> R.string.close_scrolled
    CloseResult.UNCLEAR -> R.string.close_unclear
    CloseResult.CHANGED -> R.string.close_changed
    CloseResult.UNCERTAIN -> R.string.close_uncertain
    CloseResult.NO_ANSWER -> R.string.close_no_answer
    CloseResult.UNSIGNED -> R.string.could_not_sign
    CloseResult.NOT_REACHED -> R.string.the_computer_did_not_answer_look
    CloseResult.CLOCK -> R.string.clocks_too_far_apart
    else -> R.string.close_not_possible
}
