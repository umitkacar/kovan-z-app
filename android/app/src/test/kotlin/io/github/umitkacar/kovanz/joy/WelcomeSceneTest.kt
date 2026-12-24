package io.github.umitkacar.kovanz.joy

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.Worker
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WelcomeSceneTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val scene = WelcomeScene(400.0, 250.0)

    /** The same moment as on the iPhone. */
    @Test fun theStillPictureHasThreeAwayAndOneBeforeTheGate() {
        val bees = scene.bees(WelcomeScene.STILL)
        val door = scene.gate.middle
        assertEquals(4, bees.map { it.worker }.toSet().size)
        assertTrue("everybody is seen whole", bees.none { it.isInGate } && bees.all { it.alpha == 1.0 })
        val (near, away) = bees.sortedBy { hypot(it.at.x - door.x, it.at.y - door.y) }.let { it.first() to it.drop(1) }
        assertEquals("she has just left", Worker.SCOUT to false, near.worker to near.hasHoney)
        assertTrue(away.all { hypot(it.at.x - door.x, it.at.y - door.y) > scene.hive.width / 3 })
    }

    @Test fun everybodyStaysOnThePageAndComesHomeWithHoney() {
        for (step in 0..36_000) {
            val bees = scene.bees(step / 10.0)
            for (bee in bees) assertTrue("$bee", bee.at.x in 0.0..400.0 && bee.at.y in 0.0..250.0 && bee.alpha in 0.0..1.0 && !bee.heading.isNaN())
        }
        val scout = (0..90).map { scene.bees(it / 10.0).first() }
        assertTrue("she begins and ends in the gate", scout.first().isInGate && scout.last().isInGate)
        assertEquals("empty out, and home with honey", listOf(false, true), scout.map { it.hasHoney }.filterIndexed { i, has -> i == 0 || has != scout[i - 1].hasHoney }.take(2))
    }

    @Test fun itIsDrawn() {
        screen.setContent { HiveTheme(isNight = false) { WelcomeHive(Modifier.size(400.dp, 250.dp), isStill = true) } }
        fun colours() = screen.onNodeWithTag("welcome").captureToImage().toPixelMap().let { map -> (0 until map.height step 4).flatMap { y -> (0 until map.width step 4).map { x -> map[x, y] } }.toSet().size }
        screen.waitUntil(20_000) { screen.waitForIdle(); colours() > 300 }
    }
}
