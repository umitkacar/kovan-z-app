package io.github.umitkacar.kovanz

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/** A phone on its side has few rows, and the terminal gets them all. A tablet on its side has enough for everything. */
@Composable @ReadOnlyComposable
internal fun isOnItsSide(): Boolean = LocalConfiguration.current.run { screenWidthDp > screenHeightDp && screenHeightDp < LOW }

/**
 * A glass with room for two: the hive stays at the left, and the agent who was opened has the rest. It is the room of the app that
 * decides and not the device: a tablet that shares its glass with another app gets the pages of the phone. A phone on its side is wide
 * too, but low: there the terminal needs every row.
 */
@Composable @ReadOnlyComposable
internal fun isWide(): Boolean = LocalConfiguration.current.run { screenWidthDp >= 720 && screenHeightDp >= LOW }

/** A phone on its side: what stands at the foot of a page would leave nothing of the page. */
@Composable @ReadOnlyComposable
internal fun isLow(): Boolean = LocalConfiguration.current.screenHeightDp < LOW

private const val LOW = 480

/**
 * Somebody types, and the keyboard leaves room for the field and little else, as on a phone on its side. Then the head of a page, its
 * tabs and its notes go away until the keyboard is closed. The way back goes with them: the phone's own Back closes the keyboard first.
 * On purpose not as on the iPhone, where bar and tabs stay.
 */
@Composable
internal fun isShortOfRoom(): Boolean {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    // The whole window, as the keyboard is measured from its lower edge: before Android 15 the height of the configuration leaves out clock and bar.
    val height = LocalWindowInfo.current.containerSize.height
    // It moves in many steps. Only the one that changes the answer draws the page anew.
    val isShort by remember(keyboard, density, height) { derivedStateOf { keyboard.getBottom(density).let { it > 0 && (height - it) / density.density < SHORT } } }
    return isShort
}

/** With the clock, a head and two tabs a field still has two lines in so much. */
private const val SHORT = 240

/** The hive at the left of her page. While it [isThere] her page does not lie over it, and there is no way back to show. Else her page has the glass alone, and the way back brings the hive. */
internal class HiveBeside(val isThere: Boolean, val turns: () -> Unit)

/** Null: a glass without room for two. */
internal val LocalHiveBeside = compositionLocalOf<HiveBeside?> { null }
