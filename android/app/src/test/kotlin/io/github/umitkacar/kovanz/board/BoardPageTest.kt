package io.github.umitkacar.kovanz.board

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.height
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.allCanBeHit
import io.github.umitkacar.kovanz.contract.Board
import io.github.umitkacar.kovanz.contract.LookAlike
import io.github.umitkacar.kovanz.contract.LookAlikes
import io.github.umitkacar.kovanz.contract.Feed
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.link.Notice
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page of the owner's two lists, drawn from tests/contract/v2/board.json and feed.json. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class BoardPageTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    private fun reply(name: String) = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply").let { Reply.read(it.getInt("status"), it.getJSONObject("body").toString().toByteArray()) }
    private val way = object : BoardWay {
        var board: ListRead<Board> = ListRead.Page(Board.of(reply("board")))
        var feed: (after: String?, before: String?) -> ListRead<Feed> = { after, _ -> Feed.of(reply("feed")).let { ListRead.Page(if (after == null) it else it.copy(messages = emptyList())) } }
        var before = 0
        override suspend fun board() = board
        override suspend fun feed(after: String?, before: String?): ListRead<Feed> { if (before != null) this.before += 1; return feed.invoke(after, before) }
    }
    private val room = BoardRoom(way)
    private var reading by mutableStateOf(HiveReading().read(Session.all(reply("agents")), 1797801049282))
    private var closed = 0

    private fun show() {
        phone.setContent { HiveTheme { BoardPage(room, reading) { closed += 1 } } }
        phone.waitUntil(20_000) { room.boardPhase != BoardRoom.Phase.STARTING && room.feedPhase != BoardRoom.Phase.STARTING }
        phone.waitForIdle()
    }
    private fun toMessages() { phone.onNodeWithText("Messages").performClick(); phone.onNodeWithText("Messages").assertIsSelected() }
    private fun top(text: String) = phone.onNodeWithText(text, substring = true).getUnclippedBoundsInRoot().top
    private fun message(id: String, text: String, checked: Boolean = true, reaches: Boolean? = null, answers: String? = null, isCut: Boolean = false, look: LookAlikes = LookAlikes.NONE) =
        Feed.Message(id, "ada", "ben", text, isCut, 1797801029282, answers, checked, reaches, look)
    private fun feedOf(vararg all: Feed.Message, earlier: Boolean = false, left: Int = 0) {
        way.feed = { after, _ -> ListRead.Page(Feed("Garden", if (after == null) all.toList() else emptyList(), "1-1", true, earlier, if (after == null) left else 0)) }
    }

    @Test fun whoeverWorksStandsAboveWhoeverIsDone() {
        fun row(id: String, state: Board.State) = Board.Row(id, "title $id", id == "2", "ada", if (id == "3") "ben" else null, state, 1797801029282, LookAlikes.NONE)
        way.board = ListRead.Page(Board("Garden", listOf(row("1", Board.State.DONE), row("2", Board.State.OTHER), row("3", Board.State.CHECKING), row("4", Board.State.WAITING), row("5", Board.State.WORKING)), true, 3, 1797801045282))
        show()
        val places = listOf("At work", "title 5", "Being checked", "title 3", "Next in line", "title 4", "In another state", "title 2 …", "Finished", "title 1", "Older ones are left out.", "Not shown here: 3", "“Garden”, written ", "A program of your own writes this list. Nothing can be changed here.").map(::top)
        assertEquals(places.sorted(), places)
        phone.onNode(hasTestTag("row") and hasText("title 3")).assert(hasText("Looked over by ben"))
        phone.onNode(hasTestTag("row") and hasText("title 1")).assert(!hasText("Looked over by", substring = true))
        assertFalse("nobody waits for the person here", Board.State.entries.any { it.tone == PaneLook.Tone.CORAL })
    }

    @Test fun nothingOnTheBoardCanBePressed() {
        show()
        val row = phone.onNode(hasTestTag("row") and hasText("Water the tomatoes before noon")).assert(hasText("ada · ", substring = true)).fetchSemanticsNode()
        assertFalse(row.config.contains(SemanticsActions.OnClick))
        phone.onNodeWithText("Not shown here: 1").assertExists()
        phone.onNodeWithText("Older ones are left out.").assertDoesNotExist()
        assertEquals("back, and the two sides", 3, phone.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
        phone.allCanBeHit()
        phone.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, closed)
    }

    /** The seal is the word of the program that writes the list. Without it the page says so, and never the other way round. */
    @Test fun whatIsKnownOfAMessageIsSaid() {
        show()
        toMessages()
        phone.onAllNodesWithTag("row").fetchSemanticsNodes().let { assertEquals("the other side is not here", 0, it.size) }
        assertTrue("the newest stands on top", top("ben to ada") < top("ada to ben"))
        phone.onNode(hasTestTag("text") and hasText("ada to ben")).assert(hasContentDescription("Sender checked")).assert(!hasText("Nobody has checked who sent this.")).assert(!hasText("This message woke nobody."))
        phone.onNode(hasTestTag("text") and hasText("ben to ada")).assert(!hasContentDescription("Sender checked")).assert(hasText("Nobody has checked who sent this.")).assert(hasText("This message woke nobody."))
            .assert(hasText("Answers: The tomatoes are done. Can you look at them?"))
        phone.onNodeWithText("The seal means: the program that writes this list has checked who sent the message. KOVAN has not.").assertExists()
        phone.onNodeWithText("Nothing can be written from here.").assertExists()
    }

    /** Not known is not "nobody". */
    @Test fun nobodySaysThatItWokeNobodyWhenThatIsNotKnown() {
        feedOf(message("1", "hello", reaches = null))
        show()
        toMessages()
        phone.onNode(hasTestTag("text") and hasText("hello")).assert(!hasText("This message woke nobody."))
    }

    @Test fun aLongMessageIsShortUntilItIsOpened() {
        feedOf(message("1", (1..12).joinToString("\n") { "line $it" }, isCut = true), message("2", "short"))
        show()
        toMessages()
        assertEquals("a short one has no button", 1, phone.onAllNodesWithText("Show all of it").fetchSemanticsNodes().size)
        val text = phone.onNode(hasTestTag("text") and hasText("line 1", substring = true))
        val before = text.getUnclippedBoundsInRoot().height
        phone.allCanBeHit()
        phone.onNodeWithText("Show all of it").performClick()
        phone.waitForIdle()
        val whole = text.getUnclippedBoundsInRoot().height
        assertTrue("$before $whole", whole.value > before.value * 1.4f)
        phone.isWhole((1..12).joinToString("\n") { "line $it" } + " …", 12)
        phone.onNodeWithText("Show less").performClick()
        phone.waitForIdle()
        assertEquals(before, text.getUnclippedBoundsInRoot().height)
    }

    /** A text is data: neither an address in it nor its signs do anything. */
    @Test fun noLinkOpens() {
        feedOf(message("1", "See https://example.org and [this](https://example.org) **now**"))
        show()
        toMessages()
        phone.onNodeWithText("See https://example.org and [this](https://example.org) **now**", substring = true).assertExists()
        assertEquals("back, and the two sides", 3, phone.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test fun aWordThatIsNotWhatItSeemsIsNamed() {
        val look = LookAlikes(listOf(LookAlike("\u0440\u0430ypal", "\u0440\u0430", LookAlike.Script.CYRILLIC, "paypal"), LookAlike("a\u2215b", "\u2215", LookAlike.Script.OTHER, "a/b")), true)
        way.board = ListRead.Page(Board("Garden", listOf(Board.Row("1", "Pay", false, "ada", null, Board.State.WORKING, 1797801029282, look)), false, 0, 1797801045282))
        feedOf(message("1", "Pay", look = look))
        show()
        fun named(tag: String) {
            phone.onNode(hasTestTag(tag) and hasText("Pay")).assertExists()
            val row = phone.onNode(hasTestTag("alike") and hasAnyAncestor(hasTestTag(tag)))
            for (words in listOf("“paypal” is not what it seems. These letters come from another alphabet: \u0440 \u0430", "“a/b” is not what it seems. These signs only look alike: \u2215", "A word here reads as something else than it is. Look at it at the computer.")) row.assert(hasText(words))
        }
        named("row")
        toMessages()
        named("text")
    }

    @Test fun theEarlierOnesComeWhenTheyAreAskedFor() {
        way.feed = { after, before -> ListRead.Page(Feed("Garden", if (before != null) listOf(message("1", "the first")) else if (after == null) listOf(message("2", "the second")) else emptyList(), "1-1", true, before == null, 0)) }
        show()
        toMessages()
        phone.onNodeWithText("Earlier ones").performClick()
        phone.waitUntil(20_000) { room.messages.size == 2 }
        assertEquals(1, way.before)
        assertTrue(top("the second") < top("the first"))
        phone.onNodeWithText("Earlier ones").assertDoesNotExist()
    }

    /** Only one list is named: then there is nothing to choose between. */
    @Test fun oneListAloneHasNoSides() {
        way.board = ListRead.No.NONE
        feedOf(message("1", "hello"), left = 4)
        show()
        for (side in listOf("Tasks", "Messages")) phone.onNodeWithText(side).assertDoesNotExist()
        phone.onNodeWithText("hello").assertExists()
        phone.onNodeWithText("Not shown here: 4").assertExists()
    }

    @Test fun whatCannotBeReadIsSaidAndNothingOldStaysThere() {
        show()
        way.board = ListRead.No.UNREADABLE
        phone.waitUntil(20_000) { room.boardPhase == BoardRoom.Phase.UNREADABLE }
        phone.onNodeWithText("The computer cannot read this list.").assertExists()
        phone.onNodeWithText("At the computer, kovan-app board says why.", substring = true).assertExists()
        phone.onAllNodesWithTag("row").fetchSemanticsNodes().let { assertEquals(0, it.size) }
        way.board = ListRead.No.NONE
        way.feed = { _, _ -> ListRead.No.NONE }
        phone.waitUntil(20_000) { room.boardPhase == BoardRoom.Phase.NONE && room.feedPhase == BoardRoom.Phase.NONE }
        phone.onNodeWithText("This list is not here any more.").assertExists()
        phone.onNodeWithText("The computer does not show it to this phone.").assertExists()
    }

    @Test fun aSilentComputerIsNamedAndTheLastReadingStays() {
        show()
        phone.onNodeWithTag("old").assertDoesNotExist()
        way.board = ListRead.Lost()
        phone.waitUntil(20_000) { room.boardPhase == BoardRoom.Phase.OLD }
        phone.onNodeWithTag("old").assertExists()
        phone.onNodeWithText("Computer unreachable", substring = true).assertExists()
        phone.onNodeWithText("Water the tomatoes before noon").assertExists()
        // The other list has come.
        toMessages()
        phone.onNodeWithTag("old").assertDoesNotExist()
    }

    /** Whoever answers with an error is there. */
    @Test fun eachListSaysWhatCameInItsPlace() {
        show()
        way.board = ListRead.Lost(Notice(R.string.computer_is_busy))
        way.feed = { _, _ -> ListRead.Lost(Notice(R.string.needs_screen_lock)) }
        phone.waitUntil(20_000) { room.boardFault != null && room.feedFault != null }
        phone.onNodeWithText("The computer is busy at this moment. The app keeps trying.", substring = true).assertExists()
        phone.onNodeWithText("Computer unreachable", substring = true).assertDoesNotExist()
        toMessages()
        phone.onNodeWithTag("old").assertExists()
        for (words in listOf("Computer unreachable", "Server error")) phone.onNodeWithText(words, substring = true).assertDoesNotExist()
        phone.onNodeWithText("ada to ben").assertExists()
    }

    @Test fun emptyListsAndANewBeginningAreSaid() {
        way.board = ListRead.Page(Board("My `garden`", emptyList(), false, 0, 1797801045282))
        show()
        phone.onNodeWithText("Nothing stands on the board.").assertExists()
        phone.onNode(hasTestTag("said") and hasText("My `garden`")).assertExists()
        way.feed = { _, _ -> ListRead.Page(Feed("Garden", emptyList(), "0-1", false, false, 0)) }
        phone.waitUntil(20_000) { room.hasGap }
        toMessages()
        phone.onNodeWithText("The list was begun anew. Something may be missing.").assertExists()
        phone.onNodeWithText("Nobody has written anything.").assertExists()
        phone.onNodeWithText("New messages come here by themselves.").assertExists()
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersItIsWhole() {
        show()
        phone.isWhole("The agents' board", 3)
        phone.isWhole("Water the tomatoes before noon", 4)
        toMessages()
        fun to(text: String) = phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
        to("This message woke nobody.")
        phone.isWhole("This message woke nobody.", 4)
        to("Nobody has checked who sent this.")
        phone.isWhole("Nobody has checked who sent this.", 4)
        phone.allCanBeHit()
    }
}
