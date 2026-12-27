package io.github.umitkacar.kovanz.hive

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.BeforeWords
import io.github.umitkacar.kovanz.Hexagon
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.link.said
import io.github.umitkacar.kovanz.settings.HelpButton
import io.github.umitkacar.kovanz.settings.HelpTopic
import io.github.umitkacar.kovanz.timeText
import kotlin.math.sqrt

/** The hive as plain rows, for a person who would rather read (SessionsView.list and AgentRow of the iPhone app). */
@Composable
fun AgentList(reading: HiveReading, modifier: Modifier = Modifier, space: PaddingValues = PaddingValues(16.dp), title: String? = null,
    /** The session whose other panes the person asked for in the hive. */ unfolds: String? = null,
    /** Whose page stands beside the list: her session and her pane. */ beside: Pair<String, String>? = null,
    /** Under all agents. */ foot: (@Composable () -> Unit)? = null,
    /** Null: a row leads nowhere yet, so it shows no arrow and takes no touch. */
    open: ((Session, Pane, String) -> Unit)?) {
    val colors = LocalPalette.current
    var unfolded by rememberSaveable(unfolds) { mutableStateOf(listOfNotNull(unfolds)) }
    val way = open?.let { rememberWay(reading, it) }
    val names = reading.sessions.keys { it.id }
    LazyColumn(modifier.fillMaxSize().background(colors.background), rememberReadersPlace(), space) {
        title?.let { item { Text(it, Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold) } }
        if (reading.isOld) item { OldReading(reading) }
        if (reading.link == HiveReading.Link.LIVE && reading.sessions.isEmpty()) item { NoSessions() }
        reading.sessions.forEachIndexed { i, session ->
            val place = names[i]
            item("head\n$place") {
                Text(cleanLine(session.heading), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, color = colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            if (session.isUnavailable) item("unreadable\n$place") { Unreadable(cleanLine(session.error)) }
            val labels = session.labels
            val (agents, others) = session.panes.partition { it.isAgent }
            rows(agents, { it.id == beside.of(session) }, key = { "pane\n$place\n${it.id}" }) { pane -> labels.getValue(pane.id).let { name -> AgentRow(pane, name, reading.isUnseen(pane), pane.id == beside.of(session), way?.leads(session.id, pane, name)) } }
            if (others.isNotEmpty()) {
                val isOpen = session.id in unfolded
                // Shells and other programs: a person who looks for an agent does not walk past them.
                item("fold\n$place") { Fold(others.size, isOpen) { unfolded = if (isOpen) unfolded - session.id else unfolded + session.id } }
                if (isOpen) rows(others, { it.id == beside.of(session) }, key = { "shell\n$place\n${it.id}" }) { pane -> labels.getValue(pane.id).let { name -> ShellRow(name, pane.id == beside.of(session), open = way?.leads(session.id, pane, name)) } }
            }
        }
        if (foot != null) item("foot") { Box(Modifier.padding(top = 20.dp)) { foot() } }
    }
}

internal fun Pair<String, String>?.of(session: Session): String? = this?.takeIf { it.first == session.id }?.second

/**
 * Where the reader of a list is. A row with a key keeps its place on the glass when something comes above it. Only whoever stands at
 * the very head sees what comes there: a notice, for example.
 */
@Composable
internal fun rememberReadersPlace(): LazyListState = rememberLazyListState().also { place ->
    Snapshot.withoutReadObservation { if (place.firstVisibleItemIndex == 0 && place.firstVisibleItemScrollOffset == 0 && !place.isScrollInProgress) place.requestScrollToItem(0) }
}

/** A key for each of them. A list falls when one key stands in it twice, so the second one of a name gets another. */
internal fun <T> List<T>.keys(name: (T) -> String): List<String> {
    val times = mutableMapOf<String, Int>()
    return map { one -> name(one).let { key -> val nth = (times[key] ?: 0) + 1; times[key] = nth; if (nth == 1) key else "$key\n\n$nth" } }
}

/** Leads to an agent of the last reading, by the id of her session. It stays the same while the readings change, and so do the rows that hold it. */
@Composable
internal fun rememberWay(reading: HiveReading, open: (Session, Pane, String) -> Unit): (String, Pane, String) -> Unit {
    val now by rememberUpdatedState(reading)
    val opens by rememberUpdatedState(open)
    return remember { { session, pane, name -> now.sessions.firstOrNull { it.id == session }?.let { opens(it, pane, name) } } }
}

@Composable
internal fun ((String, Pane, String) -> Unit).leads(session: String, pane: Pane, name: String): () -> Unit = remember(this, session, pane, name) { { this(session, pane, name) } }

internal fun <T> LazyListScope.rows(panes: List<T>, /** Whose page stands beside the list. */ isOpen: (T) -> Boolean = { false }, /** Where the line between two begins. */ inset: Dp = 76.dp, /** Whoever reads stays where they are when something comes above. */ key: ((T) -> String)? = null, row: @Composable (T) -> Unit) = items(panes.size, key?.let { panes.keys(it) }?.let { keys -> { i -> keys[i] } }) { i ->
    val colors = LocalPalette.current
    val top = if (i == 0) 26.dp else 0.dp
    val bottom = if (i == panes.lastIndex) 26.dp else 0.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    Column(Modifier.clip(shape).background(colors.cellFill)) {
        if (i > 0) Box(Modifier.padding(start = inset, end = 16.dp).fillMaxWidth().heightIn(1.dp).background(colors.cellStroke.copy(alpha = 0.6f)))
        Box(Modifier.standsBeside(isOpen(panes[i]))) { row(panes[i]) }
    }
}

/** The row whose page stands beside the list. By night the lighter ground takes the words of her state their contrast, so there the line at the edge says it alone. */
@Composable
internal fun Modifier.standsBeside(isOpen: Boolean): Modifier {
    if (!isOpen) return this
    val colors = LocalPalette.current
    return background(if (colors.isNight) colors.cellFill else colors.cellLight).drawBehind {
        val line = 4.dp.toPx()
        drawRect(colors.honey, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - line else 0f, 0f), Size(line, size.height))
    }
}

private fun Modifier.opens(open: (() -> Unit)?) = if (open == null) this else clickable(role = Role.Button, onClick = open)

@Composable
internal fun Arrow() = Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), LocalPalette.current.textSecondary.copy(alpha = 0.5f))

