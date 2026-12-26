package io.github.umitkacar.kovanz.happened

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.BeforeWords
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.CellBee
import io.github.umitkacar.kovanz.hive.HerName
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.Pulled
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.hive.rows
import io.github.umitkacar.kovanz.hive.worker
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.tasks.Said
import io.github.umitkacar.kovanz.timeText
import kotlinx.coroutines.delay

/**
 * What the agents did since the person looked last: one row for each, the latest first (HappenedView of the iPhone app). A tap opens her
 * page while she is there. It tells how often and when, and never what: that stands in the talk.
 *
 * The [room] has to outlive a turn of the phone, and her page over this one. [looked]: the person has seen what stood here.
 */
@Composable
internal fun HappenedPage(room: HappenedRoom, reading: HiveReading, /** Whose page stands beside the list. */ beside: Pair<String, String>?, open: (Session, Pane) -> Unit, looked: () -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(room, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { room.refresh(); delay(EVERY_MS) } } }
    // At the first step out, while the door is still open: a moment later it is closed. And when another page takes the place of this one.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { looked() }
    DisposableEffect(room) { onDispose { looked() } }
    val colors = LocalPalette.current
    val shown = reading.beside(room.phase == HappenedRoom.Phase.OLD, room.fault, room.readAtMs)
    Box(Modifier.testTag("happened").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Pulled(room::refresh, Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
                item { Bar(stringResource(R.string.what_happened), close) }
                if (shown.isOld) item { OldReading(shown) }
                when (room.phase) {
                    HappenedRoom.Phase.STARTING -> item { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp).clearAndSetSemantics {}, colors.accent, 2.dp) } }
                    HappenedRoom.Phase.OLD_HOST -> item { Said(R.string.what_happened, R.string.the_kovan_app_on_the_computer, R.drawable.queen_asleep) }
                    HappenedRoom.Phase.LIVE, HappenedRoom.Phase.OLD -> room.told?.let { content(it, room.span, reading, beside, open) }
                }
            }
        }
    }
}

private const val EVERY_MS = 3_000L

private fun LazyListScope.content(told: Happened, span: HappenedRoom.Span?, reading: HiveReading, beside: Pair<String, String>?, open: (Session, Pane) -> Unit) {
    if (!told.isComplete) item { Text(stringResource(R.string.the_computer_did_not_look_the), Modifier.testTag("hole").padding(vertical = 8.dp), LocalPalette.current.honey, fontSize = 15.sp) }
    if (span != null) item { Head(span) }
    if (told.rows.isEmpty()) item { Said(R.string.nothing_has_happened_since_then, R.string.only_claude_code_tells_this_so, R.drawable.queen_still) }
    fun isOpen(row: Happened.Row) = beside != null && reading.sessions.pageOf(row.agent)?.let { (session, pane) -> session.id to pane.id } == beside
    // With her last time: whoever does something new goes to the head, and the reader is not taken along.
    rows(told.rows, ::isOpen, key = { "${it.agent.pin}\n${it.agent.process}\n${listOfNotNull(it.finishedMs, it.askedMs, it.beganMs, it.endedMs).maxOrNull()}" }) { row ->
        val page = reading.sessions.pageOf(row.agent)
        // The name that she has in the hive. The one of then when she is not there any more, and then nothing opens.
        if (page == null) HappenedRow(row, row.name, Worker.of(row.name), false, null)
        else page.let { (session, pane) -> HappenedRow(row, session.labels[pane.id] ?: row.name, pane.worker, isOpen(row)) { open(session, pane) } }
    }
    val words = listOfNotNull(R.string.older_ones_are_left_out.takeIf { told.hasMore }, R.string.the_end_of_a_turn_does.takeIf { told.rows.isNotEmpty() }, R.string.only_claude_code_tells_this_so.takeIf { told.rows.isNotEmpty() })
    items(words.size) { Text(stringResource(words[it]), Modifier.testTag("foot").padding(start = 16.dp, top = if (it == 0) 12.dp else 4.dp, end = 16.dp), LocalPalette.current.textSecondary, fontSize = 13.sp, lineHeight = 18.sp) }
}

/** Where this very program runs now. */
internal fun List<Session>.pageOf(agent: AgentId): Pair<Session, Pane>? = firstNotNullOfOrNull { session -> session.panes.firstOrNull { it.reach?.agent == agent }?.let { session to it } }

/** From when on the page tells. */
@Composable
private fun Head(span: HappenedRoom.Span) = Column(Modifier.testTag("since").padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(2.dp)) {
    val colors = LocalPalette.current
    val words = when (span) {
        is HappenedRoom.Span.SinceLook -> stringResource(R.string.since_you_last_looked)
        HappenedRoom.Span.LastDay -> stringResource(R.string.the_last_24_hours)
        is HappenedRoom.Span.From -> stringResource(R.string.from, timeText(span.atMs))
    }
    Text(words, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    if (span is HappenedRoom.Span.SinceLook) Text(timeText(span.atMs), color = colors.textSecondary, fontSize = 15.sp)
}

/** One agent: her bee, her name, and a line for each kind of thing that she did. */
@Composable
internal fun HappenedRow(row: Happened.Row, name: String, worker: Worker, /** Her page stands beside the list. */ isOpen: Boolean, open: (() -> Unit)?) {
    val colors = LocalPalette.current
    Row(
        Modifier.testTag("did").fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open)).padding(16.dp, 14.dp).semantics(mergeDescendants = true) { if (isOpen) selected = true },
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        BeforeWords({ CellBee(row.look, worker) }, Modifier.weight(1f)) { place -> Column(place, Arrangement.spacedBy(3.dp)) {
            HerName(name)
            @Composable fun often(count: Int, lastMs: Long?, once: Int, more: Int): String { val last = lastMs?.let { timeText(it) } ?: "–"; return if (count == 1) stringResource(once, last) else stringResource(more, count, last) }
            if (row.finished > 0) Did(often(row.finished, row.finishedMs, R.string.her_turn_ended_once, R.string.her_turn_ended_times_last), R.drawable.ic_check, colors.leaf)
            if (row.asked > 0) Did(often(row.asked, row.askedMs, R.string.she_asked_once, R.string.she_asked_times_last), R.drawable.ic_asked, colors.textSecondary)
            row.beganMs?.let { Did(stringResource(R.string.began, timeText(it)), R.drawable.ic_began, colors.textSecondary) }
            row.endedMs?.let { Did(stringResource(R.string.closed, timeText(it)), R.drawable.ic_clear, colors.textSecondary) }
        } }
        if (open != null) Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary.copy(alpha = 0.5f))
    }
}

@Composable
private fun Did(words: String, @DrawableRes sign: Int, tone: Color) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(painterResource(sign), null, Modifier.padding(top = 2.dp).size(16.dp), tone)
    Text(words, color = LocalPalette.current.textSecondary, fontSize = 15.sp)
}

/** Home with honey, resting, or gone. Never the colour of a call: a question of this list may have been answered long ago. */
internal val Happened.Row.look: PaneLook get() = if (endedMs != null) PaneLook.DOWN else if (finished > 0) PaneLook.DONE else PaneLook.STANDBY
