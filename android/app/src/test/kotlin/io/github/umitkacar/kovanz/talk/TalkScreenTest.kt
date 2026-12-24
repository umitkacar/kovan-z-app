package io.github.umitkacar.kovanz.talk

import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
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
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.joy.LocalSounds
import io.github.umitkacar.kovanz.joy.WrittenDown
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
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
        /** What was to reach her in the middle of her work. */
        val now = mutableListOf<String>()
        override suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult { now += text; return say(text, agent, id, files) }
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
    private val speaker = WrittenDown()
    private fun felt() = shadowOf(glass).lastHapticFeedbackPerformed()
    private val stops = mutableListOf<String>()
    private fun working(turn: String? = "t1") = pane(open.copy(turn = turn), State.WORKING)

    /** What the phone understands, and every step of the microphone. */
    private var hearing: Hearing? = Hearing.NO_LANGUAGE
    private val heard = mutableListOf<String>()
    private val quiet = mutableListOf<Boolean>()
    private var told: (Heard) -> Unit = {}
    /** For a phone that takes its time to say whether it understands. */
    private var phoneAnswers: (Hearing) -> Unit = {}
    private val ear = object : Ear {
        override fun asks(language: String, told: (Hearing) -> Unit) { heard += "asks $language"; phoneAnswers = told; hearing?.let(told) }
        override fun listen(language: String, told: (Heard) -> Unit): Boolean { heard += "listens"; this@TalkScreenTest.told = told; return true }
        override fun finish() { heard += "finishes" }
        override fun close() { heard += "closes" }
    }
    private fun says(text: String) { phone.runOnUiThread { told(Heard.Words(text, isPause = false)) }; pass(50) }
    private fun allows() = shadowOf(phone.activity.application).grantPermissions(Manifest.permission.RECORD_AUDIO)

    /** Runs once, when the field was drawn anew and before the page looks at what was drawn. */
    private var between: (() -> Unit)? = null
    @Composable private fun Between() = DisposableEffect(room!!.draft) { between?.also { between = null }?.invoke(); onDispose {} }

    private fun draw(first: TalkRoom = room(), at: Pane? = pane(open), hasFiles: Boolean = true) {
        room = first
        hers = at
        phone.mainClock.autoAdvance = false
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalSounds provides speaker.sounds) {
                glass = LocalView.current
                Between()
                if (isOpen) TalkScreen("ada", hers ?: pane(null), hers, room!!, answering, { _, hash, _, _ -> answers += hash; answer.await() }, { unsigned++ }, { quiet += it },
                    if (hasFiles) FileChoice({ chosen += "photos" }, { chosen += "documents" }) else null, stopping, { turn, _, _ -> stops += turn; stopped.await() }, beganMs, if (isSilent) ({ Text("silent") }) else null, { terminals++ }, phoneEar = { ear }) {}
            } } }
        }
        pass(200)
    }
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun write(text: String) { phone.onNodeWithTag("field").performTextInput(text); pass(50) }
    private fun tap(tag: String) { phone.onNodeWithTag(tag).performClick(); pass(100) }
    private fun words(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun prompts() = phone.onAllNodesWithTag("prompt", useUnmergedTree = true).fetchSemanticsNodes().size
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
            assertEquals("$one: it waits on the phone, and goes only from here", if (one is SayResult.NotReady) listOf(OPEN) else emptyList(), words("beside"))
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

    @Test fun aMessageThatWaitsCanBeSentInTheMiddleOfHerWork() {
        draw(at = working())
        write("Stop at the third")
        tap("send")
        assertEquals(listOf("Goes when she is ready") to listOf(OPEN), words("fate") to words("beside"))
        phone.onNodeWithText("Send now").assertDoesNotExist()
        phone.runOnUiThread { hers = working().let { it.copy(reach = it.reach!!.copy(takesNow = true)) } }
        pass(2_100)
        assertEquals("only the person says so", emptyList<String>(), computer.typed)
        assertEquals(listOf(OPEN, "She breaks off her sentence and reads your message. A command that runs goes on in the background."), words("beside"))
        phone.onNodeWithText("Take back").assertExists()
        computer.word = CompletableDeferred()
        phone.onNodeWithText("Send now").assertHeightIsAtLeast(48.dp).performClick()
        pass(100)
        assertEquals(listOf("On its way"), words("fate"))
        phone.onNodeWithText("Send now").assertDoesNotExist()
        computer.word!!.complete(Unit)
        pass(100)
        assertEquals(listOf("Sent") to emptyList<String>(), words("fate") to words("beside"))
        assertEquals("one tap, once", listOf("Stop at the third") to listOf("Stop at the third"), computer.typed to computer.now)
    }

    /** Both buttons and both sentences, one under the other where they do not fit beside each other. */
    @Test @Config(qualifiers = "tr-rTR-w320dp-h1200dp", fontScale = 2f) fun onASmallGlassWithLargeLettersBothButtonsAreWhole() {
        draw(at = working().let { it.copy(reach = it.reach!!.copy(takesNow = true)) })
        write("Dur")
        tap("send")
        for (words in listOf("Geri al", "Şimdi gönder", "O zamana kadar bu sohbeti açık tutun.", "Sözünü yarıda keser ve mesajınızı okur. Çalışan bir komut arka planda sürer.")) phone.onNodeWithText(words).performScrollTo().assertIsDisplayed()
        phone.onNodeWithText("Şimdi gönder").performClick()
        pass(100)
        assertEquals(listOf("Dur"), computer.now)
    }

    /** The person may have looked away already: what became of the words is felt and heard, and once. */
    @Test fun theHandAndTheEarHearWhatBecameOfAMessage() {
        draw()
        write("Good morning")
        computer.word = CompletableDeferred()
        tap("send")
        assertEquals("it is on its way", -1 to emptyList<String>(), felt() to speaker.heard())
        computer.word!!.complete(Unit)
        pass(100)
        assertEquals(HapticFeedbackConstants.CONFIRM to listOf("wings-sent"), felt() to speaker.heard())
        computer.items += TalkItem("i2", 1, Who.ME, "Good morning", false, null, room!!.outgoing!!.id)
        pass(2_100)
        assertEquals(0 to emptyList<String>(), count("outgoing") to speaker.heard())
        computer.says = SayResult.Changed
        write("Are you there?")
        tap("send")
        assertEquals(HapticFeedbackConstants.REJECT to listOf("wings-failed"), felt() to speaker.heard())
        phone.runOnUiThread { isOpen = false }
        pass(100)
        phone.runOnUiThread { isOpen = true }
        pass(200)
        assertEquals("the page comes again, and it is old", listOf("Nothing was sent. Something else runs there now.") to emptyList<String>(), words("fate") to speaker.heard())
    }

    @Test fun anAnswerIsFeltAndHeard() {
        draw(at = pane(open.copy(asks = true, question = question), State.BLOCKED))
        pass(700)
        answer = CompletableDeferred()
        tap("allow")
        assertEquals("the finger on the button", -1 to listOf("wings-tap"), felt() to speaker.heard())
        answer.complete(AnswerResult.SENT)
        pass(100)
        assertEquals(HapticFeedbackConstants.CONFIRM to listOf("wings-sent"), felt() to speaker.heard())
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
        assertEquals("what stands on her screen is no command", 0, prompts())
        tap("terminal")
        assertEquals(1, terminals)
        // A line that broke: her question is old, so it is shown and cannot be answered here.
        computer.read = TalkRead.Lost
        phone.runOnUiThread { hers = pane(open.copy(asks = true, question = question), State.BLOCKED) }
        pass(2_100)
        phone.onNodeWithText("Run this command?").assertIsDisplayed()
        assertEquals(0 to 1, count("allow") + count("deny") to count("waiting"))
        phone.onNodeWithText("swift test").assertIsDisplayed()
        assertEquals(1, prompts())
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

    /** What is said stands in her field, and goes to her only by the person's own touch. */
    @Test fun whoeverSpeaksHasTheWordsInTheField() {
        hearing = Hearing.YES
        allows()
        draw()
        write("Look")
        tap("ear")
        assertEquals("Listening…", words("listening").single())
        assertEquals(listOf(true), quiet)
        says("at the log")
        assertEquals("Look at the log", room!!.draft)
        assertEquals(emptyList<String>(), computer.typed)
        phone.onNodeWithContentDescription("Stop listening").performClick()
        pass(50)
        assertEquals("finishes", heard.last())
        says("at the log file")
        phone.runOnUiThread { told(Heard.End()) }
        pass(50)
        assertEquals("Look at the log file", room!!.draft)
        assertEquals(0, count("listening"))
        assertEquals(listOf(true, false), quiet)
        tap("send")
        assertEquals(listOf("Look at the log file"), computer.typed)
    }

    /** The first touch says what is done with the voice, and Android is asked only after that. A no here asks nothing. */
    @Test fun whatIsDoneWithTheVoiceIsSaidBeforeAndroidAsks() {
        hearing = Hearing.YES
        draw()
        tap("ear")
        phone.onNodeWithText("The app asks only the recognizer that Android calls on-device.", substring = true).assertExists()
        assertNull("Android has asked nothing", shadowOf(phone.activity).lastRequestedPermission)
        phone.onNodeWithText("Cancel").performClick()
        pass(100)
        assertNull(shadowOf(phone.activity).lastRequestedPermission)
        assertFalse("listens" in heard)
        tap("ear")
        phone.onNodeWithText("Continue").performClick()
        pass(100)
        val asked = shadowOf(phone.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), asked.requestedPermissions.toList())
        assertFalse("listens" in heard)
        phone.runOnUiThread { phone.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED)) }
        pass(100)
        phone.onNodeWithText("The microphone is not allowed. You can allow it in the settings of the phone.").assertExists()
        phone.onNodeWithText("Cancel").assertDoesNotExist()
        phone.onNodeWithText("OK").performClick()
        pass(100)
        assertFalse("listens" in heard)
        write("typed all the same")
        assertEquals("typed all the same", room!!.draft)
    }

    /** Asked without the right the phone may not say. Then the button stands, and after the yes the phone is asked again: only a clear yes of its own opens the microphone. */
    @Test fun aPhoneThatCouldNotSayIsAskedAgainAndTheMicrophoneIsCounted() {
        allows()
        hearing = Hearing.CANNOT_SAY
        draw()
        val opens = mutableListOf<Int>()
        for ((then, why) in listOf(Hearing.YES to null, Hearing.NO_LANGUAGE to "This phone cannot turn this language into text by itself, so it does not listen.", Hearing.CANNOT_SAY to "The phone cannot turn speech into text right now. Try again later.", null to "The phone cannot turn speech into text right now. Try again later.")) {
            AskedInVain.isSo = false
            hearing = Hearing.CANNOT_SAY
            isOpen = false; pass(50); isOpen = true; pass(50)
            assertEquals("$then: the button stands", 1, count("ear"))
            val before = heard.count { it == "listens" }
            hearing = then
            tap("ear")
            pass(8_100)
            opens += heard.count { it == "listens" } - before
            if (why != null) {
                phone.onNodeWithText(why).assertExists()
                phone.onNodeWithText("OK").performClick()
                pass(100)
                assertEquals("$then: nobody is sent there twice", 0, count("ear"))
            } else assertEquals("it goes on standing", 1, count("ear"))
        }
        assertEquals(listOf(1, 0, 0, 0), opens)
        hearing = Hearing.CANNOT_SAY
        isOpen = false; pass(50); isOpen = true; pass(50)
        assertEquals("nor on another page, as long as the app runs", 0, count("ear"))
        hearing = Hearing.YES
        isOpen = false; pass(50); isOpen = true; pass(50)
        assertEquals("a phone that says yes is believed", 1, count("ear"))
    }

    /** Nobody gives the right for a promise. */
    @Test fun whoeverCannotBeSureIsToldSoBeforeAndroidAsks() {
        AskedInVain.isSo = false
        for (now in listOf(Hearing.YES, Hearing.CANNOT_SAY)) {
            hearing = now
            if (room == null) draw() else { isOpen = false; pass(50); isOpen = true; pass(50) }
            tap("ear")
            assertEquals("$now", if (now == Hearing.CANNOT_SAY) 1 else 0, phone.onAllNodesWithText("Whether this phone can turn your language into text by itself, it says only after your yes. If it cannot, it does not listen.", substring = true).fetchSemanticsNodes().size)
            assertNull(shadowOf(phone.activity).lastRequestedPermission)
            phone.onNodeWithText("Cancel").performClick()
            pass(100)
        }
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun onASmallGlassWithLargeLettersAllOfItCanBeRead() = readsToTheEnd("If it cannot, it does not listen.", "Cancel", "Continue")

    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun onASmallGlassWithLargeLettersAllOfItCanBeReadInTurkish() = readsToTheEnd("Çeviremiyorsa dinlemez.", "İptal", "Devam")

    /** The longest explanation there is: its beginning is seen at once, its [end] is reached with the finger, and both buttons stand below it all the time. */
    private fun readsToTheEnd(end: String, no: String, goOn: String) {
        AskedInVain.isSo = false
        hearing = Hearing.CANNOT_SAY
        draw()
        tap("ear")
        val said = phone.onNodeWithText(end, substring = true)
        phone.isWhole(said.fetchSemanticsNode().config[SemanticsProperties.Text].single().text, lines = 99)
        fun top() = said.fetchSemanticsNode().run { boundsInRoot.top - positionInRoot.y }
        fun hidden() = said.fetchSemanticsNode().run { positionInRoot.y + size.height - boundsInRoot.bottom }
        fun buttons() = listOf(no, goOn).forEach { phone.onNodeWithText(it).assertIsDisplayed(); phone.isWhole(it) }
        assertEquals("it begins with its first line", 0f, top(), 1f)
        val seen = said.fetchSemanticsNode().boundsInRoot.height / phone.density.density
        assertTrue("no peephole: $seen dp", seen >= 100)
        buttons()
        for (n in 1..10) if (hidden() > 1f) { said.performTouchInput { swipeUp() }; pass(1_000) }
        assertEquals("the last line is on the glass", 0f, hidden(), 1f)
        buttons()
        phone.onNodeWithText(goOn).performClick()
        pass(100)
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), shadowOf(phone.activity).lastRequestedPermission.requestedPermissions.toList())
    }

    /** Android's question lies over the app and pauses it. That must not end what it was asked for: the yes opens the microphone. */
    @Test fun aYesInAndroidsQuestionOpensTheMicrophone() {
        hearing = Hearing.YES
        draw()
        tap("ear")
        phone.onNodeWithText("Continue").performClick()
        pass(100)
        val asked = shadowOf(phone.activity).lastRequestedPermission
        phone.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        pass(100)
        assertFalse("nobody has said yes yet", "listens" in heard)
        allows()
        phone.runOnUiThread { phone.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED)) }
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        pass(100)
        assertEquals("listens", heard.last())
        assertEquals(1, count("listening"))
    }

    /** Another window over the app, half the glass for another app: the app is paused and not yet in the back. */
    @Test fun whoeverOnlyPausesTheAppIsNotHeardEither() {
        hearing = Hearing.YES
        allows()
        draw()
        tap("ear")
        assertEquals("listens", heard.last())
        phone.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertEquals("closes", heard.last())
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        pass(100)
        assertEquals("nobody listens again by itself", "closes" to 0, heard.last { !it.startsWith("asks") } to count("listening"))
    }

    /** The phone may take seconds to say what it understands. Whoever has turned away meanwhile is not heard, also not when they come back. */
    @Test fun anAnswerThatComesWhileTheAppIsPausedOpensNothing() {
        hearing = Hearing.YES
        allows()
        draw()
        hearing = null
        tap("ear")
        phone.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        phone.runOnUiThread { phoneAnswers(Hearing.YES) }
        pass(50)
        assertFalse("the app is paused", "listens" in heard)
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        pass(100)
        assertEquals("nobody listens by itself afterwards", false to 0, ("listens" in heard) to count("listening"))
        hearing = Hearing.YES
        tap("ear")
        assertEquals("a new touch is heard", "listens", heard.last())
    }

    /** There is no button where the phone does not understand the language by itself, and none in place of it. */
    @Test fun withoutARecognizerOnThePhoneThereIsNoMicrophone() {
        for (no in listOf(Hearing.TOO_OLD, Hearing.NO_LANGUAGE)) {
            hearing = no
            if (room == null) draw() else { isOpen = false; pass(50); isOpen = true; pass(50) }
            assertEquals("$no", 0, count("ear"))
        }
        hearing = Hearing.YES
        isOpen = false; pass(50); isOpen = true; pass(50)
        assertEquals("the same page has one when the phone understands", 1, count("ear"))
        assertFalse("listens" in heard)
    }

    /** The next word may be in the field before the last one has been drawn. That is no hand of the person. */
    @Test fun twoWordsWithinOneDrawingDoNotStopTheListening() {
        hearing = Hearing.YES
        allows()
        draw()
        tap("ear")
        for (n in 1..5) {
            between = { told(Heard.Words("one ".repeat(2 * n).trim(), isPause = false)) }
            phone.runOnUiThread { told(Heard.Words("one ".repeat(2 * n - 1).trim(), isPause = false)) }
            pass(100)
            assertNull("the second word came within the drawing", between)
        }
        assertEquals("one ".repeat(10).trim(), room!!.draft)
        assertEquals(1, count("listening"))
        assertEquals("listens", heard.last { !it.startsWith("asks") })
    }

    /** Leaving, a hand that writes, a question of hers, sending: each closes the microphone, and a late word reaches no field. */
    @Test fun theMicrophoneClosesWithEverythingElse() {
        hearing = Hearing.YES
        allows()
        draw()
        fun speaks(): (Heard) -> Unit { if (count("ear") == 0) pass(100); tap("ear"); assertEquals(1, count("listening")); return told }
        fun isClosed(why: String, late: (Heard) -> Unit, hasGlass: Boolean = true) {
            pass(50)
            assertEquals(why, "closes", heard.last { !it.startsWith("asks") })
            if (hasGlass) assertEquals(why, 0, count("listening"))
            val before = room!!.draft
            phone.runOnUiThread { late(Heard.Words("a secret", isPause = false)) }
            pass(50)
            assertEquals(why, before, room!!.draft)
        }
        speaks().let { write("x"); isClosed("the person writes", it) }
        speaks().let { hers = pane(open.copy(question = question, asks = true), State.BLOCKED); isClosed("she asks", it) }
        hers = pane(open); pass(100)
        speaks().let { phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED); isClosed("the app is left", it, hasGlass = false) }
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED); pass(100)
        assertEquals("back again, and nobody listens", 0, count("listening"))
        speaks().let { isOpen = false; isClosed("the page goes", it) }
        isOpen = true; pass(100)
        speaks().let { tap("send"); isClosed("the words are sent", it) }
    }

    private companion object { const val OPEN = "Keep this talk open until then." }
}
