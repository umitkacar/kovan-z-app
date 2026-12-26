package io.github.umitkacar.kovanz.hive

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.height
import io.github.umitkacar.kovanz.Commands
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.WithCommands
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.keyboard
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.TerminalLink
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.terminal.LiveTerminal
import io.github.umitkacar.kovanz.terminal.TerminalHabits
import io.github.umitkacar.kovanz.terminal.Terminals
import java.io.File
import java.time.Duration
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The way through those who need the person, on their own pages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class RoundPageTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private fun reply(name: String): Reply {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply")
        return Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())
    }
    private val session = Session.all(reply("agents")).single()
    private val asking = session.panes.single { it.id == "%1" }
    private fun asks(n: Int, name: String) = AgentId("1.$n", "$n.1").let { agent -> asking.copy(id = "%$n", name = name, reach = asking.reach!!.run { copy(agent = agent, pin = agent.pin, question = question!!.copy(hash = "h$n")) }) }
    private fun Pane.rests() = copy(state = Pane.State.IDLE, needsAttention = false, reach = reach!!.copy(asks = false, question = null))
    private fun Pane.done() = rests().copy(state = Pane.State.DONE, needsAttention = true, reach = rests().reach!!.copy(doneMs = 100))
    private val ada = asks(1, "ada")
    private val bea = asks(2, "bea")
    private val cem = asks(3, "cem")
    private fun hive(vararg panes: Pane) = HiveReading(seen = reading.seen).read(listOf(session.copy(panes = panes.toList())), 1, SystemClock.elapsedRealtime(), Inbox(emptyList(), emptyList(), true))
    private var reading by mutableStateOf(HiveReading())
    private val said = mutableListOf<String>()
    /** Whose question got an answer. */
    private val allowed = mutableListOf<AgentId>()
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    /** False: no message leaves the phone. */
    private var hasLine = true
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        val ways = ComputerWays { call -> if (call.path == "/v2/say" && !hasLine) throw NoAnswer(NoAnswer.Why.NOT_SENT); if (call.path == "/v2/answer") allowed += agent; if (call.method == "POST") said += JSONObject(String(call.body)).optString("hash"); reply(if (call.path == "/v2/file") "file-limits" else call.path.removePrefix("/v2/")) }
        HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, pauseMs = 1), ways, MainScope())
    }
    private val keys = Commands()

    /** Her terminal, on a line in memory. */
    private class Line : TerminalLink {
        override val events = Channel<LineEvent>(Channel.UNLIMITED)
        val typed = mutableListOf<String>()
        override suspend fun type(bytes: ByteArray, pressedAt: Long): Boolean { typed += String(bytes); return true }
        override suspend fun say(word: String): Boolean { if (word == PhoneWord.seen(true)) events.trySend(LineEvent.Word(TerminalWord.Present(PICTURE.size.toLong()))); return true }
        override fun close() { events.close() }
        init {
            events.trySend(LineEvent.Word(TerminalWord.Open(80, 24, fits = false, isShell = false)))
            events.trySend(LineEvent.Bytes(PICTURE))
        }
    }
    private object Habits : TerminalHabits { override var letters = 12f; override var knowsTheFit = false }
    private val lines = mutableListOf<Line>()
    private val terminals = Terminals(Habits) { _, scope, isShell -> LiveTerminal(scope, SystemClock::elapsedRealtime, isShell) { Line().also { lines += it } } }
    /** The person presses [key] in her terminal and comes back to the talk. */
    private fun inHerTerminal(key: String, bytes: String) {
        phone.onNodeWithText("Terminal").performClick()
        until { phone.onAllNodesWithContentDescription(key).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
        phone.onNodeWithContentDescription(key).performClick()
        until { lines.last().typed == listOf(bytes) }
        phone.onNodeWithText("Talk").performClick()
        phone.waitForIdle()
    }

    private fun show(vararg panes: Pane, look: Look = Look.LIST, terminals: Terminals? = null) {
        reading = hive(*panes)
        LookStore(phone.activity).look = look
        phone.setContent { HiveTheme { WithCommands(keys) { ComputerHive(reading, HiveStory().read(reading.sessions, 0), HiveCall.next(null, reading.sessions), "test-host", ::room, {}, {}, terminals = terminals, sees = { panes -> reading = reading.copy(seen = reading.seen.with(panes, reading.sessions)) }) } } }
        phone.waitForIdle()
    }
    private fun next(vararg panes: Pane) { phone.runOnIdle { reading = hive(*panes) }; phone.waitForIdle() }
    /** Longer than something has to stand before it counts, by both clocks. */
    private fun passes() { phone.mainClock.advanceTimeBy(700); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700)); phone.waitForIdle() }
    private fun writes(words: String) { phone.onNodeWithTag("field").performTextInput(words); phone.waitForIdle() }
    private fun begins() { phone.onNodeWithText("Inbox").performClick(); phone.onNodeWithTag("go-through").performClick(); phone.waitForIdle() }
    private fun isAt(name: String) = phone.onNode(hasTestTag("title") and hasText(name)).assertExists()
    private fun button() = phone.onNode(hasTestTag("round-goes"))
    private fun presses(words: String) { passes(); button().assertTextEquals(words).assertIsEnabled().performClick(); phone.waitForIdle() }
    private fun row(vararg words: String) { for (one in words) phone.onNode(hasText(one) and hasAnyAncestor(hasTestTag("round"))).assertExists() }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun Pane.asksFor(command: String) = copy(reach = reach!!.run { copy(question = question!!.copy(hash = "same", command = command)) })
    private fun allow() = phone.onNodeWithTag("allow")
    private fun beginning() = phone.onNodeWithTag("command").getUnclippedBoundsInRoot().top
    private fun talk() = phone.onNodeWithTag("talk").getUnclippedBoundsInRoot()
    /** A finger pushes the talk up as far as it goes, and does not throw it. */
    private fun readsToTheButtons() {
        repeat(8) { phone.onNodeWithTag("talk").performTouchInput { swipe(Offset(width * 0.1f, height * 0.9f), Offset(width * 0.1f, height * 0.1f), 1_500) }; passes() }
        allow().assertIsDisplayed()
        assertTrue("its beginning is above the glass, or this shows nothing: ${beginning()} of ${talk()}", beginning() < talk().top)
    }

    /** What was read with the one was not read with the other, also where both ask for the very same. */
    @Test fun theSameCommandBeginsAnewWithTheNextOne() {
        val command = (1..120).joinToString("\n") { "make part$it" }
        show(ada.asksFor(command), bea.asksFor(command))
        begins()
        until { count("talk") == 1 }
        passes()
        readsToTheButtons()
        allow().assertIsEnabled()
        presses("Later")
        isAt("bea")
        allow().assertIsNotEnabled()
        until { count("talk") == 1 }
        passes()
        assertTrue("she stands at her head: ${beginning()} of ${talk()}", beginning() >= talk().top && beginning() < talk().bottom)
        allow().assertIsNotDisplayed()
        readsToTheButtons()
        assertEquals("nothing was allowed on the way", emptyList<AgentId>(), allowed)
        allow().performClick()
        until { allowed.isNotEmpty() }
        assertEquals(listOf(bea.reach!!.agent), allowed)
    }

    /** Her "Allow" lies where the other one was: a thumb that is still there allows nothing. */
    @Test fun theSameShortCommandTakesNoTouchAtFirst() {
        show(ada.asksFor("make clean"), bea.asksFor("make clean"))
        begins()
        until { count("talk") == 1 }
        passes()
        allow().assertIsDisplayed().assertIsEnabled()
        presses("Later")
        isAt("bea")
        allow().assertIsNotEnabled().performClick()
        until { count("talk") == 1 }
        passes()
        assertEquals("a touch from before", emptyList<AgentId>(), allowed)
        allow().assertIsDisplayed().performClick()
        until { allowed.isNotEmpty() }
        assertEquals(listOf(bea.reach!!.agent), allowed)
    }

    @Test fun fromTheInboxThroughAllOfThem() {
        show(ada, bea, cem)
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("Go through 3").assertExists()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        isAt("ada")
        row("Next: bea", "needs you · 1 more")
        passes()
        phone.onNodeWithText("Allow").performClick()
        phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); said.isNotEmpty() }
        assertEquals(listOf("h1"), said)
        next(ada.rests(), bea, cem)
        isAt("ada")
        presses("Next")
        isAt("bea")
        row("Next: cem", "needs you")
        next(ada.rests(), bea.rests(), cem)
        presses("Next")
        isAt("cem")
        row("She is the last one.")
        assertEquals("nowhere to go", 0, count("round-goes"))
        next(ada.rests(), bea.rests(), cem.rests())
        row("You have seen them all.")
        passes()
        assertEquals("the way back stands above", 0, count("round-goes"))
        assertEquals("the row sends nothing", listOf("h1"), said.filter { it.isNotEmpty() })
    }

    /** She asks still, and nothing is sent to her. */
    @Test fun laterBringsHerOnceMoreBehindTheOthers() {
        show(ada, bea)
        begins()
        presses("Later")
        isAt("bea")
        row("Next: ada")
        next(ada, bea.rests())
        presses("Next")
        isAt("ada")
        assertEquals(emptyList<String>(), said)
    }

    /** One place for both words and every name: a thumb that taps twice goes one step. */
    @Test fun aSecondTapGoesNoFurther() {
        show(ada, bea, cem)
        begins()
        button().assertIsNotEnabled()
        presses("Later")
        isAt("bea")
        button().assertIsNotEnabled().performClick()
        isAt("bea")
        passes()
        button().assertIsEnabled()
        next(ada, bea, cem.rests())
        row("Next: ada")
        button().assertIsNotEnabled()
        passes()
        next(ada, bea.rests(), cem.rests())
        button().assertTextEquals("Next").assertIsNotEnabled()
    }

    /** Not even for one drawing: a thumb that is on its way would go to somebody whose name nobody has read. */
    @Test fun aNewNameNeverStandsBesideAnOpenButton() {
        show(ada, bea, cem)
        begins()
        passes()
        row("Next: bea")
        button().assertIsEnabled()
        phone.mainClock.autoAdvance = false
        phone.runOnIdle { reading = hive(ada, bea.rests(), cem) }
        val drawn = List(12) {
            phone.mainClock.advanceTimeByFrame()
            phone.waitForIdle()
            val isNew = phone.onAllNodes(hasText("Next: cem") and hasAnyAncestor(hasTestTag("round"))).fetchSemanticsNodes().isNotEmpty()
            isNew to (SemanticsProperties.Disabled !in button().fetchSemanticsNode().config)
        }
        assertEquals("each drawing with the new name", listOf(true to false), drawn.filter { (isNew, _) -> isNew }.distinct())
        phone.mainClock.autoAdvance = true
        passes()
        button().assertIsEnabled()
    }

    /** Else her buttons would move under a thumb. */
    @Test fun theRowStandsStillAboveTheField() {
        show(ada, bea, cem)
        begins()
        fun card() = phone.onNodeWithTag("card").getUnclippedBoundsInRoot()
        fun place() = phone.onNodeWithTag("round").getUnclippedBoundsInRoot()
        val (first, row) = card() to place()
        assertTrue("$row under $first", first.bottom <= row.top)
        passes()
        assertEquals(first to row, card() to place())
        next(ada, bea.rests(), cem.rests())
        row("She is the last one.")
        assertEquals("with one line as with two", row.height, place().height)
    }

    @Test fun whatIsHalfWrittenStaysWithHer() {
        show(ada.done(), bea.done())
        begins()
        isAt("ada")
        writes("and in blue")
        row("Next: bea", "What you wrote stays here · done")
        presses("Next")
        isAt("bea")
        assertEquals("and in blue" to "", room(ada.reach!!.agent!!).talk.draft to room(bea.reach!!.agent!!).talk.draft)
        row("You have seen them all.")
        assertEquals(emptyList<String>(), said)
    }

    /** This computer keeps nothing for her, so the message goes only while her page is open. */
    @Test fun whereAMessageWaitsThePersonComesOnceMore() {
        val works = ada.rests().let { it.copy(state = Pane.State.WORKING, reach = it.reach!!.copy(keeps = false)) }
        show(ada, bea, cem)
        begins()
        next(works, bea, cem)
        writes("and in blue")
        phone.onNodeWithTag("send").performClick()
        passes()
        val talk = room(ada.reach!!.agent!!).talk
        assertTrue("${talk.fate}", talk.fate is TalkRoom.Fate.Waiting)
        presses("Later")
        isAt("bea")
        row("Next: cem", "needs you · 1 more")
        assertEquals(emptyList<String>(), said.filter { it.isNotEmpty() })
    }

    private val failed = ada.rests().let { it.copy(state = Pane.State.UNKNOWN, detail = "last_turn_failed", reach = it.reach!!.copy(keeps = false)) }
    private val talkOfAda get() = room(ada.reach!!.agent!!).talk
    private fun until(isSo: () -> Boolean) = phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); isSo() }
    private fun hasGone() = talkOfAda.newest != null && (talkOfAda.outgoing == null || talkOfAda.fate == TalkRoom.Fate.Sent)
    private fun sends(words: String) { writes(words); phone.onNodeWithTag("send").performClick(); phone.waitForIdle() }

    /** What the person wrote sets her going again, and she can stop at the same error before the next reading. */
    @Test fun whoeverGotAMessageBehindAnErrorIsNamedOnceMore() {
        show(failed, bea.done())
        begins()
        isAt("ada")
        sends("go on")
        until(::hasGone)
        presses("Next")
        isAt("bea")
        next(failed, bea.rests())
        row("Next: ada")
    }

    @Test fun whoeverWasSpokenToInHerTerminalIsNamedOnceMore() {
        show(failed, bea.done(), terminals = terminals)
        begins()
        inHerTerminal("Enter", "\r")
        presses("Next")
        isAt("bea")
        next(failed, bea.rests())
        row("Next: ada")
    }

    /** Whoever moves around in it has said nothing. */
    @Test fun aLookIntoHerTerminalIsALook() {
        show(failed, bea.done(), terminals = terminals)
        begins()
        inHerTerminal("Down", "\u001b[B")
        presses("Next")
        isAt("bea")
        next(failed, bea.rests())
        row("You have seen them all.")
    }

    /** On a phone on its side the row goes away while somebody types. */
    @Test fun norDoesTheKeyboardHideThatSomethingWasWritten() {
        phone.runOnUiThread { phone.activity.enableEdgeToEdge() }
        show(failed, bea.done())
        begins()
        phone.keyboard(1_000)
        assertEquals("no room for it", 0, count("round"))
        sends("go on")
        until(::hasGone)
        phone.keyboard(0)
        presses("Next")
        next(failed, bea.rests())
        row("Next: ada")
    }

    /** It waited on the phone, and goes with the same id when her page comes once more. */
    @Test fun whatGoesOnlyNowWasWrittenNow() {
        show(failed, bea.done())
        begins()
        hasLine = false
        sends("go on")
        until { talkOfAda.fate is TalkRoom.Fate.Waiting }
        presses("Later")
        isAt("bea")
        next(failed, bea.rests())
        presses("Next")
        isAt("ada")
        hasLine = true
        until(::hasGone)
        next(failed, bea.rests(), cem)
        presses("Next")
        isAt("cem")
        next(failed, bea.rests(), cem)
        row("Next: ada")
    }

    /** The most that the row can say, in the longer language, and somebody who begins to wait meanwhile. */
    @Test @Config(qualifiers = "tr-rTR-w320dp-h2400dp", fontScale = 2f) fun norDoTheLargestLettersMoveIt() {
        show(ada, bea, look = Look.HIVE)
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        isAt("ada")
        // Her question has closed the field over what was written before.
        phone.runOnIdle { rooms.getValue(ada.reach!!.agent!!).talk.draft = "mavi de" }
        phone.waitForIdle()
        fun card() = phone.onNodeWithTag("card").getUnclippedBoundsInRoot()
        fun place() = phone.onNodeWithTag("round").getUnclippedBoundsInRoot()
        val before = card() to place()
        next(ada, bea, cem, asks(4, "dilaver-the-one-with-the-long-name"))
        assertEquals("one more line", before, card() to place())
        next(ada, asks(4, "dilaver-the-one-with-the-long-name"), cem)
        assertEquals("another name", before, card() to place())
        next(ada)
        assertEquals("nobody behind her", before, card() to place())
    }

    /** The line is silent, or the phone was in a pocket: until a call has failed the reading of before counts as one of now. */
    @Test fun anOldReadingDoesNotSayThatAllWereSeen() {
        show(ada, bea)
        begins()
        next(ada.rests(), bea.rests())
        row("You have seen them all.")
        repeat(25) { passes() }
        row("Somebody may still be waiting.")
        next(ada.rests(), bea.rests())
        row("You have seen them all.")
    }

    /** The computer knows that she asks, and not who she is. She has no page in the round, and nobody says that this was all. */
    @Test fun whoeverCannotBeNamedIsCounted() {
        val nameless = asks(4, "dan").let { it.copy(reach = it.reach!!.copy(agent = null)) }
        show(ada, bea)
        begins()
        next(ada.rests(), bea.rests(), nameless)
        row("1 agent needs you")
        assertEquals(0, count("round-goes"))
        next(ada.rests(), bea.rests(), nameless.rests())
        row("Somebody may still be waiting.")
        next(ada.rests(), bea.rests())
        row("You have seen them all.")
    }

    /** The frame of a screen reader stands on the row or on its button, and is thrown off when they are made anew. */
    @Test fun theRowStaysTheSameOneWhoeverComes() {
        val nameless = asks(4, "dan").let { it.copy(reach = it.reach!!.copy(agent = null)) }
        show(ada, bea)
        begins()
        isAt("ada")
        fun nodes() = listOf(phone.onNodeWithTag("round"), phone.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyAncestor(hasTestTag("round")))).map { it.fetchSemanticsNode() }
        fun said() = nodes()[1].config[SemanticsProperties.Text].map { it.text }
        val first = nodes().map { it.id }
        assertEquals(listOf("Next: bea", "needs you"), said())
        for ((panes, words) in listOf(
            listOf(ada, bea.rests()) to listOf("She is the last one."),
            listOf(ada, bea) to listOf("Next: bea", "needs you"),
            listOf(ada, bea.rests(), nameless) to listOf("1 agent needs you"),
            listOf(ada, bea, nameless) to listOf("Next: bea", "needs you"),
            listOf(ada, bea.rests(), nameless) to listOf("1 agent needs you"),
            listOf(ada, bea.rests()) to listOf("She is the last one."),
            listOf(ada, bea) to listOf("Next: bea", "needs you"),
        )) {
            next(*panes.toTypedArray())
            assertEquals(words, said())
            assertEquals("the same row and the same place for its words, now with $words", first, nodes().map { it.id })
        }
    }

    /** The way in comes with the second one. */
    @Test fun inTheInboxNoRowMoves() {
        fun inbox(vararg panes: Pane) = HiveReading(seen = reading.seen).read(listOf(session.copy(panes = panes.toList())), 1, inbox = Inbox(panes.filter { it.waits }.map { Inbox.Item("pane", "blocked", session.name, it.id, null, null, 1_000, false, null, null) }, emptyList(), true))
        fun top() = phone.onNode(hasText("ada") and hasAnyAncestor(hasTestTag("inbox"))).getUnclippedBoundsInRoot().top
        show(ada, bea.rests())
        phone.onNodeWithText("Inbox").performClick()
        phone.runOnIdle { reading = inbox(ada, bea.rests()) }
        phone.waitForIdle()
        val before = top()
        phone.runOnIdle { reading = inbox(ada, bea) }
        phone.waitForIdle()
        assertEquals(1 to before, count("go-through") to top())
        assertTrue(phone.onNodeWithTag("go-through").getUnclippedBoundsInRoot().top > before)
    }

    /** As far from the card above it as every other way there. */
    @Test fun inTheInboxItStandsByItself() {
        val inbox = Inbox(listOf(ada, bea).map { Inbox.Item("pane", "blocked", session.name, it.id, null, null, 1_000, false, null, null) }, emptyList(), true)
        val reading = HiveReading().read(listOf(session.copy(panes = listOf(ada, bea))), 1, inbox = inbox)
        phone.setContent { HiveTheme { InboxPage(reading, goesThrough = { GoesThrough(2) {} }, happened = {}) { _, _ -> } } }
        phone.waitForIdle()
        val last = phone.onNode(hasTestTag("agent") and hasText("bea")).getUnclippedBoundsInRoot()
        val way = phone.onNodeWithTag("go-through").getUnclippedBoundsInRoot()
        assertEquals("above it", 20f, (way.top - last.bottom).value, 1f)
        assertEquals("below it", 20f, (phone.onNodeWithText("What happened").getUnclippedBoundsInRoot().top - way.bottom).value, 1f)
    }

    @Test fun whoeverGoesAwayHasEndedIt() {
        show(ada, bea)
        begins()
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        phone.waitForIdle()
        phone.onNode(hasTestTag("agent") and hasText("ada")).performClick()
        phone.waitForIdle()
        isAt("ada")
        assertEquals("the person came for her alone", 0, count("round"))
    }

    @Test fun withoutALineNobodyIsNamed() {
        show(ada, bea)
        begins()
        phone.runOnIdle { reading = reading.lost() }
        phone.waitForIdle()
        row("Somebody may still be waiting.")
        assertEquals(1 to 0, count("round") to count("round-goes"))
        next(ada, bea)
        row("Next: bea")
        button().assertIsNotEnabled()
    }

    /** A second one who begins to wait must not push the buttons of the question away. */
    @Test fun inTheHiveTheWayStandsUnderTheQuestion() {
        show(ada, bea.rests(), look = Look.HIVE)
        assertEquals("one is no round", 0, count("go-through"))
        val card = phone.onNodeWithTag("card").getUnclippedBoundsInRoot()
        next(ada, bea)
        assertEquals(1, count("go-through"))
        assertEquals(card.top, phone.onNodeWithTag("card").getUnclippedBoundsInRoot().top)
        assertTrue(phone.onNodeWithTag("go-through").getUnclippedBoundsInRoot().top >= phone.onNodeWithTag("card").getUnclippedBoundsInRoot().bottom)
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        isAt("ada")
    }

    /** A key that is held down goes one step, and none before the row counts. */
    @Test fun oneKeyGoesOneStep() {
        show(ada, bea, cem)
        begins()
        fun ctrlJ(repeat: Int) { phone.runOnUiThread { keys.down(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_J, repeat, KeyEvent.META_CTRL_ON, 1, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD)) }; phone.waitForIdle() }
        ctrlJ(0)
        isAt("ada")
        passes()
        for (n in 0..5) { ctrlJ(n); if (n > 0) passes() }
        isAt("bea")
    }

    private companion object {
        // As KOVAN paints: a row is wiped before anything is written into it.
        val PICTURE = "\u001b[0m\u001b[2J\u001b[1;1H\u001b[0m\u001b[2Khello\u001b[1;1H\u001b[?25h".toByteArray()
    }
}
