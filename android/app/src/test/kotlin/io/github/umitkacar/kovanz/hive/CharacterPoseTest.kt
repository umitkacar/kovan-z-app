package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.hive.CharacterPose.Companion.BEATS
import io.github.umitkacar.kovanz.hive.CharacterPose.Companion.STEEPEST
import io.github.umitkacar.kovanz.hive.CharacterPose.Picture
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Case by case as CharacterPoseTests of the iPhone app; which worker belongs to a name is in the tests of Worker. */
class CharacterPoseTest {
    private fun pose(heading: Double, phase: Double = 1.0, isStill: Boolean = false, turns: Boolean = true) = CharacterPose.of(heading, phase, isStill, turns)

    @Test fun flyingRightIsThePictureItself() {
        assertFalse(pose(0.0).isMirrored)
        assertEquals(0.0, pose(0.0).tilt, 1e-12)
    }

    @Test fun flyingLeftMirrorsAndStaysLevel() {
        assertTrue(pose(PI).isMirrored && pose(-PI).isMirrored)
        assertEquals(0.0, pose(PI).tilt, 1e-12)
    }

    /** Down on the screen lowers the head on both sides; up raises it. */
    @Test fun theHeadPointsWhereSheFlies() {
        assertTrue(pose(0.5).tilt > 0.2 && pose(PI - 0.5).tilt > 0.2)
        assertTrue(pose(-0.5).tilt < -0.2 && pose(PI + 0.5).tilt < -0.2)
    }

    @Test fun noDirectionTurnsHerOver() {
        for (i in 0 until 720) assertTrue(abs(pose(i / 720.0 * 4 * PI - 2 * PI).tilt) <= STEEPEST)
        assertEquals(STEEPEST, pose(PI / 2).tilt, 1e-12)
        assertEquals(-STEEPEST, pose(-PI / 2).tilt, 1e-12)
    }

    @Test fun aFacingCharacterNeitherMirrorsNorTilts() {
        assertFalse(pose(PI - 0.6, turns = false).isMirrored)
        assertEquals(0.0, pose(PI - 0.6, turns = false).tilt, 0.0)
    }

    @Test fun aFacingCharacterSwaysOnlyWhileSheMoves() {
        fun sway(t: Double, isStill: Boolean = false) = CharacterPose.of(2.0, t, isStill, turns = false, rock = 0.1).tilt
        val all = (0 until 150).map { sway(it / 100.0) }
        assertEquals(0.1, all.max(), 0.001)
        assertEquals(-0.1, all.min(), 0.001)
        assertEquals(0.0, sway(0.375, isStill = true), 0.0)
        assertEquals(0.0, CharacterPose.of(0.0, 0.375, isStill = false, turns = true, rock = 0.1).tilt, 0.0)
    }

    @Test fun aBeatShowsEveryPictureInOrder() {
        // From 2 s on, clear of a blink; 4.5 beats a second.
        assertEquals((0 until BEATS).map { Picture.Beat(it) }, (0 until BEATS).map { pose(0.0, 2 + (it + 0.5) / (4.5 * BEATS)).picture })
    }

    @Test fun stillMeansNoBeatAndNoBlink() = assertEquals(setOf(Picture.Still), (0 until 1200).map { pose(0.0, it / 100.0, isStill = true).picture }.toSet())

    @Test fun sheBlinksShortlyAndRarely() {
        val share = (0 until 7200).count { CharacterPose.blinks(it / 60.0) } / 7200.0
        assertTrue("$share", share > 0.02 && share < 0.06)
    }

    /** A bee may start before time zero (her own offset): the beat runs on in the same order. */
    @Test fun theBeatRunsOnBeforeTimeZero() {
        assertEquals(0.75, CharacterPose.wrap(-0.25, 1.0), 1e-12)
        assertEquals(0.0, CharacterPose.wrap(-4.7, 4.7), 1e-12)
        assertEquals(Picture.Beat(BEATS - 1), pose(0.0, -1 / 4.5 * 0.1).picture)
    }

    @Test fun anyTimeGivesAPicture() {
        for (t in listOf(-1e9, -3.3, -0.0001, 0.0, 7.77, 1e9)) (pose(0.0, t).picture as? Picture.Beat)?.let { assertTrue("$t", it.n in 0 until BEATS) }
        assertEquals(Picture.Still, pose(0.0, Double.NaN).picture)
        assertEquals(0.0, pose(Double.NaN).tilt, 0.0)
        assertFalse(pose(Double.POSITIVE_INFINITY).isMirrored)
    }
}
