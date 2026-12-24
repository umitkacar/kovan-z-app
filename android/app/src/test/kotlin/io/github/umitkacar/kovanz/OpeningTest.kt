package io.github.umitkacar.kovanz

import android.app.Activity
import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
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
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    @Before fun theSampleIsThere() = phone.waitsForTheSample()

    private fun shows(vararg texts: String) = texts.forEach { phone.onNodeWithText(it).assertExists() }
    private fun label() = phone.activity.packageManager.getApplicationLabel(phone.activity.applicationInfo).toString()
    private fun cells() = phone.onAllNodesWithTag("cell").fetchSemanticsNodes()
        .map { it.config.getOrNull(SemanticsProperties.ContentDescription)!!.single() }

    @Test @Config(qualifiers = "en-rUS-w400dp-h1600dp") fun inEnglish() {
        assertEquals("Hive-Z", label())
        phone.onNode(hasText("Hive") and isHeading()).assertIsDisplayed()
        shows("1 agent needs you", "3 working · 1 standby · 2 done", "release-notes needs you", "Tests passed. May I open the pull request?", "Sample hive")
        assertEquals(
            listOf("release-notes, needs you, Wants to open the PR", "team-planner, working, Splitting the work", "ios-builder, working, Running the tests",
                "code-review, working, Reading a change", "test-runner, done, 110 tests", "docs-writer, done, Guide finished", "help-desk, standby, Free"),
            cells(),
        )
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h1600dp") fun inTurkish() {
        assertEquals("Kovan-Z", label())
        phone.onNode(hasText("Kovan") and isHeading()).assertIsDisplayed()
        shows("1 ajan sizi bekliyor", "3 çalışıyor · 1 beklemede · 2 bitti", "release-notes sizi bekliyor", "Testler geçti. PR'ı açayım mı?", "Örnek kovan")
        assertEquals(
            listOf("release-notes, sizi bekliyor, PR'ı açmak istiyor", "team-planner, çalışıyor, İşi bölüyor", "ios-builder, çalışıyor, Testleri koşuyor",
                "code-review, çalışıyor, Bir değişikliği okuyor", "test-runner, bitti, 110 test", "docs-writer, bitti, Rehber bitti", "help-desk, beklemede, Boşta"),
            cells(),
        )
    }

    /** Every line in the row, also one that stands beside something else. */
    private fun texts(of: SemanticsNode): List<SemanticsNode> = of.children.flatMap { if (SemanticsProperties.Text in it.config) listOf(it) else texts(it) }

    /** With large letters every agent has a row in place of a cell, and no line leaves its row or lies on the next one. */
    @Test @Config(qualifiers = "tr-rTR-w400dp-h3200dp", fontScale = 2f) fun withLargeLetters() {
        val rows = phone.onAllNodesWithTag("agent", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("a row for every agent", 7, rows.size)
        assertEquals("and no comb", 0, phone.onAllNodesWithTag("cell", useUnmergedTree = true).fetchSemanticsNodes().size)
        // Where they are laid out, not what of them is on the screen: most rows are below its edge.
        fun SemanticsNode.top() = positionInRoot.y
        fun SemanticsNode.bottom() = positionInRoot.y + size.height
        assertTrue("one row below the other", rows.zipWithNext().all { (upper, lower) -> upper.bottom() <= lower.top() })
        val lines = rows.map(::texts)
        fun words(line: SemanticsNode) = line.config[SemanticsProperties.Text].joinToString("") { it.text }
        assertEquals(listOf("release-notes", "team-planner", "ios-builder", "code-review", "test-runner", "docs-writer", "help-desk"), lines.map { words(it.first()) })
        assertEquals("her name, how she is and what she works on", listOf("release-notes", "sizi bekliyor", "PR'ı açmak istiyor"), lines.first().map(::words))
        for ((row, its) in rows.zip(lines)) {
            val where = its.map { "${words(it)} ${it.top()}..${it.bottom()}" }
            assertEquals("$where", 3, its.size)
            assertTrue("no line lies on the next: $where", its.zipWithNext().all { (upper, lower) -> upper.bottom() <= lower.top() + 1 })
            assertTrue("no line leaves its row: $where in ${row.top()}..${row.bottom()}", its.all {
                it.top() >= row.top() && it.bottom() <= row.bottom() && it.positionInRoot.x >= row.positionInRoot.x && it.positionInRoot.x + it.size.width <= row.positionInRoot.x + row.size.width
            })
            for (line in its) {
                val layout = mutableListOf<TextLayoutResult>().also { out -> phone.runOnUiThread { line.config[SemanticsActions.GetTextLayoutResult].action!!(out) } }.single()
                assertFalse("cut off: ${words(line)}", layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized))
            }
        }
    }

    private fun showsEnglish() {
        assertEquals("Hive-Z", label())
        shows("1 agent needs you", "3 working · 1 standby · 2 done", "Sample hive")
        assertEquals("release-notes, needs you, Wants to open the PR", cells().first())
    }

    /** A phone in a language the app does not have reads English everywhere, in the sample hive too. */
    @Test @Config(qualifiers = "de-rDE-w400dp-h1600dp") fun inAnotherLanguage() = showsEnglish()

    /** Japanese has one form for one and for many. The sentence is English, so English decides. */
    @Test @Config(qualifiers = "ja-rJP-w400dp-h1600dp") fun whereOneAndManyAreTheSame() = showsEnglish()

    /** On such a phone too the screen must reach its activity, or it can start nothing and ask for nothing. */
    @Test @Config(qualifiers = "ja-rJP-w400dp-h1600dp") fun theScreenStillKnowsItsActivity() {
        var found: Activity? = null
        phone.activity.runOnUiThread {
            phone.activity.setContent { InTheLanguageOfTheTexts { found = generateSequence(LocalContext.current) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity } } }
        }
        phone.waitForIdle()
        assertSame(phone.activity, found)
    }

    /** Arabic is read from right to left and has its own digits. The app's texts are English there, and so are its numbers and its direction. */
    @Test @Config(qualifiers = "ar-rEG-ldrtl-w400dp-h1600dp") fun whereReadingBeginsAtTheRight() {
        showsEnglish()
        fun everyone(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::everyone)
        val directions = everyone(phone.onRoot(useUnmergedTree = true).fetchSemanticsNode()).filter { it.config.contains(SemanticsProperties.Text) }.map { it.layoutInfo.layoutDirection }
        assertTrue(directions.size > 10)
        assertEquals(setOf(LayoutDirection.Ltr), directions.toSet())
    }

    private fun builder() = cells().single { it.startsWith("ios-builder") }

    @Test @Config(qualifiers = "en-rUS-w400dp-h1600dp") fun theHiveGoesOnWhileSomebodyLooks() {
        assertEquals("ios-builder, working, Running the tests", builder())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(25))
        phone.mainClock.advanceTimeBy(2_000)
        assertEquals("ios-builder, done", builder().substringBeforeLast(","))
        shows("2 working · 1 standby · 3 done")
    }

    /** While the phone sleeps its timers stand still and the clock goes on. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h1600dp") fun whoComesBackSeesTheHiveOfNow() {
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(80))
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        shows("1 working · 1 standby · 4 done")
    }
}
