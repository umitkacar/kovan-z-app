package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The measure that other tests hold against the glass is held here against words that are cut, and against some that are not. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    @Test fun wordsThatAreCutAreNotWhole() {
        phone.setContent {
            Column {
                Text("short")
                Text("in the middle", Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                Text("ends with three dots", Modifier.width(60.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("ends at the edge", Modifier.width(60.dp), maxLines = 1, softWrap = false)
                Text("ends with the first line", Modifier.width(60.dp).height(20.dp))
                Text("ends after two lines of many", Modifier.width(60.dp), maxLines = 2)
                Text("takes two lines", Modifier.width(60.dp))
            }
        }
        for (words in listOf("short", "in the middle")) phone.isWhole(words)
        phone.isWhole("takes two lines", lines = 2)
        for (words in listOf("ends with three dots", "ends at the edge", "ends with the first line", "ends after two lines of many")) {
            val said = assertThrows(words, AssertionError::class.java) { phone.isWhole(words, lines = 9) }.message.orEmpty()
            assertTrue(said, "cut off" in said)
        }
        val said = assertThrows(AssertionError::class.java) { phone.isWhole("takes two lines") }.message.orEmpty()
        assertTrue(said, "2 lines" in said)
    }
}
