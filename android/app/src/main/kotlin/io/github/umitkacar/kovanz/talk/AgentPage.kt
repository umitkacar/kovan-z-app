package io.github.umitkacar.kovanz.talk

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.KeepsItsEnd
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.HiveBeside
import io.github.umitkacar.kovanz.LocalHiveBeside
import io.github.umitkacar.kovanz.LocalIsCovered
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Under
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.groundToTheEdge
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.look
import io.github.umitkacar.kovanz.hive.worker
import io.github.umitkacar.kovanz.isOnItsSide
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.liesAbove
import io.github.umitkacar.kovanz.link.computerWithoutALine
import io.github.umitkacar.kovanz.terminal.Ink

/** One agent: who she is and how, and the talk with her (AgentPage of the iPhone app, without her terminal and without a field to write in). [asked] is the card of her question. */
@Composable
fun AgentPage(name: String, /** Null: she is not there now. Her name and what was read stay. */ pane: Pane?, reading: TalkReading, asked: (@Composable () -> Unit)? = null,
    /** What stands in the place of the field while she asks. */ @StringRes whileAsked: Int = R.string.answer_the_question_first,
    /** Says that the computer is silent. See [IfNoTalkSaysIt]. */ silent: (@Composable () -> Unit)? = null,
    /** The files that she gave. */ given: List<GivenFile> = emptyList(), givenCard: @Composable (GivenFile) -> Unit = {}, seen: (String) -> Unit, older: () -> Unit, close: () -> Unit) {
    val asks = pane?.state == Pane.State.BLOCKED || pane?.reach?.asks == true
    AgentFrame(name, pane, close) {
        IfNoTalkSaysIt(reading, silent)
        TalkView(reading, reading.activity(pane?.state == Pane.State.WORKING, asks), Modifier.weight(1f), asked, given = given, givenCard = givenCard, seen = seen, older = older)
        // A message now would answer her question, so nothing can be written.
        if (asks) Closed(whileAsked, R.drawable.ic_hand)
    }
}

/** A talk says itself that its computer is silent. Where there is none, nothing else would, and an old state would look like one of now. */
@Composable
internal fun IfNoTalkSaysIt(reading: TalkReading, silent: (@Composable () -> Unit)?) {
    if (silent != null && reading.phase == TalkReading.Phase.NO_TALK) Box(Modifier.padding(16.dp, 8.dp)) { silent() }
}

/** Every page of an agent: the way back, who she is and how, and under it what the page is about. */
@Composable
internal fun AgentFrame(name: String, /** Null: she is not there now. */ pane: Pane?, close: () -> Unit, /** Leads to what was said and what stood in her terminal. Null: no sign for it. */ search: (() -> Unit)? = null,
    /** Her terminal and the way between the two. Null: a page without one. */ terminal: TerminalSide? = null,
    /** What else can be done with her. Null: nothing. */ more: (@Composable () -> Unit)? = null, page: @Composable ColumnScope.() -> Unit) {
    val hive = LocalHiveBeside.current
    // Whoever sent the hive away gets it back first, and she stays open.
    BackHandler(onBack = if (hive?.isThere == false) hive.turns else close)
    val front = terminal?.takeIf { it.isShown }
    val isOnItsSide = front != null && isOnItsSide()
    // The terminal has its own way on a low glass.
    val isShort = isShortOfRoom() && front == null
    /** A finger stays on her name. */
    var isNamed by remember { mutableStateOf(false) }
    val press = Modifier.whileAFingerStays { isNamed = it }
    Box {
    Row(Modifier.fillMaxSize().then(if (isOnItsSide) Modifier.groundToTheEdge(Ink.paper, hasLightSigns = true) else Modifier).background(if (isOnItsSide) Ink.paper else LocalPalette.current.background).windowInsetsPadding(WindowInsets.safeDrawing), Arrangement.Center) {
        if (isOnItsSide) LettersUpTo(1.15f) { Edge(name, pane, press, close) }
        Column(Modifier.weight(1f, fill = false).widthIn(max = if (front == null) 720.dp else Dp.Unspecified)) {
            if (!isOnItsSide && !isShort) {
                Box(Modifier.fillMaxWidth().heightIn(56.dp), contentAlignment = Alignment.Center) {
                    val back = stringResource(R.string.back)
                    // One button for both ways: a screen reader that stands on it stays there.
                    if (hive != null) HiveSwitch(hive, Modifier.align(Alignment.CenterStart).padding(start = 4.dp))
                    else Box(Modifier.align(Alignment.CenterStart).padding(start = 4.dp).size(48.dp).clickable(role = Role.Button, onClick = close).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_back), null, Modifier.size(20.dp), LocalPalette.current.textPrimary)
                    }
                    // A bar does not grow with the letters: larger ones would leave one of her name.
                    LettersUpTo(1.15f) { AgentTitle(name, pane, if (more == null || search == null) 56.dp else 104.dp, press) }
                    Row(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) {
                        if (search != null) {
                            val words = stringResource(R.string.search)
                            Box(Modifier.testTag("searches").size(48.dp).clickable(role = Role.Button, onClick = search).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp), LocalPalette.current.textPrimary)
                            }
                        }
                        more?.invoke()
                    }
                }
                if (terminal != null) Sides(terminal)
            }
            // The talk stays under the terminal: a message that waits for her still goes.
            Box(Modifier.weight(1f)) {
                // What her name covers for a moment was not seen, and no question under it is answered.
                CompositionLocalProvider(LocalIsCovered provides isNamed) { Under(front != null) { Column(Modifier.fillMaxSize()) { page() } } }
                if (front != null) Box(Modifier.liesAbove()) { front.page() }
            }
        }
    }
    if (isNamed) WholeName(name, Modifier.align(Alignment.TopCenter))
    }
}

