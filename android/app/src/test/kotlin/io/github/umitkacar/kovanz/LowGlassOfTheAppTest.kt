package io.github.umitkacar.kovanz

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.link.AppModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** As LowGlassTest, in the whole app: a new task under the line that says that it is a sample, and the first page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w800dp-h360dp-land-xhdpi")
class LowGlassOfTheAppTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    private fun say(@StringRes words: Int) = phone.activity.getString(words)
    private fun isThere(what: SemanticsMatcher) = phone.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()
    /** By the action and not by the finger: on a low glass most places are reached only by scrolling. */
    private fun press(@StringRes words: Int) {
        val place = (hasText(say(words)) or hasContentDescription(say(words))) and hasClickAction()
        phone.waitUntil(20_000) {
            phone.waitForIdle()
            for (i in phone.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().indices) if (!isThere(place)) try { phone.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(place) } catch (_: AssertionError) {}
            isThere(place)
        }
        phone.onAllNodes(place).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        phone.waitForIdle()
    }
    private fun begins() {
        phone.waitUntil(20_000) { phone.waitForIdle(); ViewModelProvider(phone.activity)[AppModel::class.java].isKnown }
        phone.waitForIdle()
    }

    private fun writesATask() {
        begins()
        press(R.string.look_around)
        press(R.string.tasks)
        press(R.string.new_task)
        phone.waitUntil(20_000) { phone.waitForIdle(); phone.onAllNodesWithTag("project").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithTag("text").performTextInput("Water the beds")
    }
    private fun button() = phone.onNodeWithTag("give").fetchSemanticsNode().id
    private fun newTask() {
        writesATask()
        val button = button()
        phone.keyboard()
        assertEquals("the same button: whoever hears the page may stand on it", button, button())
        phone.fieldStandsAboveTheKeyboard("the task", phone.onNodeWithTag("text"))
        phone.standsAboveTheKeyboard("its button", phone.onNodeWithTag("give"))
        phone.standsAboveTheKeyboard("that it is a sample", phone.onNodeWithText(say(R.string.only_a_sample)))
        phone.onNodeWithTag("text").assertIsFocused()
        phone.keyboard(0)
        phone.onNodeWithTag("text").assertIsFocused()
        phone.onNodeWithText(say(R.string.new_task)).assertExists()
        assertEquals("one button, wherever it stands", button, button())
    }
    @Test fun aNewTask() = newTask()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi") fun aNewTaskInTurkish() = newTask()
    @Test @Config(fontScale = 2f) fun aNewTaskInTheLargestLetters() = newTask()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun aNewTaskInTheLargestLettersInTurkish() = newTask()

    /** Low and narrow, as a small phone upright or half of a shared glass: beside the button nothing would be left for the letters. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h569dp-port-xhdpi") fun onANarrowGlassTheTaskHasTheWholeWidth() {
        writesATask()
        phone.keyboard(340)
        phone.fieldStandsAboveTheKeyboard("the task", phone.onNodeWithTag("text"), 340)
        val width = phone.onNodeWithTag("text").fetchSemanticsNode().size.width / phone.density.density
        assertEquals("width for the letters: $width", true, width >= 200)
        phone.standsAboveTheKeyboard("its button", phone.onNodeWithTag("give").performScrollTo(), 340)
    }

    private fun link(keyboard: Int = LowGlass.KEYBOARD) {
        begins()
        val field = phone.onNode(hasSetTextAction())
        field.performScrollTo().performClick()
        field.performTextInput("kovan://")
        phone.keyboard(keyboard)
        phone.fieldStandsAboveTheKeyboard("the link", field, keyboard)
    }
    @Test fun theLinkOfAComputer() = link()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun theLinkOfAComputerInTheLargestLetters() = link()
    /** As seen in the walk: upright there is room, and yet the field stood under the keyboard, for the page did not come up to it. */
    @Test @Config(qualifiers = "tr-rTR-w411dp-h914dp-port-xhdpi") fun uprightTheLinkComesUpToo() = link(336)
    @Test @Config(qualifiers = "en-rUS-w411dp-h914dp-port-xhdpi", fontScale = 2f) fun uprightTheLinkComesUpInTheLargestLetters() = link(336)
}
