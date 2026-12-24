package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
