package io.github.umitkacar.kovanz.talk

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.Hexagon
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.timeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private const val QUIET_MS = 15 * 60_000L

/** The talk with one agent: at the first thing I have not read, else at the end (TalkScreen of the iPhone app). [asked] is the card of a question: it stands after her last words,
 * and [mine], a message of mine that is not in the talk yet, before it. */
@Composable
fun TalkView(reading: TalkReading, activity: TalkReading.Activity?, modifier: Modifier = Modifier, asked: (@Composable () -> Unit)? = null,
    mine: (@Composable () -> Unit)? = null, /** Another id is another message: the talk goes to it. */ mineId: Any? = null, canWrite: Boolean = false, openTerminal: (() -> Unit)? = null,
    /** The wish to stop her, beside what she does now. */ stopping: Stopping? = null, stop: (() -> Unit)? = null,
    /** Before the button that copies her newest words. */ readAloud: (@Composable RowScope.(item: String, text: String) -> Unit)? = null, /** The files that she gave. */ given: List<GivenFile> = emptyList(), givenCard: @Composable (GivenFile) -> Unit = {}, seen: (String) -> Unit, older: () -> Unit) {
    val entries = remember(reading.items, given, reading.hasMore) { TalkEntry.order(reading.items, given, reading.hasMore) }
    Column(modifier.fillMaxSize().background(LocalPalette.current.background)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            // Another record is another talk: it opens at its own place.
            if (entries.isNotEmpty()) key(reading.source) { Talk(reading, entries, givenCard, activity, asked, mine, mineId, stopping, stop, openTerminal, readAloud, seen, older) }
            // A question is there to be answered, and my message to be followed, also when there is no talk to read.
            else Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 12.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) { Nothing(reading.phase, canWrite, openTerminal.takeIf { asked == null }); mine?.invoke(); asked?.invoke() }
        }
        if (reading.phase == TalkReading.Phase.LOST && entries.isNotEmpty() && reading.readAtMs != null) OldTalk(reading.readAtMs)
    }
}

