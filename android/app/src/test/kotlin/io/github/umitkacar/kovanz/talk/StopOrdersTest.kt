package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every order in which readings can come around the word that she goes on with what waited. */
@RunWith(RobolectricTestRunner::class)
class StopOrdersTest {
    private val her = AgentId("1.2.3", "70.99")
    private var now = 5_000L
    private fun stopping() = Stopping({ now }, pauseMs = 1).also { it.show("t1"); now += Stopping.SETTLING_MS }
    /** The readings that come while the wish is on its way, and then the word. */
    private fun word(meanwhile: () -> Unit) = object : StopWay {
        override suspend fun stop(turn: String, agent: AgentId, id: UUID): StopAnswer { meanwhile(); return GoesOnWith(1) }
    }

    private fun orders(most: Int): List<List<String?>> = (1..most).runningFold(listOf(emptyList<String?>())) { all, _ -> all.flatMap { one -> listOf(null, "t1", "t2", "t3").map { one + it } } }.flatten()

    /** It is about the first new turn that a reading has shown, and about no other: neither the one behind that nor the one that was stopped. */
    @Test fun theSentenceStandsOnlyAtTheFirstNewTurn() = runBlocking {
        val wrong = mutableListOf<String>()
        var right = 0
        for (before in orders(4)) for (behind in orders(3)) {
            val stopping = stopping()
            fun shows(turn: String?) { now += 100; stopping.show(turn, now) }
            stopping.stop(her, word { before.forEach(::shows) })
            var first = before.firstOrNull { it != null && it != "t1" }
            var waits = first == null
            var stands = first != null && stopping.turn == first
            fun looks(at: Int) {
                if (stopping.goesOnWith != if (waits || stands) 1 else null) wrong += "$before, the word, ${behind.take(at)}: ${stopping.goesOnWith} at ${stopping.turn}" else if (stands) right += 1
            }
            looks(0)
            for ((i, turn) in behind.withIndex()) {
                shows(turn)
                if (stands) stands = turn == first
                else if (waits && turn != null) { waits = false; if (turn != "t1") { first = turn; stands = true } }
                looks(i + 1)
            }
        }
        assertEquals("${wrong.size} wrong, the shortest: ${wrong.sortedBy { it.length }.take(5)}", 0, wrong.size)
        assertTrue("it stands somewhere, or this shows nothing", right > 1_000)
    }

    /** The person has stopped the next turn as well, and only then the word about the first one comes. */
    @Test fun aLateWordSaysNothingBehindAnotherWish() = runBlocking {
        val stopping = stopping()
        stopping.stop(her, word {
            stopping.show("t2")
            now += Stopping.SETTLING_MS
            assertTrue(runBlocking { stopping.stop(her) { _, _, _ -> StopResult.STOPPED } })
            stopping.show("t3")
        })
        assertEquals("t3", stopping.turn)
        assertNull(stopping.goesOnWith)
    }

    /** The same while the second turn still stands there: only the newer wish says that the word is not for it. */
    @Test fun aLateWordSaysNothingWhileTheNextTurnStandsThere() = runBlocking {
        val stopping = stopping()
        stopping.stop(her, word {
            stopping.show("t2")
            now += Stopping.SETTLING_MS
            assertTrue(runBlocking { stopping.stop(her) { _, _, _ -> StopResult.STOPPED } })
        })
        assertEquals("t2" to Stopping.Phase.Stopped, stopping.turn to stopping.phase)
        assertNull(stopping.goesOnWith)
    }
}
