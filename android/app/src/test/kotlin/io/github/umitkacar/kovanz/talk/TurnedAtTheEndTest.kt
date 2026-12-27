package io.github.umitkacar.kovanz.talk

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.waitsForTheSample
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole app on the sample: whoever reads the end of a talk still reads it when the phone is turned, folded or gets another window. Android makes the page anew each time. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TurnedAtTheEndTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    private fun opensTheTalk() {
        phone.waitsForTheSample()
        phone.onNodeWithContentDescription("List").performClick()
        val her = hasTestTag("agent") and hasText("docs-writer") and hasClickAction()
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(her)
        phone.onNode(her).performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("title").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithText("Talk").performClick()
        settles()
    }
    private fun settles() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(1_500); phone.waitForIdle() }
    /** The new size makes the page anew. [again]: once more before it has come to rest, as when Android tells of a fold in two steps. */
    private fun becomes(width: Int, height: Int, again: Boolean = true) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h${height}dp-${if (width > height) "land" else "port"}")
        if (again) phone.activityRule.scenario.recreate()
        settles()
        phone.activity.resources.configuration.run { assertTrue("$screenWidthDp x $screenHeightDp", screenWidthDp == width) }
    }
    private fun isAtTheEnd() {
        phone.onNodeWithText("Latest").assertDoesNotExist()
        phone.onNodeWithTag("copy").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h841dp-port-notnight-xhdpi") fun onAPhone() {
        opensTheTalk()
        isAtTheEnd()
        for ((width, height) in listOf(841 to 400, 400 to 841, 841 to 400)) { becomes(width, height); isAtTheEnd() }
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h841dp-port-notnight-xhdpi") fun onAPhoneThatIsMadeAnewOnce() {
        opensTheTalk()
        for ((width, height) in listOf(841 to 400, 400 to 841)) { becomes(width, height, again = false); isAtTheEnd() }
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h841dp-port-notnight-xhdpi") fun inTheMiddleOfASentence() {
        opensTheTalk()
        phone.onNodeWithTag("field").performTextInput("Please begin with")
        settles()
        becomes(841, 400)
        isAtTheEnd()
    }

    /** Narrow, broad, two pages, and back. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h841dp-port-notnight-xhdpi") fun onAPhoneThatUnfolds() {
        opensTheTalk()
        for ((width, height) in listOf(673 to 841, 841 to 673, 400 to 841)) { becomes(width, height); isAtTheEnd() }
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h841dp-port-notnight-xhdpi") fun inASmallWindow() {
        opensTheTalk()
        becomes(500, 400)
        isAtTheEnd()
    }

    /** They read there, and the end does not call them. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h841dp-port-notnight-xhdpi") fun whoeverHasGoneBackIsNotCalledToTheEnd() {
        opensTheTalk()
        // On its side her page has no tabs, so the talk is opened before.
        becomes(841, 400)
        repeat(4) { phone.onNodeWithTag("talk").performTouchInput { swipeDown() }; settles() }
        phone.onNodeWithText("Latest").assertIsDisplayed()
        becomes(500, 400)
        phone.onNodeWithText("Latest").assertIsDisplayed()
    }
}
