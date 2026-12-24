package io.github.umitkacar.kovanz.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.search.SearchRoom.Side
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class SearchPageTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val agent = AgentId("1.2.3", "70.99")
    private var talk: TalkRead = page("fix the login", "The login is fixed", hasMore = false)
    /** Two hundred lines, and the word stands in two of them. */
    private val long = List(200) { if (it == 20 || it == 150) "npm run login" else "line $it" }
    private var terminal: LinesRead = LinesRead.There(Lines(long, true, false, 0))
    private var asked = 0
    private var closed = 0

    private fun page(vararg texts: String, hasMore: Boolean, isCut: Boolean = false): TalkRead = TalkRead.Page(TalkPage("r", "c",
        texts.mapIndexed { i, text -> TalkItem("i$i", 0, if (i % 2 == 0) TalkItem.Who.ME else TalkItem.Who.AGENT, text, isCut, null, null) }, hasMore, null))

    private val computer = object : TalkWay {
        override suspend fun latest(agent: AgentId): TalkRead { asked += 1; return talk }
        override suspend fun newer(agent: AgentId, cursor: String): TalkRead = TalkRead.Lost
        override suspend fun older(agent: AgentId, item: String): TalkRead = TalkRead.Lost
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = SayResult.NoAnswer
    }

    private fun draw(side: Side = Side.TALK): SearchRoom {
        val room = SearchRoom(agent, computer, { terminal }, { if (it.who == TalkItem.Who.ME) "You" else "ada" }, side, EmptyCoroutineContext, pauseMs = 1)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { SearchPage(agent, { closed += 1 }) { room } } } }
        settle()
        return room
    }
    /** The dark bar of the page reaches the clock only when nobody keeps the edge of the glass for himself. */
    @Test fun theClockIsLightOnlyOnTheDarkBar() {
        fun isDark(): Boolean = phone.activity.window.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars }
        var edge by mutableStateOf(24.dp)
        phone.runOnUiThread { phone.activity.window.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars = true } }
        val room = SearchRoom(agent, computer, { terminal }, { "" }, Side.TALK, EmptyCoroutineContext, pauseMs = 1)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Box(Modifier.padding(top = edge)) { SearchPage(agent, {}) { room } } } } }
        settle()
        assertTrue("a light strip lies under the clock", isDark())
        edge = 0.dp
        settle()
        assertTrue("the dark bar lies under it", !isDark())
    }

    /** Over the moment that the page waits for more letters. */
    private fun settle() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(400); phone.waitForIdle() }
    private fun type(text: String) { phone.onNodeWithTag("field").performTextInput(text); settle() }
    private fun texts(tag: String) = phone.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }

    @Test fun oneWordIsCountedOnBothSides() {
        draw()
        assertEquals("nothing is counted before a letter", emptyList<String>(), texts("note"))
        type("LOGIN")
        phone.onNodeWithContentDescription("Search").assertExists("a name for the ear, also when something is written")
        phone.onNodeWithText("Talk · 2").assertIsDisplayed().assertIsSelected()
        assertEquals(listOf("2 lines found"), texts("note"))
        assertEquals("two lines that stand together are one place", 1, texts("place").size)
        assertEquals(listOf("fix the login", "The login is fixed"), texts("found"))
        phone.onNodeWithText("Terminal · 2").performClick()
        settle()
        assertEquals(listOf("2 lines found", "Only the newest part is searched. The rest is on the computer."), texts("note"))
        assertEquals("newest first", listOf("line 148", "line 149", "line 151", "line 152"), texts("line").take(4))
    }

    @Test fun aPlaceIsOpenedInTheWholeText() {
        val room = draw(Side.TERMINAL)
        type("login")
        phone.onAllNodesWithTag("place")[1].performClick()
        settle()
        assertEquals(listOf(20), room.opened?.found)
        phone.onNodeWithText("npm run login").assertIsDisplayed()
        phone.onNodeWithText("line 24").assertIsDisplayed()
        phone.onNodeWithTag("back").performClick()
        settle()
        assertNull(room.opened)
        assertEquals(2, texts("place").size)
    }

    @Test fun theArrowOfThePhoneLeavesThePlaceFirst() {
        val room = draw(Side.TERMINAL)
        type("login")
        phone.onAllNodesWithTag("place")[0].performClick()
        settle()
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertNull(room.opened)
        assertEquals(0, closed)
        phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, closed)
    }

    @Test fun withoutALetterTheWholeTextStandsAtItsEnd() {
        draw(Side.TERMINAL)
        phone.onNodeWithText("line 199").assertIsDisplayed()
        phone.onNodeWithText("line 0").assertDoesNotExist()
        type("login")
        phone.onNodeWithContentDescription("Clear the search").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        settle()
        phone.onNodeWithText("line 199").assertIsDisplayed()
    }

    @Test fun everyEndHasItsSentence() {
        talk = TalkRead.NoTalk
        terminal = LinesRead.Ended
        draw()
        assertEquals(listOf("There is no record of this talk."), texts("said"))
        phone.onNodeWithTag("TERMINAL").performClick()
        settle()
        assertEquals(listOf("This agent has ended."), texts("said"))
    }

    @Test fun aSilentComputerIsAskedOnceMore() {
        val good = talk
        talk = TalkRead.Lost
        draw()
        assertEquals(listOf("The computer does not answer"), texts("said"))
        talk = good
        phone.onNodeWithTag("again").assertHeightIsAtLeast(48.dp).performClick()
        settle()
        phone.onNodeWithText("The login is fixed").assertIsDisplayed()
        assertEquals(2, asked)
    }

    @Test fun anOlderComputerHasOneSideAndNoChoice() {
        terminal = LinesRead.None
        draw(Side.TERMINAL)
        phone.onNodeWithTag("TALK").assertDoesNotExist()
        phone.onNodeWithText("The login is fixed").assertIsDisplayed()
    }

    @Test fun whatIsNotSearchedIsSaid() {
        talk = page("a", "b", hasMore = false, isCut = true)
        terminal = LinesRead.There(Lines(listOf("vim"), false, true, 0))
        draw()
        assertEquals(listOf("Some long messages are searched only in their beginning."), texts("note"))
        phone.onNodeWithTag("TERMINAL").performClick()
        settle()
        assertEquals(listOf("This program keeps its older lines to itself. Look in the talk."), texts("note"))
    }

    @Test fun aFingerFindsEachControl() {
        draw()
        type("login")
        for (tag in listOf("TALK", "TERMINAL", "field", "place")) phone.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp)
        phone.onNodeWithContentDescription("Back").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, closed)
    }

    @Test fun aTurnedPhoneKeepsLettersAndPlace() {
        val room = draw(Side.TERMINAL)
        type("login")
        phone.onAllNodesWithTag("place")[1].performClick()
        settle()
        phone.activityRule.scenario.recreate()
        phone.activityRule.scenario.onActivity { it.setContent { InTheLanguageOfTheTexts { HiveTheme { SearchPage(agent, { closed += 1 }) { error("a second room") } } } } }
        settle()
        assertEquals("login" to listOf(20), room.query to room.opened?.found)
        phone.onNodeWithText("line 24").assertIsDisplayed()
        assertEquals("nothing is asked for a second time", 1, asked)
        assertEquals(0, closed)
    }

    @Test fun aClosedPageLeavesNothingBehind() {
        var isThere by mutableStateOf(true)
        var rooms = 0
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { if (isThere) SearchPage(agent, {}) { rooms += 1; SearchRoom(agent, computer, { terminal }, { "" }, Side.TALK, EmptyCoroutineContext) } } } }
        settle()
        type("login")
        isThere = false
        settle()
        isThere = true
        settle()
        assertEquals(2, rooms)
        assertEquals(emptyList<String>(), texts("note"))
    }

    @Test fun anotherAgentHasARoomOfHerOwn() {
        var whose by mutableStateOf(agent)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { SearchPage(whose, {}) { SearchRoom(whose, computer, { terminal }, { "" }, Side.TALK, EmptyCoroutineContext) } } } }
        settle()
        type("login")
        whose = AgentId("1.2.4", "71.99")
        settle()
        assertEquals("read for her too", 2, asked)
        phone.onNodeWithText("The login is fixed").assertIsDisplayed()
        assertEquals(emptyList<String>(), texts("note"))
    }

    @Test fun nothingStaysWhenTheAppIsLeft() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { SearchPage(agent, "ada", computer, { terminal }, Side.TALK) { closed += 1 } } } }
        phone.waitForIdle()
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertTrue("the page closes behind a locked phone", closed > 0)
    }
}
