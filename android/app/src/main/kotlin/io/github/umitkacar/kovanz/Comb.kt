package io.github.umitkacar.kovanz

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Where the cells of a pointy-top honeycomb in offset rows lie: for the cells themselves and for the bees over them. */
internal class CombMap(private val columns: Int, width: Float) {
    val cellWidth = width / (columns + 0.5f)
    val cellHeight = cellWidth * 2 / sqrt(3f)
    fun middle(index: Int): Offset {
        val row = index / columns
        return Offset(cellWidth * (index % columns + 0.5f) + if (row % 2 == 1) cellWidth / 2 else 0f, cellHeight * (0.5f + row * 0.75f))
    }
    fun height(count: Int): Float = if (count == 0) 0f else cellHeight * (1 + (count - 1) / columns * 0.75f)
}

/**
 * How many cells stand beside each other in a comb of this [width]: three where the words in them have the size that the person reads, else two
 * larger ones. So a narrow glass has two, and so has a wider one with large letters.
 */
internal fun Density.combColumns(width: Float): Int = if (highestWord(CombMap(3, width).cellHeight * PART) >= STATE.toPx()) 3 else 2

/** A cell leaves a narrow gap to the next one. */
private const val PART = 0.95f
/**
 * The letters of a line in a cell of this [height]: three lines have room between her bee and the lower corner. With this share a glass of 360 dp,
 * as very many phones have it, still has three cells beside each other.
 */
private fun highestWord(height: Float) = height * 0.1075f
private val NAME = 12.sp
private val STATE = 11.sp
/** Below this nobody reads a word, however little room there is. */
private val LEAST = 11.dp

/** A cell for every agent. */
@Composable
internal fun Honeycomb(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { cells, constraints ->
        val width = constraints.maxWidth.toFloat()
        val map = CombMap(combColumns(width), width)
        val size = Constraints.fixed((map.cellWidth * PART).roundToInt(), (map.cellHeight * PART).roundToInt())
        val placed = cells.map { it.measure(size) }
        layout(constraints.maxWidth, map.height(placed.size).roundToInt()) {
            placed.forEachIndexed { i, cell -> map.middle(i).let { cell.placeRelative((it.x - map.cellWidth * 0.475f).roundToInt(), (it.y - map.cellHeight * 0.475f).roundToInt()) } }
        }
    }
}

/**
 * One cell: her bee, her name, how she is, and what she works on. [spoken] is all of it for whoever hears the page. Without a
 * [picture] nobody is in it, and it is pale. A cell that leads somewhere takes the touch inside its six sides alone: the corners of two cells lie over each other.
 */
@Composable
internal fun CombCell(
    name: String, state: String, task: String, spoken: String, tone: Color, calls: Boolean, @DrawableRes picture: Int?, hasHoney: Boolean,
    /** Something of hers was not seen yet. */ isUnseen: Boolean = false, open: (() -> Unit)? = null,
    /** False: her bee and the words are laid over the cells, because she moves. */ isWhole: Boolean = true, /** Her page stands beside the comb. */ isOpen: Boolean = false,
) {
    val colors = LocalPalette.current
    val shape = remember { Hexagon(10.dp) }
    val light = if (picture == null) 0.5f else 1f
    BoxWithConstraints(
        Modifier.testTag("cell").clearAndSetSemantics { contentDescription = spoken; if (isOpen) selected = true; if (open != null) { role = Role.Button; onClick { open(); true } } }
            .then(if (open == null) Modifier else Modifier.clip(shape).clickable(null, colors.marks(shape), role = Role.Button, onClick = open))
            // Lit from above; the light ends where the words begin, because they need the plain colour.
            .background(Brush.verticalGradient(0f to (if (picture == null) colors.cellFill else colors.cellLight).copy(alpha = light), 0.42f to colors.cellFill.copy(alpha = light)), shape)
            .background(Brush.verticalGradient(0f to tone.copy(alpha = if (calls) 0.45f else 0f), 0.42f to tone.copy(alpha = 0f)), shape)
            .border(if (calls) 2.5.dp else 1.2.dp, tone.copy(alpha = if (calls) 1f else 0.55f * light), shape),
        contentAlignment = Alignment.TopCenter,
    ) {
        // The line of an open row in the list, here at the foot of the cell: below her words, where the six sides still leave it room. The border says how she is, and a colour alone says nothing to everybody.
        if (isOpen) Box(Modifier.testTag("open").offset(y = maxHeight * 0.84f).size(maxWidth * 0.3f, 4.dp).background(colors.honey, CircleShape))
        if (!isWhole) return@BoxWithConstraints
        val side = maxWidth * 0.5f
        // The middle of her body lies above the words, a little over a fifth of the cell from its top.
        val bee = Modifier.offset(y = maxHeight * 0.235f - side * 0.61f).size(side)
        if (picture != null) Image(painterResource(picture), null, bee)
        if (picture != null && hasHoney) Image(painterResource(R.drawable.load), null, bee)
        CellWords(name, state, task, tone, isEmpty = picture == null, isUnseen, Color.Transparent)
    }
}

/** The words of a cell. [plate] is the colour right behind each of them: a dark bee that passes under dark words must not make them hard to read. */
@Composable
internal fun BoxWithConstraintsScope.CellWords(name: String, state: String, task: String, tone: Color, isEmpty: Boolean, isUnseen: Boolean, plate: Color) {
    val colors = LocalPalette.current
    val width = maxWidth
    val line = with(LocalDensity.current) { highestWord(maxHeight.toPx()).toDp() }
    Column(Modifier.fillMaxSize().padding(top = maxHeight * 0.40f), horizontalAlignment = Alignment.CenterHorizontally) {
        Word(name, if (isEmpty) colors.textSecondary else colors.textPrimary, NAME, line, Modifier.padding(horizontal = width * 0.05f).background(plate), FontWeight.SemiBold, cut = TextOverflow.MiddleEllipsis)
        Row(Modifier.padding(horizontal = width * 0.08f).background(plate), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            if (isUnseen) Box(Modifier.testTag("unseen").size(6.dp).background(colors.honey, CircleShape))
            Word(state, tone, STATE, line, Modifier.weight(1f, fill = false), FontWeight.SemiBold, FontFamily.Monospace)
        }
        Word(task, colors.textSecondary, STATE, line, Modifier.padding(horizontal = width * 0.14f).background(plate))
    }
}

/** One line in a cell, as high as its place there: smaller when it does not fit, but never too small to read. What is too long even then is cut. */
@Composable
private fun Word(text: String, color: Color, size: TextUnit, highest: Dp, modifier: Modifier, weight: FontWeight? = null, family: FontFamily? = null, /** Where a word that is too long is cut. */ cut: TextOverflow = TextOverflow.Ellipsis) {
    val (least, most) = with(LocalDensity.current) { LEAST.toPx().let { it.toSp() to minOf(size.toPx(), highest.toPx()).coerceAtLeast(it).toSp() } }
    BasicText(
        text, modifier, TextStyle(color, most, weight, fontFamily = family, textAlign = TextAlign.Center),
        overflow = cut, maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = least, maxFontSize = most, stepSize = 0.5.sp),
    )
}
