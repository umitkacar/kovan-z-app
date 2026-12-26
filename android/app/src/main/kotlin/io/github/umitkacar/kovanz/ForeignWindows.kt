package io.github.umitkacar.kovanz

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.MotionEvent
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.layout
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
    val window = windowHere() ?: return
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

/** The one that this page is drawn in. A dialog has its own. */
@Composable
internal fun windowHere(): Window? = (LocalView.current.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window

/** How many places on a window need it free of others: a terminal and the card of a question under it do at the same time. Main thread alone. */
private val needed = WeakHashMap<Window, Int>()

/** [NoForeignWindows] really holds here: not on an older Android, and not where it was refused. */
internal val Window.isFreeOfOthers: Boolean get() = (needed[this] ?: 0) > 0

/** Why a button that can allow something did not take a touch or a key. */
enum class NotAllowed(@param:StringRes val words: Int) {
    COVERED(R.string.another_app_draws_over),
    /** Other windows cannot be kept away here, and a key does not say whether one is there. */
    ONLY_BY_TOUCH(R.string.only_a_touch_does_it),
    /** Nobody went to the button with a key, or only just now. */
    NOT_CHOSEN(R.string.go_to_the_button_first),
}

/**
 * For a button that can allow something: a touch does not count while another app's window lies over ours, also when the button
 * itself is free and only the words above it are covered. For a key see [ChosenByKey]. [held] says to the person why nothing happened,
 * and hears null when a key was taken. A no never needs this.
 */
fun Modifier.allowsOnlyInSight(held: (NotAllowed?) -> Unit): Modifier = composed {
    Modifier.looksAtTouches { touch ->
        if (touch.isCovered && touch.actionMasked == MotionEvent.ACTION_DOWN) held(NotAllowed.COVERED)
        touch.isCovered
    }.then(ChosenByKey(windowHere(), held))
}

/** Hears a touch that no foreign window lies over, wherever it falls, and takes nothing away from what lies under the finger. */
fun Modifier.seesTheSightFree(free: () -> Unit): Modifier = looksAtTouches { touch ->
    if (!touch.isCovered && touch.actionMasked == MotionEvent.ACTION_DOWN) free()
    false
}

/** Hears a touch that a foreign window lies over, and takes nothing away either: for a place where a finger may also only read. */
fun Modifier.seesTheSightCovered(covered: () -> Unit): Modifier = looksAtTouches { touch ->
    if (touch.isCovered && touch.actionMasked == MotionEvent.ACTION_DOWN) covered()
    false
}

/**
 * The filter of Compose remembers the next layout inside of it, once, and asks it at every touch. A button that is pale has a layer there,
 * and loses it when it counts: the next touch would end the app. So the filter brings a layout of its own, which always stays.
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.looksAtTouches(takes: (MotionEvent) -> Boolean): Modifier = pointerInteropFilter(onTouchEvent = takes).layout { inside, room ->
    val placed = inside.measure(room)
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

private val MotionEvent.isCovered: Boolean get() = flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
