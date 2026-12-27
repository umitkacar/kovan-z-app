package io.github.umitkacar.kovanz.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import io.github.umitkacar.kovanz.LocalLongDay
import io.github.umitkacar.kovanz.PageKeys
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Turns
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.groundToTheEdge
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.search.SearchRoom.Phase
import io.github.umitkacar.kovanz.search.SearchRoom.Side
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.terminal.Ink
import io.github.umitkacar.kovanz.timeText
import io.github.umitkacar.kovanz.turnsPages
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One field for the talk and the terminal of one agent (SearchPage of the iPhone app). It lies over her page and is dark by day
 * too, as the terminal is. [side] is the one that she was read on. Nothing of it outlives the page: not the letters and not the lines.
 */
@Composable
fun SearchPage(agent: AgentId, name: String, talkWay: TalkWay, linesWay: LinesWay, side: Side, close: () -> Unit) {
    val phone = LocalContext.current.applicationContext // the room outlives an activity
    val locale = LocalConfiguration.current.locales[0]
    val isLong = LocalLongDay.current
    val you = stringResource(R.string.you)
    SearchPage(agent, close) {
        SearchRoom(agent, talkWay, linesWay, { item -> (if (item.who == TalkItem.Who.ME) you else name) + " · " + timeText(phone, locale, item.atMs, isLong = isLong) }, side)
    }
}

/** Keeps the room while the phone is turned, and not a moment longer. */
internal class SearchKeeper : ViewModel() {
    private var room: SearchRoom? = null
    private var agent: AgentId? = null
    private var reading: Job? = null

    fun room(agent: AgentId, make: () -> SearchRoom): SearchRoom {
        room?.let { if (this.agent == agent) return it else forget(it) }
        return make().also { room = it; this.agent = agent }
    }
    /** Once for each room. */
    fun begin() { if (reading == null) read() }
    fun read() {
        val room = room ?: return
        reading?.cancel()
        reading = viewModelScope.launch {
            launch { room.readTalk() }
            launch { room.readTerminal() }
        }
    }
    /** The end of an older page takes nothing from a newer one. */
    fun forget(old: SearchRoom) {
        if (old !== room) return
        reading?.cancel()
        reading = null
        room = null
        agent = null
    }
}

@Composable
internal fun SearchPage(agent: AgentId, close: () -> Unit, make: () -> SearchRoom) {
    val activity = LocalActivity.current as ComponentActivity
    val keeper = remember(activity) { ViewModelProvider(activity)[SearchKeeper::class.java] }
    val room = remember(keeper, agent) { keeper.room(agent, make) }
    // Behind a locked phone nothing of hers stays in the memory.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!activity.isChangingConfigurations) close() }
    DisposableEffect(keeper, room) {
        keeper.begin()
        onDispose { if (!activity.isChangingConfigurations) keeper.forget(room) }
    }
    LaunchedEffect(room, room.query) {
        delay(PAUSE_MS)
        room.search()
    }
    BackHandler { if (room.opened != null) room.open(null) else close() }
    // From the field too: in the whole text nothing can be pressed.
    val pages = remember { PageKeys() }
    Column(Modifier.testTag("search").turnsPages(pages).fillMaxSize().groundToTheEdge(Ink.paper, hasLightSigns = true).background(Ink.paper), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().groundToTheEdge(Ink.bar).background(Ink.bar).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = WIDEST)) {
                val isShort = isShortOfRoom()
                if (!isShort) Bar(close)
                Head(room, isShort)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)), contentAlignment = Alignment.Center) {
            Content(room, pages, keeper::read)
        }
    }
}

private const val PAUSE_MS = 150L
private val WIDEST = 720.dp

