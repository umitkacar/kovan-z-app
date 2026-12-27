package io.github.umitkacar.kovanz

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult

/** The colour in which these words stand on the page, once. */
internal fun ComposeTestRule.colourOf(words: String): Color {
    val one = onNode(hasText(words, substring = true), useUnmergedTree = true).fetchSemanticsNode()
    val layouts = mutableListOf<TextLayoutResult>()
    runOnUiThread { one.config[SemanticsActions.GetTextLayoutResult].action!!(layouts) }
    return layouts.single().layoutInput.style.color
}
