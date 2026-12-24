package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.talk.Stopping.Phase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The wish to stop her, case by case as StoppingTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class StoppingTest {
    private data class Asked(val turn: String, val id: UUID)

    /** A computer whose words are written down before. It remembers what it was asked. */
    private class Computer(vararg results: StopResult) : StopWay {
        private val results = results.toMutableList()
        val asked = mutableListOf<Asked>()
        var meanwhile: () -> Unit = {}
        override suspend fun stop(turn: String, agent: AgentId, id: UUID): StopResult {
            asked += Asked(turn, id)
            meanwhile()
            return results.removeFirstOrNull() ?: StopResult.NO_ANSWER
        }
    }

    private var now = 5_000L
    private val her = AgentId("1.2.3", "70.99")
    private fun stopping(turn: String? = "t1") = Stopping({ now }, pauseMs = 1).also { it.show(turn); now += Stopping.SETTLING_MS }

    @Test fun oneTapStopsTheTurnThatStandsThere() = runBlocking {
        val computer = Computer(StopResult.STOPPED)
        val stopping = stopping()
        assertTrue(stopping.stop(her, computer))
        assertEquals(Phase.Stopped, stopping.phase)
        assertFalse("a second key could mean something else to her", stopping.stop(her, computer))
        assertEquals(listOf("t1"), computer.asked.map { it.turn })
        stopping.show(null)
        assertEquals("she rests", Phase.Stopped, stopping.phase)
        assertFalse(stopping.isPossible)
        stopping.show("t2")
        assertTrue("another turn is another button", stopping.isPossible)
    }

    @Test fun whoDoesNotWorkCannotBeStopped() = runBlocking {
        val computer = Computer(StopResult.STOPPED)
        assertFalse(stopping(null).stop(her, computer))
        assertTrue(computer.asked.isEmpty())
    }

    @Test fun aFingerOnItsWayDoesNotMeetTheButton() = runBlocking {
        val computer = Computer(StopResult.STOPPED)
        val stopping = stopping()
        stopping.show("t2")
        now += Stopping.SETTLING_MS - 1
        assertFalse(stopping.stop(her, computer))
        now += 1
        assertTrue(stopping.stop(her, computer))
        assertEquals(listOf("t2"), computer.asked.map { it.turn })
    }

    @Test fun aLostWordIsAskedForAgainWithTheSameId() = runBlocking {
        val computer = Computer(StopResult.NO_ANSWER, StopResult.NO_ANSWER, StopResult.STOPPED)
        val stopping = stopping()
        stopping.stop(her, computer)
        assertEquals(Phase.Stopped, stopping.phase)
        assertEquals(3, computer.asked.size)
        assertEquals(1, computer.asked.distinct().size)
    }

    @Test fun whatNobodyKnowsIsNeverTriedAgain() = runBlocking {
        for (computer in listOf(Computer(StopResult.UNCERTAIN), Computer(), Computer(StopResult.NO_ANSWER, StopResult.NOT_SENT, StopResult.NOT_SENT))) {
            val stopping = stopping()
            stopping.stop(her, computer)
            assertEquals(Phase.Unsure, stopping.phase)
            stopping.show("t1") // the next readings say the same
            val before = computer.asked.size
            assertFalse(stopping.stop(her, computer))
            assertFalse(stopping.isPossible)
            assertEquals(before, computer.asked.size)
        }
    }

    @Test fun aClockAfterALostWordIsStillADoubt() = runBlocking {
        for (refusal in listOf(StopResult.CLOCK, StopResult.LATE, StopResult.NOT_POSSIBLE)) {
            val stopping = stopping()
            stopping.stop(her, Computer(StopResult.NO_ANSWER, refusal, refusal))
            assertEquals("the first key may have been pressed", Phase.Unsure, stopping.phase)
            assertFalse(stopping.isPossible)
        }
    }

    @Test fun onlyWhatSheCannotHaveHeardMayBeTriedAgain() = runBlocking {
        for (why in listOf(StopResult.QUESTION, StopResult.NOT_POSSIBLE)) {
            val computer = Computer(why, StopResult.STOPPED)
            val stopping = stopping()
            stopping.stop(her, computer)
            assertEquals(Phase.Failed(why), stopping.phase)
            assertFalse(stopping.stop(her, computer))
        }
        val clock = Computer(StopResult.CLOCK, StopResult.STOPPED)
        val offline = Computer(StopResult.NOT_SENT, StopResult.NOT_SENT, StopResult.NOT_SENT, StopResult.STOPPED)
        for ((computer, why) in listOf(clock to StopResult.CLOCK, offline to StopResult.NOT_SENT)) {
            val stopping = stopping()
            stopping.stop(her, computer)
            assertEquals(Phase.Failed(why), stopping.phase)
            assertTrue(stopping.stop(her, computer))
            assertEquals(Phase.Stopped, stopping.phase)
        }
    }

    @Test fun aWordAboutTheTurnBeforeSaysNothingAboutThisOne() = runBlocking {
        val computer = Computer(StopResult.UNCERTAIN)
        val stopping = stopping()
        computer.meanwhile = { stopping.show("t2") }
        stopping.stop(her, computer)
        assertEquals("t2", stopping.turn)
        assertEquals(Phase.Ready, stopping.phase)
    }

    @Test fun aReadingThatComesBeforeTheWordDoesNotSwallowIt() = runBlocking {
        val computer = Computer(StopResult.STOPPED)
        val stopping = stopping()
        computer.meanwhile = { stopping.show(null) }
        stopping.stop(her, computer)
        assertEquals(Phase.Stopped, stopping.phase)
    }

    @Test fun sheWasDoneBefore() = runBlocking {
        val stopping = stopping()
        stopping.stop(her, Computer(StopResult.OVER))
        assertEquals("a word alone is no success", Phase.Over, stopping.phase)
        assertFalse(stopping.isPossible)
        stopping.show(null, now)
        assertEquals("this reading may be older than the word", Phase.Over, stopping.phase)
        stopping.show(null, now + 1)
        assertEquals(Phase.Stopped, stopping.phase)
        assertFalse(stopping.isPossible)
    }

    @Test fun aWishThatCameTooLateMayGoAgain() = runBlocking {
        val computer = Computer(StopResult.LATE, StopResult.STOPPED)
        val stopping = stopping()
        stopping.stop(her, computer)
        assertEquals("nobody tries again by itself", 1, computer.asked.size)
        assertEquals(Phase.Failed(StopResult.LATE), stopping.phase)
        assertTrue(stopping.isPossible)
        assertTrue(stopping.stop(her, computer))
        assertEquals(Phase.Stopped, stopping.phase)
        assertEquals("a new wish has a new id", 2, computer.asked.map { it.id }.distinct().size)
    }

    /** An older computer says "over" for a wish that came too late. */
    @Test fun noWordStandsOverAnAgentThatWorks() = runBlocking { for (word in listOf(StopResult.OVER, StopResult.STOPPED)) {
        val computer = Computer(word, StopResult.STOPPED)
        val stopping = stopping()
        stopping.stop(her, computer)
        now += 3_000
        stopping.show("t1", now)
        assertEquals("$word", Phase.GoesOn, stopping.phase)
        assertTrue("the button is back", stopping.isPossible)
        assertFalse("it came back under the finger", stopping.stop(her, computer))
        now += Stopping.SETTLING_MS
        assertTrue(stopping.stop(her, computer))
        stopping.show(null, now + 1)
        assertEquals("now it is true", Phase.Stopped, stopping.phase)
    } }

    @Test fun aReadingThatWasOnItsWayBeforeTheWordKnowsNothingOfIt() = runBlocking {
        for ((word, phase) in listOf(StopResult.STOPPED to Phase.Stopped, StopResult.OVER to Phase.Over)) {
            val stopping = stopping()
            stopping.stop(her, Computer(word))
            val said = now
            now += 3_000
            for (began in listOf(said - 1, said, null)) {
                stopping.show("t1", began)
                assertEquals("$word, asked for at $began", phase, stopping.phase)
                assertFalse(stopping.isPossible)
            }
        }
    }

    /** The key went out and nobody saw the end: that she works on is no news, and a second key stays with the person at the terminal. */
    @Test fun aLaterReadingTakesNoDoubtAway() = runBlocking {
        val stopping = stopping()
        stopping.stop(her, Computer(StopResult.UNCERTAIN))
        now += 3_000
        stopping.show("t1", now)
        assertEquals(Phase.Unsure, stopping.phase)
        assertFalse(stopping.isPossible)
    }

    /** Only Android: the page can go while the key is on its way. */
    @Test fun aPageThatGoesInTheMiddleLeavesADoubt() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val stopping = stopping()
        val page = launch { stopping.stop(her) { _, _, _ -> asked.complete(Unit); CompletableDeferred<StopResult>().await() } }
        asked.await()
        page.cancelAndJoin()
        assertEquals(Phase.Unsure, stopping.phase)
        yield()
        assertFalse(stopping.isPossible)
    }

    @Test fun everyAnswerHasItsMeaning() {
        fun result(name: String, change: (JSONObject) -> Unit = {}): StopResult {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
            return StopResult.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").also(change).toString().toByteArray()))
        }
        assertEquals(StopResult.STOPPED, result("stop"))
        assertEquals(StopResult.UNCERTAIN, result("stop") { it.put("result", "unknown") })
        assertEquals(StopResult.OVER, result("not-ready") { it.put("why", "over") })
        assertEquals(StopResult.LATE, result("not-ready") { it.put("why", "late") })
        assertEquals(StopResult.QUESTION, result("not-ready") { it.put("why", "question") })
        assertEquals(StopResult.NOT_POSSIBLE, result("not-ready") { it.put("why", "sleeping") })
        assertEquals(StopResult.OVER, result("agent-ended"))
        assertEquals(StopResult.NOT_POSSIBLE, result("changed"))
        assertEquals(StopResult.CLOCK, result("clock"))
        assertEquals(StopResult.NO_ANSWER, result("busy"))
    }
}
