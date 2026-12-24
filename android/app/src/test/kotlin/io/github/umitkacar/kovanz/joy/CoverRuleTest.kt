package io.github.umitkacar.kovanz.joy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverRuleTest {
    private fun covered(isPaired: Boolean? = true, hasFocus: Boolean = false, isInOwnWindow: Boolean = false, isAsking: Boolean = false, isSideBySide: Boolean = false) = CoverRule.isCovered(isPaired, hasFocus, isInOwnWindow, isAsking, isSideBySide)

    @Test fun aPairedAppIsCoveredAsSoonAsItLosesTheFocus() {
        assertTrue(covered())
        assertFalse(covered(hasFocus = true))
    }

    @Test fun theSampleStaysFreeAndWhatNobodyKnowsYetIsCovered() {
        assertFalse(covered(isPaired = false))
        assertTrue(covered(isPaired = null))
    }

    @Test fun anOwnMenuAndTheQuestionOfTheDoorDoNotCoverIt() {
        assertFalse(covered(isInOwnWindow = true))
        assertFalse(covered(isAsking = true))
    }

    /** Whoever types into the other half wants to see the hive in this one. */
    @Test fun besideAnotherAppItStaysFree() = assertFalse(covered(isSideBySide = true))

    /** The rule of the recent apps, version by version. */
    @Test fun screenshotsAreGivenUpOnlyWhereAndroidHasNoOtherWord() {
        for (sdk in 29..32) {
            assertEquals("$sdk", listOf(true, true, false), listOf(true, null, false).map { CoverRule.isSecret(it, sdk) })
            assertFalse(CoverRule.hasOwnWord(sdk))
        }
        for (sdk in 33..37) {
            assertFalse("$sdk", CoverRule.isSecret(true, sdk))
            assertTrue(CoverRule.hasOwnWord(sdk))
        }
    }
}
