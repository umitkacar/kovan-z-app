package io.github.umitkacar.kovanz.hive

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.talk.CameBackRow
import io.github.umitkacar.kovanz.talk.OneBack
import java.util.Locale
import kotlinx.coroutines.launch

/** Who waits for the person, what is good to know, and what one agent hands to another (InboxView of the iPhone app). */
@Composable
internal fun InboxPage(reading: HiveReading, modifier: Modifier = Modifier, /** Whose page stands beside the list. */ beside: Pair<String, String>? = null, /** The way through all of them. Null: there is none to go. */ goesThrough: (@Composable () -> Unit)? = null, /** Leads to what happened since the person looked last. Null: there is no such page. */ happened: (() -> Unit)? = null, /** Leads to the two lists of the owner. Null: this phone sees none. */ board: (() -> Unit)? = null, /** The person has seen that these are done. */ sees: (List<Pane>) -> Unit = {}, /** Those of my messages that came back. */ back: List<OneBack> = emptyList(), reads: (OneBack) -> Unit = {}, /** Leads to what the person allowed and denied from here. Null: nothing yet. */ answers: (() -> Unit)? = null, open: (Session, Pane) -> Unit) {
    val colors = LocalPalette.current
    val inbox = reading.inbox
    LazyColumn(modifier.testTag("inbox").fillMaxSize().background(colors.background), rememberReadersPlace(), PaddingValues(16.dp)) {
        item { Text(stringResource(R.string.inbox), Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold) }
        if (reading.isOld) item { OldReading(reading) }
        // The phone knows these by itself, before a computer has answered.
        if (!reading.isRead) { cameBack(back, reads); return@LazyColumn }
        if (inbox == null || !inbox.isComplete) item { Note(stringResource(R.string.items_may_be_missing)) }
        val calls = inbox?.calls.orEmpty()
        if (calls.isEmpty() && back.isEmpty() && inbox?.isComplete == true) item { NobodyWaits() }
        section(R.string.waiting_for_you, PaneLook.Tone.CORAL, calls, reading, beside, open)
        // Below them: it comes with the second one, and pushes no row away under a thumb.
        if (goesThrough != null) item("round") { Box(Modifier.padding(top = 20.dp)) { goesThrough() } }
        cameBack(back, reads)
        // Below whoever waits, and above the rest: the first question of somebody who was away.
        if (happened != null) item("happened") { Way(stringResource(R.string.what_happened), R.drawable.ic_clock, happened) }
        if (answers != null) item("answers") { Way(stringResource(R.string.my_answers), R.drawable.ic_hand, answers) }
        if (board != null) item("board") { Way(stringResource(R.string.the_agents_board), R.drawable.ic_board, board) }
        section(R.string.news, PaneLook.Tone.LEAF, reading.news, reading, beside, open, sees)
        for (error in inbox?.errors.orEmpty()) item { Note(cleanLine(error)) }
    }
}

private fun LazyListScope.section(@StringRes head: Int, tone: PaneLook.Tone, items: List<Inbox.Item>, reading: HiveReading, beside: Pair<String, String>?, open: (Session, Pane) -> Unit, sees: (List<Pane>) -> Unit = {}) {
    if (items.isEmpty()) return
    // Those that stand here now: one that ends between the look and the press is not among them.
    val ends = items.mapNotNull(reading::end)
    item("head\n$head") {
        // With large letters the two stand below each other.
        FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, top = 20.dp, bottom = 8.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            HeadWords(head, tone)
            if (ends.isNotEmpty()) AllSeen { sees(ends) }
        }
    }
    fun isOpen(item: Inbox.Item) = beside != null && reading.page(item)?.let { (session, pane) -> session.id to pane.id } == beside
    // Whoever goes from one list to the other is another row there: the reader stays here, and is not taken along.
    rows(items, ::isOpen, key = { "$head\n${it.kind}\n${it.session}\n${it.id}" }) { item ->
        val page = reading.page(item)
        val pane = page?.second
        val locale = LocalConfiguration.current.locales[0]
        // It goes on while nothing is new, and her row is composed anew only when the words change.
        val age by remember(reading.times, item, locale) { derivedStateOf { reading.age(item)?.let { ageText(locale, it) } } }
        val task = cleanLine(item.task)
        if (item.isPane) {
            // The name she has in the hive. The Inbox's own when she is not in this reading, and then nothing opens.
            val name = page?.let { (session, pane) -> session.labels[pane.id] } ?: cleanLine(item.name ?: item.id)
            val note = listOfNotNull(age, if (item.needsReview) stringResource(R.string.needs_review) else null).joinToString(" · ")
            val row: @Composable (Modifier) -> Unit = { AgentRow(item.look, pane?.worker ?: Worker.of(name), name, stateText(item.state), task, note = note, isOpen = isOpen(item), modifier = it, open = page?.let { (session, pane) -> { open(session, pane) } }) }
            val end = reading.end(item)
            // Whoever cannot go with a swipe stays: without this it would be a tap that opens her page. The next one in a place has not been swiped.
            if (end == null) row(Modifier.draggable(rememberDraggableState {}, Orientation.Horizontal)) else key(end.reach?.agent, end.reach?.doneMs) { GoesWithASwipe(isOpen(item), { sees(listOf(end)) }, row) }
        } else Handoff(item, task, age)
    }
}

