package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.umitkacar.kovanz.answers.MyAnswers
import io.github.umitkacar.kovanz.answers.MyAnswersPage
import io.github.umitkacar.kovanz.answers.nameOf
import io.github.umitkacar.kovanz.board.BoardPage
import io.github.umitkacar.kovanz.board.BoardRoom
import io.github.umitkacar.kovanz.board.BoardWay
import io.github.umitkacar.kovanz.board.ListRead
import io.github.umitkacar.kovanz.contract.Board
import io.github.umitkacar.kovanz.contract.Feed
import io.github.umitkacar.kovanz.changes.ChangesPage
import io.github.umitkacar.kovanz.changes.ChangesRoom
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.happened.HappenedPage
import io.github.umitkacar.kovanz.happened.HappenedRead
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.happened.HappenedWay
import io.github.umitkacar.kovanz.hive.AgentList
import io.github.umitkacar.kovanz.hive.ComputerHive
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.hive.InboxPage
import io.github.umitkacar.kovanz.hive.Look
import io.github.umitkacar.kovanz.hive.LookStore
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.shownName
import io.github.umitkacar.kovanz.search.LinesRead
import io.github.umitkacar.kovanz.search.SearchPage
import io.github.umitkacar.kovanz.search.SearchRoom
import io.github.umitkacar.kovanz.talk.AgentPage
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.CommandHints
import io.github.umitkacar.kovanz.talk.CommandsPage
import io.github.umitkacar.kovanz.talk.GivenCard
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.QuestionCard
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkReading
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.talk.TalkScreen
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.tasks.GiveResult
import io.github.umitkacar.kovanz.tasks.RemoveResult
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.tasks.TaskWay
import io.github.umitkacar.kovanz.tasks.TasksPage
import io.github.umitkacar.kovanz.tasks.TasksRead
import java.io.File
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.MainScope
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

