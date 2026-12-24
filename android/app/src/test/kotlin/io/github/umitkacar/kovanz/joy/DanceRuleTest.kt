package io.github.umitkacar.kovanz.joy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the bees dance and when a flight is heard, case by case as DanceRuleTests of the iPhone app at 38a59a30. */
class DanceRuleTest {
    private val t0 = 1_000_000_000L
    private fun DanceRule.finished(atMs: Long, waiting: Int = 0, isBusy: Boolean = false) = starts(isFinished = true, waiting, isBusy, atMs)

    @Test fun aFinishedAgentIsDancedForAndACallIsNot() {
        val rule = DanceRule()
        assertFalse(rule.starts(isFinished = false, waiting = 1, isBusy = false, t0))
        assertTrue(rule.finished(t0))
    }

    @Test fun nobodyDancesOverAQuestionOrOverThePersonsWork() {
        val rule = DanceRule()
        assertFalse(rule.finished(t0, waiting = 1))
        assertFalse(rule.finished(t0, isBusy = true))
        assertTrue("a dance that was not danced does not count", rule.finished(t0 + 1_000))
    }

    @Test fun manyFlightsAreOneBuzz() {
        val rule = BuzzRule()
        assertEquals(listOf(true, false, false, true, false, true), listOf(0L, 3_000, 5_900, 6_000, 9_000, 12_000).map { rule.sounds(t0 + it) })
    }

    @Test fun aQuestionEndsARunningDance() {
        assertTrue(DanceRule.isFree(waiting = 0, isBusy = false))
        assertFalse(DanceRule.isFree(waiting = 1, isBusy = false))
        assertFalse("the person begins to type", DanceRule.isFree(waiting = 0, isBusy = true))
    }

    @Test fun oneDanceForAllThatFinishCloseTogether() {
        val rule = DanceRule()
        assertTrue(rule.finished(t0))
        assertFalse("two at the same moment", rule.finished(t0))
        assertFalse(rule.finished(t0 + 3_000))
        assertFalse(rule.finished(t0 + 19_900))
        assertTrue(rule.finished(t0 + 20_000))
        assertTrue("the clock of the phone was set back", rule.finished(t0 - 500_000))
    }
}
