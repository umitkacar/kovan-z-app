package io.github.umitkacar.kovanz.hive

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.waitsForTheSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The way from the hive to the list and back, in the app as a phone opens it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HiveOrListTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    @Before fun theSampleIsThere() = phone.waitsForTheSample()

    private fun rows() = phone.onAllNodesWithTag("agent").fetchSemanticsNodes()
    private fun cells() = phone.onAllNodesWithTag("cell").fetchSemanticsNodes().size
    private fun choose(word: String) = phone.onNodeWithContentDescription(word).performClick()

    @Test @Config(qualifiers = "en-rUS-w400dp-h1600dp") fun theSameAgentsAsAList() {
        assertEquals(7 to 0, cells() to rows().size)
        choose("List")
        assertEquals(0, cells())
        assertEquals(listOf("release-notes", "needs you", "Wants to open the PR"), rows().first().config[SemanticsProperties.Text].map { it.text })
        assertEquals(7, rows().size)
        phone.onNode(hasText("Hive") and isHeading()).assertExists()
        phone.onNodeWithText("Sample hive").assertExists()
        assertTrue("every row leads to her talk", rows().all { it.config.getOrNull(SemanticsActions.OnClick) != null })
        choose("Hive")
        assertEquals(7 to 0, cells() to rows().size)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h1600dp") fun thePhoneKeepsTheChoice() {
        phone.onNodeWithContentDescription("Kovan").assertIsSelected()
        choose("Liste")
        phone.activityRule.scenario.recreate()
        phone.onNodeWithContentDescription("Liste").assertIsSelected()
        phone.onNodeWithContentDescription("Kovan").assertIsNotSelected()
        assertEquals("çalışıyor", rows()[1].config[SemanticsProperties.Text][1].text)
    }
}
