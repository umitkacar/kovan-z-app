package io.github.umitkacar.kovanz.hive

import android.Manifest
import android.content.ClipboardManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionSupport
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.agents.NewAgentPage
import io.github.umitkacar.kovanz.allCanBeHit
import io.github.umitkacar.kovanz.board.BoardRoom
import io.github.umitkacar.kovanz.breaksNoWord
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.goesAndComesBack
import io.github.umitkacar.kovanz.happened.HappenedPage
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.joy.LocalSounds
import io.github.umitkacar.kovanz.joy.WrittenDown
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.ConnectionCheck
import io.github.umitkacar.kovanz.link.Led
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.link.LocalSameProject
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.link.SameProject
import io.github.umitkacar.kovanz.link.TerminalLink
import io.github.umitkacar.kovanz.several.SeveralMemory
import io.github.umitkacar.kovanz.several.SeveralPlace
import io.github.umitkacar.kovanz.several.SeveralRoom
import io.github.umitkacar.kovanz.several.ToSeveral
import io.github.umitkacar.kovanz.talk.AllBack
import io.github.umitkacar.kovanz.talk.CameBack
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.Mouth
import io.github.umitkacar.kovanz.talk.OneBack
import io.github.umitkacar.kovanz.talk.SpeechVoice
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.tasks.TasksPage
import io.github.umitkacar.kovanz.terminal.LiveTerminal
import io.github.umitkacar.kovanz.terminal.TerminalHabits
import io.github.umitkacar.kovanz.terminal.Terminals
import io.github.umitkacar.kovanz.touch
import java.io.File
import java.io.IOException
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSpeechRecognizer

