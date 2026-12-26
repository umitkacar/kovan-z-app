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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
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

/** For a person who reads large letters the cells are larger too. */
@Composable
internal fun combColumns(): Int = if (LocalDensity.current.fontScale > 1.3f) 2 else 3

/** A cell for every agent. */
@Composable
internal fun Honeycomb(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val columns = combColumns()
    Layout(content, modifier.fillMaxWidth()) { cells, constraints ->
        val map = CombMap(columns, constraints.maxWidth.toFloat())
        val size = Constraints.fixed((map.cellWidth * 0.95f).roundToInt(), (map.cellHeight * 0.95f).roundToInt())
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
    /** False: her bee and the words are laid over the cells, because she moves. */ isWhole: Boolean = true,
) {
    val colors = LocalPalette.current
    val shape = remember { Hexagon(10.dp) }
    val light = if (picture == null) 0.5f else 1f
    BoxWithConstraints(
        Modifier.testTag("cell").clearAndSetSemantics { contentDescription = spoken; if (open != null) { role = Role.Button; onClick { open(); true } } }
            .then(if (open == null) Modifier else Modifier.clip(shape).clickable(null, colors.marks(shape), role = Role.Button, onClick = open))
            // Lit from above; the light ends where the words begin, because they need the plain colour.
            .background(Brush.verticalGradient(0f to (if (picture == null) colors.cellFill else colors.cellLight).copy(alpha = light), 0.42f to colors.cellFill.copy(alpha = light)), shape)
            .background(Brush.verticalGradient(0f to tone.copy(alpha = if (calls) 0.45f else 0f), 0.42f to tone.copy(alpha = 0f)), shape)
            .border(if (calls) 2.5.dp else 1.2.dp, tone.copy(alpha = if (calls) 1f else 0.55f * light), shape),
        contentAlignment = Alignment.TopCenter,
    ) {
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
    val line = maxHeight * 0.105f
    Column(Modifier.fillMaxSize().padding(top = maxHeight * 0.40f), horizontalAlignment = Alignment.CenterHorizontally) {
        Word(name, if (isEmpty) colors.textSecondary else colors.textPrimary, 12.sp, line, Modifier.padding(horizontal = width * 0.05f).background(plate), FontWeight.SemiBold, cut = TextOverflow.MiddleEllipsis)
        Row(Modifier.padding(horizontal = width * 0.08f).background(plate), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            if (isUnseen) Box(Modifier.testTag("unseen").size(6.dp).background(colors.accent, CircleShape))
            Word(state, tone, 11.sp, line, Modifier.weight(1f, fill = false), FontWeight.SemiBold, FontFamily.Monospace)
        }
        Word(task, colors.textSecondary, 11.sp, line, Modifier.padding(horizontal = width * 0.14f).background(plate))
    }
}

/** One line in a cell, never higher than its place there: smaller when it does not fit, and cut only when even that is too long. */
@Composable
private fun Word(text: String, color: Color, size: TextUnit, highest: Dp, modifier: Modifier, weight: FontWeight? = null, family: FontFamily? = null, /** Where a word that is too long is cut. */ cut: TextOverflow = TextOverflow.Ellipsis) {
    val (least, most) = with(LocalDensity.current) { 9.dp.toSp() to minOf(size.toPx(), highest.toPx()).toSp() }
    BasicText(
        text, modifier, TextStyle(color, most, weight, fontFamily = family, textAlign = TextAlign.Center),
        overflow = cut, maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = least, maxFontSize = most, stepSize = 0.5.sp),
    )
}