/** One agent: her bee, her name, how she is, and what she works on. */
@Composable
internal fun AgentRow(pane: Pane, name: String, isUnseen: Boolean, /** Her page stands beside the list. */ isOpen: Boolean = false, open: (() -> Unit)?) =
    AgentRow(pane.look, pane.worker, name, stringResource(pane.look.word), cleanLine(pane.task), isUnseen, isOpen = isOpen, open = open)

@Composable
internal fun AgentRow(look: PaneLook, worker: Worker, name: String, word: String, task: String, isUnseen: Boolean = false, /** Beside her word: since when, for example. */ note: String = "", isOpen: Boolean = false, modifier: Modifier = Modifier, /** What a search has looked for. */ marks: Wanted? = null, /** The person has seen that she is done. */ seen: (() -> Unit)? = null, open: (() -> Unit)?) {
    val colors = LocalPalette.current
    Row(
        modifier.testTag("agent").fillMaxWidth().opens(open).padding(16.dp, 20.dp).semantics(mergeDescendants = true) { if (isOpen) selected = true },
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        BeforeWords({ CellBee(look, worker) }, Modifier.weight(1f)) { place -> Column(place, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                HerName(name, Modifier.weight(1f, fill = false), marks?.anywhere(name))
                if (isUnseen) {
                    val words = stringResource(R.string.not_seen_yet)
                    Box(Modifier.size(9.dp).background(colors.honey, CircleShape).semantics { contentDescription = words })
                }
            }
            Marked(word, marks?.fromTheStart(word, ' '), Modifier, colors.of(look.tone), 15.sp, FontWeight.SemiBold)
            if (task.isNotBlank()) Marked(task, marks?.anywhere(task), Modifier, colors.textSecondary, 15.sp, lines = if (hasLargeLetters()) 6 else 2)
            if (note.isNotEmpty()) Marked(note, marks?.fromTheStart(note, '/'), Modifier, colors.textSecondary, 13.sp)
        } }
        // The ear has it as an action of the row.
        if (seen != null) Box(Modifier.testTag("seen").clearAndSetSemantics {}.clip(CircleShape).clickable(onClick = seen).size(48.dp), Alignment.Center) { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), colors.honey) }
        if (open != null) Arrow()
    }
}

/** Two agents of one project are told apart by the end of their names, "web-shop" and "web-shop-2", so a long one is cut in its middle. Large letters have more lines, and there nothing can be cut but the end. */
@Composable
internal fun HerName(name: String, modifier: Modifier = Modifier, marks: List<IntRange>? = null) {
    val isLarge = hasLargeLetters()
    Marked(name, marks, modifier, LocalPalette.current.textPrimary, 17.sp, FontWeight.SemiBold, if (isLarge) 5 else 1, if (isLarge) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis)
}

/** Words of a row. What a search has found in them has a ground of its own, as in the search of a talk. */
@Composable
internal fun Marked(words: String, marks: List<IntRange>?, modifier: Modifier, tone: Color, size: TextUnit, weight: FontWeight? = null, lines: Int = Int.MAX_VALUE, cut: TextOverflow = TextOverflow.Ellipsis) {
    if (marks.isNullOrEmpty()) return Text(words, modifier, tone, fontSize = size, fontWeight = weight, maxLines = lines, overflow = cut)
    val colors = LocalPalette.current
    val marked = buildAnnotatedString {
        append(words)
        for (range in marks) addStyle(SpanStyle(colors.background, background = colors.honey), range.first, range.last + 1)
    }
    Text(marked, modifier, tone, fontSize = size, fontWeight = weight, maxLines = lines, overflow = cut)
}

