package io.github.umitkacar.kovanz.joy

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.isWhole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The film over the page. The film itself is a word here: a computer has no decoder of a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS")
class DanceFloorTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val silent = object : Speaker {
        override fun load(files: Collection<String>, then: () -> Unit) = then()
        override fun start(file: String, atMs: Long) = true
        override fun fade(file: String, overMs: Long) = Unit
        override fun lengthMs(file: String) = 0L
    }
    private val dance = Dance(Sounds(silent, { Surroundings(isInFront = true, isRingerOn = true) }, { SoundChoice() }, { "en" }, { 0 }, { _, _ -> }), { true }, { true }, { 1_000_000 })
    private var waiting by mutableIntStateOf(0)
    private var touches = 0

    private fun show(vararg names: String) {
        fun reading(state: Pane.State) = listOf(Session("$1", "main", names.mapIndexed { i, name -> Pane("%$i", name, "claude", state, null, false, null) }))
        val before = HiveStory().read(reading(Pane.State.WORKING), 0)
        screen.setContent {
            Box(Modifier.fillMaxSize().clickable { touches++ }) { Text("the page") }
            DanceFloor(dance, waiting) { _, _ -> Text("a film") }
        }
        screen.runOnIdle { dance.hears(before, before.read(reading(Pane.State.DONE), 3_000)) }
        screen.waitForIdle()
    }

    @Test fun itSaysWhoseWorkIsFinished() {
        show("ada")
        screen.onNodeWithText("a film").assertExists()
        screen.onNodeWithText("ada has finished").assertExists()
    }

    /** The second agent of a project has a "-2" behind its name. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "en-rUS-w320dp-h640dp") fun aLongNameIsWhole() {
        show("release-notes-for-the-web-shop-2")
        screen.isWhole("release-notes-for-the-web-shop-2 has finished", lines = 3)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun aLongNameIsWholeInTheLargestLetters() {
        show("release-notes-for-the-web-shop-2")
        screen.isWhole("release-notes-for-the-web-shop-2 has finished", lines = 7)
    }

    @Test fun manyAreCounted() {
        show("ada", "lodos")
        screen.onNodeWithText("2 agents have finished").assertExists()
    }

    /** A name is a word of the computer. */
    @Test fun nothingHiddenStandsInAName() {
        show("a\u202Eda\u200B")
        screen.onNodeWithText("a da has finished").assertExists()
    }

    @Test fun aTouchEndsItAndReachesNothingUnderIt() {
        show("ada")
        screen.onRoot().performTouchInput { click() }
        screen.waitForIdle()
        screen.onNodeWithText("a film").assertDoesNotExist()
        assertEquals(0, touches)
        screen.onRoot().performTouchInput { click() }
        screen.waitForIdle()
        assertEquals("the page is the person's again", 1, touches)
    }

    @Test fun aQuestionTakesTheFilmAway() {
        show("ada")
        screen.runOnIdle { waiting = 1 }
        screen.waitForIdle()
        screen.onNodeWithText("a film").assertDoesNotExist()
        assertNull(dance.show)
    }
}
