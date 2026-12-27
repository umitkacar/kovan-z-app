package io.github.umitkacar.kovanz.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.ComputerCheck
import io.github.umitkacar.kovanz.contract.ComputerCheck.State
import io.github.umitkacar.kovanz.contract.ComputerCheck.Subject
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.ConnectionCheck
import io.github.umitkacar.kovanz.link.ConnectionReport
import io.github.umitkacar.kovanz.link.ConnectionReport.Way
import io.github.umitkacar.kovanz.link.ConnectionReport.Word
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page of the connection check: what it says, and when it asks. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w400dp-h1600dp")
class CheckPageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val ways = listOf(Way(Address("192.168.0.20", 8765), answers = true, isUsed = true), Way(Address("100.64.0.7", 8765), answers = true, isUsed = false))
    private fun checks(vararg other: ComputerCheck) = Word.Checks(Subject.entries.map { subject -> other.firstOrNull { it.subject == subject } ?: ComputerCheck(subject, State.OK) }, "kovan 1.2")
    private var answer: ConnectionReport? = ConnectionReport(ways, checks())
    private var held: CompletableDeferred<Unit>? = null
    private var asked = 0
    private val check = ConnectionCheck(MainScope()) { asked += 1; held?.await(); answer }
    private val turns = StateRestorationTester(screen)
    private fun show() { turns.setContent { HiveTheme { CheckPage(check) {} } }; screen.waitForIdle() }
    private fun texts(tag: String) = screen.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }

    @Test fun whatIsInOrderIsSaid() {
        show()
        assertEquals(emptyList<String>(), texts("trouble"))
        assertEquals(listOf("Everything that the phone needs is there.", "KOVAN answers.", "Claude Code is found. Whether it is signed in, the computer cannot tell.",
            "Allow and Deny come to the phone. Sessions that began before the setting do not use it."), texts("good"))
        assertEquals(listOf("Wi-Fi|192.168.0.20:8765|in use", "Tailscale|100.64.0.7:8765|answers"), texts("way"))
        screen.onNodeWithText("kovan 1.2").assertExists()
    }

    @Test fun whatIsNotInOrderComesFirstAndNothingElseIsCalledGood() {
        answer = ConnectionReport(ways.map { it.copy(answers = it.isUsed) }, checks(ComputerCheck(Subject.KOVAN, State.OFF), ComputerCheck(Subject.CLAUDE, State.UNKNOWN), ComputerCheck(Subject.QUESTIONS, State.OFF)))
        show()
        assertEquals(listOf("KOVAN does not answer. Type on the computer: kovan doctor", "Whether Claude Code is there, the computer cannot tell.",
            "Allow and Deny do not come to the phone. Type on the computer: kovan-app hook --print claude",
            "Tailscale is open at the computer but does not answer this phone. Outside you need it: is it on in the phone, with the same account?"), texts("trouble"))
        assertEquals(emptyList<String>(), texts("good"))
        assertEquals("Tailscale|100.64.0.7:8765|no answer from here", texts("way").last())
    }

    /** The address is what the person compares with the one at the computer. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "en-rUS-w320dp-h1600dp", fontScale = 2f) fun inTheLargestLettersTheAddressIsWhole() {
        answer = ConnectionReport(ways.map { it.copy(answers = it.isUsed) }, checks())
        show()
        for (words in listOf("192.168.0.20:8765", "100.64.0.7:8765", "in use", "no answer from here")) screen.isWhole(words, lines = 2)
        assertEquals(listOf("Wi-Fi|192.168.0.20:8765|in use", "Tailscale|100.64.0.7:8765|no answer from here"), texts("way"))
    }

    /** Each way that is gone is called by its own name: the person does something else about it. */
    @Test fun anAddressThatTheComputerHasLost() {
        val gone = checks(ComputerCheck(Subject.WIFI, State.OFF), ComputerCheck(Subject.TAILSCALE, State.OFF))
        answer = ConnectionReport(ways, gone)
        show()
        assertEquals(listOf("The computer has lost its address in the Wi-Fi. Is it on the network?", "Tailscale is off at the computer. Outside, the phone does not find it then."), texts("trouble"))
    }

    @Test fun aSilentComputerCanHaveFourReasons() {
        answer = ConnectionReport(ways.map { it.copy(answers = false, isUsed = false) }, Word.Silent)
        show()
        assertEquals(listOf("The computer does not answer. One of these is the reason:|It sleeps or is switched off.|The window with kovan-app serve is closed.|" +
            "Away from home: Tailscale is off, on the phone or on the computer.|The phone is on another network."), texts("trouble"))
        screen.onNodeWithText("On the computer").assertDoesNotExist()
    }

    /** It asks when the page opens and when the person says so. A turn of the phone is neither. */
    @Test fun nobodyIsAskedWithoutThePerson() {
        held = CompletableDeferred()
        show()
        assertEquals(1, asked)
        screen.onNodeWithTag("again").assertIsNotEnabled()
        screen.runOnIdle { check.look() }
        screen.waitForIdle()
        assertEquals("one look at a time", 1, asked)
        screen.runOnIdle { held!!.complete(Unit) }
        screen.waitForIdle()
        turns.emulateSavedInstanceStateRestore()
        screen.waitForIdle()
        assertEquals("the phone was turned", 1 to 4, asked to texts("good").size)
        answer = ConnectionReport(ways, Word.Clock)
        screen.onNodeWithTag("again").performScrollTo().assertIsEnabled().performClick()
        screen.waitForIdle()
        assertEquals(2 to listOf("The clocks of the phone and the computer are too far apart. Let both set the time by themselves."), asked to texts("trouble"))
    }
}
