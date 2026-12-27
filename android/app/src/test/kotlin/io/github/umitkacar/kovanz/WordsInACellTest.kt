package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** On a narrow glass the words of three cells beside each other had 9 dp. Now two larger ones stand there, and no word is under 11. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp-mdpi")
class WordsInACellTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    /** The comb has the glass without its two edges of 16. */
    private fun columns(glass: Int, letters: Float = 1f) = with(Density(2f, letters)) { combColumns((glass - 32).dp.toPx()) }

    @Test fun whereTheWordsHaveNoRoomTwoCellsStandBesideEachOther() {
        assertEquals(listOf(2, 2, 3, 3, 3, 3), listOf(320, 344, 360, 384, 412, 800).map { columns(it) })
        assertEquals("larger letters want larger cells", listOf(2, 2), listOf(1.15f, 2f).map { columns(384, it) })
        assertEquals("a wide glass has room for them", 3, columns(800, 1.3f))
    }

    private fun layoutOf(words: String): TextLayoutResult = mutableListOf<TextLayoutResult>().also { out ->
        val node = phone.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
        phone.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(out) }
    }.single()

    private val words = listOf("web-shop", "needs you", "Writes the page")
    /** The words of five cells in a comb of this width, and how high their letters are in dp. */
    private fun letters(width: Int): List<Float> {
        phone.setContent { HiveTheme { Box(Modifier.width(width.dp)) { Honeycomb {
            BoxWithConstraints(Modifier.testTag("cell")) { CellWords(words[0], words[1], words[2], Color.Red, isEmpty = false, isUnseen = true, Color.Transparent) }
            repeat(4) { Box(Modifier.testTag("cell")) }
        } } } }
        phone.waitForIdle()
        return words.map { word -> layoutOf(word).let { with(it.layoutInput.density) { it.layoutInput.style.fontSize.toDp().value } } }
    }
    private fun rows() = phone.onAllNodesWithTag("cell", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot.top }.distinct().size

    @Test fun onANarrowGlassTheWordsCanBeRead() {
        val sizes = letters(288)
        assertTrue("$sizes", sizes.all { it >= 10.99f })
        assertEquals("two, two and one", 3, rows())
        assertFalse("how she is stands there whole", layoutOf("needs you").isLineEllipsized(0))
    }
    @Test fun onAnOrdinaryGlassThreeStandThereAsBefore() {
        val sizes = letters(368)
        assertTrue("$sizes", sizes.all { it >= 10.99f })
        assertEquals("three and two", 2, rows())
        assertFalse(layoutOf("needs you").isLineEllipsized(0))
    }
    /** The width that very many phones have. */
    @Test fun soTheyDoOnAGlassOf360() {
        val sizes = letters(328)
        assertTrue("$sizes", sizes.all { it >= 10.99f })
        assertEquals("three and two", 2, rows())
        assertFalse("how she is stands there whole", layoutOf("needs you").isLineEllipsized(0))
    }
    @Test @Config(fontScale = 1.3f) fun withLargerLettersTheyGrow() {
        val sizes = letters(368)
        assertTrue("$sizes", sizes[1] >= 14f)
        assertFalse(layoutOf("needs you").isLineEllipsized(0))
    }
}
