package io.github.umitkacar.kovanz.talk

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.talk.TalkMemory.Removal
import io.github.umitkacar.kovanz.tasks.Bar
import kotlinx.coroutines.launch

/** A message that came back, is in doubt or has not left yet. [computer]: what that one is called here; null for the open one. */
class OneBack(val one: CameBack.One, val computer: String?, val of: CameBack) {
    val id: String get() = one.message.id.toString()
    /** All of it stands in another field then. Files do not go along, so whatever has some stays until the person removes it. */
    val goesWhenGiven: Boolean get() = one.message.files.isEmpty()
    /** It has not left this phone, so whoever has changed their mind can still remove it, and nobody gets it. */
    val canBeStopped: Boolean get() = (stands == Stands.HELD || waitsForTheLine) && !one.hasEnded
    /** The phone brings it by itself as soon as there is a line, and no try of it has left. */
    private val waitsForTheLine: Boolean get() = stands == Stands.GOES && one.why == null && one.going is TalkRoom.Fate.Waiting && !one.isReached
    /** It lies on this phone since an earlier run of the app, and only a word of the person sends it. A command was meant for the moment in which it was written. */
    val waitsForAWord: Boolean get() = computer == null && one.why == null && one.going == null && one.agent != null && !one.hasEnded && !one.message.text.startsWith("/") && one.message.isWhole
        // The row shows all of it then: nothing goes that was not seen. A list is no place for more, and a file cannot be looked at there.
        && one.message.files.isEmpty() && one.message.text.length <= 280 && one.message.text.lines().size <= 6
}

/** What a person can do with those that came back, of all computers. */
class AllBack(val all: List<OneBack>, /** Into the field of an agent whom the person chooses then. */ val toAnother: (String) -> Unit, /** One that was removed stands on the disk still. */ val isNotWritten: Boolean, /** One had left in the moment in which it was to be removed. */ val hadGone: Boolean = false, /** The person has read that, and gone on. */ val hasReadIt: () -> Unit = {}, val remove: (OneBack) -> Unit)

/** What the row says of it, and by which sign. */
private enum class Stands(@param:StringRes val title: Int, @param:DrawableRes val sign: Int) {
    HELD(R.string.not_sent_yet, R.drawable.ic_clock), GOES(R.string.on_its_way, R.drawable.ic_up),
    DOUBT(R.string.not_certain_it_arrived, R.drawable.ic_info), BACK(R.string.a_message_came_back, R.drawable.ic_failed),
}

/** The line is there, and the phone still has it in its hand. */
private val OneBack.goesWithAnOpenApp: Boolean get() = one.isReached && stands == Stands.GOES

private val OneBack.stands: Stands get() = when {
    one.going is TalkRoom.Fate.Failed -> Stands.BACK
    // One that was tried is none of these, also when the computer had no room for it.
    one.why == null && (one.going == null || one.isHeld && one.going is TalkRoom.Fate.Waiting) -> Stands.HELD
    one.going != null && !one.isHeld && one.going != TalkRoom.Fate.Uncertain -> Stands.GOES
    one.why == Kept.Why.UNCERTAIN -> Stands.DOUBT
    else -> Stands.BACK
}

/** What came of a removal, in the words of the iPhone app. Whoever has ended has no talk any more to look into. */
@StringRes
internal fun wordsOf(removal: Removal, hasEnded: Boolean = false): Int = when {
    removal == Removal.ASKED -> R.string.removed_no_answer_yet
    hasEnded -> R.string.it_was_on_its_way_already
    else -> R.string.removed_too_late
}

/** The computer is asked about it at this moment. */
internal val OneBack.isAsked: Boolean get() = of.asks == one.message.id

/** What the row and the page say of it, and a screen reader when that has changed. */
internal val OneBack.sentence: Int @StringRes get() = one.removal?.let { wordsOf(it, one.hasEnded) } ?: words

/** A doubt about somebody who still runs is settled at her terminal. Whoever has ended has none. */
private val OneBack.words: Int get() = when (stands) {
    // Behind a new start of the app the words stand in her field, and the person sends them.
    Stands.HELD -> if (one.hasEnded) R.string.she_has_ended_it_did_not_reach_her else if (one.goesWhenOpened) R.string.it_goes_when_her_talk_opens else R.string.it_waits_on_this_phone
    Stands.GOES -> if (one.isReached) wordsOf(checkNotNull(one.going)).first else if (one.going is TalkRoom.Fate.Waiting) R.string.no_connection_keep_the_app_open else R.string.may_have_arrived
    // The tap that leads there to look can be the word for it.
    Stands.DOUBT -> if (one.hasEnded) R.string.she_has_ended_and_may_have_read_it else if (one.goesWhenOpened) R.string.it_can_go_when_her_talk_opens else wordsOf(Kept.Why.UNCERTAIN)
    Stands.BACK -> when (val going = one.going) {
        null -> wordsOf(checkNotNull(one.why))
        else -> if (one.why == null && going == TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED)) R.string.she_has_ended_it_did_not_reach_her else wordsOf(going).first
    }
}