/** Her page alone on a wide glass, or the hive beside it. */
@Composable
private fun HiveSwitch(hive: HiveBeside, modifier: Modifier) {
    val words = stringResource(if (hive.isThere) R.string.hide_the_hive else R.string.show_the_hive)
    Box(modifier.testTag("hive-beside").size(48.dp).clickable(role = Role.Button, onClick = hive.turns).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_beside), null, Modifier.size(22.dp), LocalPalette.current.textPrimary)
    }
}

/** Longer than a touch. It ends with the finger, and also when the place under the finger goes. */
private fun Modifier.whileAFingerStays(stays: (Boolean) -> Unit) = pointerInput(Unit) {
    detectTapGestures(onLongPress = { stays(true) }, onPress = { try { tryAwaitRelease() } finally { stays(false) } })
}

/** The bar cuts a long name in the middle and its letters do not grow: here is all of it, in the letters of the person. The ear hears it whole in the bar. */
@Composable
private fun WholeName(name: String, modifier: Modifier) = Text(
    name, modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp, 4.dp).background(LocalPalette.current.cellFill, RoundedCornerShape(12.dp)).padding(16.dp, 10.dp).testTag("whole-name"),
    LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
)

/** The terminal beside a talk: which of the two stands before the person, and the way to the other. */
internal class TerminalSide(val isShown: Boolean, val show: (Boolean) -> Unit, val page: @Composable () -> Unit)

@Composable
private fun Sides(terminal: TerminalSide) = Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().selectableGroup().background(LocalPalette.current.cellFill, RoundedCornerShape(12.dp)).padding(3.dp)) {
    val colors = LocalPalette.current
    for ((isTerminal, words) in listOf(true to R.string.terminal, false to R.string.talk)) {
        val isShown = terminal.isShown == isTerminal
        Box(
            Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (isShown) colors.background else colors.cellFill)
                .selectable(isShown, role = Role.Tab) { if (!isShown) terminal.show(isTerminal) }.heightIn(48.dp).padding(8.dp, 4.dp),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(words), color = if (isShown) colors.honey else colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
    }
}

/** The longest word of what an agent does is whole in it. One width for all of them, or her terminal would be drawn anew with each. */
private val EDGE = 72.dp

/** In the place of the head: the way back, and whose terminal it is. */
@Composable
private fun Edge(name: String, pane: Pane?, press: Modifier, close: () -> Unit) = Column(Modifier.width(EDGE).fillMaxHeight(), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
    val line = 14.sp
    val back = stringResource(R.string.back)
    val look = pane?.look
    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = close).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_back), null, Modifier.size(20.dp), Ink.text)
    }
    Column(press.padding(2.dp, 4.dp).testTag("title").semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
        // With a keyboard there are few lines. Those below take theirs first, and her name what is left.
        Text(name, Modifier.weight(1f, fill = false), color = Ink.text, fontSize = 11.sp, lineHeight = line, fontWeight = FontWeight.Bold, maxLines = 6, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(stringResource(look?.word ?: R.string.not_there_now), color = Ink.text.copy(alpha = 0.8f), fontSize = 11.sp, lineHeight = line, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        // A key answers here as well, and goes to this computer. The ear hears all of it.
        computerWithoutALine()?.let { computer ->
            val whole = stringResource(R.string.computer_named, computer)
            Box(Modifier.testTag("whose").clearAndSetSemantics { contentDescription = whole }) { KeepsItsEnd(computer, color = Ink.text.copy(alpha = 0.8f), fontSize = 11.sp, end = 7, lineHeight = line) }
        }
    }
}

@Composable
private fun AgentTitle(name: String, pane: Pane?, end: Dp, press: Modifier) {
    val look = pane?.look
    val colors = LocalPalette.current
    Row(Modifier.testTag("title").padding(start = 56.dp, end = end).then(press).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val bee = when (look?.bee) {
            null, PaneLook.Bee.NONE -> null
            PaneLook.Bee.CALLING -> pane.worker.calling
            PaneLook.Bee.RESTING -> pane.worker.resting
            PaneLook.Bee.BUSY, PaneLook.Bee.LANDED -> pane.worker.still
        }
        if (bee != null) Box {
            Image(painterResource(bee), null, Modifier.size(34.dp))
            if (look?.bee == PaneLook.Bee.LANDED) Image(painterResource(R.drawable.load), null, Modifier.size(34.dp))
        }
        Column {
            Text(name, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(stringResource(look?.word ?: R.string.not_there_now), color = look?.let { colors.of(it.tone) } ?: colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
