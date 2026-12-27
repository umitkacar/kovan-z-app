package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getAlignmentLinePosition
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.layoutOf
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What will run is read line by line, and no line of it lies on another. What is compared are the dots on the glass. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp-xhdpi")
class LinesInTheirPlaceTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var shown by mutableStateOf<(@Composable () -> Unit)?>(null)
    private val answer = "rm -r ~/work/hive"
    private val signs = listOf(
        "a heap above" to ("e" + "\u033F".repeat(30)).repeat(9), "a heap below" to ("e" + "\u0323".repeat(30)).repeat(9), "one of each side" to "e\u0305\u0332".repeat(9),
        "a sign of music" to "\uD834\uDD1F".repeat(5), "a high word" to "\uFDFD", "three tones" to "\u0E01\u0E49\u0E49\u0E49".repeat(9),
    ) + listOf("\u0F77", "\u0F97", "\u0F99", "\u0FA9", "\u0FB1").map { "six of ${it[0].code.toString(16)}" to ("\u0F40" + it.repeat(6)).repeat(3) }

    private fun show(what: @Composable () -> Unit) { phone.runOnIdle { shown = what }; phone.waitForIdle() }

    /** The dots of each line of [text] round the place where its letters stand, and those beyond that have ink. A line of high letters can be higher than the first one. */
    private fun lines(text: String, draws: @Composable (String) -> Unit): List<List<Color>> {
        show { draws(text) }
        val words = phone.onNodeWithText(text)
        val dots = words.captureToImage().toPixelMap()
        // The picture is as wide as the longest line. Beside it there is nothing but the ground.
        val ground = dots[0, 0]
        fun row(y: Int) = List(PAGE * 2) { if (it < dots.width) dots[it, y] else ground }
        return phone.layoutOf(words).run {
            val up = (getLineBaseline(0) - getLineTop(0)).roundToInt()
            val down = (getLineBottom(0) - getLineBaseline(0)).roundToInt()
            (0 until lineCount).map { line ->
                val (near, far) = (getLineTop(line).roundToInt() until minOf(getLineBottom(line).roundToInt(), dots.height)).partition { it - getLineBaseline(line).roundToInt() in -up until down }
                near.flatMap(::row) + far.flatMap(::row).filter { differ(it, ground) }
            }
        }
    }
    private fun differ(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) > 0.06f
    private fun others(one: List<Color>, two: List<Color>) = one.zip(two).count { (a, b) -> differ(a, b) } + abs(one.size - two.size)

    private fun nothingLiesOnAnotherLine(draws: @Composable (String) -> Unit) {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme(isNight = true) { Box(Modifier.width(PAGE.dp).background(Color(0xFF0E0B07))) { key(shown) { shown?.invoke() } } } } }
        // A letter that is no Latin one has its room in both, so the lines stand at the same places.
        val plain = lines("$answer\n\u0416\n$answer", draws)
        assertTrue("the first line is drawn, or this shows nothing", plain[0].maxOf { it.luminance() } - plain[0].minOf { it.luminance() } > 0.2f)
        for ((name, middle) in signs) {
            val now = lines("$answer\n$middle\n$answer", draws)
            assertEquals("$name: three lines", 3, now.size)
            assertTrue("$name is drawn", others(plain[1], now[1]) > 0)
            for (line in listOf(0, 2)) assertEquals("$name: dots of line ${line + 1} that are not its own", 0, others(plain[line], now[line]))
        }
    }

    @Test fun ofACommand() = nothingLiesOnAnotherLine { CodeCard(it, isCommand = true) }
    @Test fun ofAPlan() = nothingLiesOnAnotherLine { ToRead(it) }

    /** The first line of high letters stands lower than one of Latin ones, and the sign before it goes with it. */
    @Test fun theSignBeforeACommandStandsOnItsFirstLine() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { key(shown) { shown?.invoke() } } } }
        fun line(node: SemanticsNodeInteraction) = (node.getUnclippedBoundsInRoot().top + node.getAlignmentLinePosition(FirstBaseline)).value
        for (text in listOf(answer, "$answer\n\u0416", "\uFDFD\n$answer")) {
            show { CodeCard(text, isCommand = true) }
            assertEquals(text, line(phone.onNodeWithText(text)), line(phone.onNodeWithTag("prompt", useUnmergedTree = true)), 0.6f)
        }
    }

    /** What people write in other letters has the room for all of each letter. */
    @Test fun aLineOfAHighScriptIsNotCut() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Box(Modifier.width(PAGE.dp).background(Color(0xFF0E0B07))) { key(shown) { shown?.invoke() } } } } }
        for (word in listOf("Tiếng Việt Ế Ậ", "שָׁלוֹם בְּרֵאשִׁית", "مُحَمَّدٌ رَسُولُ", "हिन्दी क़ुरआन", "ผู้ใหญ่ ที่นี่", "ខ្មែរ ស្ត្រី", "བསྒྲུབས", "လျှို့ဝှက်", "漢字かな", "한국어")) {
            // Alone it has nothing beside it: whatever stands outside of its line there would be cut between two others.
            show { CodeCard("\u0416\n$word\n\u0416", isCommand = true) }
            val words = phone.onNodeWithText("\u0416\n$word\n\u0416")
            val dots = words.captureToImage().toPixelMap()
            val ground = dots[dots.width - 1, dots.height / 2]
            phone.layoutOf(words).run {
                val left = getHorizontalPosition(getLineEnd(0, visibleEnd = true), true).roundToInt() + 4
                // The two rows of dots at each edge of its line: a letter that is cut ends there.
                for ((edge, y) in listOf("above" to getLineTop(1).roundToInt(), "below" to getLineBottom(1).roundToInt() - 1))
                    assertEquals("$word is cut $edge", 0, (left until dots.width).count { abs(dots[it, y].luminance() - ground.luminance()) > 0.1f })
            }
        }
    }

    /** Whoever turns the app from day to night has the same page before them, and nothing is laid out anew. */
    @Test fun itsColourGoesWithTheDay() {
        var isNight by mutableStateOf(false)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme(isNight) { Box(Modifier.width(PAGE.dp).background(Color(0xFF808080))) { key(shown) { shown?.invoke() } } } } }
        fun dots() = phone.onNodeWithText("$answer\n\u0416").captureToImage().toPixelMap().let { map -> List(map.width * map.height) { map[it % map.width, it / map.width] } }
        val text: @Composable () -> Unit = { ToRead("$answer\n\u0416") }
        show(text)
        val day = dots()
        phone.runOnIdle { isNight = true }
        phone.waitForIdle()
        val turned = dots()
        assertTrue("night has another colour, or this shows nothing", others(day, turned) > 0)
        show {}
        show(text)
        assertEquals("dots in another colour than those of a page that opens at night", 0, others(dots(), turned))
    }

    /** The ear, the copy and every place in the text go by the one text. */
    @Test fun theTextStaysOne() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { key(shown) { shown?.invoke() } } } }
        val text = "$answer\n\uFDFD\n$answer"
        show { ToRead(text) }
        phone.onNodeWithText(text).assertExists()
        assertEquals(text, phone.layoutOf(phone.onNodeWithText(text)).layoutInput.text.text)
    }

    private companion object {
        /** In dp, of two dots each. */
        const val PAGE = 360
    }
}
