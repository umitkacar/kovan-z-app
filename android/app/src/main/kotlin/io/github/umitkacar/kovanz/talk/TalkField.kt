package io.github.umitkacar.kovanz.talk

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NameOfAFile
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.TalkText.seen
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.link.sentenceMeanwhile
import io.github.umitkacar.kovanz.link.withCode
import io.github.umitkacar.kovanz.pressesWithEnter
import io.github.umitkacar.kovanz.share.FieldWords
import io.github.umitkacar.kovanz.share.Takes
import io.github.umitkacar.kovanz.share.rememberLanding
import io.github.umitkacar.kovanz.share.takesWhatIsPasted
import io.github.umitkacar.kovanz.talk.TalkRoom.Failure
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate
import io.github.umitkacar.kovanz.talk.TalkRoom.Gate
import io.github.umitkacar.kovanz.timeText
import io.github.umitkacar.kovanz.writesOnWhenTurned

/**
 * The field at the bottom (TalkField of the iPhone app). Closed, it says why, and the draft stays where it is: in the [TalkRoom],
 * not here. [choice] is null for a talk without files; [places] says how many more may go along. [speaking] is null where nobody can speak.
 * [list] is null where there is nothing to choose from. [mine] are the words in the field, [draft] those of the room. [focus] leads into the field.
 */
@Composable
internal fun TalkField(draft: () -> String, mine: FieldWords, gate: Gate, canSend: Boolean, hasFiles: Boolean, places: Int, choice: FileChoice?, speaking: Speaking? = null, list: ListToChooseFrom? = null, focus: FocusRequester = remember { FocusRequester() }, /** What is pasted or dropped. Null: nothing is taken, for nobody sees the field. */ takes: Takes? = null, /** The words of another agent lie over it, and the person says what shall be done with them. */ hasCard: Boolean = false, send: () -> Unit) {
    if (gate != Gate.Open) return Closed(wordsOf(gate), if (gate == Gate.Question) R.drawable.ic_hand else R.drawable.ic_eye)
    LettersUpTo(BESIDE_THE_PAGE) { Open(draft(), mine, canSend, hasFiles, places, choice, speaking, list, focus, takes, hasCard, send) }
}

/** Her commands and the sentences of the person. */
internal class ListToChooseFrom(@param:StringRes val name: Int, /** There is one of them, so a button stands in the empty field. */ val hasButton: Boolean, /** Whoever stays in the field finds the list too, also when something stands there. */ val isInTheMenu: Boolean, val open: () -> Unit)

@Composable
private fun Open(draft: String, mine: FieldWords, canSend: Boolean, hasFiles: Boolean, places: Int, choice: FileChoice?, speaking: Speaking?, list: ListToChooseFrom?, focus: FocusRequester, takes: Takes?, hasCard: Boolean, send: () -> Unit) {
    val colors = LocalPalette.current
    val field = mine.field
    val landing = rememberLanding(draft)
    if (landing.isQuoted && draft.startsWith("> ")) QuotedNote(Modifier.padding(horizontal = 18.dp, vertical = 6.dp))
    val own = LocalContext.current.packageName
    val keys = LocalFocusManager.current
    fun sends() {
        // The last key may not have come out of the field yet.
        mine.written()
        send()
    }
    Row(Modifier.testTag("open").takesWhatIsPasted(own, field, landing, takes).onTheGround(landing.isOver), verticalAlignment = Alignment.Bottom) {
        if (choice != null) Clip(places > 0, choice)
        // What stands in the empty field is gone with the first letter, and it is no name for whoever does not see it.
        val name = stringResource(R.string.your_message_to_her)
        val sentences = stringResource(R.string.your_sentences)
        val opens = list?.open?.takeIf { list.isInTheMenu }
        val hint = stringResource(if (hasCard) R.string.write_a_line_of_yours else if (hasFiles) R.string.write_with_the_file else R.string.write_to_her)
        BasicTextField(
            field, Modifier.testTag("field").weight(1f).writesOnWhenTurned(field, focus).padding(start = if (choice == null) 18.dp else 0.dp).offers(sentences, opens)
                .semantics { contentDescription = name; if (opens != null) customActions = listOf(CustomAccessibilityAction(sentences) { opens(); true }) }
                // Whether it can go is asked behind the last key, by the room.
                .pressesWithEnter(keys) { if (field.text.isNotBlank()) sends() },
            textStyle = TextStyle(colors.textPrimary, 17.sp), lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6), cursorBrush = SolidColor(colors.honey), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            decorator = { letters ->
                Box(Modifier.heightIn(52.dp).padding(vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
                    if (draft.isEmpty()) Text(hint, color = colors.textSecondary, fontSize = 17.sp)
                    letters()
                }
            },
        )
        speaking?.speak?.let { EarButton(speaking.ear.phase, it) }
        // Nothing can be sent yet, so its place is free.
        if (list?.hasButton == true && draft.isEmpty() && !hasFiles && !hasCard) CommandsButton(list) else SendButton(canSend, ::sends)
    }
}

