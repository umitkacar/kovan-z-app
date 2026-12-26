package io.github.umitkacar.kovanz.talk

import android.graphics.Typeface
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.layoutOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A screen reader says how words look, their size and the colour under them too. Said around each piece it is noise, so her words have the size of their line and none of their own, and the ground of code is no part of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class HerWordsForTheEarTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    private fun draw(text: String) {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Box(Modifier.padding(16.dp)) { HerWords(text) } } } }
        phone.waitForIdle()
    }
    /** The texts as Android gives them to a reader. Compose makes them only while somebody listens. */
    private fun heard(): List<Spanned> = phone.runOnUiThread {
        val all = phone.onAllNodes(SemanticsMatcher("anything") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        val root = all.first().root as ViewRootForTest
        root.forceAccessibilityForTesting(true)
        try { all.mapNotNull { root.view.accessibilityNodeProvider.createAccessibilityNodeInfo(it.id)?.text as? Spanned } } finally { root.forceAccessibilityForTesting(false) }
    }
    private inline fun <reified T : Any> Spanned.having(which: (T) -> Boolean = { true }) = getSpans(0, length, T::class.java).filter(which).map { substring(getSpanStart(it), getSpanEnd(it)) }

    @Test fun nobodyHearsASizeOrAColour() {
        draw("Plain words, **bold ones** and `code` here.\n\n## A heading\n\n- an item\n\n> a quote\n\nSee https://example.org now.")
        val heard = heard()
        val sizes = heard.flatMap { it.having<AbsoluteSizeSpan>() + it.having<RelativeSizeSpan>() }
        val texts = heard.map { it.toString() }
        for (words in listOf("Plain words, bold ones and code here.", "A heading", "an item", "a quote", "See https://example.org now.")) assertTrue("$words is not in $texts", words in texts)
        assertEquals("said with a size", emptyList<String>(), sizes)
        val first = heard.first { it.startsWith("Plain") }
        assertEquals("what she made bold is still said so", listOf("bold ones"), first.having<StyleSpan> { it.style == Typeface.BOLD })
        assertEquals("said with a colour", emptyList<String>(), heard.flatMap { it.having<BackgroundColorSpan>() })
    }

    /** The ear gets a row as one sentence. The cells are made as her words are. */
    @Test fun theLineHasTheSizeAndBoldAndCodeStayOnTheGlass() {
        draw("Plain **bold** `code`\n\n| Test | State |\n|---|---|\n| in a **bold** `code` | up |")
        for ((words, size) in listOf("Plain bold code" to 17.sp, "in a bold code" to 15.sp)) {
            val text = phone.layoutOf(phone.onNodeWithText(words, useUnmergedTree = true)).layoutInput
            fun having(which: (SpanStyle) -> Boolean) = text.text.spanStyles.filter { which(it.item) }.map { words.substring(it.start, it.end) }
            assertEquals(words, size, text.style.fontSize)
            assertEquals("$words: a size of its own", emptyList<String>(), having { it.fontSize != TextUnit.Unspecified })
            assertEquals(words, listOf("bold"), having { it.fontWeight == FontWeight.Bold })
            assertEquals(words, listOf("code"), having { it.fontFamily == FontFamily.Monospace })
        }
    }
}
