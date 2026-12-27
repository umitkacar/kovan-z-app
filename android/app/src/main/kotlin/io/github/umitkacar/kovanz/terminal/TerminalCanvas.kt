package io.github.umitkacar.kovanz.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.namesOf
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the fingers mean. */
private class Fingers(val tap: (Dots) -> Unit, val turn: (steps: Int, at: TextPlace) -> Unit, val ended: () -> Unit)

/**
 * The picture of a terminal on the glass. The letters keep a size that can be read; a pane that is wider than the phone is moved
 * under the finger. Two fingers make it larger or smaller, a long press marks a word, and a finger that goes on where the picture
 * ends looks back in the pane. A tap on an address goes to [openAddress], and does not open the keyboard.
 *
 * [showsAllColumns]: on its side the phone shows her whole width if it can. [tapped]: a finger that only touched the picture.
 */
@Composable
internal fun TerminalCanvas(
    terminal: OpenTerminal, state: GlassState, modifier: Modifier = Modifier, showsAllColumns: Boolean = false, tapped: () -> Unit = {}, lettersChanged: (Float) -> Unit = {},
    inSight: Modifier = Modifier, openAddress: (WebAddress) -> Unit = {},
) {
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    /** The keyboard takes a part of the glass and gives it back. For each width the largest height counts. */
    var tallest by remember { mutableStateOf(IntSize.Zero) }
    val glass = terminal.glass
    val one = remember(density) { TerminalPainter(100 * density, density).cell.x / (100 * density) }
    val letters = if (showsAllColumns && glass != null && size.width > 0) TerminalLayout.whole(glass.columns, size.width / density, one) else state.letters
    val painter = remember(letters, density) { TerminalPainter(letters * density, density) }
    val chosen = remember(state.letters, density) { TerminalPainter(state.letters * density, density).cell }
    val visible = Dots(size.width.toFloat(), size.height.toFloat())
    if (glass != null && size.width > 0) SideEffect { state.lay(TerminalLayout(painter.cell, visible, glass.columns, glass.rows.size), glass.sight) }
    if (tallest.width > 0) SideEffect { TerminalLayout.room(chosen, Dots(tallest.width.toFloat(), tallest.height.toFloat())).let { (columns, rows) -> terminal.hasRoomFor(columns, rows) } }

    val isAwake = terminal.phase == OpenTerminal.Phase.Live && terminal.takesKeys
    val haptics = LocalHapticFeedback.current
    var showsMenu by remember { mutableStateOf(false) }
    val fingers by rememberUpdatedState(Fingers(
        tap = { point ->
            val address = if (state.marked == null) state.place(point)?.let { glass?.addressAt(it) } else null
            if (state.marked != null) state.unmark() else if (address != null) openAddress(address) else tapped()
        },
        turn = { steps, at -> terminal.turn(steps, at.column + 1, at.row + 1) },
        ended = { lettersChanged(state.letters) },
    ))
    val shown by rememberUpdatedState(glass)
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Offset>()
    val flight = remember { mutableStateOf<Job?>(null) }
    fun looks(way: Int): Boolean {
        val steps = state.turnPage(way)
        val at = state.place(Dots(visible.x / 2, visible.y / 2))
        if (steps != 0 && at != null) terminal.turn(steps, at.column + 1, at.row + 1)
        return true
    }
    fun grows(by: Float): Boolean { state.grow(by); lettersChanged(state.letters); return true }
    val ways = listOf(CustomAccessibilityAction(stringResource(R.string.older_lines)) { looks(1) }, CustomAccessibilityAction(stringResource(R.string.newer_lines)) { looks(-1) })
    // Where all columns are shown, nobody chooses the size.
    val sizes = if (showsAllColumns) emptyList() else listOf(
        CustomAccessibilityAction(stringResource(R.string.larger)) { grows(STEP) }, CustomAccessibilityAction(stringResource(R.string.smaller)) { grows(1 / STEP) })

    // A switch and a keyboard have the picture as a whole. They get no lines of their own.
    Box(modifier.semantics { if (glass != null) customActions = ways + sizes }.clipToBounds().onSizeChanged {
        size = it
        tallest = if (tallest.width == it.width) IntSize(it.width, maxOf(tallest.height, it.height)) else it
    }) {
        Canvas(Modifier.fillMaxSize().testTag("terminal").pointerInput(state) {
            touches(state, { fingers }, { shown }, { flight.value?.cancel() }, { showsMenu = it }, { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }) { speed ->
                flight.value = scope.launch {
                    var was = Offset.Zero
                    AnimationState(Offset.VectorConverter, Offset.Zero, speed).animateDecay(decay) {
                        val before = state.offset
                        state.glide(Dots(value.x - was.x, value.y - was.y))
                        was = value
                        if (state.offset == before) cancelAnimation()
                    }
                    state.endDrag()
                }
            }
        }) {
            val now = glass ?: return@Canvas
            drawIntoCanvas { painter.draw(it.nativeCanvas, now, state.offset, this.size.width, this.size.height, state.marked, isAwake) }
        }
        if (glass != null && isReadAloud()) RowsForTheEar(terminal, glass, painter.cell, state, visible, ways + sizes, scope, openAddress)
        if (state.marked != null) {
            for (end in Marked.End.entries) Handle(end, state) { showsMenu = it }
            if (showsMenu) MarkMenu(terminal, state, painter.cell, visible, inSight, scope)
        }
    }
}

