package io.github.umitkacar.kovanz.hive

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.height
import io.github.umitkacar.kovanz.Commands
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.WithCommands
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.isReadAloud
import io.github.umitkacar.kovanz.keyboard
import io.github.umitkacar.kovanz.ledTo
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.TerminalLink
import io.github.umitkacar.kovanz.link.There
import io.github.umitkacar.kovanz.takesTheFrame
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.terminal.LiveTerminal
import io.github.umitkacar.kovanz.terminal.TerminalHabits
import io.github.umitkacar.kovanz.terminal.Terminals
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
    /** Not null: her computer takes an answer, and says so only when this has come. */
    private var answers: CompletableDeferred<Unit>? = null
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        val ways = ComputerWays { call -> if (call.path == "/v2/say" && !hasLine) throw NoAnswer(NoAnswer.Why.NOT_SENT); if (call.path == "/v2/say/drop") throw NoAnswer(NoAnswer.Why.LINE); if (call.path == "/v2/answer") { allowed += agent; answers?.await() }; if (call.method == "POST") said += JSONObject(String(call.body)).optString("hash"); reply(if (call.path == "/v2/file") "file-limits" else call.path.removePrefix("/v2/")) }
        HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, pauseMs = 1), ways, MainScope())
    }
    private val keys = Commands()
    /** As in the app it lives above the page. */
    private val round = Round()
    /** The other computers, who waits there, and what the row asked for. */
    private var others by mutableStateOf(emptyList<Pair<String, There>>())
    private var held by mutableStateOf(emptySet<RoundOverAll.OnItsWay>())
    private val goneTo = mutableListOf<Pair<String, Round.Mine>>()
    private var asked = 0
    private val overAll = RoundOverAll()
    private val further = RoundFurther(overAll, "here", { others }, { "the $it" }, { held }, { to, mine -> goneTo += to to mine() }, { isKept }) { asked += 1 }
    /** False: in another talk of this computer words stand that no note has. */
    private var isKept = true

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

    private fun show(vararg panes: Pane, look: Look = Look.LIST, terminals: Terminals? = null, /** A phone that the test turns. */ turned: StateRestorationTester? = null) {
        reading = hive(*panes)
        LookStore(phone.activity).look = look
        val page: @Composable () -> Unit = { HiveTheme { WithCommands(keys) { ComputerHive(reading, HiveStory().read(reading.sessions, 0), HiveCall.next(null, reading.sessions), "test-host", ::room, {}, {}, terminals = terminals, sees = { panes -> reading = reading.copy(seen = reading.seen.with(panes, reading.sessions)) }, round = round, further = if (others.isEmpty()) null else further) } } }
        if (turned == null) phone.setContent(page) else turned.setContent(page)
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

    /** Whoever sent the hive away on the way from one to the next is not shown it with each step. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun onAWideGlassTheHiveStaysAwayOnTheWay() {
        show(ada, bea)
        begins()
        isAt("ada")
        phone.onNodeWithTag("hive-beside").performClick()
        assertEquals(0, count("left"))
        presses("Later")
        isAt("bea")
        assertEquals(0, count("left"))
        phone.onNodeWithTag("hive-beside").performClick()
        assertEquals(1, count("left"))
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

    /** [computers] stands for their page. */
    private fun showBesideOthers(vararg panes: Pane, somebodyWaits: Boolean = true) {
        reading = hive(*panes)
        LookStore(phone.activity).look = Look.LIST
        phone.setContent { HiveTheme { WithCommands(keys) { ComputerHive(reading, HiveStory().read(reading.sessions, 0), HiveCall.next(null, reading.sessions), "test-host", ::room, {}, {}, computers = { _ -> Text("their page") }, somebodyWaits = somebodyWaits, sees = {}) } } }
        phone.waitForIdle()
    }
    private fun words() = phone.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyAncestor(hasTestTag("round")))
    private fun leads() = words().fetchSemanticsNode().config.contains(SemanticsActions.OnClick)

    /** It has just come there, and a thumb on its way to "Next" does not count. */
    @Test fun whoHasSeenThemAllGoesToTheOtherComputer() {
        showBesideOthers(ada, bea)
        begins()
        assertEquals("somebody comes next", false, leads())
        next(ada.rests(), bea.rests())
        row("You have seen them all.", "An agent waits on another computer.")
        assertEquals("one stop, and no button beside it", 0, count("round-goes"))
        words().performClick()
        phone.waitForIdle()
        phone.onNodeWithText("their page").assertDoesNotExist()
        passes()
        words().performClick()
        phone.waitForIdle()
        phone.onNodeWithText("their page").assertIsDisplayed()
        assertEquals("nothing is sent", emptyList<String>(), said)
    }

    @Test fun whereNobodyWaitsElsewhereTheRowLeadsNowhere() {
        showBesideOthers(ada, bea, somebodyWaits = false)
        begins()
        next(ada.rests(), bea.rests())
        row("You have seen them all.")
        passes()
        assertEquals(false, leads())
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

    /** Her page says then that they are only on this screen, and the row beside it says nothing else. */
    @Test fun whatCannotBeSavedIsNotSaidToStay() {
        File(place.root, "talk").writeText("no folder")
        show(ada.done(), bea.done())
        begins()
        writes("and in blue")
        phone.mainClock.advanceTimeBy(2_100)
        phone.waitForIdle()
        phone.onNodeWithTag("unsaved").assertExists()
        row("Next: bea", "done")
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

    /** The person removed one of hers. Until the computer has answered it is on its way, and behind that nothing brings the person back to her. */
    @Test fun whatWasRemovedTooLateBringsNobodyBack() {
        for ((wants, button) in listOf(true to "Later", false to "Next")) {
            val message = TalkMemory.Outgoing("and in blue", tried = true, keep = Keep("[x]", 0, talk = "r"), sentMs = System.currentTimeMillis())
            TalkMemory(File(place.root, "talk")).save(TalkMemory.Note(source = "r", kept = listOf(TalkMemory.AtTheComputer(message, message.sentMs + TalkRoom.KEPT_MS, back = Kept.Why.UNCERTAIN, isWanted = wants, isRemoved = true))), TalkMemory.keyOf((if (wants) ada else cem).reach!!.agent!!))
        }
        show(ada.done(), bea.done(), cem.done())
        begins()
        isAt("ada")
        assertEquals(TalkMemory.Removal.ASKED, talkOfAda.kept.single().let(talkOfAda::removalOf))
        presses("Later")
        isAt("bea")
        presses("Next")
        isAt("cem")
        val talk = room(cem.reach!!.agent!!).talk
        assertEquals("or this shows nothing", TalkMemory.Removal.TOO_LATE, talk.kept.single().let(talk::removalOf))
        presses("Next")
        isAt("ada")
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

    /** Two agents of one folder differ in the end of their names, and the row has one line for it. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h1200dp") fun theNextOneIsToldApartByTheEndOfHerName() {
        val folder = "release-notes-for-the-web-shop"
        fun picture(name: String): Int {
            next(ada, asks(2, name))
            passes()
            row("Next: $name")
            return phone.onNodeWithTag("round").captureToImage().toPixelMap().let { map -> List(map.width * map.height) { map[it % map.width, it / map.width] }.hashCode() }
        }
        show(ada, asks(2, "$folder-2"))
        begins()
        isAt("ada")
        val second = picture("$folder-2")
        assertEquals("the same name is drawn the same", second, picture("$folder-2"))
        assertNotEquals("the end of her name is not there", second, picture("$folder-3"))
        assertNotEquals("the beginning of her name is not there", second, picture("w${folder.drop(1)}-2"))
    }

    private fun StateRestorationTester.turnsInTheTalk() {
        until { count("talk") == 1 }
        emulateSavedInstanceStateRestore()
        passes()
        assertEquals("the talk, and not her terminal", 1 to 0, count("talk") to count("terminal"))
    }

    /** Her page follows on another one in the same moment, and is kept like the first. */
    @Test fun aTurnOfThePhoneStaysInTheTalkOfTheNextOne() {
        val turned = StateRestorationTester(phone)
        show(ada, bea, terminals = terminals, turned = turned)
        begins()
        isAt("ada")
        turned.turnsInTheTalk()
        presses("Later")
        isAt("bea")
        turned.turnsInTheTalk()
        isAt("bea")
        row("Next: ada")
    }

    /** On a wide glass the way can begin with the one whose page stands there already. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h1200dp") fun aTurnStaysInTheTalkOfWhoStoodThereBefore() {
        val turned = StateRestorationTester(phone)
        show(ada, bea, terminals = terminals, turned = turned)
        phone.onNode(hasTestTag("agent") and hasText("ada")).performClick()
        until { count("terminal") == 1 }
        begins()
        isAt("ada")
        turned.turnsInTheTalk()
        row("Next: bea")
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

    private fun hears(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().let { phone.runOnUiThread { it.takesTheFrame() } }
    /** Where a screen reader is led to within half a second behind [panes], and a second later. */
    private fun ledBehind(vararg panes: Pane): List<List<String>> {
        phone.mainClock.autoAdvance = false
        next(*panes)
        return listOf(500L, 1_000L).map { phone.mainClock.advanceTimeBy(it); phone.waitForIdle(); phone.ledTo() }.also { phone.mainClock.autoAdvance = true }
    }

    /** The button goes away under the frame, and Android would put the frame on the first button of the page. */
    @Test fun whoStoodOnTheButtonGoesOnAtTheWordsBesideIt() {
        phone.activity.isReadAloud()
        show(ada, bea)
        begins()
        repeat(2) {
            hears(button())
            assertEquals("and the focus is let go", listOf(listOf("She is the last one."), emptyList()), ledBehind(ada, bea.rests()))
            assertEquals("nobody is led when it comes", listOf(emptyList<String>(), emptyList()), ledBehind(ada, bea))
        }
    }

    /** The ear comes to the way before a touch counts there. It is not told that the way is switched off, for nothing would take that back. */
    @Test fun theEarIsLedToTheWayToTheOtherComputer() {
        phone.activity.isReadAloud()
        showBesideOthers(ada, bea)
        begins()
        hears(button())
        phone.mainClock.autoAdvance = false
        next(ada.rests(), bea.rests())
        phone.mainClock.advanceTimeBy(500)
        phone.waitForIdle()
        assertEquals(listOf("You have seen them all.|An agent waits on another computer."), phone.ledTo())
        assertEquals("it leads, and it is not switched off", true to false, leads() to words().fetchSemanticsNode().config.contains(SemanticsProperties.Disabled))
        phone.mainClock.autoAdvance = true
    }

    @Test fun whoStandsElsewhereStaysThere() {
        phone.activity.isReadAloud()
        show(ada, bea)
        begins()
        for (other in listOf(allow(), phone.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyAncestor(hasTestTag("round"))))) {
            hears(other)
            assertEquals(listOf(emptyList<String>(), emptyList()), ledBehind(ada, bea.rests()))
            next(ada, bea)
        }
    }

    /** One's own press leads to another page, and that one begins at its own head. */
    @Test fun whoPressesTheButtonIsNotLedToTheWordsOfTheNextPage() {
        phone.activity.isReadAloud()
        show(ada, bea)
        begins()
        passes()
        hears(button())
        phone.mainClock.autoAdvance = false
        button().performClick()
        repeat(4) {
            phone.mainClock.advanceTimeBy(300)
            phone.waitForIdle()
            assertEquals(emptyList<String>(), phone.ledTo())
        }
        phone.mainClock.autoAdvance = true
        isAt("bea")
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

    /** The way through them goes with the second one, and a screen reader may stand on it. */
    @Test fun behindTheWayThroughThemTheHeadIsHeard() {
        fun inbox(vararg panes: Pane) = HiveReading(seen = reading.seen).read(listOf(session.copy(panes = panes.toList())), 1, inbox = Inbox(panes.filter { it.waits }.map { Inbox.Item("pane", "blocked", session.name, it.id, null, null, 1_000, false, null, null) }, emptyList(), true))
        phone.activity.isReadAloud()
        show(ada, bea)
        phone.onNodeWithText("Inbox").performClick()
        phone.runOnIdle { reading = inbox(ada, bea) }
        phone.waitForIdle()
        hears(phone.onNodeWithText("Go through 2"))
        phone.mainClock.autoAdvance = false
        phone.runOnIdle { reading = inbox(ada, bea.rests()) }
        val led = List(12) { phone.mainClock.advanceTimeBy(100); phone.waitForIdle(); phone.ledTo() }
        phone.mainClock.autoAdvance = true
        assertEquals("the way has gone", 0, count("go-through"))
        assertEquals("$led", listOf("Waiting for you"), led.flatten().distinct())
        assertEquals("and the focus is let go", emptyList<String>(), led.last())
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

    /** On the page between two computers a button lies exactly there, so no button of a question may ever lie under it. */
    private fun noAnswerLiesWhereTheWayGoesOn() {
        others = listOf("garden" to There.Some(3, true))
        show(ada.asksFor((1..60).joinToString("\n") { "make part$it" }), look = Look.HIVE)
        if (count("go-through") == 0) phone.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag("go-through"))
        phone.onNodeWithTag("go-through").performClick()
        until { count("talk") == 1 }
        passes()
        val seen = mutableSetOf<String>()
        repeat(14) {
            val way = overAll.buttonAt!!
            assertTrue("$way has a place", way.width > 0 && way.height > 0)
            for (tag in listOf("allow", "deny", "always", "there", "choice")) for (one in phone.onAllNodesWithTag(tag).fetchSemanticsNodes()) {
                val at = one.boundsInWindow
                if (at.width <= 0 || at.height <= 0) continue
                seen += tag
                assertFalse("$tag at $at lies over $way", at.overlaps(way))
            }
            phone.onNodeWithTag("talk").performTouchInput { swipe(Offset(width * 0.1f, height * 0.9f), Offset(width * 0.1f, height * 0.2f), 800) }
            passes()
        }
        assertTrue("both were on the glass, or this shows nothing: $seen", seen.containsAll(listOf("allow", "deny")))
    }
    @Test fun noAnswerLiesThere() = noAnswerLiesWhereTheWayGoesOn()
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp") fun norOnASmallGlass() = noAnswerLiesWhereTheWayGoesOn()
    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun norInTheLargestLettersInTurkish() = noAnswerLiesWhereTheWayGoesOn()
    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land") fun norOnItsSide() = noAnswerLiesWhereTheWayGoesOn()
    @Test @Config(qualifiers = "en-rUS-w600dp-h900dp-port") fun norOnATablet() = noAnswerLiesWhereTheWayGoesOn()
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun norBesideTheHive() = noAnswerLiesWhereTheWayGoesOn()

    /** Whoever was put off here comes behind the other computers: else nobody would ever leave this one. */
    @Test fun behindTheLastOneHereComesTheNextComputer() {
        others = listOf("attic" to There.Nobody, "garden" to There.Some(3, true))
        show(ada, bea)
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("Go through 5 on 2 computers").assertExists()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        isAt("ada")
        row("Next: bea")
        presses("Later")
        isAt("bea")
        row("Next computer: the garden", "3 agents wait")
        presses("Later")
        isAt("bea")
        assertEquals("she still asks, and nothing of it is certain or written", listOf("garden" to Round.Mine()), goneTo)
        assertEquals(emptyList<String>(), said)
        phone.runOnIdle { others = listOf("attic" to There.Nobody, "garden" to There.Some(2, false)) }
        row("At least 2 agents wait")
        phone.runOnIdle { others = listOf("attic" to There.Nobody, "garden" to There.Nobody) }
        row("Next: ada")
    }

    /** With nobody here the way begins at the other computer. */
    @Test fun whoWaitsOnlyElsewhereIsWorthTheWay() {
        others = listOf("garden" to There.Some(1, true))
        show(ada.rests())
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("Go through 1 on another computer").assertExists()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        assertEquals(listOf("garden" to Round.Mine()), goneTo)
    }

    /** The step would not go while a file is on its way, and a touch without a word looks like a fault. */
    @Test fun theHiveSaysWhyTheWayDoesNotBegin() {
        others = listOf("garden" to There.Some(1, true))
        held = setOf(RoundOverAll.OnItsWay(RoundOverAll.Held.FILES))
        show(ada.rests())
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("Your files are on their way").assertExists()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        assertEquals(emptyList<Any>(), goneTo)
        phone.runOnIdle { held = emptySet() }
        phone.onNodeWithText("Your files are on their way").assertDoesNotExist()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        assertEquals(listOf("garden" to Round.Mine()), goneTo)
    }

    @Test fun theWayFromTheHiveLosesNoWordsEither() {
        others = listOf("garden" to There.Some(1, true))
        isKept = false
        show(ada.rests())
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        phone.onNodeWithText("Your words will be lost: not saved").assertExists()
        assertEquals("the first touch only says it", emptyList<Any>(), goneTo)
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        assertEquals("a thumb that taps twice has not read it", emptyList<Any>(), goneTo)
        phone.onNodeWithContentDescription("Your words will be lost: not saved").assertExists()
        passes()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        assertEquals(1, goneTo.size)
    }

    /** Whoever has made room on the phone meanwhile loses nothing any more, and does not read it either. */
    @Test fun theWarningGoesWhenTheWordsAreSavedAfterAll() {
        fun warnings() = phone.onAllNodes(hasText("Your words will be lost: not saved")).fetchSemanticsNodes().size
        others = listOf("garden" to There.Some(1, true))
        isKept = false
        show(ada.rests())
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithTag("go-through").performClick()
        phone.waitForIdle()
        assertEquals(1, warnings())
        repeat(5) { passes() }
        assertEquals("they are not saved yet", 1, warnings())
        isKept = true
        repeat(5) { passes() }
        assertEquals("under the button of the hive", 0, warnings())
        assertEquals("nobody has gone anywhere", emptyList<Any>(), goneTo)
    }

    @Test fun norDoesItStayInTheRow() {
        others = listOf("garden" to There.Some(3, true))
        isKept = false
        show(ada)
        begins()
        presses("Later")
        row("Your words will be lost: not saved")
        isKept = true
        repeat(5) { passes() }
        row("Next computer: the garden")
        assertEquals("nobody has gone anywhere", emptyList<Any>(), goneTo)
        presses("Later")
        assertEquals(1, goneTo.size)
    }

    /** All rooms go with the computer, and not hers alone. */
    @Test fun wordsInAnotherTalkAreNotLostWithoutAWord() {
        others = listOf("garden" to There.Some(3, true))
        isKept = false
        show(ada)
        begins()
        presses("Later")
        row("Your words will be lost: not saved")
        assertEquals("the first touch only says it", emptyList<Any>(), goneTo)
        presses("Later")
        assertEquals(1, goneTo.size)
    }

    /** The line goes with the computer, and with it whatever is on its way. */
    @Test fun theNextComputerWaitsForWhatIsOnItsWay() {
        others = listOf("garden" to There.Some(3, true))
        show(ada)
        begins()
        passes()
        button().assertIsEnabled()
        phone.runOnIdle { held = setOf(RoundOverAll.OnItsWay(RoundOverAll.Held.ANSWER)) }
        row("Your answer is on its way")
        passes()
        button().assertIsNotEnabled().performClick()
        assertEquals(emptyList<Any>(), goneTo)
        phone.runOnIdle { held = emptySet() }
        row("Next computer: the garden")
        button().assertIsNotEnabled()
        presses("Later")
        assertEquals(1, goneTo.size)
    }

    /** Her card tells of it already, and the ear would hear the same thing twice. The eye finds it in both places, for the button is pale. */
    @Test fun theEarHearsOfHerAnswerFromHerCardAlone() {
        fun heard() = phone.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyAncestor(hasTestTag("round"))).fetchSemanticsNodes().size
        others = listOf("garden" to There.Some(3, true))
        show(ada.asksFor("make clean"))
        begins()
        until { count("talk") == 1 }
        passes()
        phone.runOnIdle { held = setOf(RoundOverAll.OnItsWay(RoundOverAll.Held.ANSWER, "eve")) }
        row("Your answer is on its way")
        assertEquals("no card here tells of the answer to another one", 1, heard())
        val answer = CompletableDeferred<Unit>()
        answers = answer
        allow().performClick()
        until { allowed.isNotEmpty() }
        phone.runOnIdle { held = setOf(RoundOverAll.OnItsWay(RoundOverAll.Held.ANSWER, "ada")) }
        row("Your answer is on its way")
        assertEquals("her card tells of hers", 0, heard())
        answer.complete(Unit)
        until { heard() == 1 }
        phone.runOnIdle { held = emptySet() }
        row("Next computer: the garden")
        assertEquals("and the way that is open again is said", 1, heard())
    }

    /** No note has them, so they are on the glass alone and would go with it. The first tap says so, and only a second one goes. */
    @Test fun wordsThatAreNowhereWrittenAreSaidFirst() {
        File(place.root, "talk").writeText("no folder")
        others = listOf("garden" to There.Some(3, true))
        show(ada)
        begins()
        // Written before she asked: while she does there is no field.
        phone.runOnIdle { rooms.getValue(ada.reach!!.agent!!).talk.draft = "half a sentence" }
        presses("Later")
        row("Your words will be lost: not saved")
        phone.onNode(hasText("What you wrote stays here", substring = true) and hasAnyAncestor(hasTestTag("round"))).assertDoesNotExist()
        assertEquals(emptyList<Any>(), goneTo)
        button().assertIsNotEnabled()
        presses("Later")
        assertEquals(1, goneTo.size)
    }

    /** Before that the others are asked once more, and one that is silent is named. */
    @Test fun thatThisWasAllIsSaidOnlyWhenEachComputerHasSaidSo() {
        others = listOf("garden" to There.Unknown)
        show(ada, bea)
        begins()
        next(ada.rests(), bea.rests())
        until { asked > 0 }
        row("Asking your other computers…")
        phone.runOnIdle { others = listOf("garden" to There.Silent) }
        row("Seen on 1 of 2 computers.", "the garden does not answer.")
        phone.runOnIdle { others = listOf("garden" to There.Nobody) }
        row("Nobody is waiting for your answer any more.")
        // Somebody can have finished there, and the round has not shown her.
        phone.onNodeWithText("You have seen them all.").assertDoesNotExist()
        assertEquals("nowhere to go", 0, count("round-goes"))
    }

    /** The person stands at her error, and nothing on the phone ends it. The hive counts her still. */
    @Test fun atAnErrorTheEndSpeaksOfAnswersAlone() {
        others = listOf("garden" to There.Nobody)
        show(failed, bea)
        begins()
        isAt("bea")
        next(failed, bea.rests())
        presses("Next")
        isAt("ada")
        row("Nobody is waiting for your answer any more.")
    }

    /** Behind her answer the others are asked, and the way may come back to one of them. */
    @Test fun sheIsTheLastOneOnlyWhenTheOthersHaveSaidSo() {
        others = listOf("garden" to There.Silent)
        show(ada, bea)
        begins()
        next(ada, bea.rests())
        for (there in listOf(There.Silent, There.Unknown, There.Perhaps, There.Unclear)) {
            phone.runOnIdle { others = listOf("garden" to there) }
            row("Somebody may still be waiting.")
        }
        phone.runOnIdle { others = listOf("garden" to There.Nobody) }
        row("She is the last one.")
    }

    /** The next computer can go from the row for a moment, for it does not answer. What is on its way does not begin anew for that. */
    @Test fun whatIsOnItsWayKeepsItsTimeWhileNoComputerComesNext() {
        others = listOf("garden" to There.Some(3, true))
        show(ada)
        begins()
        phone.runOnIdle { held = setOf(RoundOverAll.OnItsWay(RoundOverAll.Held.ANSWER)) }
        row("Your answer is on its way")
        repeat(20) { passes() }
        phone.runOnIdle { others = listOf("garden" to There.Silent) }
        passes()
        phone.runOnIdle { others = listOf("garden" to There.Some(3, true)) }
        row("Your answer is on its way")
        repeat(30) { passes() }
        row("Next computer: the garden")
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
