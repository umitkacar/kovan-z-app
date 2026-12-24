package io.github.umitkacar.kovanz.tasks

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.allCanBeHit
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.link.LocalComputerName
import java.util.Locale
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1600dp")
class TasksPageTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val ada = Task.Agent("ada", AgentId("1.2.3.4.5", "7.1"))
    private val projects = listOf(Project("a", "web-shop", "~/work/web-shop", 2, 1, asks = true), Project("b", "notes", "~/work/notes", 0, 1, asks = false), Project("c", "attic", null, 0, 1, asks = null))
    private fun task(id: String, state: Task.State, why: Task.Why? = null, agent: Task.Agent? = ada, result: String? = null, isCut: Boolean = false) =
        Task(id, "a", "text of $id", state, why, agent, 0, System.currentTimeMillis() - 300_500, result, isCut)

    private inner class Desk : TaskWay {
        var read: TasksRead = TasksRead.Page(emptyList(), projects)
        var answer: (UUID) -> GiveResult = { GiveResult.NoAnswer }
        var removal = RemoveResult.REMOVED
        val done = mutableListOf<String>()
        override suspend fun read() = read
        override suspend fun give(text: String, project: String, id: UUID): GiveResult { done += "give $project $text"; return answer(id) }
        override suspend fun drop(task: String): RemoveResult { done += "drop $task"; return end(task) }
        override suspend fun forget(task: String): RemoveResult { done += "forget $task"; return end(task) }
        private fun end(task: String) = removal.also { if (it == RemoveResult.REMOVED) read = (read as TasksRead.Page).let { page -> page.copy(tasks = page.tasks.filter { one -> one.id != task }) } }
    }
    private val desk = Desk()
    private val chosen = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private var closed = 0

    private fun draw(vararg tasks: Task, mayGive: Boolean = true, last: String? = null, reading: HiveReading = HiveReading().read(emptyList(), 1)) {
        if (desk.read is TasksRead.Page) desk.read = TasksRead.Page(tasks.toList(), projects)
        val room = TaskRoom(desk, pauseMs = 1)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalComputerName provides ownName) { TasksPage(room, reading, mayGive, last, { chosen += it }, { _, pane, name -> opened += "${pane.id} $name" }) { closed += 1 } } } } }
        settle()
    }
    private var ownName: String? = null
    @Test fun aNewTaskSaysToWhichComputerItGoes() {
        ownName = "studio"
        draw()
        press("New task")
        assertEquals(listOf("Computer: studio"), texts("whose"))
    }
    private fun settle() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(100); phone.waitForIdle() }
    private fun texts(tag: String) = phone.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun press(words: String) { phone.onNodeWithText(words).performClick(); settle() }

    @Test fun theGroupsStandInTheOrderInWhichAPersonNeedsThem() {
        draw(task("d", Task.State.DONE, result = "all\ngood"), task("w", Task.State.WAITING, Task.Why.BUSY, agent = null), task("n", Task.State.NEEDS_YOU), task("o", Task.State.WORKING), task("u", Task.State.UNKNOWN, Task.Why.ENDED))
        assertEquals(listOf("Waiting for you", "At work", "Next in line", "Finished"), texts("head"))
        assertEquals(5, texts("task").size)
        phone.onNodeWithText("web-shop · 5 min").assertExists()
        phone.onNodeWithText("unknown · ada · web-shop · 5 min").assertExists()
        phone.onNodeWithText("She works on something else. This comes next.").assertExists()
        phone.onNodeWithText("all good").assertExists()
        phone.onNodeWithText("The computer keeps the text of your tasks.").assertExists()
        phone.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, closed)
    }

    @Test fun anEmptyListSaysHowToBegin() {
        draw()
        phone.onNodeWithText("Nothing to do").assertExists()
        press("New task")
        phone.onNodeWithText("What shall be done?").assertExists()
    }

    @Test fun whoMayNotWriteOnlyReads() {
        draw(task("w", Task.State.WAITING, Task.Why.FULL), mayGive = false)
        phone.onNodeWithText("New task").assertDoesNotExist()
        assertEquals(null, phone.onAllNodesWithTag("task")[0].fetchSemanticsNode().config.getOrNull(SemanticsActions.OnLongClick))
        phone.onAllNodesWithTag("task")[0].performClick()
        settle()
        phone.onNodeWithTag("remove").assertDoesNotExist()
    }

    @Test fun anOlderComputerAndASilentOneAreNamed() {
        desk.read = TasksRead.OldHost
        draw()
        phone.onNodeWithText("The computer is not ready for tasks").assertExists()
        phone.onNodeWithText("New task").assertDoesNotExist()
    }

    @Test fun aSilentComputerIsNamedOnEachPage() {
        draw(task("d", Task.State.DONE, result = "good"), reading = HiveReading().read(emptyList(), 1).lost())
        phone.onNodeWithTag("old").assertExists()
        phone.onAllNodesWithTag("task")[0].performClick()
        settle()
        phone.onNodeWithTag("old").assertExists()
    }

    @Test fun aTaskIsGivenToTheProjectOfTheLastTime() {
        draw(task("d", Task.State.DONE), last = "c")
        press("New task")
        phone.onAllNodesWithTag("project")[2].assertIsSelected()
        assertEquals(listOf("The computer cannot tell whether agents ask you first in this project."), warning())
        phone.onNodeWithText("Give the task").assertIsNotEnabled()
        phone.onNodeWithTag("text").performTextInput("Run the tests")
        phone.onNodeWithContentDescription("What shall be done?").assertExists("a name for the ear, also when something is written")
        phone.onAllNodesWithTag("project")[1].assertHeightIsAtLeast(48.dp).performClick()
        settle()
        assertEquals("it is read before the task goes", listOf("In this project agents work without asking you first."), warning())
        phone.onAllNodesWithTag("project")[0].performClick()
        settle()
        assertEquals(emptyList<String>(), warning())
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        phone.onNodeWithText("Give the task").assertIsEnabled()
        press("Give the task")
        assertEquals(listOf("give a Run the tests") to listOf("a"), desk.done to chosen)
        phone.onNodeWithTag("tasks").assertIsDisplayed()
        press("New task")
        phone.onNodeWithText("What shall be done?").assertExists()
    }
    private fun warning() = phone.onAllNodesWithTag("warning").fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text } }

    /** A foot in such letters was a lid over the page, and two lines of them hold three words of a task. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersATaskIsFoundAndGiven() {
        val long = "Look through the garden and tell me what has changed"
        draw(task("d", Task.State.DONE).copy(text = long))
        phone.isWhole(long, lines = 6)
        phone.onNodeWithText("New task").performScrollTo().performClick()
        settle()
        phone.onNodeWithTag("text").performTextInput("Run the tests")
        phone.onAllNodesWithTag("project")[1].performScrollTo().performClick()
        settle()
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        phone.isWhole("Give the task")
        phone.onNodeWithText("Give the task").performScrollTo().assertIsDisplayed().performClick()
        settle()
        assertEquals(listOf("give b Run the tests"), desk.done)
    }

    @Test fun allThatCanBePressedHasRoomForAFinger() {
        draw(task("d", Task.State.DONE))
        phone.allCanBeHit()
        press("New task")
        phone.allCanBeHit()
    }

    @Test fun whatWasNotTakenIsSaidAndTheTextStays() {
        draw(task("d", Task.State.DONE))
        press("New task")
        phone.onNodeWithTag("text").performTextInput("x")
        for ((why, words) in listOf(GiveResult.NoProject to "This folder is not there any more.", GiveResult.BadText to "The computer cannot take this text.",
            GiveResult.NoClaude to "Claude Code was not found on the computer, so no agent was started. Install it there, or start kovan-app from a terminal that knows it.",
            GiveResult.TooMany to "Too many tasks are open. Take some back, or wait until some are finished.", GiveResult.Clock to "The clocks of the phone and the computer are too far apart.",
            GiveResult.NotAllowed to "The computer does not allow it from this phone.")) {
            desk.answer = { why }
            press("Give the task")
            assertEquals(listOf(words), texts("refusal"))
        }
        desk.answer = { GiveResult.NoAnswer }
        press("Give the task")
        assertEquals(listOf("The computer did not answer. Sending again is safe: it is one task only."), texts("refusal"))
        phone.onNodeWithText("Send again").assertIsEnabled()
        phone.onNodeWithTag("text").performTextInput("y")
        settle()
        assertEquals("an old refusal is not about the new text", emptyList<String>(), texts("refusal"))
        phone.onNodeWithContentDescription("Back").performClick()
        settle()
        press("New task")
        phone.onNodeWithText("What shall be done?").assertDoesNotExist()
    }

    @Test fun aTaskShowsHerAnswerAndTheWayToHer() {
        val pane = Pane("%4", "docs", "claude", Pane.State.BLOCKED, null, false, Reach(ada.id, true, null, false, null, emptyList()))
        draw(task("n", Task.State.NEEDS_YOU, result = "half", isCut = true), reading = HiveReading().read(listOf(Session("s", "s", listOf(pane))), 1))
        phone.onAllNodesWithTag("task")[0].performClick()
        settle()
        for (words in listOf("needs you", "text of n", "half", "Only the beginning. The whole answer is in her talk.")) phone.onNodeWithText(words).assertExists()
        phone.onNodeWithTag("remove").assertDoesNotExist()
        press("Answer her")
        assertEquals(listOf("%4 docs"), opened)
    }

    @Test fun aWaitingTaskIsTakenBackAndAFinishedOneIsAskedAbout() {
        draw(task("w", Task.State.WAITING, Task.Why.BUSY), task("d", Task.State.DONE))
        phone.onNodeWithText("text of w").performClick()
        settle()
        phone.onNodeWithTag("remove").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        settle()
        assertEquals(listOf("drop w"), desk.done)
        phone.onNodeWithTag("tasks").assertIsDisplayed()
        phone.onAllNodesWithTag("task")[0].performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        phone.onNodeWithText("Delete this task?").assertIsDisplayed()
        press("Cancel")
        assertEquals("a no deletes nothing", 1, desk.done.size)
        phone.onAllNodesWithTag("task")[0].performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        press("Delete")
        assertEquals(listOf("drop w", "forget d"), desk.done)
        phone.onNodeWithText("Nothing to do").assertExists()
    }

    @Test fun whatCouldNotBeRemovedIsSaid() {
        desk.removal = RemoveResult.UNDERWAY
        draw(task("w", Task.State.WAITING, Task.Why.BUSY))
        phone.onAllNodesWithTag("task")[0].performClick()
        settle()
        phone.onNodeWithTag("remove").performClick()
        settle()
        assertEquals(listOf("She has begun already."), texts("trouble"))
        press("OK")
        phone.onNodeWithTag("one").assertIsDisplayed()
    }

    @Test fun aTimeIsSaidInOneUnit() {
        assertEquals(listOf("0 sec", "59 sec", "1 min", "2 hr"), listOf(-5L, 59_999L, 60_000L, 7_300_000L).map { duration(it, Locale.US) })
        assertEquals("5 dk.", duration(300_000, Locale.forLanguageTag("tr")))
    }
}
