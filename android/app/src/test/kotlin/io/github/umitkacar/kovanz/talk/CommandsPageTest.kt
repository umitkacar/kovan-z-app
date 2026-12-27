package io.github.umitkacar.kovanz.talk

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.allCanBeHit
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkItem.Who
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.link.ComputerWays
import java.io.File
import java.util.UUID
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

/** Her commands on the page of the talk: the button in the empty field, the hints above it and the page. The rules behind them: HerCommandsTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class CommandsPageTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val her = AgentId("1.2.3", "70.99")
    private val open = Reach(her, true, null, false, null, emptyList())
    private fun pane(reach: Reach, state: State = State.IDLE) = Pane("%1", "ada", "claude", state, null, false, reach)

    private val typed = mutableListOf<String>()
    private var items = listOf(TalkItem("i1", 0, Who.AGENT, "Ready.", false, null, null))
    private val talk = object : TalkWay {
        override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage("r", "c", items, false, null))
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult { typed += text; return SayResult.Sent }
    }

    /** The answer of the contract, with [more] commands behind its three. */
    private fun example(vararg more: JSONObject): Reply {
        val body = JSONObject(File(System.getProperty("kovanz.contract")!!, "commands.json").readText()).getJSONObject("reply").getJSONObject("body")
        for (one in more) body.getJSONObject("data").getJSONArray("commands").put(one)
        return Reply.read(200, body.toString().toByteArray())
    }
    private fun command(name: String, about: String, of: String) = JSONObject(mapOf("name" to name, "about" to about, "of" to of))
    private var answer: Reply = example()
    private var asked = 0
    private var hers by mutableStateOf(pane(open))
    private val answering = Answering()
    private val room by lazy { TalkRoom(her, talk, TalkMemory(File(place.root, "talk")), { 5_000L }) }

    private fun draw(commands: HerCommands? = HerCommands(her, ComputerWays { asked += 1; answer }), isNight: Boolean = false) {
        phone.mainClock.autoAdvance = false
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme(isNight) { TalkScreen("ada", hers, hers, room, answering, { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}, commands = commands) {} } } }
        pass(300)
    }
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun write(text: String, into: String = "field") { phone.onNodeWithTag(into).performTextInput(text); pass(100) }
    private fun tap(tag: String, n: Int = 0) { phone.onAllNodesWithTag(tag)[n].performClick(); pass(200) }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun words(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; pass(200) }

    /** All that can be read or heard on the glass. */
    private fun everyWord(): List<String> {
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        return phone.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::all).flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    }

    @Test fun aTapWritesIntoTheFieldAndSendsNothing() {
        draw()
        assertEquals("in the place of the arrow while nothing can be sent", 1 to 0, count("commands") to count("send"))
        phone.onNodeWithContentDescription("Her commands").performClick()
        pass(200)
        assertEquals("what lies under the page is neither read nor touched", 0, count("field"))
        tap("command")
        assertEquals("the page is gone", 0 to 1, count("commands-page") to count("field"))
        assertEquals("/release ", room.draft)
        phone.onNodeWithTag("field").assertIsFocused()
        pass(5_000)
        assertEquals("nothing goes by itself", emptyList<String>() to null, typed to room.outgoing)
        write("1.2")
        assertEquals("the person writes on behind it", "/release 1.2", room.draft)
        tap("send")
        assertEquals(listOf("/release 1.2"), typed)
    }

    /** Whoever wrote the project wrote its commands, and that is said before the first of them. */
    @Test fun thoseOfTheProjectStandApart() {
        answer = example(command("deploy", "Puts it on the server.", "project"))
        draw()
        tap("commands")
        assertEquals(listOf("From this project", "Yours", "From plugins"), words("whose"))
        assertEquals(listOf("/release [version]|Builds the app and writes what is new.", "/deploy|Puts it on the server.", "/review|Reads the changes of today.", "/docs:look-up|Looks something up in the documentation."), words("command"))
        assertEquals(listOf("These come with the project. Some let her do things without asking.", "A tap puts it into the field. You send it yourself."), words("note"))
        fun tops(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { it.positionInRoot.y }
        val (heads, rows, notes) = listOf(tops("whose"), tops("command"), tops("note"))
        assertTrue("$heads $notes $rows", heads[0] < notes[0] && notes[0] < rows[0] && rows[1] < heads[1] && heads[1] < rows[2] && rows[2] < heads[2] && heads[2] < rows[3])
        phone.allCanBeHit()
    }

    @Test fun hintsStandAboveTheFieldWhileTheNameIsWritten() {
        draw()
        write("/re")
        assertEquals("one of the project is named as such here too", listOf("/release [version]|From this project|Builds the app and writes what is new.", "/review|Reads the changes of today."), words("hint"))
        phone.allCanBeHit()
        tap("hint", 1)
        assertEquals("/review " to 0, room.draft to count("hint"))
        phone.onNodeWithTag("field").assertIsFocused()
        assertEquals(emptyList<String>(), typed)
        write("now")
        assertEquals("/review now" to 0, room.draft to count("hint"))
    }

    /** Two that differ only in their ends are two commands, and what may stand behind a name does not take its place. */
    @Test fun aLongNameIsWholeAboveTheField() {
        val names = listOf("morning", "evening").map { "tidy-" + "the-whole-long-garden-".repeat(3) + it }
        answer = example(*names.map { command(it, "Tidies.", "you").put("hint", "[day]") }.toTypedArray())
        draw()
        write("/tidy")
        pass(200)
        val seen = names.map { name ->
            val text = layoutOf("/$name [day]")
            val wide = text.multiParagraph.intrinsics.maxIntrinsicWidth * (name.length + 1) / text.layoutInput.text.length
            assertTrue("the name alone is wider than its line, or this shows nothing: $wide in ${text.size.width}", wide > text.size.width)
            text.getLineEnd(text.lineCount - 1, visibleEnd = true) > name.length
        }
        assertEquals("both names can be read to their ends", listOf(true, true), seen)
    }

    /** The place above the field is small: only a name may take more than one line of it. */
    @Test fun aLongHintTakesNoSecondLineAboveTheField() {
        val hint = "[" + "one or more days of the week ".repeat(2) + "and an hour]"
        answer = example(command("water", "Waters.", "you").put("hint", hint))
        draw()
        write("/wat")
        pass(200)
        val text = layoutOf("/water $hint")
        assertTrue("it is wider than its line, or this shows nothing", text.multiParagraph.intrinsics.maxIntrinsicWidth > text.size.width)
        assertEquals(1, text.lineCount)
        assertTrue("the name is whole", text.getLineEnd(0, visibleEnd = true) > "/water".length)
    }

    private fun layoutOf(words: String): TextLayoutResult = mutableListOf<TextLayoutResult>().also { out ->
        val node = phone.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
        phone.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(out) }
    }.single()

    @Test fun aBlankEndsTheHints() {
        draw()
        write("/release")
        assertEquals(1, count("hint"))
        write(" ")
        assertEquals(0, count("hint"))
    }

    /** A message now would answer her question. The draft waits behind the closed field, and nothing is offered. */
    @Test fun whileSheAsksNothingIsOffered() {
        draw()
        write("/re")
        phone.runOnUiThread { hers = pane(open.copy(asks = true), State.BLOCKED) }
        pass(200)
        assertEquals("/re" to 0, room.draft to count("hint") + count("commands"))
    }

    @Test fun anOlderComputerShowsNoListAndNoWordOfTrouble() {
        answer = Reply.read(404, """{"version":2,"error":"not_found"}""".toByteArray())
        var commands by mutableStateOf<HerCommands?>(null)
        phone.mainClock.autoAdvance = false
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { TalkScreen("ada", hers, hers, room, answering, { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}, commands = commands) {} } } }
        pass(300)
        val without = everyWord()
        phone.runOnUiThread { commands = HerCommands(her, ComputerWays { asked += 1; answer }) }
        pass(300)
        assertEquals("it was asked", 1, asked)
        assertEquals("the page is as it was", without, everyWord())
        assertEquals(0 to 1, count("commands") to count("send"))
        write("/re")
        assertEquals(0, count("hint"))
        tap("send")
        assertEquals("it can be written as ever", listOf("/re"), typed)
    }

    /** An agent who has just begun knows her commands only behind her first turn. */
    @Test fun anEmptyListIsAskedForAgainWithTheNextWord() {
        val known = answer
        answer = Reply.read(200, """{"version":2,"captured_ms":1,"data":{"commands":[]}}""".toByteArray())
        draw()
        assertEquals(0, count("commands"))
        val before = asked
        pass(4_100)
        assertEquals("not again and again", before, asked)
        answer = known
        items = items + TalkItem("i2", 1, Who.AGENT, "Done.", false, null, null)
        pass(2_100)
        assertEquals(before + 1 to 1, asked to count("commands"))
        items = items + TalkItem("i3", 2, Who.AGENT, "More.", false, null, null)
        pass(2_100)
        assertEquals("known is known", before + 1, asked)
        answer = example(command("deploy", "", "project"))
        tap("commands")
        assertEquals("the page looks once more: what was written meanwhile comes to it", before + 2 to 4, asked to count("command"))
    }

    /** Words can come into the field while the page stands there: a draft that could not be read before. */
    @Test fun whatThePersonHadWrittenIsNotLost() {
        draw()
        tap("commands")
        phone.runOnUiThread { room.draft = "half a sentence" }
        pass(100)
        tap("command", 1)
        assertEquals("/review half a sentence", room.draft)
    }

    @Test fun theSearchOnThePage() {
        answer = example(command("LİSTELE", "Işıkları sayar", "owner"))
        draw()
        tap("commands")
        write("listele isik", "find")
        assertEquals(listOf("/LİSTELE|Işıkları sayar") to listOf("Yours"), words("command") to words("whose"))
        write(" nobody", "find")
        assertEquals(0 to listOf("Nothing found"), count("command") to words("nothing"))
        phone.onNodeWithContentDescription("Clear the search").performClick()
        pass(100)
        assertEquals(4, count("command"))
    }

    @Test fun theWayBackWritesNothing() {
        draw()
        tap("commands")
        back()
        assertEquals("" to 0, room.draft to count("commands-page"))
        tap("commands")
        phone.onNodeWithContentDescription("Back").performClick()
        pass(200)
        assertEquals(0, count("commands-page"))
        tap("commands")
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        pass(200)
        assertEquals("whoever leaves the app comes back to the talk", 0 to 1, count("commands-page") to count("field"))
    }

    private val long = "Bu cümle bir satıra sığmaz, çünkü yazarı çok şey anlatmak istemiş ve hiçbirini kısaltmamış."

    /** The largest letters on a small glass with little room: the field stays whole, and the last hint is reached with the finger. */
    @Test @Config(qualifiers = "tr-rTR-w320dp-h360dp", fontScale = 2f) fun theHintsLeaveTheFieldItsPlace() {
        answer = example(command("rapor-hazırla", long, "project"), command("resim", long, "project"))
        draw()
        write("/")
        assertEquals(4, count("hint"))
        val glass = phone.onAllNodes(isRoot()).fetchSemanticsNodes().first().boundsInRoot
        val field = phone.onNodeWithTag("field").fetchSemanticsNode()
        assertTrue("the field stands on the glass: ${field.boundsInRoot} of $glass", field.boundsInRoot.height >= field.size.height - 1f && field.size.height >= 48 * phone.density.density && field.boundsInRoot.bottom <= glass.bottom)
        fun last() = phone.onAllNodesWithTag("hint")[3]
        for (n in 1..10) if (last().fetchSemanticsNode().boundsInRoot.height < 1f) { phone.onNodeWithTag("hints").performTouchInput { swipeUp() }; pass(1_000) }
        last().assertIsDisplayed()
    }

    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun onASmallGlassWithTheLargestLettersNothingIsCutOff() {
        answer = example(command("a".repeat(100), long, "project"))
        draw(isNight = true)
        phone.onNodeWithContentDescription("Komutları").performClick()
        pass(200)
        phone.isWhole("Bunlar projeyle birlikte gelir. Bazıları, size sormadan işlem yapmasına izin verir.", lines = 99)
        phone.allCanBeHit()
        // The list moves in time to look for a line. While the clock stands still it would be looked for without an end.
        phone.mainClock.autoAdvance = true
        for (words in listOf("/" + "a".repeat(100), long)) {
            phone.onNodeWithTag("commands-list").performScrollToNode(hasText(words, substring = true))
            phone.isWhole(words, lines = 99)
        }
    }

    /** On a wide glass the rows keep the width of a page, and the field is written from there as well. */
    @Test @Config(qualifiers = "en-rUS-w1200dp-h800dp") fun onAWideGlass() {
        draw()
        tap("commands")
        val row = phone.onAllNodesWithTag("command")[0].fetchSemanticsNode().boundsInRoot
        assertTrue("$row", row.width <= 720 * phone.density.density)
        tap("command")
        assertEquals("/release ", room.draft)
    }

    /** At a real keyboard the list moves with each step beyond the glass, and the person stays where they stand. */
    @Test fun tabGoesToEveryCommand() {
        answer = example(*Array(40) { command("go-$it", "Goes there.", "project") })
        draw()
        tap("commands")
        phone.mainClock.autoAdvance = true
        val window = phone.activity.window
        phone.beginsWithKeys(window)
        val reached = linkedSetOf<String>()
        repeat(60) {
            phone.key(window, KeyEvent.KEYCODE_TAB)
            reached += phone.onAllNodesWithTag("command").fetchSemanticsNodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.map { it.config[SemanticsProperties.Text].first().text }
        }
        assertEquals("$reached", 43, reached.size)
    }

    /** Whoever moves the list with a finger wants to read it: the keyboard goes. */
    @Test fun aFingerOnTheListLeavesTheField() {
        answer = example(*Array(40) { command("go-$it", "Goes there.", "project") })
        draw()
        tap("commands")
        tap("find")
        phone.onNodeWithTag("find").assertIsFocused()
        phone.onNodeWithTag("commands-list").performTouchInput { swipeUp() }
        pass(1_000)
        phone.onNodeWithTag("find").assertIsNotFocused()
    }
}
