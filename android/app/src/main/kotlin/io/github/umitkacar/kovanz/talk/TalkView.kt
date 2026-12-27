package io.github.umitkacar.kovanz.talk

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.Hexagon
import io.github.umitkacar.kovanz.LeadsTheEarOn
import io.github.umitkacar.kovanz.LocalCoveredFrom
import io.github.umitkacar.kovanz.LocalEarsPlace
import io.github.umitkacar.kovanz.LocalIsCovered
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.LocalQuestionsHead
import io.github.umitkacar.kovanz.PageKeys
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hive.LocalQuestionRooms
import io.github.umitkacar.kovanz.isLow
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.timeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val QUIET_MS = 15 * 60_000L
/** The place of her question in the list. */
private const val ASKED = "asked"

/** The talk with one agent: at the first thing I have not read, else at the end (TalkScreen of the iPhone app). [atTheEnd]: the person came for her question, so it begins there also with much unread. [asked] is the card of a question: it stands after her last words,
 * and [mine], a message of mine that is not in the talk yet, before it. */
@Composable
fun TalkView(reading: TalkReading, activity: TalkReading.Activity?, modifier: Modifier = Modifier, asked: (@Composable () -> Unit)? = null, /** Another id is another question. */ askedId: Any? = null, /** Whether [asked] is the card of a question that was read, also of one for the terminal alone. If that changes, another card stands there. */ isACard: Boolean = true, /** Whether [asked] itself says that the talk is read. Then nothing above it does: on a low glass the page goes past that, and the ear would hear it twice. */ saysWhy: Boolean = false, atTheEnd: Boolean = false, /** With each more the talk goes to her question. */ toQuestion: Int = 0,
    mine: (@Composable () -> Unit)? = null, /** Another id is another message: the talk goes to it. */ mineId: Any? = null, /** With each more it goes there too, also from the first new words. */ toMine: Int = 0, /** The keys that turn its pages. */ pages: PageKeys? = null, canWrite: Boolean = false, openTerminal: (() -> Unit)? = null,
    /** The wish to stop her, beside what she does now. */ stopping: Stopping? = null, stop: (() -> Unit)? = null,
    /** Before the button that copies her newest words. */ readAloud: (@Composable RowScope.(item: String, text: String) -> Unit)? = null, /** The files that she gave. */ given: List<GivenFile> = emptyList(), givenCard: @Composable (GivenFile) -> Unit = {}, /** Gives an answer of hers to another agent. Null: that cannot be done from here. */ give: ((TalkItem) -> Unit)? = null, seen: (String) -> Unit, older: () -> Unit) {
    val entries = remember(reading.items, given, reading.hasMore) { TalkEntry.order(reading.items, given, reading.hasMore) }
    // To which one the talk has gone. Another record begins at its own place and not there once more.
    val gone = remember { mutableIntStateOf(0) }
    val room = remember { EarsRoom() }
    // What stands last when her question has gone: what she does now, or her newest words.
    val lasts = remember { EarsPlace() }
    val head = remember { EarsPlace() }
    // Or the card that has come in its place.
    LeadsTheEarOn(if (asked == null) null else isACard, room, if (asked == null) lasts else head, at = Triple(asked == null, entries.isEmpty(), activity != null))
    val card: (@Composable () -> Unit)? = asked?.let { { Box(room.watched.then(LocalQuestionRooms.current?.inHerTalk?.watched ?: Modifier)) { it() } } }
    Column(modifier.fillMaxSize().background(LocalPalette.current.background)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalIsUnder provides (LocalIsUnder.current || LocalIsCovered.current), LocalEarsPlace provides lasts, LocalQuestionsHead provides head) {
                // Another record is another talk: it opens at its own place.
                if (entries.isNotEmpty()) key(reading.source) { Talk(pages, reading, entries, givenCard, activity, card, askedId, atTheEnd, toQuestion, mine, mineId, toMine, gone, stopping, stop, openTerminal, readAloud, give, seen, older) }
                // A question is there to be answered, and my message to be followed, also when there is no talk to read.
                else WithoutATalk(askedId, card, mine) { if (card == null || !saysWhy) Nothing(reading.phase, canWrite, openTerminal.takeIf { asked == null }) }
            }
        }
        if (entries.isNotEmpty()) when (reading.phase) {
            TalkReading.Phase.LOST -> if (reading.readAtMs != null) OldTalk(stringResource(R.string.computer_silent_as_of, timeText(reading.readAtMs)))
            // A message for this talk waits then, and here stands why.
            TalkReading.Phase.NO_TALK -> OldTalk(stringResource(R.string.no_record_of_this_talk))
            else -> Unit
        }
    }
}

