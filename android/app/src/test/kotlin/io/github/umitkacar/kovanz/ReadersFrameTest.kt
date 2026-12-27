package io.github.umitkacar.kovanz

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The tests that look for what lies over a word are worth nothing if their look finds every word. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadersFrameTest {
    @get:Rule val phone = createComposeRule()

    @Test fun whatAPageCoversIsNotThereForAReader() {
        phone.setContent {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.testTag("below").size(1.dp).semantics { contentDescription = "below" })
                Box(Modifier.fillMaxSize().clickable {})
                Box(Modifier.testTag("above").size(1.dp).semantics { contentDescription = "above" })
            }
        }
        fun isThere(tag: String) = phone.onNodeWithTag(tag).fetchSemanticsNode().let { phone.runOnUiThread<Boolean> { it.isThereForAReader() } }
        assertEquals(listOf(false, true), listOf(isThere("below"), isThere("above")))
    }
}