/** My messages that did not reach an agent. They call the person too, but nobody asks anything there. */
private fun LazyListScope.cameBack(back: List<OneBack>, reads: (OneBack) -> Unit) {
    if (back.isEmpty()) return
    item("head\n${R.string.came_back}") { Head(R.string.came_back, PaneLook.Tone.CORAL) }
    rows(back, key = { "back\n${it.id}" }) { one -> CameBackRow(one) { reads(one) } }
}

@Composable
private fun HeadWords(@StringRes head: Int, tone: PaneLook.Tone) = Text(stringResource(head), Modifier.semantics { heading() }, color = LocalPalette.current.of(tone), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Head(@StringRes head: Int, tone: PaneLook.Tone) = Box(Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp)) { HeadWords(head, tone) }

@Composable
private fun AllSeen(press: () -> Unit) = Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = press).heightIn(48.dp).padding(horizontal = 16.dp), Alignment.Center) {
    Text(stringResource(R.string.all_seen), color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

/** A swipe takes her out of the news. Whoever does not swipe has the same word as an action of her row, the button over the list, or her page. */
@Composable
private fun GoesWithASwipe(isOpen: Boolean, sees: () -> Unit, row: @Composable (Modifier) -> Unit) {
    val colors = LocalPalette.current
    val words = stringResource(R.string.seen)
    val scope = rememberCoroutineScope()
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state, {
            // The row has the word for the ear.
            if (state.dismissDirection == SwipeToDismissBoxValue.EndToStart) Box(Modifier.fillMaxSize().background(colors.honey).clearAndSetSemantics {}.padding(horizontal = 20.dp), Alignment.CenterEnd) {
                Text(words, color = colors.background, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        // Where the word was not taken the row comes back.
        enableDismissFromStartToEnd = false, onDismiss = { sees(); scope.launch { state.reset() } },
    ) { Box(Modifier.fillMaxWidth().background(colors.cellFill).standsBeside(isOpen)) { row(Modifier.semantics { customActions = listOf(CustomAccessibilityAction(words) { sees(); true }) }) } }
}

/** From one agent to another. It has no page to open. */
@Composable
internal fun Handoff(item: Inbox.Item, task: String, age: String?) {
    val colors = LocalPalette.current
    Column(Modifier.testTag("handoff").fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
        Text(stringResource(R.string.handoff, cleanLine(item.from), cleanLine(item.to)), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(stateText(item.state), color = colors.ofState(item.state), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (task.isNotBlank()) Text(task, color = colors.textSecondary, fontSize = 15.sp, maxLines = if (hasLargeLetters()) 6 else 2, overflow = TextOverflow.Ellipsis)
        if (age != null) Text(age, color = colors.textSecondary, fontSize = 13.sp)
    }
}

@Composable
internal fun Way(words: String, @DrawableRes picture: Int, open: () -> Unit, modifier: Modifier = Modifier.padding(top = 20.dp)) = Row(
    modifier.clip(RoundedCornerShape(26.dp)).background(LocalPalette.current.cellFill).clickable(role = Role.Button, onClick = touched(open)).fillMaxWidth().heightIn(56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    val colors = LocalPalette.current
    Icon(painterResource(picture), null, Modifier.size(24.dp), colors.honey)
    Text(words, Modifier.weight(1f), colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary.copy(alpha = 0.5f))
}

@Composable
private fun Note(words: String) = Text(words, Modifier.padding(vertical = 8.dp), color = LocalPalette.current.of(PaneLook.Tone.HONEY), fontSize = 15.sp)

/** Good news with a face: nobody stands still because of the person. */
@Composable
private fun NobodyWaits() = Column(Modifier.fillMaxWidth().padding(vertical = 26.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    val colors = LocalPalette.current
    Image(painterResource(R.drawable.queen_still), null, Modifier.size(104.dp))
    Text(stringResource(R.string.nothing_needs_you), Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    Text(stringResource(R.string.the_queen_brings_her), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
}

/** How she looks in this list. Her word is always the item's own: nobody is hidden because this app does not know her state. */
internal val Inbox.Item.look: PaneLook get() = when (state) {
    "blocked" -> PaneLook.NEEDS_YOU
    Inbox.TURN_FAILED -> PaneLook.FAILED
    "idle", Inbox.UNSENT_INPUT -> PaneLook.STANDBY
    "working" -> PaneLook.WORKING
    "done" -> PaneLook.DONE
    "down" -> PaneLook.DOWN
    else -> PaneLook.UNKNOWN
}

/** The colour of the word at a handoff (StateBadge of the iPhone app). A word of tomorrow has the one that says nothing. */
private fun Palette.ofState(state: String): Color = when (state) {
    "working", "running", "accepted", "verified", "result", "partial", Inbox.UNSENT_INPUT -> of(PaneLook.Tone.HONEY)
    "blocked", "needs you", "needs_input" -> of(PaneLook.Tone.CORAL)
    "failed", Inbox.TURN_FAILED, "expired", "orphaned", "offline" -> danger
    "done", "ok" -> of(PaneLook.Tone.LEAF)
    "standby", "idle", "waiting", "pending" -> of(PaneLook.Tone.WAX)
    else -> of(PaneLook.Tone.GRAY)
}

/** KOVAN's word in the person's language, as it came where this app has none for it. */
@Composable
private fun stateText(state: String): String = stateWord(state)?.let { stringResource(it) } ?: cleanLine(state)

/** The states of a pane, a handoff and a job (Words of the iPhone app). Null: a word of tomorrow. */
@StringRes
internal fun stateWord(state: String): Int? = when (state) {
    "working", "running" -> R.string.state_working
    "needs you", "blocked" -> R.string.state_needs_you
    "standby", "idle" -> R.string.state_standby
    "background" -> R.string.state_background
    "done" -> R.string.state_done
    "down" -> R.string.state_down
    "unknown" -> R.string.state_unknown
    "waiting" -> R.string.state_waiting
    "offline" -> R.string.state_offline
    "pending" -> R.string.state_pending
    "assigning" -> R.string.state_assigning
    "accepted" -> R.string.state_accepted
    "verified" -> R.string.state_verified
    "result" -> R.string.state_result
    "ok" -> R.string.state_ok
    "partial" -> R.string.state_partial
    "failed" -> R.string.state_failed
    "expired" -> R.string.state_expired
    "orphaned" -> R.string.state_orphaned
    "needs_input" -> R.string.state_needs_input
    Inbox.UNSENT_INPUT -> R.string.state_unsent_input
    Inbox.TURN_FAILED -> R.string.state_turn_failed
    else -> null
}

/** "3 min", "1 hr, 5 min": the two largest parts, in the words of the person's language. */
internal fun ageText(locale: Locale, ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val parts = listOf(seconds / 86_400 to MeasureUnit.DAY, seconds / 3_600 % 24 to MeasureUnit.HOUR, seconds / 60 % 60 to MeasureUnit.MINUTE, seconds % 60 to MeasureUnit.SECOND)
        .filter { it.first > 0 }.take(2).ifEmpty { listOf(0L to MeasureUnit.SECOND) }
    return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).formatMeasures(*parts.map { (n, unit) -> Measure(n, unit) }.toTypedArray())
}

/** At the bottom, as on the iPhone. [waiting]: the number at the Inbox, in words for whoever hears it. */
@Composable
internal fun Places(isInbox: Boolean, waiting: Int, modifier: Modifier = Modifier, hive: () -> Unit, inbox: () -> Unit, settings: (() -> Unit)?) = LettersUpTo(BESIDE_THE_PAGE) {
    val colors = LocalPalette.current
    Row(modifier.testTag("places").fillMaxWidth().background(colors.cellFill), Arrangement.Center) {
        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().selectableGroup()) {
            @Composable fun Place(@StringRes words: Int, @DrawableRes sign: Int, isHere: Boolean, count: Int = 0, go: () -> Unit) {
                val tone = if (isHere) colors.honey else colors.textSecondary
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).selectable(isHere, role = Role.Tab, onClick = go).heightIn(56.dp).padding(4.dp, 6.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Box {
                        Icon(painterResource(sign), null, Modifier.padding(horizontal = 12.dp).size(22.dp), tone)
                        if (count > 0) {
                            val spoken = stringResource(R.string.waiting_for_you) + ": " + count
                            Box(Modifier.testTag("number").align(Alignment.TopEnd).widthIn(min = 18.dp).background(colors.coral, CircleShape).clearAndSetSemantics { contentDescription = spoken }.padding(horizontal = 5.dp), Alignment.Center) {
                                Text(count.toString(), color = colors.background, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Text(stringResource(words), color = tone, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Place(R.string.hive, R.drawable.ic_hexagon, !isInbox, go = hive)
            Place(R.string.tab_inbox, R.drawable.ic_tray, isInbox, waiting, inbox)
            if (settings != null) Place(R.string.settings, R.drawable.ic_gear, false, go = settings)
        }
    }
}
