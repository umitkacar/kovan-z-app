package io.github.umitkacar.kovanz.talk

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.TalkText.seen
import io.github.umitkacar.kovanz.talk.TalkRoom.Failure
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate
import io.github.umitkacar.kovanz.talk.TalkRoom.Gate

/**
 * The field at the bottom (TalkField of the iPhone app). Closed, it says why, and the draft stays where it is: in the [TalkRoom],
 * not here. [choice] is null for a talk without files; [places] says how many more may go along. [speaking] is null where nobody can speak.
 */
@Composable
internal fun TalkField(draft: String, write: (String) -> Unit, gate: Gate, canSend: Boolean, hasFiles: Boolean, places: Int, choice: FileChoice?, speaking: Speaking? = null, send: () -> Unit) {
    if (gate != Gate.Open) return Closed(wordsOf(gate), if (gate == Gate.Question) R.drawable.ic_hand else R.drawable.ic_eye)
    LettersUpTo(BESIDE_THE_PAGE) { Open(draft, write, canSend, hasFiles, places, choice, speaking, send) }
}

@Composable
private fun Open(draft: String, write: (String) -> Unit, canSend: Boolean, hasFiles: Boolean, places: Int, choice: FileChoice?, speaking: Speaking?, send: () -> Unit) {
    val colors = LocalPalette.current
    Row(Modifier.testTag("open").onTheGround(), verticalAlignment = Alignment.Bottom) {
        if (choice != null) Clip(places > 0, choice)
        // What stands in the empty field is gone with the first letter, and it is no name for whoever does not see it.
        val name = stringResource(R.string.your_message_to_her)
        val hint = stringResource(if (hasFiles) R.string.write_with_the_file else R.string.write_to_her)
        BasicTextField(
            draft, write, Modifier.testTag("field").weight(1f).padding(start = if (choice == null) 18.dp else 0.dp).semantics { contentDescription = name },
            textStyle = TextStyle(colors.textPrimary, 17.sp), maxLines = 6, cursorBrush = SolidColor(colors.accent), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
        ) { letters ->
            Box(Modifier.heightIn(52.dp).padding(vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
                if (draft.isEmpty()) Text(hint, color = colors.textSecondary, fontSize = 17.sp)
                letters()
            }
        }
        speaking?.speak?.let { EarButton(speaking.ear.phase, it) }
        val words = stringResource(R.string.send)
        Box(Modifier.testTag("send").padding(2.dp).size(48.dp).clip(CircleShape).clickable(canSend, role = Role.Button, onClick = send).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
            Box(Modifier.alpha(if (canSend) 1f else 0.4f).size(38.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_up), null, Modifier.size(20.dp), Color(0xFF291A08))
            }
        }
    }
}

@Composable
private fun Clip(isOn: Boolean, choice: FileChoice) = Box {
    val colors = LocalPalette.current
    val words = stringResource(R.string.add_a_file)
    var isOpen by remember { mutableStateOf(false) }
    Box(Modifier.testTag("clip").padding(2.dp).size(48.dp).clip(CircleShape).clickable(isOn, role = Role.Button) { isOpen = true }.semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_clip), null, Modifier.size(22.dp).alpha(if (isOn) 1f else 0.4f), colors.textSecondary)
    }
    FileWays(isOpen, { isOpen = false }, choice)
}

/** The two ways to choose something, under the button that was pressed. */
@Composable
internal fun FileWays(isOpen: Boolean, close: () -> Unit, choice: FileChoice) {
    val colors = LocalPalette.current
    DropdownMenu(isOpen, close, containerColor = colors.cellLight) {
        @Composable fun Way(@StringRes words: Int, @DrawableRes sign: Int, choose: () -> Unit) = DropdownMenuItem(
            { Text(stringResource(words), color = colors.textPrimary, fontSize = 17.sp) }, { close(); choose() },
            leadingIcon = { Icon(painterResource(sign), null, Modifier.size(20.dp), colors.textSecondary) },
        )
        Way(R.string.photos, R.drawable.ic_photo, choice.photos)
        Way(R.string.pdf_or_text, R.drawable.ic_file, choice.documents)
    }
}

/** In the place of the field: why nothing can be written. */
@Composable
internal fun Closed(@StringRes words: Int, @DrawableRes sign: Int) = LettersUpTo(BESIDE_THE_PAGE) { Row(
    Modifier.testTag("closed").onTheGround().padding(18.dp, 6.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(sign), null, Modifier.size(18.dp), LocalPalette.current.textSecondary)
    Text(stringResource(words), color = LocalPalette.current.textSecondary, fontSize = 15.sp)
} }

@Composable
private fun Modifier.onTheGround(): Modifier {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(24.dp)
    return padding(12.dp, 8.dp).fillMaxWidth().background(colors.cellFill, shape).border(1.dp, colors.cellStroke.copy(alpha = 0.7f), shape).heightIn(52.dp)
}

