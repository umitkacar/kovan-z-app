package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Who calls, case by case as HiveCallTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class HiveCallTest {
    private fun pane(id: String, state: State, asks: String? = null, screen: List<String> = emptyList()): Pane {
        val question = asks?.let { Question("h$id", it, null, null, isCut = false, isAltered = false, isAnswerable = true, choices = emptyList()) }
        return Pane(id, "agent" + id.drop(1), "claude", state, null, false, Reach(AgentId("p$id", "1.1"), hasTalk = true, refusal = null, asks = question != null, question, screen))
    }
    private fun session(name: String, vararg panes: Pane, isUnavailable: Boolean = false) = Session(name, name, panes.toList(), isUnavailable)

    @Test fun nobodyWaitsNobodyCalls() {
        assertNull(HiveCall.next(null, emptyList()))
        assertNull(HiveCall.next(null, listOf(session("work", pane("%1", State.WORKING), pane("%2", State.DOWN)))))
    }

    @Test fun theFirstOneWhoWaitsCallsWithHerOwnQuestion() {
        val call = HiveCall.next(null, listOf(session("work", pane("%1", State.WORKING), pane("%2", State.BLOCKED, "Open the pull request?"), pane("%3", State.BLOCKED, "Delete it?"))))
        assertEquals("%2", call?.pane)
        assertEquals("agent2", call?.name)
        assertEquals("Open the pull request?", call?.asks)
        assertEquals(1, call?.others)
    }

    /** The question on the screen must not change under the thumb. */
    @Test fun theOneShownStaysWhileSheWaits() {
        val shown = HiveCall.next(null, listOf(session("work", pane("%2", State.IDLE), pane("%3", State.BLOCKED, "B?"))))
        assertEquals("%3", shown?.pane)
        assertEquals("%3", HiveCall.next(shown, listOf(session("work", pane("%2", State.BLOCKED, "A?"), pane("%3", State.BLOCKED, "B?"))))?.pane)
        assertEquals("%2", HiveCall.next(shown, listOf(session("work", pane("%2", State.BLOCKED, "A?"), pane("%3", State.WORKING))))?.pane)
    }

    /** `%N` alone is not a place: the same number in another session is somebody else. */
    @Test fun theSameNumberInAnotherSessionIsSomebodyElse() {
        val shown = HiveCall.next(null, listOf(session("one", pane("%2", State.BLOCKED, "A?"))))
        assertEquals("C?", HiveCall.next(shown, listOf(session("zero", pane("%5", State.BLOCKED, "C?")), session("two", pane("%2", State.BLOCKED, "B?"))))?.asks)
    }

    @Test fun withoutANamedQuestionTheLastAskingLineOfHerScreenSpeaks() {
        fun asks(vararg screen: String) = HiveCall.next(null, listOf(session("work", pane("%1", State.BLOCKED, screen = screen.toList()))))?.asks
        assertEquals("Do you want to proceed?", asks("Bash(make)", "│ Do you want to proceed?   │", "│ ❯ 1. Yes │", "╰──────╯", ""))
        assertEquals("? Run the tests now?", asks("? Run the tests now?"))
        assertNull(asks("Press any key", "?"))
        assertNull(asks())
    }

    @Test fun aSessionThatCannotBeReadCallsNobody() = assertNull(HiveCall.next(null, listOf(session("work", pane("%1", State.BLOCKED), isUnavailable = true))))

    // ---- "unknown" with a reason that says enough. The words are those of KOVAN.

    private fun failed(id: String) = pane(id, State.UNKNOWN).copy(detail = "last_turn_failed")
    private fun draft(id: String) = pane(id, State.UNKNOWN).copy(detail = "composer_has_text")

    @Test fun whoseTurnHasFailedWaitsAndIsCounted() {
        val all = listOf(session("work", pane("%1", State.WORKING), failed("%2")), session("home", pane("%3", State.BLOCKED, "Delete it?")))
        assertEquals(listOf("%2", "%3"), HiveCall.waiting(all).map { it.second.id })
        assertTrue("everybody is known", HiveCall.isWhole(all))
        assertEquals("whoever asks comes first", listOf("%3", 1, false), HiveCall.next(null, all)?.run { listOf(pane, others, hasFailed) })
        assertEquals("the headline says as many", 2, HiveStory().read(all, 0).tally.waiting)
        assertEquals("the reason alone is none", emptyList<Any>(), HiveCall.waiting(listOf(session("work", pane("%1", State.IDLE).copy(detail = "last_turn_failed")))))
        assertEquals("nor is one without an agent", emptyList<Any>(), HiveCall.waiting(listOf(session("work", failed("%1").copy(agent = null)))))
    }

    /** No answer can be given to her, so nothing of her screen stands there as a question. */
    @Test fun forAFailedTurnTheHiveCallsWithoutAQuestion() {
        val her = failed("%2").run { copy(reach = reach!!.copy(screen = listOf("Shall I go on?"))) }
        val call = HiveCall.next(null, listOf(session("work", pane("%1", State.IDLE), her, failed("%4"))))
        assertEquals(HiveCall("work", "%2", "agent2", null, null, her.reach!!.agent, 1, hasFailed = true), call)
    }

    /** Nothing can be answered on her card, so a question may take its place. The other way round it may not. */
    @Test fun aQuestionTakesThePlaceOfAFailedTurn() {
        fun next(shown: HiveCall?, vararg panes: Pane) = HiveCall.next(shown, listOf(session("work", *panes)))
        val shown = next(null, pane("%1", State.WORKING), failed("%2"))
        assertEquals("%2" to 0, shown?.run { pane to others })
        assertEquals("she stays before another failed one", "%2" to 1, next(shown, failed("%1"), failed("%2"))?.run { pane to others })
        val asks = next(shown, failed("%1"), failed("%2"), pane("%3", State.BLOCKED, "Delete it?"))
        assertEquals("%3" to 2, asks?.run { pane to others })
        assertEquals("%3", next(asks, failed("%1"), pane("%2", State.BLOCKED, "A?"), pane("%3", State.BLOCKED, "Delete it?"))?.pane)
        assertEquals("%1" to true, next(asks, failed("%1"), pane("%3", State.WORKING))?.run { pane to hasFailed })
    }

    @Test fun whoHoldsADraftWasReadAndWaitsForNobody() {
        val all = listOf(session("work", draft("%1"), pane("%2", State.WORKING)))
        assertEquals(emptyList<Any>(), HiveCall.waiting(all))
        assertTrue(HiveCall.isWhole(all))
        for (reason in listOf(null, "", "no_match", "pane in mode", "Composer_has_text", "a word of tomorrow"))
            assertFalse("$reason", HiveCall.isWhole(listOf(session("work", pane("%1", State.UNKNOWN).copy(detail = reason)))))
    }

    /** The story remembers for one reading, and as long as her session cannot be read. */
    @Test fun nobodyIsCountedTwiceAndNobodyIsLost() {
        val asks = listOf(session("work", pane("%1", State.BLOCKED, "A?")))
        val story = HiveStory().read(asks, 0)
        val fails = listOf(session("work", failed("%1")))
        assertEquals("she who asked has failed now", 1, HiveCall.count(fails, story.read(fails, 3_000).tally))
        val away = listOf(session("work", isUnavailable = true))
        assertEquals(1, HiveCall.count(away, story.read(away, 3_000).tally))
    }
}
