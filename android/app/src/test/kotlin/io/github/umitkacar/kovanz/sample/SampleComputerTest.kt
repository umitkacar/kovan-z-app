package io.github.umitkacar.kovanz.sample

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.agents.BeginResult
import io.github.umitkacar.kovanz.agents.CloseResult
import io.github.umitkacar.kovanz.agents.FoldersRead
import io.github.umitkacar.kovanz.changes.ChangesRead
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.happened.HappenedRead
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.GivenResult
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.tasks.GiveResult
import io.github.umitkacar.kovanz.tasks.RemoveResult
import io.github.umitkacar.kovanz.tasks.TasksRead
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sample as the pages ask it: the calls of the contract, and the readers of the real app (SampleSourceTests of the iPhone app). */
@RunWith(RobolectricTestRunner::class)
class SampleComputerTest {
    private val text = ApplicationProvider.getApplicationContext<Context>().assets.open(SampleScript.FILE).use { it.reader().readText() }
    /** The visitor's watch. The sample only asks what time it is. */
    private var now = 1_800_000_000_000
    private fun pass(ms: Long) { now += ms }

    private inner class Visitor(language: String = "en") {
        val computer = SampleComputer(SampleScript.read(text), language) { now }
        val ways = ComputerWays({ computer.load(it) }, { computer.ask(it) })
        val panes get() = Session.all(computer.ask(Call.agents())).single().panes
        val inbox get() = Inbox.of(computer.ask(Call.agents()))!!
        fun pane(name: String) = panes.single { it.name == name }
        fun talk(name: String): TalkPage = runBlocking { (ways.latest(her(name)) as TalkRead.Page).page }
        fun say(name: String, text: String, id: UUID = UUID.randomUUID()) = runBlocking { ways.say(text, her(name), id, emptyList()) }
        fun answer(name: String, n: Int, hash: String) = runBlocking { ways.answer(n, hash, her(name), UUID.randomUUID(), Tap(0)) }
        fun begin(project: String, id: UUID = UUID.randomUUID()) = runBlocking { ways.begin(project, id, Tap(0)) }
        fun close(agent: AgentId, seen: String) = runBlocking { ways.close(agent, seen, UUID.randomUUID(), Tap(0)) }
        fun give(text: String, project: String, id: UUID = UUID.randomUUID()) = runBlocking { ways.give(text, project, id, emptyList(), Tap(0)) }
        val tasks get() = runBlocking { (ways.read() as TasksRead.Page).tasks }
        fun happened(after: String? = null): Happened = runBlocking { (ways.happened(after) as HappenedRead.Page).happened }
    }
    private fun her(name: String) = SampleComputer.agent(name)
    private fun texts(page: TalkPage) = page.items.mapNotNull { it.text }

    @Test fun theHiveShowsSevenAgentsThatCanBeReached() {
        val visitor = Visitor()
        assertEquals(listOf("release-notes", "team-planner", "ios-builder", "code-review", "test-runner", "docs-writer", "help-desk"), visitor.panes.map { it.name })
        assertTrue(visitor.panes.all { it.reach!!.canType && it.reach!!.hasTalk })
        assertEquals(listOf("release-notes"), visitor.panes.filter { it.needsAttention }.map { it.name })
        assertEquals(listOf("release-notes", "test-runner", "docs-writer"), visitor.inbox.items.map { it.name })
        assertEquals(1 to true, visitor.inbox.waiting to visitor.inbox.isComplete)
        assertTrue("nobody has waited for a time that is still to come", visitor.inbox.items.all { it.ageMs!! >= 0 })
        assertEquals("Testler geçti. PR'ı açayım mı?", Visitor("tr").pane("release-notes").reach!!.question!!.title)
    }

    @Test fun aMessageIsAnsweredAndNeverTakenTwice() {
        val visitor = Visitor()
        val message = UUID.randomUUID()
        val before = visitor.talk("help-desk")
        assertEquals(SayResult.Sent, visitor.say("help-desk", "Günaydın, İzmir notlarını yaz", message))
        assertEquals(Pane.State.WORKING, visitor.pane("help-desk").state)
        assertEquals("the same id gets the stored result, although she works now", SayResult.Sent, visitor.say("help-desk", "Günaydın, İzmir notlarını yaz", message))
        assertEquals(SayResult.NotReady(Refusal.Why.WORKING), visitor.say("help-desk", "one more"))
        pass(3_000)
        val news = runBlocking { (visitor.ways.newer(her("help-desk"), before.cursor) as TalkRead.Page).page }
        assertEquals(listOf("Günaydın, İzmir notlarını yaz", "Got it. Starting now."), texts(news))
        assertEquals(listOf(message, null), news.items.map { it.said })
        assertEquals(Pane.State.DONE, visitor.pane("help-desk").state)
        val nothing = runBlocking { (visitor.ways.newer(her("help-desk"), news.cursor) as TalkRead.Page).page }
        assertEquals(emptyList<Any>() to news.cursor, nothing.items to nothing.cursor)
    }

