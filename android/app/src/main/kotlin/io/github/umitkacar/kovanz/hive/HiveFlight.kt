package io.github.umitkacar.kovanz.hive

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Where the bees of the hive header are at a moment (HiveFlight of the iPhone app). Pure functions of the story and the time, in
 * shares of the scene: (0, 0) is its upper left corner, (1, 1) its lower right one.
 *
 * A working agent's bee makes slow round trips: out of the gate, a loop in her own part of the air, home, a short pause, out
 * again. Nobody else flies, except once after a real change: home with honey, or to the queen.
 */
class HiveFlight(val gate: Point, val queen: Point, /** How many are out: a crowd flies smaller, and in smaller loops. */ val crowd: Int) {
    data class Point(val x: Double, val y: Double)

    data class Spot(
        val x: Double, val y: Double,
        /** 0 inside the hive, 1 in the open. */
        val size: Double,
        /** Still in the doorway, so the frame of the gate is in front of her. */
        val isInGate: Boolean = false,
    )

    /** 0 for up to four bees, 1 for fourteen and more. */
    private val crowding = min(1.0, max(0.0, (crowd - 4) / 10.0))

    /** The body length of a bee, as a share of the scene's height. */
    val length: Double = 0.21 - 0.11 * crowding

    /**
     * Null while she is inside. [seat] is her own place in the air and at the queen ([HivePlaces]). [isStill]: the person wants no
     * movement, or the battery is saved.
     */
    fun spot(worker: HiveStory.Worker, seat: HivePlaces.Seat, nowMs: Long, isStill: Boolean): Spot? {
        if (isStill) return when (worker.place) {
            HiveStory.Place.HOME -> null
            HiveStory.Place.OUT -> air(seat.air).let { Spot(it.x, it.y, 1.0) }
            HiveStory.Place.AT_QUEEN -> waiting(seat.turn, hop = 0.0)
        }
        val place = resting(worker, seat, nowMs)
        val from = worker.from
        val sinceMs = worker.sinceMs
        if (from == null || sinceMs == null || from == worker.place) return shown(place)
        // The first trip after leaving the hive is the change itself.
        if (from == HiveStory.Place.HOME && worker.place == HiveStory.Place.OUT) return shown(place)
        val gone = (nowMs - sinceMs) / 1000.0 / PASSAGE
        if (gone >= 1) return shown(place)

        val begin = when (from) {
            HiveStory.Place.HOME -> doorway
            HiveStory.Place.OUT -> flying(worker.id, seat.air, seat.tripMs, sinceMs)
            HiveStory.Place.AT_QUEEN -> waiting(seat.turn, hop(seat.turn, sinceMs))
        }
        val s = ease(max(0.0, gone))
        val size = when {
            // Seen until the very end. One who was inside comes out for a moment, so good news is never missed.
            place.size == 0.0 -> minOf(1.0, begin.size + gone * 4, (1 - gone) * 5)
            begin.size == 0.0 -> min(1.0, gone * 4)
            else -> begin.size + (place.size - begin.size) * s
        }
        return shown(arc(begin, place, s).copy(size = size))
    }

    private fun shown(spot: Spot) = spot.takeUnless { it.size < 0.02 }

    private val doorway = Spot(gate.x, gate.y, 0.0, isInGate = true)

    private fun resting(worker: HiveStory.Worker, seat: HivePlaces.Seat, nowMs: Long): Spot = when (worker.place) {
        HiveStory.Place.HOME -> doorway
        HiveStory.Place.OUT -> flying(worker.id, seat.air, tripStart(worker), nowMs)
        HiveStory.Place.AT_QUEEN -> waiting(seat.turn, hop(seat.turn, nowMs))
    }

