package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HivePictureTest {
    private val t0 = 1_778_307_200_000L
    /** 176 high, and as wide as the page is on a small phone, a large one, and at most. */
    private val phones = listOf(328.0, 396.0, 528.0).map { HivePicture(it * 3, 176.0 * 3) }

    private fun story(vararg readings: List<String>) = readings.foldIndexed(HiveStory()) { n, story, states ->
        story.read(listOf(Session("$1", "main", states.mapIndexed { i, state -> pane("%$i", Pane.State.valueOf(state)) })), t0 + n * 3_000L)
    }
    private fun HivePicture.at(story: HiveStory, ms: Long, isStill: Boolean = false) = bees(story.workers, HivePlaces().updated(story.workers), t0 + ms, isStill)

    @Test fun whoIsAtHomeIsNotSeenAndWhoWaitsStandsAtTheQueen() {
        val story = story(listOf("IDLE", "DONE", "BLOCKED"))
        for (phone in phones) {
            val bee = phone.at(story, 0).single()
            assertTrue(bee.calls)
            assertTrue("right of the queen and left of the hive", bee.at.x > phone.queen(HiveStory.Mood.CALLING, t0, false).x && bee.at.x < phone.hive.x)
            assertEquals("she faces the person", 0.0, bee.heading, 0.0)
        }
    }

    /** She must look where she flies: a bee that flies backwards is seen at once. */
    @Test fun aWorkerLooksWhereSheFlies() {
        val story = story(listOf("WORKING"))
        for (phone in phones) {
            var turns = 0
            var before = phone.at(story, 0).singleOrNull()
            for (ms in 50L..40_000 step 50) {
                val now = phone.at(story, ms).singleOrNull()
                if (before != null && now != null && hypot(now.at.x - before.at.x, now.at.y - before.at.y) > 1.5 && abs(now.at.x - before.at.x) > 1) {
                    assertEquals("$ms ms", now.at.x < before.at.x, abs(before.heading) > PI / 2)
                    turns++
                }
                before = now
            }
            assertTrue("$turns", turns > 50)
        }
    }

    @Test fun inTheDoorwaySheIsBehindTheFrameAndInsideTheHole() {
        val story = story(listOf("IDLE"), listOf("WORKING"))
        for (phone in phones) {
            val seen = (3_000L..4_000 step 16).flatMap { phone.at(story, it) }.filter { it.isInGate }
            assertTrue(seen.isNotEmpty())
            for (bee in seen) assertTrue("${phone.width}: the middle of her is in the hole, ${bee.at} in ${phone.opening}", abs(bee.at.x - phone.opening.middle.x) < phone.opening.width / 2 && abs(bee.at.y - phone.opening.middle.y) < phone.opening.height / 2)
        }
    }

    @Test fun aStillPictureIsTheSameAtAnyTime() {
        val story = story(listOf("WORKING", "BLOCKED", "WORKING"))
        for (phone in phones) {
            assertEquals(3, phone.at(story, 0, isStill = true).size)
            assertEquals(phone.at(story, 0, isStill = true), phone.at(story, 12_345, isStill = true))
            for (mood in HiveStory.Mood.entries) assertEquals(phone.queen(mood, t0, true), phone.queen(mood, t0 + 777, true))
        }
        assertFalse(phones[0].at(story, 0) == phones[0].at(story, 12_345))
    }

    /** In a crowd everybody is small, but the one who calls must be found. */
    @Test fun whoCallsStaysLargeInACrowd() {
        val bees = phones[0].at(story(List(14) { "WORKING" } + "BLOCKED"), 0, isStill = true)
        val calling = bees.single { it.calls }
        assertTrue(bees.filterNot { it.calls }.all { it.size < calling.size / 1.8 })
    }

    /** A phone on a desk shows a hive that rests for hours. */
    @Test fun aHiveThatRestsIsDrawnSeldom() {
        fun pause(story: HiveStory, afterMs: Long) = HivePicture.pauseMs(story, t0 + afterMs)
        assertEquals(HivePicture.QUIET_MS, pause(story(listOf("IDLE", "DONE")), 0))
        assertEquals(HivePicture.QUIET_MS, pause(HiveStory(), 0))
        for (state in listOf("WORKING", "BLOCKED")) assertEquals(state, HivePicture.LIVELY_MS, pause(story(listOf("IDLE", state)), 60_000))
        val home = story(listOf("WORKING"), listOf("DONE"))
        assertEquals("she is still on her way", HivePicture.LIVELY_MS, pause(home, 3_000 + 1_900))
        assertEquals(HivePicture.QUIET_MS, pause(home, 3_000 + 2_600))
        assertTrue("no more than ten a second", HivePicture.QUIET_MS >= 100)
    }

    @Test fun theQueenHopsOnlyWhenSomebodyCalls() {
        fun way(mood: HiveStory.Mood) = (0L..5_000 step 20).map { phones[0].queen(mood, t0 + it, false).y }.let { it.max() - it.min() } / phones[0].height
        assertTrue(way(HiveStory.Mood.CALLING) > 0.04)
        assertTrue(way(HiveStory.Mood.CALM) in 0.01..0.03)
        assertEquals(0.0, way(HiveStory.Mood.ASLEEP), 0.0)
    }
}
