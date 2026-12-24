package io.github.umitkacar.kovanz.talk

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal.Why
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkItem.Who
import io.github.umitkacar.kovanz.contract.TalkPage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page on which a person writes to an agent: what it says in each state, and that nothing written is lost. The rules behind it: TalkRoomTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class TalkScreenTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()

    private class Computer : TalkWay, FileWay {
        val typed = mutableListOf<String>()
        var says: SayResult = SayResult.Sent
        var word: CompletableDeferred<Unit>? = null
        var read: TalkRead? = null
        var items = listOf(TalkItem("i1", 0, Who.AGENT, "Ready.", false, null, null))
        override suspend fun latest(agent: AgentId) = read ?: TalkRead.Page(TalkPage("r", "c", items, false, null))
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult { typed += text; word?.await(); return says }
        override suspend fun limits(): LimitsRead = LimitsRead.Takes(FileLimits(mapOf(FileKind.TEXT to 1_000L), 1))
        override suspend fun put(bytes: ByteArray, name: String, id: UUID): PutResult = PutResult.There
        override suspend fun forget(id: UUID) {}
    }

    private val computer = Computer()
    private val her = AgentId("1.2.3", "70.99")
    private val open = Reach(her, true, null, false, null, emptyList())
    private val question = Question("a", "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY)))
    private fun pane(reach: Reach?, state: State = State.IDLE) = Pane("%1", "ada", "claude", state, null, false, reach)
    private fun memory() = TalkMemory(File(place.root, "talk"))
    private fun room(memory: TalkMemory = memory()) = TalkRoom(her, computer, memory, { 5_000L }, computer, pauseMs = 1)

    private var hers by mutableStateOf<Pane?>(pane(open))
    private var isOpen by mutableStateOf(true)
    private var room by mutableStateOf<TalkRoom?>(null)
    /** Only for the case in which time passes and nothing new is drawn. */
    private var later = 0L
    private val answering = Answering({ phone.mainClock.currentTime + later }, pauseMs = 1)
    private val answers = mutableListOf<String>()
    private var answer = CompletableDeferred(AnswerResult.SENT)
    private var unsigned = 0
    private var terminals = 0
    private val chosen = mutableListOf<String>()
    private var isSilent by mutableStateOf(false)
    private val stopping = Stopping({ phone.mainClock.currentTime }, pauseMs = 1)
    private var stopped = CompletableDeferred(StopResult.STOPPED)
    private var beganMs by mutableStateOf<Long?>(null)
    private lateinit var glass: View
    private val stops = mutableListOf<String>()
    private fun working(turn: String? = "t1") = pane(open.copy(turn = turn), State.WORKING)

    private fun draw(first: TalkRoom = room(), at: Pane? = pane(open), hasFiles: Boolean = true) {
        room = first
        hers = at
        phone.mainClock.autoAdvance = false
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme {
                glass = LocalView.current
                if (isOpen) TalkScreen("ada", hers ?: pane(null), hers, room!!, answering, { _, hash, _, _ -> answers += hash; answer.await() }, { unsigned++ }, {},
                    if (hasFiles) FileChoice({ chosen += "photos" }, { chosen += "documents" }) else null, stopping, { turn, _, _ -> stops += turn; stopped.await() }, beganMs, if (isSilent) ({ Text("silent") }) else null, { terminals++ }) {}
            } }
        }
        pass(200)
    }
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun write(text: String) { phone.onNodeWithTag("field").performTextInput(text); pass(50) }
    private fun tap(tag: String) { phone.onNodeWithTag(tag).performClick(); pass(100) }
    private fun words(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    @Test fun whatIsWrittenGoesToHerAndStaysUntilTheTalkHasIt() {
        draw()
        phone.onNodeWithText("Write to her", useUnmergedTree = true).assertIsDisplayed()
        phone.onNodeWithTag("send").assertIsNotEnabled()
        write("Good morning")
        phone.onNodeWithTag("send").assertIsEnabled()
        computer.word = CompletableDeferred()
        tap("send")
        assertEquals(listOf("Good morning"), computer.typed)
        assertEquals(listOf("On its way"), words("fate"))
        assertEquals("the field is free for the next words", "", room!!.draft)
        phone.onNodeWithTag("send").assertIsNotEnabled()
        computer.word!!.complete(Unit)
        pass(100)
        assertEquals(listOf("Sent"), words("fate"))
        computer.items += TalkItem("i2", 1, Who.ME, "Good morning", false, null, room!!.outgoing!!.id)
        pass(2_100)
        assertEquals("the talk has it", 0 to listOf("Good morning"), count("outgoing") to words("mine"))
    }

    @Test fun whatBecameOfItIsSaid() {
        val fates = listOf(
            SayResult.NotReady(Why.WORKING) to "Goes when she is ready", SayResult.NotReady(Why.QUESTION) to "Goes when her question is answered",
            SayResult.NotReady(Why.DRAFT) to "Waits: somebody is writing at the computer", SayResult.NotReady(Why.SCROLLED) to "Waits: somebody is looking back at the computer",
            SayResult.Uncertain to "It may have arrived. Look at the terminal before you send it again.", SayResult.NoAnswer to "Not sure yet whether it arrived",
            SayResult.AgentEnded to "Nothing was sent. This agent has ended.", SayResult.Changed to "Nothing was sent. Something else runs there now.",
            SayResult.BadText to "Nothing was sent. The text is too long or holds signs that cannot be typed.",
            SayResult.Clock to "Nothing was sent. The clocks of the phone and the computer are too far apart.",
            SayResult.NoFile to "Nothing was sent. The file is not on the computer any more. Add it again.",
        )
        draw()
        for ((one, said) in fates) {
            computer.says = one
            phone.runOnUiThread { room = room(TalkMemory(File(place.root, "$one"))) }
            pass(200)
            write("hello")
            tap("send")
            assertEquals("$one", listOf(said), words("fate"))
            val buttons = listOf("Take back", "Back to the text field", "Open the terminal").filter { phone.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
            assertEquals("$one", when (one) {
                is SayResult.NotReady -> listOf("Take back")
                SayResult.NoAnswer -> emptyList()
                SayResult.Uncertain -> listOf("Back to the text field", "Open the terminal")
                else -> listOf("Back to the text field")
            }, buttons)
            if (buttons.isEmpty()) continue
            phone.onNodeWithText(buttons.first()).performClick(); pass(50)
            assertEquals("$one: the words are back in the field", "hello" to 0, room!!.draft to count("outgoing"))
        }
    }

    @Test fun aClosedFieldSaysWhy() {
        draw()
        val gates = listOf(
            pane(open.copy(refusal = Why.SPLIT)) to "Reading only: her window is split, and keys could reach another pane.",
            pane(open.copy(refusal = Why.MANAGED)) to "Reading only: this computer lets nobody type from outside.",
            pane(open.copy(refusal = Why.OLD_CORE)) to "Reading only: KOVAN on the computer is too old.",
            pane(open.copy(agent = null, refusal = Why.NO_PROCESS, pin = her.pin)) to "Reading only: it is not certain which program runs there.",
            pane(open.copy(asks = true, question = question), State.BLOCKED) to "Answer the question first",
            null to "This agent has ended. You can still read.",
        )
        write("a draft")
        for ((at, said) in gates) {
            phone.runOnUiThread { hers = at }
            pass(100)
            assertEquals(listOf(said), words("closed"))
            assertEquals(0, count("field"))
        }
        phone.runOnUiThread { hers = pane(open) }
        pass(100)
        assertEquals("the draft has waited behind the closed field", "a draft", room!!.draft)
        assertEquals(1, count("field"))
    }

    /** A photo is chosen on a page of the system: the app stops, and its door takes this page away. */
    @Test fun theDraftOutlivesThePageAndTheApp() {
        draw()
        write("half a sentence")
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("on the disk as soon as the app stops", "half a sentence", memory().load(her.pin + "\n" + her.process).draft)
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        pass(100)
        phone.runOnUiThread { isOpen = false }
        pass(100)
        assertEquals(0, count("field"))
        phone.runOnUiThread { isOpen = true }
        pass(100)
        assertEquals("half a sentence", phone.onNodeWithTag("field").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    /** The computer is not certain any more which program runs there. What was answered a moment ago may have arrived. */
    @Test fun anAnswerOnItsWayKeepsItsCardInADoubt() {
        answer = CompletableDeferred()
        draw(at = pane(open.copy(asks = true, question = question), State.BLOCKED))
        pass(700)
        tap("allow")
        assertEquals(listOf("Sending your answer…"), words("word"))
        phone.runOnUiThread { hers = pane(open.copy(agent = null, refusal = Why.NO_PROCESS, pin = her.pin), State.UNKNOWN) }
        pass(100)
        assertEquals("the card stays", 1, count("card"))
        answer.complete(AnswerResult.UNCERTAIN)
        pass(100)
        assertEquals(listOf("It is not certain that your answer arrived. Look at the terminal."), words("word"))
        phone.runOnUiThread { hers = pane(open) }
        pass(100)
        assertEquals("a certain reading without a question ends it", 0, count("card"))
    }

    /** A yes is for the question that was read. A new one can be known already while the old one still stands on the glass. */
    @Test fun aYesNeverGoesToAQuestionThatIsNotDrawnYet() {
        draw(at = pane(open.copy(asks = true, question = question), State.BLOCKED))
        pass(700)
        phone.onNodeWithText("swift test").assertIsDisplayed()
        // The finger goes up between the reading and the next picture. A touch of the test would let pictures pass meanwhile.
        val allow = phone.onNodeWithTag("allow").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        phone.runOnUiThread {
            answering.show(question.copy(hash = "b", command = "rm -r build"), her)
            later = 5_000 // long enough for a button of the new one to count
            allow()
        }
        pass(100)
        assertEquals("the yes was to the question that was drawn", emptyList<String>(), answers)
        phone.runOnUiThread { hers = pane(open.copy(asks = true, question = question.copy(hash = "b", command = "rm -r build")), State.BLOCKED) }
        pass(700)
        phone.onNodeWithText("rm -r build").assertIsDisplayed()
        tap("allow")
        assertEquals(listOf("b"), answers)
    }

    @Test fun anAnswerThatDidNotLeaveThePhoneIsHeard() {
        draw(at = pane(open.copy(asks = true, question = question), State.BLOCKED))
        pass(700)
        answer = CompletableDeferred<AnswerResult>().also { it.completeExceptionally(NoSignature(NoSignature.Why.NOT_RELEASED)) }
        tap("allow")
        assertEquals(1, unsigned)
        assertEquals("the person may try again", 1, count("allow"))
    }

    @Test fun aQuestionThatNobodyCanNameLeadsToTheTerminal() {
        draw(at = pane(open.copy(asks = true, screen = listOf("Pick one", "> red")), State.BLOCKED))
        phone.onNodeWithText("She waits for your answer.").assertIsDisplayed()
        phone.onNodeWithText("Pick one\n> red").assertIsDisplayed()
        tap("terminal")
        assertEquals(1, terminals)
        // A line that broke: her question is old, so it is shown and cannot be answered here.
        computer.read = TalkRead.Lost
        phone.runOnUiThread { hers = pane(open.copy(asks = true, question = question), State.BLOCKED) }
        pass(2_100)
        phone.onNodeWithText("Run this command?").assertIsDisplayed()
        assertEquals(0 to 1, count("allow") + count("deny") to count("waiting"))
    }

    @Test fun filesGoAlongOnlyWhereTheComputerTakesThem() {
        draw()
        tap("clip")
        phone.onNodeWithText("Photos").performClick(); pass(100)
        tap("clip")
        phone.onNodeWithText("PDF or text").performClick(); pass(100)
        assertEquals(listOf("photos", "documents"), chosen)
        phone.runOnUiThread { runBlocking { room!!.attach("notes".toByteArray(), "notes.txt", isPhoto = false) } }
        pass(100)
        assertEquals(1, count("file"))
        phone.onNodeWithText("Write one sentence to go with it", useUnmergedTree = true).assertIsDisplayed()
        phone.onNodeWithTag("clip").assertIsNotEnabled()
        phone.onNodeWithTag("send").assertIsNotEnabled()
        write("Read this")
        computer.says = SayResult.NotReady(Why.WORKING)
        tap("send")
        assertEquals(listOf("notes.txt") to 0, words("went") to count("file"))
    }

    @Test fun withoutFilesThereIsNoClip() {
        draw(hasFiles = false)
        assertEquals(0 to 1, count("clip") to count("field"))
    }

    @Test fun whatWentAlongStandsUnderMyWords() {
        computer.items += TalkItem("i2", 1, Who.ME, "Compare the two, please.", false, null, null, listOf(TalkFile("Garden.jpg", FileKind.JPEG), TalkFile("notes.txt", FileKind.GONE)))
        draw()
        assertEquals(listOf("Garden.jpg", "notes.txt|Not there any more"), words("went"))
    }

    @Test fun beforeTheFirstWord() {
        computer.items = emptyList()
        draw()
        phone.onNodeWithText("Nothing said yet").assertIsDisplayed()
        phone.onNodeWithText("Write the first words.").assertIsDisplayed()
        computer.says = SayResult.AgentEnded
        write("hello")
        tap("send")
        assertEquals("its fate is said in an empty talk too", listOf("Nothing was sent. This agent has ended."), words("fate"))
        computer.read = TalkRead.NoTalk
        pass(2_100)
        phone.onNodeWithText("Open the terminal").performClick()
        assertEquals(1, terminals)
    }

    @Test fun whoeverSendsSeesTheEndOfTheTalk() {
        computer.items = (1..40).map { TalkItem("i$it", 0, Who.AGENT, "answer $it", false, null, null) }
        draw()
        phone.onNodeWithTag("talk").assertIsDisplayed()
        write("one more")
        tap("send")
        pass(1_000)
        phone.onNodeWithTag("fate").assertIsDisplayed()
    }

    @Test fun aSilentComputerIsSaidOnce() {
        isSilent = true
        draw()
        assertEquals("the talk says it itself", 0, phone.onAllNodesWithText("silent").fetchSemanticsNodes().size)
        computer.read = TalkRead.NoTalk
        pass(2_100)
        phone.onNodeWithText("silent").assertIsDisplayed()
    }

    @Test fun oneTouchStopsWhatSheDoesNow() {
        stopped = CompletableDeferred()
        draw(at = working())
        assertEquals(listOf("She is thinking"), words("now"))
        pass(700)
        tap("stop")
        assertEquals(listOf("t1"), stops)
        assertEquals("one wish, no second button", 1 to 0, count("stopping") to count("stop"))
        stopped.complete(StopResult.STOPPED)
        pass(100)
        assertEquals(0 to 0, count("stopping") to count("stop"))
        phone.runOnUiThread { hers = working("t2") }
        pass(100)
        assertEquals("another turn is another button", 1, count("stop"))
    }

    @Test fun whoCannotBeStoppedHasNoButton() {
        draw(at = working(turn = null))
        assertEquals("a computer that names no turn", 1 to 0, count("now") to count("stop"))
        phone.runOnUiThread { hers = pane(open) }
        pass(100)
        assertEquals("she rests", 0 to 0, count("now") to count("stop"))
    }

    @Test fun whatBecameOfTheWishIsSaid() {
        val look = "Open the terminal"
        val ends = listOf(
            Triple(StopResult.UNCERTAIN, "It is not certain that she stopped. Look at the terminal.", listOf(look)), Triple(StopResult.NOT_POSSIBLE, "She can only be stopped in the terminal now.", listOf(look)),
            Triple(StopResult.CLOCK, "The clocks of the phone and the computer are too far apart. Nothing was sent.", listOf("stop")), Triple(StopResult.NOT_SENT, "Nothing was sent. She works on. Try again.", listOf("stop")),
            Triple(StopResult.LATE, "Too late to be sure, so nothing was pressed. Try again.", listOf("stop")),
            Triple(StopResult.QUESTION, null, emptyList()), Triple(StopResult.OVER, null, emptyList()),
        )
        draw(at = working("t0"))
        for ((n, end) in ends.withIndex()) {
            val (result, said, next) = end
            stopped = CompletableDeferred(result)
            phone.runOnUiThread { hers = working("turn $n") }
            pass(700)
            tap("stop")
            assertEquals("$result", listOfNotNull(said), words("stopword"))
            assertEquals("$result", next, listOf(look).filter { phone.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } + listOf("stop").filter { count(it) > 0 })
        }
    }

    /** What an older computer says for a wish that came too late. The hand feels a success only when there is one. */
    @Test fun overWithTheSameTurnIsNoSuccess() {
        fun felt() = shadowOf(glass).lastHapticFeedbackPerformed()
        stopped = CompletableDeferred(StopResult.OVER)
        draw(at = working())
        pass(700)
        tap("stop")
        assertEquals("no sign and no button before a reading shows it", listOf(-1, 0, 0), listOf(felt(), count("stop"), count("stopword")))
        phone.runOnUiThread { beganMs = phone.mainClock.currentTime }
        pass(100)
        assertEquals("she works on", HapticFeedbackConstants.REJECT to listOf("She works on, so nothing was stopped. Try again."), felt() to words("stopword"))
        pass(700)
        stopped = CompletableDeferred(StopResult.STOPPED)
        tap("stop")
        assertEquals(listOf("t1", "t1"), stops)
        assertEquals("this one is felt", HapticFeedbackConstants.CONFIRM, felt())
    }

    /** The key went out and nobody saw the end. A reading in which her program is in doubt must not offer it a second time. */
    /** Nobody has pressed yet: only the doubt itself takes the button away. */
    @Test fun inADoubtNobodyCanStopHer() {
        draw(at = working())
        pass(700)
        assertEquals(1, count("stop"))
        phone.runOnUiThread { hers = pane(open.copy(agent = null, refusal = Why.NO_PROCESS, pin = her.pin), State.WORKING) }
        pass(100)
        assertEquals("nobody knows which program would hear the key", 0, count("stop"))
        phone.runOnUiThread { hers = working() }
        pass(700)
        assertEquals("she is known again", 1, count("stop"))
    }

    @Test fun aDoubtBringsNoSecondButton() {
        stopped = CompletableDeferred(StopResult.UNCERTAIN)
        draw(at = working())
        pass(700)
        tap("stop")
        phone.runOnUiThread { hers = pane(open.copy(agent = null, refusal = Why.NO_PROCESS, pin = her.pin), State.WORKING) }
        pass(100)
        assertEquals("nobody presses in a doubt", 0, count("stop"))
        phone.runOnUiThread { hers = working() }
        pass(100)
        assertEquals(0 to listOf("It is not certain that she stopped. Look at the terminal."), count("stop") to words("stopword"))
        assertEquals(1, stops.size)
    }

    @Test fun aTextThatCannotBeSavedIsNamed() {
        File(place.root, "talk").writeText("no folder")
        draw()
        assertEquals("nothing is written yet", true to 0, room!!.isNotSaved to count("unsaved"))
        write("only here")
        pass(2_100)
        assertEquals(listOf("Your text could not be saved. It is only on this screen."), words("unsaved"))
    }
}
