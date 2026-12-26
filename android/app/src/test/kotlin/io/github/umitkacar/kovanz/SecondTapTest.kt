package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.link.Leaving
import io.github.umitkacar.kovanz.link.Unpair
import io.github.umitkacar.kovanz.talk.GivenCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What asks once more lies under the finger that has just tapped. A thumb that taps twice has not answered it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class SecondTapTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val done = mutableListOf<String>()

    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }

    private fun asksFirst(yes: String, opens: () -> Unit = {}, page: @Composable () -> Unit) {
        phone.mainClock.autoAdvance = false
        phone.setContent { HiveTheme { page() } }
        pass(50)
        opens()
        pass(100)
        phone.onNodeWithText(yes).performClick()
        pass(100)
        assertEquals("the second tap of a thumb", emptyList<String>(), done)
        pass(600)
        phone.onNodeWithText(yes).performClick()
        pass(100)
        assertEquals("a moment later it counts", listOf("yes"), done)
    }

    @Test fun nobodyIsUnpairedFromTheList() = asksFirst("Unpair") { Leaving("shelf", hasOthers = true, close = {}) { done += "yes" } }

    @Test fun nobodyIsUnpairedOnThePageOfTheConnection() =
        asksFirst("Unpair", { phone.onNodeWithText("Unpair this phone").performClick() }) { Unpair { done += "yes" } }

    @Test fun noFileLeavesTheTalk() {
        val file = GivenFile("a".repeat(32), "notes.txt", FileKind.TEXT, 5, "b".repeat(64), 1)
        asksFirst("Take it out of the talk", { phone.onNodeWithTag("given").performSemanticsAction(SemanticsActions.OnLongClick) }) {
            GivenCard(file, isLoading = false, trouble = null, open = {}) { done += "yes" }
        }
    }

    /** The question is there so that the person reads whose page it is. */
    @Test fun noPageOpens() {
        val browser = object : UriHandler { override fun openUri(uri: String) { done += "yes" } }
        asksFirst("Open in the browser") { CompositionLocalProvider(LocalUriHandler provides browser) { OpensAddress(WebAddress.of("https://example.org")!!) {} } }
    }
}
