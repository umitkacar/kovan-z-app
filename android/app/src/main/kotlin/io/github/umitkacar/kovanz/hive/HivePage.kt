package io.github.umitkacar.kovanz.hive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.CellWords
import io.github.umitkacar.kovanz.CombCell
import io.github.umitkacar.kovanz.Honeycomb
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.combColumns
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.joy.BeePictures
import io.github.umitkacar.kovanz.joy.rememberBeePictures
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.QuestionCard
import io.github.umitkacar.kovanz.talk.titleOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The hive of a computer (SessionsView.hive of the iPhone app): the living hive, who calls the person and what she asks, and a comb
 * for every session. [question] is there only while the computer answers: an old question is not one any more.
 */
@Composable
internal fun HivePage(
    reading: HiveReading, story: HiveStory, question: (@Composable () -> Unit)?, modifier: Modifier = Modifier, space: PaddingValues = PaddingValues(16.dp), title: String? = null,
    /** The person wants to see the panes without an agent. */ others: (Session) -> Unit, isStill: Boolean = rememberIsStill(), /** The one that the readings of [story] were made with. */ clock: () -> Long = System::currentTimeMillis, open: (Session, Pane, String) -> Unit,
) {
    val colors = LocalPalette.current
    // Here, so that whoever scrolls back up does not wait for them again.
    val pictures = rememberBeePictures()
    var isReady by remember(pictures) { mutableStateOf(false) }
    // Some fifty pictures, away from the main thread. Nobody else reads them before all are there.
    LaunchedEffect(pictures) { withContext(Dispatchers.Default) { pictures.prepareHive() }; isReady = true }
    // While the computer does not answer the bees rest: nothing on the screen is news.
    val moves = isReady && !isStill && reading.link == HiveReading.Link.LIVE
    LazyColumn(modifier.testTag("hive").fillMaxSize().background(colors.background), contentPadding = space, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        title?.let { item { Text(it, Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold) } }
        if (reading.isOld) item { OldReading(reading) }
        if (reading.link == HiveReading.Link.LIVE && reading.sessions.isEmpty()) item { Text(stringResource(R.string.no_sessions), color = colors.textSecondary, fontSize = 17.sp) }
        if (reading.sessions.isNotEmpty()) item { HiveHero(story, isStill = isStill, clock = clock, pictures = pictures, prepare = { snapshotFlow { isReady }.first { it } }) }
        if (question != null) item { question() }
        for (session in reading.sessions) item {
            val labels = session.labels
            val (agents, plain) = session.panes.partition { it.isAgent }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(cleanLine(session.name), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                if (session.isUnavailable) Unreadable(cleanLine(session.error))
                if (hasLargeLetters()) for (pane in agents) RowOfTheHive { AgentRow(pane, labels.getValue(pane.id), reading.isUnseen(pane)) { open(session, pane, labels.getValue(pane.id)) } }
                else if (agents.isNotEmpty()) AgentComb(agents, labels, reading::isUnseen, story.workers.filter { it.session == session.id }.associateBy { it.pane }, pictures.takeIf { moves }, clock) { open(session, it, labels.getValue(it.id)) }
                if (plain.isNotEmpty()) Box(Modifier.testTag("others").clickable(onClickLabel = stringResource(R.string.show_the_list), role = Role.Button) { others(session) }.heightIn(48.dp), Alignment.CenterStart) {
                    Text(pluralStringResource(R.plurals.other_panes, plain.size, plain.size), color = colors.textSecondary, fontSize = 15.sp)
                }
            }
        }
    }
}

