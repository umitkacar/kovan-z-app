package io.github.umitkacar.kovanz.hive

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.search.HidesTheKeyboard
import io.github.umitkacar.kovanz.several.WayToSeveral
import io.github.umitkacar.kovanz.several.forSeveral
import kotlinx.coroutines.delay

/** The way to the search, in the bar over the hive. Its name is not that of the search in a talk: on a wide glass both can be there. */
@Composable
internal fun Searches(ear: EarsPlace, open: () -> Unit) = Press(R.drawable.ic_search, R.string.find_an_agent, Modifier.testTag("finds").leadsTheEar(ear), open)

/** The way to a message to several where the hive is too small for a search. It stands in the same place and is as large. */
@Composable
internal fun WritesToSeveral(open: () -> Unit) = Press(R.drawable.ic_several, R.string.write_to_several, Modifier.testTag("writes-to-several"), open)

@Composable
private fun Press(@DrawableRes sign: Int, @StringRes name: Int, modifier: Modifier = Modifier, press: () -> Unit) {
    val words = stringResource(name)
    Box(modifier.size(48.dp).clickable(role = Role.Button, onClick = press).semantics { contentDescription = words }, Alignment.Center) { Icon(painterResource(sign), null, Modifier.size(20.dp), LocalPalette.current.textPrimary) }
}

/** Who was found, as rows under the names of their sessions: a comb with holes says nothing. [isShort]: there is room for a row and for no name above it. */
@Composable
internal fun FoundInTheHive(search: HiveSearch, found: HiveSearch.Found, reading: HiveReading, isShort: Boolean, modifier: Modifier, beside: Pair<String, String>?, /** One message to several of them. Null: not now. */ several: ((List<Pair<Session, List<Pane>>>) -> Unit)? = null, open: (Session, Pane, String) -> Unit) {
    val colors = LocalPalette.current
    val question = search.question
    val marks = question.wanted.takeUnless { it.isEmpty }
    val focus = LocalFocusManager.current
    // On a wide glass the field is still there beside her page, and what is typed next is meant for her.
    val way = rememberWay(reading) { session, pane, name -> focus.clearFocus(); open(session, pane, name) }
    // Another question begins at the top. Its number and not its words: Android keeps the place of a list outside the app.
    key(question.turn) {
        val list = rememberReadersPlace()
        HidesTheKeyboard(list)
        // Whoever hears the page comes to the field first, though it stands below them, then to the states, to these rows, and to the way out.
        LazyColumn(modifier.testTag("hits").fillMaxSize().background(colors.background).semantics { isTraversalGroup = true; traversalIndex = 2f }, list, PaddingValues(16.dp, if (isShort) 0.dp else 16.dp)) {
            if (reading.isOld) item { OldReading(reading) }
            if (reading.link == HiveReading.Link.LIVE && reading.sessions.isEmpty()) item { NoSessions() }
            else if (found.count == 0 && !question.isEmpty) item("nobody") { Nobody(question) { search.choose(null) } }
            // An old reading does not know who is there.
            val some = found.takeIf { several != null && !isShort && reading.link == HiveReading.Link.LIVE }?.forSeveral()
            if (several != null && some != null) item("several") { WayToSeveral(!question.isEmpty, some) { focus.clearFocus(); several(some) } }
            for (section in found.sections) {
                val session = section.session
                if (!isShort) item("head\n${section.place}") {
                    val name = cleanLine(session.heading)
                    Marked(name, marks?.anywhere(name), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, colors.textSecondary, 15.sp, FontWeight.SemiBold)
                }
                rows(section.agents, { it.id == beside.of(session) }, key = { "pane\n${section.place}\n${it.id}" }) { pane ->
                    val name = section.labels.getValue(pane.id)
                    FoundRow(pane, name, marks, reading.isUnseen(pane), pane.id == beside.of(session), way.leads(session.id, pane, name))
                }
                rows(section.shells, { it.id == beside.of(session) }, key = { "shell\n${section.place}\n${it.id}" }) { pane ->
                    val name = section.labels.getValue(pane.id)
                    ShellRow(name, pane.id == beside.of(session), marks, way.leads(session.id, pane, name))
                }
            }
            if (!found.isWhole) item("rest") { Text(stringResource(R.string.not_every_session_was_read), Modifier.testTag("not-whole").padding(16.dp, 12.dp), colors.honey, fontSize = 15.sp) }
        }
    }
}