/** Such a row on its own, for the hive of a person who reads large letters: a cell holds three of them, a row the whole of her name. */
@Composable
internal fun RowOfTheHive(row: @Composable () -> Unit) = Box(Modifier.clip(RoundedCornerShape(26.dp)).background(LocalPalette.current.cellFill)) { row() }

/** Her cell of the comb at the start of a row: the same bee as in the hive, so a person finds her again. It grows a little with the letters and leaves them the room. */
@Composable
internal fun CellBee(look: PaneLook, worker: Worker) {
    val colors = LocalPalette.current
    val tone = colors.of(look.tone)
    val calls = look.bee == PaneLook.Bee.CALLING
    val width = 48.dp * LocalDensity.current.fontScale.coerceIn(1f, BESIDE_THE_PAGE)
    val shape = Hexagon(6.dp)
    val top = if (look.bee == PaneLook.Bee.NONE) colors.cellFill else colors.cellLight
    Box(
        Modifier.size(width, width * 2 / sqrt(3f)).background(Brush.verticalGradient(listOf(top, colors.cellFill)), shape)
            .border(if (calls) 2.dp else 1.2.dp, tone.copy(alpha = if (calls) 1f else 0.55f), shape),
        contentAlignment = Alignment.Center,
    ) {
        val bee = Modifier.size(width * 0.86f)
        when (look.bee) {
            PaneLook.Bee.NONE -> Icon(painterResource(R.drawable.ic_terminal), null, Modifier.size(20.dp), tone)
            PaneLook.Bee.CALLING -> Image(painterResource(worker.calling), null, bee)
            PaneLook.Bee.RESTING -> Image(painterResource(worker.resting), null, bee)
            PaneLook.Bee.BUSY -> Image(painterResource(worker.still), null, bee)
            PaneLook.Bee.LANDED -> { Image(painterResource(worker.still), null, bee); Image(painterResource(R.drawable.load), null, bee) }
        }
    }
}

/** A shell has no state to tell and no bee. */
@Composable
internal fun ShellRow(name: String, isOpen: Boolean, marks: Wanted? = null, open: (() -> Unit)?) {
    val colors = LocalPalette.current
    Row(
        Modifier.testTag("shell").fillMaxWidth().semantics { if (isOpen) selected = true }.opens(open).heightIn(48.dp).padding(16.dp, 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_terminal), null, Modifier.size(20.dp), colors.textSecondary)
        Marked(name, marks?.anywhere(name), Modifier.weight(1f), colors.textPrimary, 15.sp)
        if (open != null) Arrow()
    }
}

@Composable
private fun Fold(count: Int, isOpen: Boolean, turn: () -> Unit) {
    val colors = LocalPalette.current
    val words = pluralStringResource(R.plurals.other_panes, count, count)
    Row(Modifier.testTag("fold").fillMaxWidth().clickable(role = Role.Button, onClick = turn)
        .semantics { if (isOpen) collapse { turn(); true } else expand { turn(); true } }.heightIn(48.dp).padding(16.dp, 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(words, color = colors.textSecondary, fontSize = 15.sp)
        Text(if (isOpen) "−" else "+", Modifier.clearAndSetSemantics {}, color = colors.textSecondary, fontSize = 17.sp)
    }
}

@Composable
internal fun Unreadable(why: String) {
    val words = if (why.isBlank()) stringResource(R.string.session_unreadable) else stringResource(R.string.session_unreadable_why, why)
    Text(words, Modifier.padding(bottom = 8.dp), color = LocalPalette.current.of(PaneLook.Tone.HONEY), fontSize = 15.sp)
}

/** The first page of somebody who has just paired can be this one. */
@Composable
internal fun NoSessions() = Column {
    Text(stringResource(R.string.no_sessions), color = LocalPalette.current.textSecondary, fontSize = 17.sp)
    HelpButton(HelpTopic.EMPTY)
}

/** Says plainly that nothing below is of now, and of when it is. */
@Composable
internal fun OldReading(reading: HiveReading, /** Not on the page of an agent, which needs the room. */ helps: Boolean = true) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    val fault = reading.fault
    Column(
        Modifier.fillMaxWidth().background(colors.cellFill, shape).border(1.dp, (if (fault == null) colors.danger else colors.honey).copy(alpha = 0.6f), shape).padding(10.dp),
    ) {
        Column(Modifier.testTag("old").fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
            if (!reading.isNamed) Text(fault?.said() ?: AnnotatedString(stringResource(R.string.mac_unreachable)), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            val since = reading.readAtMs?.let { stringResource(R.string.last_reading_from, timeText(it, withSeconds = true)) }
            Text(since ?: stringResource(R.string.no_data_yet), color = colors.textSecondary, fontSize = 12.sp)
        }
        if (helps && fault == null) HelpButton(HelpTopic.UNREACHABLE)
    }
}