/** Words that would have been a command were put into a quotation, and the person hears that. */
@Composable
internal fun QuotedNote(modifier: Modifier = Modifier) = Text(stringResource(R.string.shared_words_are_quoted), modifier.testTag("quoted").semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.honey, fontSize = 13.sp)

/** Over the words that came back into the field, for the next hand that sends them. It stands there always, so the ear hears it. */
@Composable
internal fun MayBeRead(isShown: Boolean) = Box(Modifier.testTag("may-be-read").heightIn(1.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
    if (isShown) Text(stringResource(R.string.she_may_have_read_these), Modifier.padding(horizontal = 18.dp, vertical = 6.dp), LocalPalette.current.honey, fontSize = 13.sp)
}

@Composable
private fun SendButton(canSend: Boolean, send: () -> Unit) {
    val words = stringResource(R.string.send)
    Box(Modifier.testTag("send").padding(2.dp).size(48.dp).clip(CircleShape).clickable(canSend, role = Role.Button, onClick = send).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
        Box(Modifier.alpha(if (canSend) 1f else 0.4f).size(38.dp).background(LocalPalette.current.accent, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_up), null, Modifier.size(20.dp), Color(0xFF291A08))
        }
    }
}

@Composable
private fun CommandsButton(list: ListToChooseFrom) {
    val words = stringResource(list.name)
    Box(Modifier.testTag("commands").padding(2.dp).size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = list.open).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
        Text("/", Modifier.clearAndSetSemantics {}, LocalPalette.current.textSecondary, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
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
            { Text(stringResource(words), color = colors.textPrimary, fontSize = 17.sp) }, { close(); choose() }, Modifier.semantics { role = Role.Button },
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
private fun Modifier.onTheGround(isLit: Boolean = false): Modifier {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(24.dp)
    return padding(12.dp, 8.dp).fillMaxWidth().background(colors.cellFill, shape).landsHere(isLit, shape, colors.cellStroke.copy(alpha = 0.7f)).heightIn(52.dp)
}

/** The frame of a field. It lights up while a finger holds something over it that would land there. */
@Composable
internal fun Modifier.landsHere(isLit: Boolean, shape: Shape, color: Color): Modifier = if (isLit) border(2.5.dp, LocalPalette.current.honey, shape) else border(1.dp, color, shape)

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

/**
 * My message between the phone and the agent (OutgoingWords of the iPhone app). It says "sent" only when the computer said so.
 * [sendNow] is null when she takes nothing in the middle of her work, or when it does not wait for that. [whyNotNow] says why, where her version is the reason.
 */
@Composable
internal fun Outgoing(message: TalkMemory.Outgoing, fate: Fate, /** [TalkRoom.isHeldByHerProgram] */ isHeld: Boolean, sendNow: (() -> Unit)?, whyNotNow: Reach.NotNow?, takeBack: () -> Unit, openTerminal: (() -> Unit)?,
    /** The computer is asked about one: until it answers no button does anything. */ isAsked: Boolean = false,
    /** What it is asked about this one. */ asked: TalkRoom.Asked? = null, /** What it did not answer. */ missed: TalkRoom.Asked? = null,
    /** The first of those that wait there says it whole. */ isFirst: Boolean = true, /** It has been the first for a moment, so a tap on [sendNow] is meant for it. */ isSettled: Boolean = true,
    /** [TalkRoom.hasNoLine] */ hasNoLine: Boolean = false, /** [TalkRoom.noSignature] */ noSignature: NoSignature.Why? = null, /** [TalkRoom.isWantedBack] */ isWanted: Boolean = false,
    /** [TalkRoom.didNotGo] */ didNotGo: Boolean = false, /** The app has begun anew since. */ isOfAnEarlierRun: Boolean = false, /** One of an earlier run is still to go before it. */ isBehind: Boolean = false,
    /** [TalkRoom.removalOf] */ removal: TalkMemory.Removal? = null, /** Whoever removed it has read that she may have it. */ putsAway: () -> Unit = {},
) {
    val colors = LocalPalette.current
    val failed = fate is Fate.Failed
    // A thumb that taps twice has not read that she may have it, and the way back stands where the button before it stood.
    val isDoubt = fate == Fate.Uncertain
    val isRead = hasStoodAMoment(isDoubt to removal) || !isDoubt && removal == null
    // Behind a locked phone nothing was asked, so nobody knows whether the line is there.
    val waitsForTheLine = hasNoLine && noSignature != NoSignature.Why.AWAY && (fate is Fate.Waiting || fate == Fate.Unsure)
    val unsigned = noSignature?.sentenceMeanwhile
    // With the name of her talk it goes from anywhere in the app, else only from here. Behind a new start nobody would see it go elsewhere, and a command means the moment in which it was written.
    val goesFromAnywhere = message.keep?.talk != null && !isOfAnEarlierRun && !isBehind && !message.text.startsWith("/")
    Column(Modifier.testTag("outgoing").fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.End) {
        Box(Modifier.alpha(if (fate == Fate.Sending) 0.75f else 1f)) { MyWords(message.text) }
        FilesOf(message.files.map { TalkFile(it.name, it.kind) })
        // The same words also while it is asked for once more: nobody hears them anew each time.
        val (words, sign) = when {
            isHeld -> stringResource(R.string.goes_when_her_program_ends) to R.drawable.ic_clock
            asked != null -> stringResource(if (asked.isNow) R.string.on_its_way else R.string.asking_the_computer) to R.drawable.ic_up
            // Removed in the Inbox. Its words are no more than this, whatever else is known of it.
            removal != null -> stringResource(wordsOf(removal)) to R.drawable.ic_info
            // No answer makes no doubt smaller, so both are said.
            isWanted -> listOfNotNull(R.string.look_before_sending_again.takeIf { isDoubt }, R.string.you_asked_for_it_back).map { stringResource(it) }.joinToString("\n") to R.drawable.ic_info
            missed != null && (fate is Fate.AtTheComputer || isDoubt) -> listOfNotNull(R.string.look_before_sending_again.takeIf { isDoubt }, if (missed.isNow) R.string.no_word_whether_it_went else R.string.not_taken_back).map { stringResource(it) }.joinToString("\n") to R.drawable.ic_info
            fate is Fate.AtTheComputer && !isFirst -> stringResource(R.string.waits_behind_it, timeText(fate.untilMs)) to R.drawable.ic_clock
            fate is Fate.AtTheComputer -> stringResource(R.string.computer_has_your_message, timeText(fate.untilMs)) to R.drawable.ic_clock
            isBehind && fate is Fate.Waiting -> stringResource(R.string.waits_for_the_one_before) to R.drawable.ic_clock
            waitsForTheLine -> listOfNotNull(R.string.may_have_arrived.takeIf { fate == Fate.Unsure }, unsigned ?: if (goesFromAnywhere) R.string.no_connection_keep_the_app_open else R.string.no_connection_it_goes)
                .map { stringResource(it) }.joinToString("\n") to if (fate == Fate.Unsure) R.drawable.ic_info else R.drawable.ic_clock
            else -> wordsOf(fate).let { (words, sign) -> stringResource(words) to sign }
        }
        // It is no error: the message goes all the same, only later.
        val why = whyNotNow?.let { wordsOf(it) } ?: R.string.did_not_go_now.takeIf { didNotGo && sendNow != null && asked == null }
        val reason = why?.let { stringResource(it) }
        val said = withCode(words)
        // There can be several where the computer keeps them, so the ear hears which one has a new word: always, for a beginning that came later would be heard as one.
        val isNamed = message.keep != null
        val which = "${message.text.lineSequence().first().take(BEGINNING)}: ${listOfNotNull(said.text, reason).joinToString("\n")}"
        Column(Modifier.testTag("fate").padding(start = besideMyWords()).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(6.dp), Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val color = if (failed) colors.danger else colors.textSecondary
                Icon(painterResource(sign), null, Modifier.size(16.dp), color)
                Text(said, Modifier.semantics { if (isNamed) contentDescription = which }, color, fontSize = 13.sp, textAlign = TextAlign.End)
            }
            if (reason != null) Text(reason, color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.End)
        }
        // It waits on the phone and not at the computer: whoever leaves the talk would wait for nothing.
        if (isHeld || !(waitsForTheLine && goesFromAnywhere && unsigned == null) && (fate is Fate.Waiting || waitsForTheLine)) Beside(R.string.keep_this_talk_open)
        // Opening her talk was the word for it.
        else if (isOfAnEarlierRun && fate == Fate.Unsure && !isWanted) Beside(R.string.goes_while_this_talk_is_open)
        // Her work is no news: what else it waits for is.
        if (fate is Fate.AtTheComputer && isFirst && removal == null) wordsOf(fate.why).let { if (fate.isBehind) Beside(R.string.waits_for_the_one_before) else if (it != R.string.goes_when_ready) Beside(it) }
        // They keep their place while the computer is asked: under a finger that taps twice would lie those of the next one.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.End)) {
            if (isDoubt && removal == null && openTerminal != null) Act(R.string.open_the_terminal, openTerminal, isRead)
            if (removal != null) {
                Act(R.string.back_to_the_field, takeBack, !isAsked && isRead, wordsOf(removal))
                if (removal == TalkMemory.Removal.TOO_LATE) Act(R.string.ok, putsAway, !isAsked && isRead, wordsOf(removal))
            } else when (fate) {
                is Fate.Waiting, is Fate.AtTheComputer -> {
                    Act(R.string.take_back, takeBack, !isAsked)
                    if (sendNow != null) Act(R.string.send_now, sendNow, !isAsked && isSettled)
                }
                is Fate.Failed, Fate.Uncertain -> Act(R.string.back_to_the_field, takeBack, !isAsked && isRead, R.string.look_before_sending_again.takeIf { isDoubt })
                Fate.Unsure -> if (message.keep != null) Act(R.string.take_back, takeBack, !isAsked)
                Fate.Sending, Fate.Sent -> {}
            }
        }
        if (sendNow != null) Beside(R.string.she_breaks_off)
    }
}