/** Her folder stands there only when it is why she was found. */
@Composable
private fun FoundRow(pane: Pane, name: String, marks: Wanted?, isUnseen: Boolean, isOpen: Boolean, open: () -> Unit) {
    val folder = cleanLine(pane.reach?.folder).takeIf { marks?.fromTheStart(it, '/')?.isNotEmpty() == true }.orEmpty()
    AgentRow(pane.look, pane.worker, name, stringResource(Doing.of(pane).word), cleanLine(pane.task), isUnseen, note = folder, isOpen = isOpen, marks = marks, open = open)
}

/** For what nobody was found. The chosen state is said with it: else a person looks for the fault in the word. */
@Composable
private fun nobody(question: HiveSearch.Question): String {
    val query = cleanLine(question.query.trim())
    val doing = question.doing?.let { stringResource(it.word) }
    return if (doing == null) stringResource(R.string.nobody_here_fits, query) else if (question.wanted.isEmpty) stringResource(R.string.nobody_here_fits, doing) else stringResource(R.string.nobody_among_them_fits, doing, query)
}

@Composable
private fun Nobody(question: HiveSearch.Question, all: () -> Unit) = Column(Modifier.testTag("nobody").padding(16.dp, 24.dp), Arrangement.spacedBy(8.dp)) {
    val colors = LocalPalette.current
    Text(nobody(question), Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 17.sp)
    if (question.doing != null) Box(Modifier.testTag("among-all").clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = all).heightIn(48.dp), Alignment.CenterStart) {
        Text(stringResource(R.string.look_among_all), color = colors.honey, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * The field and the states, in the place of the bar at the bottom: one picks a row here, and the thumb is there. The search in a talk
 * is a page that is read from its head, so its field stands on top. [isShort]: the keyboard leaves room for the field alone.
 */
@Composable
internal fun LooksFor(search: HiveSearch, found: HiveSearch.Found, isShort: Boolean, modifier: Modifier, close: () -> Unit) {
    val colors = LocalPalette.current
    Column(Modifier.testTag("looks-for").fillMaxWidth().background(colors.cellFill).then(modifier), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!isShort) LettersUpTo(BESIDE_THE_PAGE) { States(search, found) }
        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Press(R.drawable.ic_back, R.string.close_the_search, Modifier.testTag("closes").semantics { traversalIndex = 3f }, close)
            Field(search, Modifier.weight(1f))
            HowMany(search.question, found.count, found.isWhole)
            // Without the line of the states nobody would see that one is chosen.
            val chosen = search.question.doing?.takeIf { isShort }
            if (chosen != null) LettersUpTo(BESIDE_THE_PAGE) { Chosen(chosen) { search.choose(null) } }
            // A narrow glass has no room for both, and the field needs it more.
            else if (search.question.query.isNotEmpty()) Press(R.drawable.ic_clear, R.string.clear_the_search) { search.type("") }
        }
    }
}

@Composable
private fun Field(search: HiveSearch, modifier: Modifier) {
    val colors = LocalPalette.current
    val focus = LocalFocusManager.current
    val typing = remember { FocusRequester() }
    LaunchedEffect(search) { if (search.bringsTheKeyboard) { search.bringsTheKeyboard = false; typing.requestFocus() } }
    val name = stringResource(R.string.find_an_agent)
    BasicTextField(
        search.question.query, search::type, modifier.testTag("wanted").focusRequester(typing).semantics { contentDescription = name },
        textStyle = TextStyle(colors.textPrimary, 17.sp), singleLine = true, cursorBrush = SolidColor(colors.honey),
        // The name of a project is no word of a language.
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    ) { letters ->
        Box(Modifier.heightIn(48.dp), Alignment.CenterStart) {
            if (search.question.query.isEmpty()) Text(name, color = colors.textSecondary, fontSize = 17.sp)
            letters()
        }
    }
}

