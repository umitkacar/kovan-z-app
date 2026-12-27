package io.github.umitkacar.kovanz.talk

import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.KeepsItsEnd
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OneLine
import io.github.umitkacar.kovanz.OpensAddress
import io.github.umitkacar.kovanz.PageKeys
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Turns
import io.github.umitkacar.kovanz.Waiting
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.namesOf
import io.github.umitkacar.kovanz.terminal.isReadAloud
import io.github.umitkacar.kovanz.turnsPages
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A file that she has given: a card in the talk (GivenCard of the iPhone app). Nothing of it is on the phone before the tap. A long press takes it out. */
@Composable
internal fun GivenCard(file: GivenFile, isLoading: Boolean, trouble: GivenShelf.Trouble?, open: () -> Unit, takeOut: () -> Unit) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(18.dp)
    var asks by remember { mutableStateOf(false) }
    val takesOut = stringResource(R.string.given_take_out)
    // One that cannot be shown has nothing to open, and says so. It can still be taken out.
    val hint = stringResource(R.string.touch_take_out_of_the_talk)
    val press = if (file.canBeShown) Modifier.combinedClickable(role = Role.Button, onLongClickLabel = hint, onLongClick = { asks = true }, onClick = open) else Modifier.onlyHeld(hint) { asks = true }
    Row(
        Modifier.testTag("given").fillMaxWidth().clip(shape).background(colors.cellFill, shape).border(1.dp, colors.cellStroke.copy(alpha = 0.6f), shape)
            .then(press).heightIn(56.dp).padding(16.dp, 12.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        FileSign(file.kind)
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(3.dp)) {
            KeepsItsEnd(file.name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(words(file, isLoading, trouble), color = if (trouble == null || isLoading) colors.textSecondary else colors.danger, fontSize = 13.sp)
        }
        if (isLoading) CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics {}, colors.honey, 2.dp)
    }
    WhenLeft { asks = false }
    if (asks) AskingWindow(
        onDismissRequest = { asks = false },
        yes = { LateYes({ asks = false; takeOut() }) { Text(takesOut, color = colors.danger) } },
        no = { TextButton({ asks = false }) { Text(stringResource(R.string.cancel), color = colors.honey) } },
        title = { Text(stringResource(R.string.given_take_out_asks), fontSize = 20.sp) }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(R.string.given_copy_goes), fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

/** A finger or a key that stays, and a tap is not offered to anybody: it would do nothing. */
@Composable
private fun Modifier.onlyHeld(words: String, act: () -> Unit): Modifier {
    val acts by rememberUpdatedState(act)
    val haptics = LocalHapticFeedback.current
    val stands = remember { MutableInteractionSource() }
    return semantics(mergeDescendants = true) { onLongClick(words) { acts(); true } }
        .pointerInput(Unit) { detectTapGestures(onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); acts() }) }
        // The first repeat comes when the key has been held as long as a finger.
        .onKeyEvent { event -> (event.key in ENTERS && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 1).also { if (it) acts() } }
        .indication(stands, LocalIndication.current).focusable(interactionSource = stands)
}

private val ENTERS = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)

@Composable
private fun words(file: GivenFile, isLoading: Boolean, trouble: GivenShelf.Trouble?): String = when {
    isLoading -> stringResource(R.string.given_loading)
    trouble == GivenShelf.Trouble.GONE -> stringResource(R.string.given_gone)
    trouble == GivenShelf.Trouble.BUSY -> stringResource(R.string.file_busy)
    trouble == GivenShelf.Trouble.BROKEN -> stringResource(R.string.file_not_whole)
    trouble == GivenShelf.Trouble.NO_ANSWER -> stringResource(R.string.computer_does_not_answer)
    !file.canBeShown -> stringResource(R.string.cannot_be_shown)
    trouble == GivenShelf.Trouble.NOT_SHOWN -> stringResource(R.string.file_too_large)
    else -> Formatter.formatShortFileSize(LocalContext.current, file.size) + " · " + stringResource(R.string.given_tap_to_open)
}