@Composable
private fun Bar(close: () -> Unit) = Box(Modifier.fillMaxWidth().heightIn(56.dp), contentAlignment = Alignment.Center) {
    IconButton(R.drawable.ic_back, stringResource(R.string.back), Modifier.align(Alignment.CenterStart).padding(start = 4.dp), close)
    Text(stringResource(R.string.search), Modifier.padding(horizontal = 56.dp).semantics { heading() }, Ink.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun IconButton(@DrawableRes sign: Int, words: String, modifier: Modifier = Modifier, press: () -> Unit) =
    Box(modifier.size(48.dp).clickable(role = Role.Button, onClick = press).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
        Icon(painterResource(sign), null, Modifier.size(20.dp), Ink.text)
    }

// The field, the two sides, and what is to be known about the lines.

@Composable
private fun Head(room: SearchRoom, /** The field alone. */ isShort: Boolean) = Column(Modifier.fillMaxWidth().padding(12.dp, if (isShort) 8.dp else 0.dp, 12.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
    val goes = goWithTheList(room)
    Field(room)
    if (room.hasTerminal && !isShort) Sides(room)
    // What was found stands under it, and how much it is can wait. When nothing was found the list says it.
    if (isShort) Unit
    else if (room.opened != null) {
        Row(Modifier.testTag("back").clickable(role = Role.Button) { room.open(null) }.heightIn(48.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_back), null, Modifier.size(16.dp), Ink.cursor)
            Text(stringResource(R.string.all_places), color = Ink.cursor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    } else if (!goes) {
        for (note in notes(room)) About(note)
    }
}

@Composable
private fun About(note: String, modifier: Modifier = Modifier) = Text(note, modifier.testTag("note"), Ink.text.copy(alpha = 0.8f), fontSize = 13.sp, lineHeight = 18.sp)

/** Whether [notes] stand among the places that were found: over the keyboard of a small phone large letters would leave no room for these. */
@Composable
private fun goWithTheList(room: SearchRoom): Boolean {
    val isLarge = hasLargeLetters()
    return isLarge && room.opened == null && room.query.isNotBlank() && room.phase(room.side) is Phase.There
}

@Composable
private fun notes(room: SearchRoom): List<String> {
    val old = room.lines(room.side)
    val count = room.count(room.side)
    return listOfNotNull(
        if (old != null && room.query.isNotBlank()) pluralStringResource(R.plurals.lines_found, count, count) else null,
        when {
            room.side == Side.TALK && room.goesOn -> stringResource(R.string.reading_earlier_messages)
            old?.isScreenOnly == true -> stringResource(R.string.this_program_keeps_its_older_lines)
            old?.hasMore == true -> stringResource(R.string.only_the_newest_part_is_searched)
            else -> null
        },
        if (old?.hasCutMessages == true) stringResource(R.string.some_long_messages_are_searched_only) else null,
    )
}

@Composable
private fun Field(room: SearchRoom) {
    val focus = LocalFocusManager.current
    val typing = remember { FocusRequester() }
    LaunchedEffect(room) { if (room.opened == null) typing.requestFocus() }
    val name = stringResource(R.string.search)
    Row(Modifier.fillMaxWidth().background(Ink.key, RoundedCornerShape(12.dp)).heightIn(48.dp).padding(start = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), Ink.text.copy(alpha = 0.7f))
        BasicTextField(
            room.query, room::type, Modifier.testTag("field").weight(1f).focusRequester(typing).semantics { contentDescription = name },
            textStyle = TextStyle(Ink.text, 17.sp), singleLine = true, cursorBrush = SolidColor(Ink.cursor),
            // What is looked for is a word of a program as often as one of a language.
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        ) { letters ->
            Box(Modifier.heightIn(48.dp), contentAlignment = Alignment.CenterStart) {
                if (room.query.isEmpty()) Text(name, color = Ink.text.copy(alpha = 0.6f), fontSize = 17.sp)
                letters()
            }
        }
        if (room.query.isNotEmpty()) IconButton(R.drawable.ic_clear, stringResource(R.string.clear_the_search)) { room.type("") }
    }
}

@Composable
private fun Sides(room: SearchRoom) = Row(Modifier.fillMaxWidth().selectableGroup().background(Ink.key, RoundedCornerShape(12.dp)).padding(3.dp)) {
    for (side in Side.entries) {
        val isShown = room.side == side
        val word = stringResource(if (side == Side.TALK) R.string.talk else R.string.terminal)
        Box(
            Modifier.testTag(side.name).weight(1f).clip(RoundedCornerShape(9.dp)).background(if (isShown) Ink.paper else Ink.key)
                .selectable(isShown, role = Role.Tab) { room.show(side) }.heightIn(48.dp).padding(8.dp, 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (room.query.isBlank() || room.lines(side) == null) word else "$word · ${room.count(side)}",
                color = if (isShown) Ink.cursor else Ink.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }
}

// The lines.

@Composable
private fun Content(room: SearchRoom, pages: PageKeys, again: () -> Unit) {
    // Whoever comes back from a place finds the list where it was. Other letters begin at the top.
    val list = remember(room, room.query, room.side) { LazyListState() }
    when (val phase = room.phase(room.side)) {
        Phase.Reading -> Note(R.string.reading_the_talk_and_the_terminal) { CircularProgressIndicator(Modifier.size(24.dp).clearAndSetSemantics {}, Ink.cursor, 2.dp) }
        is Phase.There -> if (room.opened != null || room.query.isBlank()) Whole(room, phase.old, pages) else Results(room, phase.old, list, pages)
        Phase.None -> Note(R.string.there_is_no_record_of_this)
        Phase.Ended -> Note(R.string.this_agent_has_ended)
        Phase.Broken -> Note(R.string.computer_does_not_answer) {
            Box(Modifier.testTag("again").clickable(role = Role.Button, onClick = again).heightIn(48.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.try_again), color = Ink.cursor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** In large letters it may need more than the room above the keyboard. */
@Composable
private fun Note(words: Int, more: @Composable () -> Unit = {}) =
    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text(stringResource(words), Modifier.testTag("said"), Ink.text, fontSize = 16.sp, textAlign = TextAlign.Center)
        more()
    }

@Composable
private fun Results(room: SearchRoom, old: OldLines, list: LazyListState, pages: PageKeys) {
    pages.Turns(list)
    HidesTheKeyboard(list)
    // Over the keyboard of a phone on its side there is room for hardly more than one line. It is the one that was found; what stands around it comes when the keyboard goes.
    val isShort = isShortOfRoom()
    val focus = LocalFocusManager.current
    val hint = stringResource(R.string.touch_show_this_place)
    // The lines can be newer than the places for a moment.
    val places = room.places(room.side).filter { it.around.last <= old.lines.lastIndex }
    // How many there are comes first, and that it still looks for more. What was not searched is behind the last of them.
    val goes = goWithTheList(room)
    val before = if (room.side == Side.TALK && room.goesOn) 2 else 1
    val about = if (isShort || !goes) emptyList() else notes(room)
    LazyColumn(Modifier.testTag("places").fillMaxSize(), list, PaddingValues(12.dp, if (isShort) 0.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // By their place and not by their words: a reader who stands on the number stays there when it grows.
        about.take(before).forEachIndexed { i, note -> item("before $i") { About(note, Modifier.widthIn(max = WIDEST).fillMaxWidth()) } }
        if (isShort && places.isEmpty()) item("notes") { Column(Modifier.widthIn(max = WIDEST).fillMaxWidth(), Arrangement.spacedBy(2.dp)) { for (note in notes(room)) About(note) } }
        // Counted from the end, a place keeps its name when earlier messages come before it.
        items(places.size, { old.lines.size - places[it].found.first() }) { index ->
            val place = places[index]
            Column(
                Modifier.testTag("place").widthIn(max = WIDEST).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Ink.bar)
                    .clickable(onClickLabel = hint, role = Role.Button) { focus.clearFocus(); room.open(place) }.heightIn(48.dp).padding(10.dp, if (isShort) 2.dp else 10.dp),
                Arrangement.spacedBy(2.dp),
            ) {
                for (line in if (isShort) place.found else place.around) Line(old.lines[line], room.query, line in place.found, isCut = isShort)
            }
        }
        for (note in about.drop(before)) item("note $note") { About(note, Modifier.widthIn(max = WIDEST).fillMaxWidth()) }
    }
}

@Composable
private fun Whole(room: SearchRoom, old: OldLines, pages: PageKeys) {
    val opened = room.opened
    // Another place begins there, and not where the last one was read. Counted from the end, as above.
    key(room.side, opened?.let { old.lines.size - it.found.first() }) {
        val list = remember { LazyListState(if (opened == null) maxOf(0, old.lines.lastIndex) else maxOf(0, opened.found.first() - ABOVE)) }
        pages.Turns(list)
        HidesTheKeyboard(list)
        SelectionContainer {
            LazyColumn(Modifier.testTag("whole").fillMaxSize(), list, PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                items(old.lines.size, { old.lines.size - it }) { index -> Line(old.lines[index], room.query, opened != null && index in opened.found, Modifier.widthIn(max = WIDEST), saysIt = true) }
            }
        }
    }
}

/** So many lines stand over a place that was opened. */
private const val ABOVE = 5

/** Under a finger. For whoever goes by keys the list moves with every step beyond the glass, and they stay where they stand. */
@Composable
internal fun HidesTheKeyboard(list: LazyListState) {
    val focus = LocalFocusManager.current
    val hands = LocalInputModeManager.current
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress && hands.inputMode == InputMode.Touch) focus.clearFocus() }
}

@Composable
private fun Line(text: String, query: String, isFound: Boolean, modifier: Modifier = Modifier, /** It begins shortly before what was found. */ isCut: Boolean = false, /** Among other lines the colour alone would say that this is the one. */ saysIt: Boolean = false) {
    val found = stringResource(R.string.line_found)
    val words = remember(text, query, isFound, isCut) {
        val shown = if (isCut) OldLines.near(query, text) else text
        buildAnnotatedString {
            append(shown.ifEmpty { " " })
            if (isFound) for (range in OldLines.ranges(query, shown)) addStyle(SpanStyle(Ink.paper, background = Ink.cursor), range.first, range.last + 1)
        }
    }
    Text(words, modifier.testTag(if (isFound) "found" else "line").then(if (saysIt && isFound) Modifier.semantics { stateDescription = found } else Modifier).fillMaxWidth(), if (isFound) Ink.text else Ink.text.copy(alpha = 0.75f), fontSize = 13.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace)
}
