package io.github.umitkacar.kovanz.hive

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.BeforeWords
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.LeadsTheEarOn
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.frameStandsOn
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.several.LastWords
import io.github.umitkacar.kovanz.talk.HerWords
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.terminal.isReadAloud
import io.github.umitkacar.kovanz.timeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the page of what they said needs of the app. It lives above the computers: a tap changes the one that is open, and the page stays beneath. */
class SaidPlace(
    val room: WhatTheySaid, /** What the person calls this computer. */ val name: (pairing: String) -> String,
    val opens: () -> Unit, val closes: () -> Unit,
    /** As long as the page stands in front. */ val reads: suspend () -> Unit, /** Asks all of them once more. */ val again: suspend () -> Unit,
    /** To her, or without an end to whoever waits there. */ val leads: (pairing: String, end: WhatTheySaid.End?) -> Unit,
    /** To the hive of that computer. The page ends. */ val goesTo: (pairing: String) -> Unit,
    /** Where the person stands in it. */ val list: LazyListState,
)

/**
 * The last words of whoever has finished since the person looked, under the name of each computer. It answers nothing and allows nothing. No row
 * moves while it stands: what comes, comes below. Android keeps the keys of the list for a page, so they are numbers.
 */
@Composable
internal fun WhatTheySaidPage(place: SaidPlace, close: () -> Unit) {
    BackHandler(onBack = close)
    val room = place.room
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(place, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { place.reads() } }
    val scope = rememberCoroutineScope()
    val again: () -> Unit = { scope.launch { place.again() } }
    Box(Modifier.testTag("what-they-said").fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Pulled(place.again, Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), place.list, PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
                item("head") { Bar(stringResource(R.string.what_they_said), close) }
                // It stays where it is after the press, or the first row would come to lie under the thumb.
                item("seen") { Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { Press(stringResource(R.string.all_seen), isOn = room.hasUnseen, press = room::allSeen) } }
                room.all.forEachIndexed { i, of ->
                    item("$i") { Text(place.name(of.pairing), Modifier.testTag("said-on").padding(16.dp, 16.dp, 16.dp, 8.dp).semantics { heading() }, LocalPalette.current.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    items(of.ones, { "$i ${it.end.agent.pin} ${it.end.agent.process}" }) { one -> OneSaid(one, of.pairing, place) }
                    item("$i end") { ToldThere(of, place, again) }
                }
                if (room.isAll) item("all") { Small(stringResource(R.string.said_was_all), Modifier.testTag("was-all").padding(16.dp, 16.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        }
    }
}

/** Her name leads to her. Below it her words, in the place that they have in her talk: no bubble, and nothing to answer. */
@Composable
private fun OneSaid(one: WhatTheySaid.One, pairing: String, place: SaidPlace) {
    val colors = LocalPalette.current
    val room = place.room
    val isOnTheWay = room.way == WhatTheySaid.Way(pairing, one.end)
    Column(Modifier.testTag("one-said").padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(colors.cellFill).padding(bottom = 16.dp)) {
        Row(
            Modifier.testTag("said-by").clickable(role = Role.Button) { place.leads(pairing, one.end) }.fillMaxWidth().heightIn(56.dp).padding(16.dp, 12.dp).semantics(mergeDescendants = true) {},
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            BeforeWords({ CellBee(if (one.needsYou) PaneLook.NEEDS_YOU else PaneLook.DONE, Worker.of(one.name)) }, Modifier.weight(1f)) { words -> Column(words, Arrangement.spacedBy(3.dp)) {
                HerName(one.name)
                Small(listOfNotNull(cleanLine(one.session), one.end.doneMs?.let { timeText(it) }).joinToString(" · "))
                if (one.needsYou) Small(stringResource(R.string.said_needs_you), color = colors.of(PaneLook.Tone.CORAL))
                if (one.isGone) Small(stringResource(R.string.said_is_gone), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } }
            if (isOnTheWay) CircularProgressIndicator(Modifier.testTag("on-the-way").size(16.dp), colors.honey, 2.dp)
            else Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary.copy(alpha = 0.5f))
        }
        val spot = remember { EarsRoom() }
        val first = remember { EarsPlace() }
        // What is pressed here goes away with the press, and other words stand in its place.
        LeadsTheEarOn(Triple(one.end, one.isWhole, one.words::class), spot, first, isInAList = true)
        Column(spot.watched.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            if (one.isAgain) Small(stringResource(R.string.said_new_words), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, colors.of(PaneLook.Tone.LEAF))
            val heard = remember { EarsRoom() }
            when (val words = one.words) {
                WhatTheySaid.Words.Asked -> Small(stringResource(R.string.last_words_are_read), Modifier.leadsTheEar(first))
                WhatTheySaid.Words.Later -> Press(stringResource(R.string.said_show)) { room.shows(pairing, one.end) }
                WhatTheySaid.Words.Lost -> { Small(stringResource(R.string.last_words_not_read), Modifier.leadsTheEar(first), colors.honey); Press(stringResource(R.string.try_again)) { room.shows(pairing, one.end) } }
                // Her terminal went with her program, and that she has ended stands beside her name.
                WhatTheySaid.Words.NoTalk -> if (!one.isGone) Small(stringResource(R.string.said_no_talk), Modifier.leadsTheEar(first))
                WhatTheySaid.Words.None -> { Small(stringResource(R.string.said_no_words), Modifier.leadsTheEar(first).then(heard.watched)); EndOfHerWords(one.end, heard) { room.hasStood(pairing, one.end) } }
                is WhatTheySaid.Words.Said -> {
                    val head = remember(words.text) { headOf(words.text) }.takeUnless { one.isWhole }
                    Box(Modifier.leadsTheEar(first).semantics {}) { HerWords(head ?: words.text, last = heard.watched) }
                    // Her question may lie in what is folded.
                    if (words.text.any { it in LastWords.marks }) Small(stringResource(R.string.she_ended_with_a_question), color = colors.honey)
                    if (head != null) Press(stringResource(R.string.said_the_whole)) { room.unfolds(pairing, one.end) }
                    else {
                        if (words.isCut) Small(stringResource(R.string.rest_is_too_long))
                        EndOfHerWords(one.end, heard) { room.hasStood(pairing, one.end) }
                    }
                }
            }
        }
    }
}

/**
 * Whoever sees this line has all of her words above it. After a moment they are read: by the eye when it stands on the glass, and by the ear
 * when the frame of the reader stands on the [last] of them, for a reader scrolls the page by itself. The moment belongs to this [end].
 */
@Composable
private fun EndOfHerWords(end: WhatTheySaid.End, last: EarsRoom, stood: () -> Unit) {
    var isInSight by remember { mutableStateOf(false) }
    Box(Modifier.onGloballyPositioned { isInSight = it.boundsInWindow().height > 0 }.fillMaxWidth().height(1.dp))
    val isHeard = isReadAloud()
    val frame = frameStandsOn(null, last, isHeard)
    val isInFront = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val stands = isInFront && !LocalIsUnder.current && if (isHeard) frame == true else isInSight
    val says by rememberUpdatedState(stood)
    LaunchedEffect(end, stands) { if (stands) { delay(WhatTheySaid.MOMENT_MS); says() } }
}

/** How much of a computer this page knows. It is below the rows, for it changes while they are read. */
@Composable
private fun ToldThere(of: WhatTheySaid.Of, place: SaidPlace, again: () -> Unit) = Column(Modifier.testTag("told-there").padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp)) {
    val name = place.name(of.pairing)
    val words = when (of.told) {
        WhatTheySaid.Told.NOTHING_YET -> stringResource(R.string.said_looks)
        WhatTheySaid.Told.ALL -> if (of.ones.isEmpty()) stringResource(R.string.said_nothing_new) else null
        WhatTheySaid.Told.A_PART -> stringResource(R.string.said_perhaps_more, name)
        WhatTheySaid.Told.SILENT -> stringResource(R.string.round_silent, name)
        WhatTheySaid.Told.UNCLEAR -> stringResource(R.string.round_unclear, name)
    }
    val isLate = of.told == WhatTheySaid.Told.SILENT || of.told == WhatTheySaid.Told.UNCLEAR
    if (words != null) Small(words, Modifier.padding(vertical = 4.dp).semantics { if (isLate) liveRegion = LiveRegionMode.Polite })
    if (of.told == WhatTheySaid.Told.SILENT) Press(stringResource(R.string.try_again), press = again)
    if (of.told == WhatTheySaid.Told.UNCLEAR) Press(stringResource(R.string.round_to_its_hive)) { place.goesTo(of.pairing) }
    // A number and no more: who it is and what she asks stands on her own page. The name of the next computer is right below it.
    if (of.waiting > 0) Press("${pluralStringResource(R.plurals.agents_need_you, of.waiting, of.waiting)} · $name", color = LocalPalette.current.of(PaneLook.Tone.CORAL)) { place.leads(of.pairing, null) }
}

@Composable
private fun Small(words: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.textSecondary) = Text(words, modifier, color, fontSize = 15.sp, lineHeight = 20.sp)

@Composable
private fun Press(words: String, isOn: Boolean = true, color: Color = LocalPalette.current.honey, press: () -> Unit) =
    Box(Modifier.alpha(if (isOn) 1f else 0.45f).clip(RoundedCornerShape(12.dp)).clickable(isOn, role = Role.Button, onClick = press).heightIn(48.dp).padding(horizontal = 4.dp), Alignment.CenterStart) {
        Text(words, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }

/** The beginning of long words, to the end of a line or of a word. Null: they are short enough to stand there whole. */
internal fun headOf(text: String): String? {
    val lines = text.lines()
    if (text.length <= WHOLE_LETTERS && lines.size <= WHOLE_LINES) return null
    val head = lines.take(HEAD_LINES).joinToString("\n")
    if (head.length <= HEAD_LETTERS) return "${head.trimEnd()}…"
    val cut = head.take(HEAD_LETTERS)
    val at = cut.lastIndexOf('\n').takeIf { it > HEAD_LETTERS / 2 } ?: cut.lastIndexOf(' ').takeIf { it > 0 } ?: if (cut.last().isHighSurrogate()) cut.length - 1 else cut.length
    return "${cut.take(at).trimEnd()}…"
}

/** Nobody unfolds a single line: what is folded is worth a tap. */
private const val WHOLE_LETTERS = 900
private const val WHOLE_LINES = 16
private const val HEAD_LETTERS = 500
private const val HEAD_LINES = 9
