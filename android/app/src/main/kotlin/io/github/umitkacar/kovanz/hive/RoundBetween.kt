package io.github.umitkacar.kovanz.hive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.Command
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.FOUND_MS
import io.github.umitkacar.kovanz.HEARD_MS
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OnCommand
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.hive.RoundOverAll.Word
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.link.HoneyWords
import io.github.umitkacar.kovanz.link.LARGE_BUTTON
import io.github.umitkacar.kovanz.several.Region
import io.github.umitkacar.kovanz.several.says
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Between two computers: whose agents come now. No question is on this page and no yes, and nothing on it goes on by itself. Its button lies where
 * the button of the row lay, and counts only behind a reading of this computer that began after the change.
 */
@Composable
internal fun RoundBetween(further: RoundFurther, round: Round, reading: HiveReading, /** Asks this computer once more. */ again: () -> Unit) {
    val all = further.all
    val computer = all.place?.computer ?: return
    val before = all.place as? RoundOverAll.Place.Before
    var ticks by remember(before) { mutableIntStateOf(0) }
    LaunchedEffect(before) { while (before != null) { delay(1_000); ticks += 1 } }
    // Silence is a matter of time, and nothing else on the page changes with it.
    val now = ticks.let { all.word(reading) }
    val last = remember(computer) { arrayOf<Word>(Word.Asking) }
    // While the hive goes to the first one, the page keeps what it said.
    val word = now ?: last[0]
    last[0] = word
    val others = further.there(null)
    val next = if (word is Word.Some || word == Word.Asking) null else all.next(others)
    val isLast = word == Word.Nobody && next == null
    LaunchedEffect(all, isLast) { if (before != null) { all.nears(isLast); if (isLast) further.asks() } }
    val end = if (isLast) all.end(further.there) else null
    val act: (() -> Unit)? = when {
        before == null || word == Word.Asking -> null
        word is Word.Some -> ({ all.goOn(round, reading) })
        next != null -> ({ further.goes(next) { Round.Mine() } })
        else -> ({ all.stop() })
    }
    val button = when {
        word is Word.Some || word == Word.Asking || word == Word.Nobody && next != null -> R.string.go_on
        next != null -> R.string.round_without_it
        else -> R.string.close
    }
    val counts = hasStoodAMoment(listOf(before, word, next)) && act != null
    val colors = LocalPalette.current
    val name = further.name(computer)
    val title = remember { EarsPlace() }
    val hands = LocalInputModeManager.current
    // By keys too: whatever is pressed next is a new press, and lies on no button.
    LaunchedEffect(computer) { title.takes(hands) {} }
    BackHandler { all.stop() }
    OnCommand(Command.NEXT, act != null) { if (counts) act?.invoke() }
    val says = when (word) {
        Word.Asking -> stringResource(R.string.round_looks_there)
        is Word.Some -> if (word.many > 0) pluralStringResource(R.plurals.agents_need_you, word.many, word.many) else stringResource(R.string.round_doubt_there)
        Word.Nobody -> stringResource(R.string.round_nobody_on, name)
        Word.Perhaps -> stringResource(R.string.round_perhaps_on, name)
        Word.Silent -> stringResource(R.string.round_silent, name)
        Word.Unclear -> stringResource(R.string.round_unclear, name)
    }
    val behind = buildList {
        if (next != null) add(stringResource(R.string.round_next_computer, further.name(next)))
        if (end == RoundOverAll.End.All) add(stringResource(R.string.round_nobody_waits))
        if (end is RoundOverAll.End.Open) {
            add(stringResource(R.string.round_seen_on, end.seen, end.of))
            for ((id, there) in end.rest) there.sentence(further.name(id))?.let { add(it) }
        }
    }
    var top by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    val room = with(LocalDensity.current) { top.toDp() }
    Box(Modifier.testTag("between").fillMaxSize().background(colors.background)) {
        Column(Modifier.align(Alignment.TopCenter).heightIn(max = room).widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp)) {
            Text(name, Modifier.testTag("between-name").leadsTheEar(title).semantics { heading() }, colors.textPrimary, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
            val (step, of) = all.step(others.size)
            Text(stringResource(R.string.round_computer_of, step, of), color = colors.textSecondary, fontSize = 15.sp)
            Text(says, Modifier.testTag("between-says"), colors.textPrimary, fontSize = 20.sp, lineHeight = 26.sp)
            for (one in behind) Text(one, color = colors.textSecondary, fontSize = 17.sp)
            if (word == Word.Silent) TextButton(again) { Text(stringResource(R.string.try_again), color = colors.honey, fontSize = 17.sp) }
            if (word == Word.Perhaps || word == Word.Unclear) TextButton({ all.stop() }) { Text(stringResource(R.string.round_to_its_hive), color = colors.honey, fontSize = 17.sp) }
        }
        AtTheButtonOfTheRow(further, { top = it }) {
            LettersUpTo(BESIDE_THE_PAGE) {
                Box(
                    Modifier.testTag("between-goes").alpha(if (counts) 1f else 0.45f).clip(LARGE_BUTTON).background(colors.accent)
                        .clickable(counts, role = Role.Button, onClick = touched { act?.invoke() }).widthIn(64.dp).heightIn(48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    Alignment.Center,
                ) { HoneyWords(stringResource(button)) }
            }
        }
        BetweenIsHeard(computer, (listOf(says) + behind).joinToString(" "))
    }
}

/** The word, and where it goes then. The end is known later than the word, and is heard alone then. */
@Composable
private fun BetweenIsHeard(computer: String, words: String) {
    var said by remember { mutableStateOf("") }
    val heard = remember(computer) { arrayOf("") }
    LaunchedEffect(computer, words) {
        // The ear is led to the name meanwhile, and that would break the first word off.
        if (heard[0].isEmpty()) delay(FOUND_MS + HEARD_MS)
        says(said, words.removePrefix(heard[0]).trim()) { said = it; if (it.isNotEmpty()) heard[0] = words }
    }
    Region("between-heard", said)
}

/** Over the place where the thumb is. Where no row stood before, that is the lower corner at the end. */
@Composable
private fun AtTheButtonOfTheRow(further: RoundFurther, begins: (Float) -> Unit, button: @Composable () -> Unit) = Layout({ Box(Modifier.onGloballyPositioned { begins(it.positionInParent().y) }) { button() } }, Modifier.fillMaxSize()) { found, room ->
    val it = found.single().measure(room.copy(minWidth = 0, minHeight = 0))
    layout(room.maxWidth, room.maxHeight) {
        val page = coordinates?.positionInWindow() ?: Offset.Zero
        val widest = (room.maxWidth - it.width).coerceAtLeast(0)
        val lowest = (room.maxHeight - it.height).coerceAtLeast(0)
        val edge = 12.dp.roundToPx()
        val old = further.all.buttonAt
        // Its end and its middle stay, for another word can be longer. After a turn of the phone the old place can lie outside.
        val x = old?.let { at -> (at.right - page.x).roundToInt() - it.width } ?: (widest - edge)
        val y = old?.let { at -> (at.center.y - page.y - it.height / 2f).roundToInt() } ?: (lowest - edge)
        it.place(x.coerceIn(0, widest), y.coerceIn(0, lowest))
    }
}
