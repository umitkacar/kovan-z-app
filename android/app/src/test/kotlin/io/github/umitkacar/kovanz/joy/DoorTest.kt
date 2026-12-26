package io.github.umitkacar.kovanz.joy

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The door on the screen. The owner here answers when the test says so; whether a phone knows a finger is seen on a phone alone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class DoorTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val gate = AppGate(isNeeded = true)
    private val asked = mutableListOf<(Boolean) -> Unit>()
    private val owner = object : Owner {
        override val asksOnAPageOfItsOwn = false
        override fun ask(answer: (Boolean) -> Unit) { asked += answer }
    }

    private var isNeeded by mutableStateOf(true)
    private fun show() = screen.setContent { BehindTheDoor(gate, isNeeded, owner) { Text("a talk") } }
    private fun answer(isOwner: Boolean) { screen.runOnIdle { asked.last()(isOwner) }; screen.waitForIdle() }
    private fun goAway() { screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED); screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED); screen.waitForIdle() }

    @Test fun nothingOfTheHiveIsThereBeforeTheOwnerIs() {
        show()
        screen.onNodeWithText("a talk").assertDoesNotExist()
        screen.onNodeWithText("Open the hive").assertIsNotEnabled()
        answer(true)
        screen.onNodeWithText("a talk").assertExists()
        screen.onNodeWithText("The hive is closed").assertDoesNotExist()
    }

    @Test fun afterANoThePersonAsks() {
        show()
        answer(false)
        assertEquals("the question does not come back by itself", 1, asked.size)
        screen.onNodeWithText("Open the hive").assertIsEnabled().performClick()
        assertEquals(2, asked.size)
        answer(true)
        screen.onNodeWithText("a talk").assertExists()
    }

    /** The sign says nothing that the phone has not said: this owner names none. */
    @Test fun theButtonShowsHowThePhoneKnowsItsOwner() {
        show()
        screen.onNodeWithTag("owner-LOCK", useUnmergedTree = true).assertExists()
    }

    /** A wrong sign is worse than none: the finger or the face stands there only when the phone can ask for nothing else but the PIN. */
    @Test fun theSignIsNeverAGuess() {
        assertEquals(OwnerSign.FINGER, OwnerSign.of(knowsOne = true, hasFinger = true, hasFace = false, hasEye = false))
        assertEquals(OwnerSign.FACE, OwnerSign.of(knowsOne = true, hasFinger = false, hasFace = true, hasEye = false))
        assertEquals("either of them", OwnerSign.LOCK, OwnerSign.of(knowsOne = true, hasFinger = true, hasFace = true, hasEye = false))
        for ((finger, face) in listOf(true to false, false to true, false to false)) assertEquals("or an eye", OwnerSign.LOCK, OwnerSign.of(knowsOne = true, hasFinger = finger, hasFace = face, hasEye = true))
        assertEquals("something else", OwnerSign.LOCK, OwnerSign.of(knowsOne = true, hasFinger = false, hasFace = false, hasEye = false))
        assertEquals("the PIN alone", OwnerSign.LOCK, OwnerSign.of(knowsOne = false, hasFinger = true, hasFace = false, hasEye = false))
    }

    @Test fun whoeverLeavesClosesTheDoor() {
        show()
        answer(true)
        goAway()
        screen.onNodeWithText("a talk").assertDoesNotExist()
        assertEquals("it asks anew", 2, asked.size)
        screen.runOnIdle { asked.first()(true) }
        screen.onNodeWithText("a talk").assertDoesNotExist()
    }

    /** The pairing was taken off, or the phone only watches now: nobody stands before a door that guards nothing. */
    @Test fun aDoorThatIsNoLongerNeededOpens() {
        show()
        screen.onNodeWithText("The hive is closed").assertExists()
        screen.runOnIdle { isNeeded = false }
        screen.waitForIdle()
        screen.onNodeWithText("a talk").assertExists()
        screen.onNodeWithText("The hive is closed").assertDoesNotExist()
    }

    @Test fun aTurnOfThePhoneAndTheQuestionItselfDoNotCloseIt() {
        assertFalse(closesBehind(isTurning = true, isAsking = false, asksOnAPageOfItsOwn = false))
        assertFalse("Android 10", closesBehind(isTurning = false, isAsking = true, asksOnAPageOfItsOwn = true))
        assertTrue(closesBehind(isTurning = false, isAsking = true, asksOnAPageOfItsOwn = false))
        assertTrue(closesBehind(isTurning = false, isAsking = false, asksOnAPageOfItsOwn = true))
    }
}