/** The number of the rows. It is said once, when the letters have come to rest, and not with each reading. Whoever goes there later hears the number of now. */
@Composable
private fun HowMany(question: HiveSearch.Question, count: Int, isWhole: Boolean) {
    val number = if (count == 0) nobody(question) else pluralStringResource(R.plurals.found_here, count, count)
    // The eye reads it below the rows. Without it the ear would take the number for certain.
    val now by rememberUpdatedState(if (isWhole) number else "$number\n${stringResource(R.string.not_every_session_was_read)}")
    var isAtRest by remember { mutableStateOf(false) }
    /** What is being said by itself at this moment. */
    var news by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(question) {
        isAtRest = false
        news = null
        if (question.isEmpty) return@LaunchedEffect
        delay(AT_REST_MS)
        news = now
        isAtRest = true
        delay(SAID_MS)
        news = null
    }
    val said = if (isAtRest) news ?: now else ""
    Box(Modifier.testTag("how-many").clearAndSetSemantics { if (news != null) liveRegion = LiveRegionMode.Polite; contentDescription = said }.padding(horizontal = 8.dp), Alignment.Center) {
        if (!question.isEmpty) Text(count.toString(), color = LocalPalette.current.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

private const val AT_REST_MS = 500L
/** Android tells a screen reader of it well within this time. */
private const val SAID_MS = 2_000L

/** One of them is chosen at any time. Who waits is always among them, for the bar with that number is covered. */
@Composable
private fun States(search: HiveSearch, found: HiveSearch.Found) {
    val focus = LocalFocusManager.current
    val chosen = search.question.doing
    fun choose(doing: Doing?) { focus.clearFocus(); search.choose(doing) }
    Row(Modifier.testTag("states").semantics { isTraversalGroup = true; traversalIndex = 1f }.widthIn(max = 560.dp).fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = 8.dp)) {
        State(stringResource(R.string.all_of_them), chosen == null) { choose(null) }
        for (doing in Doing.entries) {
            val number = found.numbers[doing] ?: 0
            if (number == 0 && doing != Doing.NEEDS_YOU && doing != chosen) continue
            State(if (number == 0) stringResource(doing.word) else "${stringResource(doing.word)} · $number", chosen == doing) { choose(doing) }
        }
    }
}

@Composable
private fun State(words: String, isChosen: Boolean, choose: () -> Unit) {
    val colors = LocalPalette.current
    val place = remember { BringIntoViewRequester() }
    // The line comes back at its beginning when the keyboard has closed. Its places are known after the frame that draws them.
    LaunchedEffect(isChosen) { if (isChosen) { withFrameNanos {}; place.bringIntoView() } }
    Box(Modifier.testTag("state").bringIntoViewRequester(place).selectable(isChosen, role = Role.RadioButton, onClick = choose).heightIn(48.dp).padding(horizontal = 4.dp), Alignment.Center) {
        Text(words, Modifier.clip(RoundedCornerShape(10.dp)).background(if (isChosen) colors.honey else colors.background).padding(12.dp, 6.dp), if (isChosen) colors.background else colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun Chosen(doing: Doing, all: () -> Unit) {
    val colors = LocalPalette.current
    Row(Modifier.testTag("chosen").clickable(onClickLabel = stringResource(R.string.touch_look_among_all), role = Role.Button, onClick = all).heightIn(48.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Text(stringResource(doing.word), color = colors.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Icon(painterResource(R.drawable.ic_clear), null, Modifier.size(12.dp), colors.honey)
    }
}
