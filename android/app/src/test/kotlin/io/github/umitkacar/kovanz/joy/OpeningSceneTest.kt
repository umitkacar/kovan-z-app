package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.hive.HiveFlight.Point
import io.github.umitkacar.kovanz.joy.OpeningRun.Kind
import io.github.umitkacar.kovanz.joy.OpeningScene.Layer
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The opening on phones of every shape. How it looks is seen on a phone alone. */
class OpeningSceneTest {
    private val phones = listOf(OpeningScene(390.0, 844.0), OpeningScene(360.0, 640.0), OpeningScene(1280.0, 800.0), OpeningScene(673.0, 841.0))
    private val whole = OpeningRun()
    private fun distance(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    /** The app is behind the gate: a rim that is still on the screen at the end would be cut off in one frame. */
    @Test fun atTheEndTheGateHoldsAllFourCorners() {
        for (phone in phones) for (run in listOf(whole, whole.tapped(0.0), whole.tapped(0.3), whole.tapped(1.5))) {
            val flight = phone.flight(run.end, run)
            assertEquals(1.0, flight, 0.0)
            val camera = phone.camera(flight)
            val gate = phone.hive(run.end, flight).part(OpeningScene.GATE)
            val middle = camera.onScreen(gate.middle)
            assertTrue("the camera flies at the gate itself", distance(gate.middle, camera.from) < 1e-6)
            for (corner in listOf(Point(0.0, 0.0), Point(phone.width, 0.0), Point(0.0, phone.height), Point(phone.width, phone.height))) {
                val x = (corner.x - middle.x) / (gate.width / 2 * camera.zoom)
                val y = (corner.y - middle.y) / (gate.height / 2 * camera.zoom)
                assertTrue("${phone.width} by ${phone.height}, entry ${run.entry}", x * x + y * y < 1)
            }
        }
    }

    @Test fun beforeTheFlightTheSceneIsAsItIs() {
        for (phone in phones) phone.camera(0.0).let { assertEquals(1.0, it.zoom, 1e-9); assertEquals(Point(5.0, 7.0).x, it.onScreen(Point(5.0, 7.0)).x, 1e-9) }
    }

    /** A bee, the queen or the hive that jumps between two frames is seen at once. */
    @Test fun nobodyJumps() {
        for (phone in phones) {
            var before = phone.bees(0.0)
            var queen = phone.queen(0.0)
            for (frame in 1..177) {
                val t = frame / 60.0
                val bees = phone.bees(t)
                for (bee in bees) before.find { it.worker == bee.worker && it.hasHoney == bee.hasHoney && abs(bee.phase - it.phase - 1 / 60.0) < 1e-6 }?.let {
                    // The way of one who comes home is measured by the phone, so it may be long.
                    assertTrue("$t: ${bee.worker}", distance(bee.at, it.at) < 0.04 * maxOf(phone.width, phone.height))
                    assertTrue("$t: ${bee.worker} grows", abs(bee.size - it.size) < 6 * phone.unit)
                }
                val now = phone.queen(t)
                if (now != null && queen != null) assertTrue("$t: the queen", distance(now.at, queen.at) < 24 * phone.unit)
                before = bees
                queen = now
            }
        }
    }

    /** She would fly through the wood of the hive. */
    @Test fun whoLeavesIsOutBeforeSheIsBehindTheHive() {
        for (phone in phones) {
            val seen = mutableMapOf<Double, Layer>()
            for (frame in 0..141) for (bee in phone.bees(frame / 60.0).filter { !it.hasHoney }) {
                val who = Math.round((bee.phase - frame / 60.0) * 100) / 100.0
                if (bee.layer == Layer.BEHIND) assertTrue("$who goes behind from the gate", seen[who] != Layer.GATE)
                seen[who] = bee.layer
            }
            assertEquals(5, seen.size)
            assertTrue("one of them has been behind the hive", phone.bees(OpeningRun.STILL).any { it.layer == Layer.BEHIND })
        }
    }

    @Test fun threeComeHomeWithHoneyAndEndInTheGate() {
        val phone = phones[0]
        val home = (0..177).flatMap { phone.bees(it / 60.0) }.filter { it.hasHoney }
        assertEquals(3, home.map { it.worker }.toSet().size)
        for (last in home.groupBy { it.worker }.values.map { it.last() }) {
            assertEquals(Layer.GATE, last.layer)
            assertTrue(distance(last.at, phone.gate.middle) < phone.gate.width / 2)
        }
    }

    @Test fun theQueenComesOutOfTheGateToHerPlace() {
        for (phone in phones) {
            assertNull(phone.queen(0.5))
            assertTrue(phone.queen(1.0)!!.isInGate)
            val there = phone.queen(OpeningRun.STILL)!!
            assertFalse(there.isInGate)
            assertTrue(distance(there.at, phone.queenSeat) < 5 * phone.unit)
            assertTrue("all of her is on the screen", there.at.y - there.size / 2 > 0)
        }
    }

    @Test fun theHiveStandsOnItsFloorAndSettles() {
        for (phone in phones) {
            for (frame in 0..141) phone.hive(frame / 60.0, 0.0).let { assertEquals(phone.floor.y, it.y + 0.94 * it.height, 1e-6); assertTrue(it.width > 0 && it.height > 0) }
            assertEquals(phone.gate.width, phone.hive(OpeningRun.STILL, 0.0).part(OpeningScene.GATE).width, 0.01)
        }
    }

    @Test fun aTapGoesInAtOnceAndASecondOneChangesNothing() {
        assertEquals(2.95, whole.end, 1e-9)
        val tapped = whole.tapped(0.5)
        assertEquals(0.85, tapped.end, 1e-9)
        assertEquals(tapped, tapped.tapped(0.6))
        assertEquals("already on the way in", whole, whole.tapped(2.5))
    }

    @Test fun whoWantsNoMovementGoesStraightIn() {
        assertEquals(Kind.MOVES, OpeningRun.kind(hasNoMotion = false, isRead = false, savesPower = false))
        assertEquals(Kind.STILL, OpeningRun.kind(hasNoMotion = false, isRead = false, savesPower = true))
        for (saves in listOf(true, false)) {
            assertEquals(Kind.NONE, OpeningRun.kind(hasNoMotion = true, isRead = false, saves))
            assertEquals(Kind.NONE, OpeningRun.kind(hasNoMotion = false, isRead = true, saves))
        }
    }
}
