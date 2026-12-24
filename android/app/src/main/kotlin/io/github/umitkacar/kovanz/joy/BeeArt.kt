package io.github.umitkacar.kovanz.joy

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.hive.CharacterPose
import io.github.umitkacar.kovanz.hive.CharacterPose.Picture
import kotlin.math.PI
import kotlin.math.roundToInt

/** The pictures of the characters that move (BeeArt of the iPhone app), each read once, when it is first drawn. */
class BeePictures internal constructor(private val read: (Int) -> ImageBitmap) {
    private val known = mutableMapOf<Int, ImageBitmap>()
    fun of(@DrawableRes id: Int): ImageBitmap = known.getOrPut(id) { read(id) }

    /** All that the opening shows, so that no frame waits for a file. */
    fun prepareOpening() {
        for (id in listOf(R.drawable.hive_back, R.drawable.hive_front, R.drawable.gate, R.drawable.load) + queen.all + workers.values.flatMap { it.all }) of(id)
    }

    /** All that the first page shows. */
    fun prepareWelcome() {
        for (id in listOf(R.drawable.hive_back, R.drawable.hive_front, R.drawable.load, R.drawable.flower_daisy, R.drawable.flower_violet) + queen.all + workers.values.flatMap { it.all }) of(id)
    }

    /** All that the living hive and the combs under it show. */
    fun prepareHive() {
        for (id in listOf(R.drawable.hive_back, R.drawable.hive_front, R.drawable.load, R.drawable.queen_asleep, R.drawable.flower_daisy, R.drawable.flower_violet) + queen.all + (workers.values + callers.values).flatMap { it.all } + Worker.entries.map { it.resting }) of(id)
    }
}

@Composable
fun rememberBeePictures(): BeePictures {
    val resources = LocalResources.current
    return remember(resources) { BeePictures { ImageBitmap.imageResource(resources, it) } }
}

private class Beats(val beats: List<Int>, val blink: Int, val still: Int) {
    val all get() = beats + blink + still
    fun of(picture: Picture) = when (picture) {
        is Picture.Beat -> beats[picture.n]
        Picture.Blink -> blink
        Picture.Still -> still
    }
}

private val queen = Beats(listOf(R.drawable.queen_0, R.drawable.queen_1, R.drawable.queen_2, R.drawable.queen_3), R.drawable.queen_blink, R.drawable.queen_still)
private val workers = mapOf(
    Worker.SCOUT to Beats(listOf(R.drawable.scout_0, R.drawable.scout_1, R.drawable.scout_2, R.drawable.scout_3), R.drawable.scout_blink, R.drawable.scout_still),
    Worker.ROVER to Beats(listOf(R.drawable.rover_0, R.drawable.rover_1, R.drawable.rover_2, R.drawable.rover_3), R.drawable.rover_blink, R.drawable.rover_still),
    Worker.BUILDER to Beats(listOf(R.drawable.builder_0, R.drawable.builder_1, R.drawable.builder_2, R.drawable.builder_3), R.drawable.builder_blink, R.drawable.builder_still),
    Worker.VETERAN to Beats(listOf(R.drawable.veteran_0, R.drawable.veteran_1, R.drawable.veteran_2, R.drawable.veteran_3), R.drawable.veteran_blink, R.drawable.veteran_still),
)

private val callers = mapOf(
    Worker.SCOUT to Beats(listOf(R.drawable.scout_call_0, R.drawable.scout_call_1, R.drawable.scout_call_2, R.drawable.scout_call_3), R.drawable.scout_call_blink, R.drawable.scout_call_still),
    Worker.ROVER to Beats(listOf(R.drawable.rover_call_0, R.drawable.rover_call_1, R.drawable.rover_call_2, R.drawable.rover_call_3), R.drawable.rover_call_blink, R.drawable.rover_call_still),
    Worker.BUILDER to Beats(listOf(R.drawable.builder_call_0, R.drawable.builder_call_1, R.drawable.builder_call_2, R.drawable.builder_call_3), R.drawable.builder_call_blink, R.drawable.builder_call_still),
    Worker.VETERAN to Beats(listOf(R.drawable.veteran_call_0, R.drawable.veteran_call_1, R.drawable.veteran_call_2, R.drawable.veteran_call_3), R.drawable.veteran_call_blink, R.drawable.veteran_call_still),
)

