package io.github.umitkacar.kovanz.brake

import androidx.activity.compose.BackHandler
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.brake.Braked.Back
import io.github.umitkacar.kovanz.brake.Braked.End
import io.github.umitkacar.kovanz.brake.Braked.Held
import io.github.umitkacar.kovanz.brake.Braked.Miss
import io.github.umitkacar.kovanz.brake.Braked.One
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.hive.HerName
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.rows
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.several.Gets
import io.github.umitkacar.kovanz.talk.Act
import io.github.umitkacar.kovanz.talk.CopyButton
import io.github.umitkacar.kovanz.talk.MyWords
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.timeText

/** Every session has been read, and by the last reading. At the start of the app there is none yet. */
private val HiveReading.isCertain: Boolean get() = isRead && link == HiveReading.Link.LIVE && sessions.none { it.isUnavailable }

/** So many work by this reading. */
internal val List<Session>.atWork: Int get() = sumOf { session -> session.panes.count { it.isAtWork } }

/**
 * Held for a second, and no tap: a pocket does not stop four agents. For the ear, a switch and a key it is a button that asks once.
 * The page that opens behind it lies under the same finger, which has to leave the glass before it counts there.
 */
@Composable
internal fun HoldToStop(atWork: Int, /** Null: there is only one computer. */ computer: String? = null, hold: () -> Unit) {
    val colors = LocalPalette.current
    val holds by rememberUpdatedState(hold)
    var isDown by remember { mutableStateOf(false) }
    var wasShort by remember { mutableStateOf(false) }
    var asks by rememberSaveable { mutableStateOf(false) }
    val filled by animateFloatAsState(if (isDown) 1f else 0f, tween(if (isDown) HOLD_MS.toInt() else 150, easing = LinearEasing), label = "held")
    val shape = RoundedCornerShape(22.dp)
    val hint = stringResource(R.string.stop_all)
    Column(
        Modifier.testTag("brake").fillMaxWidth().clip(shape).background(colors.cellFill).drawBehind { drawRect(colors.honey.copy(alpha = 0.35f), size = Size(size.width * filled, size.height)) }
            .border(1.dp, colors.honey, shape)
            .semantics(mergeDescendants = true) { role = Role.Button; onClick(hint) { asks = true; true } }
            .onKeyEvent { if (it.key == Key.Enter || it.key == Key.Spacebar || it.key == Key.DirectionCenter) { if (it.type == KeyEventType.KeyUp) asks = true; true } else false }
            .focusable()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    isDown = true
                    wasShort = false
                    // Null as well when the finger moves the page.
                    val isLong = try { withTimeout(HOLD_MS) { wasShort = waitForUpOrCancellation() != null }; false } catch (_: PointerEventTimeoutCancellationException) { true } finally { isDown = false }
                    if (isLong) holds()
                }
            }
            .heightIn(56.dp).padding(16.dp, 12.dp),
        Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.stop_all_at_work, atWork), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        computer?.let { Text(stringResource(R.string.computer_named, it), color = colors.textPrimary, fontSize = 13.sp) }
        Text(stringResource(R.string.hold_for_a_second), color = if (wasShort) colors.honey else colors.textSecondary, fontSize = 13.sp, fontWeight = if (wasShort) FontWeight.SemiBold else FontWeight.Normal)
    }
    if (asks) AskingWindow(
        { asks = false }, { LateYes({ asks = false; holds() }) { Text(stringResource(R.string.stop_all), color = colors.danger) } },
        no = { TextButton({ asks = false }) { Text(stringResource(R.string.cancel), color = colors.honey) } },
        title = { Text(stringResource(R.string.stop_all_who_work), fontSize = 20.sp) },
        text = { QuestionText { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { computer?.let { Text(stringResource(R.string.computer_named, it), fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }; Text(stringResource(R.string.what_the_brake_does), fontSize = 15.sp) } } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

/** At the head of the hive as long as the report is not closed. */
@Composable
internal fun BrakeRow(place: BrakePlace, open: () -> Unit) {
    val room = place.room
    val braked = room.braked ?: return
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    val isBad = !room.isHolding && braked.open > 0
    Column(Modifier.testTag("braked").padding(16.dp, 4.dp).fillMaxWidth().clip(shape).background(colors.cellFill).border(1.dp, if (isBad) colors.honey else colors.cellStroke.copy(alpha = 0.45f), shape).clickable(role = Role.Button, onClick = open).heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Text(inAll(room, braked), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        // An hour later nobody takes it for how they stand now.
        if (!room.isHolding) Text(stringResource(R.string.held_at, timeText(braked.heldMs)), color = colors.textSecondary, fontSize = 13.sp)
    }
}

/** Those who may be at work come first: a line that is cut at its end cuts the good words. */
@Composable
internal fun inAll(room: BrakeRoom, braked: Braked): String {
    if (room.isHolding) return stringResource(R.string.stopping_all)
    val parts = mutableListOf<String>()
    @Composable fun part(@PluralsRes words: Int, number: Int) { if (number > 0) parts += pluralStringResource(words, number, number) }
    fun count(end: End?) = braked.ones.count { it.end == end }
    part(R.plurals.brake_not_stopped, count(End.NOT_STOPPED))
    part(R.plurals.brake_not_known, count(null))
    part(R.plurals.brake_works, count(End.WORKS))
    part(R.plurals.brake_asks, count(End.ASKS))
    part(R.plurals.brake_stopped, count(End.STOPPED))
    part(R.plurals.brake_rests, count(End.RESTS))
    val isKnown = braked.isSeen && Miss.HIVE !in braked.misses && Miss.SESSION !in braked.misses
    return if (parts.isEmpty()) stringResource(if (isKnown) R.string.nobody_works_now else R.string.not_known_who_works) else parts.joinToString(" ")
}

/**
 * One message to those who were stopped: who stands on its page, and who has a tick there at first. Of whom nobody knows whether she was
 * stopped, she stands there without one, and so does whoever works again: the report stays for days. Null: fewer than two could get it,
 * and to one alone her own page leads.
 */
internal fun Braked.toWriteTo(now: List<Session>): Pair<List<Pair<Session, List<Pane>>>, Set<AgentId>>? {
    val ends = ones.mapNotNull { one -> one.agent?.let { it to one.end } }.toMap()
    val found = now.map { session -> session to session.panes.filter { pane -> pane.reach?.agent?.let { it in ends && (ends[it] == null || ends[it] == End.STOPPED) } == true } }.filter { (_, panes) -> panes.isNotEmpty() }
    val stopped = found.flatMap { (_, panes) -> panes }.filter { Gets.of(it, isInDoubt = false).canBe && ends[it.reach?.agent] == End.STOPPED }.distinctBy { it.reach?.agent }
    return if (stopped.size < 2) null else found to stopped.filterNot { it.isAtWork }.mapNotNull { it.reach?.agent }.toSet()
}

/** What the brake does, and behind a hold what became of everybody. [toTask]: the field of a new task has the words now. */
@Composable
internal fun BrakePage(place: BrakePlace, reading: HiveReading, toTask: () -> Unit, close: () -> Unit, /** To the page of a message to several. Null: there is none now. */ write: ((List<Pair<Session, List<Pane>>>, Set<AgentId>) -> Unit)? = null, open: (Session, Pane) -> Unit) {
    BackHandler(onBack = close)
    val room = place.room
    val braked = room.braked
    val colors = LocalPalette.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(room, room.isHolding, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { room.looks() } }
    val there = reading.sessions.flatMap { session -> session.panes.mapNotNull { pane -> pane.reach?.agent?.let { it to (session to pane) } } }.toMap()
    val atWork = reading.sessions.atWork
    // The rows move once, when all have been asked. A row that has just come under a finger leads nowhere.
    val ones = braked?.ones.orEmpty().let { all -> if (room.isHolding) all else all.sortedBy { rank(it.end) } }
    val leads = hasStoodAMoment(listOf(room.isHolding, ones.map { it.end }))
    var closes by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.testTag("brake-page").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
            item("bar") { Bar(stringResource(R.string.stop_all), close) }
            if (reading.isOld) item("old") { Box(Modifier.padding(bottom = 12.dp)) { OldReading(reading, helps = false) } }
            item("head") {
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
                    place.computer?.let { Text(stringResource(R.string.computer_named, it), Modifier.testTag("computer"), colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                    if (braked != null) Text(inAll(room, braked), Modifier.testTag("in-all"), colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp)
                    else if (atWork == 0) Text(stringResource(if (reading.isCertain) R.string.nobody_works_now else R.string.not_known_who_works), Modifier.testTag("in-all"), colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    if (braked == null) Text(stringResource(R.string.what_the_brake_does), color = colors.textSecondary, fontSize = 15.sp)
                    else if (!room.isHolding) Text(stringResource(R.string.held_at, timeText(braked.heldMs)), color = colors.textSecondary, fontSize = 13.sp)
                    // Nobody has said yet what waits there: that is no news before the end.
                    for (miss in braked?.misses.orEmpty().let { if (room.isHolding) it - Miss.TASKS - Miss.MESSAGES else it }.sorted()) Text(stringResource(miss.words), Modifier.testTag("miss"), colors.honey, fontSize = 15.sp)
                }
            }
            if (!room.isHolding && atWork > 0) item("hold") { Box(Modifier.padding(bottom = 12.dp)) { HoldToStop(atWork, place.computer) { place.hold(reading.sessions) } } }
            rows(ones, inset = 16.dp, key = { "${it.session}\n${it.pane}\n${it.agent}" }) { one ->
                val her = one.agent?.let(there::get)
                Became(one, room.isHolding, one.agent in room.asked, if (her == null || !leads || room.isHolding) null else ({ open(her.first, her.second) }))
            }
            if (braked != null && !room.isHolding) {
                item("messages") { Sentences(braked) }
                if (braked.free.isNotEmpty()) item("tasks") {
                    Column(Modifier.padding(top = 20.dp, bottom = 4.dp), Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.tasks_taken_back), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.tasks_only_here), Modifier.testTag("only-here"), colors.textSecondary, fontSize = 15.sp)
                    }
                }
                items(braked.free, key = { "task\n${it.id}" }) { TakenBack(it, place.canGiveBack) { if (place.givesBack(it.id)) toTask() } }
                if (braked.wordsBack.isNotEmpty()) item("hidden") { Text(stringResource(R.string.a_hidden_message_came_back), Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() }, colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                // Not by its words: a key can be saved with the page, and a message may be long. Nothing moves in a report that is over.
                itemsIndexed(braked.wordsBack, key = { at, _ -> "words\n$at" }) { _, one ->
                    Column(Modifier.testTag("hidden-words").fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
                        MyWords(one.text)
                        Text(pluralStringResource(R.plurals.taken_back_from_agents, one.from, one.from), color = colors.textSecondary, fontSize = 15.sp)
                        CopyButton(one.text)
                    }
                }
                if (braked.notKnown.isNotEmpty() || braked.wordsNotKnown.isNotEmpty()) item("not-known") {
                    Column(Modifier.padding(top = 20.dp, bottom = 4.dp), Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.not_known_whether_taken_back), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        if (braked.notKnown.isNotEmpty()) Text(stringResource(R.string.look_at_the_tasks_first), color = colors.textSecondary, fontSize = 15.sp)
                    }
                }
                items(braked.notKnown, key = { "not-known\n${it.id}" }) { NotKnown(it) }
                itemsIndexed(braked.wordsNotKnown, key = { at, _ -> "words-not-known\n$at" }) { _, one ->
                    Column(Modifier.testTag("words-not-known").fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
                        MyWords(one.text)
                        Text(stringResource(R.string.a_hidden_message_not_known), color = colors.textSecondary, fontSize = 15.sp)
                        CopyButton(one.text)
                    }
                }
                item("foot") {
                    Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.what_can_still_reach_them), Modifier.testTag("still"), colors.textSecondary, fontSize = 15.sp)
                        Text(stringResource(R.string.the_report_goes_by_itself), color = colors.textSecondary, fontSize = 15.sp)
                        Act(R.string.close_the_report, { if (braked.isOnlyHere) closes = true else if (room.close()) close() })
                    }
                }
            }
        }
        // Where the thumb is. It sends nothing: it leads to the page on which the person writes and looks at each of them.
        val them = if (write == null || room.isHolding) null else braked?.toWriteTo(reading.sessions)
        if (write != null && them != null) Box(Modifier.padding(16.dp, 8.dp, 16.dp, 16.dp)) { HoneyButton(stringResource(R.string.write_to_the_stopped), leads, Modifier.testTag("to-the-stopped")) { write(them.first, them.second) } }
        }
    }
    if (closes && braked != null) AskingWindow(
        { closes = false }, { LateYes({ closes = false; if (room.close()) close() }) { Text(stringResource(R.string.close_the_report), color = colors.danger) } },
        no = { TextButton({ closes = false }) { Text(stringResource(R.string.cancel), color = colors.honey) } },
        title = { Text(stringResource(R.string.close_this_report), fontSize = 20.sp) },
        text = { QuestionText { Text(stringResource(R.string.the_words_go_with_it), fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

@Composable
private fun Became(one: One, isHolding: Boolean, isAsked: Boolean, open: (() -> Unit)?) {
    val colors = LocalPalette.current
    val isOpen = one.end == null || one.end == End.NOT_STOPPED || one.end == End.WORKS
    Row(Modifier.testTag("one").fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open)).semantics(mergeDescendants = true) {}.heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            HerName(one.name)
            val words = if (isHolding && (isAsked || one.end == null)) stringResource(R.string.is_being_stopped)
                else if (one.queued != null) pluralStringResource(R.plurals.stopped_goes_on_with, one.queued, one.queued) else stringResource(one.end.words)
            Text(words, color = if (isOpen && !isHolding) colors.honey else colors.textSecondary, fontSize = 15.sp)
        }
        // Its place is kept, so that no line breaks anew when the row begins to lead somewhere.
        Box(Modifier.size(16.dp)) { if (open != null) Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary.copy(alpha = 0.5f)) }
    }
}

