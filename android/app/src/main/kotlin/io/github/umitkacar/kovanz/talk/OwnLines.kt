package io.github.umitkacar.kovanz.talk

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.isSpecified

/**
 * A text of which no line lies on another. Marks and some letters are drawn far beyond their line, and what stands beside it could not be
 * read any more. The text stays one, for the ear, for a copy and for every place in it: only its lines are drawn one by one, each within its own place.
 * In a SelectionContainer the mark of what is chosen would not be seen.
 */
@Composable
internal fun OwnLines(text: AnnotatedString, modifier: Modifier = Modifier, style: TextStyle, softWrap: Boolean = true, isLaidOut: (TextLayoutResult) -> Unit = {}) {
    val whole = LocalTextStyle.current.merge(style)
    val isHigh = remember(text) { text.any { it.isHigh } }
    if (!isHigh) return Text(text, modifier, softWrap = softWrap, onTextLayout = isLaidOut, style = whole)
    val measurer = rememberTextMeasurer(cacheSize = 0)
    // Another colour alone lays nothing out anew, so it does not come from there.
    var laidOut by remember { mutableStateOf<TextLayoutResult?>(null) }
    val drawn = Modifier.drawWithCache {
        val lines = laidOut?.let { own(it, measurer) }
        onDrawWithContent {
            if (lines == null) drawContent()
            else for (line in lines) clipRect(top = line.top, bottom = line.bottom) { drawText(line.words, whole.color, line.at) }
        }
    }
    Text(text, modifier.then(drawn), softWrap = softWrap, onTextLayout = { laidOut = it; isLaidOut(it) }, style = whole.withRoom())
}

/** Latin letters keep to their line, and so do the signs beside them: dashes, arrows, frames. */
private val Char.isHigh get() = this >= '\u0300' && (this !in '\u2000'..'\u2bff' || category in MARKS)
private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)

/** The letters of some scripts need more than the line of a Latin one, and a few of them more than that: each line has at least what its letters ask for. The room stands above and below, also of the first line and the last. */
private fun TextStyle.withRoom() = copy(
    lineHeight = if (lineHeight.isSpecified && lineHeight.value > fontSize.value * ROOM) lineHeight else fontSize * ROOM,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None, LineHeightStyle.Mode.PerLine),
)
private const val ROOM = 1.8f

private class OwnLine(val words: TextLayoutResult, val at: Offset, val top: Float, val bottom: Float)

private fun own(text: TextLayoutResult, measurer: TextMeasurer): List<OwnLine> = (0 until text.lineCount).mapNotNull { n ->
    val from = text.getLineStart(n)
    val words = text.layoutInput.text.subSequence(from, text.getLineEnd(n, visibleEnd = true))
    if (words.isBlank()) return@mapNotNull null
    val direction = if (text.getParagraphDirection(from) == ResolvedTextDirection.Rtl) TextDirection.Rtl else TextDirection.Ltr
    val line = measurer.measure(words, text.layoutInput.style.copy(textDirection = direction), softWrap = false, maxLines = 1)
    OwnLine(line, Offset(text.getLineLeft(n), text.getLineBaseline(n) - line.firstBaseline), text.getLineTop(n), text.getLineBottom(n))
}
