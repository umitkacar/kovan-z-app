package io.github.umitkacar.kovanz

import android.app.Activity
import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** The app as a phone opens it, in each language: the real activity, its real texts and the real sample hive. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpeningTest {
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    private fun shows(vararg texts: String) = texts.forEach { phone.onNodeWithText(it).assertExists() }
    private fun label() = phone.activity.packageManager.getApplicationLabel(phone.activity.applicationInfo).toString()
    private fun cells() = phone.onAllNodesWithTag("cell").fetchSemanticsNodes()
        .map { it.config.getOrNull(SemanticsProperties.ContentDescription)!!.single() }

    @Test @Config(qualifiers = "en-rUS") fun inEnglish() {
        assertEquals("Hive-Z", label())
        phone.onNodeWithText("Hive").assertIsDisplayed()
        shows("1 agent needs you", "3 working · 1 standby · 2 done", "release-notes needs you", "Tests passed. May I open the pull request?", "Sample hive")
        assertEquals(
            listOf("release-notes, needs you, Wants to open the PR", "team-planner, working, Splitting the work", "ios-builder, working, Running the tests",
                "code-review, working, Reading a change", "test-runner, done, 110 tests", "docs-writer, done, Guide finished", "help-desk, standby, Free"),
            cells(),
        )
    }

    @Test @Config(qualifiers = "tr-rTR") fun inTurkish() {
        assertEquals("Kovan-Z", label())
        phone.onNodeWithText("Kovan").assertIsDisplayed()
        shows("1 ajan sizi bekliyor", "3 çalışıyor · 1 beklemede · 2 bitti", "release-notes sizi bekliyor", "Testler geçti. PR'ı açayım mı?", "Örnek kovan")
        assertEquals(
            listOf("release-notes, sizi bekliyor, PR'ı açmak istiyor", "team-planner, çalışıyor, İşi bölüyor", "ios-builder, çalışıyor, Testleri koşuyor",
                "code-review, çalışıyor, Bir değişikliği okuyor", "test-runner, bitti, 110 test", "docs-writer, bitti, Rehber bitti", "help-desk, beklemede, Boşta"),
            cells(),
        )
    }

    /** Large letters get larger cells, two in a row, and no line leaves its cell or lies on the next one. */
    @Test @Config(qualifiers = "tr-rTR", fontScale = 2f) fun withLargeLetters() {
        val cells = phone.onAllNodesWithTag("cell", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(7, cells.size)
        // Where they are laid out, not what of them is on the screen: most cells are below its edge.
        assertEquals(2, cells.count { it.positionInRoot.y == cells.first().positionInRoot.y })
        for (cell in cells) {
            val lines = cell.children.filter { SemanticsProperties.Text in it.config }.map { it.positionInRoot.y - cell.positionInRoot.y to it.size.height }
            assertEquals(3, lines.size)
            assertTrue("$lines", lines.zipWithNext().all { (upper, lower) -> upper.first + upper.second <= lower.first + 1 })
            // A cell ends in a point: its straight sides end at three quarters of its height.
            assertTrue("$lines in ${cell.size}", lines.last().run { first + second } <= cell.size.height * 0.8f)
        }
    }

    private fun showsEnglish() {
        assertEquals("Hive-Z", label())
        shows("1 agent needs you", "3 working · 1 standby · 2 done", "Sample hive")
        assertEquals("release-notes, needs you, Wants to open the PR", cells().first())
    }

    /** A phone in a language the app does not have reads English everywhere, in the sample hive too. */
    @Test @Config(qualifiers = "de-rDE") fun inAnotherLanguage() = showsEnglish()

    /** Japanese has one form for one and for many. The sentence is English, so English decides. */
    @Test @Config(qualifiers = "ja-rJP") fun whereOneAndManyAreTheSame() = showsEnglish()

    /** On such a phone too the screen must reach its activity, or it can start nothing and ask for nothing. */
    @Test @Config(qualifiers = "ja-rJP") fun theScreenStillKnowsItsActivity() {
        var found: Activity? = null
        phone.activity.runOnUiThread {
            phone.activity.setContent { InTheLanguageOfTheTexts { found = generateSequence(LocalContext.current) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity } } }
        }
        phone.waitForIdle()
        assertSame(phone.activity, found)
    }

    /** Arabic is read from right to left and has its own digits. The app's texts are English there, and so are its numbers and its direction. */
    @Test @Config(qualifiers = "ar-rEG-ldrtl") fun whereReadingBeginsAtTheRight() {
        showsEnglish()
        fun everyone(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::everyone)
        val directions = everyone(phone.onRoot(useUnmergedTree = true).fetchSemanticsNode()).filter { it.config.contains(SemanticsProperties.Text) }.map { it.layoutInfo.layoutDirection }
        assertTrue(directions.size > 10)
        assertEquals(setOf(LayoutDirection.Ltr), directions.toSet())
    }

    private fun builder() = cells().single { it.startsWith("ios-builder") }

    @Test @Config(qualifiers = "en-rUS") fun theHiveGoesOnWhileSomebodyLooks() {
        assertEquals("ios-builder, working, Running the tests", builder())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(25))
        phone.mainClock.advanceTimeBy(26_000)
        assertEquals("ios-builder, done", builder().substringBeforeLast(","))
        shows("2 working · 1 standby · 3 done")
    }

    /** While the phone sleeps its timers stand still and the clock goes on. */
    @Test @Config(qualifiers = "en-rUS") fun whoComesBackSeesTheHiveOfNow() {
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(80))
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        shows("1 working · 1 standby · 4 done")
    }
}