/** From the smallest letters to the largest in four of them. */
private const val STEP = 1.2f

/** One finger moves, two change the size, one that stays marks. */
private suspend fun PointerInputScope.touches(
    state: GlassState, fingers: () -> Fingers, glass: () -> Glass?, stop: () -> Unit, menu: (Boolean) -> Unit, felt: () -> Unit, fly: (Offset) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    stop()
    val start = down.position
    val slop = viewConfiguration.touchSlop
    var isMoving = false
    var isGrowing = false
    /** One way at a time, unless the finger goes slantwise. */
    var along = Offset(1f, 1f)
    val speed = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
    val isLong = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } > 1) { isGrowing = true; break }
            val finger = event.changes.firstOrNull { it.id == down.id } ?: break
            speed.addPosition(finger.uptimeMillis, finger.position)
            if (!finger.pressed) break
            val way = finger.position - start
            if (way.getDistance() > slop) {
                isMoving = true
                along = Offset(if (abs(way.y) > 2 * abs(way.x)) 0f else 1f, if (abs(way.x) > 2 * abs(way.y)) 0f else 1f)
                finger.consume()
                break
            }
        }
        false
    } ?: true

    if (isLong) {
        val now = glass() ?: return@awaitEachGesture
        state.mark(start.dots(), now)
        if (state.marked != null) felt()
        menu(false)
        while (true) {
            val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            finger.consume()
            if (!finger.pressed) break
            state.extend(finger.position.dots())
        }
        menu(state.marked != null)
        return@awaitEachGesture
    }
    if (!isMoving && !isGrowing) return@awaitEachGesture fingers().tap(start.dots())

    state.beginDrag()
    while (true) {
        val event = awaitPointerEvent()
        val pressed = event.changes.filter { it.pressed }
        if (pressed.isEmpty()) break
        if (pressed.size > 1) {
            isGrowing = true
            if (event.calculateCentroidSize() > 0f) state.grow(event.calculateZoom())
        } else if (!isGrowing) {
            val finger = pressed[0]
            speed.addPosition(finger.uptimeMillis, finger.position)
            val way = finger.positionChange()
            val steps = state.drag(Dots(way.x * along.x, way.y * along.y))
            val at = state.place(finger.position.dots())
            if (steps != 0 && at != null) fingers().turn(steps, at)
        }
        event.changes.forEach { it.consume() }
    }
    if (isGrowing) return@awaitEachGesture fingers().ended()
    val left = speed.calculateVelocity()
    state.endDrag()
    fly(Offset(left.x * along.x, left.y * along.y))
}

private fun Offset.dots() = Dots(x, y)

/** A place of 48 for the finger around a small drop. */
@Composable
private fun Handle(end: Marked.End, state: GlassState, menu: (Boolean) -> Unit) {
    val foot = state.foot(end) ?: return
    val half = with(LocalDensity.current) { 24.dp.toPx() }
    val below = with(LocalDensity.current) { 12.dp.toPx() }
    Box(
        Modifier.offset { IntOffset((foot.x - half).roundToInt(), (foot.y - half + below).roundToInt()) }.size(48.dp).testTag("handle-$end")
            .pointerInput(end) {
                // The finger may go on with the other end; the drop under it stays the one that was touched.
                var held = end
                var at = Dots.ZERO
                detectDragGestures(
                    onDragStart = { held = end; state.foot(end)?.let { at = Dots(it.x, it.y - 1f) }; menu(false) },
                    onDragEnd = { menu(true) }, onDragCancel = { menu(true) },
                ) { change, way ->
                    change.consume()
                    at = Dots(at.x + way.x, at.y + way.y)
                    held = state.move(held, at)
                }
            },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(14.dp).background(Ink.cursor, CircleShape)) }
}

/** Brings [whole] into the clipboard, and [done] stands behind it. Whoever leaves the page meanwhile has pressed all the same, and gets the [rows]. */
private fun CoroutineScope.copies(state: GlassState, clipboard: ClipboardManager, rows: String, whole: suspend () -> String, done: () -> Unit = {}): Job = launch(start = CoroutineStart.UNDISPATCHED) {
    val mine = state.beginCopy()
    var text = rows
    try { text = whole() } finally {
        if (state.endCopy(mine)) {
            if (text.isNotEmpty()) clipboard.setPrimaryClip(ClipData.newPlainText(null, text))
            done()
        }
    }
}

