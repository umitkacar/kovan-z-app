package io.github.umitkacar.kovanz.hive

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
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
import androidx.compose.ui.zIndex
import io.github.umitkacar.kovanz.CellWords
import io.github.umitkacar.kovanz.CombCell
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.Honeycomb
import io.github.umitkacar.kovanz.LeadsTheEarOn
import io.github.umitkacar.kovanz.LocalEarsPlace
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.joy.BeePictures
import io.github.umitkacar.kovanz.joy.rememberBeePictures
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.QuestionCard
import io.github.umitkacar.kovanz.talk.titleOf
import kotlin.math.roundToInt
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
    /** The person wants to see the panes without an agent. */ others: (Session) -> Unit, isStill: Boolean = rememberIsStill(), /** The one that the readings of [story] were made with. */ clock: () -> Long = System::currentTimeMillis,
    /** The way through everybody who needs the person. Null: there is none to go. */ goesThrough: (@Composable () -> Unit)? = null, /** Another id is another question. */ askedId: Any? = Unit,
    /** Under all agents. */ foot: (@Composable () -> Unit)? = null, /** Whose page stands beside the hive, by session and pane. */ beside: Pair<String, String>? = null, open: (Session, Pane, String) -> Unit,
) {
    val colors = LocalPalette.current
    // Here, so that whoever scrolls back up does not wait for them again.
    val pictures = rememberBeePictures()
    var isReady by remember(pictures) { mutableStateOf(false) }
    // Some fifty pictures, away from the main thread. Nobody else reads them before all are there.
    LaunchedEffect(pictures) { withContext(Dispatchers.Default) { pictures.prepareHive() }; isReady = true }
    // While the computer does not answer the bees rest: nothing on the screen is news.
    val moves = isReady && !isStill && reading.link == HiveReading.Link.LIVE
    val way = rememberWay(reading, open)
    val names = reading.sessions.keys { it.id }
    val comes = rememberComing(question != null, isStill)
    val room = remember { EarsRoom() }
    // Her words above the next question, or the name of the first session.
    val next = remember { EarsPlace() }
    LeadsTheEarOn(askedId.takeIf { question != null }, room, next)
    LazyColumn(modifier.testTag("hive").fillMaxSize().background(colors.background), rememberReadersPlace(), space, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        title?.let { item { Text(it, Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold) } }
        if (reading.isOld) item { OldReading(reading) }
        if (reading.link == HiveReading.Link.LIVE && reading.sessions.isEmpty()) item { NoSessions() }
        if (reading.sessions.isNotEmpty()) item("hero") { HiveHero(story, isStill = isStill, clock = clock, pictures = pictures, prepare = { snapshotFlow { isReady }.first { it } }) }
        // Marks of a name are drawn far beyond their line. None of them lies on what a yes allows, so the card is drawn after all that stands below it.
        if (question != null) item("question") { Box(Modifier.zIndex(1f).then(room.watched).then(LocalQuestionRooms.current?.inTheHive?.watched ?: Modifier).comesDown(comes)) { CompositionLocalProvider(LocalEarsPlace provides next) { question() } } }
        // It comes with a second one who waits. Above the question it would push her buttons away under a thumb.
        if (goesThrough != null) item("round") { goesThrough() }
        reading.sessions.forEachIndexed { i, session -> item("session\n${names[i]}") {
            val labels = session.labels
            val (agents, plain) = session.panes.partition { it.isAgent }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(cleanLine(session.heading), Modifier.leadsTheEar(next.takeIf { i == 0 && question == null }).semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                if (session.isUnavailable) Unreadable(cleanLine(session.error))
                if (hasLargeLetters()) for (pane in agents) HerRow(pane, labels.getValue(pane.id), reading.isUnseen(pane), pane.id == beside.of(session), session.id, way)
                else if (agents.isNotEmpty()) AgentComb(agents, labels, reading::isUnseen, story.workers.filter { it.session == session.id }.associateBy { it.pane }, pictures.takeIf { moves }, clock, beside.of(session), session.id, way)
                if (plain.isNotEmpty()) Box(Modifier.testTag("others").clickable(onClickLabel = stringResource(R.string.show_the_list), role = Role.Button) { others(session) }.heightIn(48.dp), Alignment.CenterStart) {
                    Text(pluralStringResource(R.plurals.other_panes, plain.size, plain.size), color = colors.textSecondary, fontSize = 15.sp)
                }
            }
        } }
        if (foot != null) item("foot") { foot() }
    }
}

/**
 * How much of her question is there, from 0 to 1: the eye sees what pushes the list down. Whoever opens the page while it stands
 * there finds it whole. It goes at once, for a button that is leaving must not take a touch.
 */
@Composable
private fun rememberComing(isThere: Boolean, isStill: Boolean): () -> Float {
    val part = remember { Animatable(if (isThere) 1f else 0f) }
    LaunchedEffect(isThere) { if (isThere) part.animateTo(1f, tween(COMING_MS)) else part.snapTo(0f) }
    return { if (isStill) 1f else part.value }
}

