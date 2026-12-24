package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.BeeMoment.Kind
import io.github.umitkacar.kovanz.hive.HiveStory.Turn
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A bee whose agent's state has just changed, case by case as BeeMomentTests of the iPhone app at 38a59a30. */
class BeeMomentTest {
    private val t0 = 1_000_000_000L

    private fun story(vararg states: String) = states.foldIndexed(HiveStory()) { n, story, state ->
        story.read(listOf(Session("$1", "main", listOf(pane("%1", Pane.State.valueOf(state.uppercase()))))), t0 + n * 3_000L)
    }

    @Test fun eachStateHasItsOwnMoment() {
        fun kind(vararg states: String) = BeeMoment.of(story(*states).workers[0], t0 + 3_500)?.kind
        assertEquals(Kind.TAKES_OFF, kind("idle", "working"))
        assertEquals(Kind.SETTLES, kind("working", "idle"))
        assertEquals(Kind.CELEBRATES, kind("working", "done"))
        assertNull("the call has a movement of its own", kind("working", "blocked"))
        assertNull(kind("working", "working"))
        assertNull("nobody celebrates what was done before the app looked", BeeMoment.of(story("done").workers[0], t0 + 500))
    }

    @Test fun itEndsAndNobodyJumps() {
        for (worker in listOf(story("idle", "working"), story("working", "idle"), story("working", "done")).map { it.workers[0] }) {
            val first = BeeMoment.of(worker, t0 + 3_000)!!
            var before = first.offset
            assertEquals(0.0, hypot(before.x, before.y), 0.001)
            for (step in 1 until (first.kind.seconds * 60).toInt()) {
                val now = BeeMoment.of(worker, t0 + 3_000 + step * 1000L / 60)
                assertNotNull("${first.kind} at $step", now)
                assertTrue("${first.kind} at $step", hypot(now!!.offset.x - before.x, now.offset.y - before.y) < 0.04)
                assertTrue(now.sparks.all { it.size >= 0 && it.light in 0.0..1.0 && it.tone in 0..2 })
                before = now.offset
            }
            assertTrue("back in her place", hypot(before.x, before.y) < 0.04)
            assertNull(BeeMoment.of(worker, t0 + 3_010 + (first.kind.seconds * 1000).toLong()))
        }
    }

    @Test fun onlyFinishedWorkHasAFirework() {
        fun most(vararg states: String) = (0 until 24).mapNotNull { BeeMoment.of(story(*states).workers[0], t0 + 3_000 + it * 100)?.sparks?.size }.max()
        assertTrue(most("working", "done") >= 16)
        assertTrue(most("idle", "working") <= 6)
        assertEquals(0, most("working", "idle"))
    }

    @Test fun aTurnIsHeardOnceAndNeverOverNews() {
        assertEquals(Turn(Pane.State.WORKING, "%1", 1), story("idle", "working").turn)
        assertEquals(Turn(Pane.State.IDLE, "%1", 1), story("working", "idle").turn)
        assertEquals(Turn(Pane.State.DOWN, "%1", 1), story("working", "down").turn)
        assertEquals(1, story("working", "down", "down").turn?.count)
        assertEquals("she got her answer", Pane.State.WORKING, story("blocked", "working").turn?.state)
        assertNull("that is a beat", story("working", "done").turn)
        assertNull(story("working", "blocked").turn)
        assertNull("a doubt is no change", story("working", "unknown").turn)
        assertNull(story("working", "working").turn)
        assertNull("the first reading moves nobody", story("down").turn)
        assertEquals("%1", story("working", "blocked").beat?.pane)
    }
}
