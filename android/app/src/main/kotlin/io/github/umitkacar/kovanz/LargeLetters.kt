package io.github.umitkacar.kovanz

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** The three largest steps of Android: 1.5, 1.8 and 2. There words beside each other would stand one letter to a line, as at the sizes for accessibility of an iPhone. */
@Composable @ReadOnlyComposable
internal fun hasLargeLetters(): Boolean = LocalDensity.current.fontScale >= 1.5f

/** What stands before words: beside them, and with large letters above them, for those need the whole width of a small phone. */
@Composable
internal fun BeforeWords(sign: @Composable () -> Unit, modifier: Modifier = Modifier, words: @Composable (Modifier) -> Unit) {
    if (hasLargeLetters()) Column(modifier, Arrangement.spacedBy(8.dp)) { sign(); words(Modifier.fillMaxWidth()) }
    else Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { sign(); words(Modifier.weight(1f)) }
}

/** A name or a place that has one line, and loses its middle when it is too long. With large letters that would be nearly all of it: there it has more lines. */
@Composable
internal fun OneLine(words: String, modifier: Modifier = Modifier, color: Color, fontSize: TextUnit, fontWeight: FontWeight? = null, textAlign: TextAlign? = null) {
    val isLarge = hasLargeLetters()
    Text(words, modifier, color, fontSize = fontSize, fontWeight = fontWeight, textAlign = textAlign, maxLines = if (isLarge) 6 else 1, overflow = if (isLarge) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis)
}

/**
 * The name of a file on two lines, with large letters on [large]. What has no room is left out before its end: the end tells what kind of file it is,
 * and which of several. The ear gets all of it. [end]: so many letters at the end are always there.
 */
@Composable
internal fun KeepsItsEnd(name: String, modifier: Modifier = Modifier, color: Color, fontSize: TextUnit, fontWeight: FontWeight? = null, textAlign: TextAlign? = null, lines: Int = 2, end: Int = 12, lineHeight: TextUnit = TextUnit.Unspecified, large: Int = 6) {
    val isLarge = hasLargeLetters()
    var kept by remember(name, isLarge, LocalConfiguration.current.screenWidthDp) { mutableIntStateOf(name.length) }
    val shown = if (kept >= name.length) name else name.take(kept).dropLastWhile { it.isHighSurrogate() } + "…" + name.takeLast(end).dropWhile { it.isLowSurrogate() }
    Text(
        shown, modifier.semantics { contentDescription = name }, color, fontSize = fontSize, fontWeight = fontWeight, textAlign = textAlign, lineHeight = lineHeight, maxLines = if (isLarge) large else lines, overflow = TextOverflow.Clip,
        onTextLayout = { if (it.hasVisualOverflow && kept > 1) kept = (minOf(kept, it.getLineEnd(it.lineCount - 1, visibleEnd = true)) - if (shown === name) end + 1 else 1).coerceAtLeast(1) },
    )
}

/** The name of a file on one line, which loses its middle. With large letters that would be nearly all of it: there it has [large], and [KeepsItsEnd]. */
@Composable
internal fun NameOfAFile(name: String, modifier: Modifier = Modifier, color: Color, fontSize: TextUnit, large: Int = 6) =
    if (hasLargeLetters()) KeepsItsEnd(name, modifier, color, fontSize, large = large) else Text(name, modifier, color, fontSize = fontSize, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)

/** For what stands over a page or in a bar: its letters grow no further than [most], so that they leave room for the page. */
@Composable
internal fun LettersUpTo(most: Float, content: @Composable () -> Unit) {
    val here = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides if (here.fontScale <= most) here else Density(here.density, most), content)
}

/** What a bar, a foot or the field of a talk may grow to. */
internal const val BESIDE_THE_PAGE = 1.3f