/** The page goes to the head of her question: above it stands why there is no talk, and on a low glass the question lies below that. */
@Composable
private fun WithoutATalk(askedId: Any?, asked: (@Composable () -> Unit)?, mine: (@Composable () -> Unit)?, why: @Composable () -> Unit) {
    val page = rememberScrollState()
    /** Where her question begins on the page. */
    var head by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(askedId) { if (askedId != null) afterTheFinger(page) { page.scrollTo(snapshotFlow { head }.filterNotNull().first()) } }
    Column(Modifier.verticalScroll(page).padding(16.dp, 12.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        why()
        mine?.invoke()
        if (asked != null) Box(Modifier.onPlaced { head = it.positionInParent().y.toInt() }) {
            asked()
            DisposableEffect(Unit) { onDispose { head = null } }
        }
    }
}

/** A finger goes before every other movement of a page and ends it. When it has let go, [go] tries again. */
private suspend fun afterTheFinger(page: ScrollableState, go: suspend () -> Unit) {
    while (true) {
        try { return go() } catch (_: CancellationException) { currentCoroutineContext().ensureActive() }
        // Who goes first is known a little before the page says that it moves.
        withFrameNanos { }
        snapshotFlow { page.isScrollInProgress }.first { !it }
    }
}

@Composable
private fun Talk(pages: PageKeys?, reading: TalkReading, entries: List<TalkEntry>, givenCard: @Composable (GivenFile) -> Unit, activity: TalkReading.Activity?, asked: (@Composable () -> Unit)?, askedId: Any?, atTheEnd: Boolean, toQuestion: Int, mine: (@Composable () -> Unit)?, mineId: Any?, toMine: Int, gone: MutableIntState, stopping: Stopping?, stop: (() -> Unit)?, openTerminal: (() -> Unit)?, readAloud: (@Composable RowScope.(String, String) -> Unit)?, give: ((TalkItem) -> Unit)?, seen: (String) -> Unit, older: () -> Unit) {
    val items = reading.items
    val before = if (reading.hasMore) 1 else 0
    val end = before + entries.size + (if (activity != null) 1 else 0) + (if (mine != null) 1 else 0) + if (asked != null) 1 else 0
    val unread = entries.indexOfFirst { it is TalkEntry.Item && it.item.id == reading.firstUnread }
    // Of a question that is higher than the glass the person reads the head first.
    val foot by rememberUpdatedState(if (asked != null) end - 1 else end)
    val atMine by rememberUpdatedState(before + entries.size + if (activity != null) 1 else 0)
    // The person comes for a message of theirs, now.
    val isLed = toMine > gone.intValue
    /** The first of the new words was not on the glass yet. */
    val isNewAbove by rememberUpdatedState(unread > entries.indexOfFirst { it is TalkEntry.Item && it.item.id == reading.lastRead })
    val ear = LocalEarsPlace.current
    var heardWhole by remember { mutableStateOf<String?>(null) }
    if (ear?.isLed == true && activity == null) heardWhole = entries.last().key
    val list = rememberLazyListState(if (isLed) atMine else if (unread < 0 || atTheEnd) foot else before + unread)
    val scope = rememberCoroutineScope()
    // At the end the talk moves on with her. A reader who has gone back stays where they are.
    var following by rememberSaveable { mutableStateOf(!isLed && (unread < 0 || atTheEnd)) }
    // What she does now goes away as well, and the reader may stand there. When she asks, the talk brings her question, and it is heard from its head.
    val now = remember { EarsRoom() }
    val next = if (asked != null && following) LocalQuestionsHead.current else ear
    if (next != null) LeadsTheEarOn(activity != null, now, next, at = asked != null, leads = activity == null)
    /** The person began below the first unread words and has not been there yet. */
    var isPassedOver by rememberSaveable { mutableStateOf(unread >= 0 && (atTheEnd || isLed)) }
    /** How many movements of the talk are not by a finger and have not ended. */
    var brings by remember { mutableIntStateOf(0) }
    /** Words that come in above [place] meanwhile give it another number, and the list goes to the one that it was told. */
    suspend fun goesTo(place: () -> Int) { brings += 1; try { do { val to = place(); list.animateScrollToItem(to) } while (to != place()) } finally { brings -= 1 } }
    /** Whoever stands at the head of a high question is not at the end. */
    suspend fun goesToTheEnd() { goesTo { foot }; if (asked != null) following = !list.canScrollForward }
    LaunchedEffect(list) {
        // Before the first drawing the list knows no size and says that it cannot move. On its own way to the end the talk is before it too, and has not let go of it.
        snapshotFlow { Triple(list.layoutInfo.totalItemsCount > 0, list.isScrollInProgress && brings == 0, list.canScrollForward) }
            .collect { (isDrawn, isMoved, isBefore) -> if (isDrawn && (isMoved || !isBefore)) following = !isBefore }
    }
    val last = entries.last().key
    // Her last words: the ones to copy.
    val newest = items.lastOrNull { it.who == TalkItem.Who.AGENT && it.text != null }?.id
    LaunchedEffect(last, activity == null, asked == null) { if (following) goesToTheEnd() }
    LaunchedEffect(toQuestion) { if (toQuestion > 0) { following = true; afterTheFinger(list) { if (following || list.firstVisibleItemIndex >= foot) goesToTheEnd() } } }
    // Nobody finds the button that allows without what it allows. The place in a question belongs to that question, and to the glass on which it was read.
    LaunchedEffect(askedId) { if (askedId != null) afterTheFinger(list) { if (following || list.firstVisibleItemIndex >= foot) goesToTheEnd() } }
    // Whoever has just written wants to see what becomes of it. One that was there when the page opened moves nothing.
    var known by remember { mutableStateOf(mineId) }
    LaunchedEffect(mineId) { val isNew = mineId != known; known = mineId; if (isNew && mineId != null) { following = true; goesToTheEnd() } }
    // The words about it change and grow, and its buttons with them, without a new row: whoever reads the end still sees it whole.
    val hasMine by rememberUpdatedState(mine != null && asked == null)
    LaunchedEffect(list) {
        snapshotFlow { hasMine && brings == 0 && !list.isScrollInProgress && list.canScrollForward }.collect { if (it) afterTheFinger(list) { if (following) goesTo { foot } } }
    }
    LaunchedEffect(toMine) {
        if (toMine <= gone.intValue) return@LaunchedEffect
        gone.intValue = toMine
        if (isNewAbove) isPassedOver = true
        // Her next words do not call them to the end while they are on the way.
        following = false
        goesTo { atMine }
        following = !list.canScrollForward
    }
    // The keyboard takes half of the page: whoever reads the end still reads it. Only asked for: the height changes while the page is being laid out.
    // Of a question that has become higher than the glass they see the head, unless they have read on into it by themselves.
    val lowest by rememberUpdatedState(end)
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.viewportSize.height }.filter { it > 0 }.drop(1).collect {
            val hasReadOn = brings == 0 && list.firstVisibleItemIndex >= foot && list.firstVisibleItemScrollOffset > 0
            if (following) list.requestScrollToItem(if (hasReadOn) lowest else foot)
        }
    }

    // Only a finger: the talk moves by itself too, with her words, and whoever writes then keeps the keyboard. The focus stays, for a mark in her words lives on it.
    val keyboard by rememberUpdatedState(LocalSoftwareKeyboardController.current)
    LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) keyboard?.hide() } }

    val tellSeen by rememberUpdatedState(seen)
    val isUnder = LocalIsUnder.current
    // Under her terminal the keys are not for the talk.
    if (pages != null && !isUnder) DisposableEffect(pages, list) {
        val turn: (Int) -> Unit = { way ->
            // A little of the page before stays, to read on from. Whoever turns back is not called to the end by her next words.
            scope.launch { list.scrollBy(way * 0.85f * list.layoutInfo.viewportSize.height); following = !list.canScrollForward }
        }
        pages.turn = turn
        onDispose { if (pages.turn === turn) pages.turn = null }
    }

    // What lies under another page was not seen. Nor what has no room: without any height the list still names one item, and the one above it.
    // Whoever began below the unread words has not read them: they stay unread until the first of them has been on the glass.
    val firstNew by rememberUpdatedState(reading.firstUnread?.let { TalkEntry.ITEM + it })
    LaunchedEffect(list, isUnder, isPassedOver) {
        if (isUnder) return@LaunchedEffect
        if (isPassedOver) {
            // Without a first one there is nowhere to go, and nothing is held back.
            snapshotFlow { firstNew == null || list.layoutInfo.run { visibleItemsInfo.any { it.key == firstNew && viewportSize.height > 0 && it.offset >= viewportStartOffset && it.offset < viewportEndOffset } } }.first { it }
            isPassedOver = false
        } else snapshotFlow { list.layoutInfo.run { visibleItemsInfo.lastOrNull { (it.key as String).startsWith(TalkEntry.ITEM) && viewportSize.height > 0 && it.offset < viewportEndOffset && it.offset + it.size > viewportStartOffset }?.key as String? } }
            .collect { if (it != null) tellSeen(it.removePrefix(TalkEntry.ITEM)) }
    }

    // Older words come in above: the one that was the first stays in its place.
    var first by remember { mutableStateOf(entries.first().key) }
    LaunchedEffect(entries.first().key) {
        val place = entries.indexOfFirst { it.key == first }
        first = entries.first().key
        if (place > 0) list.scrollToItem(before + place)
    }

    // A question off the glass may be drawn already, and one that is being brought has not come to rest. Its moment begins after both.
    val isInSight by remember(list) { derivedStateOf { list.layoutInfo.run { visibleItemsInfo.any { it.key == ASKED && it.offset < viewportEndOffset && it.offset + it.size > viewportStartOffset } } } }
    val covered = remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    Column(Modifier.fillMaxSize()) {
    // Over the talk and not on it: nothing of a question is covered.
    if (isPassedOver && unread >= 0) ToTheNew { scope.launch { following = false; goesTo { before + unread } } }
    Box(Modifier.weight(1f)) {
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
            // Whoever is led to her newest words hears them whole. They stay one stop, for the frame stands there.
            val isLast = i == entries.lastIndex && activity == null
            val isWhole = heardWhole == entry.key || isLast && ear?.isLed == true
            Column((if (isLast) Modifier.leadsTheEar(ear) else Modifier).then(if (isLast || isWhole) Modifier.semantics(mergeDescendants = isWhole) {} else Modifier), Arrangement.spacedBy(18.dp)) {
                // A time stands where the talk begins and after a quarter of an hour of silence.
                if (i == 0 || entry.atMs - entries[i - 1].atMs > QUIET_MS) TimeMark(entry.atMs)
                if (item != null && item.id == reading.firstUnread) UnreadMark()
                if (entry is TalkEntry.File) givenCard(entry.file)
                if (item != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TalkRow(item, give)
                    if (item.id == newest) {
                        val isLarge = hasLargeLetters()
                        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                            readAloud?.invoke(this, item.id, item.text.orEmpty())
                            if (!isLarge) CopyButton(item.text.orEmpty())
                        }
                        if (isLarge) CopyButton(item.text.orEmpty())
                        // Three beside each other have no room on a phone.
                        if (give != null) Box(Modifier.testTag("gives")) { Act(R.string.give_to_another, { give(item) }) }
                    }
                }
            }
        }
        if (activity != null) item("now") { Box(now.watched) { NowLine(activity, stopping, stop, openTerminal) } }
        if (mine != null) item("mine") { mine() }
        if (asked != null) item(ASKED) { CompositionLocalProvider(LocalIsUnder provides (isUnder || !isInSight || brings > 0), LocalCoveredFrom provides covered) { asked() } }
        item("end") { Box(Modifier.height(1.dp)) }
    }
    // The keyboard and a long draft take room as well, and the height of the phone says nothing of them.
    val enough = with(LocalDensity.current) { 200.dp.toPx() }
    val hasLittleRoom by remember(list, enough) { derivedStateOf { list.layoutInfo.viewportSize.height < enough } }
    val hasFewWords = hasLargeLetters() || isLow() || hasLittleRoom
    // In the largest letters and on a low glass it would lie over the very words of the question, and a yes counts them as read.
    if (!following && list.canScrollForward && !(hasFewWords && isInSight)) Box(Modifier.fillMaxSize().padding(bottom = 12.dp), contentAlignment = Alignment.BottomCenter) {
        val colors = LocalPalette.current
        DisposableEffect(covered) { onDispose { covered.floatValue = Float.POSITIVE_INFINITY } }
        Row(
            Modifier.onGloballyPositioned { covered.floatValue = it.positionInWindow().y }.clip(CircleShape).background(colors.textPrimary).clickable(role = Role.Button) { scope.launch { if (list.firstVisibleItemIndex < foot) goesToTheEnd() else goesTo { lowest } } }.heightIn(48.dp).padding(horizontal = 16.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_down), null, Modifier.size(16.dp), colors.background)
            Text(stringResource(R.string.latest), color = colors.background, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    } }
}

