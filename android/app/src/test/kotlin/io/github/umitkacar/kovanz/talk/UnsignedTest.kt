package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.changes.exampleOf
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.NoAnswer
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A phone that cannot sign reaches nobody, and it is not the line that is missing. Whatever the person has sent says so where it stands. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class UnsignedTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()

    /** Why no call leaves the phone. Null: each does. */
    private var trouble: Exception? = null
    private val heard = mutableListOf<String>()
    private val ways = ComputerWays { call ->
        trouble?.let { throw it }
        heard += call.path
        when (call.path) {
            "/v2/talk" -> exampleOf("talk") { it.put("items", JSONArray().put(it.getJSONArray("items").getJSONObject(2))).put("doing", JSONObject.NULL).put("more", false).remove("given") }
            "/v2/say" -> says(200, """"result":"sent"""")
            "/v2/stop", "/v2/answer" -> says(409, """"error":"changed"""")
            else -> says(404, """"error":"not_found"""")
        }
    }
    private fun says(status: Int, body: String) = Reply.read(status, """{"version":2,$body}""".toByteArray())
    private val her = AgentId("1.2.3", "70.99")
    private val open = Reach(her, true, null, false, null, emptyList())
    private val question = Question("a", "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY)))
    private fun pane(reach: Reach = open, state: State = State.IDLE) = Pane("%1", "ada", "claude", state, null, false, reach)

    private var hers by mutableStateOf(pane())
    private val answering = Answering({ phone.mainClock.currentTime }, pauseMs = 1)
    private val stopping = Stopping({ phone.mainClock.currentTime }, pauseMs = 1)
    private lateinit var colors: Palette
    /** What the page says at another place than the card. */
    private val elsewhere = mutableListOf<NoSignature.Why>()

    private fun draw(at: Pane = pane()) {
        hers = at
        val room = TalkRoom(her, ways, TalkMemory(File(place.root, "talk")), { 5_000L }, pauseMs = 1, steadyMs = { phone.mainClock.currentTime })
        phone.mainClock.autoAdvance = false
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme {
                colors = LocalPalette.current
                TalkScreen("ada", hers, hers, room, answering, ways, unsigned = { elsewhere += it.why }, isReading = {}, stopping = stopping, stopWay = ways, openTerminal = {}) {}
            } }
        }
        pass(200)
    }
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun tap(tag: String) { phone.onNodeWithTag(tag).performClick(); pass(100) }
    private fun words(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun without(why: NoSignature.Why) { trouble = NoSignature(why) }
    /** After an answer that did not go the choices wait anew, for the finger may still be on its way. The readings go on meanwhile. */
    private fun settles() { trouble = null; pass(700) }

    @Test fun aMessageThatWaitsSaysWhatIsMissingAndGoesByItself() {
        draw()
        without(NoSignature.Why.FAILED)
        phone.onNodeWithTag("field").performTextInput("Good morning")
        pass(50)
        tap("send")
        assertEquals(listOf(LATER) to listOf("Keep this talk open until then."), words("fate") to words("beside"))
        pass(2_100)
        assertEquals("the readings have no signature either", listOf(LATER), words("fate"))
        trouble = null
        runBlocking { ways.stop("t1", her, UUID.randomUUID()) }
        without(NoSignature.Why.NOT_RELEASED)
        phone.waitForIdle()
        assertEquals("another call got through, and no look has ended since", listOf(LATER), words("fate"))
        pass(2_100)
        assertEquals("a face has opened the phone, and that is not enough", listOf(LATER), words("fate"))
        without(NoSignature.Why.AWAY)
        pass(2_100)
        assertEquals("behind a locked phone nobody knows whether the line is there", listOf("Goes when she is ready"), words("fate"))
        trouble = NoAnswer(NoAnswer.Why.NOT_SENT)
        pass(2_100)
        assertEquals("now it is the line", listOf("No connection. It goes when the phone reaches your computer again."), words("fate"))
        trouble = null
        pass(2_100)
        assertEquals(1, heard.count { it == "/v2/say" })
        assertEquals(listOf("Sent"), words("fate"))
    }

    @Test fun aWishToStopThatHasNoSignatureSaysSo() {
        draw(pane(open.copy(turn = "t1"), State.WORKING))
        pass(700)
        for ((why, said) in listOf(
            NoSignature.Why.FAILED to "The phone could not use its key, so nothing was sent. Lock the phone, unlock it with your PIN, pattern or password, and try again.",
            NoSignature.Why.NOT_RELEASED to "Unlock the phone once with your PIN, pattern or password. Then try again.",
            // Nobody looks at a locked phone. Whoever comes back reads that nothing went.
            NoSignature.Why.AWAY to "Nothing was sent. She works on. Try again.",
        )) {
            without(why)
            tap("stop")
            assertEquals(why.name, listOf(said) to 1, words("stopword") to count("stop"))
            // The next look gets through, and another turn is another button.
            trouble = null
            pass(2_100)
            phone.runOnUiThread { hers = pane(open.copy(turn = why.name), State.WORKING) }
            pass(700)
        }
        assertEquals(0, heard.count { it == "/v2/stop" })
    }

    @Test fun theCardSaysItWhereTheFingerWasAndTakesTheNextTap() {
        draw(pane(open.copy(asks = true, question = question), State.BLOCKED))
        pass(700)
        without(NoSignature.Why.NOT_RELEASED)
        tap("allow")
        assertEquals(listOf("Unlock the phone once with your PIN, pattern or password. Then try again."), words("word"))
        assertEquals("not said twice", emptyList<NoSignature.Why>(), elsewhere)
        assertEquals("the same buttons", 1 to 1, count("allow") to count("deny"))
        settles()
        without(NoSignature.Why.AWAY)
        tap("deny")
        assertEquals("nobody looks at a locked phone, so nothing is said", emptyList<String>() to 1, words("word") to count("deny"))
        settles()
        tap("allow")
        assertEquals(listOf("The question has changed. Nothing was sent."), words("word"))
        assertEquals(1, heard.count { it == "/v2/answer" })
        without(NoSignature.Why.FAILED)
        pass(2_100)
        assertEquals("a question of long ago has no buttons, and the reason stays", listOf(LATER) to 0, words("unsigned") to count("deny"))
    }

    /** Coral says that an agent needs the person, and nothing else: what is only to be read with care has the colour of a warning. */
    @Test fun coralIsOnlyForWhoeverNeedsThePerson() {
        draw(pane(open.copy(asks = true, question = question.copy(isCut = true)), State.BLOCKED))
        pass(700)
        assertEquals(colors.coral, colorOf("Asks you", "Asks for permission"))
        assertEquals(colors.honey, colorOf("This command is longer than what came here. You can allow it only in her terminal."))
    }

    private fun colorOf(vararg any: String): Color {
        val one = any.map { phone.onAllNodes(hasText(it) and hasAnyAncestor(hasTestTag("card")), useUnmergedTree = true).fetchSemanticsNodes() }.flatten().single()
        val layouts = mutableListOf<TextLayoutResult>()
        phone.runOnUiThread { one.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
        return layouts.single().layoutInput.style.color
    }

    private companion object { const val LATER = "The phone cannot use its key right now. Lock the phone and unlock it with your PIN, pattern or password. What waits then goes on by itself." }
}
