package io.github.umitkacar.kovanz.link

import android.app.Application
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a person sees while the phone does not give out its only pairing. The seconds are real ones. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class UnreadPairingTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val one = PairedComputer(listOf(Address("127.0.0.1", 1)), "ab".repeat(32), "0123456789abcdef", "home", keys.make())
    private val file = File(app.noBackupFilesDir, "computers/${one.id}/computer.json")
    private val aside = File(app.noBackupFilesDir, "aside")
    private lateinit var model: AppModel
    private var shown: ActivityScenario<MainActivity>? = null
    @After fun close() { shown?.close(); MainActivity.models = null }

    /** It is there, and no reader gets it. */
    private fun keepsItBack() { Computers(app).write(one); assertTrue(file.renameTo(aside) && file.mkdir()) }
    private fun givesItOut() = assertTrue(file.delete() && aside.renameTo(file))
    private fun open() {
        MainActivity.models = viewModelFactory { initializer { AppModel(app, keys).also { model = it } } }
        shown = ActivityScenario.launch(MainActivity::class.java)
    }
    private fun has(words: String) = screen.onAllNodes(hasText(words)).fetchSemanticsNodes().isNotEmpty()
    private fun waitsFor(words: String) = screen.waitUntil(20_000) { screen.waitForIdle(); has(words) }

    @Test fun atFirstTheWordsOfTheIPhoneAndNoButton() {
        keepsItBack()
        open()
        waitsFor(YET)
        assertTrue(has("One moment"))
        assertTrue("nothing to press yet", !has("Try again"))
        givesItOut()
        waitsFor("home")
        assertTrue(!has("One moment"))
        assertEquals("the page says each second", 1_000L, AppModel.READ_AGAIN_MS)
    }

    @Test fun whenItStaysSoThePersonHearsWhatToDo() {
        keepsItBack()
        open()
        waitsFor(STAYS)
        assertTrue("one of the two sentences", !has(YET))
        screen.onNodeWithText("Try again").performClick()
        waitsFor(YET)
        assertTrue("the press was seen", !has(STAYS))
        waitsFor(STAYS)
        givesItOut()
        waitsFor("home")
        assertEquals("nobody pressed again, and the pairing is the same", one.key, model.computer!!.key)
    }

    /** A phone that needs a moment at its start does not flash a page of words. */
    @Test fun nothingIsSaidInTheFirstMoment() {
        keepsItBack()
        val start = System.nanoTime()
        open()
        while (true) {
            val said = model.unread
            if (System.nanoTime() - start > 900_000_000) break
            assertNull("too early", said)
            Thread.sleep(5)
        }
        waitsFor(YET)
    }

    private companion object {
        const val YET = "The phone does not give out its pairing yet. Hive-Z asks again each second."
        const val STAYS = "The phone cannot read its pairing at the moment. The pairing has not been removed. Try again; if it stays so, restart the phone."
    }
}