/** The way up to the first unread words, for whoever began below them. */
@Composable
private fun ToTheNew(go: () -> Unit) = Row(
    Modifier.testTag("to-the-new").fillMaxWidth().clickable(onClickLabel = stringResource(R.string.touch_go_to_the_new), role = Role.Button, onClick = go).heightIn(48.dp).padding(horizontal = 16.dp),
    Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    val colors = LocalPalette.current
    Icon(painterResource(R.drawable.ic_up), null, Modifier.size(16.dp), colors.honey)
    Text(stringResource(R.string.new_items), color = colors.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun TalkRow(item: TalkItem, give: ((TalkItem) -> Unit)?) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val text = item.text
    val work = item.work
    when {
        text != null -> {
            if (item.who == TalkItem.Who.ME) MyWords(text, isWhole = !item.isCut) else HerWords(text, give?.let { { it(item) } })
            FilesOf(item.files)
            // It stands where she got it.
            if (item.writtenMs != null) Text(stringResource(R.string.written_at, timeText(item.writtenMs)), Modifier.testTag("written").fillMaxWidth(), LocalPalette.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.End)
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
        Row(Modifier.testTag("now").weight(1f).heightIn(48.dp).leadsTheEar(LocalEarsPlace.current).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Pulse()
            when (activity) {
                TalkReading.Activity.Thinking -> Text(stringResource(R.string.she_is_thinking), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                is TalkReading.Activity.Doing -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val steps = activity.work.steps
                    (steps.lastOrNull { it.ok == null } ?: steps.lastOrNull())?.let {
                        Text(cleanLine(it.tool) + "  " + cleanLine(it.title), color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, maxLines = if (isLarge) 8 else 2, overflow = TextOverflow.Ellipsis)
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

/** What is on the screen is not her talk of now, and it says so. */
@Composable
private fun OldTalk(words: String) = Row(Modifier.testTag("old").fillMaxWidth().background(LocalPalette.current.cellFill).padding(16.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Icon(painterResource(R.drawable.ic_failed), null, Modifier.size(16.dp), LocalPalette.current.textPrimary)
    Text(words, color = LocalPalette.current.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun Nothing(phase: TalkReading.Phase, canWrite: Boolean, openTerminal: (() -> Unit)?) = Column(Modifier.padding(32.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    val colors = LocalPalette.current
    val (title, detail) = when (phase) {
        TalkReading.Phase.LOADING -> R.string.reading_the_talk to null
        TalkReading.Phase.READY -> R.string.nothing_said_yet to if (canWrite) R.string.write_the_first_words else null
        TalkReading.Phase.NO_TALK -> R.string.no_record_of_this_talk to R.string.her_terminal_shows_what_is_there_now
        TalkReading.Phase.LOST -> R.string.computer_does_not_answer to R.string.the_app_keeps_trying
    }
    Text(stringResource(title), Modifier.leadsTheEar(LocalEarsPlace.current).semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    detail?.let { Text(stringResource(it), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center) }
    if (phase == TalkReading.Phase.NO_TALK && openTerminal != null) Box(Modifier.clickable(role = Role.Button, onClick = openTerminal).heightIn(48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.open_the_terminal), color = colors.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
