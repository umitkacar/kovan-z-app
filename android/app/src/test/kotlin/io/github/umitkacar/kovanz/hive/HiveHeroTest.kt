package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The header above the comb: what it says, and that it lives. Whether it is beautiful is seen on a phone alone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class HiveHeroTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private var now = 1_778_307_200_000L
    private var story by mutableStateOf(HiveStory())

    /** On the thread of the screen, and told to it at once: with a clock that stands still nobody else would tell it, and the old picture stood there now and then. */
    private fun tell(next: HiveStory) { screen.runOnUiThread { story = next; Snapshot.sendApplyNotifications() } }
    private fun reads(vararg states: Pane.State) {
        now += 3_000
        tell(story.read(listOf(Session("$1", "main", states.mapIndexed { i, state -> pane("%$i", state) })), now))
    }
    private fun show(isStill: Boolean = false) {
        screen.mainClock.autoAdvance = false
        screen.setContent { HiveHero(story, isStill = isStill, clock = { now }, prepare = { it.prepareHive() }) }
        frame()
    }
    /** A little later, as a phone draws it. */
    private fun frame(ms: Long = 0) { now += ms; screen.mainClock.advanceTimeBy(200) }
    private fun says(vararg texts: String) = texts.forEach { screen.onNodeWithText(it).assertExists() }
    private fun picture(): List<Int> = screen.onNodeWithTag("living-hive").captureToImage().toPixelMap().let { map -> (0 until map.height step 6).flatMap { y -> (0 until map.width step 6).map { x -> map[x, y].hashCode() } } }
    private fun difference(a: List<Int>, b: List<Int>) = a.zip(b).count { (x, y) -> x != y }

    @Test fun whoWaitsComesBeforeWhoWorks() {
        reads(Pane.State.WORKING, Pane.State.BLOCKED, Pane.State.IDLE, Pane.State.DONE)
        show()
        says("1 agent needs you", "1 working · 1 standby · 1 done")
    }

    @Test fun whoseTurnHasFailedIsCountedWithWhoeverAsks() {
        val panes = listOf(pane("%0", Pane.State.BLOCKED), pane("%1", Pane.State.UNKNOWN).copy(detail = "last_turn_failed"), pane("%2", Pane.State.WORKING))
        tell(story.read(listOf(Session("$1", "main", panes)), now))
        show()
        says("2 agents need you", "1 working")
    }

    @Test fun anEmptyHiveAndAQuietOne() {
        reads()
        show()
        says("The hive is empty", "No agents to show")
        reads(Pane.State.IDLE)
        frame()
        says("The hive is resting", "1 standby")
        reads(Pane.State.BLOCKED)
        frame()
        says("1 agent needs you", "Nobody else is at work")
    }

    /** Old numbers must not look like those of now. */
    @Test fun aComputerThatDoesNotAnswerIsNamed() {
        reads(Pane.State.WORKING)
        tell(story.lostTheComputer())
        show()
        says("The hive is out of reach", "Last reading: 1 working")
        val before = picture()
        frame(2_000)
        assertEquals("nobody moves", 0, difference(before, picture()))
    }

    /** "No reading yet" stood here under a bar that named the time of the last reading. */
    @Test fun aSilentComputerSaysWhatTheLastReadingSaid() {
        fun silent(vararg states: Pane.State) { reads(*states); tell(story.lostTheComputer()); frame() }
        tell(story.lostTheComputer())
        show()
        says("The hive is out of reach", "No reading yet")
        silent()
        says("Last reading: no agents")
        silent(Pane.State.BLOCKED)
        says("Last reading: 1 agent needs you")
        silent(Pane.State.WORKING, Pane.State.BLOCKED, Pane.State.BLOCKED)
        says("Last reading: 2 agents need you · 1 working")
        silent(Pane.State.DOWN)
        says("Last reading: 1 down")
    }

    @Test fun agentsWithoutABeeAreNotNobody() {
        reads(Pane.State.UNKNOWN, Pane.State.UNKNOWN, Pane.State.DOWN)
        show()
        says("The hive is quiet", "2 agents whose state is not known · 1 down")
        tell(HiveStory().read(listOf(Session("$1", "main", emptyList(), isUnavailable = true)), now))
        frame()
        says("The hive is quiet", "1 session that could not be read")
    }

    @Test fun aWorkerFliesAndAStillPictureStaysStill() {
        reads(Pane.State.WORKING, Pane.State.BLOCKED)
        show()
        frame(4_000)
        val before = picture()
        frame(700)
        assertTrue("somebody has moved", difference(before, picture()) > 20)
    }

    @Test fun whoWantsNoMovementSeesEverybodyInHerPlace() {
        reads(Pane.State.WORKING, Pane.State.BLOCKED)
        show(isStill = true)
        val before = picture()
        frame(700)
        assertEquals(0, difference(before, picture()))
        tell(HiveStory().read(emptyList(), now))
        frame()
        screen.onNodeWithText("The hive is empty").assertExists()
        assertFalse("with nobody it looks different", difference(before, picture()) < 20)
    }
}
