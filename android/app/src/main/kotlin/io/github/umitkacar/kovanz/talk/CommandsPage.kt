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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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

private val WIDEST = 720.dp

/**
 * What the person can write to her with a "/" in front, so that nobody has to know it by heart (CommandsPage of the iPhone app).
 * [choose] writes it into the field of the talk and sends nothing.
 */
@Composable
internal fun CommandsPage(all: List<HerCommand>, choose: (HerCommand) -> Unit, close: () -> Unit) {
    val colors = LocalPalette.current
    val activity = LocalActivity.current
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(all, query) { HerCommands.groups(HerCommands.search(query, all)) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) close() }
    BackHandler(onBack = close)
    Column(Modifier.testTag("commands-page").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.widthIn(max = WIDEST).fillMaxWidth().heightIn(56.dp), Alignment.Center) {
            Press(R.drawable.ic_back, R.string.back, Modifier.align(Alignment.CenterStart).padding(start = 4.dp), close)
            Text(stringResource(R.string.her_commands), Modifier.padding(horizontal = 56.dp).semantics { heading() }, colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
        Search(query) { query = it }
        // Other letters begin at the top.
        val list = remember(query) { LazyListState() }
        val focus = LocalFocusManager.current
        LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) focus.clearFocus() }
        LazyColumn(Modifier.testTag("commands-list").weight(1f).widthIn(max = WIDEST).fillMaxWidth(), list, PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((origin, commands) in groups) {
                item(origin.name) { Head(origin) }
                items(commands, { "/" + it.name }) { one ->
                    Box(Modifier.testTag("command").fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.cellFill).clickable(role = Role.Button) { choose(one) }.heightIn(48.dp).padding(14.dp, 10.dp), Alignment.CenterStart) { CommandWords(one) }
                }
            }
            item("foot") {
                if (groups.isEmpty()) Text(stringResource(R.string.nothing_found), Modifier.testTag("nothing").fillMaxWidth().padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }, colors.textSecondary, fontSize = 17.sp, textAlign = TextAlign.Center)
                else Note(R.string.a_tap_puts_it_into_the_field)
            }
        }
    }
}

/** Whose they are. What a command of the project may do is said before the first one can be tapped. */
@Composable
private fun Head(origin: Origin) = Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(4.dp)) {
    val words = when (origin) {
        Origin.PROJECT -> R.string.from_this_project
        Origin.OWNER -> R.string.commands_of_yours
        Origin.OTHER -> R.string.from_plugins
    }
    Text(stringResource(words), Modifier.testTag("whose").padding(horizontal = 4.dp).semantics { heading() }, LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    if (origin == Origin.PROJECT) Note(R.string.these_come_with_the_project)
}

@Composable
private fun Note(@StringRes words: Int) = Text(stringResource(words), Modifier.testTag("note").padding(horizontal = 4.dp), LocalPalette.current.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun Press(@DrawableRes sign: Int, @StringRes name: Int, modifier: Modifier = Modifier, press: () -> Unit) {
    val words = stringResource(name)
    Box(modifier.size(48.dp).clickable(role = Role.Button, onClick = press).semantics { contentDescription = words }, Alignment.Center) { Icon(painterResource(sign), null, Modifier.size(20.dp), LocalPalette.current.textPrimary) }
}

@Composable
private fun Search(query: String, type: (String) -> Unit) {
    val colors = LocalPalette.current
    val focus = LocalFocusManager.current
    val name = stringResource(R.string.find_a_command)
    Row(Modifier.padding(16.dp, 4.dp).widthIn(max = WIDEST).fillMaxWidth().background(colors.cellFill, RoundedCornerShape(12.dp)).heightIn(48.dp).padding(start = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), colors.textSecondary)
        BasicTextField(
            query, type, Modifier.testTag("find").weight(1f).semantics { contentDescription = name },
            textStyle = TextStyle(colors.textPrimary, 17.sp), singleLine = true, cursorBrush = SolidColor(colors.accent),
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
    // On the page a name is whole: two that differ only in their ends are two commands.
    Text(name, color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = if (isShort) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
    if (isShort && one.origin == Origin.PROJECT) Text(stringResource(R.string.from_this_project), color = colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    if (one.about.isNotEmpty()) Text(one.about, color = colors.textSecondary, fontSize = 14.sp, maxLines = if (isShort) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
}

/** Above the field while the name is being written. They take half of the room at most: the field below them always stands on the glass. */
@Composable
internal fun CommandHints(hints: List<HerCommand>, choose: (HerCommand) -> Unit) = LettersUpTo(BESIDE_THE_PAGE) {
    Column(Modifier.testTag("hints").layout { measurable, room ->
        val words = measurable.measure(if (room.hasBoundedHeight) room.copy(minHeight = 0, maxHeight = room.maxHeight / 2) else room)
        layout(words.width, words.height) { words.place(0, 0) }
    }.fillMaxWidth().background(LocalPalette.current.background).verticalScroll(rememberScrollState())) {
        for ((place, one) in hints.withIndex()) {
            if (place > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = LocalPalette.current.cellStroke.copy(alpha = 0.5f))
            Box(Modifier.testTag("hint").fillMaxWidth().clickable(role = Role.Button) { choose(one) }.heightIn(48.dp).padding(18.dp, 6.dp), Alignment.CenterStart) { CommandWords(one, isShort = true) }
        }
    }
}
