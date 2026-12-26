package io.github.umitkacar.kovanz.talk

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.KeepsItsEnd
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.WebAddress
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What a finger on a page has asked for: an address, words that are marked, or a sentence why there are none. */
@Stable
internal class Touched(private val leaves: GivenInside.Leaves, private val scope: CoroutineScope) {
    var marking by mutableStateOf<Marking?>(null); private set
    var address by mutableStateOf<WebAddress?>(null)
    var sentence by mutableStateOf<Int?>(null); private set
    private var wish by mutableStateOf<MarkingWish?>(null)
    private var asks: Job? = null
    /** For each file it is said once, unless somebody wants to mark. */
    private var hasSaid = false

    fun tap(page: Int, at: Offset, reach: Float) {
        asks?.cancel()
        sentence = null
        if (marking != null) return unmark()
        wish = null
        asks = scope.launch {
            // Later than that the person has gone on, and a question would come out of nowhere.
            address = withTimeoutOrNull(SOON_MS) { leaves.address(page, at, reach) }
            if (!hasSaid) saysWhy()
        }
    }

    fun hold(page: Int, at: Offset) { asks?.cancel(); sentence = null; wish = MarkingWish(page, at, at) }
    fun wants(other: MarkingWish) { wish = other }
    fun unmark() { marking = null; wish = null }

    fun hushes() { sentence = null }

    /** Whoever hears the page never touches it, and hears the sentence all the same. */
    fun isHeard() { if (!hasSaid) saysWhy() }

    /** Of a finger that moves faster than the reader only the last place counts. */
    suspend fun marks(felt: () -> Unit) = snapshotFlow { wish }.filterNotNull().conflate().collect { asked ->
        val found = leaves.mark(asked)
        // It was taken back meanwhile, or another place was held.
        if (wish == null || wish !== asked && wish?.page != asked.page) return@collect
        when {
            found != null -> { if (asked.isOneWord) felt(); marking = found }
            // Another wish stands already, and this answer is not about it.
            wish !== asked -> Unit
            asked.isOneWord -> { unmark(); if (!saysWhy()) sentence = R.string.given_no_words_here }
            leaves.reading != GivenInside.Reading.HERE -> { unmark(); saysWhy() }
        }
    }

    private companion object { const val SOON_MS = 2_000L }

    private fun saysWhy(): Boolean {
        sentence = when (leaves.reading) {
            GivenInside.Reading.HERE -> return false
            GivenInside.Reading.NOT_ON_THIS_PHONE -> R.string.given_phone_reads_no_words
            GivenInside.Reading.NOT_IN_THIS_FILE -> R.string.given_file_gives_no_words
        }
        hasSaid = true
        return true
    }
}

@Composable
internal fun rememberTouched(leaves: GivenInside.Leaves): Touched {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val touched = remember(leaves) { Touched(leaves, scope) }
    LaunchedEffect(touched) { touched.marks { haptics.performHapticFeedback(HapticFeedbackType.LongPress) } }
    return touched
}

/** Over the page on which they stand: the marked words, and a drop at each end to move it. */
@Composable
internal fun MarkedOnThePage(marking: Marking, wants: (MarkingWish) -> Unit) = BoxWithConstraints(Modifier.testTag("marked").fillMaxSize()) {
    val color = LocalPalette.current.honey
    val size = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    Canvas(Modifier.fillMaxSize()) {
        for (spot in marking.spots) drawRect(color, Offset(spot.left * size.width, spot.top * size.height), Size(spot.width * size.width, spot.height * size.height), alpha = 0.35f)
    }
    Drop(marking, isFirst = true, size, wants)
    Drop(marking, isFirst = false, size, wants)
}

/** A place of 48 for the finger around a small drop, as in the terminal. */
@Composable
private fun Drop(marking: Marking, isFirst: Boolean, page: Size, wants: (MarkingWish) -> Unit) {
    val now by rememberUpdatedState(marking)
    val spot = if (isFirst) marking.spots.first() else marking.spots.last()
    val foot = if (isFirst) spot.bottomLeft else spot.bottomRight
    val half = with(LocalDensity.current) { 24.dp.toPx() }
    val below = with(LocalDensity.current) { 7.dp.toPx() }
    Box(
        Modifier.offset { IntOffset((foot.x * page.width - half).roundToInt(), (foot.y * page.height - half + below).roundToInt()) }.size(48.dp).testTag(if (isFirst) "drop-first" else "drop-last")
            // A finger that rests here marks no other word, and moves no page.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }
            .pointerInput(isFirst, page) {
                var fixed = Offset.Zero
                var line = 0f
                var at = Offset.Zero
                detectDragGestures(onDragStart = {
                    val other = if (isFirst) now.spots.last() else now.spots.first()
                    fixed = if (isFirst) now.last else now.first
                    line = other.height
                    at = if (isFirst) now.first else now.last
                }) { change, way ->
                    change.consume()
                    at = Offset((at.x + way.x / page.width).coerceIn(0f, 1f), (at.y + way.y / page.height).coerceIn(0f, 1f))
                    wants(MarkingWish.between(now.page, fixed, line, at))
                }
            },
        Alignment.Center,
    ) { Box(Modifier.size(14.dp).background(LocalPalette.current.honey, CircleShape)) }
}

/**
 * At the foot of the glass: what would be copied, in letters of this app, and the button. A file can show one thing on its page
 * and hold another as its text, and what is copied may end up in a terminal.
 */
@Composable
internal fun CopiesTheMarked(marking: Marking, modifier: Modifier) {
    val colors = LocalPalette.current
    val lines = marking.text.count { it == '\n' } + 1
    Row(
        modifier.testTag("copies").padding(12.dp).background(colors.background, SHAPE).border(1.dp, colors.cellStroke, SHAPE).padding(16.dp, 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }) {
            KeepsItsEnd(remember(marking) { onOnePlate(marking.text) }, Modifier.testTag("to-copy"), colors.textPrimary, fontSize = 15.sp, lines = 3, end = END_OF_PLATE)
            Text(pluralStringResource(R.plurals.given_to_copy, lines, lines, marking.text.codePointCount(0, marking.text.length)), color = colors.textSecondary, fontSize = 13.sp)
        }
        CopyButton(marking.text)
    }
}

/** A sentence at the foot of the glass, and the way that is left. It covers a part of the page, so it can be sent away. */
@Composable
internal fun InsteadShare(sentence: Int, modifier: Modifier, share: (() -> Unit)?, away: () -> Unit) {
    val colors = LocalPalette.current
    Column(modifier.testTag("instead").padding(12.dp).background(colors.background, SHAPE).border(1.dp, colors.cellStroke, SHAPE).padding(16.dp, 12.dp).fillMaxWidth()) {
        Text(stringResource(sentence), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, colors.textPrimary, fontSize = 15.sp)
        FlowRow {
            if (share != null) TextButton(share) { Text(stringResource(R.string.share), color = colors.honey) }
            TextButton(away) { Text(stringResource(R.string.dismiss), color = colors.honey) }
        }
    }
}

private val SHAPE = RoundedCornerShape(14.dp)
