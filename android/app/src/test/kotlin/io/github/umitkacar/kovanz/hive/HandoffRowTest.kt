package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.layoutOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A handoff has no page of its own, so its row is the only place where its task can be read to the end. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1600dp")
class HandoffRowTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val long = (1..12).joinToString(" ") { "Look through part $it of the garden." } + " Do not touch the pond."

    private fun draw(task: String) {
        phone.setContent { HiveTheme { Handoff(Inbox.Item("handoff", "pending", "main", "h", null, null, null, false, "ada", "lin"), task, "5 min") } }
        phone.waitForIdle()
    }
    private fun row() = phone.onNodeWithTag("handoff")
    private fun tap() = row().fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label
    private fun heard() = row().fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    private fun unfoldsAndFolds(most: Int) {
        draw(long)
        fun layout() = phone.layoutOf(phone.onNodeWithText(long, useUnmergedTree = true))
        fun isCut() = layout().lineCount == most && layout().isLineEllipsized(most - 1)
        assertTrue("or this shows nothing", isCut())
        assertEquals("show the whole task", tap())
        assertTrue("the ear has it whole all the time", long in heard())
        row().performClick()
        phone.waitForIdle()
        phone.isWhole(long, lines = 99)
        assertEquals("show less of it", tap())
        row().performClick()
        phone.waitForIdle()
        assertTrue("it is folded again", isCut())
        assertEquals("show the whole task", tap())
        assertTrue(long in heard())
    }
    @Test fun aTapShowsTheWholeTaskAndASecondOneFoldsIt() = unfoldsAndFolds(2)
    @Test @Config(qualifiers = "en-rUS-w320dp-h4000dp", fontScale = 2f) fun soItDoesInTheLargestLetters() = unfoldsAndFolds(6)

    /** Nothing would happen there. */
    @Test fun whatStandsThereWholeCannotBeTapped() {
        draw("review the path")
        phone.isWhole("review the path")
        assertEquals(false, SemanticsActions.OnClick in row().fetchSemanticsNode().config)
    }
}
