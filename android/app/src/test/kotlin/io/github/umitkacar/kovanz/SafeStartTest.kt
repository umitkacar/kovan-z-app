package io.github.umitkacar.kovanz

import android.view.KeyEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.github.umitkacar.kovanz.agents.EndCard
import io.github.umitkacar.kovanz.agents.Ending
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.link.Leaving
import io.github.umitkacar.kovanz.settings.DoorOffer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** A keyboard at the phone, and a window that asks: Enter, pressed too often, leaves everything as it is. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class SafeStartTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val done = mutableListOf<String>()
    private fun stands() = phone.onAllNodes(isFocused()).fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }

    /** [asks] stands until its yes counts, and only then somebody begins to use keys. [others]: answers beside the two. */
    private fun begins(no: String, yes: String, vararg others: String, asks: @Composable () -> Unit) {
        phone.setContent { HiveTheme(content = asks) }
        phone.waitUntil(5_000) { phone.onAllNodes(hasText(yes) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        val window: Window = ShadowDialog.getLatestDialog().window!!
        phone.runOnUiThread { window.decorView.findFocus()?.clearFocus() }
        phone.beginsWithKeys(window)
        assertEquals("where the keys begin", listOf(no), stands())
        phone.key(window, KeyEvent.KEYCODE_TAB)
        assertEquals("one step further", listOf(yes), stands())
        val seen = mutableSetOf(yes)
        repeat(others.size + 1) { phone.key(window, KeyEvent.KEYCODE_TAB); seen += stands() }
        assertEquals("Tab goes around", setOf(no, yes, *others), seen)
        assertEquals("and comes back", listOf(no), stands())
        phone.key(window, KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON)
        assertEquals("and the other way round", listOf(others.lastOrNull() ?: yes), stands())
        phone.key(window, KeyEvent.KEYCODE_TAB)
        assertEquals("and back", listOf(no), stands())
        phone.key(window, KeyEvent.KEYCODE_ENTER)
        assertEquals(listOf("no"), done)
    }

    @Test fun beforeSheIsClosed() {
        val ending = Ending().also { it.ask("rests") }
        val pane = Pane("70.99", "library", "claude", Pane.State.IDLE, null, false, null)
        begins("Keep her", "Close") { EndCard(ending, "library", "shelf", pane, { done += "yes" }, null) { done += "no" } }
    }

    @Test fun beforeAnUnpairing() = begins("Cancel", "Unpair") { Leaving("desk", true, { done += "no" }) { done += "yes" } }

    /** The yes is pale for a moment. Whoever is quick stays where nothing happens. */
    @Test fun whileTheYesDoesNotCountTabLeadsNowhere() {
        phone.mainClock.autoAdvance = false
        phone.setContent { HiveTheme { Leaving("desk", true, { done += "no" }) { done += "yes" } } }
        phone.mainClock.advanceTimeBy(100)
        val window: Window = ShadowDialog.getLatestDialog().window!!
        phone.beginsWithKeys(window)
        assertEquals("the yes is still pale", 0, phone.onAllNodes(hasText("Unpair") and isEnabled()).fetchSemanticsNodes().size)
        phone.key(window, KeyEvent.KEYCODE_TAB)
        assertEquals("nowhere to go", listOf("Cancel"), stands())
        phone.key(window, KeyEvent.KEYCODE_ENTER)
        assertEquals(listOf("no"), done)
    }

    @Test fun atTheQuestionThatComesOnce() = begins("Not now", "Yes, ask each time") { DoorOffer { done += if (it) "yes" else "no" } }

    @Test fun beforeAnAddressIsOpened() = begins("Cancel", "Open in the browser", "Copy the address") { OpensAddress(WebAddress.of("https://example.org/a")!!) { done += "no" } }

    /** Of the other questions nobody has to think of it: whoever has two answers takes the window of SecondQuestion.kt. Of the others three only tell something and have one answer, and Speaking.kt leads to the settings of Android at the most. */
    @Test fun noQuestionStandsOutsideOfTheRule() {
        val sources = File(System.getProperty("kovanz.main")!!, "kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources were read", sources.size > 50)
        val windows = sources.associate { it.name to it.readText().split("AlertDialog(").size - 1 }.filterValues { it > 0 }
        assertEquals("windows that are no AskingWindow", sortedMapOf("ComputerHive.kt" to 1, "InboxPage.kt" to 1, "SecondQuestion.kt" to 1, "Speaking.kt" to 1, "TasksPage.kt" to 1), windows.toSortedMap())
    }
}
