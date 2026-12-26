package io.github.umitkacar.kovanz

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.toSize
import androidx.core.view.WindowCompat

/**
 * The ground of a page that ends where the phone's own room begins, at the clock, at a camera or at the line of the gestures, goes on to
 * the edge of the glass. Else a strip of the page behind it stays there. Nothing is moved for it. An edge that has something of ours
 * behind it, as the bar of the sample, stays as it is.
 *
 * [hasLightSigns]: for the outermost of the dark things on a page and for no other. The signs of the phone that lie on it are light.
 */
@Composable
internal fun Modifier.groundToTheEdge(ground: Color, hasLightSigns: Boolean = false): Modifier {
    val glass = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val way = LocalLayoutDirection.current
    // Not the keyboard: nobody sees what lies behind it.
    val own = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    var place by remember { mutableStateOf<Rect?>(null) }
    val strips by remember(glass, density, way, own) {
        derivedStateOf {
            place?.let {
                Strips(
                    strip(it.left, own.getLeft(density, way)), strip(it.top, own.getTop(density)),
                    strip(glass.width - it.right, own.getRight(density, way)), strip(glass.height - it.bottom, own.getBottom(density)),
                )
            }
        }
    }
    if (hasLightSigns && !LocalIsUnder.current) {
        // The clock stands at one end and the battery at the other, the line of the gestures in the middle.
        if (strips?.run { top != null && left != null && right != null } == true) LightSign(isClock = true)
        val middle = glass.width / 2f
        if (strips?.bottom != null && place?.let { it.left < middle && it.right > middle } == true) LightSign(isClock = false)
    }
    return onGloballyPositioned { place = Rect(it.positionInWindow(), it.size.toSize()) }.drawBehind {
        val (left, top, right, bottom) = strips ?: return@drawBehind
        drawRect(ground, Offset(-(left ?: 0f), -(top ?: 0f)), Size(size.width + (left ?: 0f) + (right ?: 0f), size.height + (top ?: 0f) + (bottom ?: 0f)))
    }
}

/** How far each side of a page is from the edge of the glass. Null: more than the phone keeps for itself, so something of ours is there. */
private data class Strips(val left: Float?, val top: Float?, val right: Float?, val bottom: Float?)

private fun strip(gap: Float, own: Int): Float? = gap.takeIf { it <= own + 1 }?.coerceAtLeast(0f)

/** The page before gets its own signs back. */
@Composable
private fun LightSign(isClock: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val signs = WindowCompat.getInsetsController(window, window.decorView)
        val before = if (isClock) signs.isAppearanceLightStatusBars else signs.isAppearanceLightNavigationBars
        fun set(isDark: Boolean) { if (isClock) signs.isAppearanceLightStatusBars = isDark else signs.isAppearanceLightNavigationBars = isDark }
        set(false)
        onDispose { set(before) }
    }
}
