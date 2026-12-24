package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.hive.HiveFlight.Point
import io.github.umitkacar.kovanz.joy.OpeningScene
import io.github.umitkacar.kovanz.joy.OpeningScene.Box
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Where everything stands in the header above the comb, for any width (HiveScene of the iPhone app). HiveStory says who is where and
 * what changed, HiveFlight where that is at a moment; this makes dots of it. Pure functions of the story and the time.
 */
class HivePicture(val width: Double, val height: Double) {
    /** The hive's square picture at the right, on the meadow. */
    val hive = (height * 0.68).let { side -> Box(width * 0.955 - side, height * 0.95 - side, side, side) }
    /** The see-through hole of its gate. */
    val opening = hive.part(OpeningScene.GATE)
    private val gate = opening.middle.let { Point(it.x / width, it.y / height) }
    private val queenSeat = Point(0.17, 0.57)
    val queenSize = height * 0.56

    /** A bee that is seen. [at]: the middle of her body. [size]: the length of it. */
    data class Bee(val worker: HiveStory.Worker, val at: Point, val size: Double, val heading: Double, val phase: Double, val alpha: Double,
        /** Still in the doorway: the frame of the gate is in front of her. */ val isInGate: Boolean) {
        /** She faces the person and waves. */
        val calls get() = worker.place == HiveStory.Place.AT_QUEEN
    }

    fun bees(workers: List<HiveStory.Worker>, places: HivePlaces, nowMs: Long, isStill: Boolean): List<Bee> {
        val flight = HiveFlight(gate, queenSeat, crowd = workers.count { it.place == HiveStory.Place.OUT })
        return workers.mapNotNull { worker ->
            val seat = places[worker.id]
            val here = flight.spot(worker, seat, nowMs, isStill) ?: return@mapNotNull null
            val calls = worker.place == HiveStory.Place.AT_QUEEN
            // Small in the doorway, never a dot. The one who calls is as large as in a small group.
            val length = flight.length * height
            val size = (if (calls) max(length, height * 0.23) else length) * (0.45 + 0.55 * here.size)
            Bee(worker, Point(here.x * width, here.y * height), size, heading(flight, worker, seat, here, nowMs, isStill), seconds(nowMs, isStill) + seat.air * 0.61, min(1.0, here.size * 4), here.isInGate)
        }
    }

    /** One who waits looks at the person; the others look where they fly. */
    private fun heading(flight: HiveFlight, worker: HiveStory.Worker, seat: HivePlaces.Seat, here: HiveFlight.Spot, nowMs: Long, isStill: Boolean): Double {
        val soon = (if (isStill) null else flight.spot(worker, seat, nowMs + 50, false)) ?: return 0.0
        val dx = (soon.x - here.x) * width
        val dy = (soon.y - here.y) * height
        return if (hypot(dx, dy) > 0.4 && (worker.place != HiveStory.Place.AT_QUEEN || abs(dx) > 0.4)) atan2(dy, dx) else 0.0
    }

    /** The queen breathes; when somebody calls she hops; asleep she lies still. */
    fun queen(mood: HiveStory.Mood, nowMs: Long, isStill: Boolean): Point {
        val t = seconds(nowMs, isStill)
        val up = when (mood) {
            HiveStory.Mood.CALM -> -sin(1.5 * t) * 0.012
            HiveStory.Mood.CALLING -> if (isStill) 0.0 else abs(sin(2.6 * t)) * 0.045
            HiveStory.Mood.ASLEEP -> 0.0
        }
        return Point(queenSeat.x * width, (queenSeat.y - up) * height)
    }

    companion object {
        /** Milliseconds from one picture to the next while somebody is on her way or calls, and while all are at home. */
        const val LIVELY_MS = 33L
        const val QUIET_MS = 100L

        /**
         * A hive that rests is what a phone on a desk shows for hours: only the queen breathes and the flowers sway. [nowMs]: also who
         * has just come home is seen to the end of her way.
         */
        fun pauseMs(story: HiveStory, nowMs: Long): Long {
            val moves = story.workers.any { it.place != HiveStory.Place.HOME || it.sinceMs != null && nowMs - it.sinceMs in 0..ARRIVES_MS }
            return if (moves) LIVELY_MS else QUIET_MS
        }

        private const val ARRIVES_MS = 2_500L
    }

    /** For wings, blinks and flowers. It begins anew each hour, or the numbers would be too large for soft steps. */
    fun seconds(nowMs: Long, isStill: Boolean) = if (isStill) 0.0 else nowMs % 3_600_000 / 1000.0
}
