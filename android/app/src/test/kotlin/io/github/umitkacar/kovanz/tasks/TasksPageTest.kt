package io.github.umitkacar.kovanz.tasks

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.allCanBeHit
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.link.LocalSameProject
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.link.SameProject
import io.github.umitkacar.kovanz.talk.FileBasket
import io.github.umitkacar.kovanz.talk.FileWay
import io.github.umitkacar.kovanz.talk.LimitsRead
import io.github.umitkacar.kovanz.talk.Picked
import io.github.umitkacar.kovanz.talk.PutResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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

    private inner class Desk : TaskWay, FileWay {
        var read: TasksRead = TasksRead.Page(emptyList(), projects)
        var answer: (UUID) -> GiveResult = { GiveResult.NoAnswer }
        var removal = RemoveResult.REMOVED
        val done = mutableListOf<String>()
        /** How often the page has asked for its list. */
        var reads = 0
        override suspend fun read() = read.also { reads++ }
        var limits: LimitsRead = LimitsRead.Takes(FileLimits(mapOf(FileKind.TEXT to 1_000L), 2, withTasks = true))
        val went = mutableListOf<List<UUID>>()
        override suspend fun give(text: String, project: String, id: UUID, files: List<UUID>): GiveResult { done += "give $project $text"; went += files; return answer(id) }
        override suspend fun limits() = limits
        override suspend fun put(bytes: ByteArray, name: String, id: UUID) = PutResult.There
        override suspend fun forget(id: UUID) { done += "throw away" }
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
        turns.setContent {
            // A new one when Android has ended the app, as in the model.
            key(starts) {
                room = remember { newRoom() }
                InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalComputerName provides ownName, LocalSameProject provides alsoOn) { TasksPage(room, reading, mayGive, last, { chosen += it }, { _, pane, name -> opened += "${pane.id} $name" }) { closed += 1 } } } }
            }
        }
        settle()
    }
    private val turns = StateRestorationTester(phone)
    private lateinit var room: TaskRoom
    @get:Rule val place = TemporaryFolder()
    /** Files that another app hands over come in beside the page. */
    private var works: CoroutineScope? = null
    private fun newRoom() = TaskRoom(desk, desk, pauseMs = 1, scope = works, memory = TalkMemory(File(place.root, "talk")))
    /** Another number: the app begins anew, and Android has kept nothing of the page. */
    private var starts by mutableIntStateOf(0)
    private fun attach(name: String) { phone.runOnIdle { runBlocking { room.bring(listOf(Picked(name))) } }; settle() }
    private var ownName: String? = null
    private var alsoOn: (ProjectWord?) -> List<Pair<String, SameProject>> = { emptyList() }
    @Test fun aNewTaskSaysToWhichComputerItGoes() {
        ownName = "studio"
        draw()
        press("New task")
        assertEquals(listOf("Computer: studio"), texts("whose"))
    }

    /** The word of a project is that of an agent in its folder. Where nobody works, or no folder is known, nothing is said. */
    @Test fun aNewTaskSaysWhereElseItsProjectIsOpen() {
        val shop = ProjectWord("s".repeat(22), "main", true)
        val attic = ProjectWord("a".repeat(22), "main", true)
        alsoOn = { word -> listOf(shop to "studio", attic to "barn").filter { it.first == word }.map { it.second to SameProject("b", "main", true, false) } }
        fun pane(id: String, folder: String?, project: ProjectWord?) = Pane(id, id, "claude", Pane.State.IDLE, null, false, Reach(null, false, null, false, null, emptyList(), folder = folder, project = project))
        val panes = listOf(pane("%1", null, attic), pane("%2", "~/work/web-shop", null), pane("%3", "~/work/web-shop", shop))
        draw(last = "a", reading = HiveReading().read(listOf(Session("s", "s", panes)), 1))
        press("New task")
        fun said() = phone.onAllNodesWithTag("elsewhere").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString { it.text } }
        assertEquals(listOf("The same project and the same branch are open on studio."), said())
        phone.onAllNodesWithTag("project")[1].performClick()
        settle()
        assertEquals("nobody works there", emptyList<String>(), said())
        phone.onAllNodesWithTag("project")[2].performClick()
        settle()
        assertEquals("nobody knows where that is", emptyList<String>(), said())
    }
    private fun settle() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(100); phone.waitForIdle() }
    private fun texts(tag: String) = phone.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun press(words: String) { phone.onNodeWithText(words).performClick(); settle() }

    /** Long before it reads by itself again. */
    @Test fun aPullReadsTheListOfNow() {
        draw()
        val before = desk.reads
        desk.read = TasksRead.Page(listOf(task("n", Task.State.NEEDS_YOU)), projects)
        phone.onNodeWithTag("tasks").performTouchInput { swipeDown(startY = height * 0.2f, endY = height * 0.9f) }
        settle()
        assertEquals(1, desk.reads - before)
        phone.onNodeWithText("text of n").assertExists()
    }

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

    /** A sentence is asked for only where there is a button for it. */
    @Test fun withoutAProjectThePageSaysWhatComesFirst() {
        desk.read = TasksRead.Page(emptyList(), emptyList())
        turns.setContent {
            room = remember { TaskRoom(desk, desk, pauseMs = 1) }
            InTheLanguageOfTheTexts { HiveTheme { TasksPage(room, HiveReading().read(emptyList(), 1), true, null, {}, { _, _, _ -> }) {} } }
        }
        settle()
        val asks = "Write one sentence, choose a project, and an agent begins."
        phone.onNodeWithText("No agent has worked in a folder here yet. Start the first one at the computer.", substring = true).assertExists()
        phone.onNodeWithText(asks, substring = true).assertDoesNotExist()
        phone.onNodeWithTag("new").assertDoesNotExist()
        desk.read = TasksRead.Page(emptyList(), projects)
        phone.runOnIdle { runBlocking { room.refresh() } }
        settle()
        phone.onNodeWithText(asks, substring = true).assertExists()
        phone.onNodeWithTag("new").assertExists()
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

    /** The hive is live, and the page's own call has failed: with an error, or without an answer. */
    @Test fun onlyAComputerThatIsSilentIsCalledUnreachable() {
        desk.read = TasksRead.Lost(Notice(R.string.server_error, "503: busy"))
        draw()
        fun old() = phone.onAllNodesWithTag("old").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString("|") { it.text } }
        assertEquals(listOf("Server error 503: busy|No data yet."), old())
        phone.onNodeWithText("What can I do?").assertDoesNotExist()
        desk.read = TasksRead.Lost()
        phone.runOnIdle { runBlocking { room.refresh() } }
        settle()
        assertEquals(listOf("Computer unreachable|No data yet."), old())
        desk.read = TasksRead.Page(emptyList(), projects)
        phone.runOnIdle { runBlocking { room.refresh() } }
        settle()
        assertEquals(emptyList<String>(), old())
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

    private val couldNotSign = "The phone could not sign, so nothing was sent. Unlock it and try again. If it stays so, unpair in Settings and pair again."

    @Test fun whatWasNotTakenIsSaidAndTheTextStays() {
        draw(task("d", Task.State.DONE))
        press("New task")
        phone.onNodeWithTag("text").performTextInput("x")
        for ((why, words) in listOf(GiveResult.NoProject to "This folder is not there any more.", GiveResult.BadText to "The computer cannot take this text.",
            GiveResult.NoClaude to "Claude Code was not found on the computer, so no agent was started. Install it there, or start kovan-app from a terminal that knows it.",
            GiveResult.TooMany to "Too many tasks are open. Take some back, or wait until some are finished.", GiveResult.Clock to "The clocks of the phone and the computer are too far apart.",
            GiveResult.NotAllowed to "The computer does not allow it from this phone.", GiveResult.Unsigned to couldNotSign)) {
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

    @Test fun aFileGoesWithTheTask() {
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        draw()
        press("New task")
        phone.onNodeWithTag("add").assertHeightIsAtLeast(48.dp).performClick()
        settle()
        for (way in listOf("Photos", "PDF or text")) phone.onNodeWithText(way).assertIsDisplayed()
        attach("a.txt")
        phone.onNodeWithText("Add a photo or a file").assertExists("one more has a place")
        attach("b.txt")
        assertEquals("none is offered that would be left out", 0, texts("add").size)
        assertEquals(2, texts("file").size)
        phone.onNodeWithTag("text").performTextInput("Look at them")
        phone.onNodeWithContentDescription("Remove b.txt").performClick()
        settle()
        assertEquals(listOf("throw away"), desk.done)
        phone.allCanBeHit()
        val ids = room.files.map { it.id }
        val reads = desk.reads
        press("Give the task")
        assertEquals(listOf(ids), desk.went)
        phone.onNodeWithTag("tasks").assertIsDisplayed()
        assertEquals("the list of the computer is read at once, and not at the next turn", reads + 1, desk.reads)
        press("New task")
        assertEquals("they went with the task", 0, texts("file").size)
    }

    /** It would start the task without them and not say so. */
    @Test fun anOlderComputerIsOfferedNoFile() {
        for (limits in listOf(LimitsRead.Takes(FileLimits(mapOf(FileKind.TEXT to 1_000L), 2)), LimitsRead.TakesNone, LimitsRead.Lost)) {
            desk.limits = limits
            if (limits is LimitsRead.Takes) draw() else { phone.onNodeWithContentDescription("Back").performClick(); settle() }
            press("New task")
            phone.onNodeWithTag("add").assertDoesNotExist()
        }
        // The line comes back while the page is open.
        desk.limits = LimitsRead.Takes(FileLimits(mapOf(FileKind.TEXT to 1_000L), 2, withTasks = true))
        phone.mainClock.advanceTimeBy(3_100)
        settle()
        phone.onNodeWithTag("add").assertIsDisplayed()
    }

    @Test fun aFileThatIsGoneIsChosenAnew() {
        desk.answer = { GiveResult.NoFile }
        draw()
        press("New task")
        attach("a.txt")
        phone.onNodeWithTag("text").performTextInput("Look at it")
        press("Give the task")
        assertEquals(listOf("Nothing was started. A file is not on the computer any more."), texts("refusal"))
        phone.onNodeWithText("Remove it and add it again.", useUnmergedTree = true).assertExists()
        phone.onNodeWithText("Give the task").assertIsNotEnabled()
        phone.onNodeWithContentDescription("Remove a.txt").performClick()
        settle()
        assertEquals("the refusal was about the files as they were", emptyList<String>(), texts("refusal"))
        phone.onNodeWithText("Give the task").assertIsEnabled()
    }

    /** Android ends the app while the person chooses the next photo. The words come back, so does what had arrived beside them, and the project that was marked. */
    @Test fun theWordsAndTheirFilesComeBackAfterTheAppWasEnded() {
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        draw(last = "a")
        press("New task")
        phone.onAllNodesWithTag("project")[1].performClick()
        attach("a.txt")
        phone.onNodeWithTag("text").performTextInput("Look at it")
        val before = room
        val ids = room.files.map { it.id }
        settle()
        turns.emulateSavedInstanceStateRestore()
        settle()
        assertEquals("another room", false, before === room)
        phone.onNodeWithText("Look at it").assertExists()
        phone.onNodeWithText("a.txt", useUnmergedTree = true).assertExists()
        assertEquals("nothing is missing", emptyList<String>(), texts("trouble"))
        press("Give the task")
        assertEquals("the one that was marked, and not that of the last time", listOf("give b Look at it") to listOf(ids), desk.done to desk.went)
    }

    /** Wiped away: Android keeps nothing of the page then. */
    @Test fun aTaskThatWasBeingWrittenIsThereAfterTheAppWasWipedAway() {
        draw(last = "a")
        press("New task")
        phone.onAllNodesWithTag("project")[1].performClick()
        phone.onNodeWithTag("text").performTextInput("Ten lines")
        settle()
        assertEquals("not with each letter", "", newRoom().text)
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("when the app leaves the front", "Ten lines" to "b", newRoom().run { text to chosen })
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        phone.runOnIdle { starts++ }
        settle()
        phone.onNodeWithTag("tasks").assertIsDisplayed()
        press("New task")
        phone.onNodeWithText("Ten lines").assertExists()
        phone.onAllNodesWithTag("project")[1].assertIsSelected()
        phone.onNodeWithTag("unsaved").assertDoesNotExist()
    }

    /** What the phone was still reading is lost with the app. Nobody may believe that it went along. */
    @Test fun whatHadNotArrivedIsSaidAfterTheAppWasEnded() {
        draw()
        press("New task")
        val way = CoroutineScope(Dispatchers.Unconfined).launch { room.bring(listOf(Picked("a.txt", held = CompletableDeferred()))) }
        settle()
        phone.onNodeWithText("The phone is reading it", useUnmergedTree = true).assertExists()
        phone.onNodeWithTag("text").performTextInput("Look at it")
        phone.onNodeWithText("Give the task").assertIsNotEnabled()
        turns.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(listOf("1 file had not arrived when the app was closed. Add it again."), texts("trouble"))
        press("OK")
        assertEquals(emptyList<String>(), texts("trouble"))
        phone.onNodeWithText("Look at it").assertExists()
        phone.onNodeWithText("Give the task").assertIsEnabled()
        way.cancel()
    }

    /** Nobody knows whether it arrived, and Android ends the app. Words and files come back: so has to come the name of the task, or it is made twice. */
    @Test fun aDoubtOutlivesTheApp() {
        val ids = mutableListOf<UUID>()
        desk.answer = { ids += it; GiveResult.NoAnswer }
        draw()
        press("New task")
        attach("a.txt")
        phone.onNodeWithTag("text").performTextInput("Look at it")
        press("Give the task")
        phone.waitUntil(20_000) { settle(); room.giving == TaskRoom.Giving.Unsure }
        turns.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(listOf("The computer did not answer. Sending again is safe: it is one task only."), texts("refusal"))
        val before = ids.size
        press("Send again")
        phone.waitUntil(20_000) { settle(); ids.size > before }
        assertEquals("one task", 1, ids.distinct().size)
    }

    /** Shared from another app while nobody knows whether the last task was made: that is said first, and the words come when it is settled. */
    @Test fun wordsFromAnotherAppWaitUntilADoubtIsOver() {
        draw()
        press("New task")
        phone.onNodeWithTag("text").performTextInput("one")
        press("Give the task")
        phone.waitUntil(20_000) { settle(); room.giving == TaskRoom.Giving.Unsure }
        assertEquals(emptyList<String>(), texts("behind"))
        phone.runOnIdle { room.takes("two", emptyList(), 0) }
        settle()
        assertEquals(listOf("What you shared waits until this task is settled."), texts("behind"))
        assertEquals(listOf("The computer did not answer. Sending again is safe: it is one task only."), texts("refusal"))
        assertEquals("one", room.text)
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        press("Send again")
        phone.waitUntil(20_000) { settle(); room.text == "two" }
        phone.onNodeWithText("two").assertExists("the page stands there for the next one")
        assertEquals("nothing waits any more", emptyList<String>(), texts("behind"))
        assertEquals(listOf("give a one"), desk.done.distinct())
    }

    /** Files alone wait too. The page closes behind the task that arrived, and opens again for them. */
    @Test fun filesFromAnotherAppWaitUntilADoubtIsOver() {
        works = MainScope()
        draw()
        press("New task")
        phone.onNodeWithTag("text").performTextInput("one")
        press("Give the task")
        phone.waitUntil(20_000) { settle(); room.giving == TaskRoom.Giving.Unsure }
        phone.runOnIdle { room.takes("", listOf(Picked("a.txt")), 0) }
        settle()
        assertEquals(listOf("What you shared waits until this task is settled."), texts("behind"))
        assertEquals("it would stop the second try", 0, room.files.size)
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        press("Send again")
        phone.waitUntil(20_000) { settle(); room.files.singleOrNull()?.state == FileBasket.Attachment.State.There }
        phone.onNodeWithTag("writing").assertExists()
        phone.onNodeWithText("a.txt").assertExists()
        assertEquals(emptyList<String>(), texts("behind"))
        assertEquals("the task went without it", listOf(emptyList<UUID>()), desk.went.distinct())
        works!!.cancel()
    }

    @Test fun whatWasNotTakenBesideATaskIsSaid() {
        draw()
        press("New task")
        phone.runOnIdle { room.leftOut = 1 to 2 }
        settle()
        assertEquals(listOf("1 file was left out. At most 2 can go at once."), texts("trouble"))
        press("OK")
        phone.runOnIdle { room.isUnread = true }
        settle()
        phone.onNodeWithText("This file cannot be read").assertIsDisplayed()
        press("OK")
        assertEquals(emptyList<String>(), texts("trouble"))
    }

    @Test fun theFilesOfATaskStandUnderItsWords() {
        draw(task("n", Task.State.WORKING).copy(files = listOf(TalkFile("page.jpg", FileKind.JPEG), TalkFile("old.pdf", FileKind.GONE))))
        phone.onAllNodesWithTag("task")[0].performClick()
        settle()
        assertEquals(listOf("page.jpg", "old.pdf|Not there any more"), phone.onAllNodesWithTag("went").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString("|") { it.text } })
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
        desk.removal = RemoveResult.UNSIGNED
        phone.onNodeWithTag("remove").performClick()
        settle()
        assertEquals(listOf(couldNotSign), texts("trouble"))
        press("OK")
        phone.onNodeWithTag("one").assertIsDisplayed()
    }

    @Test fun aTimeIsSaidInOneUnit() {
        assertEquals(listOf("0 sec", "59 sec", "1 min", "2 hr"), listOf(-5L, 59_999L, 60_000L, 7_300_000L).map { duration(it, Locale.US) })
        assertEquals("5 dk.", duration(300_000, Locale.forLanguageTag("tr")))
    }

    /** The last key and the way back can come in the same moment. */
    @Test fun whatWasTypedRightBeforeLeavingStays() {
        draw()
        press("New task")
        phone.onNodeWithTag("text").performTextInput("Ten lines")
        // Without a look at the glass in between: that would wait until the field has said it.
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        phone.onNodeWithTag("text").assertDoesNotExist()
        assertEquals("Ten lines", room.text)
        press("New task")
        phone.onNodeWithText("Ten lines").assertExists()
    }

    /** Android ends an app that has left the front, and nobody hears of that end. What is not on the disk then is lost. */
    @Test fun whatWasTypedRightBeforeTheAppLeavesTheFrontIsOnTheDisk() {
        draw()
        press("New task")
        phone.onNodeWithTag("text").performTextInput("Ten lines")
        fun goes(event: Lifecycle.Event) = phone.runOnUiThread { (phone.activity.lifecycle as LifecycleRegistry).handleLifecycleEvent(event) }
        goes(Lifecycle.Event.ON_STOP)
        assertEquals("Ten lines", newRoom().text)
        goes(Lifecycle.Event.ON_RESUME)
        phone.onNodeWithText("Ten lines").assertExists()
    }
}
