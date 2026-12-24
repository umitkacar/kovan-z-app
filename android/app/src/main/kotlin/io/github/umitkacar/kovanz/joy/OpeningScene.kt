package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.hive.HiveFlight.Point
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** How long the opening takes and what a tap does to it. The times are seconds since the scene began. */
data class OpeningRun(
    /** When the flight through the entrance begins; a tap moves it to now. */
    val entry: Double = ENTRY,
    val entryLength: Double = ENTRY_LENGTH,
) {
    val end get() = entry + entryLength

    /** After a tap the person wants the app, not the flight. The same run when she is on the way in already. */
    fun tapped(now: Double) = if (now < entry) OpeningRun(now, TAP_LENGTH) else this

    enum class Kind(/** Seconds the still picture stands. */ val seconds: Double) { MOVES(0.0), STILL(0.9), NONE(0.0) }

    companion object {
        const val ENTRY = 2.4
        const val ENTRY_LENGTH = 0.55
        const val TAP_LENGTH = 0.35
        /** The finished picture, before the camera moves. */
        const val STILL = 2.35

        /** Who wants no movement or listens to the screen goes straight in; to save the battery there is one still picture. */
        fun kind(hasNoMotion: Boolean, isRead: Boolean, savesPower: Boolean) = if (hasNoMotion || isRead) Kind.NONE else if (savesPower) Kind.STILL else Kind.MOVES
    }
}

/**
 * The whole opening as a function of time (HiveOpening of the iPhone app): the hive springs up, workers leave it and come home with
 * honey, the queen comes out, the name appears, and the camera flies in through the entrance. No frame depends on the one before
 * it. Only where everything is; the page draws it.
 */
class OpeningScene(val width: Double, val height: Double) {
    data class Box(val x: Double, val y: Double, val width: Double, val height: Double) {
        val middle get() = Point(x + width / 2, y + height / 2)
        /** [unit]: a part of this box, in shares of it. */
        fun part(unit: Box) = Box(x + unit.x * width, y + unit.y * height, unit.width * width, unit.height * height)
    }

    /** What is at [from] on the scene is at [to] on the screen, and everything around it [zoom] times as large. */
    data class Camera(val from: Point, val to: Point, val zoom: Double) {
        fun onScreen(p: Point) = Point(to.x + (p.x - from.x) * zoom, to.y + (p.y - from.y) * zoom)
    }

    enum class Layer { BEHIND, GATE, FRONT }
    data class Bee(val worker: Worker, val at: Point, val size: Double, val heading: Double, val layer: Layer, val hasHoney: Boolean, val phase: Double)
    data class Queen(val at: Point, val size: Double, /** Only what is inside the gate is seen of her. */ val isInGate: Boolean, val phase: Double, /** 0 to 1: how far out she is. */ val out: Double)

    /** Everything is drawn in this measure: 1 on a phone of 390 by 760. */
    val unit = min(width / 390, height / 760)
    val floor = Point(width / 2, height * 0.6)

    /** The hive's square picture at rest; its landing board stands on the floor. */
    private val rest = (262 * unit).let { side -> Box(floor.x - side / 2, floor.y - 0.94 * side, side, side) }
    val gate = rest.part(GATE)
    private val door = gate.middle

    /** 0 before the flight, 1 when the app is there. */
    fun flight(t: Double, run: OpeningRun) = ramp(t, run.entry, run.end)

    /** Springs up from the floor, then breathes a little while bees go through the gate. An early tap starts the flight while it still springs: it settles on the way in, so the camera meets the gate. */
    fun hive(t: Double, flight: Double): Box {
        val grow = spring(ramp(t, 0.0, 0.7))
        val breath = 0.01 * sin(t * 9) * ramp(t, 0.5, 0.8) * (1 - ramp(t, 1.9, 2.3))
        val settled = smooth(ramp(flight, 0.0, 0.6))
        fun settle(now: Double, full: Double) = now + (full - now) * settled
        val w = settle(rest.width * ((2 - grow) * (0.55 + 0.45 * grow) + breath), rest.width)
        val h = settle(rest.height * max(0.01, grow - breath), rest.height)
        return Box(floor.x - w / 2, floor.y - 0.94 * h, w, h)
    }

    /** At the end the gate, an ellipse in the middle of the screen, holds all four corners. */
    fun camera(flight: Double): Camera {
        val full = 1.08 * hypot(width / gate.width, height / gate.height)
        val glide = smooth(flight)
        // Zoom grows evenly to the eye when its logarithm moves.
        return Camera(door, Point(door.x + (width / 2 - door.x) * glide, door.y + (height / 2 - door.y) * glide), exp(ln(full) * flight.pow(1.6)))
    }

