package io.github.umitkacar.kovanz

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** All that can be pressed on the glass has room for a finger. What the edge of a list cuts is left out: it comes in whole. */
internal fun ComposeTestRule.allCanBeHit() {
    val finger = 48 * density.density - 0.5f
    val nodes = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { it.boundsInRoot.height >= it.size.height - 0.5f && it.boundsInRoot.width >= it.size.width - 0.5f }
    assertTrue("something can be pressed", nodes.isNotEmpty())
    assertEquals(emptyList<String>(), nodes.filter { it.touchBoundsInRoot.run { width < finger || height < finger } }.map { "${it.touchBoundsInRoot} ${it.config}" })
}

/** How these words stand on the glass. */
internal fun ComposeTestRule.layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
    val out = mutableListOf<TextLayoutResult>()
    val read = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!
    runOnUiThread { read(out) }
    return out.single()
}

/** No line of [words] ends inside a word. */
internal fun ComposeTestRule.breaksNoWord(words: String) {
    val layout = layoutOf(onNodeWithText(words, useUnmergedTree = true))
    for (line in 0 until layout.lineCount - 1) layout.getLineEnd(line).let { assertTrue("$words: a word is broken at $it", words[it - 1].isWhitespace() || words[it].isWhitespace()) }
}

/** Every letter of [words] is there, in at most so many lines, and nothing is cut off. */
internal fun ComposeTestRule.isWhole(words: String, lines: Int = 1) {
    val layout = layoutOf(onNodeWithText(words, useUnmergedTree = true))
    // Not hasVisualOverflow: a short word is drawn as wide as it is and laid out as wide as it may be, and that counts there as cut off.
    val isCut = layout.didOverflowHeight || (0 until layout.lineCount).any { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 }
    assertFalse("$words: cut off, ${layout.size} for ${layout.lineCount} lines", isCut)
    assertTrue("$words: ${layout.lineCount} lines", layout.lineCount <= lines)
}

/** [words] are whole, and a line ends only where a word ends. */
internal fun ComposeTestRule.breaksOnlyBetweenWords(words: String, lines: Int) {
    isWhole(words, lines)
    val layout = layoutOf(onNodeWithText(words, useUnmergedTree = true))
    val shown = (0 until layout.lineCount).map { words.substring(layout.getLineStart(it), layout.getLineEnd(it)).trim() }
    assertEquals("a word is broken", words.split(' '), shown.flatMap { it.split(' ') })
}

/** A window that asks: the text with [end] is whole, begins with its first line, its last line is reached with the finger, and the [buttons] stand below it all the time. */
internal fun ComposeTestRule.readsToTheEnd(end: String, vararg buttons: String) {
    fun node() = onNodeWithText(end, substring = true).fetchSemanticsNode()
    isWhole(node().config[SemanticsProperties.Text].single().text, lines = 99)
    val scroller = onNode(hasScrollAction() and hasAnyDescendant(hasText(end, substring = true)))
    fun hidden() = node().run { positionInRoot.y + size.height - boundsInRoot.bottom }
    fun allStand() = buttons.forEach { onNodeWithText(it).assertIsDisplayed(); isWhole(it, lines = 2) }
    val seen = scroller.fetchSemanticsNode()
    assertEquals("it begins with its first line", 0f, seen.config[SemanticsProperties.VerticalScrollAxisRange].value(), 1f)
    assertTrue("no peephole: ${seen.boundsInRoot.height / density.density} dp", seen.boundsInRoot.height >= 100 * density.density)
    allStand()
    for (n in 1..10) if (hidden() > 1f) { scroller.performTouchInput { swipeUp() }; waitForIdle(); mainClock.advanceTimeBy(1_000); waitForIdle() }
    assertEquals("the last line is on the glass", 0f, hidden(), 1f)
    allStand()
}