/** The pages of a paired computer with the answers that stand in the contract, and what each page sends. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class ComputerHiveTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private fun reply(name: String, status: Int? = null): Reply {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply")
        return Reply.read(status ?: reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())
    }
    private val live = HiveReading().read(Session.all(reply("agents")), 1797801049282)
    private var reading by mutableStateOf(live)
    private val asked = mutableListOf<Call>()
    private val written get() = asked.filter { it.method == "POST" }
    private var answer: (Call) -> Reply = { reply(if (it.path == "/v2/file") "file-limits" else it.path.removePrefix("/v2/")) }
    /** Until it is done, nothing that was sent is answered. */
    private var held: CompletableDeferred<Unit>? = null
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        val ways = ComputerWays { call -> asked += call; if (call.method == "POST") held?.await(); answer(call) }
        HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, pauseMs = 1), ways, MainScope())
    }
    private val taskRoom = TaskRoom(ComputerWays { call -> asked += call; answer(call) }, pauseMs = 1)
    private val visit = HappenedRoom(ComputerWays { call -> asked += call; answer(call) }, null, {})
    /** Only where a test wants it. */
    private var board: BoardRoom? = null
    /** What came back from a computer. */
    private var back by mutableStateOf<AllBack?>(null)
    /** Where a touch from outside leads. */
    private var led by mutableStateOf<Led?>(null)
    private val lists = BoardRoom(ComputerWays { call -> asked += call; answer(call) })
    /** How often the page of what happened was left. */
    private var looks = 0
    private val first = live.sessions.single().panes.single { it.id == "%0" }.reach!!.agent!!

    /** The line of a terminal in memory: what the computer sends, and what arrives there. */
    private class Line(val agent: AgentId, val asShell: Boolean) : TerminalLink {
        override val events = Channel<LineEvent>(Channel.UNLIMITED)
        val typed = mutableListOf<String>()
        var isClosed = false
        override suspend fun type(bytes: ByteArray, pressedAt: Long): Boolean { typed += String(bytes); return !isClosed }
        override suspend fun say(word: String): Boolean { if (word == PhoneWord.seen(true)) events.trySend(LineEvent.Word(TerminalWord.Present(sent))); return !isClosed }
        override fun close() { isClosed = true; events.close() }
        private var sent = 0L
        fun opens(isShell: Boolean = false, text: String = "hello") {
            // As KOVAN paints: a row is wiped before anything is written into it.
            val picture = "\u001b[0m\u001b[2J\u001b[1;1H\u001b[0m\u001b[2K$text\u001b[1;1H\u001b[?25h".toByteArray()
            events.trySend(LineEvent.Word(TerminalWord.Open(80, 24, fits = false, isShell = isShell)))
            sent = picture.size.toLong()
            events.trySend(LineEvent.Bytes(picture))
        }
    }
    private val lines = mutableListOf<Line>()
    private object Habits : TerminalHabits { override var letters = 12f; override var knowsTheFit = false }
    private val terminals = Terminals(Habits) { agent, scope, isShell -> LiveTerminal(scope, SystemClock::elapsedRealtime, isShell) { asShell -> Line(agent, asShell).also { lines += it } } }
    private fun isLive() = phone.onAllNodesWithContentDescription("Enter").fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false

    private var story by mutableStateOf(HiveStory().read(live.sessions, 1_000))
    private var call by mutableStateOf(HiveCall.next(null, live.sessions))
    private var turns = 0
    /** Whose end the person has seen, word by word. */
    private val marks = mutableListOf<List<String>>()
    private val scope = MainScope()
    private var pulls = 0
    /** Whether the hive was told to be quiet, and all that the voice was told. */
    private val reads = mutableListOf<Boolean>()
    private val told = mutableListOf<String>()
    private val mouth = object : Mouth {
        override fun voices(told: (List<SpeechVoice>) -> Unit) = told(listOf(SpeechVoice("tr", "tr", false, true, 300), SpeechVoice("en", "en", false, true, 300)))
        override fun say(pieces: List<String>, voice: SpeechVoice, ended: () -> Unit) = true.also { told += pieces }
        override fun beSilent() { told += "silent" }
        override fun close() { told += "closed" }
    }

    private val speaker = WrittenDown()
    private lateinit var glass: View
    private fun felt() = shadowOf(glass).lastHapticFeedbackPerformed()
    /** Only where the phone knows several computers. */
    private var ownName: String? = null
    private var alsoOn: (ProjectWord?) -> List<Pair<String, SameProject>> = { emptyList() }
    private var several: SeveralPlace? = null
    private fun show(first: HiveReading = live, terminals: Terminals? = null, look: Look = Look.LIST, refresh: (suspend () -> Unit)? = null) {
        reading = first
        LookStore(phone.activity).look = look
        phone.setContent { HiveTheme { CompositionLocalProvider(LocalComputerName provides ownName, LocalSameProject provides alsoOn, LocalSounds provides speaker.sounds) { glass = LocalView.current; ComputerHive(reading, story, call, "test-host", ::room, {}, { reads += it }, several = several, mouth = { mouth }, sees = { panes -> marks += panes.map { it.id }; reading = reading.copy(seen = reading.seen.with(panes, reading.sessions)) }, turned = { turns += 1 }, terminals = terminals, refresh = refresh, begins = { open, close -> NewAgentPage(beginning, scope, reading, null, { beganIn += it }, open, close, check) }, tasks = { open, close -> TasksPage(taskRoom, reading, true, null, {}, open, close) }, happened = { beside, open, close -> HappenedPage(visit, reading, beside, open, { looks += 1 }, close) }, board = board, back = back, led = led, arrived = { led = null }, leaves = { if (it == Left.BEGINNING) beginning.leave() }) } } }
    }
    /** The line of a terminal lives in the main thread, which goes on only when somebody lets it: here as fast as the real time. */
    private fun until(isTrue: () -> Boolean) = phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); isTrue() }
    private fun waitsFor(text: String) = phone.waitUntil(20_000) { phone.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Page, call and program: what the person writes, stops and answers goes to the one whose page it is. */
    @Test fun aMessageGoesToHerAlone() {
        show()
        next { it.copy(state = Pane.State.IDLE, reach = it.reach!!.copy(turn = null)) }
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("field").performTextInput("Good morning")
        phone.onNodeWithContentDescription("Your message to her").assertExists("a name for the ear, also when something is written")
        phone.onNodeWithTag("send").performClick()
        // It leaves in the room of hers, and that is in the main thread.
        until { written.isNotEmpty() }
        passes()
        val said = written.single()
        assertEquals("/v2/say", said.path)
        val body = JSONObject(String(said.body))
        assertEquals(listOf("Good morning", first.pin, first.process), listOf(body["text"], body["pin"], body["process"]))
    }

    @Test fun aStopNamesTheTurnThatStandsThere() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        passes()
        phone.onNodeWithTag("stop").performClick()
        phone.waitUntil(20_000) { written.isNotEmpty() }
        val stop = written.single()
        assertEquals("/v2/stop", stop.path)
        val body = JSONObject(String(stop.body))
        assertEquals(listOf("1797801012345", first.pin, first.process), listOf(body["turn"], body["pin"], body["process"]))
    }

    /** From the reading of the hive to her page: only one that was asked for after the word shows that she works on. */
    @Test fun aReadingAfterTheWordBringsTheButtonBack() = bringsTheButtonBack { at -> next(beganMs = at) { it } }
    /** Also when it says no more than that nothing is new: she works on, as before. */
    @Test fun nothingNewAfterTheWordBringsTheButtonBack() = bringsTheButtonBack { at -> phone.runOnIdle { reading = reading.again(1797801052282, at) } }

    /** The whole app of a computer, with a question over the list. */
    @Test fun whileNothingIsNewNothingIsComposed() {
        show()
        phone.waitForIdle()
        val same = composed { phone.runOnIdle { reading = reading.again(1797801052282, SystemClock.elapsedRealtime()); story = story.again(reading.sessions, 4_000) }; phone.waitForIdle() }
        assertEquals(emptyMap<String, Int>(), same)
    }

    private fun bringsTheButtonBack(read: (Long) -> Unit) {
        val before = answer
        answer = { if (it.path == "/v2/stop") Reply.read(409, """{"version":2,"error":"not_ready","why":"over"}""".toByteArray()) else before(it) }
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        passes()
        phone.onNodeWithTag("stop").performClick()
        phone.waitUntil(20_000) { written.isNotEmpty() }
        passes()
        read(1)
        passes()
        phone.onNodeWithTag("stop").assertDoesNotExist()
        read(SystemClock.elapsedRealtime())
        waitsFor("She works on, so nothing was stopped. Try again.")
        phone.onNodeWithTag("stop").assertExists()
    }

    @Test fun anAnswerNamesTheQuestionThatWasRead() {
        val reach = live.sessions.single().panes.single { it.id == "%1" }.reach!!
        show()
        phone.onNodeWithText("work %1").performClick()
        waitsFor("Run this command?")
        assertTrue("a question is no place to write", phone.onAllNodesWithTag("field").fetchSemanticsNodes().isEmpty())
        passes()
        assertEquals("nothing goes by itself", emptyList<Call>(), written)
        phone.onNodeWithText("Allow").performClick()
        until { written.isNotEmpty() }
        val said = written.single()
        assertEquals("/v2/answer", said.path)
        val body = JSONObject(String(said.body))
        assertEquals(listOf(1, "5d41402abc4b2a76", reach.agent!!.pin, reach.agent!!.process), listOf(body["n"], body["hash"], body["pin"], body["process"]))
    }

    /** From the words of the computer to the card, wherever the question is answered: over the comb and on her page. */
    @Test fun aWordThatIsNotWhatItSeemsIsNamedWhereverSheAsks() {
        val vector = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("agents.json").readText())
        val body = vector.getJSONObject("reply").getJSONObject("body")
        body.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(1).getJSONObject("reach").getJSONObject("question")
            .put("command", "curl \u0440\u0430ypal.com").put("look_alikes", vector.getJSONArray("look_alikes"))
        val named = HiveReading().read(Session.all(Reply.read(200, body.toString().toByteArray())), 1797801049282)
        call = HiveCall.next(null, named.sessions)
        show(named, look = Look.HIVE)
        val said = "“paypal” is not what it seems. These letters come from another alphabet: \u0440 \u0430"
        waitsFor(said)
        assertEquals("over the comb", 1, phone.onAllNodesWithTag("alike").fetchSemanticsNodes().size)
        phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText("work %1").performClick()
        waitsFor("curl \u0440\u0430ypal.com")
        phone.onNodeWithText(said).assertIsDisplayed()
    }

    @Test fun aSilentComputerIsNamedOnEveryPage() {
        show(HiveReading())
        waitsFor("Connecting")
        phone.runOnIdle { reading = reading.lost() }
        waitsFor("Computer unreachable")
        phone.onNodeWithText("Connecting").assertDoesNotExist()
        phone.runOnIdle { reading = live }
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        answer = { throw IOException("no line") }
        phone.runOnIdle { reading = reading.lost() }
        phone.waitUntil(20_000) { phone.onAllNodes(androidx.compose.ui.test.hasText("The computer does not answer.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithText("110 test geçti, hata yok.").assertExists()
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("Computer unreachable")
        assertEquals("the agents of the last reading stay", 2, phone.onAllNodesWithTag("agent").fetchSemanticsNodes().size)
    }

    /** It answers, and not with a reading: that is no silence. What the card over the pages says is not said twice. */
    @Test fun anErrorIsNotSaidAsSilence() {
        call = null
        show()
        phone.runOnIdle { reading = reading.failed(Notice(R.string.computer_is_busy), isNamed = false) }
        waitsFor("The computer is busy at this moment. The app keeps trying.")
        for (silence in listOf("Computer unreachable", "What can I do?")) phone.onNodeWithText(silence).assertDoesNotExist()
        phone.onNodeWithText("Showing the last reading from", substring = true).assertExists()
        assertEquals("the agents of the last reading stay", 2, phone.onAllNodesWithTag("agent").fetchSemanticsNodes().size)
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("The computer is busy at this moment. The app keeps trying.").assertExists()
        phone.runOnIdle { reading = reading.failed(Notice(R.string.check_kovan_off), isNamed = true) }
        phone.waitForIdle()
        phone.onNodeWithTag("old").assertExists()
        for (words in listOf("KOVAN does not answer", "Computer unreachable", "Server error")) phone.onNodeWithText(words, substring = true).assertDoesNotExist()
        phone.runOnIdle { reading = reading.lost() }
        waitsFor("Computer unreachable")
    }

    /** For the ear: what a press on the line of the other panes does. */
    @Test fun theLineOfTheOtherPanesSaysWhereItLeads() {
        call = null
        show(look = Look.HIVE)
        phone.onNodeWithTag("hive").performScrollToNode(hasTestTag("others"))
        assertEquals("show the list", phone.onNodeWithTag("others").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        phone.onNodeWithTag("others").performClick()
        phone.onNodeWithTag("fold").assertExists()
    }

    /** A talk says itself that it is old. Where there is none the page has to say it. */
    @Test fun aSilentComputerIsNamedWhereThereIsNoTalk() {
        answer = { reply("no-talk") }
        show()
        phone.onNodeWithText("work %1").performClick()
        waitsFor("swift test")
        phone.onNodeWithText("Computer unreachable").assertDoesNotExist()
        phone.runOnIdle { reading = reading.lost() }
        waitsFor("Computer unreachable")
        phone.onNodeWithTag("title").assertExists()
        phone.onNodeWithText("What can I do?").assertDoesNotExist()
        phone.onNodeWithText("swift test").assertExists()
        phone.runOnIdle { reading = live }
        phone.waitForIdle()
        phone.onNodeWithText("Computer unreachable").assertDoesNotExist()
        phone.onNodeWithTag("title").assertExists()
    }

    /** The next reading: work %0 as [change] leaves it, or without it. */
    private fun next(beganMs: Long? = null, change: (Pane) -> Pane?) = phone.runOnIdle { reading = HiveReading().read(live.sessions.map { s -> s.copy(panes = s.panes.mapNotNull { if (it.id == "%0") change(it) else it }) }, 1797801052282, beganMs) }
    private fun title(words: String) = phone.waitUntil(20_000) { phone.onAllNodes(hasTestTag("title") and hasText(words)).fetchSemanticsNodes().size == 1 }
    /** Long enough for three more readings of a talk. */
    private fun passes() = repeat(20) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); phone.waitForIdle() }
    /** As long, on the clocks alone: while no page is in front, each waitForIdle would wait two seconds for one. */
    private fun passesUnseen() = repeat(20) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)) }

    @Test fun whoeverIsGoneIsNotThereNowAndCanComeBack() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("field").assertExists()
        next { null }
        title("not there now")
        phone.onNodeWithText("110 test geçti, hata yok.").assertExists()
        phone.onNodeWithTag("field").assertDoesNotExist()
        phone.onNodeWithTag("stop").assertDoesNotExist()
        next { it }
        passes()
        phone.onNodeWithText("not there now").assertDoesNotExist()
        phone.onNodeWithTag("field").assertExists()
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("test-host")
    }

    @Test fun anotherProgramInHerPaneDoesNotTakeHerPlace() {
        val another = live.sessions.single().panes.single { it.id == "%1" }.reach!!.question!!
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("field").performTextInput("only for her")
        next { it.copy(state = Pane.State.BLOCKED, reach = it.reach!!.copy(agent = AgentId(first.pin, "9999.1"), asks = true, question = another)) }
        title("not there now")
        passes()
        phone.onNodeWithTag("card").assertDoesNotExist()
        phone.onNodeWithTag("waiting").assertDoesNotExist()
        // The other one is ready to hear, and hears nothing.
        next { it.copy(state = Pane.State.IDLE, reach = it.reach!!.copy(agent = AgentId(first.pin, "9999.1"))) }
        passes()
        phone.onNodeWithTag("field").assertDoesNotExist()
        phone.onNodeWithText("110 test geçti, hata yok.").assertExists()
        assertEquals("nothing was asked in the name of the other one", emptyList<Call>(), asked.filter { "9999.1" in it.query || "9999.1" in String(it.body) })
        assertEquals(emptyList<Call>(), written)
        assertEquals("what was written to her is kept for her", "only for her", room(first).talk.draft)
    }

    @Test fun aProgramThatIsNotCertainIsADoubtAndNoEnd() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        next { it.copy(reach = it.reach!!.copy(agent = null, hasTalk = false, refusal = Refusal.Why.NO_PROCESS)) }
        phone.waitForIdle()
        phone.onNodeWithText("not there now").assertDoesNotExist()
        phone.onNodeWithText("110 test geçti, hata yok.").assertExists()
        phone.onNodeWithTag("field").assertDoesNotExist()
        phone.onNodeWithTag("stop").assertDoesNotExist()
        // Whoever is certain after the doubt is still measured against her.
        next { it.copy(reach = it.reach!!.copy(agent = AgentId(first.pin, "9999.1"))) }
        title("not there now")
    }

    /** From the list to the tasks and back. */
    @Test fun theTasksAreReadWhileSomebodyLooks() {
        show()
        speaker.heard()
        phone.onNodeWithText("Tasks").performClick()
        assertEquals("a page that opens clicks", listOf("wings-tap"), speaker.heard())
        phone.waitUntil(20_000) { asked.map { it.path }.containsAll(listOf("/v2/projects", "/v2/tasks")) }
        waitsFor("New task")
        assertEquals("reading alone changes nothing", emptyList<Call>(), written)
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("test-host")
        phone.onNodeWithTag("tasks").assertDoesNotExist()
        asked.clear()
        passes()
        assertEquals("nobody looks at the tasks any more", emptyList<Call>(), asked)
    }

    /** From her page to her computer and back into her own field. */
    @Test fun herCommandsAreAskedForInHerNameAndGoIntoHerField() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("commands").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(asked.filter { it.path == "/v2/commands" }.all { first.pin in it.query && first.process in it.query })
        phone.onNodeWithTag("commands").performClick()
        waitsFor("From this project")
        phone.onNodeWithText("/release", substring = true).performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("commands-page").assertDoesNotExist()
        assertEquals("/release ", room(first).talk.draft)
        passes()
        assertEquals("nothing is sent", emptyList<Call>(), written)
    }

    /** The search lies over her page. What stands under it is neither read out nor touched, and it is still there afterwards. */
    @Test fun aSearchAsksForHerLinesAndLeavesHerPageAsItWas() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("field").performTextInput("half a word")
        assertTrue("nobody reads her lines before", asked.none { it.path == "/v2/lines" })
        phone.onNodeWithTag("searches").performClick()
        phone.waitUntil(20_000) { asked.any { it.path == "/v2/lines" } }
        assertTrue(asked.filter { it.path == "/v2/lines" }.all { first.pin in it.query && first.process in it.query })
        phone.onNodeWithTag("title").assertDoesNotExist()
        phone.onNodeWithTag("send").assertDoesNotExist()
        phone.onNodeWithTag("field").performTextInput("Günaydın")
        waitsFor("Terminal · 1")
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("search").assertDoesNotExist()
        phone.onNodeWithTag("title").assertExists()
        assertEquals("half a word", room(first).talk.draft)
        assertEquals("a search changes nothing", emptyList<Call>(), written)
    }

    /** What is not committed lies over her page like the search. It asks for her folder, and writes nothing. */
    @Test fun herFolderIsReadFromHerMenu() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("field").performTextInput("half a word")
        assertTrue("nobody reads her folder before", asked.none { it.path == "/v2/changes" })
        phone.onNodeWithTag("more").performClick()
        phone.onNodeWithText("Changes in this folder").performClick()
        waitsFor("bee.py")
        assertTrue(asked.filter { it.path == "/v2/changes" }.all { first.pin in it.query && first.process in it.query })
        phone.onNodeWithTag("title").assertDoesNotExist()
        phone.onNodeWithText("bee.py").performClick()
        waitsFor("def fly(bee):")
        repeat(2) { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("changes").assertDoesNotExist()
        assertEquals("half a word", room(first).talk.draft)
        assertEquals("looking changes nothing", emptyList<Call>(), written)
    }

    /** Her terminal comes first, and the talk is one tap beside. Each key goes to the one whose page it is. */
    @Test fun herTerminalComesFirstAndTheTalkIsBeside() {
        show(terminals = terminals)
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        assertEquals(first to false, lines.single().run { agent to asShell })
        lines.single().opens()
        until { isLive() }
        until { asked.any { it.path == "/v2/talk" } }
        passes()
        phone.onNodeWithTag("field").assertDoesNotExist()
        assertEquals("what lies under the terminal was not read by anybody", null, room(first).talk.reading.lastRead)
        phone.onNodeWithContentDescription("One").performClick()
        until { lines.single().typed == listOf("1") }
        phone.onNodeWithText("Talk").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("terminal").assertDoesNotExist()
        assertTrue("nobody looks at it any more", lines.single().isClosed)
        until { room(first).talk.reading.lastRead != null }
        phone.onNodeWithTag("field").performTextInput("half a word")
        phone.onNodeWithText("Terminal").performClick()
        until { lines.size == 2 }
        assertEquals("half a word", room(first).talk.draft)
        assertEquals("nothing of the talk was sent", emptyList<Call>(), written)
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("test-host")
        assertTrue(lines.last().isClosed)
    }

    /** Beside the terminal, which needs its rows, stands only what a person should act on. */
    @Test fun herPageSaysWhereElseHerProjectIsOpen() {
        val hers = ProjectWord("TTNCqQHpNMHIhg7HbzFdgg", "main", true)
        alsoOn = { if (it == hers) listOf("studio" to SameProject("b", "main", true, true), "attic" to SameProject("c", "bees", false, false)) else emptyList() }
        fun said() = phone.onAllNodes(hasTestTag("elsewhere")).fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString { it.text } }
        val urgent = "The same project and the same branch are open on studio. Both have changes that are not committed."
        show(terminals = terminals)
        assertEquals("only on her own page", emptyList<String>(), said())
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        assertEquals(listOf(urgent), said())
        phone.onNodeWithText("Talk").performClick()
        phone.waitForIdle()
        assertEquals(listOf(urgent, "The same project is open on attic, branch bees."), said())
        next { it.copy(reach = it.reach!!.copy(project = null)) }
        phone.waitForIdle()
        assertEquals("she works on something else", emptyList<String>(), said())
    }

    /** The question lies under the terminal: neither a finger nor the keys of a keyboard may allow it there. */
    @Test fun aQuestionUnderTheTerminalCannotBeAnswered() {
        show(terminals = terminals)
        phone.onNodeWithText("work %1").performClick()
        until { lines.isNotEmpty() }
        passes()
        phone.onNodeWithText("Allow").assertDoesNotExist()
        phone.onRoot().performKeyInput { repeat(30) { pressKey(Key.Tab); pressKey(Key.DirectionDown); pressKey(Key.Enter) } }
        for (y in 1..11) phone.onNodeWithTag("terminal").performTouchInput { click(Offset(centerX, height * y / 12f)) }
        passes()
        assertEquals(emptyList<Call>(), written)
        phone.onNodeWithText("Talk").performClick()
        phone.onNodeWithTag("allow").assertIsNotEnabled() // nobody has seen it before: it counts a moment later
        passes()
        phone.onNodeWithText("Allow").performClick()
        until { written.isNotEmpty() }
        assertEquals("/v2/answer", written.single().path)
    }

    /** On a phone that cannot keep other apps away, a key goes to her only when a reading of now says that she asks nothing. */
    @Test fun anOldReadingCountsAsAQuestionForARealKey() {
        fun now() = SystemClock.elapsedRealtime()
        fun works(beganMs: Long?) = next(beganMs) { it.copy(state = Pane.State.WORKING, detail = null, reach = it.reach!!.copy(asks = false, question = null)) }
        show(terminals = terminals)
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        val line = lines.single()
        line.opens()
        until { isLive() }
        /** Behind a touch. Escape goes always, so whatever stands before it had its time. */
        fun typed(): String {
            phone.onNodeWithTag("terminal").performTouchInput { click(center) }
            line.typed.clear()
            phone.key(phone.activity.window, KeyEvent.KEYCODE_Y)
            phone.key(phone.activity.window, KeyEvent.KEYCODE_ESCAPE)
            until { line.typed.any { "\u001b" in it } }
            return line.typed.joinToString("")
        }
        works(now())
        assertEquals("read just now", "y\u001b", typed())
        works(now() - 10_000)
        assertEquals("the line has been silent, and nobody has said so yet", "\u001b", typed())
        works(now())
        assertEquals("y\u001b", typed())
        phone.runOnIdle { reading = reading.lost() }
        assertEquals("the computer does not answer", "\u001b", typed())
        works(null)
        assertEquals("nobody knows from when it is", "\u001b", typed())
        next(now()) { it.copy(state = Pane.State.BLOCKED, reach = it.reach!!.copy(asks = true)) }
        assertEquals("she asks", "\u001b", typed())
        fun hasDraft(agent: String) = next(now()) { it.copy(agent = agent, state = Pane.State.UNKNOWN, detail = "composer_has_text", reach = it.reach!!.copy(asks = false, question = null)) }
        hasDraft("claude")
        assertEquals("she writes, and Claude Code would say if it asked", "y\u001b", typed())
        hasDraft("codex")
        assertEquals("a question of Codex can stand over it", "\u001b", typed())
    }

    /** Her terminal and the card of her question under it need the same window: it is free only when both have gone. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun noOtherAppDrawsOverTheTerminalWhenTheCardUnderItGoes() {
        shadowOf(phone.activity.application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        fun hides() = phone.activity.window.attributes.let { it.javaClass.getField("privateFlags").getInt(it) } and 0x00080000 != 0
        show(terminals = terminals)
        assertFalse("a list may be drawn over", hides())
        phone.onNodeWithText("work %1").performClick()
        until { lines.isNotEmpty() }
        assertTrue(hides())
        phone.onNodeWithText("Talk").performClick()
        phone.waitForIdle()
        assertTrue("the terminal has gone, and the card stands there", hides())
        phone.onNodeWithText("Terminal").performClick()
        until { lines.size == 2 }
        phone.runOnIdle {
            reading = HiveReading().read(live.sessions.map { s -> s.copy(panes = s.panes.map { if (it.id == "%1") it.copy(state = Pane.State.WORKING, reach = it.reach!!.copy(asks = false, question = null)) else it }) }, 1797801052282)
        }
        passes()
        assertTrue("the card has gone, and the terminal takes keys", hides())
        phone.onNodeWithText("Talk").performClick()
        phone.waitForIdle()
        assertFalse("nothing is to be allowed any more", hides())
    }

    /** `ls` in front is no end of a shell. The page of an agent ends with her. */
    @Test fun aShellStaysAndAnAgentEnds() {
        show(terminals = terminals)
        fun another() = next { it.copy(reach = it.reach!!.copy(agent = AgentId(first.pin, "9999.1"))) }
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        lines.single().opens(isShell = true)
        until { isLive() }
        another()
        passes()
        assertTrue(!lines.single().isClosed && isLive())
        phone.onNodeWithContentDescription("Back").performClick()
        next { it }
        waitsFor("test-host")
        phone.onNodeWithText("work %0").performClick()
        until { lines.size == 2 }
        lines.last().opens()
        until { isLive() }
        another()
        until { lines.last().isClosed }
        waitsFor("She has ended. This is her last picture.")
        assertEquals("nobody else was opened", 2, lines.size)
    }

    /** Another program stands in her place: only the person's tap turns the page to it, and then all of the page belongs to it. */
    @Test fun openAgainTurnsToTheOneWhoIsThereNow() {
        show(terminals = terminals)
        val other = AgentId(first.pin, "9999.1")
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        lines.single().opens()
        until { isLive() }
        next { null }
        waitsFor("She has ended. This is her last picture.")
        phone.onNodeWithText("Open again").assertDoesNotExist()
        next { it.copy(reach = it.reach!!.copy(agent = other)) }
        waitsFor("Open again")
        assertEquals("nobody turned the page", 1, lines.size)
        phone.runOnIdle { reading = reading.lost() }
        passes()
        phone.onNodeWithText("Open again").assertDoesNotExist()
        next { it.copy(reach = it.reach!!.copy(agent = other)) }
        waitsFor("Open again")
        phone.onNodeWithText("Open again").performClick()
        until { lines.size == 2 }
        assertEquals(other to false, lines.last().run { agent to asShell })
        assertTrue(lines.first().isClosed)
        lines.last().opens()
        until { isLive() }
        phone.onNodeWithContentDescription("One").performClick()
        until { lines.last().typed == listOf("1") }
        assertEquals("nothing went to the one who is gone", emptyList<String>(), lines.first().typed)
        phone.onNodeWithText("not there now").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land") fun onItsSideTheTerminalGetsTheWholePhone() {
        show(terminals = terminals)
        phone.onNodeWithText("work %0").performScrollTo().performClick()
        until { lines.isNotEmpty() }
        lines.single().opens()
        until { isLive() }
        phone.onNodeWithText("Talk").assertDoesNotExist()
        phone.onNodeWithTag("title").assertExists()
        assertTrue(phone.onNodeWithTag("terminal").getUnclippedBoundsInRoot().width > 700.dp)
        phone.onNodeWithContentDescription("The picture of the terminal").assertExists()
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("test-host")
    }

    @Test fun aPhotoWithoutAPlaceIsNamed() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.runOnIdle { room(first).leftOut = 2 to 4 }
        waitsFor("2 files were left out. At most 4 can go at once.")
        phone.onNodeWithText("OK").performClick()
        phone.onNodeWithText("2 files were left out. At most 4 can go at once.").assertDoesNotExist()
        // Android ended the app while the phone was still reading it.
        phone.runOnIdle { room(first).talk.notArrived = 1 }
        waitsFor("1 file had not arrived when the app was closed. Add it again.")
        phone.onNodeWithText("OK").performClick()
        phone.onNodeWithText("1 file had not arrived when the app was closed. Add it again.").assertDoesNotExist()
    }

    private fun whose() = phone.onAllNodes(hasTestTag("whose"), useUnmergedTree = true).fetchSemanticsNodes().flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
    /** With several computers nobody answers, closes or begins on the wrong one. */
    @Test fun eachCardSaysOnWhichComputerSheIs() {
        ownName = "studio"
        answer = closing()
        show(look = Look.HIVE)
        assertEquals("the question in the hive", listOf("Computer: studio"), whose())
        phone.onNodeWithContentDescription("New agent").performClick()
        phone.waitForIdle()
        assertEquals("a new agent", listOf("Computer: studio"), whose())
        phone.onNodeWithContentDescription("Back").performClick()
        cell("work %0").performScrollTo().performClick()
        phone.waitForIdle()
        assertEquals("her page", listOf("Computer: studio"), whose())
        opensTheEnd()
        assertEquals("and the last question to her", listOf("Computer: studio", "Computer: studio"), whose())
    }

    @Test fun withOneComputerNobodyIsTold() {
        show(look = Look.HIVE)
        assertEquals(emptyList<String>(), whose())
        cell("work %0").performScrollTo().performClick()
        phone.waitForIdle()
        assertEquals(emptyList<String>(), whose())
    }

    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land") fun onItsSideHerPageNeedsTheRowItself() {
        ownName = "studio"
        show()
        phone.onNodeWithText("work %0").performClick()
        phone.waitForIdle()
        assertEquals(emptyList<String>(), whose())
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h800dp-land") fun aTabletOnItsSideHasRoomForTheName() {
        ownName = "studio"
        show()
        phone.onNodeWithText("work %0").performClick()
        phone.waitForIdle()
        assertEquals("beside the hive, whoever writes sees to which computer", listOf("Computer: studio"), whose())
    }

    /** On a low glass the cells lie under the question, and what lies there is not drawn yet. */
    private fun cell(name: String) = (hasTestTag("cell") and hasContentDescription(name, substring = true)).let { phone.onNodeWithTag("hive").performScrollToNode(it); phone.onNode(it) }
    /** The question stands at the top. Without this nobody could tell "not there" from "not drawn". */
    private fun toTheTop() { phone.onNodeWithTag("hive").performScrollToIndex(0) }

    /** The page that a new phone opens: the living hive, who calls and what she asks, and a cell for every agent. */
    @Test fun theHiveSaysWhoWaitsAndTakesTheAnswer() {
        val her = live.sessions.single().panes.single { it.id == "%1" }.reach!!.agent!!
        show(look = Look.HIVE)
        waitsFor("Run this command?")
        phone.onNodeWithTag("living-hive").assertExists()
        phone.onNodeWithText("1 agent needs you").assertExists()
        phone.onNodeWithText("work %1 needs you").assertExists()
        assertEquals(2, phone.onAllNodesWithTag("cell").fetchSemanticsNodes().size)
        passes()
        assertEquals("nothing goes by itself", emptyList<Call>(), written)
        phone.onNodeWithText("Allow").performScrollTo().performClick()
        until { written.isNotEmpty() }
        val said = written.single()
        assertEquals("/v2/answer", said.path)
        val body = JSONObject(String(said.body))
        assertEquals(listOf(1, "5d41402abc4b2a76", her.pin, her.process), listOf(body["n"], body["hash"], body["pin"], body["process"]))
        until { phone.onAllNodesWithText("Allowed").fetchSemanticsNodes().isNotEmpty() }
        // One question has one answer: her own page knows of it.
        cell("work %1").performScrollTo().performClick()
        until { phone.onAllNodesWithText("Allowed").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithText("Allow").assertDoesNotExist()
        passes()
        assertEquals(1, written.size)
    }

    /** Her last turn ended in an error. Nothing is asked, so the card leads to her page. */
    @Test fun theHiveCallsForAFailedTurn() {
        val sessions = live.sessions.map { s -> s.copy(panes = s.panes.map { if (it.id == "%1") it.copy(state = Pane.State.UNKNOWN, detail = "last_turn_failed", reach = it.reach!!.copy(asks = false, question = null)) else it }) }
        story = HiveStory().read(sessions, 1_000)
        call = HiveCall.next(null, sessions)
        show(HiveReading().read(sessions, 1797801049282), look = Look.HIVE)
        waitsFor("She has stopped at an error and waits for you.")
        phone.onNodeWithText("1 agent needs you").assertExists()
        phone.onNodeWithText("work %1 needs you").assertExists()
        phone.onNodeWithText("Answer").assertDoesNotExist()
        cell("work %1, stopped at an error").assertExists()
        toTheTop()
        phone.onNodeWithText("Open her page").performScrollTo().performClick()
        title("work %1")
        assertEquals("a tap sends nothing", emptyList<Call>(), written)
    }

    private fun middle(tag: String) = phone.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { (it.left + it.right) / 2 }

    /** A tablet on its side: the hive stays, and one question has one place to answer it. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun onAWideGlassSheStandsBesideTheHive() {
        show(look = Look.HIVE)
        waitsFor("Run this command?")
        phone.onNodeWithText("Choose an agent").assertExists()
        phone.onNodeWithTag("calling").assertExists()
        cell("work %1").performScrollTo().performClick()
        title("work %1")
        waitsFor("Run this command?")
        passes()
        toTheTop()
        phone.onNodeWithTag("living-hive").assertExists()
        phone.onNodeWithText("Choose an agent").assertDoesNotExist()
        phone.onNodeWithTag("calling").assertDoesNotExist()
        assertTrue("the one card is hers", middle("allow") > 390.dp)
        phone.onNodeWithContentDescription("Back").assertDoesNotExist()
        // Another agent takes the place, and the question comes back to the hive.
        cell("work %0").performScrollTo().performClick()
        title("work %0")
        toTheTop()
        waitsFor("Run this command?")
        passes()
        phone.onNodeWithTag("calling").assertExists()
        assertTrue("the one card is in the hive", middle("allow") < 390.dp)
        phone.onNodeWithTag("allow").performScrollTo().performClick()
        until { written.isNotEmpty() }
        assertEquals("/v2/answer", written.single().path)
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        waitsFor("Choose an agent")
        phone.onNodeWithTag("living-hive").assertExists()
    }

    /** Whoever runs in her pane now is not on her page, so what they ask must still be seen. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun besideAPageThatHasLostHerTheHiveStillAsks() {
        val her = live.sessions.single().panes.single { it.id == "%1" }.reach!!
        show(look = Look.HIVE)
        cell("work %1").performScrollTo().performClick()
        title("work %1")
        waitsFor("Run this command?")
        phone.runOnIdle {
            val sessions = live.sessions.map { s -> s.copy(panes = s.panes.map { if (it.id == "%1") it.copy(reach = her.copy(agent = AgentId(her.pin!!, "9999.1"))) else it }) }
            reading = HiveReading().read(sessions, 1797801052282)
            call = HiveCall.next(call, sessions)
        }
        title("not there now")
        toTheTop()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("calling").fetchSemanticsNodes().isNotEmpty() }
        // One tap leads to the one who is there now.
        cell("work %1").performScrollTo().performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithText("not there now").fetchSemanticsNodes().isEmpty() }
        toTheTop()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("calling").fetchSemanticsNodes().isEmpty() }
    }

    /** The tasks take the glass whole. Her page is there again after them, and whoever is opened from a task stands beside the hive. */
    @Test @Config(qualifiers = "en-rUS-w800dp-h1100dp-port") fun onAWideGlassTheListMarksWhoIsOpenAndTheTasksKeepHerPage() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNode(isSelected() and hasTestTag("agent") and hasText("work %0", substring = true)).assertExists()
        phone.onNodeWithTag("field").performTextInput("half a sentence")
        phone.onNodeWithText("Tasks").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("task").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithTag("title").assertDoesNotExist()
        phone.onNodeWithTag("places").assertDoesNotExist()
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("test-host")
        title("work %0")
        phone.onNodeWithText("half a sentence").assertExists()
        // Tapped again she stays as she is.
        phone.onNode(hasTestTag("agent") and hasText("work %0", substring = true)).performClick()
        passes()
        phone.onNodeWithText("half a sentence").assertExists()
        phone.onNode(hasTestTag("agent") and hasText("work %1", substring = true)).performClick()
        title("work %1")
        phone.onNodeWithText("Tasks").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("task").fetchSemanticsNodes().isNotEmpty() }
        phone.onAllNodesWithTag("task")[0].performClick()
        waitsFor("Answer her")
        phone.onNodeWithText("Answer her").performScrollTo().performClick()
        title("work %0")
        phone.onNodeWithTag("places").assertExists()
        phone.onNodeWithTag("tasks").assertDoesNotExist()
    }

    /** Which of the two sides she shows stays with her page while the glass is somebody else's, and goes when the page is closed. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun onAWideGlassHerSideIsKeptUntilHerPageIsClosed() {
        show(terminals = terminals)
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        phone.onNodeWithText("Talk").performClick()
        phone.onNodeWithTag("terminal").assertDoesNotExist()
        phone.onNodeWithText("Tasks").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("tasks").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithContentDescription("Back").performClick()
        title("work %0")
        phone.onNodeWithTag("terminal").assertDoesNotExist()
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        waitsFor("Choose an agent")
        phone.onNode(hasTestTag("agent") and hasText("work %0", substring = true)).performClick()
        title("work %0")
        phone.onNodeWithTag("terminal").assertExists()
    }

    /** The three places stay at the left, and the Inbox marks whose page stands beside it. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun onAWideGlassTheInboxLeadsToAPageBesideIt() {
        show(live.copy(inbox = Inbox(listOf(item("%0", "done"), item("%1", "blocked")), emptyList(), true)))
        phone.onNodeWithText("Inbox").performClick()
        phone.onNode(hasTestTag("agent") and hasText("work %1")).performClick()
        title("work %1")
        phone.onNodeWithTag("inbox").assertExists()
        phone.onNode(hasTestTag("agent") and isSelected()).assert(hasText("work %1"))
        assertTrue(phone.onNodeWithTag("places").getUnclippedBoundsInRoot().right <= 390.dp)
    }

    /** A tablet that shares its glass gets the pages of the phone. */
    @Test @Config(qualifiers = "en-rUS-w600dp-h900dp-port") fun aNarrowerGlassShowsOnePageAtATime() {
        show()
        phone.onNodeWithText("Choose an agent").assertDoesNotExist()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithTag("agent").assertDoesNotExist()
        phone.onNodeWithContentDescription("Back").assertExists()
    }

    /** A small phone and the largest letters of Android: one letter to a line, or a button that nobody can reach, and she waits for ever. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersSheIsAnsweredAndFound() {
        val her = live.sessions.single().panes.single { it.id == "%1" }.reach!!
        show(look = Look.HIVE)
        phone.onNodeWithTag("hive").performScrollToNode(hasTestTag("calling"))
        waitsFor("Run this command?")
        passes()
        for (words in listOf("Deny", "Allow")) phone.isWhole(words)
        assertTrue("whoever sees one button sees the harmless one", phone.onNodeWithTag("deny").getUnclippedBoundsInRoot().bottom <= phone.onNodeWithTag("allow").getUnclippedBoundsInRoot().top)
        phone.onNodeWithTag("allow").performScrollTo().assertIsDisplayed()
        phone.onNodeWithTag("deny").performScrollTo().performClick()
        until { written.isNotEmpty() }
        val body = JSONObject(String(written.single().body))
        assertEquals(listOf(her.question!!.choices.single { it.role == Question.Role.DENY }.n, her.question!!.hash), listOf(body["n"], body["hash"]))
        // A cell would show three letters of her name.
        phone.onNodeWithTag("hive").performScrollToNode(hasTestTag("agent") and hasText("work %1", substring = true))
        phone.onNodeWithTag("comb").assertDoesNotExist()
        phone.isWhole("work %1", lines = 2)
        phone.onNode(hasTestTag("agent") and hasText("work %1", substring = true)).performScrollTo().performClick()
        title("work %1")
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersOneIsBegun() {
        answer = { reply(if (it.path == "/v2/agents/new") "agent-new" else it.path.removePrefix("/v2/")) }
        show()
        phone.onNodeWithContentDescription("New agent").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("project").fetchSemanticsNodes().isNotEmpty() }
        phone.isWhole("Start")
        // The foot is the last thing of the page and no lid over it.
        phone.onNodeWithText("Start").performScrollTo().assertIsDisplayed().performClick()
        waitsFor("A new agent is starting.")
        assertEquals("/v2/agents/new", written.single().path)
    }

    @Test fun allThatCanBePressedHasRoomForAFinger() {
        show(look = Look.HIVE)
        waitsFor("Run this command?")
        passes()
        phone.allCanBeHit()
        phone.onNodeWithContentDescription("List").performClick()
        phone.waitForIdle()
        phone.allCanBeHit()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        passes()
        phone.allCanBeHit()
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("test-host")
        phone.onNodeWithContentDescription("New agent").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("project").fetchSemanticsNodes().isNotEmpty() }
        phone.allCanBeHit()
    }

    /** Her own page is open while the answer from the hive is still on its way: no second yes, not even now. */
    @Test fun anAnswerOnItsWayFromTheHiveLeavesNothingToTapOnHerPage() {
        held = CompletableDeferred()
        show(look = Look.HIVE)
        waitsFor("Run this command?")
        passes()
        phone.onNodeWithText("Allow").performScrollTo().performClick()
        until { written.isNotEmpty() }
        cell("work %1").performScrollTo().performClick()
        title("work %1")
        waitsFor("Run this command?")
        for (word in listOf("Allow", "Deny")) phone.onNodeWithText(word).assertDoesNotExist()
        held!!.complete(Unit)
        until { phone.onAllNodesWithText("Allowed").fetchSemanticsNodes().isNotEmpty() }
        passes()
        assertEquals(1, written.size)
    }

    /** And the other way round: answered on her page, the hive has nothing left to tap. */
    @Test fun whatIsAnsweredOnHerPageIsAnsweredInTheHive() {
        held = CompletableDeferred()
        show(look = Look.HIVE)
        cell("work %1").performScrollTo().performClick()
        waitsFor("Run this command?")
        passes()
        phone.onNodeWithText("Allow").performClick()
        until { written.isNotEmpty() }
        phone.onNodeWithContentDescription("Back").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("calling").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithText("Run this command?").assertExists()
        for (word in listOf("Allow", "Deny")) phone.onNodeWithText(word).assertDoesNotExist()
        held!!.complete(Unit)
        until { phone.onAllNodesWithText("Allowed").fetchSemanticsNodes().isNotEmpty() }
        passes()
        phone.onNodeWithText("Allow").assertDoesNotExist()
        assertEquals(1, written.size)
    }

    /** Between the touch and the sending another question comes up: the yes was not meant for that one, and goes to none. */
    @Test fun aYesNeverReachesTheNextQuestion() {
        val her = live.sessions.single().panes.single { it.id == "%1" }.reach!!
        val next = her.question!!.copy(hash = "aaaaaaaaaaaaaaaa", title = "Remove this folder?", command = "rm -r garden")
        fun asksNext() {
            val sessions = live.sessions.map { s -> s.copy(panes = s.panes.map { if (it.id == "%1") it.copy(reach = her.copy(question = next)) else it }) }
            reading = HiveReading().read(sessions, 1797801052282)
            call = HiveCall.next(call, sessions)
        }
        show(look = Look.HIVE)
        waitsFor("Run this command?")
        passes()
        val yes = phone.onNode(hasText("Allow") and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        phone.runOnUiThread { yes(); rooms.getValue(her.agent!!).answering.show(next, her.agent); asksNext() }
        waitsFor("Remove this folder?")
        passes()
        assertEquals("nothing went out", emptyList<Call>(), written)
        phone.onNodeWithText("Allowed").assertDoesNotExist()
        // The new one is answered by itself, and a third that comes while the word is on its way stays open.
        held = CompletableDeferred()
        phone.onNodeWithText("Allow").performScrollTo().performClick()
        until { written.isNotEmpty() }
        assertEquals("aaaaaaaaaaaaaaaa", JSONObject(String(written.single().body))["hash"])
        phone.runOnIdle { reading = live; call = HiveCall.next(call, live.sessions) }
        waitsFor("Run this command?")
        held!!.complete(Unit)
        passes()
        phone.onNodeWithText("Allowed").assertDoesNotExist()
        phone.onNodeWithText("Allow").assertExists()
        assertEquals(1, written.size)
    }

    /** What was asked before the line broke may be answered long since. */
    @Test fun aSilentComputerAsksNothingInTheHive() {
        show(look = Look.HIVE)
        waitsFor("Run this command?")
        phone.runOnIdle { reading = reading.lost(); story = story.lostTheComputer() }
        waitsFor("Computer unreachable")
        phone.onNodeWithTag("calling").assertDoesNotExist()
        phone.onNodeWithText("The hive is out of reach").assertExists()
        assertEquals("the agents of the last reading stay", 2, phone.onAllNodesWithTag("cell").fetchSemanticsNodes().size)
    }

    @Test fun aQuestionThatNobodyCouldReadLeadsToHer() {
        val unread = live.sessions.map { s -> s.copy(panes = s.panes.map { p -> p.copy(reach = p.reach?.copy(question = null, screen = listOf("Which one?"))) }) }
        call = HiveCall.next(null, unread)
        show(HiveReading().read(unread, 1797801049282), look = Look.HIVE)
        phone.onNodeWithText("Which one?").assertExists()
        phone.onNodeWithTag("card").assertDoesNotExist()
        phone.onNodeWithText("Answer").performScrollTo().performClick()
        title("work %1")
        assertEquals(emptyList<Call>(), written)
    }

    @Test fun aCellLeadsToHerAndTheOtherPanesToTheList() {
        show(look = Look.HIVE)
        cell("work %0").performScrollTo().performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithContentDescription("Back").performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("others").performScrollTo().performClick()
        phone.onNodeWithText("work %2").assertExists()
        assertEquals("the phone keeps it", Look.LIST, LookStore(phone.activity).look)
        assertEquals(1, turns)
        phone.onNodeWithContentDescription("Hive").performClick()
        phone.onNodeWithTag("living-hive").assertExists()
        assertEquals(Look.HIVE to 2, LookStore(phone.activity).look to turns)
    }

    /** On her own page: the button under her newest words, the hive quiet meanwhile, and everything that makes the voice silent. */
    @Test fun herNewestWordsAreReadAloudUntilSomethingElseIsThere() {
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("110 test geçti, hata yok.")
        fun starts() {
            told.clear(); reads.clear()
            phone.onNodeWithText("Read aloud").performScrollTo().performClick()
            phone.waitForIdle()
            assertTrue("$told", told.isNotEmpty() && "silent" !in told)
            assertEquals(listOf(true), reads)
            assertEquals("under her words and above the field", 2, phone.onAllNodesWithText("Stop reading").fetchSemanticsNodes().size)
        }
        fun isSilent(why: String) { phone.waitForIdle(); assertEquals(why, "silent", told.last { it != "closed" }); assertEquals(why, listOf(true, false), reads) }
        starts()
        phone.onNodeWithTag("searches").performClick()
        isSilent("the search lies over her words")
        phone.onNodeWithContentDescription("Back").performClick()
        starts()
        next { it.copy(state = Pane.State.BLOCKED) }
        isSilent("she asks")
        phone.onNodeWithText("Read aloud").assertDoesNotExist()
        next { it }
        starts()
        phone.onNodeWithContentDescription("Back").performClick()
        isSilent("her page is gone")
        assertEquals("closed", told.last())
    }

    /** Her terminal comes to the front while she is read: nobody hears what they no longer see. */
    private fun opened() = shadowOf(phone.activity).nextStartedActivity?.dataString
    private fun copied() = phone.activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
    private fun says(words: String): (Call) -> Reply {
        val before = answer
        return { call ->
            if (call.path != "/v2/talk") before(call) else JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("talk.json").readText()).getJSONObject("reply").run {
                val items = getJSONObject("body").getJSONObject("data").getJSONArray("items")
                for (i in 0 until items.length()) items.getJSONObject(i).let { if (it.optString("text") == "110 test geçti, hata yok.") it.put("text", words) }
                Reply.read(200, getJSONObject("body").toString().toByteArray())
            }
        }
    }

    /** An agent writes the words around an address, so the person reads all of it, and whose it is, before anything opens. */
    @Test fun anAddressInHerWordsAsksBeforeItOpens() {
        answer = says("Read [the notes](https://example.org/notes?x=1) first.")
        show()
        phone.onNodeWithText("work %0").performClick()
        val words = "Read the notes (https://example.org/notes?x=1) first."
        waitsFor(words)
        phone.onNodeWithText(words).performScrollTo().performFirstLinkClick()
        phone.onNodeWithText("Open example.org?").assertIsDisplayed()
        phone.onNodeWithTag("address").assertTextEquals("https://example.org/notes?x=1")
        assertEquals("nothing opens by itself", null, opened())
        phone.onNodeWithText("Cancel").performClick()
        phone.onNodeWithTag("address").assertDoesNotExist()
        assertEquals(null, opened())
        phone.onNodeWithText(words).performFirstLinkClick()
        phone.onNodeWithText("Copy the address").performClick()
        assertEquals("https://example.org/notes?x=1" to null, copied() to opened())
        phone.onNodeWithText(words).performFirstLinkClick()
        // The question has to stand on the glass before its moment can pass.
        phone.waitForIdle()
        phone.mainClock.advanceTimeBy(700)
        phone.onNodeWithText("Open in the browser").performClick()
        assertEquals("https://example.org/notes?x=1", opened())
        phone.onNodeWithTag("address").assertDoesNotExist()
        assertEquals("and she hears nothing of it", emptyList<Call>(), written)
    }

    @Test fun whatIsToBeKnownAboutAPageIsSaid() {
        answer = says("Look at http://localhost:3000 now")
        show()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("Look at http://localhost:3000 now")
        phone.onNodeWithText("Look at http://localhost:3000 now").performScrollTo().performFirstLinkClick()
        phone.onNodeWithText("This page is on the computer, not on the phone.").assertIsDisplayed()
        phone.onNodeWithText("The way to this page is not encrypted.").assertDoesNotExist()
    }

    /** A finger on an address asks, and opens no keyboard; beside it the terminal is what it was. */
    @Test fun anAddressInHerTerminalAsksBeforeItOpens() {
        show(terminals = terminals)
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        lines.single().opens(text = "http://example.org/a")
        until { isLive() }
        passes()
        val keyboard = shadowOf(phone.activity.getSystemService(InputMethodManager::class.java))
        // The letters are small, the glass is wide: the first row begins at the upper left.
        phone.onNodeWithTag("terminal").performTouchInput { click(Offset(60f, 8f)) }
        until { phone.onAllNodesWithTag("address").fetchSemanticsNodes().size == 1 }
        phone.onNodeWithTag("address").assertTextEquals("http://example.org/a")
        phone.onNodeWithText("The way to this page is not encrypted.").assertIsDisplayed()
        assertFalse("the finger was for the address", keyboard.isSoftInputVisible)
        assertEquals(null, opened())
        phone.mainClock.advanceTimeBy(700)
        phone.onNodeWithText("Open in the browser").performClick()
        assertEquals("http://example.org/a", opened())
        assertEquals("no key goes to her", emptyList<String>(), lines.single().typed)
        assertFalse(keyboard.isSoftInputVisible)
        phone.onNodeWithTag("terminal").performTouchInput { click(Offset(60f, height / 2f)) }
        passes()
        phone.onNodeWithTag("address").assertDoesNotExist()
        assertTrue("beside it a finger opens the keyboard", keyboard.isSoftInputVisible)
    }

    @Test fun herTerminalMakesTheVoiceSilent() {
        show(terminals = terminals)
        phone.onNodeWithText("work %0").performClick()
        phone.onNodeWithText("Talk").performClick()
        waitsFor("110 test geçti, hata yok.")
        phone.onNodeWithText("Read aloud").performScrollTo().performClick()
        phone.waitForIdle()
        assertEquals(listOf(true), reads)
        phone.onNodeWithText("Terminal").performClick()
        phone.waitForIdle()
        assertEquals(listOf(true, false), reads)
        assertEquals("silent", told.last())
    }

    private fun item(id: String, state: String, kind: String = "pane", name: String? = null, task: String? = null, ageMs: Long? = null, needsReview: Boolean = false, from: String? = null, to: String? = null) =
        Inbox.Item(kind, state, "demo", id, name, task, ageMs, needsReview, from, to)

    /** Who waits stands before what is good to know; each one leads to her page, and the way back leads here. */
    @Test fun theInboxSaysWhoWaitsAndLeadsToHer() {
        val items = listOf(item("%0", "done", task = "the garden", ageMs = 65 * 60_000L, needsReview = false), item("%1", "blocked", ageMs = 180_000), item("%9", "a word of tomorrow", name = "gone"),
            item("h1", "pending", "handoff", task = "review the path", from = "ada", to = "lin"))
        show(live.copy(inbox = Inbox(items, emptyList(), true)))
        phone.onNodeWithTag("number", useUnmergedTree = true).assertExists()
        phone.onNode(hasContentDescription("Waiting for you: 2"), useUnmergedTree = true).assertExists()
        phone.onNodeWithText("Inbox").performClick()
        assertEquals("the touch is heard", 1, turns)
        for (text in listOf("Waiting for you", "News", "needs you", "3 min", "1 hr, 5 min", "the garden", "a word of tomorrow", "Handoff ada → lin", "pending", "review the path")) phone.onNodeWithText(text, useUnmergedTree = true).assertExists()
        phone.onNodeWithText("Nothing needs you.").assertDoesNotExist()
        assertTrue(phone.onNodeWithText("Waiting for you").getUnclippedBoundsInRoot().top < phone.onNodeWithText("News").getUnclippedBoundsInRoot().top)
        // Nobody of this reading: her name is told, and nothing opens.
        assertFalse(phone.onNode(hasTestTag("agent") and hasText("gone")).fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
        phone.onNode(hasTestTag("agent") and hasText("work %1")).performClick()
        title("work %1")
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithTag("inbox").assertExists()
        phone.onNodeWithText("Hive").performClick()
        phone.onNodeWithTag("inbox").assertDoesNotExist()
        waitsFor("test-host")
        assertEquals(2, turns)
    }

    /** All three are done and unseen, two of them at a known time. */
    private fun done(at: Map<String, Long?> = mapOf("%0" to 100L, "%1" to 200L, "%2" to null)): HiveReading {
        val sessions = live.sessions.map { s -> s.copy(panes = s.panes.map { it.copy(agent = "claude", state = Pane.State.DONE, needsAttention = true, reach = it.reach!!.copy(agent = it.reach!!.agent ?: AgentId("p2", "7.1"), question = null, asks = false, turn = null, doneMs = at[it.id])) }) }
        return HiveReading(seen = reading.seen).read(sessions, 1797801052282, inbox = Inbox(at.keys.map { item(it, "done") }, emptyList(), true, 60_200))
    }
    private fun row(id: String) = phone.onNode(hasTestTag("agent") and hasText(id, substring = true))
    private fun rows() = phone.onAllNodesWithTag("agent").fetchSemanticsNodes().size

    /** By a swipe, or by the action that TalkBack and a switch offer for the same row. The next row in its place stands still. */
    @Test fun whoWasSeenLeavesTheNews() {
        call = null
        show(done())
        phone.onNodeWithText("Inbox").performClick()
        assertEquals(3, rows())
        row("%0").assert(hasText("1 min"))
        phone.onNodeWithTag("number", useUnmergedTree = true).assertDoesNotExist()
        row("%0").performTouchInput { swipeRight() }
        phone.waitForIdle()
        assertEquals("only to one side", emptyList<List<String>>(), marks)
        row("%0").performTouchInput { swipeLeft() }
        phone.waitForIdle()
        assertEquals(listOf(listOf("%0")) to 2, marks to rows())
        row("%1").assertIsDisplayed()
        val actions = row("%1").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Seen"), actions.map { it.label })
        phone.runOnIdle { actions.single().action() }
        phone.waitForIdle()
        assertEquals(listOf(listOf("%0"), listOf("%1")) to 1, marks to rows())
        assertFalse("nobody knows when this one was done", row("%2").fetchSemanticsNode().config.contains(SemanticsActions.CustomActions))
        row("%2").performTouchInput { swipeLeft() }
        phone.waitForIdle()
        assertEquals("a swipe is no tap: her page stays closed", 1, rows())
        phone.onNodeWithTag("inbox").assertExists()
        phone.onNodeWithText("All seen").assertDoesNotExist()
        phone.runOnIdle { reading = done(mapOf("%0" to 300L, "%1" to 200L, "%2" to null)) }
        phone.waitForIdle()
        assertEquals("she has ended anew", 2, rows())
        row("%0").assertIsDisplayed()
    }

    /** The button takes those that it stands over: who waits stays, and so does the number. */
    /** The words of the page itself: whoever pulls asks again. */
    @Test fun aReportWithAHoleSaysSo() {
        call = null
        val all = done()
        show(all.copy(inbox = all.inbox!!.copy(isComplete = false)))
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("Some items may be missing. Pull to refresh.").assertIsDisplayed()
    }

    private fun one(words: String, why: Kept.Why?, agent: AgentId? = null, name: String? = null, computer: String? = null, files: List<TalkMemory.KeptFile> = emptyList()) =
        OneBack(CameBack.One(TalkMemory.Outgoing(words, files = files), why, agent, name), computer, CameBack(ComputerWays { call -> asked += call; answer(call) }, TalkMemory(File(place.root, "talk"))))

    /** Nobody can open the talk of somebody who has ended, so the words are read here. */
    @Test fun whatCameBackStandsInTheInbox() {
        call = null
        val given = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val all = listOf(one("Good morning", Kept.Why.ENDED, AgentId("9.9.9", "9.9"), "garden", files = listOf(TalkMemory.KeptFile(UUID.randomUUID(), "plan.pdf", FileKind.PDF))), one("And the door", Kept.Why.UNCERTAIN, computer = "studio"))
        fun shows(those: List<OneBack>) { back = AllBack(those, { given += it }) { one -> removed += one.one.message.text; shows(those - one) } }
        shows(all)
        show(live.copy(inbox = Inbox(emptyList(), emptyList(), true)))
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("Came back").assertIsDisplayed()
        phone.onNodeWithText("Waiting for you").assertDoesNotExist()
        phone.onNodeWithText("Nothing needs you.").assertDoesNotExist()
        phone.onNode(hasContentDescription("Waiting for you: 2"), useUnmergedTree = true).assertExists()
        for (words in listOf("A message of yours came back", "To garden", "Nothing was sent. This agent has ended.", "It is not certain whether your message arrived", "studio")) phone.onNodeWithText(words, useUnmergedTree = true).assertIsDisplayed()
        phone.onNodeWithText("Good morning", substring = true).performClick()
        phone.onNodeWithTag("came-back-page").assertIsDisplayed()
        phone.onNodeWithText("Its files do not go along. Add them again.").assertIsDisplayed()
        phone.onNodeWithText("Give it to another agent").performClick()
        assertEquals("the words alone, and nothing was sent", listOf("Good morning") to 0, given to written.size)
        phone.onNodeWithText("Remove").performClick()
        phone.onNodeWithText("Remove this message?").assertIsDisplayed()
        phone.onNodeWithText("Cancel").performClick()
        assertEquals("nothing goes by one tap", emptyList<String>(), removed)
        phone.onNodeWithText("Remove").performClick()
        phone.onNodeWithText("Remove this message?").assertIsDisplayed()
        phone.activityRule.scenario.goesAndComesBack()
        phone.onNodeWithText("Remove this message?").assertDoesNotExist()
        phone.onNodeWithText("Remove").performClick()
        // The question has to stand on the glass before its moment can pass.
        phone.waitForIdle()
        phone.mainClock.advanceTimeBy(5_000)
        phone.onAllNodesWithText("Remove")[1].performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("came-back-page").assertDoesNotExist()
        assertEquals("the list is there again", listOf("Good morning") to 1, removed to phone.onAllNodesWithTag("came-back").fetchSemanticsNodes().size)
    }

    /** Whoever asks stands first, then what of mine did not arrive, then what is good to know. */
    @Test fun eachPartOfTheInboxHasItsHead() {
        back = AllBack(listOf(one("Good morning", Kept.Why.ENDED)), {}) {}
        show(live.copy(inbox = Inbox(listOf(item("%1", "blocked"), item("%0", "done")), emptyList(), true)))
        phone.onNodeWithText("Inbox").performClick()
        val heads = listOf("Waiting for you", "Came back", "News").map { phone.onNodeWithText(it).getUnclippedBoundsInRoot().top }
        assertEquals(heads.sorted(), heads)
        assertTrue(heads[1] < phone.onNodeWithTag("came-back").getUnclippedBoundsInRoot().top)
    }

    /** It was on its way, and nothing brings it there any more. The tap leads to her talk, where the way back is. */
    @Test fun whatFailedOnItsWayIsNotCalledOnItsWay() {
        call = null
        val failed = one("Good morning", Kept.Why.UNCERTAIN, first, "work")
        back = AllBack(listOf(OneBack(failed.one.copy(going = TalkRoom.Fate.Failed(TalkRoom.Failure.CLOCK)), null, failed.of)), {}) {}
        show()
        phone.onNodeWithText("Inbox").performClick()
        for (words in listOf("A message of yours came back", "To work", "Nothing was sent. The clocks of the phone and the computer are too far apart.")) phone.onNodeWithText(words, useUnmergedTree = true).assertIsDisplayed()
        phone.onNodeWithText("On its way", useUnmergedTree = true).assertDoesNotExist()
        phone.onNodeWithTag("came-back").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("title").fetchSemanticsNodes().size == 1 }
        phone.onNodeWithTag("came-back-page").assertDoesNotExist()
    }

    /** Nobody brings it there any more, and nobody knows whether she has it. */
    @Test fun whatIsNotCertainAnyMoreIsNotCalledOnItsWay() {
        call = null
        val doubt = one("Good morning", Kept.Why.UNCERTAIN, first, "work")
        back = AllBack(listOf(OneBack(doubt.one.copy(going = TalkRoom.Fate.Uncertain), null, doubt.of)), {}) {}
        show()
        phone.onNodeWithText("Inbox").performClick()
        for (words in listOf("It is not certain whether your message arrived", "To work", "It may have arrived. Look at the terminal before you send it again.")) phone.onNodeWithText(words, useUnmergedTree = true).assertIsDisplayed()
        phone.onNodeWithText("On its way", useUnmergedTree = true).assertDoesNotExist()
    }

    /** The computer has answered and has no room for one more. That the line is gone would not be true any more. */
    @Test fun whatWaitsBehindTheLineSaysForWhat() {
        call = null
        val waits = one("Good morning", Kept.Why.UNCERTAIN, first, "work")
        fun shows(isReached: Boolean) { back = AllBack(listOf(OneBack(waits.one.copy(going = TalkRoom.Fate.Waiting(Refusal.Why.WORKING), isReached = isReached), null, waits.of)), {}) {} }
        shows(isReached = true)
        show()
        phone.onNodeWithText("Inbox").performClick()
        for (words in listOf("On its way", "To work", "Goes when she is ready")) phone.onNodeWithText(words, useUnmergedTree = true).assertIsDisplayed()
        phone.runOnIdle { shows(isReached = false) }
        phone.onNodeWithText("No connection. Keep the app open", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    /** It waits on the phone, and the phone gives it only while the app is open. In the row and on the page, and once in each. */
    @Test fun whatWaitsForHerSaysThatTheAppHasToStayOpen() {
        call = null
        val mine = one("Good morning", Kept.Why.UNCERTAIN)
        fun shows(going: TalkRoom.Fate?, isReached: Boolean = false) { back = AllBack(listOf(OneBack(mine.one.copy(going = going, isReached = isReached), null, mine.of)), {}) {} }
        /** The sentence alone, and all that hold its words. */
        fun said() = phone.onAllNodesWithText("Keep the app open.", useUnmergedTree = true).fetchSemanticsNodes().size to phone.onAllNodesWithText("Keep the app open", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
        fun inEachState() = listOf<() -> Unit>(
            { shows(TalkRoom.Fate.Waiting(Refusal.Why.WORKING), isReached = true) }, { shows(TalkRoom.Fate.Waiting(Refusal.Why.WORKING)) },
            { shows(TalkRoom.Fate.Failed(TalkRoom.Failure.CLOCK)) }, { shows(TalkRoom.Fate.Uncertain) }, { shows(null) },
        ).map { state -> phone.runOnIdle(state); phone.waitForIdle(); said() }
        val once = listOf(1 to 1, 0 to 1, 0 to 0, 0 to 0, 0 to 0)
        shows(null)
        show()
        phone.onNodeWithText("Inbox").performClick()
        assertEquals("the row", once, inEachState())
        phone.onNodeWithTag("came-back").performClick()
        phone.onNodeWithTag("came-back-page").assertIsDisplayed()
        assertEquals("the page", once, inEachState())
    }

    /** Nobody knows whose it is, and nobody knows who runs in the third pane. That makes them no pair. */
    @Test fun aMessageOfNobodyLeadsToNoTerminal() {
        call = null
        assertEquals("a pane without a certain program", listOf("%2"), live.sessions.single().panes.filter { it.reach != null && it.reach.agent == null }.map { it.id })
        back = AllBack(listOf(one("Good morning", Kept.Why.ENDED)), {}) {}
        show(terminals = terminals)
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("came-back").performClick()
        phone.onNodeWithTag("came-back-page").assertIsDisplayed()
        phone.onNodeWithText("Good morning").assertIsDisplayed()
        assertEquals(0, phone.onAllNodesWithTag("title").fetchSemanticsNodes().size)
    }

    /** It goes when her talk opens. Whoever has ended gets it no more, and nobody was sent anything. */
    @Test fun oneThatHasNotLeftSaysSo() {
        call = null
        val waits = one("Good morning", null, name = "garden")
        back = AllBack(listOf(waits), {}) {}
        show()
        phone.onNodeWithText("Inbox").performClick()
        for (words in listOf("Not sent yet", "To garden", "It waits on this phone. Open the talk with this agent to send it.")) phone.onNodeWithText(words, useUnmergedTree = true).assertIsDisplayed()
        phone.onNodeWithTag("came-back").performClick()
        phone.onNodeWithText("Give it to another agent").assertIsEnabled()
        back = AllBack(listOf(OneBack(waits.one.copy(hasEnded = true), null, waits.of)), {}) {}
        phone.waitForIdle()
        phone.onNodeWithText("She has ended, so it did not reach her.").assertIsDisplayed()
        val stands = TalkRoom.Fate.Waiting(Refusal.Why.WORKING)
        back = AllBack(listOf(OneBack(waits.one.copy(going = stands, isReached = true, isHeld = true, goesWhenOpened = true), null, waits.of)), {}) {}
        phone.waitForIdle()
        for (words in listOf("Not sent yet", "It has not reached your computer yet. Open her talk and stay there until it has gone.")) phone.onNodeWithText(words).assertIsDisplayed()
        back = AllBack(listOf(OneBack(waits.one.copy(going = TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED), hasEnded = true), null, waits.of)), {}) {}
        phone.waitForIdle()
        for (words in listOf("A message of yours came back", "She has ended, so it did not reach her.")) phone.onNodeWithText(words).assertIsDisplayed()
        // Tried once: nobody says that it did not get there.
        val tried = waits.one.copy(why = Kept.Why.UNCERTAIN, isHeld = true, hasEnded = true)
        back = AllBack(listOf(OneBack(tried.copy(going = stands), null, waits.of)), {}) {}
        phone.waitForIdle()
        phone.onNodeWithText("It is not certain whether your message arrived").assertIsDisplayed()
        back = AllBack(listOf(OneBack(tried.copy(going = TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED)), null, waits.of)), {}) {}
        phone.waitForIdle()
        phone.onNodeWithText("Nothing was sent. This agent has ended.").assertIsDisplayed()
        back = AllBack(listOf(OneBack(waits.one.copy(going = TalkRoom.Fate.Failed(TalkRoom.Failure.GIVEN_ON)), null, waits.of)), {}) {}
        phone.waitForIdle()
        phone.onNodeWithText("Not sent to her, because you wanted to give it to another agent.").assertIsDisplayed()
        phone.onNodeWithText("Open the talk", substring = true).assertDoesNotExist()
    }

    /** She may have read it. A thumb that has just opened the page has not seen that yet, and a finger that finds the button hears it there. */
    @Test fun aDoubtIsReadBeforeItIsGivenOn() {
        call = null
        back = AllBack(listOf(one("Good morning", Kept.Why.UNCERTAIN)), {}) {}
        show()
        phone.onNodeWithText("Inbox").performClick()
        phone.waitForIdle()
        phone.mainClock.autoAdvance = false
        phone.onNodeWithTag("came-back").performClick()
        phone.mainClock.advanceTimeBy(100)
        val give = phone.onNodeWithText("Give it to another agent")
        give.assertIsNotEnabled()
        assertEquals("It may have arrived. Look at the terminal before you send it again.", give.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        phone.mainClock.advanceTimeBy(700)
        give.assertIsEnabled()
    }

    /** She has it in her talk, with the way back into the field. */
    @Test fun whoeverStillLivesHasItInHerTalk() {
        call = null
        back = AllBack(listOf(one("Good morning", Kept.Why.LATE, first)), {}) {}
        show()
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("came-back").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("title").fetchSemanticsNodes().size == 1 }
        phone.onNodeWithTag("came-back-page").assertDoesNotExist()
    }

    /** Her page begins at the terminal, and there is nothing of the message. */
    @Test fun aTapLeadsToTheMessageInHerTalk() {
        call = null
        val message = TalkMemory.Outgoing("And the garden", tried = true, keep = Keep("[x]", 0), sentMs = 1)
        TalkMemory(File(place.root, "talk")).save(TalkMemory.Note(kept = listOf(TalkMemory.AtTheComputer(message, 2, back = Kept.Why.LATE))), TalkMemory.keyOf(first))
        back = AllBack(listOf(OneBack(CameBack.One(message, Kept.Why.LATE, first, "work"), null, one("", Kept.Why.LATE).of)), {}) {}
        show(terminals = terminals)
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("came-back").performClick()
        until { phone.onAllNodesWithText("110 test geçti, hata yok.").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithTag("terminal").assertDoesNotExist()
        phone.onNodeWithTag("outgoing").assertIsDisplayed()
        phone.onNodeWithText("And the garden", useUnmergedTree = true).assertIsDisplayed()
    }

    /** She has no terminal any more. */
    @Test fun aDoubtAboutOneWhoHasEndedSaysWhatMayHappen() {
        call = null
        val doubt = one("Good morning", Kept.Why.UNCERTAIN, AgentId("9.9.9", "9.9"), "garden")
        back = AllBack(listOf(OneBack(doubt.one.copy(hasEnded = true), null, doubt.of)), {}) {}
        show()
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("came-back").performClick()
        val words = "The agent has ended, and it is not certain whether she read this. If you send it to another agent, the work may be done twice."
        phone.onNodeWithText(words).assertIsDisplayed()
        phone.onNodeWithText("Look at the terminal", substring = true).assertDoesNotExist()
        assertEquals(words, phone.onNodeWithText("Give it to another agent").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    /** The number at the bottom counts it, so it stands there although no computer has answered yet. */
    @Test fun whatCameBackNeedsNoReading() {
        call = null
        back = AllBack(listOf(one("Good morning", Kept.Why.ENDED)), {}) {}
        show(HiveReading())
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("came-back").assertIsDisplayed()
    }

    /** It left while it was read. When it comes back for another reason, no page jumps up under a finger. */
    @Test fun aPageThatWentDoesNotOpenByItself() {
        call = null
        val doubt = one("Good morning", Kept.Why.UNCERTAIN)
        val all = AllBack(listOf(doubt), {}) {}
        back = all
        show()
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("came-back").performClick()
        phone.onNodeWithTag("came-back-page").assertIsDisplayed()
        back = AllBack(emptyList(), {}) {}
        phone.waitForIdle()
        back = AllBack(listOf(OneBack(doubt.one.copy(why = Kept.Why.LATE), null, doubt.of)), {}) {}
        phone.waitForIdle()
        phone.onNodeWithTag("came-back-page").assertDoesNotExist()
        phone.onNodeWithTag("came-back").assertIsDisplayed()
    }

    /** That computer is not open, so nobody there has a page here. */
    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersWhatCameBackIsWhole() {
        call = null
        back = AllBack(listOf(one("Günaydın", Kept.Why.LATE, first, "bahçe", "stüdyo")), {}) {}
        show()
        phone.onNodeWithText("Gelen").performClick()
        phone.onNodeWithTag("came-back").performScrollTo().performClick()
        for (words in listOf("Bir mesajınız geri geldi", "Kime: bahçe · stüdyo", "Geri geldi: mesaj iki saat içinde iletilemedi.", "Başka bir ajana ver", "Kopyala", "Kaldır")) { phone.onNodeWithText(words).performScrollTo().assertIsDisplayed(); phone.isWhole(words, lines = 6); phone.breaksNoWord(words) }
        phone.onNodeWithText("Kaldır").performClick()
        for (words in listOf("Bu mesaj kaldırılsın mı?", "Bu telefonda başka kopyası yok.", "İptal")) { phone.isWhole(words, lines = 4); phone.breaksNoWord(words) }
        phone.onNodeWithText("İptal").performClick()
        back = AllBack(listOf(one("Günaydın", Kept.Why.UNCERTAIN)), {}) {}
        phone.waitForIdle()
        phone.onNodeWithTag("came-back").performScrollTo().performClick()
        phone.onNodeWithText("Mesajınız ulaştı mı, belli değil").performScrollTo().assertIsDisplayed()
        phone.isWhole("Mesajınız ulaştı mı, belli değil", lines = 4)
        phone.breaksNoWord("Mesajınız ulaştı mı, belli değil")
        back = AllBack(back!!.all.map { OneBack(it.one.copy(hasEnded = true), null, it.of) }, {}) {}
        phone.waitForIdle()
        val ended = "Ajan kapandı; bu mesajı okuyup okumadığı belli değil. Başka bir ajana gönderirseniz aynı iş iki kez yapılabilir."
        phone.onNodeWithText(ended).performScrollTo().assertIsDisplayed()
        phone.breaksNoWord(ended)
    }

    @Test fun allSeenLeavesWhoWaits() {
        call = null
        val all = done()
        show(all.copy(inbox = all.inbox!!.copy(items = listOf(item("%0", "done"), item("%1", "done", needsReview = true), item("%2", "done")))))
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("All seen").performClick()
        phone.waitForIdle()
        assertEquals(listOf(listOf("%0")) to 2, marks to rows())
        phone.onNode(hasContentDescription("Waiting for you: 1"), useUnmergedTree = true).assertExists()
        phone.onNodeWithText("All seen").assertDoesNotExist()
    }

    /** Whoever had her page before them has seen her end, and the dot in the hive goes with it. */
    @Test fun whosePageWasReadIsNoNews() {
        call = null
        show(done())
        assertEquals(3, phone.onAllNodesWithContentDescription("Not seen yet", useUnmergedTree = true).fetchSemanticsNodes().size)
        phone.onNodeWithText("Inbox").performClick()
        row("%0").performClick()
        title("work %0")
        assertEquals("her page stands there still", emptyList<List<String>>(), marks)
        phone.onNodeWithContentDescription("Back").performClick()
        phone.waitForIdle()
        assertEquals(listOf(listOf("%0")) to 2, marks to rows())
        phone.onNodeWithText("Hive").performClick()
        phone.waitForIdle()
        assertEquals(2, phone.onAllNodesWithContentDescription("Not seen yet", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** On a wide glass another row can be tapped while the search lies over her page: the end that came under it is news. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h720dp-land") fun anEndUnderAnotherPageWasNotSeen() {
        call = null
        show(done())
        phone.onNodeWithText("Inbox").performClick()
        row("%0").performClick()
        title("work %0")
        phone.onNodeWithContentDescription("Search").performClick()
        phone.waitForIdle()
        phone.runOnIdle { reading = done(mapOf("%0" to 300L, "%1" to 200L, "%2" to null)) }
        phone.waitForIdle()
        row("%1").performClick()
        title("work %1")
        assertEquals("she herself was seen, and not this end", listOf(listOf("%0")), marks)
        // The third one stands below the edge of this low glass, where the list draws nobody.
        assertEquals(listOf("%0", "%1", "%2"), reading.news.map { it.id })
        row("%0").assertExists()
    }

    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersAllSeenIsWhole() {
        call = null
        show(done())
        phone.onNodeWithText("Gelen").performClick()
        phone.onNodeWithTag("inbox").performScrollToNode(hasText("Hepsini gördüm"))
        phone.isWhole("Hepsini gördüm", 1)
        phone.isWhole("Haberler", 1)
    }

    private fun toWhatHappened() {
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("What happened").performClick()
        phone.waitUntil(20_000) { visit.phase != HappenedRoom.Phase.STARTING }
    }
    private fun did(name: String) = phone.onNode(hasTestTag("did") and hasText(name))

    /** Below who waits and above the rest. Whoever is there still opens her page, and the way back leads here and then to the Inbox. */
    @Test fun whatHappenedStandsInTheInboxAndLeadsToHer() {
        show(live.copy(inbox = Inbox(listOf(item("%0", "done"), item("%1", "blocked")), emptyList(), true)))
        phone.onNodeWithText("Inbox").performClick()
        fun top(text: String) = phone.onNodeWithText(text).getUnclippedBoundsInRoot().top
        assertTrue(top("Waiting for you") < top("What happened") && top("What happened") < top("News"))
        assertTrue("nobody asks before the page is open", asked.none { it.path == "/v2/happened" })
        phone.onNodeWithText("What happened").performClick()
        phone.waitUntil(20_000) { visit.phase == HappenedRoom.Phase.LIVE }
        phone.onNodeWithTag("inbox").assertDoesNotExist()
        phone.onNodeWithText("From: ", substring = true).assertExists()
        did("work %0").assert(hasText("Her turn ended 3 times. Last: ", substring = true)).assert(hasText("She asked once: ", substring = true))
        // Another program by now, or none: the name of then, and nothing opens.
        did("claude %2").assert(hasText("Her turn ended once: ", substring = true)).assert(hasText("Began: ", substring = true)).assert(hasText("Closed: ", substring = true))
        assertFalse(did("claude %2").fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
        assertTrue("the latest stands first", did("work %0").getUnclippedBoundsInRoot().top < did("claude %2").getUnclippedBoundsInRoot().top)
        for (text in listOf("The end of a turn does not say that the work is good or complete.", "Only Claude Code tells this so far.")) phone.onNodeWithText(text).assertExists()
        for (tag in listOf("hole", "said", "old")) phone.onNodeWithTag(tag).assertDoesNotExist()
        phone.onNodeWithText("Older ones are left out.").assertDoesNotExist()
        assertEquals("the page stands there still", 0, looks)
        did("work %0").performClick()
        title("work %0")
        assertEquals("whoever goes on to her page has seen this one", 1, looks)
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithTag("happened").assertExists()
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithTag("happened").assertDoesNotExist()
        phone.onNodeWithTag("inbox").assertExists()
        assertEquals(2, looks)
    }

    /** The app goes to the back while the page stands there: at the first step, as a door closes behind it a moment later. */
    @Test fun whoeverLeavesTheAppHasSeenWhatStoodThere() {
        show()
        toWhatHappened()
        fun calls() = asked.count { it.path == "/v2/happened" }
        val before = calls()
        passesUnseen()
        assertTrue("in front it asks by these clocks, or the silence below shows nothing", calls() >= before + 3)
        phone.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertEquals(1, looks)
        passesUnseen()
        val calls = calls()
        passesUnseen()
        assertEquals("nobody asks for a page that is not in front", calls, calls())
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        phone.waitUntil(20_000) { calls() > calls }
    }

    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun onAWideGlassWhatHappenedStandsBesideHerPage() {
        show()
        toWhatHappened()
        did("work %0").performClick()
        title("work %0")
        phone.onNode(hasTestTag("did") and isSelected()).assert(hasText("work %0"))
        assertTrue(phone.onNodeWithTag("happened").getUnclippedBoundsInRoot().right <= 390.dp)
        assertEquals("it stands there still", 0, looks)
    }

    /** The way to the owner's lists stands below what happened. It leads there, and back to the Inbox. */
    @Test fun theBoardStandsInTheInboxWhenThereIsOne() {
        board = lists
        show(live.copy(inbox = Inbox(listOf(item("%0", "done"), item("%1", "blocked")), emptyList(), true)))
        assertTrue("nobody asks before the Inbox is open", asked.none { it.path == "/v2/board" || it.path == "/v2/feed" })
        phone.onNodeWithText("Inbox").performClick()
        waitsFor("The agents' board")
        fun top(text: String) = phone.onNodeWithText(text).getUnclippedBoundsInRoot().top
        assertTrue(top("What happened") < top("The agents' board") && top("The agents' board") < top("News"))
        phone.onNodeWithText("The agents' board").performClick()
        phone.onNodeWithTag("board").assertExists()
        phone.onNodeWithTag("inbox").assertDoesNotExist()
        phone.onNodeWithText("Water the tomatoes before noon").assertExists()
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithTag("board").assertDoesNotExist()
        phone.onNodeWithTag("inbox").assertExists()
        assertTrue("reading only", written.isEmpty())
    }

    @Test fun theBoardComesAlsoWhenTheFirstQuestionsWereLost() {
        board = lists
        var isBroken = true
        answer = { if (isBroken && (it.path == "/v2/board" || it.path == "/v2/feed")) reply("kovan-failed") else reply(it.path.removePrefix("/v2/")) }
        show()
        phone.onNodeWithText("Inbox").performClick()
        phone.waitUntil(20_000) { asked.count { it.path == "/v2/feed" } >= 2 }
        phone.onNodeWithText("The agents' board").assertDoesNotExist()
        phone.runOnIdle { isBroken = false }
        waitsFor("The agents' board")
    }

    /** A touch from outside closes the page, and the next visit begins at its head as after the way back. */
    @Test fun aTouchFromOutsideEndsTheVisitOfTheBoard() {
        board = lists
        show()
        fun toTheBoard() { phone.onNodeWithText("Inbox").performClick(); waitsFor("The agents' board"); phone.onNodeWithText("The agents' board").performClick(); phone.onNodeWithText("Tasks").assertIsSelected() }
        toTheBoard()
        phone.onNodeWithText("Messages").performClick()
        phone.onNodeWithText("Messages").assertIsSelected()
        phone.runOnIdle { led = Led("a") }
        phone.waitUntil(20_000) { led == null }
        phone.onNodeWithTag("board").assertDoesNotExist()
        phone.onNodeWithTag("inbox").assertDoesNotExist()
        toTheBoard()
    }

    /** Whoever is named at the computer while the Inbox stands open need not open it again. */
    @Test fun aPullInTheInboxAsksForTheBoardAnew() {
        board = lists
        var isNamed = false
        fun questions() = asked.count { it.path == "/v2/board" }
        answer = { if (!isNamed && (it.path == "/v2/board" || it.path == "/v2/feed")) reply("not-found") else reply(it.path.removePrefix("/v2/")) }
        show(refresh = { pulls += 1 })
        phone.onNodeWithText("work %0").performTouchInput { swipeDown(startY = 0f, endY = 900f) }
        passes()
        assertEquals("a pull beside the Inbox asks for no board", 1 to 0, pulls to questions())
        phone.onNodeWithText("Inbox").performClick()
        phone.waitUntil(20_000) { lists.boardPhase == BoardRoom.Phase.NONE && lists.feedPhase == BoardRoom.Phase.NONE }
        passes()
        assertEquals("the computer has said no, and nobody asks again by himself", 1, questions())
        isNamed = true
        phone.onNodeWithText("What happened").performTouchInput { swipeDown(startY = 0f, endY = 900f) }
        waitsFor("The agents' board")
        assertEquals("the agents are read as well", 2, pulls)
    }

    /** Whoever is not named hears what an older computer says, and sees nothing of it. */
    @Test fun withoutAListTheInboxSaysNothingOfIt() {
        board = lists
        answer = { if (it.path == "/v2/board" || it.path == "/v2/feed") reply("not-found") else reply(it.path.removePrefix("/v2/")) }
        show()
        phone.onNodeWithText("Inbox").performClick()
        phone.waitUntil(20_000) { lists.boardPhase == BoardRoom.Phase.NONE && lists.feedPhase == BoardRoom.Phase.NONE }
        phone.waitForIdle()
        phone.onNodeWithText("What happened").assertExists()
        phone.onNodeWithText("The agents' board").assertDoesNotExist()
    }

    /** What is not known is said: a time without a look, rows that were left out, and a computer that does not answer. */
    @Test fun aHoleInWhatHappenedIsSaid() {
        answer = { if (it.path == "/v2/happened") Reply.read(200, """{"version":2,"captured_ms":1797801049282,"data":{"agents":[],"complete":false,"cursor":"a-1","more":true,"since_ms":1797714649282}}""".toByteArray()) else reply(it.path.removePrefix("/v2/")) }
        show()
        toWhatHappened()
        for (text in listOf("The computer did not look the whole time. Something may be missing.", "The last 24 hours", "Older ones are left out.")) phone.onNodeWithText(text).assertExists()
        phone.onNodeWithText("Nothing has happened since then.", substring = true).assertExists()
        answer = { Reply.read(503, """{"version":2,"error":"busy"}""".toByteArray()) }
        phone.waitUntil(20_000) { visit.phase == HappenedRoom.Phase.OLD }
        phone.onNodeWithTag("old").assertExists()
        waitsFor("The computer is busy at this moment. The app keeps trying.")
        phone.onNodeWithText("Computer unreachable").assertDoesNotExist()
        phone.runOnIdle { reading = reading.lost() }
        waitsFor("Computer unreachable")
        phone.onNodeWithText("The last 24 hours").assertExists()
    }

    @Test fun anOlderComputerDoesNotTellWhatHappened() {
        answer = { Reply.read(404, """{"version":2,"error":"not_found"}""".toByteArray()) }
        show()
        toWhatHappened()
        phone.onNodeWithText("The kovan-app on the computer is older than this page. Update it there.", substring = true).assertExists()
        phone.onNodeWithText("Nothing has happened since then.", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersWhatHappenedIsWhole() {
        show()
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("inbox").performScrollToNode(hasText("What happened"))
        phone.isWhole("What happened", 2)
        phone.onNodeWithText("What happened").performClick()
        phone.waitUntil(20_000) { visit.phase == HappenedRoom.Phase.LIVE }
        phone.isWhole("What happened", 2)
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("did") and hasText("claude %2"))
        phone.isWhole("claude %2", 2)
        standsUnderHerBee("did", "claude %2", inside = 0f)
        for (part in listOf("Her turn ended once: ", "Closed: ")) phone.isWhole(did("claude %2").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }.single { part in it }, 5)
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersHerNameHasTheWholeWidth() {
        show(look = Look.HIVE)
        phone.onNodeWithTag("hive").performScrollToNode(hasTestTag("agent"))
        standsUnderHerBee("agent", phone.onAllNodes(hasTestTag("agent"))[0].fetchSemanticsNode().config[SemanticsProperties.Text].first().text)
    }

    /**
     * Her name begins where her row begins, and not behind her bee. Among the single nodes the row has no words of its own, so its tag
     * alone finds it. [inside]: how far the words stand from the edge of that node; one that opens nothing begins behind the free edge of the row.
     */
    private fun standsUnderHerBee(row: String, name: String, inside: Float = 16f) {
        val she = phone.onAllNodes(hasTestTag(row) and hasText(name))[0]
        val words = phone.onAllNodes(hasText(name) and hasAnyAncestor(hasTestTag(row)), useUnmergedTree = true)[0]
        assertEquals(inside, (words.getUnclippedBoundsInRoot().left - she.getUnclippedBoundsInRoot().left).value, 1f)
    }

    /** Every word that the iPhone app has for a state, in the person's language. One that nobody knows stands there as it came. */
    @Test @Config(qualifiers = "tr-rTR-w400dp-h2400dp") fun everyStateIsSaidInTheLanguageOfThePerson() {
        val words = mapOf("working" to "çalışıyor", "running" to "çalışıyor", "needs you" to "sizi bekliyor", "blocked" to "sizi bekliyor", "standby" to "beklemede", "idle" to "beklemede", "background" to "arka planda", "done" to "bitti", "down" to "kapalı", "unknown" to "belirsiz",
            "waiting" to "askıda", "offline" to "çevrimdışı", "pending" to "kabul bekliyor", "assigning" to "veriliyor", "accepted" to "kabul edildi", "verified" to "doğrulandı", "result" to "sonuç geldi", "ok" to "tamam", "partial" to "kısmi", "failed" to "başarısız",
            "expired" to "süresi doldu", "orphaned" to "sahipsiz", "needs_input" to "yanıt bekliyor", "unsent input" to "gönderilmemiş metin", "turn failed" to "hatada durdu", "a word of tomorrow" to "a word of tomorrow")
        val names = words.keys.withIndex().associate { (i, state) -> state to "her-$i-" }
        call = null
        show(live.copy(inbox = Inbox(names.map { (state, name) -> item(name, state, name = name) }, emptyList(), true)))
        phone.onNodeWithText("Gelen").performClick()
        for ((state, name) in names) {
            phone.onNodeWithTag("inbox").performScrollToNode(hasText(name))
            phone.onNode(hasTestTag("agent") and hasText(name)).assert(hasText(words.getValue(state)))
        }
    }

    /** "Nothing needs you" is a promise: only a whole report can give it. */
    @Test fun anInboxWithAHoleGivesNoAllClear() {
        show(live.copy(inbox = Inbox(emptyList(), emptyList(), true)))
        phone.onNodeWithTag("number", useUnmergedTree = true).assertDoesNotExist()
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("Nothing needs you.", substring = true).assertExists()
        for (hole in listOf(null, Inbox(emptyList(), listOf("Pending handoffs unavailable."), false))) {
            phone.runOnIdle { reading = live.copy(inbox = hole) }
            phone.onNodeWithText("Some items may be missing. Pull to refresh.").assertExists()
            phone.onNodeWithText("Nothing needs you.", substring = true).assertDoesNotExist()
        }
        phone.onNodeWithText("Pending handoffs unavailable.").assertExists()
        phone.runOnIdle { reading = reading.lost() }
        phone.onNodeWithTag("old").assertExists()
    }

    /** The page that a paired computer opens has the microphone of the phone itself, when the phone understands the language. */
    @Test fun aMessageCanBeSpokenOnHerPage() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        shadowOf(phone.activity.application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        show()
        phone.onNode(hasTestTag("agent") and hasText("work %0")).performClick()
        until { ShadowSpeechRecognizer.getLatestSpeechRecognizer() != null }
        phone.onNodeWithTag("ear").assertDoesNotExist()
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        until { phone.onAllNodesWithTag("ear").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithTag("ear").performClick()
        until { !shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).isDestroyed }
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        until { phone.onAllNodesWithTag("listening").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("the hive is quiet", listOf(true), reads)
        val listening = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        phone.onNodeWithContentDescription("Back").performClick()
        until { listening.isDestroyed }
        assertEquals(listOf(true, false), reads)
        assertEquals("nothing goes by itself", emptyList<Call>(), written)
    }

    /** A plain shell: nobody is there to write to. */
    /** One pull asks once, and a tap is none. */
    @Test fun aPullAsksForTheHiveOfNow() {
        val done = CompletableDeferred<Unit>()
        show(refresh = { pulls += 1; done.await() })
        phone.onNodeWithText("work %0").performTouchInput { swipeDown(startY = 0f, endY = 900f) }
        passes()
        assertEquals(1, pulls)
        phone.onNodeWithTag("title").assertDoesNotExist()
        done.complete(Unit)
        passes()
        phone.onNodeWithText("work %0").performTouchInput { swipeDown(startY = 0f, endY = 900f) }
        passes()
        assertEquals("the next pull asks again", 2, pulls)
    }

    // A new agent, and the end of one.

    private val beginning = Beginning(ComputerWays { call -> asked += call; if (call.method == "POST") held?.await(); answer(call) }, pauseMs = 1)
    private val beganIn = mutableListOf<String>()
    private var checks = 0
    private val check = ConnectionCheck(scope) { checks += 1; null }
    private val couldNotSign = "The phone could not use its key, so nothing was sent. Lock the phone, unlock it with your PIN, pattern or password, and try again."
    private fun closing(result: Reply = reply("agent-close")): (Call) -> Reply { val before = answer; return { if (it.path == "/v2/agents/close") result else before(it) } }
    /** Her card is open, and long enough for a finger to count. */
    private fun opensTheEnd() {
        phone.onNodeWithTag("more").performClick()
        phone.onNodeWithText("Close this agent").performClick()
        passes()
    }

    @Test fun aPullReadsTheFoldersAgainAndADoubtStays() {
        val before = answer
        answer = { if (it.method == "POST") throw IOException("the line broke") else before(it) }
        show()
        phone.onNodeWithContentDescription("New agent").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("project").fetchSemanticsNodes().isNotEmpty() }
        fun looks() = asked.count { it.path == "/v2/projects" }
        fun pull() { phone.onNodeWithText("In which project?").performTouchInput { swipeDown(startY = 0f, endY = 900f) }; passes() }
        assertEquals(1, looks())
        phone.onAllNodesWithTag("project")[1].performClick()
        pull()
        assertEquals(2, looks())
        assertEquals("the choice stays", listOf(1), phone.onAllNodesWithTag("project").fetchSemanticsNodes().withIndex().filter { it.value.config[SemanticsProperties.Selected] }.map { it.index })
        phone.onAllNodesWithTag("project")[0].performClick()
        phone.onNodeWithText("Start").performClick()
        waitsFor("It is not certain that she started. Look at the hive before you try again.")
        val sofar = looks()
        pull()
        assertEquals(sofar + 1, looks())
        waitsFor("It is not certain that she started. Look at the hive before you try again.")
    }

    @Test fun oneTapStartsHerAndHerPageOpens() {
        val new = AgentId("4242.1797800000.7.7.9.4301", "4301.1797801050000000")
        answer = { reply(if (it.path == "/v2/agents/new") "agent-new" else it.path.removePrefix("/v2/")) }
        show()
        phone.onNodeWithContentDescription("New agent").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("project").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("looking starts nobody", emptyList<Call>(), written)
        assertEquals(-1, felt())
        speaker.heard()
        phone.onNodeWithText("Start").performClick()
        waitsFor("A new agent is starting.")
        phone.waitForIdle()
        assertEquals("the hand feels that she has begun", HapticFeedbackConstants.CONFIRM to listOf("wings-tap"), felt() to speaker.heard())
        val project = Project.all(reply("projects")).first().id
        val body = JSONObject(String(written.single().body))
        assertEquals(listOf("/v2/agents/new", project), listOf(written.single().path, body["project"]))
        assertEquals("the next one begins there", listOf(project), beganIn)
        // The next reading has her, beside those who were there.
        phone.runOnIdle { reading = HiveReading().read(live.sessions.map { s -> s.copy(panes = s.panes + Pane("%9", "kovan-garden", "claude", Pane.State.IDLE, null, false, Reach(new, true, null, false, null, emptyList()))) }, 1797801052282) }
        title("kovan-garden")
        phone.onNodeWithTag("beginning").assertDoesNotExist()
        phone.onNodeWithContentDescription("Back").performClick()
        waitsFor("test-host")
        phone.onNodeWithTag("beginning").assertDoesNotExist()
    }

    /** An alert, a key or the icon leads away while a start is on its way. Whoever opens the page an hour later begins somebody new. */
    @Test fun whoeverIsLedAwayIsNotCalledBackToTheStart() {
        answer = { reply(if (it.path == "/v2/agents/new") "agent-new" else it.path.removePrefix("/v2/")) }
        opensTheBeginning()
        waitsFor("Start")
        held = CompletableDeferred()
        phone.onNodeWithText("Start").performClick()
        until { written.isNotEmpty() }
        phone.runOnIdle { led = Led("a") }
        until { led == null }
        phone.onNodeWithTag("beginning").assertDoesNotExist()
        held!!.complete(Unit)
        until { beginning.phase != Beginning.Phase.Sending }
        phone.onNodeWithContentDescription("New agent").performClick()
        waitsFor("Start")
        phone.onNodeWithText("A new agent is starting.").assertDoesNotExist()
        assertEquals("one start", 1, written.size)
    }

    private fun opensTheBeginning() {
        show()
        phone.onNodeWithContentDescription("New agent").performClick()
    }

    @Test fun whoCannotPullReadsTheFoldersAnewWithAButton() {
        opensTheBeginning()
        waitsFor("Start")
        asked.clear()
        phone.onNodeWithContentDescription("Look again").performClick()
        phone.waitUntil(20_000) { phone.waitForIdle(); asked.any { it.path == "/v2/projects" } } // The look begins in the main thread, which goes on only when somebody lets it.
        waitsFor("Start")
        assertEquals("looking starts nobody", emptyList<Call>(), written)
    }

    @Test fun aPhoneThatCannotSignSaysSoAndNothingElse() {
        answer = { if (it.path == "/v2/projects" || it.method == "POST") throw NoSignature(NoSignature.Why.FAILED) else reply(it.path.removePrefix("/v2/")) }
        opensTheBeginning()
        waitsFor(couldNotSign)
        answer = { if (it.method == "POST") throw NoSignature(NoSignature.Why.FAILED) else reply(it.path.removePrefix("/v2/")) }
        phone.onNodeWithText("Look again").performClick()
        waitsFor("Start")
        phone.onNodeWithText(couldNotSign).assertDoesNotExist()
        phone.onNodeWithText("Start").performClick()
        waitsFor(couldNotSign)
        phone.onNodeWithTag("check").assertDoesNotExist()
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithText("work %0").performClick()
        opensTheEnd()
        phone.onNodeWithTag("close").performClick()
        waitsFor(couldNotSign)
    }

    /** The computer answers the start with this file. The way to the page that knows more stands beside its words, and they are still there after it. */
    private fun startsAndChecks(name: String, words: String) {
        answer = { reply(if (it.path == "/v2/agents/new") name else it.path.removePrefix("/v2/")) }
        opensTheBeginning()
        waitsFor("Start")
        phone.onNodeWithTag("check").assertDoesNotExist()
        phone.onNodeWithText("Start").performClick()
        waitsFor(words)
        speaker.heard()
        phone.onNodeWithTag("check").assertHeightIsAtLeast(48.dp).performClick()
        waitsFor("Check again")
        assertEquals(listOf("wings-tap"), speaker.heard())
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        waitsFor(words)
        assertEquals("it looks as often as it is opened", 1, checks)
    }
    private fun choosesFolder(n: Int) { phone.onAllNodesWithTag("project")[n].performClick(); phone.waitForIdle(); phone.onAllNodesWithTag("project")[n].assertIsSelected() }

    @Test fun whereSomethingIsMissingAtTheComputerTheCheckIsBesideIt() {
        val words = "Claude Code was not found on the computer, so no agent was started. Install it there, or start kovan-app from a terminal that knows it."
        startsAndChecks("no-claude", words)
        choosesFolder(1)
        phone.onNodeWithText(words).assertDoesNotExist()
        phone.onNodeWithTag("check").assertDoesNotExist()
        choosesFolder(0)
        phone.onNodeWithTag("check").assertDoesNotExist()
    }

    /** She may have started there, so the word and the way to the check wait for the person behind another folder. */
    @Test fun whereKovanSaidNothingTheCheckStaysThroughAnotherFolder() {
        val words = "KOVAN on the computer did not say whether she started. The connection check shows what is missing there."
        startsAndChecks("kovan-failed", words)
        choosesFolder(1)
        phone.onNodeWithTag("check").assertDoesNotExist()
        choosesFolder(0)
        phone.onNodeWithText(words).assertExists()
        phone.onNodeWithTag("check").assertExists()
    }

    @Test fun whoeverDoesNotComeIsLeftToTheHive() {
        answer = { reply(if (it.path == "/v2/agents/new") "agent-new" else it.path.removePrefix("/v2/")) }
        show()
        phone.onNodeWithContentDescription("New agent").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("project").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithText("Start").performClick()
        waitsFor("A new agent is starting.")
        passes()
        passes()
        phone.onNodeWithTag("beginning").assertDoesNotExist()
        phone.onNodeWithText("test-host").assertIsDisplayed()
        assertEquals(1, written.size)
    }

    @Test fun aSilentComputerStartsNobody() {
        show(live.lost())
        phone.onNodeWithContentDescription("New agent").assertDoesNotExist()
    }

    /** From the reading of the hive to her card and to the computer: she is ended as the person saw her, and then her page goes. */
    @Test fun sheIsClosedFromHerPageAfterOneQuestion() {
        answer = closing()
        show()
        phone.onNodeWithText("work %0").performClick()
        opensTheEnd()
        phone.onNodeWithText("Close work %0?").assertIsDisplayed()
        phone.onNodeWithText("~/work/garden").assertIsDisplayed()
        phone.onNodeWithText("She is at work. It ends in the middle.").assertIsDisplayed()
        phone.onNodeWithText("A program that she runs in the background ends with her.").assertDoesNotExist()
        assertEquals(emptyList<Call>(), written)
        phone.onNodeWithTag("close").performClick()
        waitsFor("Closed. Her talk is still at the computer.")
        phone.waitForIdle()
        assertEquals(HapticFeedbackConstants.CONFIRM, felt())
        val body = JSONObject(String(written.single().body))
        assertEquals(listOf("/v2/agents/close", first.pin, first.process, live.sessions.single().panes.first { it.id == "%0" }.reach!!.moment), listOf(written.single().path, body["pin"], body["process"], body["moment"]))
        next { null }
        phone.onNodeWithText("OK").performClick()
        waitsFor("test-host")
        phone.onNodeWithTag("ending").assertDoesNotExist()
    }

    @Test fun whoeverKeepsHerSendsNothing() {
        show()
        phone.onNodeWithText("work %0").performClick()
        next { it.copy(reach = it.reach!!.copy(runsBehind = true)) }
        opensTheEnd()
        phone.onNodeWithText("A program that she runs in the background ends with her.").assertIsDisplayed()
        phone.onNodeWithText("Keep her").performClick()
        phone.onNodeWithTag("ending").assertDoesNotExist()
        title("work %0")
        assertEquals(emptyList<Call>(), written)
    }

    /** Also when she has begun something else while the person was away. What came of a yes is still there to be read. */
    @Test fun theCardGoesWithThePersonAndTheAnswerDoesNot() {
        answer = closing()
        show()
        phone.onNodeWithText("work %0").performClick()
        opensTheEnd()
        phone.activityRule.scenario.goesAndComesBack()
        phone.waitForIdle()
        phone.onNodeWithTag("ending").assertDoesNotExist()
        opensTheEnd()
        next { it.copy(reach = it.reach!!.copy(moment = "another")) }
        waitsFor("She has begun something else. Look once more.")
        phone.activityRule.scenario.goesAndComesBack()
        phone.waitForIdle()
        phone.onNodeWithTag("ending").assertDoesNotExist()
        assertEquals("nobody has said yes", emptyList<Call>(), written)
        opensTheEnd()
        phone.onNodeWithTag("close").performClick()
        waitsFor("Closed. Her talk is still at the computer.")
        phone.activityRule.scenario.goesAndComesBack()
        phone.waitForIdle()
        phone.onNodeWithText("Closed. Her talk is still at the computer.").assertIsDisplayed()
        assertEquals("another", JSONObject(String(written.single().body))["moment"])
    }

    /** She still runs, and the person has to learn it. */
    @Test fun whyNobodyWasClosedStaysUntilItIsRead() {
        answer = closing(Reply.read(200, """{"version":2,"result":"unknown"}""".toByteArray()))
        show()
        phone.onNodeWithText("work %0").performClick()
        opensTheEnd()
        phone.onNodeWithTag("close").performClick()
        val why = "She was asked to end and still runs. Look at her terminal."
        waitsFor(why)
        phone.activityRule.scenario.goesAndComesBack()
        phone.waitForIdle()
        phone.onNodeWithText(why).assertIsDisplayed()
        phone.onNodeWithText("OK").performClick()
        phone.onNodeWithTag("ending").assertDoesNotExist()
    }

    /** The computer knows of the program by KOVAN's word alone, and her own note says nothing of it. */
    @Test fun aProgramBehindHerIsNamedBeforeSheIsClosed() {
        show()
        phone.onNodeWithText("work %0").performClick()
        next { it.copy(state = Pane.State.IDLE, isBackground = true) }
        opensTheEnd()
        phone.onNodeWithText("She rests now.").assertIsDisplayed()
        phone.onNodeWithText("A program that she runs in the background ends with her.").assertIsDisplayed()
    }

    /** What the person saw counts: another moment takes the button away until they have looked again. */
    @Test fun sheBeginsSomethingElseWhileTheCardIsOpen() {
        answer = closing()
        show()
        phone.onNodeWithText("work %0").performClick()
        opensTheEnd()
        next { it.copy(state = Pane.State.IDLE, reach = it.reach!!.copy(moment = "another")) }
        waitsFor("She has begun something else. Look once more.")
        phone.waitForIdle()
        assertEquals("before the finger comes down", HapticFeedbackConstants.REJECT, felt())
        phone.onNodeWithTag("close").assertDoesNotExist()
        phone.onNodeWithText("Look again").performClick()
        phone.onNodeWithText("She rests now.").assertIsDisplayed()
        passes()
        phone.onNodeWithTag("close").performClick()
        waitsFor("Closed. Her talk is still at the computer.")
        assertEquals("another", JSONObject(String(written.single().body))["moment"])
    }

    @Test fun whoeverStillRunsIsShownInHerTerminal() {
        answer = closing(Reply.read(200, """{"version":2,"result":"unknown"}""".toByteArray()))
        show(terminals = terminals)
        phone.onNodeWithText("work %0").performClick()
        until { lines.isNotEmpty() }
        phone.onNodeWithText("Talk").performClick()
        opensTheEnd()
        phone.onNodeWithTag("close").performClick()
        waitsFor("She was asked to end and still runs. Look at her terminal.")
        phone.onNodeWithText("Open the terminal").performClick()
        phone.onNodeWithTag("ending").assertDoesNotExist()
        phone.onNodeWithTag("terminal").assertIsDisplayed()
        assertEquals(1, written.size)
    }

    /** She was closed, says the computer; a doubt after it is no proof that she runs. A certain reading is. */
    @Test fun onlyACertainReadingTakesTheEndBack() {
        answer = closing()
        show()
        phone.onNodeWithText("work %0").performClick()
        opensTheEnd()
        phone.onNodeWithTag("close").performClick()
        waitsFor("Closed. Her talk is still at the computer.")
        val later = SystemClock.elapsedRealtime() + 60_000
        next(later) { it.copy(reach = it.reach!!.copy(agent = null, moment = null)) }
        passes()
        phone.onNodeWithText("Closed. Her talk is still at the computer.").assertIsDisplayed()
        next(later + 1) { it }
        waitsFor("She was asked to end and still runs. Look at her terminal.")
    }

    /** Another app's window can hide who is to be closed. */
    @Test fun aCoveredCardClosesNobody() {
        show()
        phone.onNodeWithText("work %0").performClick()
        opensTheEnd()
        phone.touch(phone.onNodeWithTag("close"), MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        passes()
        assertEquals(emptyList<Call>(), written)
        phone.onNodeWithTag("covered").assertExists()
        phone.touch(phone.onNodeWithTag("close"), 0)
        phone.waitUntil(20_000) { written.isNotEmpty() }
    }

    @Test fun whoCannotBeEndedHasNoButtonForIt() {
        show()
        phone.onNodeWithText("work %0").performClick()
        title("work %0")
        phone.onNodeWithTag("more").assertExists()
        fun offers(): List<Boolean> {
            phone.onNodeWithTag("more").performClick()
            phone.waitForIdle()
            return listOf("Close this agent", "Changes in this folder").map { phone.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
        }
        // The menu is a window of its own, so it is left by its entry, which leads to her folder without the right to close her.
        fun goesThereAndBack() {
            phone.onNodeWithText("Changes in this folder").performClick()
            waitsFor("bee.py")
            phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
            phone.waitForIdle()
            phone.onNodeWithTag("changes").assertDoesNotExist()
        }
        next { it.copy(reach = it.reach!!.copy(closes = false)) }
        assertEquals("her folder can still be read", listOf(false, true), offers())
        goesThereAndBack()
        next { it.copy(reach = it.reach!!.copy(moment = null)) }
        assertEquals(listOf(false, true), offers())
        goesThereAndBack()
    }

    @Test fun aPageWithoutAProgramSendsNothing() {
        show()
        phone.onNodeWithTag("fold").performClick()
        phone.onNodeWithText("work %2").performClick()
        passes()
        phone.onNodeWithTag("title").assertExists()
        phone.onNodeWithTag("field").assertDoesNotExist()
        phone.onNodeWithText("No agent here").assertExists()
        phone.onNodeWithText("The computer does not know for certain which program runs in this pane.").assertExists()
        phone.onNodeWithTag("old").assertDoesNotExist()
        phone.runOnIdle { reading = reading.lost() }
        waitsFor("Computer unreachable")
        assertEquals(emptyList<Call>(), asked)
    }

    // Where her page begins

    /** A talk with much that is new, and the phone has read only its first words. */
    private fun muchIsNew() {
        val vector = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("talk.json").readText()).getJSONObject("reply").getJSONObject("body")
        val said = (1..30).map { JSONObject().put("id", "n$it").put("at_ms", 1797801049282 + it).put("who", "agent").put("cut", false).put("text", "answer $it\n\nline\n\nline\n\nline") }
        vector.getJSONObject("data").put("items", JSONArray(said)).put("more", false).put("doing", JSONObject.NULL).put("given", JSONArray())
        val before = answer
        answer = { if (it.path == "/v2/talk") Reply.read(200, vector.toString().toByteArray()) else before(it) }
        for (agent in live.sessions.single().panes.mapNotNull { it.reach?.agent }) TalkMemory(File(place.root, "talk")).save(TalkMemory.Note(source = "s-1", lastRead = "n2"), agent.pin + "\n" + agent.process)
    }
    private fun there(id: String = "%1") = Led("a", live.sessions.single().id, id)
    private fun isAtHerQuestion() {
        waitsFor("Run this command?")
        phone.onNodeWithTag("card").assertIsDisplayed()
        phone.onNodeWithTag("terminal").assertDoesNotExist()
        phone.onNodeWithTag("to-the-new").assertIsDisplayed()
        phone.onNodeWithTag("unread").assertDoesNotExist()
    }

    @Test fun anAlertLeadsToHerQuestion() {
        muchIsNew()
        show(terminals = terminals)
        phone.runOnIdle { led = there() }
        isAtHerQuestion()
        passes()
        phone.onNodeWithTag("to-the-new").performClick()
        passes()
        phone.onNodeWithTag("unread").assertIsDisplayed()
    }

    /** Also where only the terminal takes the answer: its keys would lie where the finger has just tapped. */
    @Test fun oneAfterTheOtherBeginsAtHerTalk() {
        val both = HiveReading().read(live.sessions.map { s -> s.copy(panes = s.panes.filter { it.isAgent }.map { pane -> pane.copy(state = Pane.State.BLOCKED, reach = pane.reach!!.copy(asks = true, question = null, screen = listOf("Pick one"))) }) }, 1797801049282)
        show(both, terminals = terminals)
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("go-through").performClick()
        title("work %0")
        phone.onNodeWithTag("waiting").assertIsDisplayed()
        phone.onNodeWithTag("round").assertIsDisplayed()
        assertEquals("no line to a terminal", 0, lines.size)
    }

    /** Her page stands open already, at her terminal or far up in the talk: whoever comes for her question is led to it there too. */
    @Test fun anAlertTurnsAnOpenPageToHerQuestion() {
        muchIsNew()
        show(terminals = terminals)
        phone.onNodeWithText("work %1").performClick()
        until { lines.isNotEmpty() }
        phone.onNodeWithTag("terminal").assertExists()
        phone.runOnIdle { led = there() }
        waitsFor("Run this command?")
        passes()
        phone.onNodeWithTag("card").assertIsDisplayed()
        phone.onNodeWithTag("talk").performScrollToIndex(0)
        phone.onNodeWithTag("card").assertDoesNotExist()
        phone.runOnIdle { led = there() }
        passes()
        phone.onNodeWithTag("card").assertIsDisplayed()
        assertEquals("one page and one line", 1, lines.size)
    }

    /** What the person had begun, in her talk and in her terminal, is there again after the question, and nothing of it went. */
    @Test fun whatIsHalfWrittenOutlivesTheWayToHerQuestion() {
        fun stands(asks: Boolean) = phone.runOnIdle {
            reading = if (asks) live else HiveReading().read(live.sessions.map { s -> s.copy(panes = s.panes.map { if (it.id == "%1") it.copy(state = Pane.State.IDLE, reach = it.reach!!.copy(asks = false, question = null)) else it }) }, 1797801052282)
        }
        show(terminals = terminals)
        stands(asks = false)
        phone.onNodeWithText("work %1").performClick()
        until { lines.isNotEmpty() }
        phone.onNodeWithText("Talk").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("field").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithTag("field").performTextInput("Half a thought")
        phone.onNodeWithText("Terminal").performClick()
        until { lines.size == 2 }
        lines.last().opens()
        until { isLive() }
        phone.onNodeWithContentDescription("One").performClick()
        until { lines.last().typed == listOf("1") }
        stands(asks = true)
        phone.runOnIdle { led = there() }
        waitsFor("Run this command?")
        passes()
        phone.onNodeWithTag("card").assertIsDisplayed()
        stands(asks = false)
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("field").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithTag("field").assert(hasText("Half a thought"))
        phone.onNodeWithText("Terminal").performClick()
        until { lines.size == 3 }
        assertEquals("the letter is at the computer, and nothing takes it away or sends it", listOf(emptyList(), listOf("1"), emptyList<String>()), lines.map { it.typed.toList() })
        assertEquals(emptyList<Call>(), written)
    }

    /** A row is often tapped twice, and the second tap falls where the card stands by then. */
    @Test fun theInboxLeadsToHerQuestionAndTheFingerThatCameAllowsNothing() {
        muchIsNew()
        show(live.copy(inbox = Inbox(listOf(item("%1", "blocked")), emptyList(), true)), terminals = terminals)
        phone.onNodeWithText("Inbox").performClick()
        phone.onNode(hasTestTag("agent") and hasText("work %1")).performClick()
        isAtHerQuestion()
        phone.onNodeWithTag("allow").assertIsNotEnabled().performTouchInput { click() }
        passes()
        assertEquals("nothing went", emptyList<Call>(), written)
        phone.onNodeWithTag("allow").performClick()
        until { written.isNotEmpty() }
        assertEquals("/v2/answer", written.single().path)
    }

    /** Whoever comes from what became of a message to several comes to answer her, as from the Inbox. */
    @Test fun theRowOfAMessageToSeveralLeadsToHerQuestion() {
        muchIsNew()
        val memory = SeveralMemory(TalkMemory(File(place.root, "several")))
        val way = ComputerWays { answer(it) }
        // Of today: what all have goes away after a day.
        memory.save(ToSeveral(null, "[Written]", System.currentTimeMillis(), live.sessions.single().panes.mapNotNull { it.reach?.agent }.map { ToSeveral.One(it, tried = true, end = ToSeveral.End.Has) }, memory.pairing))
        several = SeveralPlace(SeveralRoom(way, memory), memory, way, MainScope()) { false }
        show(terminals = terminals)
        phone.onNodeWithTag("to-several").performClick()
        passes()
        phone.onNode(hasTestTag("one") and hasText("work %1")).performClick()
        isAtHerQuestion()
    }

    /** At the head of the hive her card stands already. What leads on from it leads to her terminal, and the talk beside it stands at her question. */
    @Test fun theCallOfTheHiveLeadsToHerTerminal() {
        muchIsNew()
        show(terminals = terminals, look = Look.HIVE)
        waitsFor("Run this command?")
        passes()
        phone.onNodeWithTag("there").performScrollTo().performClick()
        until { lines.isNotEmpty() }
        phone.onNodeWithTag("terminal").assertExists()
        phone.onNodeWithText("Talk").performClick()
        isAtHerQuestion()
    }

    /** By her row the person comes to her, and reads on where they stopped. */
    @Test fun theListLeadsToHerTerminalAndToTheFirstNewWords() {
        muchIsNew()
        show(terminals = terminals)
        phone.onNodeWithText("work %1").performClick()
        until { lines.isNotEmpty() }
        phone.onNodeWithTag("terminal").assertExists()
        phone.onNodeWithText("Talk").performClick()
        passes()
        phone.onNodeWithTag("unread").assertIsDisplayed()
        phone.onNodeWithTag("to-the-new").assertDoesNotExist()
    }

    /** Whoever does not ask, or asks what no card can answer, is met at her terminal as ever. */
    @Test fun withoutAQuestionForACardAnAlertLeadsToHerTerminal() {
        show(terminals = terminals)
        phone.runOnIdle { led = there("%0") }
        until { lines.isNotEmpty() }
        phone.onNodeWithTag("terminal").assertExists()
        val unread = live.sessions.map { s -> s.copy(panes = s.panes.map { p -> p.copy(reach = p.reach?.copy(question = null, screen = listOf("Which one?"))) }) }
        phone.runOnIdle { reading = HiveReading().read(unread, 1797801052282); led = there("%1") }
        until { lines.size == 2 }
        phone.onNodeWithTag("terminal").assertExists()
    }

    /** Answered at the computer while the page opens: her newest words stand there, and nothing speaks of a question. */
    @Test fun aQuestionThatEndsMeanwhileLeavesNothingFalse() {
        muchIsNew()
        show(terminals = terminals)
        phone.runOnIdle { led = there() }
        until { led == null }
        phone.runOnIdle {
            reading = HiveReading().read(live.sessions.map { s -> s.copy(panes = s.panes.map { if (it.id == "%1") it.copy(state = Pane.State.WORKING, reach = it.reach!!.copy(asks = false, question = null)) else it }) }, 1797801052282)
        }
        passes()
        phone.onNodeWithText("answer 30").assertIsDisplayed()
        phone.onNodeWithTag("card").assertDoesNotExist()
        phone.onNodeWithText("Run this command?").assertDoesNotExist()
        phone.onNodeWithTag("to-the-new").assertIsDisplayed()
    }

    /** Whoever has gone up to the new words is not called back to the question by a turn of the phone. */
    @Test fun aTurnOfThePhoneKeepsTheReadersPlace() {
        muchIsNew()
        val turned = StateRestorationTester(phone)
        reading = live
        LookStore(phone.activity).look = Look.LIST
        turned.setContent { HiveTheme { ComputerHive(reading, story, call, "test-host", ::room, {}, {}, mouth = { mouth }, terminals = terminals, led = led, arrived = { led = null }) } }
        phone.runOnIdle { led = there() }
        isAtHerQuestion()
        turned.emulateSavedInstanceStateRestore()
        isAtHerQuestion()
        phone.onNodeWithTag("to-the-new").performClick()
        passes()
        phone.onNodeWithTag("unread").assertIsDisplayed()
        turned.emulateSavedInstanceStateRestore()
        passes()
        phone.onNodeWithTag("unread").assertIsDisplayed()
        phone.onNodeWithTag("to-the-new").assertDoesNotExist()
    }
}
