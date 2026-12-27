package io.github.umitkacar.kovanz

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** A dark page is dark down to the edge of the glass: no strip of the light page behind it stays under the line of the gestures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EdgeOfTheGlassTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    private val light = 0xFFFBF6EC.toInt()
    private val paper = 0xFF100E0A.toInt()
    private val bar = 0xFF211B11.toInt()

    private fun word(id: Int) = phone.activity.getString(id)
    private fun until(done: () -> Boolean) = phone.waitUntil(20_000) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        phone.mainClock.advanceTimeBy(1_000)
        phone.waitForIdle()
        done()
    }
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }
    private fun stands(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private var camera = 0
    /** What the phone keeps for itself: the clock at the top, the line of the gestures below, and [side] for a camera. */
    private fun keeps(side: Int = camera) {
        camera = side
        phone.waitForIdle()
        phone.runOnUiThread {
            val glass = phone.activity.window.decorView
            fun px(dp: Int) = (dp * glass.resources.displayMetrics.density).toInt()
            ViewCompat.dispatchApplyWindowInsets(glass, WindowInsetsCompat.Builder().setInsets(Type.statusBars(), Insets.of(0, px(24), 0, 0))
                .setInsets(Type.navigationBars(), Insets.of(0, 0, 0, px(24))).setInsets(Type.displayCutout(), Insets.of(px(side), 0, 0, 0)).build())
        }
        phone.waitForIdle()
    }

    /** [beside]: below, where a list leaves its margin. In the middle a row can lie there. */
    private class Edges(val top: Int, val left: Int, val right: Int, val bottom: Int, val beside: Int)
    private fun edges(): Edges {
        // A page that comes asks the phone for its edges, and this phone answers that it keeps nothing. So it is told anew before each picture.
        keeps()
        val view = phone.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        phone.runOnUiThread { view.draw(Canvas(picture)) }
        val (x, y) = view.width / 2 to view.height / 2
        return Edges(picture.getPixel(x, 2), picture.getPixel(2, y), picture.getPixel(view.width - 3, y), picture.getPixel(x, view.height - 3), picture.getPixel(2, view.height - 3))
    }
    /** Of the clock and of the line of the gestures. */
    private fun signs() = phone.runOnIdle { phone.activity.window.let { WindowCompat.getInsetsController(it, it.decorView) }.run { !isAppearanceLightStatusBars to !isAppearanceLightNavigationBars } }

    private fun herTerminal() {
        phone.waitsForTheSample()
        phone.onNodeWithContentDescription(word(R.string.list)).performClick()
        // On a low glass she stands below what is seen, and is not drawn yet.
        val her = hasTestTag("agent") and hasText("ios-builder")
        until { try { phone.onNode(hasScrollToNodeAction()).performScrollToNode(her); true } catch (_: AssertionError) { false } }
        phone.onNode(her).performClick()
        until { phone.onAllNodesWithContentDescription(word(R.string.open_the_keyboard)).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
    }

    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp") fun aDarkPageReachesTheLowerEdge() {
        keeps()
        herTerminal()
        val terminal = edges()
        assertEquals("the terminal", bar, terminal.bottom)
        assertEquals("only the lower sign lies on it", false to true, signs())
        phone.onNodeWithContentDescription(word(R.string.search)).performClick()
        until { stands("search") }
        val search = edges()
        assertEquals("the search", paper, search.bottom)
        assertEquals("the bar of the sample stays as it is", terminal.top, search.top)
        assertEquals(false to true, signs())
        back()
        until { stands("title") }
        assertEquals("the terminal again", bar to (false to true), edges().bottom to signs())
        phone.onNodeWithTag("more").performClick()
        phone.onNodeWithText(word(R.string.changes_in_this_folder)).performClick()
        until { stands("changes") && !stands("waits") }
        assertEquals("a light page over the terminal", light to (false to false), edges().bottom to signs())
        phone.onAllNodesWithTag("file").onFirst().performClick()
        until { stands("change") }
        assertEquals("one file", paper to (false to true), edges().bottom to signs())
        back(); back(); back()
        until { stands("agent") }
        assertEquals("the hive", light to (false to false), edges().beside to signs())
    }

    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land") fun onItsSideTheTerminalReachesThreeEdges() {
        keeps(side = 32)
        herTerminal()
        val seen = edges()
        assertEquals("left, where the camera is", paper, seen.left)
        assertEquals("right", paper, seen.right)
        assertEquals("below", bar, seen.bottom)
        assertEquals("the clock stands on the bar of the sample", false to true, signs())
    }

    /** By night the ground is dark too, but not as dark. */
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-night") fun byNightToo() {
        keeps()
        herTerminal()
        assertEquals(bar, edges().bottom)
    }
}