    @Test fun aKeyInsideAMessageIsRefused() {
        val visitor = Visitor()
        for (bad in listOf("a\u0003", "a\u001B[A", "a\rb", "ş".repeat(8193))) assertEquals(SayResult.BadText, visitor.say("help-desk", bad))
        assertEquals(SayResult.Sent, visitor.say("help-desk", "two\nlines\t" + "ş".repeat(8000)))
    }

    @Test fun nothingIsTypedOverAQuestion() {
        val visitor = Visitor()
        assertEquals(SayResult.NotReady(Refusal.Why.QUESTION), visitor.say("release-notes", "yes"))
        assertEquals(listOf(Question.Role.ALLOW, Question.Role.ALWAYS, Question.Role.DENY), visitor.pane("release-notes").reach!!.question!!.choices.map { it.role })
    }

    @Test fun anAnswerBelongsToItsQuestion() {
        for ((n, state, task) in listOf(Triple(1, Pane.State.DONE, "Pull request open"), Triple(2, Pane.State.DONE, "Pull request open"), Triple(3, Pane.State.IDLE, "Waiting for your word"))) {
            val visitor = Visitor()
            val hash = visitor.pane("release-notes").reach!!.question!!.hash
            assertEquals(AnswerResult.QUESTION_CHANGED, visitor.answer("release-notes", 1, "another"))
            assertEquals(AnswerResult.NOT_POSSIBLE, visitor.answer("release-notes", 9, hash))
            assertEquals(AnswerResult.SENT, visitor.answer("release-notes", n, hash))
            assertEquals("the question is gone", AnswerResult.QUESTION_CHANGED, visitor.answer("release-notes", 3, hash))
            assertEquals(Pane.State.WORKING to null, visitor.pane("release-notes").run { this.state to reach!!.question })
            pass(3_000)
            assertEquals(state to task, visitor.pane("release-notes").run { this.state to this.task })
        }
    }

    @Test fun workEndsWhileTheVisitorLooks() {
        val visitor = Visitor()
        val step = visitor.talk("ios-builder").doing!!.steps.single()
        assertEquals("it still goes on: neither good nor bad", listOf("Bash", "xcodebuild test", null), listOf(step.tool, step.title, step.ok))
        pass(24_900)
        assertEquals(Pane.State.WORKING, visitor.pane("ios-builder").state)
        pass(100)
        assertEquals(Pane.State.DONE to "Tests passed", visitor.pane("ios-builder").run { state to task })
        assertNull(visitor.talk("ios-builder").doing)
        assertEquals("in the end all of them rest", 0, visitor.apply { pass(125_000) }.panes.count { it.state == Pane.State.WORKING })
    }

    /** The turn that was seen, once, and what she had not said yet is not said. */
    @Test fun aTurnIsStoppedOnce() {
        val visitor = Visitor()
        fun stop(turn: String) = runBlocking { visitor.ways.stop(turn, her("help-desk"), UUID.randomUUID()) }
        assertNull("who rests has nothing to stop", visitor.pane("help-desk").reach!!.turn)
        visitor.say("help-desk", "hello")
        val turn = visitor.pane("help-desk").reach!!.turn!!
        assertEquals(StopResult.OVER, stop("another"))
        assertEquals(StopResult.STOPPED, stop(turn))
        assertEquals(Pane.State.IDLE, visitor.pane("help-desk").state)
        pass(4_000)
        assertEquals("hello", texts(visitor.talk("help-desk")).last())
        visitor.say("help-desk", "again")
        assertNotEquals(turn, visitor.pane("help-desk").reach!!.turn)
        pass(4_000)
        assertNull("it is over", visitor.pane("help-desk").reach!!.turn)
    }

    @Test fun anotherProgramInThePaneIsAnotherAgent() = runBlocking {
        val visitor = Visitor()
        val stranger = SampleComputer.agent("help-desk").copy(process = "sample.2")
        assertEquals(SayResult.AgentEnded, visitor.ways.say("hello", stranger, UUID.randomUUID(), emptyList()))
        assertEquals(TalkRead.NoTalk, visitor.ways.latest(stranger))
    }

    @Test fun anUnknownPlaceInTheTalkStartsAgain() = runBlocking {
        val visitor = Visitor()
        assertEquals(TalkRead.Changed, visitor.ways.newer(her("help-desk"), "?"))
        assertEquals(TalkRead.Changed, visitor.ways.older(her("help-desk"), "?"))
        val talk = visitor.talk("test-runner")
        assertEquals(listOf(talk.items[0]), (visitor.ways.older(her("test-runner"), talk.items[1].id) as TalkRead.Page).page.items)
    }

