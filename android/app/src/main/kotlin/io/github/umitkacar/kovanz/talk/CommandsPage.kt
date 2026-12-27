package io.github.umitkacar.kovanz.talk

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.HerCommand.Origin
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.search.HidesTheKeyboard
import kotlinx.coroutines.delay

private val WIDEST = 720.dp
private const val SAID_MS = 6_000L

/** What the list holds, by its name. */
@StringRes
internal fun nameOfTheList(hasCommands: Boolean, hasSentences: Boolean) = if (!hasCommands) R.string.your_sentences else if (hasSentences) R.string.sentences_and_commands else R.string.her_commands

/**
 * What the person can write to her with a "/" in front, so that nobody has to know it by heart (CommandsPage of the iPhone app).
 * [choose] writes it into the field of the talk and sends nothing. Only Android: above them stand the [sentences] that the person
 * keeps, and what stands [written] in the field can come to them. Null: a page without them.
 */
@Composable
internal fun CommandsPage(all: List<HerCommand>, choose: (HerCommand) -> Unit, sentences: OwnSentences? = null, written: () -> String = { "" }, chooseSentence: (String) -> Unit = {}, close: () -> Unit) {
    val colors = LocalPalette.current
    val activity = LocalActivity.current
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(all, query) { HerCommands.groups(HerCommands.search(query, all)) }
    val kept = sentences?.all.orEmpty()
    val found = remember(kept, query) { OwnSentences.search(query, kept) }
    val showsSentences = sentences != null && (query.isBlank() || found.isNotEmpty())
    val name = stringResource(nameOfTheList(all.isNotEmpty() || sentences == null, kept.isNotEmpty()))
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) close() }
    BackHandler(onBack = close)
    Column(Modifier.testTag("commands-page").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!isShortOfRoom()) Box(Modifier.widthIn(max = WIDEST).fillMaxWidth().heightIn(56.dp), Alignment.Center) {
            Press(R.drawable.ic_back, R.string.back, Modifier.align(Alignment.CenterStart).padding(start = 4.dp), close)
            Text(name, Modifier.padding(horizontal = 56.dp).semantics { heading() }, colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
        Search(query, if (sentences == null) R.string.find_a_command else R.string.search) { query = it }
        if (sentences != null) SentenceNote(sentences)
        // Other letters begin at the top.
        val list = remember(query) { LazyListState() }
        HidesTheKeyboard(list)
        LazyColumn(Modifier.testTag("commands-list").weight(1f).widthIn(max = WIDEST).fillMaxWidth(), list, PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (sentences != null && showsSentences) {
                item("sentences") { Head(R.string.your_sentences, if (kept.isEmpty()) R.string.stay_on_a_message_to_keep_it else null) }
                if (query.isBlank()) item("written") { KeepWritten(sentences, written()) }
                items(found, { "=$it" }) { one -> SentenceRow(one, { chooseSentence(one) }) { sentences.remove(one) } }
            }
            for ((origin, commands) in groups) {
                item(origin.name) { Head(origin) }
                items(commands, { "/" + it.name }) { one ->
                    Box(Modifier.testTag("command").fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.cellFill).clickable(role = Role.Button) { choose(one) }.heightIn(48.dp).padding(14.dp, 10.dp), Alignment.CenterStart) { CommandWords(one) }
                }
            }
            item("foot") {
                if (groups.isEmpty() && !showsSentences) Text(stringResource(R.string.nothing_found), Modifier.testTag("nothing").fillMaxWidth().padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }, colors.textSecondary, fontSize = 17.sp, textAlign = TextAlign.Center)
                else Note(R.string.a_tap_puts_it_into_the_field)
            }
        }
    }
}

/** Whose they are. What a command of the project may do is said before the first one can be tapped. */
@Composable
private fun Head(origin: Origin) {
    val words = when (origin) {
        Origin.PROJECT -> R.string.from_this_project
        Origin.OWNER -> R.string.commands_of_yours
        Origin.OTHER -> R.string.from_plugins
    }
    Head(words, if (origin == Origin.PROJECT) R.string.these_come_with_the_project else null)
}

@Composable
private fun Head(@StringRes words: Int, @StringRes note: Int?) = Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
    Text(stringResource(words), Modifier.testTag("whose").padding(horizontal = 4.dp).semantics { heading() }, LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    if (note != null) Note(note)
}

