package io.github.umitkacar.kovanz

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val SCENE_HEIGHT = 176.dp

/** Places in the air for those who work, left and right of the middle; who is done or on standby is at home. */
private val AIR = listOf(Offset(0.60f, 0.24f), Offset(0.85f, 0.17f), Offset(0.40f, 0.30f), Offset(0.52f, 0.50f), Offset(0.72f, 0.38f))
private val AT_THE_QUEEN = listOf(Offset(0.36f, 0.62f), Offset(0.47f, 0.72f))

/** The queen, the hive and the workers that are out. The words below say the same, so a screen reader passes it by. */
@Composable
fun HiveScene(agents: List<SampleAgent>) {
    val colors = LocalPalette.current
    val waiting = agents.filter { it.state == AgentState.NEEDS_YOU }
    BoxWithConstraints(Modifier.fillMaxWidth().height(SCENE_HEIGHT)) {
        val width = maxWidth
        val hive = SCENE_HEIGHT * 0.68f
        val hiveX = width * 0.955f - hive
        val hiveY = SCENE_HEIGHT * 0.95f - hive
        val queen = Offset(0.17f, 0.57f)
        Canvas(Modifier.fillMaxSize()) {
            ground(colors, Offset((hiveX + hive / 2).toPx(), (hiveY + hive / 2).toPx()))
            glow(if (waiting.isEmpty()) colors.accent.copy(alpha = 0.45f) else colors.coral, queen, SCENE_HEIGHT.toPx() * 0.53f)
            waiting.zip(AT_THE_QUEEN).forEach { (_, place) -> glow(colors.coral, place, SCENE_HEIGHT.toPx() * 0.22f) }
        }
        listOf(0.35f, 0.425f, 0.50f, 0.575f).forEachIndexed { i, x ->
            val side = SCENE_HEIGHT * if (i % 2 == 0) 0.27f else 0.21f
            Picture(if (i % 2 == 0) R.drawable.flower_daisy else R.drawable.flower_violet, width * x - side / 2, SCENE_HEIGHT * 0.95f - side, side)
        }
        Picture(R.drawable.hive_back, hiveX, hiveY, hive)
        Picture(R.drawable.hive_front, hiveX, hiveY, hive)
        // The middle of a body in its picture, and the picture's side for a body of 1: as in ios/KovanApp/BeeArt.swift.
        Figure(R.drawable.queen_still, queen, width, SCENE_HEIGHT * 0.56f * 1.25f, Offset(0.52f, 0.50f))
        agents.filter { it.state == AgentState.WORKING }.zip(AIR).forEach { (agent, place) ->
            Figure(Worker.of(agent.name).still, place, width, SCENE_HEIGHT * 0.21f * 1.40f, Offset(0.51f, 0.62f), mirrored = place.x > 0.7f)
        }
        waiting.zip(AT_THE_QUEEN).forEach { (agent, place) ->
            Figure(Worker.of(agent.name).calling, place, width, SCENE_HEIGHT * 0.23f * 1.40f, Offset(0.53f, 0.60f))
        }
    }
}

/** A character with the middle of her body at a place given in parts of the scene. */
@Composable
private fun Figure(@DrawableRes picture: Int, place: Offset, width: Dp, side: Dp, middle: Offset, mirrored: Boolean = false) {
    val x = if (mirrored) 1 - middle.x else middle.x
    Picture(picture, width * place.x - side * x, SCENE_HEIGHT * place.y - side * middle.y, side, mirrored)
}

@Composable
fun Picture(@DrawableRes picture: Int, x: Dp, y: Dp, side: Dp, mirrored: Boolean = false) {
    Image(painterResource(picture), null, Modifier.offset(x, y).size(side).graphicsLayer { scaleX = if (mirrored) -1f else 1f })
}

private fun DrawScope.glow(color: Color, place: Offset, radius: Float) {
    val center = Offset(size.width * place.x, size.height * place.y)
    val light = Brush.radialGradient(0f to color.copy(alpha = color.alpha * 0.6f), 0.45f to color.copy(alpha = color.alpha * 0.25f), 1f to color.copy(alpha = 0f), center = center, radius = radius)
    drawCircle(light, radius, center)
}

private fun DrawScope.ground(colors: Palette, light: Offset) {
    val (w, h) = size
    drawRect(Brush.verticalGradient(listOf(colors.background, colors.cellFill)))
    drawRect(Brush.radialGradient(listOf(colors.accent.copy(alpha = 0.34f), colors.accent.copy(alpha = 0f)), light, w * 0.62f))
    val hill = Path().apply {
        moveTo(0f, h * 0.86f)
        cubicTo(w * 0.32f, h * 0.74f, w * 0.66f, h * 0.95f, w, h * 0.84f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    drawPath(hill, Brush.verticalGradient(listOf(colors.cellStroke.copy(alpha = 0.55f), colors.cellFill), h * 0.78f, h))
}
