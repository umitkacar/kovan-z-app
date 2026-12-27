package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.hive.AgentRow
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment
import io.github.umitkacar.kovanz.talk.FileTray
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A dot, a tick or a turning wheel is as small as a letter, and is seen as badly as one in a pale colour. A large ground may have it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp-mdpi")
class SmallSignsTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private lateinit var colors: Palette

    private fun contrast(a: Color, b: Color) = (a.luminance() to b.luminance()).let { (x, y) -> (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f) }

    /** So many dots of the drawing have just this colour: none is mixed with what lies under it. */
    private fun dots(isNight: Boolean, color: (Palette) -> Color, what: @Composable () -> Unit): Int {
        phone.setContent { HiveTheme(isNight) { colors = LocalPalette.current; Box(Modifier.testTag("here").size(390.dp, 200.dp)) { what() } } }
        phone.waitForIdle()
        val map = phone.onNodeWithTag("here").captureToImage().toPixelMap()
        return (0 until map.width).sumOf { x -> (0 until map.height).count { y -> map[x, y] == color(colors) } }
    }

    private fun isSeen(isNight: Boolean) {
        phone.setContent { HiveTheme(isNight) { colors = LocalPalette.current } }
        phone.waitForIdle()
        for (ground in listOf(colors.background, colors.cellFill, colors.cellLight)) assertTrue("${contrast(colors.honey, ground)}", contrast(colors.honey, ground) >= 4.5f)
    }
    @Test fun byDayTheColourOfTheSignsStandsOutFromEveryGround() = isSeen(isNight = false)
    @Test fun andAtNight() = isSeen(isNight = true)

    /** The words of the cell are drawn in a colour of their own, so that nothing but the dot has this one. */
    @Composable private fun Cell(isUnseen: Boolean) = Honeycomb { CombCell("web-shop", "working", "", "web-shop", Color.Red, calls = false, picture = null, hasHoney = false, isUnseen = isUnseen) }
    @Test fun whatWasNotSeenYetHasADotInItsCell() = assertTrue(dots(isNight = false, Palette::honey) { Cell(isUnseen = true) } > 10)
    @Test fun andWhatWasSeenHasNone() = assertEquals(0, dots(isNight = false, Palette::honey) { Cell(isUnseen = false) })
    @Test fun soItHasInTheList() = assertTrue(dots(isNight = false, Palette::honey) { AgentRow(PaneLook.NEEDS_YOU, Worker.SCOUT, "web-shop", "needs you", "", isUnseen = true) {} } > 10)

    @Composable private fun Goes() = FileTray(listOf(Attachment(UUID(0, 1), "plan.pdf", FileKind.PDF, Attachment.State.Going)), null, { false }, {}, {})
    @Test fun aFileOnItsWayTurnsInIt() = assertTrue(dots(isNight = false, Palette::honey) { Goes() } > 5)
    @Test fun andNotInThePaleOne() = assertEquals(0, dots(isNight = false, Palette::accent) { Goes() })

    /** Whoever writes the next page takes the colour of the one before. The pale one is for grounds, for lights and for edges of large things. */
    @Test fun noWheelNoTickAndNoCursorIsPale() {
        val sources = File(System.getProperty("kovanz.main")!!, "kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources were read", sources.size > 50)
        val small = Regex("CircularProgressIndicator\\(|ic_check\\b|cursorBrush|CircleShape\\)")
        val pale = sources.flatMap { file -> file.readLines().filter { "colors.accent" in it || "current.accent" in it }.filter { small.containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" } }
        // The round ground under the arrow that sends: it is large, and the arrow in it is dark.
        assertEquals(listOf("TalkField.kt"), pale.map { it.substringBefore(':') })
    }
}
