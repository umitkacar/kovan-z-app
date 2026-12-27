package io.github.umitkacar.kovanz.tasks

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.AnnotatedString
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
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.goesAndComesBack
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.keyboard
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.link.LocalSameProject
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.link.SameProject
import io.github.umitkacar.kovanz.standsAboveTheKeyboard
import io.github.umitkacar.kovanz.talk.FileBasket
import io.github.umitkacar.kovanz.talk.FileWay
import io.github.umitkacar.kovanz.talk.LimitsRead
import io.github.umitkacar.kovanz.talk.LocalSentences
import io.github.umitkacar.kovanz.talk.OwnSentences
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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        /** Holds the list back. */
        var holds: CompletableDeferred<Unit>? = null
        override suspend fun read(): TasksRead { holds?.await(); return read.also { reads++ } }
        var limits: LimitsRead = LimitsRead.Takes(FileLimits(mapOf(FileKind.TEXT to 1_000L), 2, withTasks = true))
        val went = mutableListOf<List<UUID>>()
        override suspend fun give(text: String, project: String, id: UUID, files: List<UUID>, tap: Tap): GiveResult { done += "give $project $text"; went += files; return answer(id) }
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
                InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalComputerName provides ownName, LocalSameProject provides alsoOn, LocalSentences provides sentences) { TasksPage(room, reading, mayGive, last, { chosen += it }, { _, pane, name -> opened += "${pane.id} $name" }) { closed += 1 } } } }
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
    private var sentences: OwnSentences? = null
    private var alsoOn: (ProjectWord?) -> List<Pair<String, SameProject>> = { emptyList() }
    /** The keyboard takes the head of the page away, and just then somebody writes what may be lost. */
    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land-xhdpi") fun onALowGlassItIsSaidWhileTypingThatNothingIsSaved() {
        File(place.root, "talk").writeText("no folder")
        phone.runOnUiThread { phone.activity.enableEdgeToEdge() }
        draw()
        press("New task")
        phone.onNodeWithTag("text").performTextInput("Ten lines")
        phone.runOnIdle { room.save() }
        phone.keyboard()
        phone.onNodeWithTag("unsaved").assertTextEquals("Your text could not be saved. It is only on this screen.")
        for (tag in listOf("unsaved", "give")) phone.standsAboveTheKeyboard(tag, phone.onNodeWithTag(tag).performScrollTo())
    }

    /** They would be gone with the app, and nobody has written a text. */
    @Test fun filesOfANewTaskThatCannotBeSavedAreNotCalledAText() {
        File(place.root, "talk").writeText("no folder")
        draw()
        press("New task")
        attach("a.txt")
        phone.runOnIdle { room.save() }
        phone.waitForIdle()
        assertEquals("or this shows nothing", listOf("a.txt") to "", room.files.map { it.name } to room.text)
        phone.onNodeWithTag("unsaved").assertTextEquals("Your files could not be saved. If the app ends, add them again.")
        phone.onNodeWithTag("text").performTextInput("Ten lines")
        phone.runOnIdle { room.save() }
        phone.onNodeWithTag("unsaved").assertTextEquals("Your text could not be saved. It is only on this screen.")
    }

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

    /** The sign beside it is for the eye alone. The foot says it too, but only of the project that is chosen already. */
    @Test fun theEarHearsOfEachProjectWhetherAgentsWorkThereWithoutAsking() {
        draw(last = "a")
        press("New task")
        val said = phone.onAllNodesWithTag("project").fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        assertEquals(listOf(emptyList(), listOf("In this project agents work without asking you first."), emptyList()), said)
    }

    private fun settle() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(100); phone.waitForIdle() }
    /** As it is read out and touched: what lies under another page is not in it. [texts] finds that too. */
    private fun fields() = phone.onAllNodesWithTag("text").fetchSemanticsNodes().size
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

    /** Forty of them on a phone: the twentieth lies far below the first glass. */
    private fun farDown() {
        draw(*Array(40) { n -> task("t$n", Task.State.DONE) })
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("text of t20"))
        settle()
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp") fun whoComesBackFromATaskStandsWhereTheyWere() {
        farDown()
        press("text of t20")
        phone.onNodeWithTag("one").assertIsDisplayed()
        phone.onNodeWithContentDescription("Back").performClick()
        settle()
        phone.onNodeWithTag("one").assertDoesNotExist()
        phone.onNodeWithText("text of t20").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp") fun farDownInTheListATaskCanBeBegunAsWell() {
        farDown()
        phone.onNodeWithContentDescription("Back").assertIsDisplayed()
        press("New task")
        phone.onNodeWithTag("text").assertIsDisplayed()
    }

    /** Else it would stand above the glass, and nobody would see that it was given. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp") fun whoGivesATaskFromFarDownSeesIt() {
        farDown()
        press("New task")
        phone.onNodeWithTag("text").performTextInput("Run the tests")
        phone.onAllNodesWithTag("project")[0].performClick()
        settle()
        desk.answer = { id ->
            val new = task(id.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null).copy(text = "Run the tests")
            desk.read = (desk.read as TasksRead.Page).let { it.copy(tasks = listOf(new) + it.tasks) }
            GiveResult.Given(new)
        }
        press("Give the task")
        assertEquals(listOf("give a Run the tests"), desk.done)
        phone.onNodeWithText("Run the tests").assertIsDisplayed()
    }

    /** An agent is often called as her project is. */
    @Test fun oneNameIsNotSaidTwice() {
        draw(task("w", Task.State.DONE, agent = ada.copy(name = "web-shop"), result = "all good"))
        phone.onNodeWithText("web-shop · 5 min").assertExists()
    }

    @Test fun theGroupsStandInTheOrderInWhichAPersonNeedsThem() {
        draw(task("d", Task.State.DONE, result = "all\ngood"), task("w", Task.State.WAITING, Task.Why.BUSY, agent = null), task("n", Task.State.NEEDS_YOU), task("o", Task.State.WORKING), task("u", Task.State.UNKNOWN, Task.Why.ENDED))
        assertEquals(listOf("Waiting for you", "At work", "Next in line", "Status unknown", "Finished"), texts("head"))
        assertEquals(5, texts("task").size)
        phone.onNodeWithText("web-shop · 5 min").assertExists()
        phone.onAllNodesWithText("unknown", substring = true).assertCountEquals(1)
        phone.onAllNodesWithText("ada · web-shop · 5 min").assertCountEquals(4)
        phone.onNodeWithText("She works on something else. This comes next.").assertExists()
        phone.onNodeWithText("She ended before the task was over. Look at the computer.").assertExists()
        phone.onNodeWithText("all good").assertExists()
        phone.onNodeWithText("The computer keeps the text of your tasks.").assertExists()
        phone.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, closed)
    }

    /** As the computer lists them, each with its word [mine]; null leaves it out, as an older computer does. */
    private fun listed(vararg mine: Any?): Array<Task> {
        // One moment for all of them: the page puts the newest first, and a clock that goes on between two rows would turn them round.
        val now = System.currentTimeMillis()
        val rows = mine.mapIndexed { n, word ->
            JSONObject().put("id", "t$n").put("project", "a").put("text", "text of $n").put("state", "working").put("mine", word)
                .put("made_ms", 1).put("since_ms", now - 300_500 - n).put("agent", JSONObject().put("name", "ada"))
        }
        val body = JSONObject().put("version", 2).put("captured_ms", 1).put("data", JSONObject().put("tasks", JSONArray(rows)))
        return Task.all(Reply.read(200, body.toString().toByteArray())).toTypedArray()
    }
    private fun lines() = texts("task").size to phone.onAllNodesWithText("ada · web-shop · 5 min", substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].single().text.removePrefix("ada · web-shop · 5 min") }

    @Test fun whereSeveralPhonesGiveTasksThoseOfThisOneSaySo() {
        draw(*listed(true, false, true))
        assertEquals(3 to listOf(" · from this phone", "", " · from this phone"), lines())
        phone.onNode(hasTestTag("task") and hasText("text of 0") and hasText("from this phone", substring = true)).assertExists("the ear hears it with its task")
        press("text of 0")
        phone.onNode(hasText("ada · web-shop · 5 min · from this phone") and hasAnyAncestor(hasTestTag("one"))).assertExists()
    }

    /** It would stand beside each one and say nothing. */
    @Test fun withOnePhoneNoTaskSaysWhoseItIs() {
        draw(*listed(true, true))
        assertEquals(2 to listOf("", ""), lines())
    }

    @Test fun nothingIsSaidOfTasksOfOtherPhonesAlone() {
        draw(*listed(false, false))
        assertEquals(2 to listOf("", ""), lines())
    }

    /** An older computer has no word of it, and what is no yes or no is none either. */
    @Test fun withoutAWordOfItNobodySaysWhoseATaskIs() {
        draw(*listed(null, "true", 1, true))
        assertEquals(4 to listOf("", "", "", ""), lines())
    }

    /** The last one of the other phone is gone, and with it the question whose they are. */
    @Test fun theMarkGoesWithTheLastTaskOfAnotherPhone() {
        val all = listed(true, false)
        draw(*all)
        assertEquals(2 to listOf(" · from this phone", ""), lines())
        desk.read = TasksRead.Page(all.take(1), projects)
        phone.runOnIdle { runBlocking { room.refresh() } }
        settle()
        assertEquals(1 to listOf(""), lines())
    }

    @Test @Config(qualifiers = "tr-rTR-w320dp-h1600dp", fontScale = 2f) fun inTheLargestLettersItIsSaidWhole() {
        draw(*listed(true, false))
        phone.isWhole("ada · web-shop · 5 dk. · bu telefondan", lines = 6)
    }

    /** What she never got can be given anew. What she had may be half done. */
    @Test fun aTaskWhoseConversationWasBegunAnewSaysWhetherSheGotIt() {
        val all = listOf("never" to false, "had" to true, "older" to null).map { (id, isTyped) -> task(id, Task.State.UNKNOWN, Task.Why.CLEARED).copy(isTyped = isTyped) }
        draw(*all.toTypedArray())
        val never = "The task was not given to her: her conversation was begun anew."
        val had = "Her conversation was begun anew before the task was over. Look at the computer."
        phone.isWhole(never, lines = 2)
        // Without a word of it nobody says that she never got it.
        for ((text, words) in listOf("text of never" to never, "text of had" to had, "text of older" to had)) phone.onNode(hasTestTag("task") and hasText(text) and hasText(words)).assertExists()
        press("text of never")
        phone.onNodeWithTag("one").assertExists()
        phone.onNode(hasText(never) and hasAnyAncestor(hasTestTag("one"))).assertExists()
    }

    @Test @Config(qualifiers = "tr-rTR-w320dp-h1600dp", fontScale = 2f) fun inTheLargestLettersAConversationThatWasBegunAnewIsSaidWhole() {
        draw(task("never", Task.State.UNKNOWN, Task.Why.CLEARED).copy(isTyped = false), task("had", Task.State.UNKNOWN, Task.Why.CLEARED).copy(isTyped = true))
        for (words in listOf("İş ajana verilmedi: sohbeti yeniden başlatıldı.", "İş bitmeden sohbeti yeniden başlatıldı. Bilgisayara bakın.")) phone.isWhole(words, lines = 6)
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
        desk.read = TasksRead.Lost(Notice(R.string.computer_is_busy))
        draw()
        fun old() = phone.onAllNodesWithTag("old").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString("|") { it.text } }
        assertEquals(listOf("The computer is busy at this moment. The app keeps trying.|No data yet."), old())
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

    /** Before the first list nobody knows whether there are tasks. The last list is still one when the computer has fallen silent. */
    @Test fun nothingToDoIsSaidOnlyOfAListThatWasRead() {
        fun reads(next: TasksRead): Pair<Int, Int> {
            desk.read = next
            phone.runOnIdle { runBlocking { room.refresh() } }
            settle()
            return phone.onAllNodesWithTag("old").fetchSemanticsNodes().size to phone.onAllNodesWithText("Nothing to do").fetchSemanticsNodes().size
        }
        desk.read = TasksRead.Lost()
        draw()
        assertEquals("the computer is silent", 1 to 0, reads(TasksRead.Lost()))
        assertEquals("the computer is busy", 1 to 0, reads(TasksRead.Lost(Notice(R.string.computer_is_busy))))
        assertEquals("the first list", 0 to 1, reads(TasksRead.Page(emptyList(), projects)))
        assertEquals("the last list", 1 to 1, reads(TasksRead.Lost()))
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
        phone.onNodeWithText("New task").assertIsDisplayed().performClick()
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

    private fun key(code: Int, meta: Int = 0, downs: IntRange = 0..0, onTheGlass: Boolean = false) { phone.key(phone.activity.window, code, meta, downs, onTheGlass); settle() }

    /** At a real keyboard Enter is the button below, and one that is held is one. */
    @Test fun enterOfARealKeyboardGivesTheTaskOnce() {
        draw()
        press("New task")
        phone.mainClock.advanceTimeBy(700)
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals("nothing to give", emptyList<String>() to "", desk.done to room.text)
        phone.onNodeWithTag("text").performTextInput("Run")
        key(KeyEvent.KEYCODE_ENTER, onTheGlass = true)
        key(KeyEvent.KEYCODE_ENTER, KeyEvent.META_SHIFT_ON)
        assertEquals("lines", emptyList<String>() to "Run\n\n", desk.done to room.text)
        phone.onNodeWithTag("text").performTextInput("the tests")
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        key(KeyEvent.KEYCODE_ENTER, downs = 0..6)
        assertEquals(1, desk.done.count { it.startsWith("give ") })
        assertTrue(desk.done.single { it.startsWith("give ") }.endsWith("the tests"))
    }

    /** In such letters the button and what is said about the project stand below the glass. Enter leads there first, and nobody gives it unread. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersEnterShowsTheButtonFirst() {
        draw()
        phone.onNodeWithText("New task").performScrollTo().performClick()
        settle()
        phone.onNodeWithTag("text").performTextInput("Run the tests")
        settle()
        val give = phone.onNodeWithTag("give")
        give.assertIsNotDisplayed()
        key(KeyEvent.KEYCODE_ENTER, downs = 0..6)
        give.assertIsDisplayed()
        assertEquals("one that is held only leads there", emptyList<String>(), desk.done)
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals("nobody has read it so fast", emptyList<String>(), desk.done)
        phone.mainClock.advanceTimeBy(700)
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        key(KeyEvent.KEYCODE_ENTER)
        assertEquals(1, desk.done.count { it.startsWith("give ") })
    }

    @Test fun allThatCanBePressedHasRoomForAFinger() {
        draw(task("d", Task.State.DONE))
        phone.allCanBeHit()
        press("New task")
        phone.allCanBeHit()
    }

    private val couldNotSign = "The phone could not use its key, so nothing was sent. Lock the phone, unlock it with your PIN, pattern or password, and try again."

    @Test fun whatWasNotTakenIsSaidAndTheTextStays() {
        draw(task("d", Task.State.DONE))
        press("New task")
        phone.onNodeWithTag("text").performTextInput("x")
        for ((why, words) in listOf(GiveResult.NoProject to "This folder is not there any more.", GiveResult.BadText to "The computer cannot take this text.",
            GiveResult.NoClaude to "Claude Code was not found on the computer, so no agent was started. Install it there, or start kovan-app from a terminal that knows it.",
            GiveResult.TooMany to "Too many tasks are open. Take some back, or wait until some are finished.", GiveResult.Clock to "The clocks of the phone and the computer are too far apart.",
            GiveResult.NotAllowed to "The computer does not allow it from this phone.", GiveResult.Unsigned to couldNotSign,
            GiveResult.Late to "Too late to be sure, so nobody was started. Try again.",
            GiveResult.NotKept to "No agent was started. The phone could not save the task first.")) {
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

    /** The same ones as in the talk, for a computer gets them only as a task that the person gives. */
    @Test fun aSentenceOfOnesOwnComesIntoTheTask() {
        val mine = OwnSentences(File(place.root, "sentences.json"))
        sentences = mine
        draw()
        press("New task")
        assertEquals("none is kept yet", 0, texts("sentences").size)
        phone.onNodeWithTag("text").performTextInput("Write a short report")
        val way = phone.onNodeWithTag("text").fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Your sentences" }
        phone.runOnUiThread { way.action() }
        settle()
        assertEquals("what lies under the list is neither read nor touched", 0, fields())
        phone.onNodeWithTag("keep-written").performClick()
        settle()
        assertEquals(listOf("Write a short report"), mine.all)
        phone.onNodeWithContentDescription("Back").performClick()
        settle()
        assertEquals("Write a short report", room.text)
        phone.onNodeWithTag("sentences").assertHeightIsAtLeast(48.dp).performClick()
        settle()
        phone.onNodeWithTag("sentence").performClick()
        settle()
        assertEquals("behind what stands there", "Write a short report Write a short report", room.text)
        assertEquals("the page of the task is there, and nothing was given", 1 to 0, fields() to desk.done.size)
        phone.onNodeWithTag("text").assertIsFocused()
    }

    /** From the icon, by a key or with words of another app: they come into the field, and it shall not lie under the list. */
    @Test fun whoWishesATaskGetsTheFieldAndNotTheList() {
        sentences = OwnSentences(File(place.root, "sentences.json")).apply { keep("Write a short report") }
        draw()
        press("New task")
        phone.onNodeWithTag("sentences").performClick()
        settle()
        turns.emulateSavedInstanceStateRestore()
        settle()
        assertEquals("a turn of the phone leaves it open", 1 to 0, texts("sentence").size to fields())
        phone.runOnIdle { room.wants() }
        settle()
        assertEquals("the field", 0 to 1, texts("sentence").size to fields())
        phone.onNodeWithTag("sentences").performClick()
        settle()
        phone.runOnIdle { room.takes("Ten lines", emptyList(), 0) }
        settle()
        assertEquals("and what was shared in it", 0 to listOf("Ten lines"), texts("sentence").size to listOf(room.text))
        phone.onNodeWithTag("text").assertIsDisplayed()
    }

    @Test fun aFileGoesWithTheTask() {
        desk.answer = { GiveResult.Given(task(it.toString(), Task.State.WAITING, Task.Why.STARTING, agent = null)) }
        draw()
        press("New task")
        phone.onNodeWithTag("add").assertHeightIsAtLeast(48.dp).performClick()
        settle()
        for (way in listOf("Photos", "Photo, PDF or text")) phone.onNodeWithText(way).assertIsDisplayed()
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
        assertEquals(listOf("1 file has not arrived. Add it again."), texts("trouble"))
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
        assertEquals(listOf("What you shared comes into the field when it is certain what became of this task."), texts("behind"))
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
        assertEquals(listOf("What you shared comes into the field when it is certain what became of this task."), texts("behind"))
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
        assertEquals("the second tap of a thumb", 1, desk.done.size)
        phone.mainClock.advanceTimeBy(700)
        press("Delete")
        assertEquals(listOf("drop w", "forget d"), desk.done)
        phone.onNodeWithText("Nothing to do").assertExists()
    }

    /** Before the yes: what goes, and that nothing she has done is undone. One that nobody has begun has no answer to lose. */
    @Test fun whoeverDeletesATaskReadsWhatGoesAndWhatStays() {
        val words = "Its text and her answer go from the list on the computer. Her work stays."
        fun said() = phone.onAllNodesWithText(words).fetchSemanticsNodes().size
        draw(task("w", Task.State.WAITING, Task.Why.BUSY), task("d", Task.State.DONE))
        phone.onAllNodesWithTag("task")[1].performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        phone.onNodeWithText("Delete this task?").assertIsDisplayed()
        assertEquals("in the list", 1, said())
        press("Cancel")
        phone.onAllNodesWithTag("task")[0].performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        phone.onNodeWithText("Cancel").assertIsDisplayed()
        assertEquals("of one that waits", 0, said())
        press("Cancel")
        phone.onNodeWithText("text of d").performClick()
        settle()
        phone.onNodeWithTag("remove").performScrollTo().performClick()
        settle()
        assertEquals("on its page", 1, said())
        assertEquals("and nothing has gone yet", emptyList<String>(), desk.done)
    }

    /** In the list and on the page of one task. */
    @Test fun whoeverComesBackIsNotAskedAboutATaskAnyMore() {
        draw(task("w", Task.State.WAITING, Task.Why.BUSY), task("d", Task.State.DONE))
        fun leaves(what: String) {
            phone.onNodeWithText("Cancel").assertExists()
            phone.activityRule.scenario.goesAndComesBack()
            settle()
            assertEquals(what, 0 to 0, phone.onAllNodesWithText("Cancel").fetchSemanticsNodes().size to desk.done.size)
        }
        for ((at, what) in listOf("one that waits", "one that is done").withIndex()) {
            phone.onAllNodesWithTag("task")[at].performSemanticsAction(SemanticsActions.OnLongClick)
            settle()
            leaves(what)
        }
        phone.onNodeWithText("text of d").performClick()
        settle()
        phone.onNodeWithTag("remove").performScrollTo().performClick()
        settle()
        leaves("on its page")
        phone.onNodeWithTag("one").assertIsDisplayed()
    }

    /** Another phone has removed it. It stays readable, and says nothing any more that was so before. */
    @Test fun aTaskThatHasLeftTheListSaysSo() {
        val gone = "This task is not in the list any more."
        fun reads(next: TasksRead) { desk.read = next; phone.runOnIdle { runBlocking { room.refresh() } }; settle() }
        draw(task("w", Task.State.WAITING, Task.Why.BUSY))
        phone.onNodeWithText("text of w").performClick()
        settle()
        reads(TasksRead.Lost())
        assertEquals("a silent computer has not said it", listOf("in line") to 1, texts("state") to phone.onAllNodesWithTag("remove").fetchSemanticsNodes().size)
        reads(TasksRead.Page(emptyList(), projects))
        assertEquals(listOf(gone) to 0, texts("state") to phone.onAllNodesWithTag("remove").fetchSemanticsNodes().size)
        phone.onNodeWithText("She works on something else. This comes next.").assertDoesNotExist()
        phone.onNodeWithText("text of w").assertExists()
        reads(TasksRead.Lost())
        assertEquals("it stays so", listOf(gone), texts("state"))
        reads(TasksRead.Page(emptyList(), projects))
        turns.emulateSavedInstanceStateRestore()
        settle()
        phone.onNodeWithTag("one").assertIsDisplayed()
        phone.onNodeWithText(gone).assertExists()
    }

    /** The person knows it: they have just pressed. The list of now is still on its way. */
    @Test fun aTaskThatThePersonRemovesIsNotSaidToBeGone() {
        draw(task("w", Task.State.WAITING, Task.Why.BUSY))
        phone.onNodeWithText("text of w").performClick()
        settle()
        val list = CompletableDeferred<Unit>()
        desk.holds = list
        phone.onNodeWithTag("remove").performScrollTo().performClick()
        settle()
        assertEquals(listOf("drop w"), desk.done)
        assertEquals(listOf("in line"), texts("state"))
        list.complete(Unit)
        settle()
        phone.onNodeWithTag("tasks").assertIsDisplayed()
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

    /** The last key, and [then] in the same moment. The test's own way to type waits until the field has said it, and nothing would be left to lose. */
    private fun typesAnd(words: String, then: () -> Unit) {
        val field = phone.onNodeWithTag("text").performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        val types = field.fetchSemanticsNode().config[SemanticsActions.InsertTextAtCursor].action!!
        phone.runOnUiThread { assertTrue(types(AnnotatedString(words))); then() }
    }

    /** The last key and the way back can come in the same moment. */
    @Test fun whatWasTypedRightBeforeLeavingStays() {
        draw()
        press("New task")
        typesAnd("Ten lines") { phone.activity.onBackPressedDispatcher.onBackPressed() }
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
        fun goes(event: Lifecycle.Event) = (phone.activity.lifecycle as LifecycleRegistry).handleLifecycleEvent(event)
        typesAnd("Ten lines") { goes(Lifecycle.Event.ON_STOP); assertEquals("what is on the disk", "Ten lines", newRoom().text) }
        phone.runOnUiThread { goes(Lifecycle.Event.ON_RESUME) }
        phone.onNodeWithText("Ten lines").assertExists()
    }
}