/** So much of a message says which one it is. */
private const val BEGINNING = 40

/** Large letters need the whole width of a small phone. */
@Composable @ReadOnlyComposable
private fun besideMyWords() = if (hasLargeLetters()) 0.dp else 56.dp

@Composable
private fun Beside(@StringRes words: Int) = Text(stringResource(words), Modifier.testTag("beside").padding(start = besideMyWords()), LocalPalette.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.End)

/** [first]: what the ear hears with the button, for a finger that comes to it without the line above. */
@Composable
internal fun Act(@StringRes words: Int, act: () -> Unit, isOn: Boolean = true, @StringRes first: Int? = null, modifier: Modifier = Modifier) = Box(modifier.clickable(isOn, role = Role.Button, onClick = act).saying(first).heightIn(48.dp).alpha(if (isOn) 1f else 0.45f), contentAlignment = Alignment.Center) {
    Text(stringResource(words), color = LocalPalette.current.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
}

/** Why it came back, in a sentence. */
@StringRes
internal fun wordsOf(why: Kept.Why): Int = if (why == Kept.Why.DROPPED) R.string.you_took_it_back else wordsOf(TalkRoom.fateOf(why)).first

@Composable
private fun Modifier.saying(@StringRes words: Int?): Modifier = if (words == null) this else stringResource(words).let { said -> semantics { stateDescription = said } }

@StringRes
private fun wordsOf(why: Reach.NotNow): Int = when (why) {
    Reach.NotNow.UNTRIED -> R.string.not_now_untried
    Reach.NotNow.FAILS -> R.string.not_now_fails
    Reach.NotNow.OWN_KEYS -> R.string.not_now_own_keys
}

internal fun wordsOf(fate: Fate): Pair<Int, Int> = when (fate) {
    is Fate.Waiting -> Pair(wordsOf(fate.why), R.drawable.ic_clock)
    is Fate.AtTheComputer -> Pair(wordsOf(fate.why), R.drawable.ic_clock)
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
        Failure.GIVEN_ON -> R.string.not_sent_given_on
        Failure.LATE -> R.string.came_back_late
        Failure.CLEARED -> R.string.came_back_cleared
        Failure.SPOKEN -> R.string.came_back_spoken
        Failure.REFUSED -> R.string.came_back_refused
    } to R.drawable.ic_failed
}

