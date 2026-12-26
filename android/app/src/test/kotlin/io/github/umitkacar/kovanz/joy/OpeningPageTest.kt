package io.github.umitkacar.kovanz.joy

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The opening on the screen: it is drawn, it ends, and a tap or a reader's touch ends it sooner. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class OpeningPageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val told = mutableListOf<String>()

    private fun show(kind: OpeningRun.Kind, prepare: suspend (BeePictures) -> Unit = { it.prepareOpening() }) {
        screen.mainClock.autoAdvance = false
        screen.setContent { Box { Text("the app"); Opening(kind, { told += "begins at $it" }, { told += "leaves" }, { told += "end" }, prepare) } }
        screen.mainClock.advanceTimeByFrame()
    }
    private fun opening() = screen.onNodeWithContentDescription("Hive-Z")
    private fun colours() = opening().captureToImage().toPixelMap().let { map -> (0 until map.height step 8).flatMap { y -> (0 until map.width step 8).map { x -> map[x, y] } }.toSet().size }

    @Test fun itIsDrawnAndEndsByItself() {
        show(OpeningRun.Kind.MOVES)
        screen.mainClock.advanceTimeBy(2_300)
        assertEquals(listOf("begins at 0"), told)
        assertTrue("the hive, the bees and the lights: ${colours()} colours", colours() > 300)
        screen.mainClock.advanceTimeBy(800)
        assertEquals(listOf("begins at 0", "end"), told)
    }

    /** A slow phone: the scene and its sound wait for the pictures, and a tap goes in all the same. */
    @Test fun nothingBeginsBeforeThePicturesAreThere() {
        show(OpeningRun.Kind.MOVES) { awaitCancellation() }
        screen.mainClock.advanceTimeBy(5_000)
        assertEquals(emptyList<String>(), told)
        assertEquals("the ground of the app, and nothing else", 1, colours())
        opening().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("end"), told)
    }

    @Test fun aTapGoesInAtOnce() {
        show(OpeningRun.Kind.MOVES)
        screen.mainClock.advanceTimeBy(500)
        opening().performTouchInput { click() }
        screen.mainClock.advanceTimeBy(500)
        assertEquals(listOf("begins at 0", "leaves", "end"), told)
    }

    @Test fun whoSavesPowerSeesOnePictureWithoutASound() {
        show(OpeningRun.Kind.STILL)
        assertTrue(colours() > 300)
        assertEquals(emptyList<String>(), told)
        screen.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("end"), told)
    }

    @Test fun whoWantsNoMovementIsInAtOnce() {
        show(OpeningRun.Kind.NONE)
        screen.mainClock.advanceTimeBy(50)
        assertEquals(listOf("end"), told)
        opening().assertDoesNotExist()
    }

    @Test fun aReadersTouchEndsIt() {
        show(OpeningRun.Kind.MOVES)
        assertEquals("skip the opening", opening().fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        opening().performSemanticsAction(SemanticsActions.OnClick)
        screen.mainClock.advanceTimeByFrame()
        assertEquals("end", told.last())
    }
}