@StringRes
private fun wordsOf(gate: Gate): Int = when (gate) {
    Gate.Open -> R.string.write_to_her
    Gate.Question -> R.string.answer_the_question_first
    Gate.Ended -> R.string.read_after_the_end
    is Gate.ReadOnly -> when (gate.why) {
        Refusal.Why.SPLIT -> R.string.read_only_split
        Refusal.Why.MANAGED -> R.string.read_only_managed
        Refusal.Why.OLD_CORE -> R.string.read_only_old_core
        else -> R.string.read_only_not_certain
    }
}

/** My message between the phone and the agent (OutgoingWords of the iPhone app). It says "sent" only when the computer said so. */
@Composable
internal fun Outgoing(message: TalkMemory.Outgoing, fate: Fate, takeBack: () -> Unit, openTerminal: (() -> Unit)?) {
    val colors = LocalPalette.current
    val failed = fate is Fate.Failed
    Column(Modifier.testTag("outgoing").fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.End) {
        Box(Modifier.alpha(if (fate == Fate.Sending) 0.75f else 1f)) { MyWords(message.text) }
        FilesOf(message.files.map { TalkFile(it.name, it.kind) })
        val (words, sign) = wordsOf(fate)
        Row(Modifier.testTag("fate").padding(start = 56.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            val color = if (failed) colors.danger else colors.textSecondary
            Icon(painterResource(sign), null, Modifier.size(16.dp), color)
            Text(stringResource(words), color = color, fontSize = 13.sp, textAlign = TextAlign.End)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            if (fate == Fate.Uncertain && openTerminal != null) Act(R.string.open_the_terminal, openTerminal)
            when (fate) {
                is Fate.Waiting -> Act(R.string.take_back, takeBack)
                is Fate.Failed, Fate.Uncertain -> Act(R.string.back_to_the_field, takeBack)
                Fate.Sending, Fate.Unsure, Fate.Sent -> {}
            }
        }
    }
}

@Composable
internal fun Act(@StringRes words: Int, act: () -> Unit) = Box(Modifier.clickable(role = Role.Button, onClick = act).heightIn(48.dp), contentAlignment = Alignment.Center) {
    Text(stringResource(words), color = LocalPalette.current.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
}

private fun wordsOf(fate: Fate): Pair<Int, Int> = when (fate) {
    is Fate.Waiting -> when (fate.why) {
        Refusal.Why.QUESTION -> R.string.goes_after_the_question
        Refusal.Why.DRAFT -> R.string.waits_for_a_draft
        Refusal.Why.SCROLLED -> R.string.waits_for_a_reader
        else -> R.string.goes_when_ready
    } to R.drawable.ic_clock
    Fate.Sending -> R.string.on_its_way to R.drawable.ic_up
    Fate.Sent -> R.string.sent to R.drawable.ic_check
    Fate.Unsure -> R.string.may_have_arrived to R.drawable.ic_info
    Fate.Uncertain -> R.string.look_before_sending_again to R.drawable.ic_info
    is Fate.Failed -> when (fate.why) {
        Failure.ENDED -> R.string.not_sent_ended
        Failure.CHANGED -> R.string.not_sent_changed
        Failure.BAD_TEXT -> R.string.not_sent_bad_text
        Failure.CLOCK -> R.string.not_sent_clock
        Failure.NO_FILE -> R.string.not_sent_no_file
        Failure.NOT_KEPT -> R.string.not_sent_not_kept
    } to R.drawable.ic_failed
}

/** The files that went with my words, by name, under them: at the right in the talk, at the left in a card. */
@Composable
internal fun FilesOf(files: List<TalkFile>, isInACard: Boolean = false) {
    if (files.isEmpty()) return
    val color = LocalPalette.current.textSecondary
    Column(Modifier.fillMaxWidth().padding(start = if (isInACard) 0.dp else 56.dp), Arrangement.spacedBy(4.dp), if (isInACard) Alignment.Start else Alignment.End) {
        for (file in files) Row(Modifier.testTag("went").semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(painterResource(if (file.kind == FileKind.JPEG || file.kind == FileKind.PNG) R.drawable.ic_photo else R.drawable.ic_file), null, Modifier.size(16.dp), color)
            Text(seen(file.name), Modifier.weight(1f, fill = false), color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (file.kind == FileKind.GONE) Text(stringResource(R.string.file_is_gone), color = color, fontSize = 13.sp)
        }
    }
}

/** The text on the screen is the only copy. */
@Composable
internal fun NotSaved() = Row(Modifier.testTag("unsaved").fillMaxWidth().background(LocalPalette.current.accent.copy(alpha = 0.18f)).padding(18.dp, 9.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Icon(painterResource(R.drawable.ic_failed), null, Modifier.size(16.dp), LocalPalette.current.textPrimary)
    Text(stringResource(R.string.text_not_saved), color = LocalPalette.current.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}
