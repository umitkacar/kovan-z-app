package io.github.umitkacar.kovanz

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.contract.Work
import io.github.umitkacar.kovanz.link.ComputerTitle
import io.github.umitkacar.kovanz.talk.GivenCard
import io.github.umitkacar.kovanz.talk.StopButton
import io.github.umitkacar.kovanz.talk.Stopping
import io.github.umitkacar.kovanz.talk.WorkLine
import io.github.umitkacar.kovanz.tasks.TaskRow
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** TalkBack puts these words into a sentence of its own: "Double-tap to ...", and in Turkish "... için iki kez dokunun". They have to go on with it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class WhatATouchDoesTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var language by mutableStateOf(Locale.ENGLISH)

    private fun draw(page: @Composable () -> Unit) { phone.setContent { InTheLanguageOfTheTexts(language) { HiveTheme { page() } } }; phone.waitForIdle() }

    private fun says(tag: String, english: String?, turkish: String?, touch: SemanticsPropertyKey<AccessibilityAction<() -> Boolean>> = SemanticsActions.OnClick) {
        for ((one, words) in listOf(Locale.ENGLISH to english, Locale.forLanguageTag("tr") to turkish)) {
            phone.runOnIdle { language = one }
            phone.waitForIdle()
            assertEquals("$tag, ${one.language}", words, phone.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(touch)?.label)
        }
    }

    @Test fun herStepsAreShownAndHidden() {
        draw { WorkLine(Work(1, 0, 0, 0, 0, listOf(Work.Step("Read", "Hive.swift", true)))) }
        says("work", "show the steps", "adımları göstermek")
        phone.onNodeWithTag("work").performClick()
        says("work", "hide the steps", "adımları gizlemek")
    }

    @Test fun whatSheDoesIsInterrupted() {
        val stopping = Stopping().also { it.show("t1") }
        draw { StopButton(stopping) {} }
        says("stop", "stop what she is doing now", "şu an yaptığı işi durdurmak")
    }

    @Test fun theNameOverTheHiveShowsTheComputers() {
        draw { ComputerTitle("studio", somebodyWaits = false) {} }
        says("computer", "show your computers", "bilgisayarlarınızı göstermek")
    }

    @Test fun aFileThatIsHeldLeavesTheTalk() {
        draw { GivenCard(GivenFile("a".repeat(32), "notes.txt", FileKind.TEXT, 5, "b".repeat(64), 1), isLoading = false, trouble = null, open = {}) {} }
        says("given", "take it out of the talk", "sohbetten kaldırmak", SemanticsActions.OnLongClick)
    }

    private fun drawsWhatCannotBeShown() = draw { GivenCard(GivenFile("a".repeat(32), "notes.zip", FileKind.OTHER, 5, "b".repeat(64), 1), isLoading = false, trouble = null, open = {}) {} }
    private fun asks() = phone.onAllNodesWithText("Take this file out of the talk?").fetchSemanticsNodes().size

    /** A tap would do nothing there, so nobody is told that there is one. */
    @Test fun aFileThatCannotBeShownCanOnlyLeaveTheTalk() {
        drawsWhatCannotBeShown()
        says("given", "take it out of the talk", "sohbetten kaldırmak", SemanticsActions.OnLongClick)
        phone.runOnIdle { language = Locale.ENGLISH }
        phone.waitForIdle()
        assertEquals("no tap is offered", false, SemanticsActions.OnClick in phone.onNodeWithTag("given").fetchSemanticsNode().config)
        phone.onNodeWithTag("given").performTouchInput { click() }
        phone.waitForIdle()
        assertEquals(0, asks())
        phone.onNodeWithTag("given").performTouchInput { longClick() }
        phone.waitForIdle()
        assertEquals(1, asks())
    }

    /** Whoever has keys and no finger holds one of those that Compose takes for a touch. */
    @Test fun aHeldKeyTakesItOutToo() = takesItOut(KeyEvent.KEYCODE_ENTER)
    @Test fun soDoesTheSpaceBar() = takesItOut(KeyEvent.KEYCODE_SPACE)
    private fun takesItOut(key: Int) {
        drawsWhatCannotBeShown()
        val window = phone.activity.window
        phone.beginsWithKeys(window)
        // Nothing else is on this page, so Tab leads nowhere and the keys begin here.
        assertTrue(phone.onNodeWithTag("given").isFocused)
        phone.key(window, key)
        assertEquals("a short press does nothing", 0, asks())
        phone.key(window, key, downs = 0..1)
        assertEquals(1, asks())
    }

    private fun draw(state: Task.State) = draw { TaskRow(Task("t", "p", "Write the notes", state, null, null, 0, 0, null, false), null, saysMine = false, 1_000, isLeaving = false, mayRemove = true, {}) {} }

    @Test fun aTaskThatWaitsIsTakenBack() {
        draw(Task.State.WAITING)
        says("task", "take it back", "geri almak", SemanticsActions.OnLongClick)
    }

    @Test fun aTaskThatIsDoneIsDeleted() {
        draw(Task.State.DONE)
        says("task", "delete it", "silmek", SemanticsActions.OnLongClick)
    }
}