/** One file of hers (GivenPage of the iPhone app). It is a page of the app and no window over it, so the door covers it like every other page. */
@Composable
internal fun GivenPage(shown: GivenShelf.Shown, folder: GivenFolder = GivenFolder(LocalContext.current), close: () -> Unit) {
    BackHandler(onBack = close)
    val colors = LocalPalette.current
    val phone = LocalContext.current
    val scope = rememberCoroutineScope()
    var inside by remember(shown) { mutableStateOf<GivenInside?>(null) }
    var isNotShared by remember(shown) { mutableStateOf(false) }
    var shares by remember(shown) { mutableStateOf(false) }
    LaunchedEffect(shown) { inside = GivenInside.of(shown, folder, phone) }
    DisposableEffect(inside) { val read = inside; onDispose { (read as? GivenInside.Leaves)?.close() } }
    val pages = remember { PageKeys() }
    fun share() {
        shares = true
        isNotShared = false
        scope.launch {
            try {
                val place = withContext(Dispatchers.IO) { folder.keep(shown.file, shown.bytes) }
                if (place == null) isNotShared = true else phone.startActivity(GivenFolder.share(phone, place, shown.file.kind))
            } finally { shares = false }
        }
    }
    val canShare = !shares && inside != null
    val copy = stringResource(R.string.copy)
    var isCopied by remember(shown) { mutableStateOf(false) }
    var isTooLong by remember(shown) { mutableStateOf(false) }
    LaunchedEffect(isCopied) { if (isCopied) { delay(2000); isCopied = false } }
    Column(Modifier.testTag("given-page").turnsPages(pages).fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().heightIn(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Sign(R.drawable.ic_back, stringResource(R.string.back), press = close)
            OneLine(shown.file.name, Modifier.weight(1f).semantics { heading() }, colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            val isText = inside is GivenInside.Words || inside is GivenInside.Letters
            if (isText) Sign(if (isCopied) R.drawable.ic_check else R.drawable.ic_copy, if (isCopied) stringResource(R.string.copied) else copy) {
                val all = GivenInside.toCopy(shown.bytes)
                if (all == null) isTooLong = true else { phone.copies(copy, all); isCopied = true }
            }
            Sign(R.drawable.ic_share, stringResource(R.string.share), isOn = canShare) { share() }
        }
        if (isNotShared) Text(stringResource(R.string.given_not_shared), Modifier.testTag("not-shared").fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.padding(16.dp, 8.dp), colors.danger, fontSize = 15.sp, textAlign = TextAlign.Center)
        if (isTooLong) InsteadShare(R.string.given_too_long_to_copy, Modifier, if (canShare) ({ share() }) else null) { isTooLong = false }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            when (val read = inside) {
                null -> Waiting(stringResource(R.string.opening_the_file), Modifier.testTag("opens"))
                is GivenInside.Leaves -> Leaves(read, shown.file.name, pages, if (canShare) ({ share() }) else null)
                is GivenInside.Words -> {
                    val page = rememberScrollState()
                    pages.Turns(page)
                    Box(Modifier.fillMaxSize().verticalScroll(page), Alignment.TopCenter) { Box(Modifier.widthIn(max = 720.dp).padding(16.dp, 12.dp)) { HerWords(read.text) } }
                }
                is GivenInside.Letters -> {
                    val list = rememberLazyListState()
                    pages.Turns(list)
                    // Only what is on the screen is drawn, of a megabyte too. No address in it can be touched.
                    SelectionContainer {
                        LazyColumn(Modifier.testTag("letters").fillMaxSize(), list, PaddingValues(16.dp, 12.dp)) {
                            items(read.pieces.size) { Text(read.pieces[it], color = colors.textPrimary, fontSize = 14.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace) }
                        }
                    }
                }
                GivenInside.Nothing -> Text(stringResource(R.string.given_not_opened), Modifier.padding(32.dp), colors.textPrimary, fontSize = 17.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Sign(sign: Int, words: String, isOn: Boolean = true, press: () -> Unit) = Box(Modifier.size(48.dp).clickable(isOn, role = Role.Button, onClick = press).semantics { contentDescription = words }, Alignment.Center) {
    Icon(painterResource(sign), null, Modifier.size(20.dp), LocalPalette.current.textPrimary)
}

private const val NEAR = 2.5f
/** So much with each action. */
private const val STEP = 1.5f
private const val A4 = 1f / 1.414f

/** How near a page is, and how far it is pushed to the left, on a glass that is [width] wide. */
internal class Lens(private val width: Int) {
    var near by mutableFloatStateOf(1f); private set
    var left by mutableFloatStateOf(0f); private set
    private fun within(left: Float) = left.coerceIn(0f, width * (near - 1))

    fun push(by: Float) { left = within(left + by) }

    /** The point [at], between the fingers, stays where it is. Gives back how many times larger the page has become. */
    fun bring(to: Float, at: Offset): Float {
        // Set and not multiplied: a hair under 1 would leave no room between the two edges.
        val next = to.coerceIn(1f, NEAREST)
        val by = next / near
        near = next
        left = within((left + at.x) * by - at.x)
        return by
    }

    private companion object { const val NEAREST = 5f }
}

/**
 * Pages to read and to enlarge with two fingers or a double tap. A picture is a page too. A tap on an address asks whether to open it, and
 * a finger that stays marks the word under it.
 */
@Composable
internal fun Leaves(leaves: GivenInside.Leaves, name: String, pages: PageKeys? = null, share: (() -> Unit)? = null) = BoxWithConstraints(Modifier.testTag("leaves").fillMaxSize().clipToBounds()) {
    val width = constraints.maxWidth
    val middle = Offset(width / 2f, constraints.maxHeight / 2f)
    val list = rememberLazyListState()
    pages?.Turns(list)
    val lens = remember(width) { Lens(width) }
    val near = lens.near
    fun bring(to: Float, at: Offset) {
        val by = lens.bring(to, at)
        if (by != 1f) list.requestScrollToItem(list.firstVisibleItemIndex, ((list.firstVisibleItemScrollOffset + at.y) * by - at.y).roundToInt())
    }
    val touched = rememberTouched(leaves)
    val reach = with(LocalDensity.current) { REACH.toPx() }
    /** The page under the finger, and which part of it. */
    fun part(at: Offset): Pair<Int, Offset>? {
        val leaf = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index < leaves.count && at.y >= it.offset && at.y < it.offset + it.size } ?: return null
        return leaf.index to Offset((at.x + lens.left) / (width * lens.near), (at.y - leaf.offset) / leaf.size)
    }
    fun taps(at: Offset) { part(at)?.let { (page, spot) -> touched.tap(page, spot, reach / (width * lens.near)) } ?: touched.unmark() }
    fun holds(at: Offset) { part(at)?.let { (page, spot) -> touched.hold(page, spot) } }
    // For whoever has no two fingers for it.
    val larger = stringResource(R.string.larger)
    val smaller = stringResource(R.string.smaller)
    val sizes = remember(lens, middle, larger, smaller) {
        listOf(CustomAccessibilityAction(larger) { bring(lens.near * STEP, middle); true }, CustomAccessibilityAction(smaller) { bring(lens.near / STEP, middle); true })
    }
    // Sharp again once the fingers rest.
    var sharp by remember { mutableIntStateOf(width) }
    LaunchedEffect(near, width) { delay(200); sharp = (width * near).roundToInt() }
    val sideways = rememberScrollableState { by -> val before = lens.left; lens.push(-by); before - lens.left }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(lens) {
                awaitEachGesture {
                    do {
                        // Before the list sees them: two fingers enlarge and move no list.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } > 1) {
                            val at = event.calculateCentroid()
                            if (at != Offset.Unspecified) bring(lens.near * event.calculateZoom(), at)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            // All touches in one: a second one that listens on a page would take the double tap away from this.
            .pointerInput(lens, touched) {
                detectTapGestures({ bring(if (lens.near > 1f) 1f else NEAR, it) }, if (leaves.isPicture) null else ({ holds(it) }), onTap = if (leaves.isPicture) null else ({ taps(it) }))
            }
            .scrollable(sideways, Orientation.Horizontal, enabled = near > 1f),
    ) {
        LazyColumn(
            Modifier.fillMaxHeight().wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset(-lens.left.roundToInt(), 0) }.width(with(LocalDensity.current) { (width * near).toDp() }),
            list, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            items(leaves.count) { Leaf(leaves, name, it, sharp, sizes, touched) }
            if (leaves.all > leaves.count) item {
                Text(stringResource(R.string.given_first_pages, leaves.count, leaves.all), Modifier.testTag("first-pages").fillMaxWidth().padding(24.dp), LocalPalette.current.textPrimary, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
        }
    }
    val foot = Modifier.align(Alignment.BottomCenter)
    touched.marking?.let { CopiesTheMarked(it, foot) } ?: touched.sentence?.let { InsteadShare(it, foot, share) { touched.hushes() } }
    BackHandler(touched.marking != null) { touched.unmark() }
    touched.address?.let { OpensAddress(it) { touched.address = null } }
}

/** A finger is broad, and a line of a page is thin on a phone. */
private val REACH = 16.dp

@Composable
private fun Leaf(leaves: GivenInside.Leaves, name: String, page: Int, width: Int, sizes: List<CustomAccessibilityAction>, touched: Touched) {
    var drawn by remember(leaves, page) { mutableStateOf<Bitmap?>(null) }
    var isLost by remember(leaves, page) { mutableStateOf(false) }
    LaunchedEffect(leaves, page, width) { leaves.draw(page, width).let { if (it != null) drawn = it else isLost = drawn == null } }
    // Nobody else needs them, and to read them costs the phone something.
    val isHeard = isReadAloud()
    var said by remember(leaves, page) { mutableStateOf<String?>(null) }
    var addresses by remember(leaves, page) { mutableStateOf(emptyList<WebAddress>()) }
    LaunchedEffect(leaves, page, isHeard) {
        if (!isHeard || said != null || leaves.isPicture) return@LaunchedEffect
        said = leaves.words(page)
        addresses = leaves.addresses(page)
        touched.isHeard()
    }
    val opens = addresses.zip(namesOf(addresses)) { address, host -> CustomAccessibilityAction(stringResource(R.string.open_host, host)) { touched.address = address; true } }
    val copies = said?.let { copying(it) }
    val words = if (leaves.count == 1) name else stringResource(R.string.given_page_of, page + 1, leaves.count)
    val shape = leaves.shapes[page] ?: A4
    Box(Modifier.testTag("leaf").fillMaxWidth().aspectRatio(shape).background(if (leaves.isPicture) Color.Transparent else Color.White).semantics { contentDescription = words; customActions = opens + listOfNotNull(copies) + sizes }, Alignment.Center) {
        drawn?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        // Behind the name of the page, and a text of its own: the ear goes through it by lines and words.
        said?.let { all -> Box(Modifier.testTag("said").fillMaxSize().clearAndSetSemantics { text = AnnotatedString(all) }) }
        touched.marking?.takeIf { it.page == page }?.let { MarkedOnThePage(it) { wish -> touched.wants(wish) } }
        if (isLost) Text(stringResource(R.string.given_not_opened), Modifier.padding(16.dp), Color.Black, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}