@get:StringRes
private val End?.words: Int get() = when (this) {
    null -> R.string.not_known_look
    End.NOT_STOPPED -> R.string.not_stopped_look
    End.WORKS -> R.string.works_again_or_still
    End.ASKS -> R.string.stands_still_and_asks
    End.STOPPED -> R.string.stopped_now
    End.RESTS -> R.string.at_rest_now
    End.ENDED -> R.string.has_ended_by_now
}

private fun rank(end: End?) = when (end) { End.NOT_STOPPED -> 0; null -> 1; End.WORKS -> 2; End.ASKS -> 3; End.STOPPED -> 4; End.RESTS -> 5; End.ENDED -> 6 }

@get:StringRes
private val Miss.words: Int get() = when (this) {
    Miss.NOT_WRITTEN -> R.string.could_not_be_written_down
    Miss.TASKS -> R.string.tasks_may_wait
    Miss.MESSAGES -> R.string.messages_may_wait
    Miss.HIVE -> R.string.nobody_looked_once_more
    Miss.SESSION -> R.string.a_session_not_read
}

/** What was taken back and what was not, each in a line of its own. */
@Composable
private fun Sentences(braked: Braked) = Column(Modifier.testTag("sentences").padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
    val colors = LocalPalette.current
    @Composable fun line(@PluralsRes words: Int, number: Int, isBad: Boolean) { if (number > 0) Text(pluralStringResource(words, number, number), color = if (isBad) colors.honey else colors.textSecondary, fontSize = 15.sp) }
    line(R.plurals.my_messages_taken_back, braked.messages.taken, false)
    line(R.plurals.my_message_to_several_taken_back, braked.messages.several, false)
    line(R.plurals.my_messages_without_words, braked.messages.wordless, true)
    line(R.plurals.my_messages_had_gone, braked.messages.gone, true)
    line(R.plurals.my_messages_not_known, braked.messages.unknown, true)
    line(R.plurals.tasks_had_begun, braked.tasks.count { it.end == Back.BEGUN }, true)
    line(R.plurals.tasks_still_wait, braked.tasks.count { it.end == Back.WAITS }, true)
    line(R.plurals.tasks_not_known, braked.tasks.count { it.end == null }, true)
}

/** One at a time, and never all of them again: each should be looked at first. */
@Composable
private fun TakenBack(task: Held, canGiveBack: Boolean, give: () -> Unit) {
    val colors = LocalPalette.current
    Column(Modifier.testTag("task").fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
        task.place?.let { HerName(it) }
        MyWords(task.text)
        if (task.files > 0) Text(pluralStringResource(R.plurals.files_do_not_come_back, task.files, task.files), color = colors.honey, fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Act(R.string.put_into_a_new_task, give, canGiveBack)
            CopyButton(task.text)
        }
        if (!canGiveBack) Text(stringResource(R.string.the_field_is_not_empty), color = colors.textSecondary, fontSize = 13.sp)
    }
}

/** Somebody may have it, so the page does not offer to give it again. */
@Composable
private fun NotKnown(task: Held) = Column(Modifier.testTag("not-known").fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
    task.place?.let { HerName(it) }
    MyWords(task.text)
    CopyButton(task.text)
}

private const val HOLD_MS = 1_000L