@StringRes
private fun wordsOf(why: Refusal.Why): Int = when (why) {
    Refusal.Why.QUESTION -> R.string.goes_after_the_question
    Refusal.Why.DRAFT -> R.string.waits_for_a_draft
    Refusal.Why.SCROLLED -> R.string.waits_for_a_reader
    else -> R.string.goes_when_ready
}

/** The files that went with my words, by name, under them: at the right in the talk, at the left in a card. */
@Composable
internal fun FilesOf(files: List<TalkFile>, isInACard: Boolean = false) {
    if (files.isEmpty()) return
    val color = LocalPalette.current.textSecondary
    Column(Modifier.fillMaxWidth().padding(start = if (isInACard) 0.dp else 56.dp), Arrangement.spacedBy(4.dp), if (isInACard) Alignment.Start else Alignment.End) {
        for (file in files) Row(Modifier.testTag("went").semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(painterResource(if (file.kind == FileKind.JPEG || file.kind == FileKind.PNG) R.drawable.ic_photo else R.drawable.ic_file), null, Modifier.size(16.dp), color)
            val gone: @Composable () -> Unit = { if (file.kind == FileKind.GONE) Text(stringResource(R.string.file_is_gone), color = color, fontSize = 13.sp) }
            // Beside the name there is no room for the word in large letters.
            Column(Modifier.weight(1f, fill = false)) { NameOfAFile(seen(file.name), color = color, fontSize = 13.sp); if (hasLargeLetters()) gone() }
            if (!hasLargeLetters()) gone()
        }
    }
}

/** What stands on the screen is the only copy: the text, or [files] alone. */
@Composable
internal fun NotSaved(files: Boolean = false) = Row(Modifier.testTag("unsaved").fillMaxWidth().background(LocalPalette.current.accent.copy(alpha = 0.18f)).padding(18.dp, 9.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Icon(painterResource(R.drawable.ic_failed), null, Modifier.size(16.dp), LocalPalette.current.textPrimary)
    Text(stringResource(if (files) R.string.files_not_saved else R.string.text_not_saved), color = LocalPalette.current.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}