@Composable
private fun Talk(reading: TalkReading, entries: List<TalkEntry>, givenCard: @Composable (GivenFile) -> Unit, activity: TalkReading.Activity?, asked: (@Composable () -> Unit)?, mine: (@Composable () -> Unit)?, mineId: Any?, stopping: Stopping?, stop: (() -> Unit)?, openTerminal: (() -> Unit)?, readAloud: (@Composable RowScope.(String, String) -> Unit)?, seen: (String) -> Unit, older: () -> Unit) {
    val items = reading.items
    val before = if (reading.hasMore) 1 else 0
    val end = before + entries.size + (if (activity != null) 1 else 0) + (if (mine != null) 1 else 0) + if (asked != null) 1 else 0
    val unread = entries.indexOfFirst { it is TalkEntry.Item && it.item.id == reading.firstUnread }
    val list = rememberLazyListState(if (unread < 0) end else before + unread)
    val scope = rememberCoroutineScope()
    // At the end the talk moves on with her. A reader who has gone back stays where they are.
    var following by remember { mutableStateOf(unread < 0) }
    LaunchedEffect(list) {
        // Before the first drawing the list knows no size and says that it cannot move.
        snapshotFlow { Triple(list.layoutInfo.totalItemsCount > 0, list.isScrollInProgress, list.canScrollForward) }
            .collect { (isDrawn, moves, isBefore) -> if (isDrawn && (moves || !isBefore)) following = !isBefore }
    }
    val last = entries.last().key
    // Her last words: the ones to copy.
    val newest = items.lastOrNull { it.who == TalkItem.Who.AGENT && it.text != null }?.id
    LaunchedEffect(last, activity == null, asked == null) { if (following) list.animateScrollToItem(end) }
    // Whoever has just written wants to see what becomes of it. One that was there when the page opened moves nothing.
    var known by remember { mutableStateOf(mineId) }
    LaunchedEffect(mineId) { val isNew = mineId != known; known = mineId; if (isNew && mineId != null) { following = true; list.animateScrollToItem(end) } }
    // The keyboard takes half of the page: whoever reads the end still reads it.
    val foot by rememberUpdatedState(end)
    LaunchedEffect(list) { snapshotFlow { list.layoutInfo.viewportSize.height }.drop(1).collect { if (following) list.scrollToItem(foot) } }

    val tellSeen by rememberUpdatedState(seen)
    val isUnder = LocalIsUnder.current
    // What lies under another page was not seen.
    LaunchedEffect(list, isUnder) {
        if (!isUnder) snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull { (it.key as String).startsWith(TalkEntry.ITEM) }?.key as String? }
            .collect { if (it != null) tellSeen(it.removePrefix(TalkEntry.ITEM)) }
    }

    // Older words come in above: the one that was the first stays in its place.
    var first by remember { mutableStateOf(entries.first().key) }
    LaunchedEffect(entries.first().key) {
        val place = entries.indexOfFirst { it.key == first }
        first = entries.first().key
        if (place > 0) list.scrollToItem(before + place)
    }

    LazyColumn(
        Modifier.testTag("talk").fillMaxSize(), list, PaddingValues(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Bottom),
    ) {
        if (reading.hasMore) item("older") {
            Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = older).heightIn(48.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.earlier_in_this_talk), color = LocalPalette.current.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        items(entries.size, { entries[it].key }) { i ->
            val entry = entries[i]
            val item = (entry as? TalkEntry.Item)?.item
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                // A time stands where the talk begins and after a quarter of an hour of silence.
                if (i == 0 || entry.atMs - entries[i - 1].atMs > QUIET_MS) TimeMark(entry.atMs)
                if (item != null && item.id == reading.firstUnread) UnreadMark()
                if (entry is TalkEntry.File) givenCard(entry.file)
                if (item != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TalkRow(item)
                    if (item.id == newest) {
                        val isLarge = hasLargeLetters()
                        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                            readAloud?.invoke(this, item.id, item.text.orEmpty())
                            if (!isLarge) CopyButton(item.text.orEmpty())
                        }
                        if (isLarge) CopyButton(item.text.orEmpty())
                    }
                }
            }
        }
        if (activity != null) item("now") { NowLine(activity, stopping, stop, openTerminal) }
        if (mine != null) item("mine") { mine() }
        if (asked != null) item("asked") { asked() }
        item("end") { Box(Modifier.height(1.dp)) }
    }
    if (!following && list.canScrollForward) Box(Modifier.fillMaxSize().padding(bottom = 12.dp), contentAlignment = Alignment.BottomCenter) {
        val colors = LocalPalette.current
        Row(
            Modifier.clip(CircleShape).background(colors.textPrimary).clickable(role = Role.Button) { scope.launch { list.animateScrollToItem(end) } }.heightIn(48.dp).padding(horizontal = 16.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_down), null, Modifier.size(16.dp), colors.background)
            Text(stringResource(R.string.latest), color = colors.background, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun TalkRow(item: TalkItem) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val text = item.text
    val work = item.work
    when {
        text != null -> {
            if (item.who == TalkItem.Who.ME) MyWords(text) else HerWords(text)
            FilesOf(item.files)
            if (item.isCut) Small(stringResource(R.string.rest_is_too_long))
        }
        work != null -> WorkLine(work)
        else -> Small(stringResource(R.string.cannot_be_shown))
    }
}

@Composable
private fun Small(words: String) = Text(words, color = LocalPalette.current.textSecondary, fontSize = 13.sp)

@Composable
private fun TimeMark(atMs: Long) = Text(timeText(atMs), Modifier.testTag("time").fillMaxWidth(), LocalPalette.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)

/** What she does at this moment: the step that runs, and what she has done before it. */
@Composable
private fun NowLine(activity: TalkReading.Activity, stopping: Stopping?, stop: (() -> Unit)?, openTerminal: (() -> Unit)?) = Column {
    val colors = LocalPalette.current
    val isLarge = hasLargeLetters()
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Row(Modifier.testTag("now").weight(1f).heightIn(48.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Pulse()
            when (activity) {
                TalkReading.Activity.Thinking -> Text(stringResource(R.string.she_is_thinking), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                is TalkReading.Activity.Doing -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val steps = activity.work.steps
                    (steps.lastOrNull { it.ok == null } ?: steps.lastOrNull())?.let {
                        Text(cleanLine(it.tool) + "  " + cleanLine(it.title), color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    // One step alone is still running: to call it done would be too early. One that was denied does not run.
                    if (steps.singleOrNull()?.isRefused != false) Text(activity.work.summary, color = colors.textSecondary, fontSize = 13.sp)
                }
            }
        }
        if (stopping != null && !isLarge) StopButton(stopping, stop)
    }
    // Beside such letters it would have one of its own to a line.
    if (stopping != null && isLarge) StopButton(stopping, stop)
    if (stopping != null) StopWords(stopping, openTerminal)
}

/** Three cells that light up one after the other, twice a second. Still when the person has turned movement off. */
@Composable
private fun Pulse() {
    val moves = remember { ValueAnimator.areAnimatorsEnabled() }
    var lit by remember { mutableIntStateOf(0) }
    LaunchedEffect(moves) { while (moves) { delay(500); lit = (lit + 1) % 3 } }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(3) { Box(Modifier.size(9.dp, 10.4.dp).background(LocalPalette.current.accent.copy(alpha = if (!moves || lit == it) 1f else 0.3f), Hexagon(1.dp))) }
    }
}

/** What is on the screen is old, and it says how old. */
@Composable
private fun OldTalk(readAtMs: Long) = Row(Modifier.testTag("old").fillMaxWidth().background(LocalPalette.current.cellFill).padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Icon(painterResource(R.drawable.ic_failed), null, Modifier.size(16.dp), LocalPalette.current.textPrimary)
    Text(stringResource(R.string.computer_silent_as_of, timeText(readAtMs)), color = LocalPalette.current.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Nothing(phase: TalkReading.Phase, canWrite: Boolean, openTerminal: (() -> Unit)?) = Column(Modifier.padding(32.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    val colors = LocalPalette.current
    val (title, detail) = when (phase) {
        TalkReading.Phase.LOADING -> R.string.reading_the_talk to null
        TalkReading.Phase.READY -> R.string.nothing_said_yet to if (canWrite) R.string.write_the_first_words else null
        TalkReading.Phase.NO_TALK -> R.string.no_record_of_this_talk to R.string.her_terminal_shows_everything
        TalkReading.Phase.LOST -> R.string.computer_does_not_answer to R.string.the_app_keeps_trying
    }
    Text(stringResource(title), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    detail?.let { Text(stringResource(it), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center) }
    if (phase == TalkReading.Phase.NO_TALK && openTerminal != null) Box(Modifier.clickable(role = Role.Button, onClick = openTerminal).heightIn(48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.open_the_terminal), color = colors.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
