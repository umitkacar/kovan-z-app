package io.github.umitkacar.kovanz.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.keyboard
import io.github.umitkacar.kovanz.link.Computer
import io.github.umitkacar.kovanz.link.Offer
import io.github.umitkacar.kovanz.link.PairedStore
import io.github.umitkacar.kovanz.link.Pairer
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.link.TestHost
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page, its session and its line together, against the real kovan-app of this checkout: from the finger to the shell and back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class TerminalMeetingTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val host = TestHost()
    private val keys = SoftKeys()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var live: LiveTerminal

    private class Habits(override var letters: Float = 12f, override var knowsTheFit: Boolean = true) : TerminalHabits

    @After fun close() = scope.cancel()

    private val picture get() = live.glass?.rows.orEmpty().joinToString("\n") { row -> row.joinToString("") { it.text } }

    /** The clock of the phone goes on as fast as the real one, so that a key is as old here as it is for the computer. */
    private fun until(what: String, holds: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!holds()) {
            assertTrue("$what: ${live.phase}, strange ${live.strange}, picture:\n$picture", System.nanoTime() < end)
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            phone.waitForIdle()
        }
    }

    private fun show(turns: StateRestorationTester? = null) {
        val store = PairedStore(File(folder.root, "computer.json"))
        val paired = runBlocking { Pairer(keys, store).pair(Offer.read(host.ask("pair").getString("link")), "Test phone") { host.ask("y") } }
        val computer = Computer(paired, keys, store)
        val reach = runBlocking { computer.agents() }.single().panes.first().reach!!
        assertTrue("this phone may type", reach.canType)
        val page: @Composable () -> Unit = {
            InTheLanguageOfTheTexts {
                HiveTheme {
                    TerminalPage(reach, isAgent = false, Habits(), {
                        LiveTerminal(scope, SystemClock::elapsedRealtime) { asShell -> computer.terminal(Call.terminal(reach.agent!!, asShell)) }.also { live = it }
                    }, mayAsk = { false })
                }
            }
        }
        if (turns == null) phone.setContent(page) else turns.setContent(page)
        phone.waitForIdle()
        until("live with a picture") { live.phase == OpenTerminal.Phase.Live && picture.isNotBlank() }
    }

    @Test fun whatIsPastedAndEnteredOnThePageRunsInTheShellAndIsSeen() {
        show()
        (phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(null, "echo \$((7*7))x"))
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        phone.onNodeWithTag("terminal").performTouchInput { longClick(Offset(cell.x / 2, cell.y / 2)) }
        phone.waitForIdle()
        phone.onNodeWithText("Paste").performClick()
        until("the pasted text on the screen") { "echo \$((7*7))x" in picture }
        assertTrue("nothing runs before Enter", "49x" !in picture)
        phone.onNodeWithContentDescription("Enter").performClick()
        until("the answer of the shell") { "49x" in picture }
        assertEquals("no key was thrown away", false, live.droppedKeys)
    }

    /** What was typed lies in the line of the shell, so the new line of a turned phone finds it there, and whoever was typing types on. */
    @Test fun whatStandsInTheLineIsThereWhenThePhoneWasTurned() {
        val turns = StateRestorationTester(phone)
        show(turns)
        phone.onNodeWithTag("terminal").performClick()
        phone.keyboard()
        fun types(vararg codes: Int) = codes.forEach { phone.key(phone.activity.window, it) }
        types(KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_B)
        until("what was typed") { "echo b" in picture }
        val before = live
        turns.emulateSavedInstanceStateRestore()
        until("the new line, with what was typed") { live !== before && live.phase == OpenTerminal.Phase.Live && "echo b" in picture }
        until("the keyboard is open again") { shadowOf(phone.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).isSoftInputVisible }
        types(KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_ENTER)
        until("the answer of the shell") { picture.lines().any { it.trim() == "bee" } }
    }

    @Test fun whoIsTakenOffTheListReadsItOnThePage() {
        show()
        host.ask("revoke")
        until("the end") { live.phase is OpenTerminal.Phase.Ended && !live.isTryingAgain }
        assertEquals(OpenTerminal.Phase.Ended(TerminalEnd.TakenOff), live.phase)
        phone.onNodeWithText("The computer has taken this phone off its list.").assertIsDisplayed()
    }
}
