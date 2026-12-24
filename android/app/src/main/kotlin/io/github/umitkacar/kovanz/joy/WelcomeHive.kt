package io.github.umitkacar.kovanz.joy

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.hive.HiveFlight.Point
import io.github.umitkacar.kovanz.hive.HivePicture
import io.github.umitkacar.kovanz.hive.rememberIsStill
import io.github.umitkacar.kovanz.joy.OpeningScene.Box
import io.github.umitkacar.kovanz.joy.OpeningScene.Companion.smooth
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The scene on the first page (WelcomeHive of the iPhone app): the queen at her hive, and four workers who fly out and come home with
 * honey. No computer is paired yet, so nobody here stands for a real agent. Everything is a function of time.
 */
class WelcomeScene(private val width: Double, private val height: Double) {
    val hive = min(height * 0.84, width * 0.66).let { side -> Box(width * 0.70 - side / 2, height * 0.97 - side, side, side) }
    val gate = hive.part(OpeningScene.GATE)
    val queenSize = hive.height * 0.62

    data class Bee(val worker: Worker, val at: Point, val size: Double, val heading: Double, /** 0 deep in the gate, 1 outside. */ val outside: Double, val hasHoney: Boolean, val phase: Double) {
        val isInGate get() = outside < 0.45
        val alpha get() = min(1.0, outside * 5)
    }

    fun queen(seconds: Double, isStill: Boolean) = Point(0.235 * width, 0.52 * height + if (isStill) 0.0 else sin(1.5 * seconds) * queenSize * 0.025)

    fun bees(seconds: Double): List<Bee> = trips.map { trip ->
        val turn = (seconds + trip.offset) / trip.period
        val u = turn - floor(turn)
        val before = place(trip, (u - 0.004).coerceAtLeast(0.0))
        val after = place(trip, (u + 0.004).coerceAtMost(1.0))
        val outside = smooth((min(u, 1 - u) / 0.16).coerceIn(0.0, 1.0))
        Bee(trip.worker, place(trip, u), hive.height * 0.20 * (0.55 + 0.45 * outside), atan2(after.y - before.y, after.x - before.x), outside, u > 0.5, seconds + trip.offset)
    }

    /** Out along one bend, home along another; slow at the far point, as over a flower. */
    private fun place(trip: Trip, u: Double): Point {
        val leaves = u < 0.5
        val s = smooth(if (leaves) u * 2 else 2 - u * 2)
        val r = 1 - s
        val door = gate.middle
        val bend = if (leaves) trip.out else trip.home
        return Point(r * r * door.x + 2 * r * s * bend.x * width + s * s * trip.far.x * width, r * r * door.y + 2 * r * s * bend.y * height + s * s * trip.far.y * height)
    }

    /** One round. The points are parts of the scene; both ways begin and end in the gate. */
    private class Trip(val worker: Worker, val out: Point, val far: Point, val home: Point, val period: Double, val offset: Double)

    companion object {
        /** The moment that is shown when nothing moves: three workers are out, one leaves the gate. */
        const val STILL = 64.5
        private val trips = listOf(
            Trip(Worker.SCOUT, Point(0.44, 1.02), Point(0.40, 0.16), Point(0.62, 0.30), 9.0, 0.0),
            Trip(Worker.ROVER, Point(0.98, 0.98), Point(0.90, 0.20), Point(0.96, 0.62), 10.4, 3.1),
            Trip(Worker.BUILDER, Point(0.56, 0.52), Point(0.41, 0.70), Point(0.50, 1.00), 8.2, 5.2),
            Trip(Worker.VETERAN, Point(0.42, 0.72), Point(0.62, 0.17), Point(0.36, 0.52), 11.2, 8.9),
        )
    }
}

/** A screen reader passes it by. It rests while something lies over it. */
@Composable
fun WelcomeHive(modifier: Modifier = Modifier, isStill: Boolean = rememberIsStill(), pictures: BeePictures = rememberBeePictures()) {
    val colors = LocalPalette.current
    val isUnder = LocalIsUnder.current
    var isReady by remember(pictures) { mutableStateOf(false) }
    LaunchedEffect(pictures) { withContext(Dispatchers.Default) { pictures.prepareWelcome() }; isReady = true }
    fun now() = System.currentTimeMillis() % 3_600_000 / 1000.0
    var seconds by remember { mutableDoubleStateOf(now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(isStill, isUnder, isReady, lifecycle) {
        if (isStill || isUnder || !isReady) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                withFrameNanos { seconds = now() }
                delay(HivePicture.LIVELY_MS - 8)
            }
        }
    }
    Canvas(modifier.testTag("welcome")) { if (isReady && size.minDimension >= 1) scene(pictures, colors, if (isStill) WelcomeScene.STILL else seconds, isStill) }
}

private fun DrawScope.scene(pictures: BeePictures, colors: Palette, seconds: Double, isStill: Boolean) {
    val scene = WelcomeScene(size.width.toDouble(), size.height.toDouble())
    val hive = scene.hive
    val bees = scene.bees(seconds)
    light(colors.accent.copy(alpha = 0.5f), offset(hive.middle), hive.width.toFloat() * 0.95f)
    val side = hive.height.toFloat() * 0.17f
    for ((picture, x) in listOf(R.drawable.flower_violet to 0.335f, R.drawable.flower_daisy to 0.40f, R.drawable.flower_violet to 0.465f, R.drawable.flower_daisy to 0.945f))
        picture(pictures.of(picture), Offset(size.width * x - side / 2, size.height * 0.955f - side), side, side)
    val corner = Offset(hive.x.toFloat(), hive.y.toFloat())
    picture(pictures.of(R.drawable.hive_back), corner, hive.width.toFloat(), hive.height.toFloat())
    val hole = Path().apply { addOval(Rect(Offset(scene.gate.x.toFloat(), scene.gate.y.toFloat()), Size(scene.gate.width.toFloat(), scene.gate.height.toFloat()))) }
    clipPath(hole) { for (bee in bees) if (bee.isInGate) draw(pictures, bee, isStill) }
    picture(pictures.of(R.drawable.hive_front), corner, hive.width.toFloat(), hive.height.toFloat())
    val seat = offset(scene.queen(seconds, isStill))
    light(colors.accent.copy(alpha = 0.5f), seat, scene.queenSize.toFloat() * 0.95f)
    drawQueen(pictures, seat, scene.queenSize.toFloat(), seconds, isStill)
    for (bee in bees) if (!bee.isInGate) draw(pictures, bee, isStill)
}

private fun DrawScope.draw(pictures: BeePictures, bee: WelcomeScene.Bee, isStill: Boolean) =
    drawWorker(pictures, bee.worker, offset(bee.at), bee.size.toFloat(), bee.heading, bee.phase, bee.hasHoney, isStill, bee.alpha.toFloat())

private fun offset(of: Point) = Offset(of.x.toFloat(), of.y.toFloat())
