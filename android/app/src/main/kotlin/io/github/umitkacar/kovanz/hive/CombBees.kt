package io.github.umitkacar.kovanz.hive

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.CombMap
import io.github.umitkacar.kovanz.combColumns
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.joy.BeePictures
import io.github.umitkacar.kovanz.joy.drawCaller
import io.github.umitkacar.kovanz.joy.drawWorker
import io.github.umitkacar.kovanz.joy.picture
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * The bees of one comb, each in her cell and moving as her agent is (BeeLayer of the iPhone app): who works hovers, who waits for the
 * person hops, who rests breathes. Whose state has just changed shows that first. It is laid over the cells, so that nobody is cut
 * at the edge of hers. All is a function of the time, and nothing is drawn for nobody.
 */
@Composable
internal fun CombBees(agents: List<Pane>, /** By their pane: who has just changed. */ workers: Map<String, HiveStory.Worker>, pictures: BeePictures, modifier: Modifier, clock: () -> Long) {
    // Read only while drawing: a new time draws the picture anew and composes nothing.
    var nowMs by remember { mutableLongStateOf(clock()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                withFrameNanos { nowMs = clock() }
                // The wait for the next frame of the screen is part of the pause.
                delay(HivePicture.LIVELY_MS - 8)
            }
        }
    }
    Canvas(modifier.testTag("bees")) {
        if (size.width < 1) return@Canvas
        val comb = CombMap(combColumns(size.width), size.width)
        agents.forEachIndexed { i, pane -> bee(pictures, pane, workers[pane.id], comb, i, nowMs) }
    }
}

/** Honey, violet and teal: the colours of the fireworks in the dance. */
private val tones = listOf(Color(0xFFFFAD29), Color(0xFFA88CFA), Color(0xFF2EC4BF))

private fun DrawScope.bee(pictures: BeePictures, pane: Pane, worker: HiveStory.Worker?, comb: CombMap, index: Int, nowMs: Long) {
    val bee = pane.look.bee
    if (bee == PaneLook.Bee.NONE) return
    val (w, h) = comb.cellWidth to comb.cellHeight
    val nest = comb.middle(index) - Offset(0f, h * 0.25f)
    // As large as the room above the words allows.
    val size = w * 0.34f
    val who = pane.worker
    // Her own rhythm, so that no two bees move in step.
    val time = nowMs % 3_600_000 / 1000.0 + index * 1.7
    val moment = worker?.let { BeeMoment.of(it, nowMs) }
    if (moment != null) {
        for (spark in moment.sparks) {
            val at = nest + Offset((spark.x * w).toFloat(), (spark.y * w).toFloat())
            val radius = (spark.size * w).toFloat()
            val light = spark.light.toFloat()
            if (radius <= 0) continue
            val tone = tones[spark.tone]
            drawCircle(Brush.radialGradient(listOf(tone.copy(alpha = 0.55f * light), tone.copy(alpha = 0f)), at, radius * 2.4f), radius * 2.4f, at)
            drawCircle(tone.copy(alpha = light), radius, at)
        }
        val at = nest + Offset((moment.offset.x * w).toFloat(), (moment.offset.y * w).toFloat())
        return drawWorker(pictures, who, at, size * moment.scale.toFloat(), if (moment.looksBack) PI else 0.0, time, hasHoney = moment.kind == BeeMoment.Kind.CELEBRATES)
    }
    when (bee) {
        // Hovering over her work, from one side of the cell to the other and back.
        PaneLook.Bee.BUSY -> drawWorker(pictures, who, nest + Offset((sin(0.9 * time) * w * 0.10).toFloat(), (sin(2.3 * time) * h * 0.015).toFloat()), size, if (cos(0.9 * time) < 0) PI else 0.0, time, hasHoney = false)
        PaneLook.Bee.CALLING -> drawCaller(pictures, who, nest - Offset(0f, (abs(sin(3 * time)) * h * 0.04).toFloat()), size, time)
        PaneLook.Bee.RESTING -> {
            val side = size * 1.40f * (1 + 0.02f * sin(1.3 * time).toFloat())
            picture(pictures.of(who.resting), nest - Offset(0.51f, 0.62f) * side, side, side)
        }
        // At home with her honey, the wings folded.
        PaneLook.Bee.LANDED -> drawWorker(pictures, who, nest, size, 0.0, time, hasHoney = true, isStill = true)
        PaneLook.Bee.NONE -> Unit
    }
}
