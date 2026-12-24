package io.github.umitkacar.kovanz

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration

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

private const val LOW = 480

/** Her page stands beside the hive and does not lie over it, so there is no way back to show. */
internal val LocalIsBesideTheHive = staticCompositionLocalOf { false }