/**
 * EVERY text that the computer sends carries signs that nobody sees, one of which turns the letters after it round. No screen
 * may show one of them. A new screen gets its test here; a new field of the contract is covered without a change.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h2400dp")
class NothingHiddenTest {
    @get:Rule val place = TemporaryFolder()
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var screen by mutableStateOf<@Composable () -> Unit>({})

    /** Only these are words between the two programs: a changed one has another meaning, and none is shown as it came. */
    private val signals = setOf("state", "who", "kind", "role", "refusal", "mark")

    private fun spoiled(value: Any?, name: String = ""): Any? = when (value) {
        is JSONObject -> JSONObject().also { out -> value.keys().forEach { out.put(it, spoiled(value.get(it), it)) } }
        is JSONArray -> JSONArray().also { out -> repeat(value.length()) { out.put(spoiled(value.get(it), name)) } }
        is String -> if (name in signals) value else "$value$HIDDEN"
        else -> value
    }

    private fun answer(file: String, change: (JSONObject) -> Unit): Reply {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, file).readText()).getJSONObject("reply")
        val body = reply.getJSONObject("body")
        change(body.getJSONObject("data"))
        body.put("data", spoiled(body.getJSONObject("data")))
        return Reply.read(reply.getInt("status"), body.toString().toByteArray())
    }
    private fun agents(change: (session: JSONObject, first: JSONObject) -> Unit = { _, _ -> }) = Session.all(answer("agents.json") { data ->
        data.getJSONArray("sessions").getJSONObject(0).let { change(it, it.getJSONArray("panes").getJSONObject(0)) }
    })

    private fun show(what: @Composable () -> Unit) {
        screen = what
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { screen() } } }
    }

    /** All that can be read or heard on the screen now. */
    private fun words(): List<String> {
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        val nodes = phone.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::all)
        return nodes.flatMap { node ->
            val config = node.config
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                listOfNotNull(config.getOrNull(SemanticsProperties.StateDescription), config.getOrNull(SemanticsProperties.EditableText)?.text, config.getOrNull(SemanticsProperties.PaneTitle),
                    config.getOrNull(SemanticsProperties.Error), config.getOrNull(SemanticsActions.OnClick)?.label) + config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }
        }
    }
    private fun nothingIsHidden(vararg expected: String) {
        phone.waitForIdle()
        val words = words()
        for (word in words) assertEquals("shown as it came", word, word.lines().joinToString("\n") { TalkText.cleanLine(it) })
        for (part in expected) assertTrue("$part is not on the screen: $words", words.any { part in it })
    }

    @Test fun inTheInbox() {
        val reply = answer("agents.json") { data ->
            fun item(vararg fields: Pair<String, String>) = JSONObject().also { for ((name, value) in fields) it.put(name, value) }
            val items = listOf(item("kind" to "pane", "state" to "blocked", "session" to "demo", "id" to "%1", "task" to "the garden"), item("kind" to "pane", "state" to "done", "session" to "demo", "id" to "%9", "name" to "gone"),
                item("kind" to "handoff", "state" to "pending", "session" to "demo", "id" to "h1", "task" to "review the path", "from" to "ada", "to" to "lin"))
            data.put("inbox", JSONObject().put("items", JSONArray(items)).put("errors", JSONArray(listOf("Handoffs unavailable."))).put("complete", false))
        }
        show { InboxPage(HiveReading().read(Session.all(reply), 1, inbox = Inbox.of(reply))) { _, _ -> } }
        nothingIsHidden("work %1", "the garden", "gone", "review the path", "ada", "lin", "Handoffs unavailable.")
        // A word of the computer that this app does not know is shown as it came, but for the signs that nobody sees.
        val item = Inbox.Item("pane", "a new word$HIDDEN", "demo", "%9", "gone", null, null, false, null, null)
        screen = { InboxPage(HiveReading().read(Session.all(reply), 1, inbox = Inbox(listOf(item), emptyList(), true))) { _, _ -> } }
        nothingIsHidden("a new word")
    }

    @Test fun inTheList() {
        val sessions = agents { _, first -> first.put("task", "110 tests") }
        show { AgentList(HiveReading().read(sessions, 1)) { _, _, _ -> } }
        phone.onNodeWithTag("fold").performClick()
        nothingIsHidden("demo", "work %0", "110 tests", "work %2")
        val unread = agents { session, _ -> session.put("unavailable", true).put("error", "no server") }
        screen = { AgentList(HiveReading().read(unread, 1).lost()) { _, _, _ -> } }
        nothingIsHidden("no server", "Computer unreachable")
    }

    @Test fun inTheTalk() {
        val pane = agents().single().panes.first()
        val page = TalkPage.of(answer("talk.json") { data ->
            data.getJSONArray("items").getJSONObject(2).put("text", "# Done\n\n1. **bold** `code`\n\n> quoted\n\n[docs](https://example.org/a)\n\n```sh\nls -l\n```\n\nthe end")
        })
        show { AgentPage("ada", pane, TalkReading().latest(page, 1), seen = {}, older = {}, close = {}) }
        phone.onNodeWithTag("work").performClick()
        nothingIsHidden("Done", "bold code", "quoted", "docs", "ls -l", "the end", "swift build", "swift test", "Hive.swift", "Testleri")
    }

    @Test fun whereAPersonWrites() {
        val pane = agents().single().panes[1]
        val her = pane.reach!!.agent!!
        val talk = answer("talk.json") {}
        val way = object : TalkWay {
            override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage.of(talk).let { page -> page.copy(items = page.items.map { it.copy(files = listOf(TalkFile("notes.txt$HIDDEN", FileKind.GONE))) }) })
            override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
            override suspend fun older(agent: AgentId, item: String) = latest(agent)
            override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>) = SayResult.NotReady(Refusal.Why.WORKING)
        }
        // The name of a document comes from whoever wrote it.
        val memory = TalkMemory(place.newFolder())
        memory.save(TalkMemory.Note(outgoing = TalkMemory.Outgoing("hello", tried = true, files = listOf(TalkMemory.KeptFile(UUID.randomUUID(), "plan.pdf$HIDDEN", FileKind.PDF)))), her.pin + "\n" + her.process)
        val room = TalkRoom(her, way, memory)
        var hers by mutableStateOf(pane)
        show { TalkScreen("ada", hers, hers, room, remember { Answering() }, { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}, openTerminal = {}) {} }
        phone.waitUntil(10_000) { room.reading.items.isNotEmpty() }
        nothingIsHidden("110 test", "notes.txt", "plan.pdf", "swift test", "Run the tests", "Answer the question first")
        // A question that nobody could name: the last lines of her screen.
        phone.runOnIdle { hers = pane.copy(reach = pane.reach!!.copy(question = null, screen = listOf("Pick one$HIDDEN", "> red$HIDDEN"))) }
        nothingIsHidden("Pick one", "> red", "She waits for your answer.")
    }

    @Test fun onThePagesOfAComputer() {
        val sessions = agents { _, first -> first.getJSONObject("reach").put("question", JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText())
            .getJSONObject("reply").getJSONObject("body").getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(1).getJSONObject("reach").getJSONObject("question")) }
        val talk = answer("talk.json") {}
        val ways = ComputerWays { talk }
        val memory = TalkMemory(place.newFolder())
        // As the app does with each reading: who calls is told from it.
        var call by mutableStateOf(HiveCall.next(null, sessions))
        LookStore(phone.activity).look = Look.HIVE
        show { ComputerHive(HiveReading().read(sessions, 1), HiveStory().read(sessions, 1), call, shownName("work computer$HIDDEN", null), { HerRoom(TalkRoom(it, ways, memory), ways, MainScope()) }, {}, {}) }
        nothingIsHidden("work computer", "demo", "work %1", "work %0 and 1 more need you", "Run this command?", "swift test", "Run the tests", "1 other pane")
        // Nobody could name what she asks: the last line of her screen says it.
        val unnamed = sessions.map { s -> s.copy(panes = s.panes.map { p -> p.copy(reach = p.reach?.copy(question = null, screen = listOf("Which one$HIDDEN?"))) }) }
        phone.runOnIdle { call = HiveCall.next(null, unnamed) }
        nothingIsHidden("Which one", "Answer")
        phone.onNodeWithContentDescription("List").performClick()
        nothingIsHidden("work computer", "demo", "work %0")
        phone.onAllNodesWithTag("agent")[0].performClick()
        nothingIsHidden("Run this command?", "swift test", "Run the tests", "Deny", "shown safely", "110 test")
    }

    @Test fun onTheCardOfAQuestion() {
        val alike = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONArray("look_alikes")
        val pane = agents { session, _ -> session.getJSONArray("panes").getJSONObject(1).getJSONObject("reach").getJSONObject("question").put("look_alikes", alike) }.single().panes[1]
        val question = pane.reach!!.question!!
        val answering = Answering().also { it.show(question, pane.reach!!.agent) }
        show { AgentPage("ada", pane, TalkReading().withoutTalk(), asked = { QuestionCard(question, answering, openTerminal = {}) {} }, seen = {}, older = {}, close = {}) }
        nothingIsHidden("Run this command?", "swift test", "“paypal", "Run the tests", "Deny", "shown safely", "Answer the question first")
        // Her own choices instead of a yes and a no.
        val own = question.copy(hash = "b", title = "Which one?$HIDDEN", choices = question.choices.map { it.copy(role = Question.Role.OTHER) })
        phone.runOnIdle { answering.show(own, pane.reach!!.agent) }
        screen = { QuestionCard(own, answering) {} }
        nothingIsHidden("Which one?")
    }

    /** An agent names the file, and a name that ends in other letters than it shows would be a trap. */
    @Test fun onTheCardOfAFile() {
        val given = JSONObject().put("id", "a".repeat(32)).put("sha256", "b".repeat(64)).put("name", "Plan 2$HIDDEN.pdf").put("kind", "pdf").put("size", 1000).put("at_ms", 1)
        val file = GivenFile.all(JSONArray().put(given)).single()
        show { GivenCard(file, isLoading = false, trouble = null, open = {}) {} }
        nothingIsHidden("Plan 2", ".pdf")
    }

    @Test fun inTheSearch() {
        val page = TalkPage.of(answer("talk.json") {})
        val lines = Lines.of(answer("lines.json") {})
        val computer = object : TalkWay {
            override suspend fun latest(agent: AgentId): TalkRead = TalkRead.Page(page)
            override suspend fun newer(agent: AgentId, cursor: String): TalkRead = TalkRead.Lost
            override suspend fun older(agent: AgentId, item: String): TalkRead = TalkRead.Lost
            override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = SayResult.NoAnswer
        }
        val agent = AgentId("1.2.3", "70.99")
        val room = SearchRoom(agent, computer, { LinesRead.There(lines) }, { "ada$HIDDEN" }, SearchRoom.Side.TALK, EmptyCoroutineContext)
        show { SearchPage(agent, {}) { room } }
        nothingIsHidden("ada", "110 test")
        phone.onNodeWithTag("field").performTextInput("test")
        phone.mainClock.advanceTimeBy(400)
        nothingIsHidden("Talk · ", "110 test")
        phone.onNodeWithTag("TERMINAL").performClick()
        nothingIsHidden("swift test", "All tests")
    }

    /** The sentence of a command is its author's, and a project can come from anybody. A name with such a sign is no name. */
    @Test fun amongHerCommands() {
        assertEquals(emptyList<HerCommand>(), HerCommand.all(answer("commands.json") {}))
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "commands.json").readText()).getJSONObject("reply").getJSONObject("body")
        val list = reply.getJSONObject("data").getJSONArray("commands")
        repeat(list.length()) { n -> list.getJSONObject(n).run { put("about", getString("about") + HIDDEN); put("hint", "[version]$HIDDEN") } }
        val all = HerCommand.all(Reply.read(200, reply.toString().toByteArray()))
        show { CommandsPage(all, {}) {} }
        nothingIsHidden("/release [version]", "Builds the app and writes what is new.", "/docs:look-up")
        screen = { CommandHints(all) {} }
        nothingIsHidden("/release [version]", "Reads the changes of today.")
    }

    @Test fun inTheChanges() {
        val way = ComputerWays { call -> answer(if (call.path == "/v2/changes") "changes.json" else "change.json") {} }
        show { ChangesPage(AgentId("1.2.3", "70.99"), {}) { ChangesRoom(AgentId("1.2.3", "70.99"), way) } }
        nothingIsHidden("~/work/garden", "main", "The first bee flies", "bee.py", "before: src/box.py")
        phone.onNodeWithText("bee.py", substring = true).performClick()
        nothingIsHidden("bee.py", "def fly(bee):", "return bee.up()", "paypal")
    }

    @Test fun inTheTasks() {
        val tasks = Task.all(answer("tasks.json") {})
        val projects = Project.all(answer("projects.json") {})
        val way = object : TaskWay {
            override suspend fun read() = TasksRead.Page(tasks, projects)
            override suspend fun give(text: String, project: String, id: UUID, files: List<UUID>, tap: Tap) = GiveResult.NoAnswer
            override suspend fun drop(task: String) = RemoveResult.NO_ANSWER
            override suspend fun forget(task: String) = RemoveResult.NO_ANSWER
        }
        val room = TaskRoom(way)
        show { TasksPage(room, HiveReading().read(agents(), 1), true, null, {}, { _, _, _ -> }) {} }
        nothingIsHidden("Run the tests", "ada", "garden", "All 110 tests pass.")
        phone.onNodeWithTag("new").performClick()
        nothingIsHidden("garden", "letters", "~/Documents/letters")
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onAllNodesWithTag("task")[0].performClick()
        nothingIsHidden("Run the tests", "ada", "garden")
    }

    @Test fun whereWhatHappenedIsTold() {
        val told = Happened.of(answer("happened.json") { it.put("complete", false).put("more", true) })
        val room = HappenedRoom(object : HappenedWay { override suspend fun happened(after: String?) = HappenedRead.Page(told) }, null, {})
        show { HappenedPage(room, HiveReading().read(agents(), 1), null, { _, _ -> }, {}) {} }
        phone.waitUntil(10_000) { room.phase == HappenedRoom.Phase.LIVE }
        nothingIsHidden("What happened", "work %0", "claude %2", "Her turn ended 3 times", "She asked once", "Began", "Closed", "Something may be missing", "Older ones are left out")
    }

    /** What was written down once is shown for a week. */
    @Test fun whereMyAnswersAreTold() {
        val sessions = agents()
        val pane = sessions.single().panes.single { it.reach?.question != null }
        val answers = MyAnswers(TalkMemory(File(place.root, "talk")))
        answers.of(pane.reach!!.agent!!) { sessions.nameOf(pane.reach!!.agent!!) }.run { ends(begins(pane.reach!!.question!!, pane.reach!!.question!!.choices.first()), AnswerResult.SENT) }
        var isThere by mutableStateOf(true)
        show { MyAnswersPage(answers, HiveReading().read(if (isThere) sessions else emptyList(), 1), null, { _, _ -> }) {} }
        nothingIsHidden("work %1", "Allowed · Bash")
        phone.runOnIdle { isThere = false }
        nothingIsHidden("work %1", "Allowed · Bash")
    }

    @Test fun onTheBoardOfTheOwner() {
        val look = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONArray("look_alikes")
        val board = Board.of(answer("board.json") { it.getJSONArray("tasks").getJSONObject(1).put("look_alikes", look) })
        val feed = Feed.of(answer("feed.json") { it.getJSONArray("messages").getJSONObject(1).put("text", "one\ntwo").put("look_alikes", look) })
        val room = BoardRoom(object : BoardWay {
            override suspend fun board() = ListRead.Page(board)
            override suspend fun feed(after: String?, before: String?) = ListRead.Page(if (after == null) feed else feed.copy(messages = emptyList()))
        })
        show { BoardPage(room, HiveReading().read(agents(), 1)) {} }
        phone.waitUntil(10_000) { room.boardPhase == BoardRoom.Phase.LIVE && room.feedPhase == BoardRoom.Phase.LIVE }
        nothingIsHidden("Water the tomatoes before noon", "ada", "ben", "Garden", "paypal")
        phone.onNodeWithText("Messages").performClick()
        nothingIsHidden("Can you look at them?", "one", "two", "ada", "paypal")
    }

    private companion object { const val HIDDEN = "\u202E\uE000\u2800" }
}