@Composable
internal fun OneBack.whose(): String = listOfNotNull(one.name?.let { stringResource(R.string.to_whom, it) }, computer?.let(TalkText::seen)?.takeIf { it.isNotEmpty() }).joinToString(" · ")

/** In the Inbox: what is the matter with it, to whom it was to go when the computer says so, why, and how it begins. */
@Composable
internal fun CameBackRow(back: OneBack, /** Null: it cannot go from here now. */ sendNow: (() -> Unit)? = null, /** Null: a page of its own has the button, or it is too late for that. */ remove: (() -> Unit)? = null, /** The question has gone, whichever way. */ closed: () -> Unit = {}, modifier: Modifier = Modifier, open: () -> Unit) {
    val colors = LocalPalette.current
    // It can go while the question stands there. Then the question goes too, and does not come again by itself.
    var asks by remember(back.id, remove == null) { mutableStateOf(false) }
    Row(modifier.testTag("came-back").fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(painterResource(back.stands.sign), null, Modifier.size(24.dp), colors.honey)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Text(stringResource(back.stands.title), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            back.whose().takeIf { it.isNotEmpty() }?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
            Text(stringResource(if (back.isAsked) R.string.asking_the_computer else back.sentence), color = colors.textSecondary, fontSize = 15.sp)
            if (back.goesWithAnOpenApp) Text(stringResource(R.string.keep_the_app_open), color = colors.textSecondary, fontSize = 15.sp)
            if (sendNow != null) {
                Text(TalkText.clean(back.one.message.text), Modifier.testTag("goes"), colors.textPrimary, fontSize = 15.sp)
            } else Text(TalkText.cleanLine(back.one.message.text.ifBlank { back.one.message.files.joinToString { it.name } }), color = colors.textSecondary, fontSize = 15.sp, maxLines = if (hasLargeLetters()) 6 else 2, overflow = TextOverflow.Ellipsis)
            // A tap on the row opens her talk, and there it goes. So whoever misses the button by a little does not mean the row.
            if (sendNow != null || remove != null) FlowRow(if (remove == null) Modifier else Modifier.testTag("acts").fillMaxWidth().pointerInput(Unit) { detectTapGestures {} }, Arrangement.spacedBy(20.dp)) {
                if (sendNow != null) Act(R.string.send_now, sendNow)
                // Behind the sentence that she may have it nothing is left to ask.
                if (remove != null) (back.one.removal == Removal.TOO_LATE).let { isRead -> Act(if (isRead) R.string.ok else R.string.remove_it, { if (isRead) remove() else asks = true }, modifier = Modifier.widthIn(min = 88.dp)) }
            }
        }
        Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary.copy(alpha = 0.5f))
    }
    if (remove != null) {
        WhenLeft { asks = false }
        if (asks) {
            DisposableEffect(Unit) { onDispose { closed() } }
            // Several can stand in the list, so it says whose it is.
            val why = "${stringResource(R.string.it_will_not_be_sent)} ${stringResource(R.string.it_stands_only_here)}"
            AsksToRemove(back.id, listOf(back.whose(), why).filter { it.isNotEmpty() }.joinToString("\n"), remove) { asks = false }
        }
    }
}

