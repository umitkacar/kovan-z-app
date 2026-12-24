package io.github.umitkacar.kovanz.board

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.changes.LookAlikeNotes
import io.github.umitkacar.kovanz.contract.Board
import io.github.umitkacar.kovanz.contract.Feed
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.Pulled
import io.github.umitkacar.kovanz.hive.rows
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.tasks.Said
import io.github.umitkacar.kovanz.timeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Side { TASKS, MESSAGES }

/**
 * What the agents have to do and what they write to each other, as a program of the person's own puts it down (BoardView of the iPhone
 * app). Reading only. A text is shown as it is: no link in it opens. The [room] has to outlive a turn of the phone.
 */
@Composable
internal fun BoardPage(room: BoardRoom, reading: HiveReading, close: () -> Unit) {
    BackHandler(onBack = close)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(room, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { room.refresh(); delay(BoardRoom.EVERY_MS) } } }
    val scope = rememberCoroutineScope()
    var chosen by rememberSaveable { mutableStateOf(Side.TASKS) }
    /** The long messages that are shown whole. */
    var unfolded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val hasBoth = room.boardPhase != BoardRoom.Phase.NONE && room.feedPhase != BoardRoom.Phase.NONE
    val side = if (hasBoth) chosen else if (room.boardPhase == BoardRoom.Phase.NONE) Side.MESSAGES else Side.TASKS
    val phase = if (side == Side.TASKS) room.boardPhase else room.feedPhase
    val shown = if (side == Side.TASKS) reading.beside(phase == BoardRoom.Phase.OLD, room.boardFault, room.boardReadAtMs) else reading.beside(phase == BoardRoom.Phase.OLD, room.feedFault, room.feedReadAtMs)
    val colors = LocalPalette.current
    Box(Modifier.testTag("board").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Pulled(room::refresh, Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
                item { Bar(stringResource(R.string.the_agents_board), close) }
                if (shown.isOld) item { OldReading(shown) }
                if (hasBoth) item { Sides(side) { chosen = it } }
                val board = room.board
                when {
                    phase == BoardRoom.Phase.NONE -> item { Said(R.string.this_list_is_not_here_any, R.string.the_computer_does_not_show_it, R.drawable.queen_asleep) }
                    phase == BoardRoom.Phase.UNREADABLE -> item { Said(R.string.the_computer_cannot_read_this_list, R.string.at_the_computer_kovan_app_board, R.drawable.queen_asleep) }
                    side == Side.TASKS && board != null -> tasks(board)
                    side == Side.MESSAGES && (phase == BoardRoom.Phase.LIVE || room.messages.isNotEmpty()) ->
                        messages(room, unfolded, { id -> unfolded = if (id in unfolded) unfolded - id else unfolded + id }) { scope.launch { room.readEarlier() } }
                    // The card of the old reading has said already what came in its place.
                    phase != BoardRoom.Phase.OLD -> item { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp).clearAndSetSemantics {}, colors.accent, 2.dp) } }
                }
            }
        }
    }
}


