package io.github.umitkacar.kovanz.hive

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * How a character looks at one moment: which picture of the wing beat, mirrored or not, how far tilted (CharacterPose of the iPhone
 * app). Pure functions of time and direction, so the same bee looks the same on every screen.
 */
data class CharacterPose(
    val picture: Picture,
    /** She flies to the left: the picture is mirrored, never turned over. */
    val isMirrored: Boolean,
    /** Radians, inside the mirrored picture: positive lowers the head. */
    val tilt: Double,
) {
    sealed interface Picture {
        data class Beat(val n: Int) : Picture
        data object Blink : Picture
        data object Still : Picture
    }

    companion object {
        /** Pictures in one wing beat. */
        const val BEATS = 4
        /** The steepest tilt. A bee that flies straight up still does not stand on her tail. */
        const val STEEPEST = 0.42

        /**
         * [heading]: the direction of flight on the screen in radians, 0 to the right, positive down. [phase]: seconds; give every
         * bee an offset of her own, then wings and blinks do not run in step. [turns]: false for a character who faces the person:
         * the direction neither mirrors nor tilts her. [rock]: how far a facing character sways from side to side, in radians.
         */
        fun of(heading: Double, phase: Double, isStill: Boolean, turns: Boolean, beatsPerSecond: Double = 4.5, rock: Double = 0.0): CharacterPose {
            val picture = picture(phase, isStill, beatsPerSecond)
            if (!turns || !heading.isFinite()) {
                return CharacterPose(picture, false, if (turns || isStill || !phase.isFinite()) 0.0 else rock * sin(2 * PI * wrap(phase, 1.5) / 1.5))
            }
            // The climb or dive against the horizon, softened and limited.
            return CharacterPose(picture, cos(heading) < -1e-9, (asin(sin(heading)) * 0.55).coerceIn(-STEEPEST, STEEPEST))
        }

        private fun picture(phase: Double, isStill: Boolean, beatsPerSecond: Double): Picture = when {
            isStill || !phase.isFinite() -> Picture.Still
            blinks(phase) -> Picture.Blink
            else -> Picture.Beat((wrap(phase * beatsPerSecond, 1.0) * BEATS).toInt() % BEATS)
        }

        /** Eyes close for about an eighth of a second, a little irregularly. */
        internal fun blinks(phase: Double) = wrap(phase, 4.7) < 0.13 || abs(wrap(phase, 11.9) - 6.1) < 0.065

        /** A remainder that is never negative, also for times before zero. */
        internal fun wrap(x: Double, period: Double): Double = (x % period).let { if (it < 0) it + period else it }
    }
}