    @Test fun anAgentHasGivenAFile() = runBlocking {
        for ((language, words) in listOf("en" to "Start KOVAN", "tr" to "KOVAN'ı başlatın")) {
            val visitor = Visitor(language)
            val file = visitor.talk("docs-writer").given!!.single()
            assertEquals("the same at every reading", file, visitor.talk("docs-writer").given!!.single())
            assertEquals(FileKind.TEXT to "md", file.kind to file.nameOnDisk.substringAfterLast('.'))
            assertTrue(String((visitor.ways.given(file) as GivenResult.Here).bytes).contains(words))
            assertTrue(visitor.ways.forgetGiven(file.id))
            assertEquals(emptyList<Any>() to GivenResult.Gone, visitor.talk("docs-writer").given to visitor.ways.given(file))
            assertEquals(emptyList<Any>(), visitor.talk("help-desk").given)
        }
    }

    @Test fun aVisitorStartsAnAgentAndClosesHer() {
        val visitor = Visitor()
        val folders = runBlocking { (visitor.ways.folders() as FoldersRead.Page).projects }
        assertEquals("one of each, so that a visitor sees the warning", listOf(true, false), folders.map { it.asks })
        val id = UUID.randomUUID()
        val garden = folders[0].id
        val first = (visitor.begin(garden, id) as BeginResult.Began).agent!!
        assertEquals("the same start is one agent", BeginResult.Began(first), visitor.begin(garden, id))
        assertEquals(8, visitor.panes.size)
        val she = visitor.panes.last()
        assertEquals(first.id to true, she.reach!!.agent to she.reach!!.closes)
        val atFirst = she.reach!!.moment!!
        assertEquals(SayResult.Sent, visitor.say(first.name, "hello"))
        assertEquals("the visitor saw her at rest, and she works", CloseResult.MOVED_ON, visitor.close(first.id!!, atFirst))
        pass(4_000)
        assertEquals("she rests again, with words that nobody has read", CloseResult.MOVED_ON, visitor.close(first.id!!, atFirst))
        assertEquals(CloseResult.CLOSED, visitor.close(first.id!!, visitor.panes.last().reach!!.moment!!))
        assertEquals(7, visitor.panes.size)
        val second = (visitor.begin(garden) as BeginResult.Began).agent!!
        assertNotEquals("nobody gets the place of one who is gone", first.id, second.id)
        assertEquals(BeginResult.NoProject, visitor.begin("nowhere"))
        repeat(SampleComputer.MOST - 1) { assertTrue(visitor.begin(garden) is BeginResult.Began) }
        assertEquals(BeginResult.TooMany, visitor.begin(garden))
        assertEquals("another program is not closed from here", CloseResult.NOT_POSSIBLE, visitor.close(her("help-desk"), visitor.pane("help-desk").reach!!.moment!!))
    }

    @Test fun aTaskIsWorkedOnAndHasItsResult() = runBlocking {
        val visitor = Visitor()
        assertEquals(emptyList<Task>(), visitor.tasks)
        val id = UUID.randomUUID()
        val given = (visitor.give("Water the beds", "garden", id) as GiveResult.Given).task
        assertEquals(given, (visitor.give("Water the beds", "garden", id) as GiveResult.Given).task)
        assertEquals("the same task is one", listOf(Task.State.WORKING), visitor.tasks.map { it.state })
        assertEquals("she stands in the hive too", given.agent!!.id, visitor.panes.last().reach!!.agent)
        assertEquals("nobody takes back or deletes what goes on", RemoveResult.UNDERWAY to RemoveResult.UNDERWAY, visitor.ways.drop(given.id) to visitor.ways.forget(given.id))
        pass(3_000)
        val done = visitor.tasks.single()
        assertEquals(listOf(Task.State.DONE, texts(visitor.talk(given.agent!!.name)).last()), listOf(done.state, done.result))
        assertEquals(RemoveResult.REMOVED, visitor.ways.forget(done.id))
        assertEquals(emptyList<Task>(), visitor.tasks)
        assertEquals(GiveResult.NoProject, visitor.give("x", "nowhere"))
    }

    /** She was closed before she had finished: nobody says that it is done. */
    @Test fun aTaskWhoseAgentIsGoneIsUnknown() {
        val visitor = Visitor()
        val task = (visitor.give("Water the beds", "garden") as GiveResult.Given).task
        assertEquals(CloseResult.CLOSED, visitor.close(task.agent!!.id!!, visitor.panes.last().reach!!.moment!!))
        pass(10_000)
        assertEquals(Triple(Task.State.UNKNOWN, Task.Why.ENDED, null), visitor.tasks.single().run { Triple(state, why, result) })
    }