/** The cells, the bees over them, and the words on top. [pictures]: null while nobody moves, then all of it is in the cells. */
@Composable
private fun AgentComb(agents: List<Pane>, labels: Map<String, String>, isUnseen: (Pane) -> Boolean, workers: Map<String, HiveStory.Worker>, pictures: BeePictures?, clock: () -> Long, open: (Pane) -> Unit) = Box(Modifier.testTag("comb")) {
    Honeycomb { for (pane in agents) AgentCell(pane, labels.getValue(pane.id), isUnseen(pane), isWhole = pictures == null) { open(pane) } }
    if (pictures == null) return@Box
    CombBees(agents, workers, pictures, combColumns(), Modifier.matchParentSize(), clock)
    val colors = LocalPalette.current
    // The cells say it already.
    Honeycomb(Modifier.clearAndSetSemantics {}) {
        for (pane in agents) BoxWithConstraints {
            val isEmpty = pane.look.bee == PaneLook.Bee.NONE
            CellWords(labels.getValue(pane.id), stateInCell(pane.look), cleanLine(pane.task), colors.of(pane.look.tone), isEmpty, isUnseen(pane), if (isEmpty) Color.Transparent else colors.cellFill)
        }
    }
}

@Composable
private fun stateInCell(look: PaneLook) = stringResource(if (look == PaneLook.NEEDS_YOU) R.string.cell_needs_you else look.word)

@Composable
private fun AgentCell(pane: Pane, name: String, isUnseen: Boolean, isWhole: Boolean, open: () -> Unit) {
    val look = pane.look
    val calls = look.bee == PaneLook.Bee.CALLING
    val task = cleanLine(pane.task)
    val unseen = if (isUnseen) stringResource(R.string.not_seen_yet) else ""
    val spoken = listOf(name, stringResource(look.word), unseen, task).filter { it.isNotBlank() }.joinToString(", ")
    val worker = pane.worker
    val picture = when (look.bee) {
        PaneLook.Bee.CALLING -> worker.calling
        PaneLook.Bee.RESTING -> worker.resting
        PaneLook.Bee.BUSY, PaneLook.Bee.LANDED -> worker.still
        PaneLook.Bee.NONE -> null
    }
    CombCell(name, stateInCell(look), task, spoken, LocalPalette.current.of(look.tone), calls, picture, look.bee == PaneLook.Bee.LANDED, isUnseen, open, isWhole)
}

/**
 * What the queen brings: who asks, and what (QuestionCard and QuestionStrip of the iPhone app). [room] is that of the one who asks, the
 * same as on her page, so a question has one answer wherever it is given. Without it, or when nobody could read the question whole,
 * one tap leads to the place where it is answered.
 */
@Composable
internal fun Calling(call: HiveCall, room: HerRoom?, /** When the reading was asked for. */ beganMs: Long?, unsigned: (NoSignature) -> Unit, open: () -> Unit) {
    val colors = LocalPalette.current
    Column(Modifier.testTag("calling"), Arrangement.spacedBy(8.dp)) {
        Text(
            if (call.others == 0) stringResource(R.string.agent_needs_you, call.name) else stringResource(R.string.agent_and_more_need_you, call.name, call.others),
            Modifier.semantics { heading() }, colors.coral, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        )
        ComputerLine()
        val question = call.question
        if (question == null || room == null) return@Column Strip(question?.let { titleOf(it) } ?: call.asks ?: stringResource(R.string.she_waits_for_you), open)
        val answering = room.answering
        val her = room.talk.agent
        LaunchedEffect(answering, question, beganMs) { answering.show(question, her, isCertain = true, beganMs) }
        // The one before may still be there for a moment.
        val asked = answering.question?.takeIf { it.hash == question.hash && answering.agent == her } ?: return@Column
        QuestionCard(asked, answering, openTerminal = open) { choice ->
            // Her room, not this page: whoever opens her page meanwhile does not break off an answer that is on its way.
            room.scope.launch { try { answering.answer(choice.n, asked.hash, room.ways) } catch (e: NoSignature) { unsigned(e) } }
        }
    }
}

@Composable
private fun Strip(asks: String, open: () -> Unit) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.testTag("strip").fillMaxWidth().background(colors.cellFill, shape).border(1.5.dp, colors.coral.copy(alpha = 0.75f), shape).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(asks, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        HoneyButton(stringResource(R.string.answer), press = open)
    }
}