    /** A moment of her round trips. Without a known start everybody has her own rhythm. */
    internal fun flying(id: String, air: Int, beganMs: Long?, nowMs: Long): Spot {
        val period = period(id)
        val since = if (beganMs != null) max(0.0, (nowMs - beganMs) / 1000.0) else nowMs / 1000.0 + (hash(id) / 1000u % 1000u).toDouble() / 999 * period
        val t = since % period
        val home = period - REST
        if (t >= home) return doorway
        val away = ease(min(1.0, min(t, home - t) / WAY))
        val center = air(air)
        val seed = air * 2.4
        val loop = Spot(center.x + reachX * sin(1.1 * t + seed), center.y + reachY * sin(1.7 * t + 1.3 * seed), 1.0)
        return arc(doorway, loop, away).copy(size = min(1.0, away * 7), isInGate = away < 0.05)
    }

    /** A curve that rises first, for the way there and the same way back. */
    private fun arc(a: Spot, b: Spot, s: Double): Spot {
        val r = 1 - s
        val bendX = (a.x + b.x) / 2
        val bendY = max(ceiling, min(a.y, b.y) - 0.16)
        return Spot(r * r * a.x + 2 * r * s * bendX + s * s * b.x, r * r * a.y + 2 * r * s * bendY + s * s * b.y, 1.0)
    }

    private fun hop(turn: Int, nowMs: Long) = abs(sin(3.2 * (nowMs / 1000.0) + turn)) * 0.05

    /** Side by side next to the queen, three in a row, the next row behind. */
    private fun waiting(turn: Int, hop: Double) = Spot(queen.x + 0.20 + 0.13 * (turn % 3), 0.76 - 0.22 * (turn / 3 % 3) - hop, 1.0)

    /** How far her loop goes to each side. */
    private val reachX get() = 0.055 * (1 - 0.72 * crowding)
    private val reachY get() = 0.075 * (1 - 0.72 * crowding)

    /** The highest point for the middle of a bee: her wings stay below the upper edge. */
    private val ceiling get() = 0.90 * length

    /** Her own part of the air. Large bees keep further from the edges, so that all of her is always seen. */
    private fun air(index: Int): Point {
        val place = places[index % places.size]
        // Beyond one bee for each place, the next ones fly between them.
        val shift = if (index / places.size % 2 == 1) 0.05 else 0.0
        val top = ceiling + reachY
        val bottom = 0.56
        return Point(min(place.x - shift, 1 - 0.38 * length - reachX), top + (place.y - 0.13) / 0.41 * (bottom - top))
    }

    companion object {
        /** Seconds for the way out or home, for the pause inside, and for a flight after a real change. */
        private const val WAY = 2.2
        private const val REST = 1.6
        internal const val PASSAGE = 1.9

        /** Places in the air, over everything and beside the hive, in the order they are taken: the first ones are far apart, so a few bees use the whole sky. */
        private val places = listOf(
            Point(0.45, 0.41), Point(0.66, 0.13), Point(0.36, 0.13), Point(0.86, 0.13), Point(0.57, 0.52), Point(0.51, 0.13), Point(0.59, 0.30), Point(0.76, 0.13),
            Point(0.36, 0.30), Point(0.44, 0.24), Point(0.55, 0.41), Point(0.94, 0.17), Point(0.40, 0.54), Point(0.51, 0.27), Point(0.35, 0.42), Point(0.49, 0.54),
        )
        internal val AIR_PLACES get() = places.size

        /** 14 to 20 seconds, the same for a worker every time. */
        internal fun period(id: String) = 14 + 6 * (hash(id) % 1000u).toDouble() / 999

        /**
         * When the trips of a worker began, if a change started them. From the queen she goes straight back to the air, not
         * through the gate, so that trip counts as already under way.
         */
        fun tripStart(worker: HiveStory.Worker): Long? {
            if (worker.place != HiveStory.Place.OUT || worker.from == null || worker.sinceMs == null) return null
            return if (worker.from == HiveStory.Place.AT_QUEEN) worker.sinceMs - (WAY * 1000).toLong() else worker.sinceMs
        }

        private fun ease(t: Double) = t * t * (3 - 2 * t)

        /** The same on every start and on both phones. */
        private fun hash(id: String): ULong = id.toByteArray().fold(14_695_981_039_346_656_037uL) { sum, byte -> (sum xor byte.toUByte().toULong()) * 1_099_511_628_211uL }
    }
}
