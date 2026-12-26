package io.github.umitkacar.kovanz.link

import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a person sees who opens the app for the first time: the real activity, without a computer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class FirstPageTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    private val model get() = ViewModelProvider(phone.activity)[AppModel::class.java]
    @Before fun isKnown() = phone.waitUntil(20_000) { phone.waitForIdle(); model.isKnown }

    private fun bars() = phone.onAllNodesWithTag("sample").fetchSemanticsNodes().size
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }

    @Test fun thePromiseAndTheTwoWaysStandThereAtOnce() {
        phone.onNodeWithTag("welcome").assertIsDisplayed()
        phone.onNodeWithText("Your agents, one hive").assertIsDisplayed()
        phone.onNodeWithText("See who is working, who is done and who needs you.").assertIsDisplayed()
        phone.onNodeWithText(LOOK_AROUND).assertIsDisplayed().assertHasClickAction()
        assertEquals("no sample before the tap", 0, bars() + phone.onAllNodesWithTag("cell").fetchSemanticsNodes().size)
        assertFalse("back leaves the app", phone.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h900dp") fun inTurkish() {
        phone.onNodeWithText("Tüm ajanlarınız tek kovanda").assertIsDisplayed()
        phone.onNodeWithText("Bilgisayar olmadan göz atın").performClick()
        phone.onNodeWithText("Örnek kovan").assertExists()
        assertEquals("bilgisayarınızla eşleştirmek", phone.onNodeWithText("Eşleştir").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }

    @Test fun oneTapLeadsToTheSampleAndBackLeadsHere() {
        for (leave in listOf({ back() }, { phone.onNodeWithText("Pair").performClick(); phone.waitForIdle() })) {
            phone.onNodeWithText(LOOK_AROUND).performClick()
            phone.onNodeWithText("Sample hive").assertExists()
            assertEquals(1, bars())
            assertEquals("pair with your computer", phone.onNodeWithText("Pair").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
            phone.activityRule.scenario.recreate()
            assertEquals("it outlives a turn of the phone", 1, bars())
            leave()
            assertEquals(0, bars())
            phone.onNodeWithText("Your agents, one hive").assertIsDisplayed()
        }
    }

    /** From a page of the sample back leads to its hive first. */
    @Test fun backGoesOneStep() {
        phone.onNodeWithText(LOOK_AROUND).performClick()
        phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText("docs-writer").performClick()
        assertEquals("the bar stands over her talk", 1, bars())
        back()
        assertTrue("still the sample", model.sample != null)
        phone.onNodeWithText("Sample hive").assertExists()
        back()
        assertFalse(model.sample != null)
    }

    @Test fun theCommandIsCopied() {
        phone.onNodeWithContentDescription("Copy the command").performScrollTo().performClick()
        phone.onNodeWithContentDescription("Copied").assertExists()
        assertEquals("kovan-app pair", phone.activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        phone.mainClock.advanceTimeBy(2_100)
        phone.onNodeWithContentDescription("Copy the command").assertExists()
    }

    private fun opensThePage(words: String): String {
        phone.onNodeWithText(words).performScrollTo().performClick()
        val asked: Intent = shadowOf(phone.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, asked.action)
        return asked.dataString!!
    }
    @Test fun theBeginnersPageInEnglish() = assertEquals("https://github.com/umitkacar/kovan-z-app/blob/main/docs/start.md", opensThePage("First time? Every step is on this page."))
    @Test @Config(qualifiers = "tr-rTR-w400dp-h900dp") fun theBeginnersPageInTurkish() = assertEquals("https://github.com/umitkacar/kovan-z-app/blob/main/docs/tr/start.md", opensThePage("İlk kez mi? Bütün adımlar bu sayfada."))

    /** With the largest letters, and on a phone on its side, a foot would lie over most of the page. */
    @Test @Config(fontScale = 2f) fun withLargeLettersTheWaysStandOnThePage() = atTheEnd()
    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land") fun onItsSideTheWaysStandOnThePage() = atTheEnd()
    private fun atTheEnd() {
        phone.onNodeWithText(LOOK_AROUND).assertIsNotDisplayed()
        phone.onNodeWithText(LOOK_AROUND).performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, bars())
    }

    /** The words of a step have the whole width, and its number stands above them. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun withLargeLettersTheNumberStandsAboveItsStep() = assertTrue(words().top >= number().bottom)
    @Test fun withOtherLettersTheNumberStandsBesideItsStep() = assertTrue(words().left >= number().right)
    private fun words() = phone.onNodeWithText(phone.activity.getString(R.string.pair_step_scan), useUnmergedTree = true).getUnclippedBoundsInRoot()
    private fun number() = phone.onNodeWithText("2", useUnmergedTree = true).getUnclippedBoundsInRoot()

    private companion object { const val LOOK_AROUND = "Look around without a computer" }
}
