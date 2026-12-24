package io.github.umitkacar.kovanz

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** The three largest steps of Android: 1.5, 1.8 and 2. There words beside each other would stand one letter to a line, as at the sizes for accessibility of an iPhone. */
@Composable @ReadOnlyComposable
internal fun hasLargeLetters(): Boolean = LocalDensity.current.fontScale >= 1.5f

/** For what stands over a page or in a bar: its letters grow no further than [most], so that they leave room for the page. */
@Composable
internal fun LettersUpTo(most: Float, content: @Composable () -> Unit) {
    val here = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides if (here.fontScale <= most) here else Density(here.density, most), content)
}

/** What a bar, a foot or the field of a talk may grow to. */
internal const val BESIDE_THE_PAGE = 1.3f
