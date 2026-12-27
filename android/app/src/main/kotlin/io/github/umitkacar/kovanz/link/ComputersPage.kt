package io.github.umitkacar.kovanz.link

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OneLine
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.joy.Page
import io.github.umitkacar.kovanz.joy.Section
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.staysWholeAboveTheKeyboard
import io.github.umitkacar.kovanz.writesOnWhenTurned

/** The name of the open computer, where there are several. Null with one: then nobody has to be told. */
val LocalComputerName = compositionLocalOf<String?> { null }

/** Her page is too low for a row with that name: there the card of her question says it, and what stands beside her terminal. */
internal val LocalHasNoComputerLine = compositionLocalOf { false }

/** The name for a place that says it itself. Null where the row stands over it, and with one computer. */
@Composable @ReadOnlyComposable
internal fun computerWithoutALine(): String? = LocalComputerName.current?.takeIf { LocalHasNoComputerLine.current }

/** On a card: an answer goes to this computer, so its name is whole, and the ear begins there. */
@Composable
internal fun ComputerOnTheCard(name: String, head: EarsPlace?) =
    Text(stringResource(R.string.computer_named, name), Modifier.testTag("whose").leadsTheEar(head), LocalPalette.current.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

/** Whose agent this is, on her page and on every card. Nothing with one computer. */
@Composable
internal fun ComputerLine(modifier: Modifier = Modifier) {
    val name = LocalComputerName.current ?: return
    OneLine(stringResource(R.string.computer_named, name), modifier.testTag("whose"), LocalPalette.current.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
}

/** Where else a project is open, each with the name of that computer. Nowhere with one computer. */
val LocalSameProject = compositionLocalOf<(ProjectWord?) -> List<Pair<String, SameProject>>> { { emptyList() } }

/**
 * Another computer has the same project open. A fact and no lock. Nothing here says that nobody else works on it.
 * [onlyUrgent]: where there is little room, only what a person should act on.
 */
@Composable
internal fun SameProjectLines(project: ProjectWord?, modifier: Modifier = Modifier, onlyUrgent: Boolean = false) {
    val found = LocalSameProject.current(project).filter { (_, one) -> one.areBothOpen || !onlyUrgent }
    if (found.isEmpty()) return
    val colors = LocalPalette.current
    // Many of them, or large letters, never take the page away.
    Column(modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
        for ((name, one) in found) Row(Modifier.testTag("elsewhere").semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val color = if (one.areBothOpen) colors.honey else colors.textSecondary
            Icon(painterResource(if (one.areBothOpen) R.drawable.ic_failed else R.drawable.ic_branch), null, Modifier.size(16.dp), color)
            Text(sentence(one, name), color = color, fontSize = 13.sp)
        }
    }
}

@Composable
private fun sentence(one: SameProject, name: String) = when {
    one.areBothOpen -> stringResource(R.string.same_project_both_open, name)
    one.isSameBranch -> stringResource(R.string.same_project_same_branch, name)
    one.branch != null -> stringResource(R.string.same_project_on_branch, name, one.branch)
    else -> stringResource(R.string.same_project, name)
}

/** The name over the hive, and the way to another one. [somebodyWaits]: a dot without words; who and what stands only in that hive. */
@Composable
internal fun ComputerTitle(name: String, somebodyWaits: Boolean, change: () -> Unit) {
    val colors = LocalPalette.current
    val named = stringResource(R.string.computer_named, name)
    val waits = stringResource(R.string.agent_waits_elsewhere)
    val leads = stringResource(R.string.touch_show_your_computers)
    Row(
        Modifier.testTag("computer").clickable(onClick = change).clearAndSetSemantics {
            contentDescription = named; heading(); role = Role.Button; if (somebodyWaits) stateDescription = waits; onClick(leads) { change(); true }
        }.heightIn(48.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        OneLine(name, Modifier.weight(1f, fill = false), colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Icon(painterResource(R.drawable.ic_down), null, Modifier.size(14.dp), colors.textSecondary)
        if (somebodyWaits) Box(Modifier.testTag("waits").size(10.dp).background(colors.coral, CircleShape))
    }
}

/** All computers of this phone (ComputersPage of the iPhone app). One is open; a tap opens another, and with it another hive. [glances]: what is known of each now. */
@Composable
internal fun ComputersPage(
    all: List<PairedComputer>, names: Map<String, String>, open: String?, glances: Map<String, Glance>, look: suspend () -> Unit,
    goTo: (String) -> Unit, rename: (String, String) -> Unit, unpair: (PairedComputer) -> Unit, pairAnother: () -> Unit, close: () -> Unit,
    /** To which the open one can bring this phone without a code. */ further: List<String> = emptyList(), lookFurther: suspend () -> Unit = {}, introduce: (String) -> Unit = {},
) = Page(R.string.computers, close, { look(); lookFurther() }) {
    val colors = LocalPalette.current
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var leaving by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { look() }
    LaunchedEffect(open) { lookFurther() }
    fun title(one: PairedComputer) = names[one.id] ?: shownName(one.name, one.addresses.first())
    Section(null, null) {
        for (one in all) if (one.id == renaming) Naming(title(one), shownName(one.name, one.addresses.first()), { renaming = null }) { rename(one.id, it); renaming = null }
        else OneComputer(title(one), one, one.id == open, glances[one.id], { goTo(one.id) }, { renaming = one.id }) { leaving = one.id }
    }
    val hasRoom = all.size < Computers.MOST
    Section(null, if (hasRoom) null else R.string.eight_are_the_most) {
        Row(Modifier.testTag("another").fillMaxWidth().clickable(hasRoom, role = Role.Button, onClick = pairAnother).heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val tone = if (hasRoom) colors.honey else colors.textSecondary
            Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(20.dp), tone)
            Text(stringResource(R.string.pair_another_computer), color = tone, fontSize = 17.sp)
        }
    }
    val here = all.firstOrNull { it.id == open }
    if (hasRoom && further.isNotEmpty() && here != null) {
        Text(stringResource(R.string.known_to, title(here)), Modifier.padding(start = 16.dp, top = 24.dp).semantics { heading() }, colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Section(null, R.string.without_a_code) {
            for (one in further) Row(Modifier.testTag("further").fillMaxWidth().clickable(role = Role.Button) { introduce(one) }.heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(20.dp), colors.honey)
                Text(TalkText.seen(one), color = colors.honey, fontSize = 17.sp)
            }
        }
    }
    all.firstOrNull { it.id == leaving }?.let { one -> Leaving(title(one), all.size > 1, { leaving = null }) { leaving = null; unpair(one) } }
}

@Composable
private fun OneComputer(title: String, one: PairedComputer, isOpen: Boolean, glance: Glance?, open: () -> Unit, rename: () -> Unit, unpair: () -> Unit) {
    val row = Modifier.testTag("one").clickable(role = Role.Button, onClick = open).semantics(mergeDescendants = true) { selected = isOpen }
    // Between the two signs the largest letters break a name in the middle on a small phone.
    if (hasLargeLetters()) Column(row.fillMaxWidth().padding(start = 16.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { OpenSign(isOpen); More(title, rename, unpair) }
        AboutComputer(title, one, glance, Modifier.padding(end = 16.dp))
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(row.weight(1f).heightIn(64.dp).padding(start = 16.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            OpenSign(isOpen)
            AboutComputer(title, one, glance, Modifier.weight(1f))
        }
        More(title, rename, unpair)
    }
}

@Composable
private fun OpenSign(isOpen: Boolean) = Box(Modifier.size(20.dp)) { if (isOpen) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), LocalPalette.current.honey) }

@Composable
private fun AboutComputer(title: String, one: PairedComputer, glance: Glance?, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(2.dp)) {
    val colors = LocalPalette.current
    Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    // Nothing while nobody knows.
    when (glance) {
        is Glance.Answers -> if (glance.waiting > 0) Text(pluralStringResource(R.plurals.agents_wait, glance.waiting, glance.waiting), color = colors.coral, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            else Text(stringResource(R.string.it_answers) + if (glance.isWhole) " · " + stringResource(R.string.nobody_waits) else "", color = colors.textSecondary, fontSize = 15.sp)
        Glance.Silent -> Text(stringResource(R.string.it_does_not_answer), color = colors.textSecondary, fontSize = 15.sp)
        Glance.Unclear, null -> Unit
    }
    // Two of the same name have it in the name already.
    val address = one.addresses.first().toString()
    if (address !in title) Text(address, color = colors.textSecondary, fontSize = 13.sp)
}

@Composable
private fun More(title: String, rename: () -> Unit, unpair: () -> Unit) = Box {
    val colors = LocalPalette.current
    var isMore by remember { mutableStateOf(false) }
    val words = title + " · " + stringResource(R.string.more)
    Box(Modifier.testTag("more").size(48.dp).clickable(role = Role.Button) { isMore = true }.semantics { contentDescription = words }, Alignment.Center) {
        Icon(painterResource(R.drawable.ic_more), null, Modifier.size(20.dp), colors.textPrimary)
    }
    DropdownMenu(isMore, { isMore = false }, containerColor = colors.cellLight) {
        DropdownMenuItem({ Text(stringResource(R.string.name_on_this_phone), color = colors.textPrimary, fontSize = 17.sp) }, { isMore = false; rename() }, Modifier.semantics { role = Role.Button })
        DropdownMenuItem({ Text(stringResource(R.string.unpair), color = colors.danger, fontSize = 17.sp) }, { isMore = false; unpair() }, Modifier.semantics { role = Role.Button })
    }
}

/** In the place of its row. An empty name takes the own one back. */
@Composable
private fun Naming(now: String, /** What the computer calls itself. */ own: String, close: () -> Unit, name: (String) -> Unit) = Column(Modifier.testTag("naming").fillMaxWidth().padding(16.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
    val colors = LocalPalette.current
    val text = rememberTextFieldState(now)
    val words = stringResource(R.string.name_on_this_phone)
    val focus = remember { FocusRequester() }
    val isInFront = LocalWindowInfo.current.isWindowFocused
    var hasBegun by rememberSaveable { mutableStateOf(false) }
    // The menu that leads here has a window of its own, and the keyboard comes to none before that is gone.
    LaunchedEffect(isInFront) { if (isInFront && !hasBegun) { hasBegun = true; focus.requestFocus() } }
    BackHandler(onBack = close)
    Text(words, Modifier.clearAndSetSemantics {}, colors.textSecondary, fontSize = 15.sp)
    BasicTextField(
        text, Modifier.testTag("name").fillMaxWidth().writesOnWhenTurned(text, focus).staysWholeAboveTheKeyboard().background(colors.cellFill, RoundedCornerShape(12.dp)).heightIn(48.dp).padding(12.dp).semantics { contentDescription = words },
        textStyle = TextStyle(colors.textPrimary, 17.sp), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(colors.honey),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), onKeyboardAction = { name(text.text.toString()) },
        decorator = { letters ->
            Box {
                if (text.text.isEmpty()) OneLine(own, color = colors.textSecondary, fontSize = 17.sp)
                letters()
            }
        },
    )
    Row(Modifier.align(Alignment.End)) {
        TextButton(close) { Text(stringResource(R.string.cancel), color = colors.textSecondary) }
        TextButton({ name(text.text.toString()) }) { Text(stringResource(R.string.ok), color = colors.honey) }
    }
}

/** Which one, what goes and what stays. */
@Composable
internal fun Leaving(name: String, hasOthers: Boolean, close: () -> Unit, unpair: () -> Unit) {
    val colors = LocalPalette.current
    WhenLeft(close)
    AskingWindow(
        onDismissRequest = close, title = { Text(stringResource(R.string.unpair_from, name), fontSize = 20.sp) },
        text = {
            QuestionText {
                Text(stringResource(if (hasOthers) R.string.others_stay_paired else R.string.unsent_messages_go_too), fontSize = 15.sp)
                Text(stringResource(R.string.may_still_reach_them), fontSize = 15.sp)
                Text(withCode(stringResource(R.string.revoke_stops_them)), fontSize = 15.sp)
                Text(withCode(stringResource(R.string.cut_off_there_too)), fontSize = 13.sp)
            }
        },
        yes = { LateYes(unpair, name) { Text(stringResource(R.string.unpair), color = colors.danger) } }, no = { TextButton(close) { Text(stringResource(R.string.cancel), color = colors.textSecondary) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}
