package io.github.umitkacar.kovanz.sample

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.waitsForTheSample
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** A stranger looks at the sample first. No page of it may say that it cannot show something, and every terminal takes keys. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NothingIsMissingInTheSampleTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    /** What a page says when it could not read something. */
    private val failures = listOf(
        R.string.screen_not_certain, R.string.line_is_broken, R.string.line_broke_before_a_picture, R.string.line_broke_again, R.string.terminal_closed, R.string.terminal_needs_newer, R.string.her_last_picture,
        R.string.window_has_changed, R.string.key_too_late, R.string.not_now, R.string.not_yet, R.string.nothing_to_read, R.string.not_kept_with_git, R.string.needs_newer_kovan_app,
        R.string.took_too_long_to_compare, R.string.this_agent_has_ended, R.string.the_kovan_app_on_the_computer, R.string.the_computer_did_not_look_the,
        R.string.the_computer_did_not_answer_look, R.string.computer_does_not_answer, R.string.mac_unreachable, R.string.could_not_sign, R.string.no_agent_here,
        R.string.no_record_of_this_talk, R.string.there_is_no_record_of_this, R.string.cannot_be_shown, R.string.read_only_split, R.string.read_only_managed,
        R.string.read_only_old_core, R.string.read_only_not_certain,
    )

    private fun word(id: Int) = phone.activity.getString(id)
    private fun said(): Set<String> = phone.onAllNodes(SemanticsMatcher("anything") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }.toSet()
    private fun failed(): List<String> { val seen = said(); return failures.map(::word).filter { it in seen } }
    private fun isWhole(where: String, vararg known: Int) = assertEquals(where, known.map(::word).toSet(), failed().toSet())

    private fun pass() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        phone.mainClock.advanceTimeBy(1_000)
        phone.waitForIdle()
    }
    private fun until(done: () -> Boolean) = phone.waitUntil(20_000) { pass(); done() }
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }
    private fun stands(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun press(id: Int) = phone.onNodeWithText(word(id)).performClick()
    /** Off, the key is still there. */
    private fun takesKeys() = phone.onAllNodesWithContentDescription(word(R.string.open_the_keyboard)).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false

    private fun herPages(name: String) {
        phone.onNode(hasTestTag("agent") and hasText(name)).performClick()
        until { takesKeys() || failed().isNotEmpty() }
        isWhole("the terminal of $name")
        assertEquals("the terminal of $name takes keys", true, takesKeys())
        press(R.string.talk)
        until { word(R.string.reading_the_talk) !in said() }
        isWhole("the talk of $name")
        phone.onNodeWithContentDescription(word(R.string.search)).performClick()
        until { stands("search") }
        isWhole("the search in the talk of $name")
        back()
        until { stands("title") }
        phone.onNodeWithTag("more").performClick()
        press(R.string.changes_in_this_folder)
        until { stands("changes") && !stands("waits") }
        // Known: the sample has prepared the changes of one agent alone. With more of them this line goes.
        if (name == "ios-builder") isWhole("what $name has changed") else isWhole("what $name has changed", R.string.nothing_to_read, R.string.not_kept_with_git)
        back()
        until { stands("title") }
        back()
        until { stands("agent") }
    }

    private fun everyPage() {
        phone.waitsForTheSample()
        isWhole("the hive")
        phone.onNodeWithContentDescription(word(R.string.list)).performClick()
        until { stands("agent") }
        val names = ViewModelProvider(phone.activity)[AppModel::class.java].sample!!.reading.sessions.single().panes.map { it.name }
        assertEquals(7, names.size)
        names.forEach(::herPages)
        press(R.string.tab_inbox)
        isWhole("the Inbox")
        press(R.string.what_happened)
        until { stands("did") }
        isWhole("what happened")
        back()
        press(R.string.tasks)
        until { stands("tasks") }
        isWhole("the tasks")
        press(R.string.new_task)
        until { stands("text") }
        isWhole("a new task")
        back(); back()
        until { stands("begins") }
        phone.onNodeWithTag("begins").performClick()
        until { phone.onAllNodesWithText(word(R.string.in_which_project)).fetchSemanticsNodes().isNotEmpty() }
        isWhole("a new agent")
        back()
        press(R.string.settings)
        isWhole("the settings")
        phone.onNodeWithText(word(R.string.help)).performScrollTo().performClick()
        // Here it is a question, and its answer stands under it.
        isWhole("the help", R.string.computer_does_not_answer)
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h1600dp") fun inEnglish() = everyPage()
    @Test @Config(qualifiers = "tr-rTR-w400dp-h1600dp") fun inTurkish() = everyPage()
}
