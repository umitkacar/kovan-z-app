package io.github.umitkacar.kovanz.talk

import android.content.ClipboardManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.SampleHive
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.waitsForTheSample
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** From the list into a talk and back, in the app as a phone opens it, with the talks of the sample hive. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class WayToTheTalkTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    @Before fun theSampleIsThere() = phone.waitsForTheSample()

    private fun open(name: String) {
        if (phone.onAllNodesWithTag("agent").fetchSemanticsNodes().isEmpty()) phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText(name, useUnmergedTree = true).performClick()
    }
    private fun texts(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString("|") { it.text } }
    private fun shown(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    @Test fun aRowLeadsToHerTalkAndBack() {
        open("docs-writer")
        assertEquals(listOf("docs-writer|done"), texts("title"))
        phone.onNodeWithText("Write a first page for newcomers. One minute to read.").assertIsDisplayed()
        phone.onNodeWithText("kovan start").assertIsDisplayed()
        assertEquals(0, shown("closed") + shown("now"))
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(7, shown("agent"))
        open("help-desk")
        assertEquals(listOf("help-desk|standby"), texts("title"))
        phone.onNodeWithContentDescription("Back").performClick()
        assertEquals(7, shown("agent"))
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h400dp") fun theListIsWhereItWasAfterATalk() {
        phone.onNodeWithContentDescription("List").performClick()
        phone.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("help-desk"))
        val before = phone.onNodeWithText("help-desk", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        phone.onNodeWithText("help-desk", useUnmergedTree = true).performClick()
        phone.onNodeWithContentDescription("Back").performClick()
        assertEquals(before, phone.onNodeWithText("help-desk", useUnmergedTree = true).getUnclippedBoundsInRoot().top)
    }

    @Test fun whileAQuestionStandsNothingCanBeWritten() {
        open("release-notes")
        phone.onNodeWithText("Answer the question first").assertIsDisplayed()
        assertEquals("no field anywhere", 0, phone.onAllNodesWithTag("field").fetchSemanticsNodes().size)
        assertEquals("she stands still", 0, shown("now"))
        phone.onNodeWithTag("card").assertIsDisplayed()
    }

    @Test fun anAnswerIsHeardInTheTalkAndInTheHive() {
        open("release-notes")
        phone.onNodeWithText("Tests passed. May I open the pull request?").assertIsDisplayed()
        phone.onNodeWithText("gh pr create --title \"0.2.0: the hive\"").assertIsDisplayed()
        pass(1)
        phone.onNodeWithTag("allow").performClick()
        phone.waitForIdle()
        assertEquals(listOf("release-notes|working"), texts("title"))
        assertEquals("answered: no card, and the field is no longer closed", 0, shown("card") + shown("closed"))
        assertEquals(listOf("She is thinking"), texts("now"))
        phone.activityRule.scenario.recreate()
        assertEquals("the answer outlives a restart of the screen", listOf("release-notes|working"), texts("title"))
        pass(4)
        assertEquals(listOf("release-notes|done"), texts("title"))
        phone.onNodeWithText("The pull request is open. I wrote the test result into it. Nothing else is waiting for you.").assertIsDisplayed()
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithContentDescription("Hive").performClick()
        phone.onNodeWithText("release-notes needs you").assertDoesNotExist()
    }

    private fun pass(seconds: Long) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds))
        phone.mainClock.advanceTimeBy(seconds * 1000)
        phone.waitForIdle()
    }

    @Test fun herWorkEndsWhileSomebodyLooks() {
        open("ios-builder")
        assertEquals(listOf("Bash  xcodebuild test"), texts("now"))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(26))
        phone.mainClock.advanceTimeBy(26_000)
        phone.onNodeWithText("The inbox stands still now. All 110 tests pass.").assertIsDisplayed()
        assertEquals(listOf("ios-builder|done"), texts("title"))
        assertEquals(0, shown("now"))
    }

    @Test fun herLastWordsCanBeCopied() {
        open("ios-builder")
        assertEquals("only her last words", 1, shown("copy"))
        phone.onNodeWithTag("copy").performClick()
        phone.onNodeWithText("Copied").assertIsDisplayed()
        val copied = phone.activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertEquals("Found it: the list was rebuilt on every update. Now only the new line moves.", copied)
    }

    @Test fun theOpenTalkOutlivesARestartOfTheScreen() {
        open("docs-writer")
        phone.activityRule.scenario.recreate()
        assertEquals(listOf("docs-writer|done"), texts("title"))
        phone.onNodeWithText("kovan start").assertIsDisplayed()
    }

    @Test fun theSampleFollowsItsScript() {
        val talks = SampleTalks.read(phone.activity.assets.open(SampleHive.FILE).use { it.reader().readText() })
        val before = talks.page("ios-builder", "en", 1_000_000_000, 24)!!
        val after = talks.page("ios-builder", "tr", 1_000_000_000, 25)!!
        assertEquals(3 to 5, before.items.size to after.items.size)
        assertEquals("xcodebuild test", before.doing!!.steps.single().title)
        assertNull("a step that runs has no end yet", before.doing!!.steps.single().ok)
        assertNull(after.doing)
        assertEquals("Gelen kutusu artık zıplamıyor. 110 testin hepsi geçti.", after.items.last().text)
        assertEquals(1_000_000_000L + 25_000, after.items.last().atMs)
        assertTrue("one talk, so that it goes on where it was", before.source == after.source && after.items.map { it.id }.containsAll(before.items.map { it.id }))
        assertNull("who waits does not work", talks.page("release-notes", "en", 0, 0)!!.doing)
        assertNull(talks.page("nobody", "en", 0, 0))
    }
}
