package io.github.umitkacar.kovanz.link

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.settings.SettingsStore
import kotlinx.coroutines.delay

/**
 * A page that can also read its code with the camera. [page] gets the button and puts it where it belongs; while the camera looks,
 * the camera takes the place of the page. [mayScan] is false while something else has to be answered first. Whatever becomes of the
 * camera, the page and its text field stay. [paste] leads to that field.
 */
@Composable
internal fun WithScanner(mayScan: Boolean, found: (String) -> Unit, phoneEye: (Context) -> Eye = ::PhoneEye, paste: (() -> Unit)? = null, page: @Composable (button: @Composable () -> Unit) -> Unit) {
    val context = LocalContext.current
    val kept = rememberSaveableStateHolder()
    var scans by rememberSaveable { mutableStateOf(false) }
    var explains by remember { mutableStateOf(false) }
    var isBroken by remember { mutableStateOf(false) }
    fun isAllowed() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val activity = LocalActivity.current
    val answers = remember(context) { SettingsStore(context) }
    /** Android would ask once more after a no: so after the first no, and after the switch in the settings. */
    fun asksOnceMore() = activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
    /** An answer was no yes. This page says so as long as it stands. */
    var isRefused by remember { mutableStateOf(false) }
    /** Whoever said no is told when the page opens. After the second no Android tells nobody of it: that one the app remembers. */
    fun looksWhetherItIsOff(): Boolean {
        if (isAllowed()) { isRefused = false; if (answers.cameraIsOff) answers.cameraIsOff = false }
        return !isAllowed() && (answers.cameraIsOff || asksOnceMore())
    }
    var isOff by remember { mutableStateOf(looksWhetherItIsOff()) }
    var wasRefusedBefore by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) {
        if (it) scans = true else {
            isRefused = true
            // Whoever only closes the question comes back with a no too, but Android asks them as before: nothing has changed for later.
            if (wasRefusedBefore && !asksOnceMore()) answers.cameraIsOff = true
        }
        isOff = looksWhetherItIsOff()
    }

    // Android can take the right back while the app is away, and then this comes back as it was.
    // The person may have turned it on or off in the settings meanwhile.
    LifecycleResumeEffect(Unit) { isOff = looksWhetherItIsOff(); onPauseOrDispose {} }
    LaunchedEffect(mayScan) { if (!mayScan || !isAllowed()) scans = false; if (!mayScan) explains = false }
    if (scans && mayScan && isAllowed()) {
        ScanPage(remember(context) { phoneEye(context) }, { scans = false }, { scans = false; isBroken = true }) { scans = false; found(it) }
    } else kept.SaveableStateProvider("page") {
        page {
            val hasCamera = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
            val trouble = if (isOff || isRefused) R.string.no_camera_allowed else if (isBroken) R.string.camera_did_not_open else null
            if (hasCamera) HoneyButton(stringResource(if (trouble == R.string.camera_did_not_open) R.string.try_again else R.string.scan_code), mayScan) { isBroken = false; if (isAllowed()) scans = true else explains = true }
            (if (hasCamera) trouble else R.string.no_scanner)?.let {
                Text(stringResource(it), Modifier.testTag("nocamera").semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.textSecondary, fontSize = 13.sp)
            }
            if (hasCamera && trouble != null) {
                if (trouble == R.string.no_camera_allowed) PlainButton(stringResource(R.string.open_the_settings)) { context.opensItsSettings() }
                if (paste != null) PlainButton(stringResource(R.string.paste_the_code_text), paste)
            }
        }
    }
    if (explains && mayScan) BeforeAndroidAsks({ explains = false }) { explains = false; wasRefusedBefore = asksOnceMore(); ask.launch(Manifest.permission.CAMERA) }
}

/** The page of this app in the settings of the phone. Some phones have no such page. */
private fun Context.opensItsSettings() =
    try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
    catch (_: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_SETTINGS)) }

