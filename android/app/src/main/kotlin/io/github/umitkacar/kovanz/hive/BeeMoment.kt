package io.github.umitkacar.kovanz.hive

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * What a bee does in her cell when her agent's state has just changed: she takes off to work, she settles at home, or she hops
 * for finished work under a small firework of her own (BeeMoment of the iPhone app). Pure functions of the time since the
 * change, in shares of the cell's width, so a frame never depends on the one before it.
 */
class BeeMoment private constructor(val kind: Kind, /** Seconds since the change, 0 up to the length of its kind. */ private val age: Double) {
    enum class Kind(internal val seconds: Double) { TAKES_OFF(1.3), SETTLES(1.3), CELEBRATES(2.4) }

    /** From her usual place; a positive [y] is down. [tone]: which of the three colours of the firework. */
    data class Spark(val x: Double, val y: Double, val size: Double, val light: Double, val tone: Int)

    private val share = age / kind.seconds

    /** Where she is now, beside her usual place. It begins and ends at zero, so she never jumps. */
    val offset: HiveFlight.Point get() = when (kind) {
        Kind.TAKES_OFF -> HiveFlight.Point(0.09 * sin(4 * PI * share) * (1 - share), -0.20 * sin(PI * share))
        Kind.SETTLES -> HiveFlight.Point(0.05 * sin(3 * PI * share) * (1 - share), -0.26 * sin(PI * share) * (1 - share))
        Kind.CELEBRATES -> HiveFlight.Point(0.06 * sin(4 * PI * share), -0.15 * abs(sin(4 * PI * share)) * (1 - 0.4 * share))
    }

    /** She grows a little while she is up. */
    val scale: Double get() = 1 + (if (kind == Kind.SETTLES) 0.05 else 0.14) * sin(PI * share)

    /** She looks to the other side with each hop. */
    val looksBack: Boolean get() = kind == Kind.CELEBRATES && (share * 4).toInt() % 2 == 1

    /** Two small bursts for finished work, a little pollen behind her when she takes off. */
    val sparks: List<Spark> get() = when (kind) {
        Kind.SETTLES -> emptyList()
        Kind.TAKES_OFF -> (0 until 6).mapNotNull { i ->
            val t = age - 0.10 * i
            if (t <= 0 || t >= 0.7) null else Spark(0.05 * sin(i * 2.4), 0.10 + 0.22 * t, 0.016 * (1 - t / 0.7), 1 - t / 0.7, 0)
        }
        Kind.CELEBRATES -> bursts.flatMapIndexed { n, (begins, x, turned) ->
            val t = age - begins
            if (t <= 0 || t >= LIFE) return@flatMapIndexed emptyList()
            val far = 0.44 * (1 - exp(-4.5 * t))
            val left = 1 - t / LIFE
            (0 until 24).map { i ->
                val way = 2 * PI * i / 24 + turned
                val reach = far * reaches[i % 3]
                Spark(x + reach * cos(way), -0.22 + reach * sin(way) + 0.10 * t * t, 0.026 * min(1.0, 1.6 * left), min(1.0, 2 * left), (i + n) % 3)
            }
        }
    }

    companion object {
        private const val LIFE = 1.2
        private val bursts = listOf(Triple(0.10, -0.16, 0.0), Triple(0.85, 0.17, 0.26))
        private val reaches = listOf(1.0, 0.62, 0.84)

        /** Null when nothing has changed lately, or when she went to the queen: that one has a movement of its own. */
        fun of(worker: HiveStory.Worker, nowMs: Long): BeeMoment? {
            if (worker.from == null || worker.from == worker.place || worker.sinceMs == null) return null
            val kind = when (worker.place) {
                HiveStory.Place.OUT -> Kind.TAKES_OFF
                HiveStory.Place.HOME -> if (worker.hasHoney) Kind.CELEBRATES else Kind.SETTLES
                HiveStory.Place.AT_QUEEN -> return null
            }
            val age = (nowMs - worker.sinceMs) / 1000.0
            return if (age >= 0 && age < kind.seconds) BeeMoment(kind, age) else null
        }
    }
}
