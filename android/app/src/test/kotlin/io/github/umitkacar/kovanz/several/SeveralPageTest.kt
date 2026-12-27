package io.github.umitkacar.kovanz.several

import android.Manifest
import android.content.ClipboardManager
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.brake.BrakeMemory
import io.github.umitkacar.kovanz.brake.BrakePlace
import io.github.umitkacar.kovanz.brake.BrakeRoom
import io.github.umitkacar.kovanz.brake.Braked
import io.github.umitkacar.kovanz.brake.toWriteTo
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.goesTo
import io.github.umitkacar.kovanz.hive.ComputerHive
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.hive.Look
import io.github.umitkacar.kovanz.hive.LookStore
import io.github.umitkacar.kovanz.hive.Written
import io.github.umitkacar.kovanz.hive.sessionsOf
import io.github.umitkacar.kovanz.isFocused
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.KeptRead
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.touch
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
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

/** The pages of a message to several, from the search to what became of it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class SeveralPageTest {
    /** Whoever rests has it at once, and for whoever works the computer keeps it. */
    private inner class Computer : TalkWay {
        val last = mutableMapOf<Int, String>()
        /** Of these no words come. */
        val lost = mutableSetOf<Int>()
        /** Her words come only when it is done. */
        var reads: CompletableDeferred<Unit>? = null
        val said = mutableListOf<Pair<Int, String>>()
        val lines = mutableSetOf<String>()
        val talks = mutableSetOf<String?>()
        val book = linkedMapOf<UUID, Kept>()
        /** She has it by now, so nothing can be taken back. */
        var isTyped = false
        val ids = mutableListOf<UUID>()
        val works = mutableSetOf<Int>()
        val refuses = mutableSetOf<Int>()
        /** Of these no answer comes. */
        val silent = mutableSetOf<Int>()
        /** For these the two clocks are too far apart. */
        val late = mutableSetOf<Int>()
        /** Behind each that it has taken. */
        var onTaken: () -> Unit = {}
        var hold: CompletableDeferred<Unit>? = null
        private fun number(agent: AgentId) = agent.pin.substringAfterLast('.').toInt()

        /** What she says to the message, [NEXT] between two words of hers. Empty: she has only got it. */
        val replies = mutableMapOf<Int, String>()
        /** Which word of hers the computer has cut. */
        val cut = mutableMapOf<Int, Int>()
        /** Between the message and their words somebody typed another one. */
        val shared = mutableSetOf<Int>()
        /** The page sorts them once, by what they had said when it looked first. */
        var speaks = false
        override suspend fun latest(agent: AgentId): TalkRead = number(agent).also { reads?.await() }.let { if (it in lost) TalkRead.Lost else TalkRead.Page(TalkPage("r", "c", listOf(TalkItem("i", 5, TalkItem.Who.AGENT, last[it] ?: "All is done.", false, null, null)) + repliesOf(it), false, null)) }
        private fun repliesOf(number: Int): List<TalkItem> {
            val id = ids.getOrNull(said.indexOfFirst { it.first == number }) ?: return emptyList()
            val words = replies[number] ?: return emptyList()
            val mine = listOf(TalkItem("me", 6, TalkItem.Who.ME, said.first { it.first == number }.second, false, null, id))
            if (words.isEmpty() || !speaks) return mine
            val typed = if (number in shared) listOf(TalkItem("typed", 6, TalkItem.Who.ME, "And the doors?", false, null, null)) else emptyList()
            return mine + typed + words.split(NEXT).mapIndexed { i, it -> TalkItem("reply-$i", 7L + i, TalkItem.Who.AGENT, it, isCut = cut[number] == i, null, null) }
        }
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = throw AssertionError("a call without keep")
        override suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?): SayResult {
            said += number(agent) to text
            ids += id
            lines += keep.line
            talks += keep.talk
            hold?.await()
            if (number(agent) in refuses) return SayResult.Changed
            if (number(agent) in silent) return SayResult.NoAnswer
            if (number(agent) in late) return SayResult.Clock
            onTaken()
            book[id] = if (number(agent) in works) Kept.Waits(Refusal.Why.WORKING, 1_797_808_249_282) else Kept.Sent
            return book.getValue(id).let { if (it == Kept.Sent) SayResult.Sent else SayResult.Taken(it) }
        }
        override suspend fun kept(): KeptRead = KeptRead.Rows(book.map { (id, kept) -> Kept.Row(id, AgentId("", ""), kept) })
        /** Its answer to a wish to have one back comes only then. */
        var letsGo: CompletableDeferred<Unit>? = null
        /** And no answer comes to it. */
        var letsNobodyGo = false
        override suspend fun dropSaid(id: UUID): DropResult { letsGo?.await(); if (letsNobodyGo) return DropResult.NO_ANSWER; if (isTyped) { book[id] = Kept.Sent; return DropResult.BEGUN }; book -= id; return DropResult.DROPPED }
    }

    @get:Rule(order = 0) val folder = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val computer = Computer()
    private val notes by lazy { TalkMemory(File(folder.root, "talk")) }
    private val ways = ComputerWays { Reply.read(404, "{\"version\":2,\"error\":\"not_found\"}".toByteArray()) }
    private val several by lazy { place() }
    private fun place() = SeveralMemory(notes).let { memory -> SeveralPlace(SeveralRoom(computer, memory), memory, computer, MainScope()) { TalkRoom.isInDoubt(it, notes) } }
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun room(agent: AgentId) = rooms.getOrPut(agent) { HerRoom(TalkRoom(agent, ways, notes, fileWay = ways, pauseMs = 1), ways, MainScope()) }
    private val panes = listOf(Written(1, "web-shop"), Written(2, "web-api", "working"), Written(3, "web-docs"), Written(4, "web-tests", "blocked"), Written(5, "courier"), Written(6, "logs", agent = false))
    private fun hive(panes: List<Written> = this.panes, change: (Pane) -> Pane = { it }) = HiveReading().read(sessionsOf("garden" to panes).map { it.copy(panes = it.panes.map(change)) }, 1)
    private var reading by mutableStateOf(HiveReading())
    private var owner by mutableStateOf<(((Boolean) -> Unit) -> Unit)?>(null)
    private var brake: BrakePlace? = null
    /** The report on a stop of all that is over: how each of them ended, and null for whom nobody knows it. */
    private fun report(ends: Map<String, Braked.End?>) = Braked(77, ends.map { (name, end) ->
        val (session, pane) = hive().sessions.flatMap { session -> session.panes.map { session to it } }.single { (_, pane) -> pane.name == name }
        Braked.One(pane.reach?.agent, session.id, pane.id, name, end)
    }, isOver = true, isSeen = true)
    private fun showsReport(ends: Map<String, Braked.End?>) {
        val memory = BrakeMemory(TalkMemory(File(folder.root, "brake")))
        assertTrue(memory.save(report(ends)))
        brake = BrakePlace(BrakeRoom(ways, ways, ways, { reading.sessions }, memory), TaskRoom(ways, pauseMs = 1), MainScope())
        show()
        press("braked")
    }

    private fun show(first: HiveReading = hive()) {
        computer.works += 2
        reading = first
        LookStore(phone.activity).look = Look.LIST
        phone.setContent { HiveTheme { ComputerHive(reading, HiveStory().read(reading.sessions, 0), null, "test-host", ::room, {}, {}, several = several, asksOwner = owner, brake = brake) } }
        phone.waitForIdle()
    }
    private fun press(tag: String) { phone.onNodeWithTag(tag).performClick(); phone.waitForIdle() }
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    /** Longer than a question has to stand before it is answered. */
    private fun waits() { phone.mainClock.advanceTimeBy(700); phone.waitForIdle() }
    private fun line(name: String) = phone.onNode(hasTestTag("person") and hasText(name))
    /** After the moment in which the place is empty between two sentences. */
    private fun heard(tag: String): String { phone.mainClock.advanceTimeBy(200); phone.waitForIdle(); return stands(tag) }
    private fun stands(tag: String) = phone.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single().orEmpty()
    private fun chooses(query: String = "web") {
        press("finds")
        phone.onNodeWithTag("wanted").performTextInput(query)
        phone.waitForIdle()
        press("way-to-several")
    }
    private fun writes(words: String = TEXT) { press("write"); phone.onNodeWithTag("words").performTextInput(words); phone.waitForIdle() }

    @Test fun fromTheSearchToEachOfThem() {
        show()
        press("finds")
        phone.onNodeWithTag("wanted").performTextInput("web")
        phone.waitForIdle()
        phone.onNodeWithTag("way-to-several").assertTextContains("Write to these · 3")
        press("way-to-several")
        assertEquals("whoever was found, and no other", 4, count("person"))
        listOf("web-shop", "web-api", "web-docs").forEach { line(it).assertIsOn() }
        line("web-tests").assertIsOff().assertIsNotEnabled().assertTextContains("Waits for your answer, so she cannot get it")
        line("web-api").assertTextContains("Gets it if she is ready within two hours")
        line("web-shop").assertTextContains("All is done.")
        line("web-shop").assertTextContains("Can take it now")
        writes()
        press("once-more")
        assertEquals("nothing goes from the page for writing", 0, computer.said.size)
        phone.onNodeWithTag("all-words").assertTextContains(TEXT)
        assertEquals(3, count("name"))
        phone.onNodeWithTag("send-to-all").assertTextContains("Send to 3 agents").assertIsNotEnabled()
        waits()
        press("send-to-all")
        phone.waitForIdle()
        assertEquals("whoever works comes first", listOf(2 to TEXT, 1 to TEXT, 3 to TEXT), computer.said)
        assertTrue(computer.lines.single(), Regex("\\[Written at .+ to several agents at once]").matches(computer.lines.single()))
        assertEquals("for the talk whose words stood there", setOf<String?>("r"), computer.talks)
        assertEquals("the words of the last one do not stand in the next", "", several.draft)
    }

    /** Only whom the computer called stopped has a tick. Whoever is not known or works again stands there, and whoever rested does not. */
    @Test fun theReportOfTheBrakeLeadsToThoseWhoWereStopped() {
        computer.works += 3
        showsReport(mapOf("web-shop" to Braked.End.STOPPED, "web-docs" to Braked.End.STOPPED, "web-api" to Braked.End.STOPPED, "courier" to null, "web-tests" to Braked.End.RESTS))
        phone.onNodeWithTag("to-the-stopped").assertTextContains("Write to those who were stopped").assertIsNotEnabled()
        waits()
        press("to-the-stopped")
        assertEquals(4, count("person"))
        line("web-shop").assertIsOn()
        line("web-docs").assertIsOn()
        line("courier").assertIsOff().assertIsEnabled()
        line("web-api").assertIsOff().assertIsEnabled()
        writes()
        press("once-more")
        assertEquals("their words stand there before anything goes", 2, count("name"))
        waits()
        assertEquals("nothing goes by itself", 0, computer.said.size)
        press("send-to-all")
        phone.waitForIdle()
        assertEquals(setOf(1 to TEXT, 3 to TEXT), computer.said.toSet())
        back()
        assertEquals("one of them still waits, so no second one begins", 1 to 0, count("brake-page") to count("to-the-stopped"))
    }

    @Test fun backLeadsToTheReportAgain() {
        showsReport(mapOf("web-shop" to Braked.End.STOPPED, "web-api" to Braked.End.STOPPED))
        waits()
        press("to-the-stopped")
        assertEquals(0, count("brake-page"))
        back()
        assertEquals(1 to 0, count("brake-page") to count("several"))
        back()
        assertEquals(0, count("brake-page"))
    }

    /** To one alone her own page leads. Whoever cannot get it does not count, and nobody is taken for stopped whom the computer did not call so. */
    @Test fun withFewerThanTwoThereIsNoWay() {
        val stopped = Braked.End.STOPPED
        val now = hive().sessions
        fun ticked(vararg ends: Pair<String, Braked.End?>) = report(mapOf(*ends)).toWriteTo(now)?.second?.size
        assertEquals(2, ticked("web-shop" to stopped, "web-docs" to stopped))
        assertEquals("one works again", 1, ticked("web-shop" to stopped, "web-api" to stopped))
        assertEquals(null, ticked("web-shop" to stopped))
        assertEquals("one waits for an answer", null, ticked("web-shop" to stopped, "web-tests" to stopped))
        assertEquals("nobody knows it of two", null, ticked("web-shop" to stopped, "web-api" to null, "web-docs" to null))
        for (end in Braked.End.entries - stopped) assertEquals("$end", null, ticked("web-shop" to stopped, "web-api" to end))
        assertEquals("they have ended", null, report(mapOf("web-shop" to stopped, "web-api" to stopped)).toWriteTo(emptyList()))
    }

    /** The line is gone: the report stands there without the button. */
    @Test fun withoutALineTheReportHasNoWay() {
        showsReport(mapOf("web-shop" to Braked.End.STOPPED, "web-api" to Braked.End.STOPPED))
        assertEquals(1, count("to-the-stopped"))
        phone.runOnUiThread { reading = reading.lost() }
        phone.waitForIdle()
        assertEquals(1 to 0, count("brake-page") to count("to-the-stopped"))
    }

    /** Fewer than six panes have no search, and most people have two to five agents. */
    @Test fun aSmallHiveHasTheWayInItsBar() {
        show(hive(listOf(Written(1, "web-shop"), Written(2, "web-api", "working"), Written(3, "zsh", agent = false))))
        assertEquals("there is no search", 0 to 1, count("finds") to count("writes-to-several"))
        phone.onNodeWithTag("writes-to-several").assertContentDescriptionEquals("Write to several").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        press("writes-to-several")
        assertEquals("both agents and no shell", 2, count("person"))
        listOf("web-shop", "web-api").forEach { line(it).assertIsOn() }
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        phone.waitForIdle()
        assertEquals(listOf(2 to TEXT, 1 to TEXT), computer.said)
    }

    /** It needs two who can get one. Then it stays, or the words beside it would move whenever one of them asks something. */
    @Test fun theWayInTheBarComesWithTheSecondOneAndStays() {
        val asks = hive(listOf(Written(1, "web-shop"), Written(4, "web-tests", "blocked")))
        val both = hive(listOf(Written(1, "web-shop"), Written(4, "web-tests")))
        fun ways(now: HiveReading): Int { phone.runOnIdle { reading = now }; phone.waitForIdle(); return count("writes-to-several") }
        show(asks)
        assertEquals("one alone has her own page", 0, count("writes-to-several"))
        assertEquals("an older computer keeps nothing", 0, ways(hive(listOf(Written(1, "web-shop"), Written(4, "web-tests"))) { it.copy(reach = it.reach?.copy(keeps = false)) }))
        assertEquals(1, ways(both))
        assertEquals("it stays", 1, ways(asks))
        assertEquals("nobody can get one", 0, ways(hive(listOf(Written(1, "web-shop", "blocked"), Written(4, "web-tests", "blocked")))))
        assertEquals("one agent in two sessions is one", 0, ways(HiveReading().read(sessionsOf("garden" to listOf(Written(1, "web-shop")), "orchard" to listOf(Written(1, "web-shop"))), 1)))
        ways(both)
        assertEquals("nobody knows who is there", 0, ways(both.lost()))
        assertEquals("nobody else is left", 0, ways(hive(listOf(Written(1, "web-shop")))))
        ways(both)
        press("writes-to-several")
        back()
        assertEquals("the way back leads to the hive", 1, count("writes-to-several"))
        assertEquals("with a search it is there", 0, ways(hive()))
        assertEquals(1, count("finds"))
        assertEquals("and the search stays", 0 to 1, ways(both) to count("finds"))
    }

    /** What is on its way stands above the hive, and leads to its own page. */
    @Test fun whileOneIsOnItsWayTheBarHasNoWay() {
        show(hive(listOf(Written(1, "web-shop"), Written(3, "web-docs"))))
        computer.hold = CompletableDeferred()
        press("writes-to-several")
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        back()
        assertEquals(1 to 0, count("to-several") to count("writes-to-several"))
        phone.runOnIdle { computer.hold!!.complete(Unit) }
        phone.waitForIdle()
    }

    @Test fun aQuestionStandsThereWholeAndIsNotTicked() {
        computer.last[1] = "Two ways are left. Which one do you want?\n\n- the first\n- the second"
        show()
        chooses()
        line("web-shop").assertIsOff().assertIsEnabled().assertTextContains("Her last message may have a question in it").assertTextContains("Two ways are left. Which one do you want?")
        phone.onNodeWithTag("write").assertTextContains("Write to 2 agents")
        line("web-shop").performClick()
        phone.waitForIdle()
        line("web-shop").assertIsOn()
        phone.onNodeWithTag("write").assertTextContains("Write to 3 agents")
        press("untick")
        phone.onNodeWithTag("write").assertIsNotEnabled()
    }

    @Test fun someWordsGoNowhere() {
        show()
        chooses()
        press("write")
        phone.onNodeWithTag("once-more").assertIsNotEnabled()
        assertEquals("an empty field needs no reason", 0, count("why-not"))
        phone.onNodeWithTag("words").performTextInput("yes, do it")
        phone.waitForIdle()
        phone.onNodeWithTag("why-not").assertTextContains("A text this short can be taken for an answer. Write at least four words.")
        phone.onNodeWithTag("once-more").assertIsNotEnabled()
        phone.onNodeWithTag("words").performTextInput(" now for all of us")
        phone.waitForIdle()
        phone.onNodeWithTag("once-more").assertIsEnabled()
    }

    /** Neither an older computer nor an old reading leads there. */
    @Test fun withoutAComputerThatKeepsThereIsNoWay() {
        show(hive { it.copy(reach = it.reach?.copy(keeps = false)) })
        press("finds")
        assertEquals(0, count("way-to-several"))
        phone.runOnIdle { reading = hive() }
        phone.waitForIdle()
        assertEquals(1, count("way-to-several"))
        phone.runOnIdle { reading = reading.lost() }
        phone.waitForIdle()
        assertEquals("nobody knows who is there", 0, count("way-to-several"))
    }

    @Test fun whoeverLosesHerTickStaysThereWithTheReason() {
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        phone.onNodeWithTag("send-to-all").assertIsEnabled()
        phone.runOnIdle { reading = hive(panes.map { if (it.id == 3) Written(3, "web-docs", "blocked") else it }) }
        phone.waitForIdle()
        phone.onNode(hasTestTag("name") and hasText("web-docs")).assertTextContains("Waits for your answer, so she cannot get it")
        phone.onNodeWithTag("send-to-all").assertTextContains("Send to 2 agents").assertIsNotEnabled()
        assertEquals("No longer ticked: web-docs", heard("lost"))
        waits()
        press("send-to-all")
        assertEquals(listOf(2, 1), computer.said.map { it.first })
    }

    @Test fun theLockAsksBeforeItGoes() {
        var answer: ((Boolean) -> Unit)? = null
        owner = { answer = it }
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        assertEquals("nothing goes before the answer", 0, computer.said.size)
        phone.onNodeWithTag("send-to-all").assertIsNotEnabled()
        phone.runOnIdle { answer!!(false) }
        phone.waitForIdle()
        assertEquals("a no sends nothing", 0, computer.said.size)
        press("send-to-all")
        phone.runOnIdle { answer!!(true) }
        phone.waitForIdle()
        assertEquals(3, computer.said.size)
    }

    /** The yes of the lock is for those whom the person has seen. */
    @Test fun whoeverIsLostBeforeTheAnswerOfTheLockHoldsItBack() {
        var answer: ((Boolean) -> Unit)? = null
        owner = { answer = it }
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        phone.runOnIdle { reading = hive(panes.map { if (it.id == 3) Written(3, "web-docs", "blocked") else it }) }
        phone.waitForIdle()
        phone.runOnIdle { answer!!(true) }
        phone.waitForIdle()
        assertEquals("she would be left out without a word", 0, computer.said.size)
        assertEquals("and the phone could write it down", 1 to 0, count("once") to count("not-kept"))
        waits()
        phone.onNodeWithTag("send-to-all").assertTextContains("Send to 2 agents")
        press("send-to-all")
        phone.runOnIdle { reading = reading.lost() }
        phone.waitForIdle()
        phone.runOnIdle { answer!!(true) }
        phone.waitForIdle()
        assertEquals("nobody knows who is there", 0, computer.said.size)
    }

    /** She is free again, and the page says why she lost the tick all the same. */
    @Test fun theReasonIsNotAQuestionThatNobodyAsked() {
        show()
        chooses()
        writes()
        press("once-more")
        phone.runOnIdle { reading = hive(panes.map { if (it.id == 3) Written(3, "web-docs", "blocked") else it }) }
        phone.waitForIdle()
        phone.runOnIdle { reading = hive() }
        phone.waitForIdle()
        phone.onNode(hasTestTag("name") and hasText("web-docs")).assertTextContains("Waits for your answer, so she cannot get it")
    }

    /** Between two readings she has gone on, and may have asked something. */
    @Test fun nothingGoesBeforeHerNewWordsAreRead() {
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        phone.onNodeWithTag("send-to-all").assertIsEnabled()
        val hold = CompletableDeferred<Unit>()
        computer.reads = hold
        computer.last[1] = "Shall I delete it?"
        phone.runOnIdle { reading = hive(panes.map { if (it.id == 1) Written(1, "web-shop", "done") else it }) }
        waits()
        phone.onNodeWithTag("send-to-all").assertIsNotEnabled()
        phone.onNode(hasTestTag("name") and hasText("web-shop")).assertTextContains("Her last words are being read…")
        phone.runOnIdle { hold.complete(Unit) }
        waits()
        phone.onNode(hasTestTag("name") and hasText("web-shop")).assertTextContains("Her last message may have a question in it")
        waits()
        phone.onNodeWithTag("send-to-all").assertTextContains("Send to 2 agents").assertIsEnabled()
    }

    /** "Shall I go on." is ticked by itself. So the yes must not be one for names alone. */
    @Test fun theLastPageShowsWhatEachHasSaid() {
        computer.last[1] = "All tests are green.\n\nShall I go on."
        computer.last[2] = "Which one do you want?\n\n- the first\n- the second"
        show()
        chooses()
        line("web-api").performClick()
        writes()
        press("once-more")
        fun said(name: String) = phone.onNode(hasTestTag("name") and hasText(name))
        said("web-shop").assertTextContains("Shall I go on.")
        said("web-api").assertTextContains("Which one do you want?")
        said("web-docs").assertTextContains("All is done.")
        assertEquals("a name and her words are one stop", 0, count("last-sentence"))
    }

    /** What she asks stands at the end. */
    @Test fun aLongLastSentenceLosesItsBeginning() {
        val long = "I have moved the old files into another folder and written a list of them, " + "with the day of each, ".repeat(8) + "so shall I go on."
        computer.last[1] = long
        show()
        chooses()
        writes()
        press("once-more")
        phone.onNode(hasTestTag("name") and hasText("web-shop")).assertTextContains(long)
        val layouts = mutableListOf<TextLayoutResult>()
        phone.onNode(hasTestTag("last-sentence") and hasText(long), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals(1 to TextOverflow.StartEllipsis, layouts.single().run { lineCount to layoutInput.overflow })
    }

    @Test fun wordsThatCouldNotBeReadAreSaidToBeUnread() {
        computer.lost += 1
        show()
        chooses()
        line("web-shop").performClick()
        writes()
        press("once-more")
        phone.onNode(hasTestTag("name") and hasText("web-shop")).assertTextContains("Her last words could not be read")
    }

    /** Without a mark nobody notices that it is a question, but whoever is about to press has read other words. */
    @Test fun newWordsBeginTheMomentAnew() {
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        phone.onNodeWithTag("send-to-all").assertIsEnabled()
        phone.mainClock.autoAdvance = false
        saysSomethingNew()
        val isThere = { phone.onAllNodes(hasTestTag("name") and hasText("Shall I delete it.")).fetchSemanticsNodes().isNotEmpty() }
        var frames = 0
        while (!isThere() && frames++ < 200) phone.mainClock.advanceTimeByFrame()
        assertTrue(isThere())
        phone.onNodeWithTag("send-to-all").assertIsNotEnabled()
        phone.mainClock.autoAdvance = true
        waits()
        phone.onNodeWithTag("send-to-all").assertTextContains("Send to 3 agents").assertIsEnabled()
    }

    @Test fun theYesOfTheLockIsForTheWordsThatStoodThere() {
        var answer: ((Boolean) -> Unit)? = null
        owner = { answer = it }
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        saysSomethingNew()
        repeat(3) { waits() }
        phone.onNode(hasTestTag("name") and hasText("web-shop")).assertTextContains("Shall I delete it.")
        phone.runOnIdle { answer!!(true) }
        phone.waitForIdle()
        assertEquals("the yes was for the words before", 0, computer.said.size)
        press("send-to-all")
        phone.runOnIdle { answer!!(true) }
        phone.waitForIdle()
        assertEquals(3, computer.said.size)
    }
    private fun saysSomethingNew() {
        computer.last[1] = "Shall I delete it."
        phone.runOnIdle { reading = hive(panes.map { if (it.id == 1) Written(1, "web-shop", "done") else it }) }
    }

    /** Another app's window can hide who gets it. */
    @Test fun aCoveredPageSendsNothing() {
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        for (flag in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) {
            phone.touch(phone.onNodeWithTag("send-to-all"), flag)
            assertEquals("nothing was sent", emptyList<Pair<Int, String>>(), computer.said)
            phone.onNodeWithTag("covered").assertExists()
        }
        phone.touch(phone.onNodeWithTag("send-to-all"), 0)
        assertEquals(3, computer.said.size)
    }

    /** It begins the turns of those whose names stand above it. */
    @Test fun aCoveredPageSendsNothingToTheRest() {
        computer.hold = CompletableDeferred()
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        phone.runOnIdle { several.leavesTheFront(); computer.hold!!.complete(Unit) }
        phone.waitForIdle() // The button for the rest comes with the answer, and has to stand a moment behind that.
        waits()
        assertEquals(1, computer.said.size)
        phone.touch(phone.onNodeWithTag("rest"), MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertEquals("the rest still waits for a touch", 1, computer.said.size)
        phone.onNodeWithTag("covered").assertExists()
        phone.touch(phone.onNodeWithTag("rest"), 0)
        assertEquals(3, computer.said.size)
    }

    /** From Android 12 on the windows of other apps go away. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun noOtherAppDrawsOverTheLastPage() {
        shadowOf(phone.activity.application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        fun hides() = phone.activity.window.attributes.let { it.javaClass.getField("privateFlags").getInt(it) } and 0x00080000 != 0
        show()
        chooses()
        writes()
        assertFalse("nothing is agreed to where the person writes", hides())
        press("once-more")
        assertTrue(hides())
        back()
        assertFalse(hides())
    }

    /** The lock takes seconds, and she may be done with something by then. */
    @Test fun theYesOfTheLockWaitsForHerNewWordsToo() {
        var answer: ((Boolean) -> Unit)? = null
        owner = { answer = it }
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        val hold = CompletableDeferred<Unit>()
        computer.reads = hold
        computer.last[1] = "Shall I delete it?"
        phone.runOnIdle { reading = hive(panes.map { if (it.id == 1) Written(1, "web-shop", "done") else it }) }
        waits()
        phone.runOnIdle { answer!!(true) }
        phone.waitForIdle()
        assertEquals("nobody has seen what she says now", 0, computer.said.size)
        phone.runOnIdle { hold.complete(Unit) }
        waits()
        assertEquals(1, count("once"))
        phone.onNodeWithTag("send-to-all").assertTextContains("Send to 2 agents")
    }

    @Test fun whatBecameOfItIsSeenAndHeardTwice() {
        val holds = List(2) { CompletableDeferred<Unit>() }
        computer.hold = holds[0]
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        assertEquals("the place for it is there before there is a word", "", heard("heard"))
        press("send-to-all")
        assertEquals("Sending to 3 agents. Keep the app open.", heard("heard"))
        phone.onNodeWithTag("card").assertExists()
        assertTrue("many phones go dark after half a minute", phone.activity.window.decorView.let(::isLit))
        phone.runOnIdle { computer.hold = holds[1]; holds[0].complete(Unit) }
        phone.waitForIdle()
        assertEquals("the first has answered", 2, computer.said.size)
        assertEquals("not with each answer", "Sending to 3 agents. Keep the app open.", heard("heard"))
        phone.runOnIdle { holds[1].complete(Unit) }
        phone.waitForIdle()
        val end = heard("heard")
        assertTrue(end, end.startsWith("2 have it. 1 waits at the computer, until ") && end.endsWith(" You can leave the app now."))
        assertFalse(phone.activity.window.decorView.let(::isLit))
        phone.onNode(hasTestTag("one") and hasText("web-shop")).assertTextContains("Has it")
        waits()
        press("take-back")
        phone.onNode(hasTestTag("one") and hasText("web-api")).assertTextContains("Taken back")
        assertEquals("a press of the person has a word of its own", "2 have it. 1 was taken back. You can leave the app now.", heard("heard"))
        phone.mainClock.advanceTimeBy(6_000)
        phone.waitForIdle()
        assertEquals("an old number is not found later", "", heard("heard"))
        back()
        assertEquals("it stands at the head of the search too", 1, count("to-several"))
        press("to-several")
        waits()
        press("put-away")
        assertEquals(0 to 0, count("to-several") to count("several"))
    }

    /** The computer is asked for one after the other, and each call needs the app in front. */
    @Test fun whileItTakesBackTheAppHasToStayOpen() {
        val answer = CompletableDeferred<Unit>()
        computer.letsGo = answer
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        repeat(2) { waits() }
        fun says(words: String) = phone.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().size
        fun leaves() = says("You can leave the app now.") to says("Keep the app open.")
        assertEquals("what waits there needs no phone", 1 to 0, leaves())
        press("take-back")
        assertTrue("or this shows nothing", several.room.isTakingBack)
        assertEquals("whoever is not asked for would get it", 0 to 1, leaves())
        assertTrue("many phones go dark after half a minute", isLit(phone.activity.window.decorView))
        phone.runOnIdle { answer.complete(Unit) }
        phone.waitForIdle()
        assertFalse(several.room.isTakingBack)
        assertEquals(1 to 0, leaves())
        assertFalse(isLit(phone.activity.window.decorView))
    }

    /** The phone asks again by itself with each look, and only while the app is open. */
    @Test fun asLongAsAWishHasNoAnswerTheAppHasToStayOpen() {
        computer.letsNobodyGo = true
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        repeat(2) { waits() }
        press("take-back")
        fun says(words: String) = phone.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().size
        fun leaves() = says("You can leave the app now.") to says("Keep the app open.")
        assertFalse(several.room.isTakingBack)
        assertEquals("or this shows nothing", 1, count("not-back"))
        assertEquals("whoever leaves now leaves the wish", 0 to 1, leaves())
        assertFalse("that can take long", isLit(phone.activity.window.decorView))
        phone.runOnIdle { computer.letsNobodyGo = false }
        // The next look comes within some seconds.
        phone.mainClock.advanceTimeBy(6_000)
        phone.waitForIdle()
        assertEquals(1 to 0, leaves())
    }

    /** Whoever ends the app now ends the wish with it. */
    @Test fun aWishThatThePhoneCannotSaveIsSaid() {
        computer.letsNobodyGo = true
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        repeat(2) { waits() }
        val inTheWay = File(folder.root, "talk/several.beside.next").also { assertTrue(it.mkdir()) }
        assertEquals("nothing is wanted yet", 0, count("not-written"))
        press("take-back")
        val words = "This phone cannot save that it is to be taken back. If the app ends before it can, the message may still arrive."
        phone.onNodeWithTag("not-written").assertTextContains(words)
        assertTrue(heard("heard"), heard("heard").endsWith(words))
        assertTrue(inTheWay.delete())
        // The next look comes within some seconds.
        phone.mainClock.advanceTimeBy(6_000)
        phone.waitForIdle()
        assertEquals("it is written, and the computer is still silent", 0 to 1, count("not-written") to phone.onAllNodesWithText("Keep the app open.", useUnmergedTree = true).fetchSemanticsNodes().size)
    }
    private fun isLit(view: View): Boolean = view.keepScreenOn || view is ViewGroup && (0 until view.childCount).any { isLit(view.getChildAt(it)) }

    @Test fun oneStepBackIsOnePageBack() {
        show()
        chooses()
        writes()
        press("once-more")
        assertEquals(1, count("once"))
        back()
        phone.onNodeWithTag("words").assertExists()
        back()
        assertEquals(1, count("choose"))
        back()
        assertEquals("the search is as it was", 1 to 0, count("wanted") to count("several"))
        assertEquals(TEXT, several.draft)
    }

    /** A row leads to her page. It does not move away under a finger because an answer came. */
    @Test fun noRowMovesWithAnAnswer() {
        val hold = CompletableDeferred<Unit>()
        computer.hold = hold
        computer.refuses += 3
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        assertEquals("in the order of the calls", listOf("web-api", "web-shop", "web-docs"), names())
        phone.onNode(hasTestTag("one") and hasText("web-shop")).assertHasNoClickAction()
        phone.runOnIdle { hold.complete(Unit) }
        phone.waitForIdle()
        val end = listOf("web-docs", "web-api", "web-shop")
        assertEquals("whoever did not get it comes first", end, names())
        phone.onNode(hasTestTag("one") and hasText("web-shop")).assertHasNoClickAction()
        waits()
        phone.onNode(hasTestTag("one") and hasText("web-shop")).assertHasClickAction()
        press("take-back")
        phone.onNode(hasTestTag("one") and hasText("web-api")).assertTextContains("Taken back")
        assertEquals(end, names())
    }
    private fun names() = phone.onAllNodesWithTag("one").fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.Text].first().text }

    /** A look at the hive behind all words. Whoever rests now has worked in between, and the computer names a new end. */
    private fun after(vararg states: Pair<Int, String>) = hive(panes.map { one -> Written(one.id, one.name, (states.toMap()[one.id] ?: one.state).let { if (it == "idle") "done" else it }, agent = one.agent) }) { if (it.state == Pane.State.DONE) it.copy(reach = it.reach?.copy(doneMs = 1_000)) else it }
        .let { HiveReading().read(it.sessions, 1, inbox = Inbox(emptyList(), emptyList(), true, 1_000)) }
    private fun sends(after: HiveReading, words: String = TEXT, /** Else web-api works, and it waits for her. */ allGetIt: Boolean = false) {
        show()
        if (allGetIt) computer.works.clear()
        chooses()
        writes(words)
        press("once-more")
        waits()
        press("send-to-all")
        // They change only behind the message, or they would not get it.
        phone.runOnIdle { computer.speaks = true; reading = after }
        repeat(4) { waits() }
    }
    private fun one(name: String) = phone.onNode(hasTestTag("one") and hasText(name))

    @Test fun whatTheyHaveSaidStandsUnderTheirNames() {
        computer.replies[1] = "All is green."
        computer.replies[3] = (1..12).joinToString("\n") { "Step $it is done." } + "\nShall I go on?"
        sends(after())
        one("web-shop").assertTextContains("Answered")
        phone.onNodeWithTag("answered").assertTextContains("2 of 3 have answered.")
        assertEquals("half a sentence of whoever was stopped looks like a whole one", 1, count("what-answered-means"))
        assertEquals("words to read come before whoever still waits", listOf("web-shop", "web-docs"), names().take(2))
        phone.onNodeWithText("All is green.").assertExists()
        phone.onNodeWithTag("became").performScrollToNode(hasTestTag("her-question"))
        phone.onNodeWithTag("her-question").assertTextContains("Shall I go on?")
        phone.onNodeWithTag("became").performScrollToNode(hasTestTag("all-of-it"))
        assertEquals("the button stands under the words", left("There may be a question in it"), left("Show all of it"))
        press("all-of-it")
        phone.onNodeWithText("Show less").assertExists()
        assertEquals("all of it stands there, and the question in its place", 0, count("her-question"))
        assertEquals("nothing is sent from here", 3, computer.said.size)
    }

    private fun left(words: String) = phone.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x

    /** The phone has not kept it. What comes above the rows is seen, also when these change their order and fill more than the page. */
    @Test fun whatIAskedStandsAboveTheirNames() {
        computer.replies[2] = ""
        for (one in listOf(1, 3)) computer.replies[one] = (1..12).joinToString("\n") { "Step $it is done." }
        sends(after(2 to "idle"), allGetIt = true)
        assertEquals(null, several.room.message!!.text)
        phone.onNodeWithTag("asked-words").assertIsDisplayed()
        phone.onNodeWithTag("asked-words").assertTextContains(TEXT)
        phone.onNodeWithText("Your message · ", substring = true).assertIsDisplayed()
        assertEquals("whoever has said nothing went down", "web-shop", names().first())
        assertEquals("it is short", 0, count("all-i-asked"))
        assertEquals("nothing of it is on the disk", emptyList<String>(), folder.root.walk().filter { it.isFile && TEXT in it.readText() }.map { it.name }.toList())
    }

    @Test fun ofALongMessageTwoLinesStandThere() {
        computer.replies[1] = "All is green."
        sends(after(), words = (1..9).joinToString("\n") { "Point $it." }, allGetIt = true)
        press("all-i-asked")
        phone.onNodeWithText("Show less").assertExists()
    }

    /** As long as somebody waits for it the message stands below them, and else nowhere where no talk has it. */
    @Test fun whatIAskedStandsThereOnce() {
        computer.replies[1] = "All is green."
        sends(after())
        assertEquals(0, count("what-i-asked"))
        phone.onNodeWithTag("became").performScrollToNode(hasTestTag("all-words"))
    }
    @Test fun whereNoTalkHasItNothingStandsThere() {
        sends(after(), allGetIt = true)
        assertEquals(1 to 0, count("became") to count("what-i-asked"))
    }

    @Test fun aRowThatLeadsToHerHasTheArrow() {
        sends(after().let { it.copy(sessions = it.sessions.map { one -> one.copy(panes = one.panes.filter { pane -> pane.name != "web-docs" }) }) }, allGetIt = true)
        assertEquals(2, phone.onAllNodesWithTag("leads", useUnmergedTree = true).fetchSemanticsNodes().size)
        one("An agent that has ended").assertHasNoClickAction()
        one("web-shop").assertHasClickAction()
    }

    @Test fun wordsBehindAnotherMessageAreNotCalledHerAnswer() {
        computer.shared += 1
        computer.replies[1] = "All is green."
        sends(after())
        one("web-shop").assertTextContains("Another message came before these words. They may belong to that one.")
        phone.onNodeWithTag("answered").assertTextContains("0 of 3 have answered.")
        phone.onNodeWithText("All is green.").assertExists()
    }

    @Test fun anOldReadingSaysSoAndKnowsOfNobodyAtWork() {
        computer.replies[3] = "I look."
        val works = after(3 to "working")
        sends(works)
        phone.onNodeWithTag("answered").assertTextContains("0 of 3 have answered.\n1 is at work.")
        assertEquals(0, count("old"))
        phone.runOnIdle { reading = works.lost() }
        repeat(2) { waits() }
        assertEquals(1, count("old"))
        phone.onNodeWithTag("answered").assertTextContains("0 of 3 have answered.")
        one("web-docs").assertTextContains("So far she wrote:")
    }

    /** With her state the lines of a row change, and so does the card above them all in large letters. */
    @Test fun noRowLeadsAnywhereWhileOneOfThemChanges() {
        computer.replies[3] = "I look."
        sends(after(3 to "working"))
        one("web-shop").assertHasClickAction()
        phone.runOnIdle { reading = after() }
        var steps = 0
        while (steps++ < 30 && phone.onAllNodes(hasTestTag("one") and hasText("Answered")).fetchSemanticsNodes().isEmpty()) { phone.mainClock.advanceTimeBy(100); phone.waitForIdle() }
        one("web-docs").assertTextContains("Answered")
        one("web-shop").assertHasNoClickAction()
        waits()
        one("web-shop").assertHasClickAction()
    }

    /** All of them stand in one row of the list. */
    @Test fun ofALongTurnTheLastWordsStandThere() {
        computer.replies[1] = (1..12).joinToString(NEXT) { "Part $it." }
        sends(after())
        press("all-of-it")
        assertEquals(1, count("more-in-her-talk"))
        assertEquals(listOf(0, 1, 1), listOf(2, 3, 12).map { phone.onAllNodesWithText("Part $it.").fetchSemanticsNodes().size })
    }

    /** "Show all of it" would be untrue without it. It stands below the words that go on at the computer, and below no others. */
    @Test fun wordsThatTheComputerHasCutSayThatTheyGoOnThere() {
        computer.replies[1] = "Part one.${NEXT}Part two."
        computer.cut[1] = 0
        sends(after())
        press("all-of-it")
        val lines = phone.onAllNodesWithText("Part ", substring = true).fetchSemanticsNodes() + phone.onAllNodesWithText("The rest is too long for the phone. It is on the computer.").fetchSemanticsNodes()
        assertEquals("below the first one alone", listOf("Part one.", "The rest is too long for the phone. It is on the computer.", "Part two."), lines.sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.Text].single().text })
    }

    @Test fun anAddressIsNoQuestion() {
        computer.replies[1] = (1..12).joinToString("\n") { "Step $it is done." } + "\nhttps://example.org/?page=2"
        sends(after())
        assertEquals(1 to 0, count("all-of-it") to count("her-question"))
    }

    /** Never "done", and no sign that looks like it. */
    @Test fun whoeverAsksOrWorksHasNotAnswered() {
        computer.replies[1] = ""
        computer.replies[3] = "I look."
        sends(after(1 to "blocked", 3 to "working"))
        assertEquals(listOf("web-shop"), names().take(1))
        one("web-shop").assertTextContains("Asks you")
        one("web-docs").assertTextContains("At work. So far she wrote:")
        phone.onNodeWithTag("answered").assertTextContains("0 of 3 have answered.\n1 asks you.\n1 is at work.")
        assertEquals("a question is answered at its own card", 1, count("her-answer"))
        assertEquals("nobody has answered", 0, count("what-answered-means"))
    }

    /** So that one can mend a word. The words are never in two places, and never in none. */
    @Test fun whatIsTakenBackStandsInTheFieldAgain() {
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        assertEquals("as long as she waits they are there", "", several.draft)
        waits()
        press("take-back")
        assertEquals(TEXT to null, several.draft to several.room.message!!.text)
        assertEquals("the app may end now", TEXT, place().draft)
        waits()
        press("change")
        line("web-api").assertIsOn()
        listOf("web-shop", "web-docs").forEach { line(it).assertIsOff() }
        assertEquals("nobody else", 3, count("person"))
        press("write")
        phone.onNodeWithTag("words").assertTextContains(TEXT)
        press("once-more")
        waits()
        press("send-to-all")
        assertEquals(listOf(2, 1, 3, 2), computer.said.map { it.first })
        assertEquals("under a new id", 4, computer.ids.toSet().size)
        assertEquals("" to "", several.draft to place().draft)
    }

    /** They stand on the page as long as they are in no other place, and one press brings them into the field. */
    @Test fun wordsInDoubtAreSeenAndComeBack() {
        computer.silent += listOf(1, 2, 3)
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        waits()
        assertEquals("" to TEXT, several.draft to several.room.message!!.text)
        phone.onNodeWithTag("became").performScrollToNode(hasTestTag("all-words"))
        phone.onNodeWithTag("all-words").assertTextContains(TEXT)
        several.draft = "Something else."
        press("change")
        assertEquals("neither takes the place of the other", "Something else.\n$TEXT" to null, several.draft to several.room.message!!.text)
        listOf("web-shop", "web-api", "web-docs").forEach { line(it).assertIsOn() }
    }

    /** One of a single talk that an earlier pairing gave waits there still. The new one is told nothing of it. */
    @Test fun whatAnOldPairingGaveIsADoubtAboutHer() {
        val her = AgentId("1.2.1", "70.1")
        val talks = File(folder.root, "talk")
        val message = TalkMemory.Outgoing(TEXT, tried = true, keep = Keep("[Written at 14:38]", 5), sentMs = 5, pairing = "phone-1")
        val old = TalkMemory(talks, "phone-1")
        old.save(TalkMemory.Note(kept = listOf(TalkMemory.AtTheComputer(message, 9))), TalkMemory.keyOf(her))
        assertFalse("it waits, and that is known", TalkRoom.isInDoubt(her, old))
        assertTrue(TalkRoom.isInDoubt(her, TalkMemory(talks, "phone-2")))
    }

    /** A selection needs a finger that is dragged. */
    @Test fun theEarCanCopyThem() {
        computer.silent += listOf(1, 2, 3)
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        phone.onNodeWithTag("became").performScrollToNode(hasTestTag("all-words"))
        val copy = phone.onNodeWithTag("all-words").fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Copy" }
        phone.runOnIdle { copy.action() }
        assertEquals(TEXT, phone.activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
    }

    /** Nobody was asked to give it back, so nobody has kept it. */
    @Test fun aCertainNoIsNoTakingBackThatFailed() {
        computer.refuses += listOf(1, 2, 3)
        val hold = CompletableDeferred<Unit>()
        computer.hold = hold
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        several.draft = "Something else."
        phone.runOnIdle { hold.complete(Unit) }
        phone.waitForIdle()
        waits()
        press("change")
        assertEquals("Something else.\n$TEXT", several.draft)
        assertEquals(null, several.room.back)
        assertEquals(1, count("choose"))
        assertFalse("nothing" in heard("heard").lowercase())
        back()
        press("to-several")
        assertEquals("the text is not gone", 1 to 0, count("kept") to count("not-back"))
    }

    /** She may have it, and nobody will ever know more. A button that can do nothing is no way. */
    @Test fun withADoubtThatNothingEndsThereIsNoWayBack() {
        val memory = SeveralMemory(notes)
        memory.save(ToSeveral(TEXT, "[Written at 14:38]", System.currentTimeMillis(), listOf(ToSeveral.One(AgentId("1.2.1", "70.1"), tried = true, end = ToSeveral.End.Back(Kept.Why.UNCERTAIN)))))
        show()
        press("to-several")
        assertEquals(1 to 0, count("put-away") to count("change"))
        phone.onNodeWithTag("became").performScrollToNode(hasTestTag("all-words"))
        phone.onNodeWithTag("all-words").assertTextContains(TEXT)
    }

    /** Hides the page of a message to these, [there] stands in the field meanwhile. What stands there afterwards, and on the disk. */
    private fun hides(there: String, vararg ones: ToSeveral.One): Pair<String, String> {
        val memory = SeveralMemory(notes)
        for (one in ones) (one.end as? ToSeveral.End.Waits)?.let { computer.book[one.id] = Kept.Waits(it.why, it.untilMs) }
        memory.save(ToSeveral(TEXT, "[Written at 14:38]", System.currentTimeMillis(), ones.asList()))
        // Before the place is there: into an empty field it brings the words by itself.
        assertTrue(memory.saveDraft(there))
        show()
        assertEquals("or this shows nothing", there to TEXT, several.draft to memory.load()?.text)
        press("to-several")
        waits()
        press("put-away")
        assertEquals("the page is gone", 0 to null, count("several") to memory.load())
        waits()
        return several.draft to memory.loadDraft()
    }
    private fun one(number: Int, end: ToSeveral.End?) = ToSeveral.One(AgentId("1.2.$number", "70.$number"), tried = end != null, end = end)

    /** The line was gone behind the first one. The field was emptied with the press, so the words stand nowhere else. */
    @Test fun wordsThatDidNotReachEverybodyAreNotHidden() =
        assertEquals(TEXT to TEXT, hides("", one(1, ToSeveral.End.Has), one(2, null), one(3, null)))

    @Test fun norWhereSomethingElseIsWrittenByNow() =
        assertEquals("Something else.\n$TEXT" to "Something else.\n$TEXT", hides("Something else.", one(1, ToSeveral.End.Not(ToSeveral.Why.CHANGED))))

    /** Else they would go out a second time with the next message. */
    @Test fun wordsThatEverybodyGetsDoNotComeIntoTheField() =
        assertEquals("" to "", hides("", one(1, ToSeveral.End.Has), one(2, ToSeveral.End.Waits(Refusal.Why.WORKING, System.currentTimeMillis() + 3_600_000))))

    /** Whoever reads that nothing was sent sends all of it once more. */
    @Test fun whereOneHasItTheClocksSpeakOfTheRest() {
        computer.late += 1
        sends(hive())
        phone.onNodeWithText("The rest was not sent. The clocks of the phone and the computer are too far apart.").assertExists()
    }

    @Test fun norDoesTheDiskSayThatNothingWasSent() {
        computer.onTaken = ::breaksTheDisk
        sends(hive())
        phone.onNodeWithText("The rest was not sent. The phone could not save the message first.").assertExists()
    }

    @Test fun whereNobodyHasItNothingWasSent() {
        computer.late += 2
        sends(hive())
        phone.onNodeWithText("Nothing was sent. The clocks of the phone and the computer are too far apart.").assertExists()
    }
    /** The note of the message can be neither written nor taken away. */
    private fun breaksTheDisk() { note.delete(); File(note, "x").mkdirs() }
    private val note get() = File(folder.root, "talk/several.beside")

    @Test fun aPageThatCannotGoSaysSo() {
        SeveralMemory(notes).save(ToSeveral(TEXT, "[Written at 14:38]", System.currentTimeMillis(), listOf(one(1, ToSeveral.End.Has), one(2, null))))
        show()
        press("to-several")
        waits()
        breaksTheDisk()
        press("put-away")
        phone.onNodeWithTag("not-back").assertTextContains("It was not hidden. The phone could not delete it. Try again.")
        assertEquals("the words stand here still, and in one place", "", several.draft)
        assertTrue(note.deleteRecursively())
        waits()
        press("put-away")
        assertEquals(0 to TEXT, count("several") to several.draft)
    }

    /** One session that is silent for a moment, or an app that has just begun, says nothing about her. */
    @Test fun whoeverCannotBeReadHasNotEnded() {
        sends(hive(), allGetIt = true)
        fun called(words: String) = phone.onAllNodes(hasTestTag("one") and hasText(words)).fetchSemanticsNodes().size
        for ((why, now) in listOf("her session is silent" to hive().let { it.copy(sessions = it.sessions.map { one -> one.copy(isUnavailable = true, panes = emptyList()) }) }, "nobody has read yet" to HiveReading())) {
            phone.runOnIdle { reading = now }
            waits()
            assertEquals(why, 3 to 0, called("An agent that cannot be read right now") to called("An agent that has ended"))
        }
        phone.runOnIdle { reading = hive().let { it.copy(sessions = it.sessions.map { one -> one.copy(panes = emptyList()) }) } }
        waits()
        assertEquals("every session was read", 0 to 3, called("An agent that cannot be read right now") to called("An agent that has ended"))
    }

    @Test fun whoeverRefusedBeforeTheStopIsCountedToo() {
        computer.refuses += 2
        computer.late += 1
        sends(hive())
        phone.onNodeWithText("Sending has stopped. 2 did not get it yet. 1 will not get it.").assertExists()
    }

    /** The person has thrown the words away and written other ones. */
    @Test fun otherWordsInTheFieldAreNotTheOnesThatCameBack() {
        computer.refuses += listOf(1, 2, 3)
        sends(hive())
        assertEquals(TEXT to (1 to 1), several.draft to (count("kept") to count("change")))
        phone.runOnIdle { several.draft = "$TEXT Twice." }
        waits()
        assertEquals("the same ones, written on", 1 to 1, count("kept") to count("change"))
        phone.runOnIdle { several.draft = "" }
        waits()
        phone.runOnIdle { several.draft = "Quite another thing." }
        waits()
        assertEquals(0 to 0, count("kept") to count("change"))
    }

    @Test fun afterANewStartTheWordsAreStillTheOnesThatCameBack() {
        SeveralMemory(notes).save(ToSeveral(TEXT, "[Written at 14:38]", System.currentTimeMillis(), listOf(ToSeveral.One(AgentId("1.2.3.4.1", "1.1"), end = ToSeveral.End.Not(ToSeveral.Why.CHANGED)))))
        assertEquals("the run before has put them there", TEXT, place().draft)
        show()
        press("to-several")
        assertEquals(1 to 1, count("kept") to count("change"))
    }

    /** The app ended between the message and the empty field. */
    @Test fun whatWentOutIsNoDraftAtTheNextStart() {
        computer.works += 2
        val memory = SeveralMemory(notes)
        val message = ToSeveral(TEXT, "[Written at 14:38]", System.currentTimeMillis(), listOf(ToSeveral.One(AgentId("1.2.2", "70.2"), tried = true)))
        memory.save(message)
        memory.saveDraft("$TEXT\n")
        assertEquals("" to "", place().draft to memory.loadDraft())
        assertEquals(message, memory.load())
        memory.saveDraft("Something else.")
        assertEquals("Something else.", place().draft)
    }

    /** Of her nobody knows for certain that the old words never come. */
    @Test fun whoeverMayStillGetTheOldWordsCannotBeTicked() {
        computer.silent += 3
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        waits()
        press("take-back")
        waits()
        press("change")
        line("web-docs").assertIsOff().assertIsNotEnabled()
        line("web-shop").assertIsOff().assertIsEnabled()
        line("web-api").assertIsOn()
    }

    /** At a real keyboard it is the button beside the field. Two of them behind each other are a habit of the fingers, and send nothing. */
    @Test fun enterLeadsToThePageWhereAllOfItStandsOnceMore() {
        show()
        chooses()
        writes("Tell me what")
        fun enter(meta: Int = 0) { phone.key(phone.activity.window, KeyEvent.KEYCODE_ENTER, meta); phone.waitForIdle() }
        enter()
        assertEquals("too short, as for the button", 1 to 0, count("words") to count("once"))
        enter(KeyEvent.META_SHIFT_ON)
        assertEquals("a line", "Tell me what\n", several.draft)
        phone.onNodeWithTag("words").performTextInput("is left to do.")
        phone.waitForIdle()
        enter()
        assertEquals(0 to 1, count("words") to count("once"))
        enter()
        assertEquals("Tell me what\nis left to do." to 0, several.draft to computer.said.size)
    }

    @Test fun whereNothingCouldBeTakenBackThatIsSaid() {
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        computer.isTyped = true
        waits()
        press("take-back")
        assertEquals("3 have it. Nothing could be taken back.", heard("heard"))
        phone.onNodeWithTag("not-back").assertTextContains("Nothing could be taken back.")
        assertEquals("" to 0, several.draft to count("change"))
    }

    /** With more than fit the app does not choose. */
    @Test fun moreThanFitIsSeenAndHeard() {
        show(hive(List(22) { Written(it + 1, "web-$it") }))
        chooses()
        phone.onNodeWithTag("write").assertIsNotEnabled()
        phone.onNodeWithTag("most").assertTextContains("At most 20 at a time")
        assertEquals("At most 20 at a time", heard("most-heard"))
    }

    /** A second try is answered as well: the same words twice would be no change, and nobody would hear them. */
    @Test fun theSameWordsAreHeardAgain() {
        show(hive(List(22) { Written(it + 1, "web-$it") }))
        chooses()
        phone.runOnIdle { several.choice!!.run { people.take(20).forEach { tick(it, true) } } }
        phone.mainClock.advanceTimeBy(6_000)
        assertEquals("", heard("most-heard"))
        phone.onNodeWithTag("choose").performScrollToNode(hasText("web-21"))
        fun refused() { line("web-21").performClick(); phone.waitForIdle() }
        refused()
        assertEquals("At most 20 at a time", heard("most-heard"))
        refused()
        assertEquals("empty in between", "", stands("most-heard"))
        assertEquals("At most 20 at a time", heard("most-heard"))
        line("web-21").assertIsOff()
    }

    /** In large letters or on a phone on its side a title, a name and each button can still be reached. */
    private fun allOfItCanBeReached() {
        computer.works += 2
        for (number in 1..3) computer.last[number] = "I have looked at all of it, and there is one more thing. ".repeat(6) + "Shall I go on."
        phone.runOnUiThread { several.chooses(hive().sessions.map { it to it.panes.filter { pane -> pane.agent != null } }) }
        phone.setContent { HiveTheme { SeveralPage(several, hive(), null, {}) { _, _ -> } } }
        phone.waitForIdle()
        fun lies(page: String, tag: String) = phone.onNodeWithTag(page).performScrollToNode(hasTestTag(tag)).also { phone.onAllNodesWithTag(tag).onFirst().assertIsDisplayed() }
        phone.onNodeWithText(phone.activity.getString(R.string.who_gets_the_message)).assertWidthIsAtLeast(180.dp)
        listOf("untick", "person").forEach { lies("choose", it) }
        press("write")
        several.draft = TEXT
        phone.waitForIdle()
        press("once-more")
        lies("once", "name")
        phone.onNodeWithTag("send-to-all").assertIsDisplayed()
        waits()
        press("send-to-all")
        waits()
        listOf("card", "take-back", "put-away", "one").forEach { lies("became", it) }
        lies("became", "put-away")
        waits()
        press("put-away")
        assertEquals(null, several.room.message)
    }
    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun withTheLargestLettersAllOfItCanBeReached() = allOfItCanBeReached()
    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp") fun onAPhoneOnItsSideAllOfItCanBeReached() = allOfItCanBeReached()

    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun withTwentyNamesInTheLargestLettersTheButtonStays() {
        val twenty = hive((1..20).map { Written(it, "web-$it") })
        phone.runOnUiThread { several.chooses(twenty.sessions.map { it to it.panes }) }
        phone.setContent { HiveTheme { SeveralPage(several, twenty, null, {}) { _, _ -> } } }
        phone.waitForIdle()
        press("write")
        several.draft = TEXT
        phone.waitForIdle()
        press("once-more")
        for (number in listOf(20, 1)) {
            phone.onNodeWithTag("once").performScrollToNode(hasTestTag("name") and hasText("web-$number"))
            phone.onNode(hasTestTag("name") and hasText("web-$number")).assertIsDisplayed()
            phone.onNodeWithTag("send-to-all").assertIsDisplayed()
        }
    }

    /** One that is open leaves no way to another. Its own row leads to it. */
    @Test fun oneAtATime() {
        show()
        chooses()
        writes()
        press("once-more")
        waits()
        press("send-to-all")
        back()
        assertEquals("one still waits", 0 to 1, count("way-to-several") to count("to-several"))
    }

    /** At a real keyboard: Tab leads out of the field and writes none, and every name can be seen before the yes. */
    @Test fun byKeysEveryNameIsSeenBeforeTheYes() {
        show(hive((1..18).map { Written(it, "web-$it") }))
        chooses()
        writes()
        val window = phone.activity.window
        phone.beginsWithKeys(window)
        assertTrue("the hands are in the field", phone.onNodeWithTag("words").isFocused)
        phone.key(window, KeyEvent.KEYCODE_TAB)
        assertEquals("no tab is written", TEXT, several.draft)
        assertTrue("the button behind the field", phone.onNodeWithTag("once-more").isFocused)
        phone.key(window, KeyEvent.KEYCODE_ENTER)
        assertEquals("the last page", 1, count("once"))
        val last = phone.onNode(hasTestTag("name") and hasText("web-18"))
        last.assertDoesNotExist()
        waits() // Until then Tab finds nothing on this page but the way back.
        phone.goesTo(window, phone.onNodeWithContentDescription("Back"))
        repeat(4) { phone.key(window, KeyEvent.KEYCODE_PAGE_DOWN) }
        last.assertIsDisplayed()
        repeat(4) { phone.key(window, KeyEvent.KEYCODE_PAGE_UP) }
        phone.onNodeWithTag("all-words").assertIsDisplayed()
        assertEquals("nothing was sent", emptyList<Pair<Int, String>>(), computer.said)
    }

    private companion object {
        const val TEXT = "Commit what you have now, please."
        const val NEXT = "\n--\n"
    }
}
