package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.layoutOf
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Code inside a sentence stands on a cell. The app draws it, and the words know nothing of it: see [HerWordsForTheEarTest]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class CodeInASentenceTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var words by mutableStateOf("")
    private var ground = Color.Unspecified

    /** The same words with a ground that is a part of them, as Android draws it: line by line, and no wider than the signs. */
    private fun asAndroidDrawsIt(text: String): AnnotatedString = buildAnnotatedString {
        text.split('`').forEachIndexed { i, part -> if (i % 2 == 1) withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = ground)) { append(part) } else append(part) }
    }
    private fun SemanticsNodeInteraction.dots(): List<List<Color>> = captureToImage().toPixelMap().let { map -> List(map.height) { y -> List(map.width) { x -> map[x, y] } } }
    private fun Color.isAwayFrom(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue)
    /** So many dots have the colour of the cell. */
    private fun List<List<Color>>.cells() = sumOf { row -> row.count { it.isAwayFrom(ground) < 0.02f } }

    @Test fun theCellStandsUnderEachLineOfTheCode() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme {
            ground = LocalPalette.current.cellFill
            Column(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
                Box(Modifier.testTag("hers here").fillMaxWidth()) { HerWords(words) }
                Box(Modifier.testTag("beside").fillMaxWidth()) { Text(asAndroidDrawsIt(words), Modifier.testTag("words beside"), color = LocalPalette.current.textPrimary, fontSize = 17.sp, lineHeight = 25.sp) }
            }
        } } }
        val long = "android/app/src/main/kotlin/io/github/umitkacar/kovanz/talk/TalkPieces.kt"
        for ((text, lines) in listOf(
            "The file `README.md` is ready." to 1,
            "`first` and `last`" to 1,
            "I have looked into the file `$long` and it is as it was." to 3,
            "It says `one command with many words that goes on over the end of the line and over the end of the next one too, until here` and no more." to 3,
            "The words before it fill this line to its very end `and then` it goes on." to 2,
            "\u05d4\u05e7\u05d5\u05d1\u05e5 `README.md` \u05de\u05d5\u05db\u05df" to 1,
        )) {
            words = text
            phone.waitForIdle()
            val layout = phone.layoutOf(phone.onNodeWithTag("words beside", useUnmergedTree = true))
            assertTrue("$text: ${layout.lineCount} lines, or this shows nothing", layout.lineCount >= lines)
            val (hers, beside) = phone.onNodeWithTag("hers here").dots() to phone.onNodeWithTag("beside").dots()
            assertEquals(text, beside.size to beside.first().size, hers.size to hers.first().size)
            assertTrue("$text: no cell, or this shows nothing", beside.cells() > 500)
            // Where a line breaks, Android colours the space behind its last word too. That one is nobody's.
            val ends = List(layout.lineCount) { if (it < layout.lineCount - 1) layout.getBoundingBox(layout.getLineEnd(it, visibleEnd = true) - 1).right else Float.MAX_VALUE }
            // A cell that is missing is further away than this, half a dot at its edge is not.
            val other = hers.indices.flatMap { y -> hers[y].indices.filter { x -> hers[y][x].isAwayFrom(beside[y][x]) > 0.2f && x < ends[layout.getLineForVerticalPosition(y + 0.5f)] }.map { x -> x to y } }
            assertEquals("$text: dots that look different", emptyList<Pair<Int, Int>>(), other.take(5))
        }
    }

    /** By night the ground is another one, and the words are the same. */
    @Test fun itFollowsTheDayAndTheNight() {
        var isNight by mutableStateOf(false)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme(isNight = isNight) {
            ground = LocalPalette.current.cellFill
            Box(Modifier.testTag("hers here").background(LocalPalette.current.background)) { HerWords("The file `README.md` is ready.") }
        } } }
        for (night in listOf(false, true, false)) {
            isNight = night
            phone.waitForIdle()
            assertTrue("by night: $night", phone.onNodeWithTag("hers here").dots().cells() > 500)
        }
    }

    /** The cells of a table are made as her words are. */
    @Test fun codeInATableHasItToo() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme {
            ground = LocalPalette.current.cellFill
            Box(Modifier.background(LocalPalette.current.background)) { HerWords("| File | State |\n|---|---|\n| `README.md` | ready |") }
        } } }
        fun cells(words: String) = phone.onNodeWithText(words, useUnmergedTree = true).dots().cells()
        assertTrue("under the code", cells("README.md") > 300)
        assertEquals("and under nothing else", listOf(0, 0, 0), listOf("ready", "File", "State").map(::cells))
    }
}
