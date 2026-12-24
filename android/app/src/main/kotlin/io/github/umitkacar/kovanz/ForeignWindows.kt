package io.github.umitkacar.kovanz

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.MotionEvent
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import java.util.WeakHashMap

/**
 * While this stands on the screen, no other app draws over its window: neither over the words that a person reads before a yes,
 * nor over the yes. A dialog is a window of its own and needs its own. Android can do it from 12 on; before that see [allowsOnlyInSight].
 */
@Composable
fun NoForeignWindows() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    // Android gives it to every app that names it. Without it this would end the app, and the touches are still looked at.
    if (LocalContext.current.checkSelfPermission(Manifest.permission.HIDE_OVERLAY_WINDOWS) != PackageManager.PERMISSION_GRANTED) return
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        needed[window] = (needed[window] ?: 0) + 1
        window.setHideOverlayWindows(true)
        onDispose {
            val others = (needed[window] ?: 1) - 1
            if (others > 0) { needed[window] = others } else {
                needed.remove(window)
                window.setHideOverlayWindows(false)
            }
        }
    }
}

/** How many places on a window need it free of others: a terminal and the card of a question under it do at the same time. Main thread alone. */
private val needed = WeakHashMap<Window, Int>()

/**
 * For a button that can allow something: a touch does not count while another app's window lies over ours, also when the button
 * itself is free and only the words above it are covered. [covered] says so to the person. A no never needs this.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.allowsOnlyInSight(covered: () -> Unit): Modifier = pointerInteropFilter { touch ->
    if (touch.isCovered && touch.actionMasked == MotionEvent.ACTION_DOWN) covered()
    touch.isCovered
}

/** Hears a touch that no foreign window lies over, wherever it falls, and takes nothing away from what lies under the finger. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.seesTheSightFree(free: () -> Unit): Modifier = pointerInteropFilter { touch ->
    if (!touch.isCovered && touch.actionMasked == MotionEvent.ACTION_DOWN) free()
    false
}

/** Hears a touch that a foreign window lies over, and takes nothing away either: for a place where a finger may also only read. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.seesTheSightCovered(covered: () -> Unit): Modifier = pointerInteropFilter { touch ->
    if (touch.isCovered && touch.actionMasked == MotionEvent.ACTION_DOWN) covered()
    false
}

private val MotionEvent.isCovered: Boolean get() = flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
