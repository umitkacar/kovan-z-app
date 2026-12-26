package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