/** The first touch: what the camera is for is said before Android asks, and a no here asks nothing. */
@Composable
private fun BeforeAndroidAsks(close: () -> Unit, go: () -> Unit) {
    val colors = LocalPalette.current
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(go) { Text(stringResource(R.string.go_on), color = colors.honey) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel), color = colors.honey) } },
        title = { Text(stringResource(R.string.scan_code), fontSize = 20.sp) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(stringResource(R.string.camera_only_for_the_code), fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

/** The camera is open only while the person looks at this page: not when it goes, not in the back, and not while another window has the focus and the cover lies here. */
@Composable
private fun ScanPage(eye: Eye, close: () -> Unit, broken: () -> Unit, found: (String) -> Unit) {
    val colors = LocalPalette.current
    val owner = LocalLifecycleOwner.current
    val finds by rememberUpdatedState(found)
    val breaks by rememberUpdatedState(broken)
    val scan = remember(eye) { CodeScan(eye, { finds(it) }) { breaks() } }
    val hasFocus = LocalWindowInfo.current.isWindowFocused
    LifecycleResumeEffect(scan, hasFocus) {
        if (hasFocus) scan.open(owner)
        onPauseOrDispose { scan.close() }
    }
    val turn = scan.turn
    LaunchedEffect(scan, turn) { while (true) { delay(CodeScan.PATIENCE_MS); scan.stillLooks(turn) } }
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.scan_code), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color.Black).nearsBy(scan, eye).testTag("camera")) {
            eye.Picture(Modifier.fillMaxSize())
            // One line at a time: why a code is none of ours counts more than how to hold it.
            Aim(if (scan.fault != null) null else if (eye.reach.endInclusive > 1f) R.string.code_into_the_frame_or_nearer else R.string.code_into_the_frame)
        }
        // The same words as for a text that was pasted, and nothing of what stands in the code.
        scan.fault?.let { Text(stringResource(R.string.not_a_pairing_code, it.name.lowercase().replace('_', ' ')), Modifier.testTag("foreign").semantics { liveRegion = LiveRegionMode.Polite }, colors.coral, fontSize = 16.sp) }
        TextButton(close, Modifier.fillMaxWidth().heightIn(48.dp)) { Text(stringResource(R.string.cancel), color = colors.honey, fontSize = 17.sp) }
    }
}

private const val NEARER = 1.5f

/** Two fingers bring the picture nearer, and an action for whoever has no two fingers for it: the ear and a switch. */
@Composable
private fun Modifier.nearsBy(scan: CodeScan, eye: Eye): Modifier {
    val words = stringResource(R.string.picture_of_the_camera)
    val nearer = stringResource(R.string.nearer)
    val farther = stringResource(R.string.farther)
    val (far, near) = eye.reach.start to eye.reach.endInclusive
    val now = scan.nearness
    val said = String.format(LocalConfiguration.current.locales[0], "%.1f×", now)
    return pointerInput(scan) {
        awaitEachGesture {
            do {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } > 1) { scan.nears(event.calculateZoom()); event.changes.forEach { it.consume() } }
            } while (event.changes.any { it.pressed })
        }
    }.semantics {
        contentDescription = words
        if (near > far) stateDescription = said
        customActions = listOfNotNull(
            CustomAccessibilityAction(nearer) { scan.nears(NEARER); true }.takeIf { now < near }, CustomAccessibilityAction(farther) { scan.nears(1 / NEARER); true }.takeIf { now > far })
    }
}

/** Where the code belongs, over the picture. The reader looks at all of it, so a code beside the frame is read as well. */
@Composable
private fun Aim(@StringRes help: Int?) = Column(Modifier.fillMaxSize()) {
    if (help != null) LettersUpTo(BESIDE_THE_PAGE) {
        Text(stringResource(help), Modifier.testTag("aim").fillMaxWidth().background(Color.Black.copy(alpha = 0.65f)).padding(12.dp, 8.dp), Color.White, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(12.dp), Alignment.Center) {
        // Two lines, a light and a dark one: seen before a white screen and in a dark room.
        Box(Modifier.testTag("frame").size(min(min(maxWidth, maxHeight), 280.dp)).drawBehind {
            for ((color, wide) in listOf(Color.Black to 6.dp.toPx(), Color.White to 3.dp.toPx())) {
                val edge = 3.dp.toPx()
                drawRoundRect(color, Offset(edge, edge), Size(size.width - 2 * edge, size.height - 2 * edge), CornerRadius(18.dp.toPx()), Stroke(wide))
            }
        })
    }
}