/**
 * Like a curtain: it opens downwards from its head. No slide: her buttons would move under a thumb, and the card would look for the
 * beginning of the command, without which no yes counts, while that is on its way.
 */
private fun Modifier.comesDown(part: () -> Float) = clipToBounds().layout { it, room ->
    val whole = it.measure(room)
    layout(whole.width, (whole.height * part()).roundToInt()) { whole.place(0, 0) }
}

/** Shorter than the moment that her buttons need before they count. */
private const val COMING_MS = 300

@Composable
private fun HerRow(pane: Pane, name: String, isUnseen: Boolean, isOpen: Boolean, session: String, way: (String, Pane, String) -> Unit) =
    RowOfTheHive { Box(Modifier.standsBeside(isOpen)) { AgentRow(pane, name, isUnseen, isOpen) { way(session, pane, name) } } }

/** The cells, the bees over them, and the words on top. [pictures]: null while nobody moves, then all of it is in the cells. */
@Composable
private fun AgentComb(agents: List<Pane>, labels: Map<String, String>, isUnseen: (Pane) -> Boolean, workers: Map<String, HiveStory.Worker>, pictures: BeePictures?, clock: () -> Long, /** Her page stands beside it. */ opened: String?, session: String, way: (String, Pane, String) -> Unit) = Box(Modifier.testTag("comb")) {
    Honeycomb { for (pane in agents) labels.getValue(pane.id).let { name -> AgentCell(pane, name, isUnseen(pane), isWhole = pictures == null, isOpen = pane.id == opened) { way(session, pane, name) } } }
    if (pictures == null) return@Box
    CombBees(agents, workers, pictures, Modifier.matchParentSize(), clock)
    // The cells say it already.
    Honeycomb(Modifier.clearAndSetSemantics {}) { for (pane in agents) WordsOverHer(pane, labels.getValue(pane.id), isUnseen(pane)) }
}

@Composable
private fun WordsOverHer(pane: Pane, name: String, isUnseen: Boolean) = BoxWithConstraints {
    val colors = LocalPalette.current
    val isEmpty = pane.look.bee == PaneLook.Bee.NONE
    CellWords(name, stateInCell(pane.look), cleanLine(pane.task), colors.of(pane.look.tone), isEmpty, isUnseen, if (isEmpty) Color.Transparent else colors.cellFill)
}

@Composable
private fun stateInCell(look: PaneLook) = stringResource(look.wordInCell)

@Composable
private fun AgentCell(pane: Pane, name: String, isUnseen: Boolean, isWhole: Boolean, isOpen: Boolean, open: () -> Unit) {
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
    CombCell(name, stateInCell(look), task, spoken, LocalPalette.current.of(look.tone), calls, picture, look.bee == PaneLook.Bee.LANDED, isUnseen, open, isWhole, isOpen)
}

/**
 * What the queen brings: who waits, and what she asks (QuestionCard and QuestionStrip of the iPhone app). [room] is that of the one who asks, the
 * same as on her page, so a question has one answer wherever it is given. Without it, or when nobody could read the question whole,
 * one tap leads to the place where it is answered.
 */
@Composable
internal fun Calling(call: HiveCall, room: HerRoom?, /** When the last reading was asked for. */ beganMs: () -> Long?, unsigned: (NoSignature) -> Unit, open: () -> Unit) {
    val colors = LocalPalette.current
    Column(Modifier.testTag("calling"), Arrangement.spacedBy(8.dp)) {
        Text(
            if (call.others == 0) stringResource(R.string.agent_needs_you, call.name) else stringResource(R.string.agent_and_more_need_you, call.name, call.others),
            Modifier.leadsTheEar(LocalEarsPlace.current).semantics { heading() }, colors.coral, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        )
        ComputerLine()
        if (call.hasFailed) return@Column Strip(stringResource(R.string.stopped_at_an_error), R.string.open_her_page, open)
        val question = call.question
        if (question == null || room == null) return@Column Strip(question?.let { titleOf(it) } ?: call.asks ?: stringResource(R.string.she_waits_for_you), R.string.answer, open)
        val answering = room.answering
        val her = room.talk.agent
        ForEachReading(beganMs, answering, question) { began -> answering.show(question, her, isCertain = true, began) }
        // The one before may still be there for a moment.
        val asked = answering.question?.takeIf { it.hash == question.hash && answering.agent == her } ?: return@Column
        QuestionCard(asked, answering, openTerminal = open) { choice ->
            // Her room, not this page: whoever opens her page meanwhile does not break off an answer that is on its way.
            room.scope.launch { try { answering.answer(choice.n, asked.hash, room.ways) } catch (e: NoSignature) { unsigned(e) } }
        }
    }
}

@Composable
private fun Strip(asks: String, @StringRes leads: Int, open: () -> Unit) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.testTag("strip").fillMaxWidth().background(colors.cellFill, shape).border(1.5.dp, colors.coral.copy(alpha = 0.75f), shape).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(asks, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        HoneyButton(stringResource(leads), press = open)
    }
}
