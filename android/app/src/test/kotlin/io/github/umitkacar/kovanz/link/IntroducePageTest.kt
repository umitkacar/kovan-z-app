package io.github.umitkacar.kovanz.link

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.colourOf
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Refusal.Why
import io.github.umitkacar.kovanz.link.IntroductionRoom.Failure
import io.github.umitkacar.kovanz.link.IntroductionRoom.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the person reads before, while and after one computer brings the phone to another one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class IntroducePageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val new = PairedComputer(listOf(Address("100.64.0.9", 8765)), "0123456789abcdef".repeat(4), "0123456789abcdef", "studio-mac", "key")
    private val offer = Offer.read("kovan://pair?v=1&host=100.64.0.9&port=8765&fp=${new.fingerprint}&code=${"A".repeat(43)}")
    private val done = mutableListOf<String>()
    private var phase by mutableStateOf<Phase>(Phase.Idle)

    private fun show() = screen.setContent { IntroducePage(phase, "studio\u202E", "desk", { "studio at home" }, { done += "begin" }, { done += "go on" }, { done += "open ${it.key}" }) { done += "close" } }
    private fun has(text: String) = screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun firstItSaysWhomThePersonTrusts() {
        show()
        screen.onNodeWithContentDescription("From desk to studio").assertExists()
        screen.onNodeWithText("You trust studio because desk says that it is studio. If you are not sure of desk, scan the code at studio instead.").assertExists()
        screen.onNodeWithText("Add studio").performScrollTo().performClick()
        assertEquals(listOf("begin"), done)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h900dp") fun inTurkishEachNameStandsInItsPlace() {
        show()
        screen.onNodeWithText("studio adlı bilgisayara, desk onun studio olduğunu söylediği için güveniyorsunuz. desk konusunda emin değilseniz bunun yerine studio ekranındaki kodu okutun.").assertExists()
        phase = Phase.Calls
        screen.onNodeWithText("desk, studio ile konuşuyor…").assertExists()
    }

    @Test fun whileItRunsNobodyLeavesBySlip() {
        show()
        for ((now, words) in listOf(Phase.AsksOwner to "Waiting for you…", Phase.Calls to "desk calls studio…", Phase.Pairs to "Pairing…")) {
            phase = now
            screen.onNodeWithText(words).assertExists()
            assertTrue(words, !has("Close") && !has("Add studio"))
            screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
            screen.waitForIdle()
        }
        assertEquals(emptyList<String>(), done)
        phase = Phase.Failed(Failure.NoAnswer)
        screen.waitForIdle()
        screen.runOnUiThread { screen.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(listOf("close"), done)
    }

    @Test fun theNewOneOpensByTheirOwnHand() {
        phase = Phase.Done(new)
        show()
        screen.onNodeWithText("studio at home is on this phone.").assertExists()
        screen.onNodeWithTag("signs").assertTextEquals("0123 4567 89ab cdef")
        screen.onNodeWithText("Open its hive").performClick()
        assertEquals(listOf("open key"), done)
    }

    @Test fun aKnownNameIsAskedAboutFirst() {
        phase = Phase.SameName(offer)
        show()
        screen.onNodeWithText("A computer of this name shows another certificate. If you have set it up again, pair it anew; the old entry stays until you take it off.").assertExists()
        screen.onNodeWithText("Pair").performClick()
        assertEquals(listOf("go on"), done)
    }

    /** Coral says that an agent needs the person, and here none does: a warning is honey, and what did not go is red. */
    @Test fun noWordHereHasTheColourOfAnAgentWhoWaits() {
        lateinit var colors: Palette
        screen.setContent { colors = LocalPalette.current; IntroducePage(phase, "studio", "desk", { "studio at home" }, {}, {}, {}) {} }
        phase = Phase.SameName(offer)
        assertEquals(colors.honey, screen.colourOf("A computer of this name shows another certificate."))
        phase = Phase.Failed(Failure.NoAnswer)
        assertEquals(colors.danger, screen.colourOf("desk did not answer."))
    }

    @Test fun eachFailureSaysWhatToDo() {
        show()
        for ((failure, words) in listOf(
            Failure.NoLock to "Set a passcode for this phone first. Without one it cannot tell that it is you. The code at studio can be scanned all the same.",
            Failure.NotYou to "The phone did not recognise you. Nothing was asked.",
            Failure.Not(Why.NO_NAME) to "desk does not know studio any more.",
            Failure.Not(Why.NO_WAY) to "desk could not reach studio without a question. Look whether SSH works between them without a password.",
            Failure.Not(Why.NO_HOST) to "No KOVAN app server answers on studio, or it is an older one. Start it there, then try again.",
            Failure.Not(Why.OFF) to "Introductions are switched off on studio. Scan its code instead.",
            Failure.Not(Why.ITSELF) to "That is the same computer.",
            Failure.Busy to "desk is bringing somebody else at the moment. Try again shortly.",
            Failure.NotAllowed to "desk does not allow this phone to do that.",
            Failure.NoAnswer to "desk did not answer.",
            Failure.Known to "This computer is paired already. Nothing was changed.",
            Failure.NoRoom to "Eight computers are the most. Take one off first.",
            Failure.OutOfReach(false) to "studio is ready, but this phone cannot reach it from here. It may stand in another network.",
            Failure.OutOfReach(true) to "studio is ready, but this phone cannot reach it from here. It may stand in another network. If kovan-app devices names this phone there, take it off.",
            Failure.Refused to "studio did not take the phone: the time was over. Try again.",
            Failure.NotSaved to "This phone could not keep the pairing. On studio, take the phone off again: kovan-app devices shows its ID, kovan-app revoke ID does it.",
            Failure.NoKey(NoSignature.Why.NO_SCREEN_LOCK) to "First set a screen lock on this phone: a PIN, a pattern or a password. Then pair it.",
            Failure.NoKey(NoSignature.Why.NOT_RELEASED) to "Unlock the phone once with your PIN, pattern or password. Then try again.",
            Failure.NoKey(NoSignature.Why.FAILED) to "The phone could not use its key, so nothing was sent. Lock the phone, unlock it with your PIN, pattern or password, and try again.",
        )) {
            phase = Phase.Failed(failure)
            screen.onNodeWithTag("said").assertTextEquals(words)
            val isTheSameEnd = failure in setOf(Failure.Known, Failure.NoRoom, Failure.NotAllowed, Failure.Not(Why.ITSELF), Failure.Not(Why.NO_NAME))
            assertEquals("$failure", !isTheSameEnd, has("Add studio"))
        }
    }
}
