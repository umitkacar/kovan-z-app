package io.github.umitkacar.kovanz.hive

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.Commands
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.WithCommands
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.isReadAloud
import io.github.umitkacar.kovanz.ledTo
import io.github.umitkacar.kovanz.link.There
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page between two computers: what it says, when its button counts, and where that lies. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class RoundBetweenTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val all = RoundOverAll()
    private val round = Round()
    private var reading by mutableStateOf(HiveReading())
    private var others by mutableStateOf(emptyList<Pair<String, There>>())
    private val goneTo = mutableListOf<String>()
    private var again = 0
    private val further = RoundFurther(all, "garden", { others }, { "$it-pc" }, { emptySet() }, { to, _ -> goneTo += to }, { true }) {}

    private fun pane(id: String, state: State = State.BLOCKED) =
        Pane(id, "agent$id", "claude", state, null, state == State.DONE, Reach(AgentId("p$id", "1.1"), true, null, state == State.BLOCKED, null, emptyList(), pin = "p$id", doneMs = 100))
    private fun reads(vararg panes: Pane, hole: Boolean = false) = phone.runOnIdle {
        reading = HiveReading().read(listOf(Session("$0", "work", panes.toList())) + if (hole) listOf(Session("$1", "play", emptyList(), isUnavailable = true)) else emptyList(), 1, SystemClock.elapsedRealtime(), Inbox(emptyList(), emptyList(), true))
    }
    private fun passes(ms: Long = 700) { phone.mainClock.advanceTimeBy(ms); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); phone.waitForIdle() }
    private fun button() = phone.onNodeWithTag("between-goes")
    private fun says(words: String) = phone.onNodeWithTag("between-says").assertTextEquals(words)

    /** The person has just left one computer for the next. */
    @Before fun leaves() {
        all.begin("attic")
        reads()
        assertTrue(all.leave("garden", Round(), reading, listOf("garden" to There.Some(2, true))))
        phone.runOnIdle { reading = HiveReading() }
        passes(1)
    }
    private fun show() {
        phone.setContent { HiveTheme { Box(Modifier.fillMaxSize().padding(top = 40.dp)) { RoundBetween(further, round, reading) { again += 1 } } } }
        phone.waitForIdle()
    }

    /** It names the computer and no question, and a thumb that taps twice goes no further. */
    @Test fun theButtonCountsAMomentBehindTheFirstReading() {
        show()
        phone.onNodeWithTag("between-name").assertTextEquals("garden-pc")
        says("Looking who needs you there…")
        passes()
        button().assertIsNotEnabled()
        reads(pane("%1"), pane("%2"))
        says("2 agents need you")
        button().assertIsNotEnabled().performClick()
        assertNull("too early", all.leadsTo)
        passes()
        reads(pane("%1"), pane("%2"), pane("%3"))
        says("3 agents need you")
        button().assertIsNotEnabled()
        passes()
        button().assertIsEnabled().assertTextEquals("Continue").performClick()
        phone.waitForIdle()
        assertEquals("p%1" to "p%1", all.leadsTo!!.second.reach!!.agent!!.pin to round.here!!.agent.pin)
        says("3 agents need you")
        button().assertIsNotEnabled()
    }

    /** The command alone does not say where it runs, so the name is heard before anything else of that computer. */
    @Test fun byEarTheNameOfTheComputerComesFirst() {
        phone.activity.isReadAloud()
        phone.mainClock.autoAdvance = false
        phone.setContent { HiveTheme { RoundBetween(further, round, reading) {} } }
        phone.mainClock.advanceTimeBy(500)
        phone.waitForIdle()
        assertEquals(listOf("garden-pc"), phone.ledTo())
        phone.mainClock.autoAdvance = true
    }

    /** A key that is held down goes no further, and the place of the keys is on no button. */
    @Test fun aHeldKeyDoesNotPassThePage() {
        val keys = Commands()
        phone.setContent { HiveTheme { WithCommands(keys) { RoundBetween(further, round, reading) {} } } }
        fun ctrlJ(repeat: Int) { phone.runOnUiThread { keys.down(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_J, repeat, KeyEvent.META_CTRL_ON, 1, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD)) }; phone.waitForIdle() }
        reads(pane("%1"))
        ctrlJ(0)
        assertNull("it does not count yet", all.leadsTo)
        for (n in 1..5) { ctrlJ(n); passes() }
        assertNull("the same press goes on", all.leadsTo)
        assertTrue("no button has the focus: ${phone.ledTo()}", phone.ledTo().none { "Continue" in it })
        ctrlJ(0)
        assertEquals("p%1", all.leadsTo!!.second.reach!!.agent!!.pin)
    }

    private fun heard() = phone.onNodeWithTag("between-heard").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()

    /** For the eye the texts stand one under the other. The ear gets where it goes next with the word, and the end when it is known. */
    @Test fun theEarHearsWhereItGoesAndHowItEnds() {
        others = listOf("attic" to There.Nobody, "cellar" to There.Some(1, true))
        show()
        assertEquals("the ear is led to the name first", "", heard())
        passes(900)
        assertEquals("Looking who needs you there…", heard())
        reads(pane("%1", State.WORKING))
        passes(300)
        assertEquals("Nobody on garden-pc is waiting for your answer. Next computer: cellar-pc", heard())
        phone.runOnIdle { others = listOf("attic" to There.Unknown, "cellar" to There.Nobody) }
        passes(300)
        phone.runOnIdle { others = listOf("attic" to There.Silent, "cellar" to There.Nobody) }
        passes(300)
        assertEquals("the end alone, for the rest was heard", "Seen on 2 of 3 computers. attic-pc does not answer.", heard())
    }

    /** Whoever was quicker at the desk leaves an empty hive, and nobody is led there. */
    @Test fun whereNobodyWaitsAnyMoreTheWayGoesOn() {
        others = listOf("attic" to There.Nobody, "cellar" to There.Some(1, true))
        show()
        reads(pane("%1", State.WORKING))
        says("Nobody on garden-pc is waiting for your answer.")
        phone.onNodeWithText("Next computer: cellar-pc").assertExists()
        passes()
        button().assertIsEnabled().performClick()
        assertEquals(listOf("cellar"), goneTo)
    }

    @Test fun whereSomethingCouldNotBeReadNobodySaysThatNobodyWaits() {
        show()
        reads(hole = true)
        says("Somebody may still be waiting on garden-pc.")
        phone.onNodeWithText("Nobody is waiting for your answer any more.").assertDoesNotExist()
        phone.onNodeWithText("To its hive").performClick()
        assertNull(all.place)
    }

    /** She needs nobody. Something of the person is in doubt there, and that alone leads them back. */
    @Test fun aDoubtIsNotSaidAsSomebodyWhoWaits() {
        val round = Round()
        reads(pane("%1"))
        phone.runOnIdle {
            all.goOn(round, reading)
            assertTrue(all.leave("attic", round, reading, listOf("attic" to There.Some(1, true)), Round.Mine(isInDoubt = true)))
            assertTrue(all.pass("garden", reading, listOf("garden" to There.Nobody)))
        }
        passes(1)
        show()
        reads(pane("%1", State.WORKING))
        says("It is not certain whether your answer or message arrived.")
        passes()
        button().assertIsEnabled().assertTextEquals("Continue").performClick()
        assertEquals("p%1", all.leadsTo!!.second.reach!!.agent!!.pin)
    }

    /** It is named after a while, and is never one on which nobody waits. */
    @Test fun aSilentComputerIsNamedAndHoldsNobody() {
        others = listOf("attic" to There.Nobody, "cellar" to There.Some(1, true))
        show()
        repeat(13) { passes(1_000) }
        says("garden-pc does not answer.")
        phone.onNodeWithText("Try again").performClick()
        assertEquals(1, again)
        passes()
        button().assertTextEquals("Continue without it").performClick()
        assertEquals(listOf("cellar"), goneTo)
    }

    @Test fun theEndNamesTheOneThatDoesNotAnswer() {
        others = listOf("attic" to There.Nobody, "cellar" to There.Silent)
        show()
        reads(pane("%1", State.WORKING))
        phone.waitForIdle()
        phone.onNodeWithText("Seen on 2 of 3 computers.").assertExists()
        phone.onNodeWithText("cellar-pc does not answer.").assertExists()
        phone.runOnIdle { others = listOf("attic" to There.Nobody, "cellar" to There.Nobody) }
        phone.onNodeWithText("Nobody is waiting for your answer any more.").assertExists()
        phone.onNodeWithText("You have seen them all.").assertDoesNotExist()
        passes()
        button().assertTextEquals("Close").performClick()
        assertNull(all.place)
    }

    /** An error waits for no answer. The hive goes on counting her as somebody who needs the person, so this page does not say that nobody does. */
    @Test fun behindAnErrorThatWasLookedAtItSpeaksOfAnswersAlone() {
        val round = Round()
        val failed = pane("%1", State.UNKNOWN).copy(detail = "last_turn_failed")
        reads(failed)
        phone.runOnIdle {
            all.goOn(round, reading)
            assertTrue(all.leave("attic", round, reading, listOf("attic" to There.Some(1, true))))
            others = listOf("garden" to There.Some(1, true, failed = 1))
        }
        passes(1)
        show()
        reads(pane("%2", State.WORKING))
        phone.onNodeWithText("Nobody is waiting for your answer any more.").assertExists()
        // Somebody asks there now, and is answered at the desk before the person comes.
        phone.runOnIdle {
            assertTrue(all.pass("garden", reading, listOf("garden" to There.Some(2, true, failed = 1))))
            others = listOf("attic" to There.Nobody)
            // The clock of a test may stand still, and what was read of the attic would count here.
            reading = HiveReading()
        }
        passes(1)
        reads(failed)
        says("Nobody on garden-pc is waiting for your answer.")
        phone.onNodeWithText("Nobody is waiting for your answer any more.").assertExists()
    }

    /** The thumb is there already, and no yes of the next page may come to lie under it. */
    @Test fun theButtonLiesWhereTheButtonOfTheRowLay() {
        val density = phone.activity.resources.displayMetrics.density
        all.buttonAt = Rect(300 * density, 700 * density, 390 * density, 748 * density)
        show()
        val at = button().fetchSemanticsNode().boundsInWindow
        assertEquals("its end", 390 * density, at.right, 1.5f)
        assertEquals("its middle", 724 * density, at.center.y, 1.5f)
    }

    /** After a turn of the phone the old place lies outside. */
    @Test fun aPlaceOutsideOfTheGlassIsBroughtBack() {
        all.buttonAt = Rect(9_000f, 9_000f, 9_100f, 9_050f)
        show()
        val page = phone.onNodeWithTag("between").fetchSemanticsNode().boundsInWindow
        val at = button().fetchSemanticsNode().boundsInWindow
        assertTrue("$at in $page", at.right <= page.right + 1 && at.bottom <= page.bottom + 1 && at.width > 0)
        assertEquals(1, phone.onAllNodesWithTag("between-goes").fetchSemanticsNodes().size)
    }
}
