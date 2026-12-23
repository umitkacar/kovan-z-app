package io.github.umitkacar.kovanz

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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

/** Pointy-top honeycomb in offset rows, a cell for every agent. For a person who reads large letters the cells are larger too. */
@Composable
fun Comb(agents: List<SampleAgent>, language: String) {
    val columns = if (LocalDensity.current.fontScale > 1.3f) 2 else 3
    Layout({ agents.forEach { Cell(it, language) } }, Modifier.fillMaxWidth()) { cells, constraints ->
        val width = constraints.maxWidth / (columns + 0.5f)
        val height = width * 2 / sqrt(3f)
        val size = Constraints.fixed((width * 0.95f).roundToInt(), (height * 0.95f).roundToInt())
        val placed = cells.map { it.measure(size) }
        val rows = (placed.size + columns - 1) / columns
        layout(constraints.maxWidth, if (rows == 0) 0 else (height * (1 + (rows - 1) * 0.75f)).roundToInt()) {
            placed.forEachIndexed { i, cell ->
                val row = i / columns
                val shift = if (row % 2 == 1) width / 2 else 0f
                cell.placeRelative((width * (i % columns) + shift + width * 0.025f).roundToInt(), (height * (row * 0.75f + 0.025f)).roundToInt())
            }
        }
    }
}

@StringRes
private fun word(state: AgentState) = when (state) {
    AgentState.WORKING -> R.string.state_working
    AgentState.NEEDS_YOU -> R.string.state_needs_you
    AgentState.DONE -> R.string.state_done
    AgentState.STANDBY -> R.string.state_standby
}

@Composable
private fun Cell(agent: SampleAgent, language: String) {
    val colors = LocalPalette.current
    val tone = colors.of(agent.state)
    val calls = agent.state == AgentState.NEEDS_YOU
    val shape = Hexagon(10.dp)
    val spoken = listOf(agent.name, stringResource(word(agent.state)), agent.task[language]).joinToString(", ")
    BoxWithConstraints(
        Modifier.testTag("cell").clearAndSetSemantics { contentDescription = spoken }
            // Lit from above; the light ends where the words begin, because they need the plain colour.
            .background(Brush.verticalGradient(0f to colors.cellLight, 0.42f to colors.cellFill), shape)
            .background(Brush.verticalGradient(0f to tone.copy(alpha = if (calls) 0.45f else 0f), 0.42f to tone.copy(alpha = 0f)), shape)
            .border(if (calls) 2.5.dp else 1.2.dp, tone.copy(alpha = if (calls) 1f else 0.55f), shape),
        contentAlignment = Alignment.TopCenter,
    ) {
        val worker = Worker.of(agent.name)
        val picture = when (agent.state) {
            AgentState.NEEDS_YOU -> worker.calling
            AgentState.STANDBY -> worker.resting
            AgentState.WORKING, AgentState.DONE -> worker.still
        }
        val width = maxWidth
        val side = width * 0.5f
        // The middle of her body lies above the words, a little over a fifth of the cell from its top.
        val bee = Modifier.offset(y = maxHeight * 0.235f - side * 0.61f).size(side)
        Image(painterResource(picture), null, bee)
        if (agent.state == AgentState.DONE) Image(painterResource(R.drawable.load), null, bee)
        val line = maxHeight * 0.105f
        Column(Modifier.fillMaxSize().padding(top = maxHeight * 0.40f), horizontalAlignment = Alignment.CenterHorizontally) {
            Word(agent.name, colors.textPrimary, 12.sp, line, Modifier.padding(horizontal = width * 0.05f), FontWeight.SemiBold)
            Word(
                stringResource(if (calls) R.string.cell_needs_you else word(agent.state)), tone, 11.sp, line,
                Modifier.padding(horizontal = width * 0.08f), FontWeight.SemiBold, FontFamily.Monospace,
            )
            Word(agent.task[language], colors.textSecondary, 11.sp, line, Modifier.padding(horizontal = width * 0.14f))
        }
    }
}

/** One line in a cell, never higher than its place there: smaller when it does not fit, and cut only when even that is too long. */
@Composable
private fun Word(text: String, color: Color, size: TextUnit, highest: Dp, modifier: Modifier, weight: FontWeight? = null, family: FontFamily? = null) {
    val (least, most) = with(LocalDensity.current) { 9.dp.toSp() to minOf(size.toPx(), highest.toPx()).toSp() }
    BasicText(
        text, modifier, TextStyle(color, most, weight, fontFamily = family, textAlign = TextAlign.Center),
        overflow = TextOverflow.Ellipsis, maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = least, maxFontSize = most, stepSize = 0.5.sp),
    )
}
