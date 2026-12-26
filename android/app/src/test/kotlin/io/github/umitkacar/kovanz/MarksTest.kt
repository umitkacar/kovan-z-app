package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.link.HoneyButton
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Whoever goes by keys has to see where they stand: two lines, a dark and a light one, by day and at night. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp-mdpi")
class MarksTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private lateinit var colors: Palette

    private fun draw(isNight: Boolean = false, content: @Composable () -> Unit) {
        phone.setContent { HiveTheme(isNight) { colors = LocalPalette.current; Column { content() } } }
        phone.waitForIdle()
    }
    private fun picture(tag: String) = phone.onNodeWithTag(tag).captureToImage().toPixelMap()
    /** How often the two colours of the ring are there. The ground of the places is another one. */
    private fun lines(tag: String): Pair<Int, Int> = picture(tag).let { map ->
        val all = (0 until map.width).flatMap { x -> (0 until map.height).map { y -> map[x, y] } }
        all.count { it == colors.textPrimary } to all.count { it == colors.background }
    }
    private fun goesTo(tag: String) { phone.beginsWithKeys(phone.activity.window); phone.goesTo(phone.activity.window, phone.onNodeWithTag(tag)) }

    @Composable private fun Places() {
        Box(Modifier.testTag("card").size(200.dp, 60.dp).background(GROUND).clickable {})
        Box(Modifier.testTag("sign").size(48.dp).clip(CircleShape).background(GROUND).clickable {})
        TextButton({}, Modifier.testTag("material")) { Text("Yes", color = GROUND) }
    }

    private fun ringsStandInside(isNight: Boolean) {
        draw(isNight) { Places() }
        for (tag in listOf("card", "sign", "material")) assertEquals("nobody goes by keys", 0, lines(tag).first)
        for (tag in listOf("card", "sign", "material")) {
            goesTo(tag)
            val (outer, inner) = lines(tag)
            assertTrue("$tag: $outer and $inner", outer > 100 && inner > 100)
        }
        assertEquals("only where the person stands", 0 to 0, lines("card"))
        // A line as wide as the word says, at the middle of the edge and nowhere cut.
        goesTo("sign")
        val sign = picture("sign")
        for ((x, y) in listOf(24 to 1, 24 to 46, 1 to 24, 46 to 24)) assertEquals("the outer line at $x, $y", colors.textPrimary, sign[x, y])
        for ((x, y) in listOf(24 to 3, 24 to 44, 3 to 24, 44 to 24)) assertEquals("the inner line at $x, $y", colors.background, sign[x, y])
        assertEquals("the sign itself stays free", GROUND, sign[24, 24])
    }
    @Test fun byDay() = ringsStandInside(isNight = false)
    @Test fun atNight() = ringsStandInside(isNight = true)

    /** A pill and the roundest card cut away what lies in their corners, and the ring has to pass inside of that. */
    @Test fun noCornerOfTheRingIsCutOff() {
        draw {
            Box(Modifier.testTag("pill").size(200.dp, 48.dp).clip(CircleShape).background(GROUND).clickable {})
            Box(Modifier.testTag("round").size(200.dp, 60.dp).clip(RoundedCornerShape(26.dp)).background(GROUND).clickable {})
        }
        fun Color.isLike(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue) < 0.2f
        for (tag in listOf("pill", "round")) {
            goesTo(tag)
            val corner = picture(tag).let { map -> (6..12).flatMap { x -> (6..12).map { y -> map[x, y] } } }
            val (outer, inner) = corner.count { it.isLike(colors.textPrimary) } to corner.count { it.isLike(colors.background) }
            assertTrue("the corner of the $tag: $outer and $inner", outer > 2 && inner > 2)
        }
    }

    /** The large buttons are less round than the roundest card, and the ring goes along their own corners. */
    @Test fun aLargeButtonHasARingOfItsOwnShape() {
        draw { Box(Modifier.testTag("honey").size(200.dp, 52.dp)) { HoneyButton("Pair") {} } }
        phone.beginsWithKeys(phone.activity.window)
        val (outer, inner) = picture("honey").let { it[5, 5] to it[7, 7] }
        assertTrue("$outer", outer.red < 0.5f && outer.blue < 0.4f)
        assertTrue("$inner", inner.blue > 0.6f)
    }

    /** A cell is a hexagon, and the ring goes along its six sides: here the one that leads down from its upper point to the right. */
    @Test fun aCellHasARingOfItsOwnShape() {
        draw { Box(Modifier.size(120.dp, 138.dp)) { CombCell("ada", "works", "", "ada, works", GROUND, calls = false, picture = null, hasHoney = false, open = {}) } }
        fun side() = picture("cell").let { map -> (85..95).flatMap { x -> (15..24).map { y -> map[x, y] } } }.count { it == colors.textPrimary }
        assertEquals(0, side())
        // It is the only place here, so Android gives it the focus with the first key.
        phone.beginsWithKeys(phone.activity.window)
        assertTrue("along the side: ${side()}", side() > 3)
    }

    /** What was touched can have the focus too, such as her terminal. A finger knows where it was. */
    @Test fun aFingerSeesNoRing() {
        draw {
            val stands = remember { MutableInteractionSource() }
            Box(Modifier.testTag("terminal").size(200.dp).background(GROUND).indication(stands, LocalIndication.current).focusable(interactionSource = stands))
        }
        phone.onNodeWithTag("terminal").requestFocus()
        assertTrue(phone.onNodeWithTag("terminal").isFocused)
        assertEquals("touched", 0 to 0, lines("terminal"))
        phone.beginsWithKeys(phone.activity.window)
        val (outer, inner) = lines("terminal")
        assertTrue("by keys: $outer and $inner", outer > 1_000 && inner > 1_000)
    }

    private companion object { val GROUND = Color(0xFF3366CC) }
}
