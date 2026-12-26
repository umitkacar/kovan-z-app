package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.agents.BeginResult
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.agents.CloseResult
import io.github.umitkacar.kovanz.agents.Ending
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.Stopping
import io.github.umitkacar.kovanz.talk.TalkRoom.Failure
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which end of a wish is felt and heard, as on the iPhone. */
class OutcomeTest {
    @Test fun eachHasItsTouchAndItsSound() {
        val good = listOf(Outcome.ARRIVED, Outcome.BEGAN, Outcome.CLOSED, Outcome.DIGITS)
        assertEquals(good, Outcome.entries.filter { it.touch == Touch.GOOD })
        assertEquals(listOf(Outcome.MISSED, Outcome.MOVED_ON), Outcome.entries.filter { it.touch == Touch.LOOK })
        assertEquals(listOf(Outcome.ARRIVED), Outcome.entries.filter { it.tone == Tone.InSet.SENT })
        assertEquals(listOf(Outcome.MISSED, Outcome.REFUSED), Outcome.entries.filter { it.tone == Tone.InSet.FAILED })
    }

    @Test fun anAnswer() {
        assertEquals(Outcome.ARRIVED, Outcome.of(Answering.Phase.Sent(1)))
        for (why in AnswerResult.entries) assertEquals(why.name, Outcome.MISSED, Outcome.of(Answering.Phase.Failed(why)))
        for (why in NoSignature.Why.entries) assertEquals(why.name, Outcome.MISSED, Outcome.of(Answering.Phase.Unsigned(why)))
        assertEquals("nobody knows", Outcome.MISSED, Outcome.of(Answering.Phase.Unsure))
        for (still in listOf(Answering.Phase.Ready, Answering.Phase.Sending(1))) assertEquals(null, Outcome.of(still))
    }

    @Test fun aMessage() {
        assertEquals(Outcome.ARRIVED, Outcome.of(Fate.Sending, Fate.Sent))
        for (before in listOf(Fate.Sending, Fate.Unsure)) assertEquals("the talk has it at once", Outcome.ARRIVED, Outcome.of(before, null))
        for (before in listOf(Fate.Sent, Fate.Uncertain, Fate.Failed(Failure.ENDED), Fate.Waiting(Refusal.Why.WORKING), Fate.AtTheComputer(Refusal.Why.WORKING, 1, false))) assertEquals("$before: it was said before, or taken back", null, Outcome.of(before, null))
        for (end in Failure.entries.map { Fate.Failed(it) } + Fate.Uncertain) assertEquals("$end", Outcome.MISSED, Outcome.of(Fate.Sending, end))
        for (still in listOf(Fate.Sending, Fate.Unsure, Fate.Waiting(Refusal.Why.WORKING), Fate.AtTheComputer(Refusal.Why.WORKING, 1, false))) assertEquals("$still", null, Outcome.of(null, still))
    }

    @Test fun aStop() {
        assertEquals(Outcome.ARRIVED, Outcome.of(Stopping.Phase.Stopped))
        for (end in listOf(Stopping.Phase.Unsure, Stopping.Phase.GoesOn, Stopping.Phase.Failed(StopResult.LATE))) assertEquals("$end", Outcome.MISSED, Outcome.of(end))
        for (why in listOf(StopResult.NOT_POSSIBLE, StopResult.CLOCK, StopResult.NOT_SENT)) assertEquals("$why", Outcome.REFUSED, Outcome.of(Stopping.Phase.Failed(why)))
        for (still in listOf(Stopping.Phase.Ready, Stopping.Phase.Sending, Stopping.Phase.Over, Stopping.Phase.Failed(StopResult.OVER), Stopping.Phase.Failed(StopResult.QUESTION))) assertEquals("she shows it", null, Outcome.of(still))
    }

    @Test fun aBeginningAndAnEnd() {
        assertEquals(Outcome.BEGAN, Outcome.of(Beginning.Phase.Began(null)))
        for (still in listOf(Beginning.Phase.Ready, Beginning.Phase.Sending, Beginning.Phase.Unsure, Beginning.Phase.Failed(BeginResult.Late))) assertEquals("$still", null, Outcome.of(still))
        assertEquals(Outcome.CLOSED, Outcome.of(Ending.Phase.Over))
        assertEquals(Outcome.MOVED_ON, Outcome.of(Ending.Phase.MovedOn))
        for (still in listOf(Ending.Phase.Idle, Ending.Phase.Asks("1"), Ending.Phase.Sending, Ending.Phase.Failed(CloseResult.LATE))) assertEquals("$still", null, Outcome.of(still))
    }
}