/** One tap would take the only words away that are left of it. */
@Composable
private fun AsksToRemove(id: String, why: String, remove: () -> Unit, close: () -> Unit) {
    val colors = LocalPalette.current
    AskingWindow(
        close, { LateYes({ close(); remove() }, id) { Text(stringResource(R.string.remove_it), color = colors.danger) } },
        no = { TextButton(close) { Text(stringResource(R.string.cancel), color = colors.honey) } },
        title = { Text(stringResource(R.string.remove_this_message), fontSize = 20.sp) },
        text = { QuestionText { Text(why, fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

/** The whole message of somebody whose talk cannot be opened. Nothing is sent from here. */
@Composable
internal fun CameBackPage(back: OneBack, toAnother: (String) -> Unit, /** As it stood there when the question was asked. */ remove: (OneBack) -> Unit, /** Null: nobody knows her, or she is not there. */ openHers: (() -> Unit)? = null, close: () -> Unit) {
    BackHandler(onBack = close)
    val colors = LocalPalette.current
    val message = back.one.message
    val hasWordsOfAnother = rememberWordsOfAnother(message.text) != null
    // One at a time, also when it is another one.
    val isAsked = back.of.asks != null
    // While the computer is asked nobody knows more of it than before, and the buttons keep their places.
    val before = remember(back.id) { arrayOf(back) }
    val shown = if (back.isAsked) before[0] else back
    SideEffect { before[0] = shown }
    val removal = shown.one.removal
    // The word may have changed under the finger. Also when the computer has let go of it, she may have read it.
    val isDoubt = shown.one.why == Kept.Why.UNCERTAIN
    val isRead = hasStoodAMoment(back.id to shown.sentence) || !isDoubt
    // Whoever leaves the page wants it no longer.
    val asking = rememberCoroutineScope()
    var asks by remember(back.id) { mutableStateOf(false) }
    // It can leave while the question stands there, and the person has read of it before.
    val asked = remember(back.id, asks) { back }
    // What the computer says of it stands below the buttons. It has its room on the glass before it comes: a screen reader says only what comes onto the glass.
    val word = remember { BringIntoViewRequester() }
    // What came of the removal takes the place of the sentence above them.
    val outcome = remember { BringIntoViewRequester() }
    val began = remember(back.id) { removal }
    LaunchedEffect(removal) { if (removal != began) { withFrameNanos {}; outcome.bringIntoView() } }
    LaunchedEffect(back.id) { back.of.isOpened() }
    Box(Modifier.testTag("came-back-page").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
            Bar(stringResource(shown.stands.title), close)
            back.whose().takeIf { it.isNotEmpty() }?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
            MyWords(message.text)
            FilesOf(message.files.map { TalkFile(it.name, it.kind) })
            Text(stringResource(shown.sentence), Modifier.testTag("why").bringIntoViewRequester(outcome).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.textPrimary, fontSize = 15.sp)
            if (shown.goesWithAnOpenApp) Text(stringResource(R.string.keep_the_app_open), color = colors.textPrimary, fontSize = 15.sp)
            if (message.files.isNotEmpty()) Text(stringResource(R.string.its_files_stay_behind), color = colors.textSecondary, fontSize = 15.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                if (message.text.isNotBlank()) {
                    // The words of another agent go on from her own page alone: there it is known where she works, and on which computer.
                    // And whoever may have it is asked before anybody else is.
                    if (!hasWordsOfAnother && removal != Removal.TOO_LATE) Act(R.string.give_it_to_another_agent, {
                        // What came back is free. Of any other her own talk or the computer has to let go first.
                        if (back.one.why != null && !isDoubt) toAnother(message.text) else asking.launch { word.bringIntoView(); if (back.of.frees(message.id)) toAnother(message.text) }
                    }, !isAsked && isRead, shown.sentence.takeIf { isDoubt })
                    CopyButton(message.text)
                }
                when (removal) {
                    null -> Act(R.string.remove_it, { asks = true; asking.launch { word.bringIntoView() } }, !isAsked)
                    // Each look asks for it by itself.
                    Removal.ASKED -> {}
                    Removal.TOO_LATE -> Act(R.string.ok, { remove(back) }, !isAsked && isRead)
                }
                // It comes while the page stands here, for a row of the Inbox leads there by itself. So it is the last one, and moves none away under a finger.
                if (openHers != null) {
                    val counts = hasStoodAMoment()
                    Act(R.string.open_her_talk, openHers, !isAsked && counts)
                }
            }
            // It stands there always, and has the room of a line. Without a width Android would take it for nothing and go to the head of the page instead.
            Box(Modifier.testTag("stays").bringIntoViewRequester(word).fillMaxWidth().heightIn(20.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                val said = if (isAsked) R.string.asking_the_computer else when (back.of.no?.takeIf { it.first == message.id }?.second) {
                    CameBack.No.NOT_FREED -> R.string.the_computer_did_not_answer_look
                    CameBack.No.BEGUN -> R.string.she_may_have_it
                    null -> null
                }
                LaunchedEffect(said) { if (said != null) { withFrameNanos {}; word.bringIntoView() } }
                if (said != null) Text(stringResource(said), color = colors.honey, fontSize = 13.sp)
            }
        }
    }
    WhenLeft { asks = false }
    // Of one that came back for certain, or that nobody can be asked for, nothing can be promised.
    val mayStillGo = !back.one.hasEnded && (back.one.why == null || isDoubt && back.one.canBeAsked)
    if (asks) AsksToRemove(back.id, listOfNotNull(R.string.it_will_not_be_sent.takeIf { mayStillGo }, R.string.it_stands_only_here).map { stringResource(it) }.joinToString(" "), { remove(asked) }) { asks = false }
}