    /** Workers that leave through the gate and circle the hive, passing behind it, and workers that come home with honey. */
    fun bees(t: Double): List<Bee> {
        val inGate = gate.width * 0.5
        val body = 50 * unit
        val out = rounds.mapIndexedNotNull { i, round ->
            val leave = 0.34 + i * 0.1
            if (t <= leave) return@mapIndexedNotNull null
            val here = outbound(i, t, leave)
            val size = (inGate + (body - inGate) * here.out) * (1 + 0.16 * here.depth * here.out)
            Bee(round.worker, here.at, size, heading(here.at, outbound(i, t + 0.02, leave).at), if (here.out < 0.12) Layer.GATE else if (here.depth >= 0) Layer.FRONT else Layer.BEHIND, false, t + i * 1.37 + 0.6)
        }
        val home = homes.mapIndexedNotNull { i, way ->
            val p = ramp(t, way.leave, way.leave + 0.9)
            if (p <= 0 || p >= 1) return@mapIndexedNotNull null
            val here = inbound(way, p)
            val size = body * 1.1 + (inGate * 0.8 - body * 1.1) * smooth(ramp(p, 0.62, 0.95))
            Bee(way.worker, here, size, heading(here, inbound(way, min(1.0, p + 0.02))), if (p > 0.93) Layer.GATE else Layer.FRONT, true, t + i * 0.83 + 1)
        }
        return out + home
    }

    private class Outbound(val at: Point, val depth: Double, val out: Double)

    private fun outbound(i: Int, t: Double, leave: Double): Outbound {
        val p = smooth(ramp(t, leave, leave + 0.75))
        val angle = rounds[i].turn * PI / 180 * (t - leave) / (OpeningRun.STILL - leave)
        val x = floor.x + 152 * sin(angle) * unit
        val y = floor.y + (rounds[i].level + 22 * cos(angle) + 4 * sin(t * 4 + i)) * unit
        return Outbound(Point(door.x + (x - door.x) * p, door.y + (y - door.y) * p), cos(angle), p)
    }

    private fun inbound(way: Home, p: Double): Point {
        val s = 1 - (1 - p).pow(1.7)
        val r = 1 - s
        return Point(r * r * way.from.x * width + 2 * r * s * way.bend.x * width + s * s * door.x, r * r * way.from.y * height + 2 * r * s * way.bend.y * height + s * s * door.y)
    }

    private fun heading(a: Point, b: Point) = atan2(b.y - a.y, b.x - a.x)

    /** Her place above the hive, where the rings of light are. */
    val queenSeat = Point(floor.x, floor.y - 296 * unit)

    /** She shows herself in the gate, then flies past the front of the hive to her place above it. Null before that. */
    fun queen(t: Double): Queen? {
        val show = smooth(ramp(t, 0.85, QUEEN_LEAVES))
        if (show <= 0) return null
        val p = ramp(t, QUEEN_LEAVES, 1.8)
        val s = smooth(p)
        val q = p - 1
        val rise = s * (1 + 1.4 * q * q * p)
        val hover = 4 * sin(t * 3.2) * ramp(t, 1.7, 2.0) * unit
        val small = gate.height * 0.8
        // In the gate she comes up from below its rim.
        val at = Point(door.x + (queenSeat.x - door.x) * s + sin(s * PI) * 62 * unit, door.y + gate.height * 0.55 * (1 - show) + (queenSeat.y - door.y) * rise + hover)
        return Queen(at, small + (132 * unit - small) * s, t < QUEEN_LEAVES, t + 1, s)
    }

    companion object {
        /** The see-through hole, an ellipse, in the unit space of the hive's square picture. */
        val GATE = Box(0.4055, 0.6531, 0.1889, 0.2016)
        /** Where the picture of the gate from close by lies on the hive's: there it covers the same pixels, only sharper. */
        val CLOSE_UP = Box(0.2857, 0.5400, 0.4286, 0.4286)
        private const val QUEEN_LEAVES = 1.12

        private class Round(val worker: Worker, val turn: Double, val level: Double)
        /** Where each worker is around the hive when the picture is finished: degrees from the front (0), + to the right, and her height above the floor. Beyond 90 degrees she is behind the hive; every one is out before she gets there. */
        private val rounds = listOf(Round(Worker.ROVER, -236.0, -176.0), Round(Worker.BUILDER, -100.0, -96.0), Round(Worker.SCOUT, 84.0, -112.0), Round(Worker.VETERAN, 40.0, -26.0), Round(Worker.ROVER, -38.0, -206.0))

        private class Home(val worker: Worker, val from: Point, val bend: Point, val leave: Double)
        /** They come home before and after the queen, so that the gate is hers when she shows herself. */
        private val homes = listOf(
            Home(Worker.BUILDER, Point(-0.15, 0.24), Point(0.12, 0.62), 0.0),
            Home(Worker.SCOUT, Point(1.15, 0.3), Point(0.86, 0.66), 0.92),
            Home(Worker.VETERAN, Point(-0.15, 0.74), Point(0.2, 0.72), 1.28),
        )

        internal fun ramp(t: Double, a: Double, b: Double) = ((t - a) / (b - a)).coerceIn(0.0, 1.0)
        internal fun smooth(p: Double) = p * p * (3 - 2 * p)
        /** Reaches 1, passes it a little and settles. */
        internal fun spring(p: Double) = if (p <= 0) 0.0 else if (p >= 1) 1.0 else 1 - 2.0.pow(-9 * p) * cos(p * 3.1 * PI) * (1 - p * 0.2)
    }
}
