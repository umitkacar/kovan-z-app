package io.github.umitkacar.kovanz.brake

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.hive.AgentList
import io.github.umitkacar.kovanz.hive.ComputerHive
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.isThereForAReader
import io.github.umitkacar.kovanz.share.FromOutside
import io.github.umitkacar.kovanz.share.Wish
import io.github.umitkacar.kovanz.talk.GoesOnWith
import io.github.umitkacar.kovanz.talk.KeptRead
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.StopAnswer
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.StopWay
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.tasks.GiveResult
import io.github.umitkacar.kovanz.tasks.RemoveResult
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.tasks.TaskWay
import io.github.umitkacar.kovanz.tasks.TasksRead
import java.io.File
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The button that has to be held, and the report behind it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1600dp")
class BrakePageTest {
    @get:Rule(order = 0) val disk = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()

    /** Agent 1 stops, agent 2 cannot be stopped, agent 3 gives no answer and is not seen at rest. */
    private inner class Computer : TalkWay, TaskWay, StopWay {
        val stops = mutableListOf<Int>()
        var first: StopAnswer = StopResult.STOPPED
        /** The answers to the stops wait for it. */
        var held: CompletableDeferred<Unit>? = null
        var tasks = listOf(Task("a", "f1", "water the garden", Task.State.WAITING, null, null, 5, 5, null, false, listOf(TalkFile("plan.pdf", FileKind.of("pdf")))))
        override suspend fun stop(turn: String, agent: AgentId, id: UUID): StopAnswer {
            val n = agent.pin.substringAfterLast('.').toInt()
            stops += n
            held?.await()
            if (n == 1) sessions = listOf(session(null, "t2", "t3"))
            return when (n) { 1 -> first; 2 -> StopResult.NOT_POSSIBLE; else -> StopResult.UNCERTAIN }
        }
        override suspend fun kept() = KeptRead.NotThere
        var isMute = false
        var says = RemoveResult.REMOVED
        override suspend fun read() = if (isMute) TasksRead.Lost() else TasksRead.Page(tasks, listOf(Project("f1", "garden", null, 1, null, null)))
        override suspend fun drop(task: String): RemoveResult { tasks = emptyList(); isMute = says == RemoveResult.NO_ANSWER; return says }
        override suspend fun forget(task: String) = RemoveResult.NO_ANSWER
        override suspend fun give(text: String, project: String, id: UUID, files: List<UUID>, tap: Tap) = GiveResult.NoAnswer
        override suspend fun latest(agent: AgentId) = TalkRead.Lost
        override suspend fun newer(agent: AgentId, cursor: String) = TalkRead.Lost
        override suspend fun older(agent: AgentId, item: String) = TalkRead.Lost
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>) = SayResult.NoAnswer
    }

    private fun session(vararg turns: String?) = Session("main", "main", turns.mapIndexed { i, turn ->
        Pane("p${i + 1}", "agent${i + 1}", "claude", if (turn == null) State.IDLE else State.WORKING, null, false, Reach(AgentId("1.2.${i + 1}", "70"), true, null, false, null, emptyList(), turn))
    })
    private var sessions = listOf(session("t1", "t2", "t3"))
    private var reading by mutableStateOf(HiveReading().read(sessions, 1_000))
    private val computer = Computer()
    private val notes by lazy { TalkMemory(File(disk.root, "notes")) }
    private val tasks by lazy { TaskRoom(computer, memory = notes) }
    private val room by lazy { BrakeRoom(computer, computer, computer, { sessions }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1) }
    private val place by lazy { BrakePlace(room, tasks, MainScope()) { name } }
    private var name by mutableStateOf<String?>(null)
    private var opened: String? = null
    private var toTask = 0
    private var closed = 0

    /** With what the hive says beside it. */
    private fun page() = phone.setContent { HiveTheme { Box { BrakePage(place, reading, { toTask += 1 }, { closed += 1 }) { _, pane -> opened = pane.id }; BrakeIsSaid(room) } } }
    private fun until(isTrue: () -> Boolean) = phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); isTrue() }
    private fun passes() = repeat(4) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); phone.waitForIdle() }
    private fun has(text: String) = phone.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun held() { phone.onNodeWithTag("brake").performTouchInput { longClick(durationMillis = 1_300) }; until { room.braked?.isOver == true }; passes() }

    @Test fun aTouchDoesNotStopAnybodyAndASecondDoes() {
        page()
        assertTrue(has("Stop all · 3 at work"))
        phone.onNodeWithTag("brake").performClick()
        phone.onNodeWithTag("brake").performTouchInput { longClick(durationMillis = 800) }
        passes()
        assertEquals("a pocket stops nobody", emptyList<Int>(), computer.stops)
        assertNull(room.braked)
        held()
        assertEquals(setOf(1, 2, 3), computer.stops.toSet())
    }

    /** What the ear is told within some seconds. */
    private fun told(): List<String> {
        val heard = List(80) {
            phone.mainClock.advanceTimeBy(100); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); phone.waitForIdle()
            phone.onNodeWithTag("brake-said").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
        }
        return heard.filterIndexed { i, words -> words.isNotEmpty() && words != heard.getOrNull(i - 1) }
    }

    /** The line that says it has left the list by then. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h320dp") fun whoeverReadsTheNamesHearsTheEndToo() {
        sessions = listOf(session("t1", "t2", "t3", "t4", "t5", "t6", "t7", "t8"))
        reading = HiveReading().read(sessions, 1_000)
        computer.held = CompletableDeferred()
        page()
        phone.runOnIdle { place.hold(sessions) }
        until { computer.stops.size == 8 }
        assertEquals("it has begun", listOf("Stopping all… Keep the app open."), told())
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("agent8"))
        phone.onNodeWithTag("in-all").assertDoesNotExist()
        computer.held!!.complete(Unit)
        until { !room.isHolding }
        assertEquals("once, and who was not stopped stands first", listOf("Stop all: 2 not stopped. 1 stopped now."), told())
        assertTrue(phone.onNodeWithTag("brake-said").fetchSemanticsNode().let { phone.runOnUiThread<Boolean> { it.isThereForAReader() } })
    }

    /** In the pocket nobody hears it. The page stands there still when the person comes back. */
    @Test fun theEndWaitsForThePerson() {
        computer.held = CompletableDeferred()
        page()
        phone.runOnIdle { place.hold(sessions) }
        until { computer.stops.size == 3 }
        assertEquals("it has begun", listOf("Stopping all… Keep the app open."), told())
        phone.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        computer.held!!.complete(Unit)
        repeat(40) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)) }
        assertFalse(room.isHolding)
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(listOf("Stop all: 2 not stopped. 1 stopped now."), told())
    }

    @Test fun aReportFromBeforeIsNotSaid() {
        phone.runOnIdle { place.hold(sessions) }
        until { room.braked?.isOver == true && !room.isHolding }
        page()
        assertTrue(has("2 not stopped. 1 stopped now."))
        assertEquals(emptyList<String>(), told())
    }

    /** Whoever hears the page cannot hold a place on it for a second. */
    @Test fun theEarIsAskedOnce() {
        page()
        phone.onNodeWithTag("brake").performSemanticsAction(SemanticsActions.OnClick)
        until { has("Stop all who work?") }
        assertEquals(emptyList<Int>(), computer.stops)
        passes()
        phone.onNode(hasText("Stop all") and hasClickAction()).performClick()
        until { room.braked?.isOver == true }
        assertEquals(3, computer.stops.size)
    }

    @Test fun eachIsNamedAndWhoMayWorkStandsFirst() {
        page()
        held()
        val rows = phone.onAllNodesWithTag("one").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].map { it.text } }
        assertEquals(listOf(
            listOf("agent2", "NOT STOPPED. Look at her terminal."), listOf("agent3", "NOT STOPPED. Look at her terminal."), listOf("agent1", "Stopped now"),
        ), rows)
        assertTrue(has("2 not stopped. 1 stopped now."))
        assertTrue(has("What other phones have given to an agent can still reach her."))
        assertTrue("one that waits for an answer may get it yet", has("An answer or a message that you gave a moment before can still arrive."))
        phone.onAllNodesWithTag("one")[0].performClick()
        assertEquals("p2", opened)
    }

    /** What was typed in her own terminal while she worked is nobody's to take back, and she goes on with it. */
    @Test fun whoGoesOnSomeSecondsLaterIsNamed() {
        page()
        held()
        assertTrue("or this shows nothing", has("Stopped now"))
        sessions = listOf(session("t4", "t2", "t3"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
        until { has("Works again, or still") }
        assertFalse(has("Stopped now"))
        assertTrue("the person reads why", has("Messages that were typed in an agent's own terminal and wait there are not taken back: she goes on with them by herself."))
    }

    /** The look behind the hold falls between her two turns, and she is not called stopped or at rest. */
    @Test fun withHowManySheGoesOnStandsInHerRow() {
        computer.first = GoesOnWith(2)
        page()
        held()
        assertTrue(has("Stopped. She goes on with 2 messages that waited in her terminal."))
        assertTrue(has("2 not stopped. 1 works again, or still."))
        assertFalse(has("Stopped now") || has("At rest"))
    }

    @Test fun theWordsOfATaskComeIntoTheFieldOfANewOne() {
        page()
        held()
        assertTrue(has("water the garden"))
        assertTrue(has("Some of these may have been given by another phone."))
        assertTrue("its file cannot come back", has("1 file sent with this task does not come back with it."))
        phone.onNodeWithText("Put into a new task").performClick()
        until { toTask == 1 }
        assertEquals("water the garden", tasks.text)
        assertEquals("f1", tasks.chosen)
        assertTrue(tasks.wantsNew)
        assertTrue(room.braked!!.tasks.isEmpty())
    }

    /** The list does not name it later. That proves nothing by then, and the words are still there for whoever looks. */
    @Test fun aTaskOfWhichNobodyKnowsIsReadAndCopiedAndNotGivenAgain() {
        computer.says = RemoveResult.NO_ANSWER
        page()
        held()
        computer.isMute = false
        phone.mainClock.advanceTimeBy(6_000)
        passes()
        assertTrue(has("It is not known whether 1 task was taken back."))
        assertTrue(has("water the garden"))
        assertEquals(1, phone.onAllNodesWithText("Copy").fetchSemanticsNodes().size)
        assertFalse(has("Tasks taken back") || has("Put into a new task"))
        phone.onNodeWithText("Delete the report").performClick()
        until { has("Delete this report?") }
    }

    @Test fun theReportSaysWhereTheWordsOfAMessageToSeveralAre() {
        assertTrue(BrakeMemory(notes).save(Braked(77, messages = Braked.Messages(several = 2, wordless = 1), isOver = true)))
        page()
        assertTrue(has("Your message to several agents was taken back for 2 of them. Its words are under Write to several."))
        assertTrue(has("1 message of yours was taken back, and its words are no longer on this phone."))
        assertFalse(has("in the talk"))
    }

    @Test fun theWordsOfAHiddenMessageStandInTheReport() {
        assertTrue(BrakeMemory(notes).save(Braked(77, words = listOf(Braked.Words("say where you stand", 2), Braked.Words("tell me more", 0, setOf(UUID.randomUUID()))), isOver = true)))
        page()
        for (text in listOf("A message to several agents that you had hidden", "say where you stand", "Taken back from 2 agents.", "Not known whether taken back", "tell me more", "You had hidden this message to several agents.")) assertTrue(text, has(text))
        assertFalse("it is none of the tasks", has("Look at the tasks"))
        assertEquals(2, phone.onAllNodesWithText("Copy").fetchSemanticsNodes().size)
        phone.onNodeWithText("Delete the report").performClick()
        until { has("The words of the tasks and messages in it go with it. They stand nowhere else. Copy what you still need first.") }
    }

    @Test fun twoTasksNeverStandInTheFieldAsOne() {
        tasks.text = "something else"
        page()
        held()
        assertTrue(has("Something already stands in the field of a new task."))
        phone.onNodeWithText("Put into a new task").performClick()
        passes()
        assertEquals("something else", tasks.text)
        assertEquals(1, room.braked!!.free.size)
    }

    @Test fun wordsThatStandNowhereElseGoOnlyBehindAQuestion() {
        page()
        held()
        phone.onNodeWithText("Delete the report").performClick()
        until { has("Delete this report?") }
        assertEquals(1, room.braked!!.free.size)
        phone.onNodeWithText("Cancel").performClick()
        passes()
        assertFalse(has("Delete this report?"))
        assertTrue(room.gives("a") { true })
        passes()
        phone.onNodeWithText("Delete the report").performClick()
        until { closed == 1 }
        assertNull("nothing is left to lose, so nobody is asked", room.braked)
    }

    /** Also with no task in it: the names of all agents stand there. */
    @Test fun theReportSaysHowLongItStays() {
        page()
        assertFalse(has("30 days"))
        held()
        assertTrue(has("They stand only on this phone now, until you delete this report or unpair the computer. After 30 days without another stop they are deleted when the app next starts."))
        assertTrue(room.gives("a") { true })
        passes()
        assertTrue(has("When the app starts more than 30 days after the last stop, this report is deleted."))
    }

    @Test fun nobodyWorks() {
        sessions = listOf(session(null, null))
        reading = HiveReading().read(sessions, 1_000)
        page()
        assertTrue(has("Nobody works now."))
        assertTrue(phone.onAllNodesWithTag("brake").fetchSemanticsNodes().isEmpty())
    }

    /** The long press on the icon leads right here, before anybody has looked. */
    @Test fun nobodyIsSaidToWorkOnlyWhenAllHaveBeenSeen() {
        val resting = listOf(session(null))
        var seen by mutableStateOf(HiveReading())
        phone.setContent { HiveTheme { BrakePage(place, seen, {}, {}) { _, _ -> } } }
        for ((name, now) in listOf(
            "no reading yet" to HiveReading(),
            "an old one" to HiveReading().read(resting, 1_000).lost(),
            "one session cannot be read" to HiveReading().read(resting + Session("other", "other", emptyList(), isUnavailable = true), 1_000),
        )) {
            phone.runOnUiThread { seen = now }
            phone.waitForIdle()
            assertEquals(name, listOf(false, true), listOf("Nobody works now.", "It is not known who is working now.").map(::has))
        }
        phone.runOnUiThread { seen = HiveReading().read(resting, 1_000) }
        phone.waitForIdle()
        assertEquals("the control", listOf(true, false), listOf("Nobody works now.", "It is not known who is working now.").map(::has))
    }

    /** The app was ended in the middle, and the computer had shown nobody. */
    @Test fun aReportThatWasCutOffDoesNotSayThatNobodyWorks() {
        assertTrue(BrakeMemory(notes).save(Braked(77)))
        page()
        assertTrue(has("It is not known who is working now."))
        assertFalse(has("Nobody works now."))
    }

    @Test fun behindALookItMaySayThatNobodyWorks() {
        assertTrue(BrakeMemory(notes).save(Braked(77, isOver = true, isSeen = true)))
        page()
        assertTrue(has("Nobody works now."))
    }

    /** With two computers in the phone the person has to know whose agents these are. */
    @Test fun whereThereAreTwoComputersThePageAndTheQuestionNameTheOneThatIsMeant() {
        page()
        assertFalse("one alone needs no name", has("Computer: "))
        phone.runOnUiThread { name = "studio" }
        phone.waitForIdle()
        assertTrue(phone.onNodeWithTag("computer").fetchSemanticsNode().config[SemanticsProperties.Text].single().text == "Computer: studio")
        val before = phone.onAllNodesWithText("Computer: studio", substring = true).fetchSemanticsNodes().size
        phone.onNodeWithTag("brake").performSemanticsAction(SemanticsActions.OnClick)
        until { has("Stop all who work?") }
        assertEquals("the question too", before + 1, phone.onAllNodesWithText("Computer: studio", substring = true).fetchSemanticsNodes().size)
    }

    /** It stays at the head of the hive until it is closed, and an hour later it says of when it is. */
    @Test fun theRowInTheHiveSaysWhenThatWas() {
        assertTrue(BrakeMemory(notes).save(Braked(77, isOver = true, isSeen = true)))
        phone.setContent { HiveTheme { BrakeRow(place) {} } }
        assertTrue(has("You held the button at "))
    }

    @Test fun theIconLeadsToTheButtonAndStopsNobody() {
        var isDone = false
        phone.setContent { HiveTheme { ComputerHive(reading, HiveStory(), null, "test-host", { error("nobody is opened") }, {}, {}, outside = FromOutside(null, Wish.STOP_ALL, null) { isDone = true }, brake = place) } }
        until { phone.onAllNodesWithTag("brake-page").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(isDone)
        assertTrue(has("Stop all · 3 at work"))
        passes()
        assertEquals(emptyList<Int>(), computer.stops)
        held()
        assertEquals(3, computer.stops.size)
    }

    /** The way there from the list, under all agents. */
    @Test fun itStandsUnderAllAgents() {
        phone.setContent { HiveTheme { AgentList(reading, foot = { HoldToStop(reading.sessions.atWork) { place.hold(reading.sessions) } }, open = null) } }
        phone.onNodeWithTag("brake").performTouchInput { longClick(durationMillis = 1_300) }
        until { room.braked?.isOver == true }
        assertEquals(3, computer.stops.size)
    }
}
