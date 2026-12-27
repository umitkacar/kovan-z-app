package io.github.umitkacar.kovanz

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.ComputersPage
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.id
import io.github.umitkacar.kovanz.search.LinesRead
import io.github.umitkacar.kovanz.search.SearchPage
import io.github.umitkacar.kovanz.search.SearchRoom
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.CommandsPage
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.FileWay
import io.github.umitkacar.kovanz.talk.HerCommands
import io.github.umitkacar.kovanz.talk.LimitsRead
import io.github.umitkacar.kovanz.talk.PutResult
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.talk.TalkScreen
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.talk.TerminalSide
import io.github.umitkacar.kovanz.talk.WordsOfAnother
import io.github.umitkacar.kovanz.talk.attach
import io.github.umitkacar.kovanz.talk.headsOfTheWords
import java.io.File
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.runBlocking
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

/** Whoever writes on a phone on its side sees what they write (the walk of 24 December: bar, tabs and keyboard took the whole glass). The pages one by one; the app around them: LowGlassOfTheAppTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w800dp-h360dp-land-xhdpi")
class LowGlassTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val her = AgentId("1.2.3", "70.99")
    private val reach = Reach(her, true, null, false, null, emptyList())
    private val pane = Pane("%1", "ada", "claude", Pane.State.IDLE, null, false, reach)
    /** She works, and would take a message in the middle of it. */
    private val working = Pane("%1", "ada", "claude", Pane.State.WORKING, null, false, reach.copy(turn = "t1", takesNow = true))
    private val talk = object : TalkWay {
        override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage("r", "c", listOf(TalkItem("i1", 0, TalkItem.Who.AGENT, "Ready.", false, null, null)), false, null))
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = SayResult.Sent
        val now = mutableListOf<String>()
        override suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>, tap: Tap): SayResult { now += text; return SayResult.Sent }
        override suspend fun dropSaid(id: UUID) = DropResult.UNKNOWN
    }
    /** The answer of the contract. */
    private val known by lazy { HerCommands(her, ComputerWays { Reply.read(200, JSONObject(File(System.getProperty("kovanz.contract")!!, "commands.json").readText()).getJSONObject("reply").getJSONObject("body").toString().toByteArray()) }) }
    private lateinit var room: TalkRoom

    private fun draw(page: @Composable () -> Unit) {
        // As the app: its pages reach under the clock and the keyboard and leave the room themselves.
        phone.runOnUiThread { phone.activity.enableEdgeToEdge() }
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { page() } } }
        phone.waitForIdle()
    }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    /** As [HerPage] shows it: with the way to her terminal, the search and what else can be done. */
    private fun drawTalk(memory: File = File(place.root, "talk"), commands: HerCommands? = null, at: Pane = pane, files: FileWay? = null) {
        room = TalkRoom(her, talk, TalkMemory(memory), { 5_000L }, files)
        draw { TalkScreen("ada", at, at, room, Answering(), { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}, openTerminal = {}, search = {}, terminal = TerminalSide(false, {}, {}), commands = commands) {} }
    }

    private fun talk() {
        drawTalk()
        phone.onNodeWithTag("field").performTextInput("one")
        phone.keyboard()
        phone.fieldStandsAboveTheKeyboard("the field", phone.onNodeWithTag("field"))
        phone.standsAboveTheKeyboard("its button", phone.onNodeWithTag("send"))
        phone.onNodeWithTag("field").assertIsFocused()
        phone.onNodeWithTag("field").performTextInput(" two")
        assertEquals("the head is away while somebody types", 0, count("title"))
        phone.standsAboveTheKeyboard("to whom", phone.onNodeWithTag("whom"))
        phone.keyboard(0)
        assertEquals("and there again after it", 1 to 0, count("title") to count("whom"))
        assertEquals("one two", room.draft)
        phone.onNodeWithTag("field").assertIsFocused()
    }
    @Test fun aTalk() = talk()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi") fun aTalkInTurkish() = talk()
    @Test @Config(fontScale = 2f) fun aTalkInTheLargestLetters() = talk()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun aTalkInTheLargestLettersInTurkish() = talk()

    /**
     * The fullest talk that there is: a message that waits and can be sent now, with its two sentences, the word that nothing can be
     * saved, and her commands over the next one. They get what the field leaves, and nothing of it is lost.
     */
    private fun full() {
        fun say(words: Int) = phone.activity.getString(words)
        val lid = place.newFile()
        drawTalk(File(lid, "talk"), known, working)
        phone.waitUntil(20_000) { count("commands") == 1 }
        phone.onNodeWithTag("field").performTextInput("wait for me")
        phone.onNodeWithTag("send").performClick()
        phone.waitForIdle()
        assertEquals("it waits, and she would take it now", true, room.canSendNow)
        phone.onNodeWithTag("field").performTextInput("/")
        phone.runOnUiThread { room.save() }
        phone.waitForIdle()
        assertEquals("it cannot be saved, and her commands are offered", true to 1, room.isNotSaved to count("hints"))
        phone.keyboard()
        phone.fieldStandsAboveTheKeyboard("the field", phone.onNodeWithTag("field"))
        phone.standsAboveTheKeyboard("its button", phone.onNodeWithTag("send"))
        phone.onNodeWithTag("field").performTextReplacement("next")
        phone.keyboard(0)
        assertEquals("nothing went by itself", emptyList<String>(), talk.now)
        // What cannot be written down is not sent. Now it can be again.
        lid.delete()
        phone.onNodeWithTag("talk").performScrollToNode(hasText(say(R.string.send_now)))
        for (words in listOf(R.string.take_back, R.string.send_now)) phone.onNodeWithText(say(words)).performScrollTo().assertIsDisplayed()
        // It counts when it has stood there for a moment.
        phone.mainClock.advanceTimeBy(700)
        phone.waitForIdle()
        phone.onNodeWithText(say(R.string.send_now)).performClick()
        phone.waitForIdle()
        assertEquals(listOf("wait for me") to "next", talk.now to room.draft)
    }
    @Test fun theFullestTalkLeavesTheFieldItsPlace() = full()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi") fun theFullestTalkInTurkish() = full()
    @Test @Config(fontScale = 2f) fun theFullestTalkInTheLargestLetters() = full()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun theFullestTalkInTheLargestLettersInTurkish() = full()

    /** Words that came back in doubt: that she may have read them stands over the field beside to whom they go. */
    private fun inDoubt() {
        val kept = File(place.root, "doubt")
        val message = TalkMemory.Outgoing("one", tried = true, keep = Keep("[x]", 0), sentMs = 1)
        TalkMemory(kept).save(TalkMemory.Note(kept = listOf(TalkMemory.AtTheComputer(message, 2, back = Kept.Why.UNCERTAIN, isKnown = false))), TalkMemory.keyOf(her))
        drawTalk(kept)
        phone.runOnUiThread { runBlocking { room.takeBack(message.id) } }
        phone.waitForIdle()
        assertEquals("one" to true, room.draft to room.mayBeRead)
        phone.onNodeWithTag("field").performClick()
        phone.keyboard()
        phone.fieldStandsAboveTheKeyboard("the field", phone.onNodeWithTag("field"))
        phone.standsAboveTheKeyboard("the doubt", phone.onNodeWithTag("may-be-read"))
        phone.standsAboveTheKeyboard("to whom", phone.onNodeWithTag("whom"))
    }
    @Test fun aDoubtOverTheField() = inDoubt()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun aDoubtOverTheFieldInTheLargestLettersInTurkish() = inDoubt()

    /** Nothing goes along that the person does not see, also when it has to be said that nothing can be saved. */
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun aFileThatGoesAlongIsSeen() {
        val takes = object : FileWay {
            override suspend fun limits(): LimitsRead = LimitsRead.Takes(FileLimits(mapOf(FileKind.TEXT to 1_000L), 1))
            override suspend fun put(bytes: ByteArray, name: String, id: UUID): PutResult = PutResult.There
            override suspend fun forget(id: UUID) {}
        }
        drawTalk(File(place.newFile(), "talk"), files = takes)
        phone.waitUntil(20_000) { room.limits != null }
        phone.onNodeWithTag("field").performTextInput("one")
        phone.runOnUiThread { runBlocking { room.attach("notes".toByteArray(), "notes.txt", isPhoto = false) }; room.save() }
        phone.waitForIdle()
        assertEquals("it cannot be saved", true to 1, room.isNotSaved to count("unsaved"))
        phone.keyboard()
        phone.fieldStandsAboveTheKeyboard("the field", phone.onNodeWithTag("field"))
        phone.standsAboveTheKeyboard("the name of the file", phone.onNodeWithText("notes.txt", useUnmergedTree = true))
    }

    /** The ear hears why a line cannot go with the card only from a place that was there before. Empty, it takes no line from whoever writes on a low glass. */
    @Test fun thePlaceOfTheReasonIsThereBeforeItsWords() {
        drawTalk()
        assertEquals("before the card", 1, count("why-not"))
        phone.onNodeWithTag("field").performTextInput("/compact")
        phone.keyboard()
        assertEquals("the line is not there while nobody needs it", 0, count("why-not"))
        val words = WordsOfAnother.of(phone.activity.headsOfTheWords().first(), "can", "24 December, 9:00", "So it is.")!!
        assertTrue(phone.runOnUiThread<Boolean> { room.lays(words) })
        phone.waitForIdle()
        assertEquals("with the card it is", 1, count("why-not"))
        phone.onNodeWithText("A command goes alone. Take the words out first.").assertExists()
    }

    private fun search() {
        val old = SearchRoom(her, talk, { LinesRead.Ended }, { "ada" }, SearchRoom.Side.TALK, EmptyCoroutineContext, pauseMs = 1)
        draw { SearchPage(her, {}) { old } }
        phone.onNodeWithTag("field").performTextInput("Ready")
        phone.keyboard()
        phone.fieldStandsAboveTheKeyboard("the search", phone.onNodeWithTag("field"))
        // The page waits for more letters before it looks.
        phone.mainClock.advanceTimeBy(400)
        phone.waitForIdle()
        fun all(tag: String) = phone.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        val found = all("found").map { "${it.boundsInRoot} of ${it.size}" }
        assertEquals("one line is found, ${all("place").size} places, list ${all("places").map { it.boundsInRoot }}: $found", 1, found.size)
        phone.standsAboveTheKeyboard("the whole line that was found", phone.onNodeWithTag("found", useUnmergedTree = true))
        phone.keyboard(0)
        assertEquals("who said it, and when, stands over it again", 1 to 1, all("line").size to all("found").size)
        phone.onNodeWithContentDescription(phone.activity.getString(R.string.back)).assertExists()
    }
    /** Nothing was found: the page says so, and what was not searched. With a place found that one has the room. */
    private fun searchForNothing(vararg notes: String) {
        val lines = Lines(List(200) { "line $it" }, true, false, 0)
        val old = SearchRoom(her, talk, { LinesRead.There(lines) }, { "ada" }, SearchRoom.Side.TERMINAL, EmptyCoroutineContext, pauseMs = 1)
        draw { SearchPage(her, {}) { old } }
        fun looksFor(words: String) { phone.onNodeWithTag("field").performTextReplacement(words); phone.waitForIdle(); phone.mainClock.advanceTimeBy(400); phone.waitForIdle() }
        fun said() = phone.onAllNodesWithTag("note").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString { it.text } }
        looksFor("nowhere")
        assertEquals("over the page, as ever", notes.toList(), said())
        phone.keyboard()
        assertEquals("under the field, for nothing else stands there", notes.toList(), said())
        phone.fieldStandsAboveTheKeyboard("the search", phone.onNodeWithTag("field"))
        phone.onNodeWithText(notes.first()).assertIsDisplayed()
        looksFor("line 150")
        assertEquals("the place alone", listOf(1, 0), listOf(count("place"), said().size))
        looksFor("nowhere")
        phone.keyboard(0)
        assertEquals("once, and not in both places", notes.toList(), said())
    }
    @Test fun aSearchThatFindsNothing() = searchForNothing("0 lines found", "Only the newest part is searched. The rest is on the computer.")
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun aSearchThatFindsNothingInTheLargestLetters() = searchForNothing("0 satır bulundu", "Yalnızca en yeni bölüm aranıyor. Gerisi bilgisayarda.")

    @Test fun theSearch() = search()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun theSearchInTheLargestLetters() = search()

    /** In a long message it stands far behind, and the line begins shortly before it. */
    private fun searchFarBehind() {
        val long = "one two six ".repeat(30) + "Ready now"
        val wordy = object : TalkWay by talk {
            override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage("r", "c", listOf(TalkItem("i1", 0, TalkItem.Who.AGENT, long, false, null, null)), false, null))
        }
        val old = SearchRoom(her, wordy, { LinesRead.Ended }, { "ada" }, SearchRoom.Side.TALK, EmptyCoroutineContext, pauseMs = 1)
        draw { SearchPage(her, {}) { old } }
        phone.onNodeWithTag("field").performTextInput("Ready")
        phone.keyboard()
        phone.mainClock.advanceTimeBy(400)
        phone.waitForIdle()
        val found = phone.onNodeWithTag("found", useUnmergedTree = true)
        found.assertTextEquals("… one two six Ready now")
        phone.standsAboveTheKeyboard("the word in a long line", found)
        phone.keyboard(0)
        phone.onNodeWithTag("found", useUnmergedTree = true).assertTextEquals(long)
    }
    @Test fun whatStandsFarBehindInALineIsSeen() = searchFarBehind()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun whatStandsFarBehindIsSeenInTheLargestLetters() = searchFarBehind()

    /** The field, and under it at least the beginning of what was found. */
    private fun commands() {
        draw { CommandsPage(List(9) { HerCommand("one$it", "What it does", null, HerCommand.Origin.OWNER) }, {}) {} }
        phone.onNodeWithTag("find").performTextInput("one")
        phone.keyboard()
        phone.fieldStandsAboveTheKeyboard("the field", phone.onNodeWithTag("find"))
        val left = phone.onNodeWithTag("commands-list").fetchSemanticsNode().boundsInRoot.height / phone.density.density
        assertEquals("room for the list: $left", true, left >= 40)
    }
    @Test fun herCommands() = commands()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun herCommandsInTheLargestLetters() = commands()

    private fun name() {
        val all = (1..6).map { PairedComputer(listOf(Address("192.0.2.$it", 8765)), "%064x".format(it), "0123456789abcdef", "computer $it", "key-$it") }
        // The hive around it leaves the room for the keyboard.
        draw { Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { ComputersPage(all, all.associate { it.id to it.name }, all[0].id, emptyMap(), {}, {}, { _, _ -> }, {}, {}, {}) } }
        phone.onNodeWithContentDescription("computer 6 · " + phone.activity.getString(R.string.more)).performScrollTo().performClick()
        phone.onNodeWithText(phone.activity.getString(R.string.name_on_this_phone)).performClick()
        phone.onNode(hasSetTextAction()).performScrollTo().performClick()
        phone.keyboard()
        phone.fieldStandsAboveTheKeyboard("the name", phone.onNode(hasSetTextAction()))
    }
    @Test fun theNameOfAComputer() = name()
    @Test @Config(qualifiers = "tr-rTR-w800dp-h360dp-land-xhdpi", fontScale = 2f) fun theNameOfAComputerInTheLargestLetters() = name()

    /** Upright there is room for everything, and nothing goes away. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-port-xhdpi") fun uprightTheHeadStays() {
        drawTalk()
        phone.onNodeWithTag("field").performTextInput("one")
        phone.keyboard(300)
        assertEquals(1, count("title"))
        val field = phone.onNodeWithTag("field").fetchSemanticsNode().boundsInRoot.bottom / phone.density.density
        assertEquals("it stands on the keyboard: $field", true, field in 400f..500f)
    }

    /** A yes counts when the first line of the command was on the glass. So nothing may lie over that line while it is there, wherever the talk stands. */
    private fun theFirstLineIsFree(/** Under the talk, as the way through all who wait. */ row: (@Composable () -> Unit)? = null) {
        val command = "swift test --filter " + "HiveStoryTests/testTheBeatKnowsWhoHasFinished ".repeat(40)
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONObject("reply")
        val asks = Session.all(Reply.read(200, reply.getJSONObject("body").toString().toByteArray())).single().panes.single { it.id == "%1" }
            .run { copy(reach = this.reach!!.run { copy(agent = her, pin = her.pin, question = question!!.copy(command = command)) }) }
        room = TalkRoom(her, talk, TalkMemory(File(place.root, "talk")), { 5_000L })
        draw { TalkScreen("ada", asks, asks, room, Answering(), { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}, openTerminal = {}, search = {}, terminal = TerminalSide(false, {}, {}), atTheEnd = true, toQuestion = 1, overField = row) {} }
        phone.waitUntil(20_000) { count("command") == 1 && count("talk") == 1 }
        phone.waitForIdle()
        val words = phone.onNodeWithText(command.trim(), useUnmergedTree = true, substring = true)
        val first = phone.layoutOf(words).run { getLineTop(0)..getLineBottom(0) }
        val glass = phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot
        var stops = 0
        fun looks(where: String) {
            val at = words.fetchSemanticsNode().positionInRoot.y
            if (at + first.start < glass.top || at + first.endInclusive > glass.bottom) return
            stops += 1
            val over = phone.onAllNodesWithText(phone.activity.getString(R.string.latest)).fetchSemanticsNodes().map { it.boundsInRoot }
                .filter { it.top < at + first.endInclusive && it.bottom > at + first.start }
            assertEquals("$where, on a glass of $glass, over the line at ${at + first.start}", emptyList<Any>(), over)
        }
        fun pushes(dp: Int) {
            val way = dp * phone.density.density
            phone.onNodeWithTag("talk").performTouchInput { swipe(Offset(width * 0.1f, (height - way) / 2), Offset(width * 0.1f, (height + way) / 2), 1_000) }
            phone.waitForIdle()
        }
        looks("at the head")
        repeat(3) { pushes(40); looks("$it back") }
        repeat(14) { pushes(-40); looks("$it on") }
        assertTrue("the line was on the glass, or this shows nothing", stops > 0)
    }
    @Test fun nothingLiesOverTheFirstLineOfACommand() = theFirstLineIsFree()
    @Test fun norWhereTheWayThroughAllStandsUnderIt() = theFirstLineIsFree { Box(Modifier.fillMaxWidth().height(56.dp)) }

    /** Before Android 15 the configuration leaves out the clock and the bar at the bottom, and the keyboard is measured with that bar. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp-port-xhdpi") fun clockAndBarAreNotTakenOffTwice() {
        room = TalkRoom(her, talk, TalkMemory(File(place.root, "talk")), { 5_000L })
        draw {
            val older = Configuration(LocalConfiguration.current).apply { screenHeightDp = 568 }
            CompositionLocalProvider(LocalConfiguration provides older) { TalkScreen("ada", pane, pane, room, Answering(), { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}) {} }
        }
        phone.onNodeWithTag("field").performTextInput("one")
        phone.keyboard(348)
        assertEquals("292 are left", 1, count("title"))
    }
}