    /** She was closed behind her work: what she has done stays done, and so does the time of it. */
    @Test fun aTaskThatWasDoneKeepsItsResultWithoutItsAgent() {
        val visitor = Visitor()
        val task = (visitor.give("Water the beds", "garden") as GiveResult.Given).task
        pass(10_000)
        val done = visitor.tasks.single()
        assertTrue("or this shows nothing", done.state == Task.State.DONE && done.result != null)
        assertEquals(CloseResult.CLOSED, visitor.close(task.agent!!.id!!, visitor.panes.last().reach!!.moment!!))
        assertEquals("she is gone", emptyList<String>(), visitor.panes.map { it.name }.filter { it == task.agent!!.name })
        pass(10_000)
        assertEquals("closed behind the work", Task.State.DONE to done.result, visitor.tasks.single().run { state to result })
        assertEquals(done, visitor.tasks.single())
    }

    @Test fun whatHappenedFollowsTheAgents() {
        val visitor = Visitor()
        val all = visitor.happened()
        for (pane in visitor.panes) {
            val row = all.rows.singleOrNull { it.name == pane.name }
            val tells = pane.agent == "claude"
            assertEquals(pane.name, (tells && pane.state == Pane.State.DONE) to (tells && pane.state == Pane.State.BLOCKED), (row?.finished == 1) to (row?.asked == 1))
        }
        val times = all.rows.map { row -> listOfNotNull(row.finishedMs, row.askedMs, row.beganMs, row.endedMs).max() }
        assertEquals(times.sortedDescending(), times)
        assertTrue(times.isNotEmpty() && times.all { it in all.sinceMs..all.atMs })
        assertTrue(all.isComplete)
        assertEquals("nothing since then", emptyList<Any>(), visitor.happened(all.cursor).rows)
        pass(1_000)
        visitor.begin("garden")
        assertEquals(listOf("garden"), visitor.happened(all.cursor).rows.map { it.name })
    }

    @Test fun whatSheHasChangedCanBeRead() = runBlocking {
        val visitor = Visitor()
        val list = (visitor.ways.changes(her("ios-builder")) as ChangesRead.There).value
        assertFalse(list.files.isEmpty())
        for (file in list.files.filter { it.hasLines }) assertEquals(file, (visitor.ways.change(her("ios-builder"), file.id) as ChangesRead.There).value.file)
        assertFalse(visitor.ways.changes(her("help-desk")) is ChangesRead.There)
    }

    /** It cannot call anybody: nothing that opens a line is named in its sources, and of the app's own way to a computer only the words. */
    @Test fun itHasNoWayToTheNet() {
        val sources = File(System.getProperty("kovanz.main")!!, "kotlin/io/github/umitkacar/kovanz/sample").listFiles()!!.filter { it.extension == "kt" }
        assertTrue(sources.size >= 4)
        val outside = Regex("""\b(?:java\.net|java\.nio|javax|okhttp3|okio|android\.net|android\.webkit|io\.github\.umitkacar\.kovanz\.link)\.[\w.*]+""")
        val harmless = setOf("java.net.URLDecoder") + listOf("Answer", "ComputerWays", "LineEvent", "TerminalLink").map { "io.github.umitkacar.kovanz.link.$it" }
        assertEquals(emptyList<String>(), sources.flatMap { file -> outside.findAll(file.readText()).map { it.value }.filter { it !in harmless }.map { "${file.name}: $it" } })
    }

    /** Every call that the app can make has an answer, and the ones that a sample cannot give are those of an older computer. */
    @Test fun whatItDoesNotKnowItSays() {
        val visitor = Visitor()
        for (call in listOf(Call.machines(), Call.check(), Call.listen(null), Call.listenOff(), Call.fileLimits(), Call.lines(her("help-desk"))))
            assertEquals(call.path, Refusal.Kind.NOT_FOUND, visitor.computer.ask(call).refusal!!.kind)
    }

    @Test fun twoVisitsKnowNothingOfEachOther() {
        val first = Visitor()
        first.say("help-desk", "hello")
        first.begin("garden")
        val second = Visitor()
        assertEquals(7 to Pane.State.IDLE, second.panes.size to second.pane("help-desk").state)
        assertFalse("hello" in texts(second.talk("help-desk")))
    }

    @Test fun aTextWithoutItsTurkishIsNotRead() {
        assertThrows(JSONException::class.java) { SampleScript.read(text.replaceFirst("\"tr\"", "\"xx\"")) }
    }
}