/** A worker in flight with the middle of her body at [at]. [size]: the length of her body. [heading]: where she flies, 0 to the right, positive down. */
fun DrawScope.drawWorker(pictures: BeePictures, who: Worker, at: Offset, size: Float, heading: Double, phase: Double, hasHoney: Boolean, isStill: Boolean = false, alpha: Float = 1f) {
    val pose = CharacterPose.of(heading, phase, isStill, turns = true)
    character(at, size * 1.40f, Offset(0.51f, 0.62f), pose) { side, corner ->
        picture(pictures.of(workers.getValue(who).of(pose.picture)), corner, side, side, alpha)
        // The drop is drawn in her own frame, over any of the four.
        if (hasHoney) picture(pictures.of(R.drawable.load), corner, side, side, alpha)
    }
}

/** A worker who waits for the person: she faces them, waves and sways. */
fun DrawScope.drawCaller(pictures: BeePictures, who: Worker, at: Offset, size: Float, phase: Double, isStill: Boolean = false, alpha: Float = 1f) {
    val pose = CharacterPose.of(0.0, phase, isStill, turns = false, rock = 0.10)
    character(at, size * 1.40f, Offset(0.53f, 0.60f), pose) { side, corner -> picture(pictures.of(callers.getValue(who).of(pose.picture)), corner, side, side, alpha) }
}

fun DrawScope.drawSleepingQueen(pictures: BeePictures, at: Offset, size: Float) = picture(pictures.of(R.drawable.queen_asleep), at - Offset(0.52f, 0.50f) * (size * 1.25f), size * 1.25f, size * 1.25f)

/** A soft light behind somebody. */
internal fun DrawScope.light(color: Color, at: Offset, radius: Float) =
    drawCircle(Brush.radialGradient(0f to color.copy(alpha = color.alpha * 0.6f), 0.45f to color.copy(alpha = color.alpha * 0.25f), 1f to color.copy(alpha = 0f), center = at, radius = radius), radius, at)

/** The queen looks at the person. [size]: her height with the crown. */
fun DrawScope.drawQueen(pictures: BeePictures, at: Offset, size: Float, phase: Double, isStill: Boolean = false, alpha: Float = 1f) {
    val pose = CharacterPose.of(0.0, phase, isStill, turns = false, beatsPerSecond = 2.4, rock = 0.02)
    character(at, size * 1.25f, Offset(0.52f, 0.50f), pose) { side, corner -> picture(pictures.of(queen.of(pose.picture)), corner, side, side, alpha) }
}

private fun DrawScope.character(at: Offset, side: Float, middle: Offset, pose: CharacterPose, draw: DrawScope.(side: Float, corner: Offset) -> Unit) = withTransform({
    translate(at.x, at.y)
    if (pose.isMirrored) scale(-1f, 1f, Offset.Zero)
    rotate((pose.tilt * 180 / PI).toFloat(), Offset.Zero)
}) { draw(side, Offset(-middle.x * side, -middle.y * side)) }

internal fun DrawScope.picture(image: ImageBitmap, corner: Offset, width: Float, height: Float, alpha: Float = 1f) {
    // Whole pixels are all that drawImage takes; the rest goes into the transform, or a slow bee would tremble.
    if (width < 1 || height < 1 || alpha <= 0) return
    withTransform({
        translate(corner.x, corner.y)
        scale(width / width.roundToInt().coerceAtLeast(1), height / height.roundToInt().coerceAtLeast(1), Offset.Zero)
    }) { drawImage(image, dstOffset = IntOffset.Zero, dstSize = IntSize(width.roundToInt(), height.roundToInt()), alpha = alpha.coerceAtMost(1f), filterQuality = FilterQuality.Medium) }
}