/** Copy, and paste for whoever may type. Nothing else touches the clipboard. [scope] outlives the menu: what is being copied arrives also without it. */
@Composable
private fun MarkMenu(terminal: OpenTerminal, state: GlassState, cell: Dots, visible: Dots, inSight: Modifier, scope: CoroutineScope) {
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    var copying by remember { mutableStateOf<Job?>(null) }
    val foot = state.foot(Marked.End.FIRST) ?: return
    val high = with(LocalDensity.current) { 56.dp.toPx() }
    val wide = with(LocalDensity.current) { 200.dp.toPx() }
    val top = (foot.y - cell.y - high).let { if (it < 0f) foot.y + cell.y + high / 2 else it }.coerceIn(0f, maxOf(0f, visible.y - high))
    Row(
        Modifier.offset { IntOffset(foot.x.coerceIn(0f, maxOf(0f, visible.x - wide)).roundToInt(), top.roundToInt()) }
            .background(Ink.key, RoundedCornerShape(12.dp)),
    ) {
        Choice(stringResource(R.string.copy)) {
            val glass = terminal.glass
            val marked = state.marked
            if (glass == null || marked == null) state.unmark()
            else if (copying?.isActive != true) copying = scope.copies(state, clipboard, marked.text(glass.rows), { terminal.textOf(marked, glass) }) { if (state.marked == marked) state.unmark() }
        }
        // While a text is on its way into the clipboard, an older one stands there.
        if (!state.isCopying && terminal.takesKeys && terminal.phase == OpenTerminal.Phase.Live && clipboard.hasPrimaryClip()) Choice(stringResource(android.R.string.paste), inSight) {
            // Only what is text already: another app can put an address there, and turning it into text would open it with our rights.
            clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.takeIf { it.isNotEmpty() }?.let(terminal::paste)
            state.follow(terminal.glass?.sight)
        }
    }
}

@Composable
private fun Choice(name: String, modifier: Modifier = Modifier, chosen: () -> Unit) = Box(
    modifier.clickable(role = Role.Button, onClick = chosen).heightIn(min = 48.dp).widthIn(min = 64.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center,
) { Text(name, color = Ink.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }

/**
 * The lines on the glass, one after the other, for whoever hears the screen. A finger on the glass is not taken by them. Nobody can
 * point at an address without seeing it: each one is an action of the lines in which it stands. So are looking back in the pane, the size and
 * taking a line along, for which the eye has a finger that goes on, and one that stays.
 */
@Composable
private fun RowsForTheEar(terminal: OpenTerminal, glass: Glass, cell: Dots, state: GlassState, visible: Dots, ways: List<CustomAccessibilityAction>, scope: CoroutineScope, openAddress: (WebAddress) -> Unit) {
    val density = LocalDensity.current
    val context = LocalContext.current
    val first = (state.offset.y / cell.y).toInt()
    val last = minOf(glass.rows.size - 1, ((state.offset.y + visible.y) / cell.y).toInt())
    var taken by remember { mutableStateOf<WholeLine?>(null) }
    for (row in first..last) {
        val line = TalkText.clean(glass.rows[row].joinToString("") { if (Pen.Look.HIDDEN in it.pen.looks) " " else it.text }).trim()
        val copies = CustomAccessibilityAction(stringResource(R.string.copy_this_line)) {
            var whole: WholeLine? = null
            scope.copies(state, context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager, line, { terminal.lineOf(row, glass).also { whole = it }.text }) { taken = whole?.takeIf { it.rows > 1 } }; true
        }
        val own = listOf(copies) + ways
        // Compose ends the app at 32 actions on one element. The line that is copied holds the others.
        val addresses = remember(glass, row, own.size) { glass.addressesIn(row).take(31 - own.size) }
        val actions = addresses.zip(namesOf(addresses)) { address, name -> CustomAccessibilityAction(stringResource(R.string.open_host, name)) { openAddress(address); true } } + own
        if (line.isNotEmpty()) Box(
            Modifier.offset { IntOffset(0, (row * cell.y - state.offset.y).roundToInt()) }
                .size(with(density) { visible.x.toDp() }, with(density) { cell.y.toDp() })
                .clearAndSetSemantics { text = AnnotatedString(line); customActions = actions },
        )
    }
    // Above the lines: Android is not told of what another part covers.
    TakenAlong(taken)
}

/** Whoever pastes it expects the row that they heard. When it was more, the ear is told once. */
@Composable
private fun TakenAlong(line: WholeLine?) {
    val words = stringResource(R.string.copied_the_whole_line)
    var isSaid by remember { mutableStateOf(false) }
    LaunchedEffect(line) {
        isSaid = false
        if (line == null) return@LaunchedEffect
        delay(EMPTY_MS)
        isSaid = true
        delay(SAID_MS)
        isSaid = false
    }
    Box(Modifier.testTag("taken-along").size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; if (isSaid) contentDescription = words })
}

/** Long enough to be said, and then the ear does not find it on its way through the rows. */
private const val SAID_MS = 5_000L
/** The same word twice is no change, and then the ear gets nothing the second time. */
private const val EMPTY_MS = 100L

/** Whether somebody reads the screen by ear and finger now. */
@Composable
internal fun isReadAloud(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }
    var isOn by remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isOn = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return isOn
}