/** What stands in the field comes to the others, while it is not there yet. */
@Composable
private fun KeepWritten(sentences: OwnSentences, words: String) {
    val colors = LocalPalette.current
    if (OwnSentences.isTooLong(words)) Text(stringResource(R.string.only_so_many_letters, OwnSentences.LETTERS), Modifier.testTag("too-long").padding(horizontal = 4.dp), colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
    else if (sentences.wants(words)) Row(
        Modifier.testTag("keep-written").fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { sentences.keep(words) }.heightIn(48.dp).padding(14.dp, 10.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(18.dp), colors.honey)
        Text(stringResource(R.string.keep_what_stands_in_the_field), color = colors.honey, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** The whole sentence, and beside it the way to take it off. */
@Composable
private fun SentenceRow(one: String, choose: () -> Unit, remove: () -> Unit) {
    val colors = LocalPalette.current
    val removes = stringResource(R.string.remove_this, one)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.cellFill), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.testTag("sentence").weight(1f).clickable(role = Role.Button, onClick = choose).heightIn(48.dp).padding(14.dp, 10.dp), Alignment.CenterStart) { Text(one, color = colors.textPrimary, fontSize = 16.sp) }
        Box(Modifier.testTag("remove-sentence").size(48.dp).clickable(role = Role.Button, onClick = remove).semantics { contentDescription = removes }, Alignment.Center) { Icon(painterResource(R.drawable.ic_clear), null, Modifier.size(20.dp), colors.textSecondary) }
    }
}

/** What became of the last wish, for a moment, and never longer than the page on which it was made. */
@Composable
internal fun SentenceNote(sentences: OwnSentences) {
    val said = sentences.said ?: return
    LaunchedEffect(said) { delay(SAID_MS); sentences.said = null }
    DisposableEffect(said) { onDispose { if (sentences.said === said) sentences.said = null } }
    val words = when (said.what) {
        OwnSentences.Said.What.KEPT -> stringResource(R.string.kept_in_your_sentences)
        OwnSentences.Said.What.REMOVED -> stringResource(R.string.removed)
        OwnSentences.Said.What.FULL -> stringResource(R.string.so_many_sentences_are_kept, OwnSentences.MOST)
        OwnSentences.Said.What.NOT_SAVED -> stringResource(R.string.sentence_not_saved)
        OwnSentences.Said.What.NOT_REMOVED -> stringResource(R.string.not_removed)
    }
    key(said) { Text(words, Modifier.testTag("sentence-note").fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.honey, fontSize = 13.sp) }
}

@Composable
private fun Note(@StringRes words: Int) = Text(stringResource(words), Modifier.testTag("note").padding(horizontal = 4.dp), LocalPalette.current.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun Press(@DrawableRes sign: Int, @StringRes name: Int, modifier: Modifier = Modifier, press: () -> Unit) {
    val words = stringResource(name)
    Box(modifier.size(48.dp).clickable(role = Role.Button, onClick = press).semantics { contentDescription = words }, Alignment.Center) { Icon(painterResource(sign), null, Modifier.size(20.dp), LocalPalette.current.textPrimary) }
}

@Composable
private fun Search(query: String, @StringRes words: Int, type: (String) -> Unit) {
    val colors = LocalPalette.current
    val focus = LocalFocusManager.current
    val name = stringResource(words)
    Row(Modifier.padding(16.dp, 4.dp).widthIn(max = WIDEST).fillMaxWidth().background(colors.cellFill, RoundedCornerShape(12.dp)).heightIn(48.dp).padding(start = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), colors.textSecondary)
        BasicTextField(
            query, type, Modifier.testTag("find").weight(1f).semantics { contentDescription = name },
            textStyle = TextStyle(colors.textPrimary, 17.sp), singleLine = true, cursorBrush = SolidColor(colors.honey),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        ) { letters ->
            Box(Modifier.heightIn(48.dp), Alignment.CenterStart) {
                if (query.isEmpty()) Text(name, color = colors.textSecondary, fontSize = 17.sp)
                letters()
            }
        }
        if (query.isNotEmpty()) Press(R.drawable.ic_clear, R.string.clear_the_search) { type("") }
    }
}

/** The name as it is written, what may stand behind it, and what its author says about it (CommandRow of the iPhone app). [isShort]: above the field, where no group says whose it is. */
@Composable
private fun CommandWords(one: HerCommand, isShort: Boolean = false) = Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
    val colors = LocalPalette.current
    val name = buildAnnotatedString {
        append("/" + one.name)
        if (one.hint != null) withStyle(SpanStyle(colors.textSecondary)) { append(" " + one.hint) }
    }
    // A name is whole: two that differ only in their ends are two commands. Above the field what may stand behind it goes first.
    var lines by remember(name) { mutableIntStateOf(1) }
    Text(
        name, color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = if (isShort) lines else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && it.getLineEnd(it.lineCount - 1, visibleEnd = true) <= one.name.length) lines = it.lineCount + 1 },
    )
    if (isShort && one.origin == Origin.PROJECT) Text(stringResource(R.string.from_this_project), color = colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    if (one.about.isNotEmpty()) Text(one.about, color = colors.textSecondary, fontSize = 14.sp, maxLines = if (isShort) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
}

/** Above the field while the name is being written. They take half of the room at most, so that the talk stays in sight; where nothing of it is left anyway, all of it. */
@Composable
internal fun CommandHints(hints: List<HerCommand>, choose: (HerCommand) -> Unit) = LettersUpTo(BESIDE_THE_PAGE) {
    val part = if (isShortOfRoom()) 1 else 2
    Column(Modifier.testTag("hints").layout { measurable, room ->
        val words = measurable.measure(if (room.hasBoundedHeight) room.copy(minHeight = 0, maxHeight = room.maxHeight / part) else room)
        layout(words.width, words.height) { words.place(0, 0) }
    }.fillMaxWidth().background(LocalPalette.current.background).verticalScroll(rememberScrollState())) {
        // By its name: with each letter another one can stand in this place, and a high row would begin with one line again.
        for ((place, one) in hints.withIndex()) key(one.name) {
            if (place > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = LocalPalette.current.cellStroke.copy(alpha = 0.5f))
            Box(Modifier.testTag("hint").fillMaxWidth().clickable(role = Role.Button) { choose(one) }.heightIn(48.dp).padding(18.dp, 6.dp), Alignment.CenterStart) { CommandWords(one, isShort = true) }
        }
    }
}