@Composable
private fun Sides(shown: Side, choose: (Side) -> Unit) = Row(Modifier.padding(vertical = 4.dp).fillMaxWidth().selectableGroup().background(LocalPalette.current.cellFill, RoundedCornerShape(12.dp)).padding(3.dp)) {
    val colors = LocalPalette.current
    for ((side, words) in listOf(Side.TASKS to R.string.tasks, Side.MESSAGES to R.string.messages)) Box(
        Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (side == shown) colors.background else colors.cellFill)
            .selectable(side == shown, role = Role.Tab) { choose(side) }.heightIn(48.dp).padding(8.dp, 4.dp),
        Alignment.Center,
    ) { Text(stringResource(words), color = if (side == shown) colors.honey else colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

/** What has to be known about the list below it. */
private fun LazyListScope.foot(words: List<@Composable () -> String>) =
    items(words.size) { Text(words[it](), Modifier.testTag("foot").padding(start = 16.dp, top = if (it == 0) 12.dp else 4.dp, end = 16.dp), LocalPalette.current.textSecondary, fontSize = 13.sp, lineHeight = 18.sp) }

// Tasks

private fun LazyListScope.tasks(board: Board) {
    if (board.rows.isEmpty()) item { Said(R.string.nothing_stands_on_the_board, AnnotatedString(board.name), R.drawable.queen_still) }
    for ((state, rows) in board.groups) {
        item { Text(stringResource(state.head), Modifier.testTag("head").padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, LocalPalette.current.of(state.tone), fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        rows(rows, inset = 16.dp) { TaskOnTheBoard(it) }
    }
    foot(listOfNotNull(
        if (board.hasMore) ({ stringResource(R.string.older_ones_are_left_out) }) else null,
        if (board.leftOut > 0) ({ stringResource(R.string.not_shown_here, board.leftOut) }) else null,
        { stringResource(R.string.the_list_and_when_it_was_written, board.name, timeText(board.writtenMs)) },
        { stringResource(R.string.a_program_of_your_own_writes) },
    ))
}

private val Board.State.head: Int get() = when (this) {
    Board.State.WORKING -> R.string.at_work
    Board.State.CHECKING -> R.string.being_checked
    Board.State.WAITING -> R.string.next_in_line
    Board.State.OTHER -> R.string.in_another_state
    Board.State.DONE -> R.string.finished
}

/** Never the colour of a call: nobody waits for the person here. */
internal val Board.State.tone: PaneLook.Tone get() = when (this) {
    Board.State.WORKING, Board.State.CHECKING -> PaneLook.Tone.HONEY
    Board.State.WAITING, Board.State.OTHER -> PaneLook.Tone.WAX
    Board.State.DONE -> PaneLook.Tone.LEAF
}

@Composable
private fun TaskOnTheBoard(row: Board.Row) = Column(Modifier.testTag("row").fillMaxWidth().padding(16.dp, 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
    val colors = LocalPalette.current
    Text(whole(row.title, row.isCut), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Text("${row.owner} · ${timeText(row.changedMs)}", color = colors.textSecondary, fontSize = 15.sp)
    row.checker?.let { Note(stringResource(R.string.looked_over_by, it), R.drawable.ic_eye) }
    if (!row.lookAlikes.isEmpty) LookAlikeNotes(row.lookAlikes, colors.honey)
}

// Messages

private fun LazyListScope.messages(room: BoardRoom, unfolded: List<String>, turn: (String) -> Unit, earlier: () -> Unit) {
    if (room.hasGap) item { Text(stringResource(R.string.the_list_was_begun_anew_something), Modifier.testTag("hole").padding(vertical = 8.dp), LocalPalette.current.honey, fontSize = 15.sp) }
    if (room.messages.isEmpty()) item { Said(R.string.nobody_has_written_anything, R.string.new_messages_come_here_by_themselves, R.drawable.queen_still) }
    // The newest on top, as everywhere in the app.
    rows(room.messages.asReversed(), inset = 16.dp, key = { it.id }) { one -> MessageOnTheBoard(one, room.answered(one), one.id in unfolded) { turn(one.id) } }
    if (room.hasEarlier) item { Press(stringResource(R.string.earlier_ones), Modifier.testTag("earlier").fillMaxWidth(), Alignment.Center, earlier) }
    foot(listOfNotNull(
        if (room.leftOut > 0) ({ stringResource(R.string.not_shown_here, room.leftOut) }) else null,
        { stringResource(R.string.the_seal_means_the_program_that) },
        { stringResource(R.string.nothing_can_be_written_from_here) },
    ))
}

private const val SHORT = 6
private val Feed.Message.isLong: Boolean get() = text.length > 280 || text.count { it == '\n' } >= SHORT

@Composable
private fun MessageOnTheBoard(message: Feed.Message, answered: Feed.Message?, isUnfolded: Boolean, turn: () -> Unit) = Column(Modifier.testTag("message").fillMaxWidth().padding(16.dp, 12.dp)) {
    val colors = LocalPalette.current
    Column(Modifier.testTag("text").semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.from_one_to_another, message.from, message.to), Modifier.weight(1f, fill = false), colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (message.isChecked) Icon(painterResource(R.drawable.ic_seal), stringResource(R.string.sender_checked), Modifier.size(20.dp), colors.leaf)
        }
        Text(timeText(message.sentMs), color = colors.textSecondary, fontSize = 13.sp)
        if (answered != null) Text(stringResource(R.string.answers_this, answered.text.beginning()), color = colors.textSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(whole(message.text, message.isCut), color = colors.textPrimary, fontSize = 15.sp, maxLines = if (message.isLong && !isUnfolded) SHORT else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        if (!message.isChecked) Note(stringResource(R.string.nobody_has_checked_who_sent_this), R.drawable.ic_unsure)
        if (message.reaches == false) Note(stringResource(R.string.this_message_woke_nobody), R.drawable.ic_woke_nobody)
        if (!message.lookAlikes.isEmpty) LookAlikeNotes(message.lookAlikes, colors.honey)
    }
    if (message.isLong) Press(stringResource(if (isUnfolded) R.string.show_less else R.string.show_all_of_it), Modifier, Alignment.CenterStart, turn)
}

/** A text that was longer at the computer says so. */
private fun whole(text: String, isCut: Boolean) = if (isCut) "$text …" else text

/** At most 80 letters, and never half of one. */
private fun String.beginning() = substring(0, offsetByCodePoints(0, minOf(80, codePointCount(0, length))))

@Composable
private fun Note(words: String, @DrawableRes sign: Int) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(painterResource(sign), null, Modifier.padding(top = 1.dp).size(16.dp), LocalPalette.current.textSecondary)
    Text(words, color = LocalPalette.current.textSecondary, fontSize = 13.sp)
}

@Composable
private fun Press(words: String, modifier: Modifier, place: Alignment, press: () -> Unit) = Box(modifier.clickable(role = Role.Button, onClick = press).heightIn(48.dp), place) {
    Text(words, color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}
