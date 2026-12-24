package io.github.umitkacar.kovanz.talk

import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.GivenFile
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
    val press = Modifier.combinedClickable(role = Role.Button.takeIf { file.canBeShown }, onLongClickLabel = takesOut, onLongClick = { asks = true }) { if (file.canBeShown) open() }
    Row(
        Modifier.testTag("given").fillMaxWidth().clip(shape).background(colors.cellFill, shape).border(1.dp, colors.cellStroke.copy(alpha = 0.6f), shape)
            .then(press).heightIn(56.dp).padding(16.dp, 12.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        FileSign(file.kind)
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(3.dp)) {
            Text(file.name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(words(file, isLoading, trouble), color = if (trouble == null || isLoading) colors.textSecondary else colors.danger, fontSize = 13.sp)
        }
        if (isLoading) CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics {}, colors.accent, 2.dp)
    }
    if (asks) AlertDialog(
        onDismissRequest = { asks = false },
        confirmButton = { TextButton({ asks = false; takeOut() }) { Text(takesOut, color = colors.danger) } },
        dismissButton = { TextButton({ asks = false }) { Text(stringResource(R.string.cancel), color = colors.honey) } },
        title = { Text(stringResource(R.string.given_take_out_asks), fontSize = 20.sp) }, text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(R.string.given_copy_goes), fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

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
    Column(Modifier.testTag("given-page").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().heightIn(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Sign(R.drawable.ic_back, stringResource(R.string.back), press = close)
            Text(shown.file.name, Modifier.weight(1f).semantics { heading() }, colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Sign(R.drawable.ic_share, stringResource(R.string.share), isOn = !shares && inside != null) {
                shares = true
                isNotShared = false
                scope.launch {
                    try {
                        val place = withContext(Dispatchers.IO) { folder.keep(shown.file, shown.bytes) }
                        if (place == null) isNotShared = true else phone.startActivity(GivenFolder.share(phone, place, shown.file.kind))
                    } finally { shares = false }
                }
            }
        }
        if (isNotShared) Text(stringResource(R.string.given_not_shared), Modifier.testTag("not-shared").fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.padding(16.dp, 8.dp), colors.danger, fontSize = 15.sp, textAlign = TextAlign.Center)
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            when (val read = inside) {
                null -> CircularProgressIndicator(Modifier.testTag("opens"), colors.accent)
                is GivenInside.Leaves -> Leaves(read)
                is GivenInside.Words -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) { Box(Modifier.widthIn(max = 720.dp).padding(16.dp, 12.dp)) { HerWords(read.text) } }
                is GivenInside.Letters -> SelectionContainer {
                    // Only what is on the screen is drawn, of a megabyte too. No address in it can be touched.
                    LazyColumn(Modifier.testTag("letters").fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp)) {
                        items(read.pieces.size) { Text(read.pieces[it], color = colors.textPrimary, fontSize = 14.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace) }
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

/** Pages to read and to enlarge with two fingers or a double tap. A picture is a page too. */
@Composable
private fun Leaves(leaves: GivenInside.Leaves) = BoxWithConstraints(Modifier.testTag("leaves").fillMaxSize().clipToBounds()) {
    val width = constraints.maxWidth
    val list = rememberLazyListState()
    val lens = remember(width) { Lens(width) }
    val near = lens.near
    fun bring(to: Float, at: Offset) {
        val by = lens.bring(to, at)
        if (by != 1f) list.requestScrollToItem(list.firstVisibleItemIndex, ((list.firstVisibleItemScrollOffset + at.y) * by - at.y).roundToInt())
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
            .pointerInput(lens) { detectTapGestures(onDoubleTap = { bring(if (lens.near > 1f) 1f else NEAR, it) }) }
            .scrollable(sideways, Orientation.Horizontal, enabled = near > 1f),
    ) {
        LazyColumn(
            Modifier.fillMaxHeight().wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset(-lens.left.roundToInt(), 0) }.width(with(LocalDensity.current) { (width * near).toDp() }),
            list, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            items(leaves.count) { Leaf(leaves, it, sharp) }
            if (leaves.all > leaves.count) item {
                Text(stringResource(R.string.given_first_pages, leaves.count, leaves.all), Modifier.testTag("first-pages").fillMaxWidth().padding(24.dp), LocalPalette.current.textPrimary, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Leaf(leaves: GivenInside.Leaves, page: Int, width: Int) {
    var drawn by remember(leaves, page) { mutableStateOf<Bitmap?>(null) }
    var isLost by remember(leaves, page) { mutableStateOf(false) }
    LaunchedEffect(leaves, page, width) { leaves.draw(page, width).let { if (it != null) drawn = it else isLost = drawn == null } }
    val words = if (leaves.count == 1) null else stringResource(R.string.given_page_of, page + 1, leaves.count)
    val shape = leaves.shapes[page] ?: A4
    Box(Modifier.testTag("leaf").fillMaxWidth().aspectRatio(shape).background(if (leaves.isPicture) Color.Transparent else Color.White).semantics { if (words != null) contentDescription = words }, Alignment.Center) {
        drawn?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        if (isLost) Text(stringResource(R.string.given_not_opened), Modifier.padding(16.dp), Color.Black, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}
