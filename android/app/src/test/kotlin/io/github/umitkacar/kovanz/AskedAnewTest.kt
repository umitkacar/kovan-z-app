package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.joy.AppGate
import io.github.umitkacar.kovanz.joy.BehindTheDoor
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.link.Unpair
import io.github.umitkacar.kovanz.talk.GivenCard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The person opens another app and comes back. */
internal fun ActivityScenario<*>.goesAndComesBack() { moveToState(Lifecycle.State.CREATED); moveToState(Lifecycle.State.RESUMED) }

/** A question whose yes cannot be taken back is open, and the person leaves the app. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class AskedAnewTest {
    @get:Rule val phone = createEmptyComposeRule()
    private lateinit var shown: ActivityScenario<ComponentActivity>
    @Before fun open() { shown = ActivityScenario.launch(ComponentActivity::class.java) }
    @After fun close() = shown.close()
    private val done = mutableListOf<String>()
    private val question = "Forget the pairing on this phone?"

    private fun draw(page: @Composable () -> Unit) { shown.onActivity { it.setContent { HiveTheme { page() } } }; phone.waitForIdle() }
    private fun has(text: String) = phone.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun asks() {
        phone.onNodeWithText("Unpair this phone").performClick()
        phone.waitForIdle()
        assertEquals(true, has(question))
    }
    private fun saysYes() {
        phone.mainClock.advanceTimeBy(700)
        phone.onNodeWithText("Unpair").performClick()
        phone.waitForIdle()
        assertEquals(listOf("unpaired"), done)
    }

    @Test fun whoeverComesBackAsksAnew() {
        draw { Unpair { done += "unpaired" } }
        asks()
        shown.goesAndComesBack()
        phone.waitForIdle()
        assertEquals("the question is gone, and nothing was done", false to 0, has(question) to done.size)
        asks()
        saysYes()
    }

    /** What is behind the door comes back as it was. An open question is no part of that. */
    @Test fun behindTheDoorNoQuestionWaits() {
        val asked = mutableListOf<(Boolean) -> Unit>()
        val owner = object : Owner {
            override val asksOnAPageOfItsOwn = false
            override fun ask(answer: (Boolean) -> Unit) { asked += answer }
        }
        val gate = AppGate(isNeeded = true)
        fun opens() { shown.onActivity { asked.last()(true) }; phone.waitForIdle() }
        draw { BehindTheDoor(gate, isNeeded = true, owner) { Unpair { done += "unpaired" } } }
        opens()
        asks()
        shown.goesAndComesBack()
        phone.waitForIdle()
        assertEquals("the door has closed", true, has("The hive is closed"))
        opens()
        assertEquals(false to true, has(question) to has("Unpair this phone"))
    }

    /** The same hand holds the phone, only the other way round. */
    @Test fun aTurnedPhoneKeepsTheQuestion() {
        // One page, drawn twice: what is saved is found again by its place, and that of another one is another.
        val page: @Composable () -> Unit = { Unpair { done += "unpaired" } }
        draw(page)
        asks()
        shown.recreate()
        draw(page)
        assertEquals(true, has(question))
        saysYes()
    }

    /** A call or the shade lies over the app, and the app still stands on the glass. */
    @Test fun underTheShadeTheQuestionStays() {
        draw { Unpair { done += "unpaired" } }
        asks()
        shown.moveToState(Lifecycle.State.STARTED)
        shown.moveToState(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertEquals(true, has(question))
    }

    @Test fun aFileThatShallLeaveTheTalk() {
        val file = GivenFile("a".repeat(32), "notes.txt", FileKind.TEXT, 5, "b".repeat(64), 1)
        draw { GivenCard(file, isLoading = false, trouble = null, open = {}) { done += "taken out" } }
        phone.onNodeWithTag("given").performSemanticsAction(SemanticsActions.OnLongClick)
        phone.waitForIdle()
        assertEquals(true, has("Take it out of the talk"))
        shown.goesAndComesBack()
        phone.waitForIdle()
        assertEquals(false to 0, has("Take it out of the talk") to done.size)
    }
}
