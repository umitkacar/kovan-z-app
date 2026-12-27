package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.umitkacar.kovanz.CombMap
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.isReadAloud
import io.github.umitkacar.kovanz.ledTo
import io.github.umitkacar.kovanz.takesTheFrame
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.QuestionCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bees in the comb of a computer: that they move, when they do not, and that nobody loses her words. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class HivePageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private var now = 1_778_307_200_000L
    private var story by mutableStateOf(HiveStory())
    private var reading by mutableStateOf(HiveReading())
    private var question by mutableStateOf<(@Composable () -> Unit)?>(null)

    private fun tell(change: () -> Unit) { screen.runOnUiThread { change(); Snapshot.sendApplyNotifications() } }
    private fun reads(vararg states: Pane.State) {
        now += 3_000
        val sessions = listOf(Session("$1", "main", states.mapIndexed { i, state -> pane("%$i", state, "bee$i") }))
        tell { story = story.read(sessions, now); reading = reading.read(sessions, now) }
    }
    private fun show(isStill: Boolean = false) {
        screen.mainClock.autoAdvance = false
        screen.setContent { HiveTheme { HivePage(reading, story, question, others = {}, isStill = isStill, clock = { now }) { _, _, _ -> } } }
        frame()
    }
    private fun frame(ms: Long = 0) { now += ms; screen.mainClock.advanceTimeBy(200) }
    private fun count(tag: String) = screen.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    /** The pictures are read away from the main thread. */
    private fun untilTheyMove() {
        val end = System.nanoTime() + 20_000_000_000
        while (count("bees") == 0) { assertTrue("no bee moves", System.nanoTime() < end); Thread.sleep(20); frame() }
    }
    private fun picture(): List<Int> = screen.onNodeWithTag("comb").captureToImage().toPixelMap().let { map -> (0 until map.height step 3).flatMap { y -> (0 until map.width step 3).map { x -> map[x, y].hashCode() } } }
    private fun difference(a: List<Int>, b: List<Int>) = a.zip(b).count { (x, y) -> x != y }

    @Test fun whoWorksAndWhoWaitsMoves() {
        for (state in listOf(Pane.State.WORKING, Pane.State.BLOCKED)) {
            reads(state)
            if (state == Pane.State.WORKING) show()
            untilTheyMove()
            frame(4_000)
            val before = picture()
            frame(700)
            assertTrue("$state", difference(before, picture()) > 20)
        }
    }

    @Test fun whoHasJustFinishedCelebratesAndIsThenAtHome() {
        reads(Pane.State.WORKING)
        show()
        untilTheyMove()
        reads(Pane.State.DONE)
        frame(500)
        val during = picture()
        frame(10_000)
        val home = picture()
        assertTrue("the fireworks", difference(during, home) > 20)
        frame(700)
        assertEquals("at home with folded wings", 0, difference(home, picture()))
    }

    @Test fun whoWantsNoMovementSeesTheCellsAsTheyAre() {
        reads(Pane.State.WORKING, Pane.State.BLOCKED)
        show(isStill = true)
        // Long enough for the pictures to be read.
        repeat(100) { Thread.sleep(20); frame() }
        assertEquals(0, count("bees"))
        val before = picture()
        frame(700)
        assertEquals(0, difference(before, picture()))
    }

    @Test fun aComputerThatDoesNotAnswerHasNoBeeInTheAir() {
        reads(Pane.State.WORKING)
        show()
        untilTheyMove()
        tell { reading = reading.lost(); story = story.lostTheComputer() }
        frame()
        assertEquals(0, count("bees"))
        assertEquals("she is still in her cell", 1, count("cell"))
    }

    @Test fun whereNobodyIsTheHelpIsNear() {
        tell { reading = reading.read(emptyList(), now) }
        show()
        fun said() = listOf("No KOVAN sessions on this computer.", "What can I do?").map { screen.onAllNodesWithText(it).fetchSemanticsNodes().size }
        assertEquals(listOf(1, 1), said())
        reads(Pane.State.WORKING)
        frame()
        assertEquals(listOf(0, 0), said())
    }

    private fun top(tag: String) = screen.onNodeWithTag(tag).getUnclippedBoundsInRoot().top.value
    private fun asks(isSo: Boolean) { tell { question = if (isSo) ({ Box(Modifier.testTag("asked").fillMaxWidth().height(200.dp)) }) else null }; screen.mainClock.advanceTimeByFrame() }

    /** The eye sees what pushes the list. What is in the card stands still meanwhile. */
    @Test fun herQuestionOpensDownwardsAndPushesTheList() {
        reads(Pane.State.WORKING)
        show()
        val before = top("comb")
        repeat(2) {
            asks(true)
            val at = top("asked")
            screen.mainClock.advanceTimeBy(100)
            assertTrue("what has not come yet lies over nobody", screen.onNodeWithTag("asked").getBoundsInRoot().height.value < 150)
            val on = List(4) { top("comb").also { screen.mainClock.advanceTimeBy(50) } }
            assertEquals("on and on: $on", on.sorted(), on)
            assertTrue("not at once: $on", on.first() < before + 170 && on.distinct().size > 2)
            frame()
            assertEquals("with the space between two rows", before + 220, top("comb"), 1f)
            assertEquals("no button moves", at, top("asked"), 0f)
            asks(false)
            screen.mainClock.advanceTimeByFrame()
            assertEquals("it goes at once, and comes the same way again", before, top("comb"), 1f)
        }
    }

    /** A command that is still under the edge has been seen by nobody: the moment before a yes counts begins when its first line is open. */
    @Test fun aYesCountsAMomentAfterTheCommandHasOpened() {
        val asked = Question("a", "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY)))
        val answering = Answering({ screen.mainClock.currentTime }).also { it.show(asked, AgentId("1.2.3", "70.99")) }
        val given = mutableListOf<Int>()
        reads(Pane.State.WORKING)
        show()
        tell { question = { QuestionCard(asked, answering) { given += it.n } } }
        screen.mainClock.advanceTimeByFrame()
        screen.mainClock.advanceTimeBy(100)
        screen.onNodeWithTag("allow").assertIsNotEnabled()
        screen.mainClock.advanceTimeBy(Answering.SETTLING_MS - 60)
        // The card has stood there long enough for a no, its command not yet for a yes.
        screen.onNodeWithTag("deny").assertIsEnabled()
        screen.onNodeWithTag("allow").assertIsNotEnabled()
        screen.mainClock.advanceTimeBy(300)
        screen.onNodeWithTag("allow").assertIsEnabled().performClick()
        screen.mainClock.advanceTimeByFrame()
        assertEquals(listOf(1), given)
    }

    /** The names below her question are drawn after it, and marks reach far above their line. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h2400dp", fontScale = 2f) fun noNameLiesOnHerQuestion() {
        val asked = Question("a", "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY)))
        val answering = Answering({ screen.mainClock.currentTime }).also { it.show(asked, AgentId("1.2.3", "70.99")) }
        val sessions = listOf(Session("$1", "main", listOf(pane("%0", Pane.State.IDLE, "bee"))))
        fun named(name: String) { now += 3_000; tell { reading = reading.read(sessions.map { it.copy(name = name) }, now) } }
        /** The card, and the space between it and the name. */
        fun dots(): Pair<List<Int>, List<Int>> {
            screen.mainClock.advanceTimeBy(3_000)
            val card = screen.onNodeWithTag("asked").getUnclippedBoundsInRoot()
            val map = screen.onNodeWithTag("hive").captureToImage().toPixelMap()
            fun rows(from: Int, until: Int) = (from until until).flatMap { y -> List(map.width) { map[it, y].hashCode() } }
            val end = card.bottom.value.toInt()
            return rows(card.top.value.toInt() + 1, end) to rows(end + 1, end + 6)
        }
        story = story.read(sessions, now)
        named("main")
        question = { Box(Modifier.testTag("asked")) { QuestionCard(asked, answering) {} } }
        show(isStill = true)
        val (card, space) = dots()
        // One letter of Khmer, and six times a sign that people write above it once.
        named("main " + "\u1791\u17CF\u17CF\u17CF\u17CF\u17CF\u17CF".repeat(4))
        val (named, under) = dots()
        assertTrue("the name reaches as far as the card, or this shows nothing", difference(space, under) > 0)
        assertEquals("dots of her question that are not its own", 0, difference(card, named))
    }

    @Test fun aQuestionThatIsThereAlreadyDoesNotMove() {
        reads(Pane.State.WORKING)
        asks(true)
        screen.mainClock.autoAdvance = false
        screen.setContent { HiveTheme { HivePage(reading, story, question, others = {}, isStill = false, clock = { now }) { _, _, _ -> } } }
        screen.mainClock.advanceTimeByFrame()
        val first = top("comb")
        frame()
        assertEquals(top("comb"), first, 0f)
        assertEquals(200f, screen.onNodeWithTag("asked").getBoundsInRoot().height.value, 1f)
    }

    @Test fun whoWantsNoMovementHasTheQuestionAtOnce() {
        reads(Pane.State.WORKING)
        show(isStill = true)
        val before = top("comb")
        asks(true)
        screen.mainClock.advanceTimeByFrame()
        assertEquals(before + 220, top("comb"), 1f)
    }

    /** Her words lie over the bees, and a reading that says nothing new of her leaves them as they are. */
    @Test fun whoeverIsAsBeforeIsNotComposedAnew() {
        reads(Pane.State.WORKING, Pane.State.IDLE)
        show()
        untilTheyMove()
        val same = composed { reads(Pane.State.WORKING, Pane.State.IDLE); frame() }
        assertTrue("the comb itself has the new reading: $same", "AgentComb" in same)
        assertEquals(listOf(null, null), listOf(same["AgentCell"], same["WordsOverHer"]))
        val other = composed { reads(Pane.State.WORKING, Pane.State.DONE); frame() }
        assertEquals(listOf(1, 1), listOf(other["AgentCell"], other["WordsOverHer"]))
    }

    /** The words lie over the bees, and the cells say them already: whoever hears the page hears each agent once. */
    @Test fun everyAgentIsHeardOnce() {
        reads(Pane.State.WORKING, Pane.State.BLOCKED, Pane.State.UNKNOWN)
        show()
        untilTheyMove()
        val spoken = screen.onAllNodesWithTag("cell").fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single() }
        assertEquals(3, spoken.size)
        for (i in 0..2) {
            assertTrue(spoken[i], spoken[i].startsWith("bee$i, "))
            assertEquals(0, screen.onAllNodesWithText("bee$i").fetchSemanticsNodes().size)
        }
    }

    /** The bees are drawn by the same map as the cells: each one in her own. */
    @Test fun theMapIsWhereTheCellsAre() {
        reads(*Array(5) { Pane.State.WORKING })
        show()
        val comb = screen.onNodeWithTag("comb").fetchSemanticsNode()
        val map = CombMap(3, comb.size.width.toFloat())
        val cells: List<Rect> = screen.onAllNodesWithTag("cell").fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(5, cells.size)
        cells.forEachIndexed { i, cell ->
            val middle = map.middle(i) + comb.positionInRoot
            assertEquals("cell $i", cell.center.x, middle.x, 1.5f)
            assertEquals("cell $i", cell.center.y, middle.y, 1.5f)
        }
    }

    private fun hears(tag: String) = screen.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { screen.runOnUiThread { it.takesTheFrame() } }
    private fun asksInWords(isSo: Boolean) = tell { question = if (isSo) ({ BasicText("Allowed", Modifier.testTag("asked").height(200.dp)) }) else null }

    /** She is answered, and the card goes under the frame of a screen reader. Android would put it on the first button of the page. */
    @Test fun whoHeardHerQuestionGoesOnBehindIt() {
        screen.activity.isReadAloud()
        reads(Pane.State.WORKING)
        asksInWords(true)
        show()
        // The next time it is told anew.
        repeat(2) {
            hears("asked")
            asksInWords(false)
            screen.mainClock.advanceTimeBy(100)
            assertEquals("the words stand for a moment first", emptyList<String>(), screen.ledTo())
            screen.mainClock.advanceTimeBy(400)
            assertEquals(listOf("main"), screen.ledTo())
            screen.mainClock.advanceTimeBy(1_000)
            assertEquals("and the focus is let go", emptyList<String>(), screen.ledTo())
            asksInWords(true)
            screen.mainClock.advanceTimeBy(1_000)
        }
    }

    @Test fun whoHearsAnotherPlaceIsNotLedAway() {
        screen.activity.isReadAloud()
        reads(Pane.State.WORKING)
        asksInWords(true)
        show()
        hears("cell")
        asksInWords(false)
        screen.mainClock.advanceTimeBy(500)
        assertEquals(emptyList<String>(), screen.ledTo())
    }
}
