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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The wish to stop her, case by case as StoppingTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class StoppingTest {
    private data class Asked(val turn: String, val id: UUID)

    /** A computer whose words are written down before. It remembers what it was asked. */
    private class Computer(vararg results: StopAnswer) : StopWay {
        private val results = results.toMutableList()
        val asked = mutableListOf<Asked>()
        var meanwhile: () -> Unit = {}
        override suspend fun stop(turn: String, agent: AgentId, id: UUID): StopAnswer {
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

    /** Behind both words she rests, and only one of them says that the person did it. */
    @Test fun whoHadFinishedByHerselfWasNotStopped() = runBlocking {
        for ((word, isSo) in listOf(StopResult.STOPPED to true, StopResult.OVER to false, StopResult.UNCERTAIN to false)) {
            val stopping = stopping()
            stopping.stop(her, Computer(word))
            assertEquals("$word", isSo, stopping.hasStoppedHer)
            now += 3_000
            stopping.show(null, now)
            assertEquals("$word, and she rests", isSo, stopping.hasStoppedHer)
            stopping.show("t2", now)
            assertFalse("$word, and she works again", stopping.hasStoppedHer)
        }
        val stopping = stopping()
        stopping.stop(her, Computer(StopResult.STOPPED))
        now += 3_000
        stopping.show("t1", now)
        assertFalse("she works on all the same", stopping.hasStoppedHer)
    }

    /** She takes up what somebody had typed at the computer. The button is ready for that turn, and the reason stands there. */
    @Test fun whoGoesOnWithWhatWaitedSaysSo() = runBlocking {
        val computer = Computer(GoesOnWith(2), StopResult.STOPPED)
        val stopping = stopping()
        stopping.stop(her, computer)
        assertEquals(Phase.Stopped to 2, stopping.phase to stopping.goesOnWith)
        stopping.show(null)
        assertEquals("a reading between the two turns", 2, stopping.goesOnWith)
        now += 1_000
        stopping.show("t2")
        assertEquals(Phase.Ready to 2, stopping.phase to stopping.goesOnWith)
        now += 60_000
        stopping.show("t2", now)
        assertEquals("as long as that turn lasts", 2, stopping.goesOnWith)
        assertTrue(stopping.stop(her, computer))
        assertNull("a new stop has a word of its own", stopping.goesOnWith)
    }

    @Test fun theReasonGoesWithItsTurn() = runBlocking {
        for (turns in listOf(listOf("t2", null), listOf("t2", "t3"), listOf(null, "t2", null))) {
            val stopping = stopping()
            stopping.stop(her, Computer(GoesOnWith(1)))
            for (turn in turns) stopping.show(turn)
            assertNull("$turns", stopping.goesOnWith)
        }
        for ((passes, count) in listOf(Stopping.SOON_MS - 1 to 1, Stopping.SOON_MS to null)) {
            val stopping = stopping()
            stopping.stop(her, Computer(GoesOnWith(1)))
            stopping.show(null)
            now += passes
            stopping.show("t9")
            assertEquals("behind $passes ms", count, stopping.goesOnWith)
        }
    }

    /** Two sentences would contradict each other. */
    @Test fun whoIsStillInTheSameTurnGoesOnWithNothingNew() = runBlocking {
        val stopping = stopping()
        stopping.stop(her, Computer(GoesOnWith(2)))
        stopping.show("t1", now + 1)
        assertEquals(Phase.GoesOn to null, stopping.phase to stopping.goesOnWith)
    }

    @Test fun theNextTurnCanBeThereBeforeTheWord() = runBlocking {
        val computer = Computer(GoesOnWith(1))
        val stopping = stopping()
        computer.meanwhile = { stopping.show("t2") }
        stopping.stop(her, computer)
        assertEquals(Phase.Ready to 1, stopping.phase to stopping.goesOnWith)
        stopping.show("t3")
        assertNull(stopping.goesOnWith)
        // That turn is over as well when the word comes.
        val late = stopping()
        computer.meanwhile = { late.show("t2"); late.show(null) }
        late.stop(her, Computer(GoesOnWith(1)).also { it.meanwhile = computer.meanwhile })
        assertNull(late.goesOnWith)
    }

    /** The first answer was lost. The same id gives the same number. */
    @Test fun theNumberComesWithASecondTryToo() = runBlocking {
        val stopping = stopping()
        stopping.stop(her, Computer(StopResult.NO_ANSWER, GoesOnWith(3)))
        assertEquals(Phase.Stopped to 3, stopping.phase to stopping.goesOnWith)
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
        for ((computer, tries) in listOf(Computer(StopResult.UNCERTAIN) to 1, Computer() to Stopping.TRIES, Computer(StopResult.NO_ANSWER, StopResult.NOT_SENT, StopResult.NOT_SENT) to 3)) {
            val stopping = stopping()
            stopping.stop(her, computer)
            assertEquals(Phase.Unsure, stopping.phase)
            assertEquals("behind a key that went out no second one follows", tries, computer.asked.size)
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

    /** The question was answered, and she works on in the turn that the person wanted to stop. */
    @Test fun behindAQuestionTheSameTurnCanBeStopped() = runBlocking {
        val computer = Computer(StopResult.QUESTION, StopResult.STOPPED)
        val stopping = stopping()
        stopping.stop(her, computer)
        assertEquals(Phase.Failed(StopResult.QUESTION), stopping.phase)
        now += 1_000
        stopping.show("t1", now)
        now += Stopping.SETTLING_MS
        assertTrue("a later reading shows her at the same work", stopping.isPossible)
        assertTrue(stopping.stop(her, computer))
        assertEquals(Phase.Stopped, stopping.phase)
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
        fun result(name: String, change: (JSONObject) -> Unit = {}): StopAnswer {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
            return StopResult.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").also(change).toString().toByteArray()))
        }
        // The computer of the contract may say how many waited.
        assertEquals(StopResult.STOPPED, result("stop") { it.remove("queued") })
        assertEquals(GoesOnWith(2), result("stop") { it.put("queued", 2) })
        for (none in listOf(0, -1, "2", 1.5, true, JSONObject.NULL)) assertEquals("$none", StopResult.STOPPED, result("stop") { it.put("queued", none) })
        assertEquals("nobody knows whether she stopped", StopResult.UNCERTAIN, result("stop") { it.put("result", "unknown").put("queued", 2) })
        assertEquals(StopResult.UNCERTAIN, result("stop") { it.put("result", "unknown") })
        assertEquals(StopResult.OVER, result("not-ready") { it.put("why", "over") })
        assertEquals(StopResult.LATE, result("not-ready") { it.put("why", "late") })
        assertEquals(StopResult.QUESTION, result("not-ready") { it.put("why", "question") })
        assertEquals(StopResult.NOT_POSSIBLE, result("not-ready") { it.put("why", "sleeping") })
        assertEquals(StopResult.OVER, result("agent-ended"))
        for (no in listOf("changed", "refused", "bad-request", "not-found", "unauthorized")) assertEquals(no, StopResult.NOT_POSSIBLE, result(no))
        assertEquals("a word that nobody can read is none", StopResult.NO_ANSWER, result("stop") { it.remove("result") })
        assertEquals(StopResult.CLOCK, result("clock"))
        assertEquals(StopResult.NO_ANSWER, result("busy"))
    }
}
