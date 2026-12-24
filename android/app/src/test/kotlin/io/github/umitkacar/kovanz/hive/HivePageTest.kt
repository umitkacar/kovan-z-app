package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import io.github.umitkacar.kovanz.CombMap
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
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

    private fun tell(change: () -> Unit) { screen.runOnUiThread { change(); Snapshot.sendApplyNotifications() } }
    private fun reads(vararg states: Pane.State) {
        now += 3_000
        val sessions = listOf(Session("$1", "main", states.mapIndexed { i, state -> pane("%$i", state, "bee$i") }))
        tell { story = story.read(sessions, now); reading = reading.read(sessions, now) }
    }
    private fun show(isStill: Boolean = false) {
        screen.mainClock.autoAdvance = false
        screen.setContent { HiveTheme { HivePage(reading, story, null, others = {}, isStill = isStill, clock = { now }) { _, _, _ -> } } }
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
}
