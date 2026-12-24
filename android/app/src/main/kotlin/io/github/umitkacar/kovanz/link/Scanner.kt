package io.github.umitkacar.kovanz.link

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R

/**
 * A page that can also read its code with the camera. [page] gets the button and puts it where it belongs; while the camera looks,
 * the camera takes the place of the page. [mayScan] is false while something else has to be answered first. Whatever becomes of the
 * camera, the page and its text field stay.
 */
@Composable
internal fun WithScanner(mayScan: Boolean, found: (String) -> Unit, phoneEye: (Context) -> Eye = ::PhoneEye, page: @Composable (button: @Composable () -> Unit) -> Unit) {
    val context = LocalContext.current
    val kept = rememberSaveableStateHolder()
    var scans by rememberSaveable { mutableStateOf(false) }
    var explains by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<Int?>(null) }
    fun isAllowed() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val ask = rememberLauncherForActivityResult(RequestPermission()) { if (it) scans = true else trouble = R.string.no_camera_allowed }

    // Android can take the right back while the app is away, and then this comes back as it was.
    LaunchedEffect(mayScan) { if (!mayScan || !isAllowed()) scans = false; if (!mayScan) explains = false }
    if (scans && mayScan && isAllowed()) {
        ScanPage(remember(context) { phoneEye(context) }, { scans = false }, { scans = false; trouble = R.string.no_scanner }) { scans = false; found(it) }
    } else kept.SaveableStateProvider("page") {
        page {
            val hasCamera = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
            if (hasCamera) HoneyButton(stringResource(R.string.scan_code), mayScan) { trouble = null; if (isAllowed()) scans = true else explains = true }
            (if (hasCamera) trouble else R.string.no_scanner)?.let {
                Text(stringResource(it), Modifier.testTag("nocamera").semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.textSecondary, fontSize = 13.sp)
            }
        }
    }
    if (explains && mayScan) BeforeAndroidAsks({ explains = false }) { explains = false; ask.launch(Manifest.permission.CAMERA) }
}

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
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.scan_code), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        eye.Picture(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color.Black).testTag("camera"))
        // The same words as for a text that was pasted, and nothing of what stands in the code.
        scan.fault?.let { Text(stringResource(R.string.not_a_pairing_code, it.name.lowercase().replace('_', ' ')), Modifier.testTag("foreign").semantics { liveRegion = LiveRegionMode.Polite }, colors.coral, fontSize = 16.sp) }
        TextButton(close, Modifier.fillMaxWidth().heightIn(48.dp)) { Text(stringResource(R.string.cancel), color = colors.honey, fontSize = 17.sp) }
    }
}
