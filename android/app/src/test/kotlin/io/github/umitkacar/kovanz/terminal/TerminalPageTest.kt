package io.github.umitkacar.kovanz.terminal

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.readsToTheEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class TerminalPageTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    /** A terminal that keeps what the page asks for. */
    private class Kept(picture: String = "one two three\nfour") : OpenTerminal {
        val log = mutableListOf<String>()
        override var phase by mutableStateOf<OpenTerminal.Phase>(OpenTerminal.Phase.Live)
        override var glass by mutableStateOf<Glass?>(glass(picture))
        override var isShell by mutableStateOf(false)
        override var isTryingAgain by mutableStateOf(false)
        override var canOpenAgain by mutableStateOf(true)
        override var droppedKeys by mutableStateOf(false)
        override var canFit by mutableStateOf(false)
        override var isFitted by mutableStateOf(false)
        override var fitRefusal by mutableStateOf<TerminalWord.FitWhy?>(null)
        override var takesKeys by mutableStateOf(false)
        override fun press(key: TerminalKey) { log += key.name }
        override fun type(text: String, control: Boolean) { log += if (control) "ctrl $text" else text }
        override fun paste(text: String) { log += "paste $text" }
        override fun turn(steps: Int, column: Int, row: Int) { log += if (steps > 0) "older" else "newer" }
        override fun hasRoomFor(columns: Int, rows: Int) { room = columns to rows }
        override fun fitToPhone(wanted: Boolean) { log += "fit $wanted" }
        override fun show(isSeen: Boolean) { log += if (isSeen) "seen" else "hidden" }
        override fun again() { log += "again" }
        override fun forgetNotices() { log += "ok" }
        override fun close(end: TerminalEnd) { log += "close $end" }
        var room = 0 to 0
        /** Without the word about who looks. */
        val keys get() = log.filterNot { it == "seen" }
    }

    private class Habits(override var letters: Float = 12f, override var knowsTheFit: Boolean = false) : TerminalHabits

    private val agent = AgentId("1.2.3", "70.99")
    private fun reach(refusal: Refusal.Why? = null) = Reach(agent, true, refusal, false, null, emptyList())
    private var now by mutableStateOf<Reach?>(reach())
    private val made = mutableListOf<Kept>()
    private var older = 0
    private val clicks = mutableListOf<Boolean>()
    private var another by mutableStateOf<(() -> Unit)?>(null)

    private fun draw(habits: Habits = Habits(), isAgent: Boolean = true, make: () -> Kept = { Kept() }): Kept {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { TerminalPage(now, isAgent, habits, { make().also { made += it } }, tooOld = { older += 1 }, another = another) { clicks += it } } } }
        phone.waitForIdle()
        return made.last()
    }
    private fun tap(name: String) { phone.onNodeWithContentDescription(name).performClick(); phone.waitForIdle() }

    @Test fun eachKeyOfTheBarIsTheOneThatStandsOnIt() {
        val live = draw()
        val names = listOf("Escape", "One", "Two", "Three", "Up", "Enter", "Tab", "Shift and tab", "Left", "Down", "Right")
        for (name in names) {
            phone.onNodeWithContentDescription(name).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(40.dp)
            tap(name)
        }
        assertEquals(listOf("ESCAPE", "1", "2", "3", "UP", "ENTER", "TAB", "BACK_TAB", "LEFT", "DOWN", "RIGHT"), live.keys)
        assertEquals("the sound of Enter is another one", listOf(5), clicks.indices.filter { clicks[it] })
    }

    /** A tablet on its side has rows enough: it is no phone on its side, where that line goes for the sake of the picture. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun aTabletOnItsSideSaysWhyToo() {
        now = reach(Refusal.Why.SPLIT)
        draw()
        phone.onNodeWithText("Watching only. Her window on the computer has more than one pane.").assertIsDisplayed()
    }

    @Test fun whoMayOnlyLookHasNoKeysAndReadsWhy() {
        now = reach(Refusal.Why.SPLIT)
        val live = draw()
        phone.onNodeWithText("Watching only. Her window on the computer has more than one pane.").assertIsDisplayed()
        phone.onNodeWithContentDescription("Enter").assertDoesNotExist()
        phone.onNodeWithTag("terminal").performClick()
        assertEquals(false, live.takesKeys)
        now = reach(); phone.waitForIdle()
        assertTrue("the next reading allows it", live.takesKeys)
        now = reach(Refusal.Why.MANAGED); phone.waitForIdle()
        assertEquals(false, live.takesKeys)
        assertEquals(emptyList<String>(), live.keys)
    }

    @Test fun sheGoesAndTheTerminalWithHer() {
        val live = draw()
        now = null; phone.waitForIdle()
        assertEquals(listOf("close AgentEnded"), live.keys)
        now = reach(); phone.waitForIdle()
        assertEquals("back again it is a new one", 2, made.size)
        assertTrue(made.last().takesKeys)
        phone.activity.runOnUiThread { phone.activity.setContent { } }; phone.waitForIdle()
        assertEquals(listOf("close Lost"), made.last().keys)
    }

    @Test fun aPauseIsToldBothWays() {
        val live = draw()
        phone.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(listOf("seen", "hidden", "seen"), live.log)
    }

    @Test fun whatThePageSays() {
        val live = draw()
        fun says(text: String) = phone.waitForIdle().also { phone.onNodeWithText(text).assertIsDisplayed() }
        live.droppedKeys = true
        says("The picture was old. Your last keys were not sent."); phone.onNodeWithText("OK").performClick()
        live.droppedKeys = false; live.fitRefusal = TerminalWord.FitWhy.CHANGED
        says("Her window was given another size on the computer. That one stays.")
        live.phase = OpenTerminal.Phase.Opening
        says("Opening her terminal…")
        for ((end, text) in listOf(
            TerminalEnd.Lost to "The line is broken.", TerminalEnd.AgentEnded to "She has ended. This is her last picture.",
            TerminalEnd.Changed to "Her window on the computer has changed. Open her again from the hive.", TerminalEnd.Late to "Your key came too late and was not typed.",
            TerminalEnd.NotCertain("CSI ?99h") to "This screen cannot be shown for certain (CSI ?99h).", TerminalEnd.Closed to "The computer has closed this terminal.",
        )) { live.phase = OpenTerminal.Phase.Ended(end); says(text); phone.onNodeWithText("Open again").assertIsDisplayed() }
        phone.onNodeWithText("Open again").performClick()
        assertEquals(listOf("ok", "again"), live.keys)
        live.isTryingAgain = true
        says("The line broke. Connecting again…"); phone.onNodeWithText("Open again").assertDoesNotExist()
        live.isTryingAgain = false; live.canOpenAgain = false; live.phase = OpenTerminal.Phase.Ended(TerminalEnd.TakenOff)
        says("The computer has taken this phone off its list."); phone.onNodeWithText("Open again").assertDoesNotExist()
        assertEquals(0, older)
        live.phase = OpenTerminal.Phase.Ended(TerminalEnd.Refused(Refusal.Why.OLD_CORE))
        says("The live terminal needs a newer KOVAN on the computer.")
        assertEquals(1, older)
    }

    /** Somebody else is in her place: the same button leads there, also when she herself cannot be opened any more. */
    @Test fun openAgainLeadsToWhoeverIsThereNow() {
        val live = draw()
        var turned = 0
        live.canOpenAgain = false
        live.phase = OpenTerminal.Phase.Ended(TerminalEnd.AgentEnded)
        phone.waitForIdle(); phone.onNodeWithText("Open again").assertDoesNotExist()
        another = { turned += 1 }
        phone.waitForIdle(); phone.onNodeWithText("Open again").performClick()
        assertEquals(1 to emptyList<String>(), turned to live.keys)
        for (end in listOf(TerminalEnd.TakenOff, TerminalEnd.Refused(Refusal.Why.OLD_CORE))) {
            live.phase = OpenTerminal.Phase.Ended(end)
            phone.waitForIdle(); phone.onNodeWithText("Open again").assertDoesNotExist()
        }
        live.phase = OpenTerminal.Phase.Live
        phone.waitForIdle(); phone.onNodeWithText("Open again").assertDoesNotExist()
    }

    @Test fun aShellIsNoShe() {
        val live = draw(isAgent = false)
        live.isShell = true; live.phase = OpenTerminal.Phase.Ended(TerminalEnd.AgentEnded); phone.waitForIdle()
        phone.onNodeWithText("This terminal has ended. This is its last picture.").assertIsDisplayed()
    }

    @Test fun afterTheEndNoKeyIsPressed() {
        val live = draw()
        live.phase = OpenTerminal.Phase.Ended(TerminalEnd.AgentEnded); phone.waitForIdle()
        tap("Enter"); tap("One")
        assertEquals(emptyList<String>(), live.keys)
    }

    @Test fun fittingSaysItsPriceOnceAndIsNeverDoneWithoutTheTap() {
        val habits = Habits()
        val live = draw(habits)
        phone.onNodeWithContentDescription("Fit to phone").assertDoesNotExist()
        live.canFit = true; phone.waitForIdle()
        tap("Fit to phone")
        phone.onNodeWithText("Cancel").performClick(); phone.waitForIdle()
        assertEquals(emptyList<String>(), live.keys)
        tap("Fit to phone")
        phone.onNodeWithText("Fit to phone").performClick(); phone.waitForIdle()
        assertTrue(habits.knowsTheFit)
        live.isFitted = true; phone.waitForIdle()
        tap("Give her window its old size back")
        live.isFitted = false; phone.waitForIdle()
        tap("Fit to phone")
        assertEquals(listOf("fit true", "fit false", "fit true"), live.keys)
        assertTrue("${live.room}", live.room.first in 40..60 && live.room.second in 30..60)
    }

    @Test fun aLongPressMarksAWordAndCopiesIt() {
        val clipboard = phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val live = draw()
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        phone.onNodeWithTag("terminal").performTouchInput { longClick(Offset(5 * cell.x, cell.y / 2)) }
        phone.waitForIdle()
        phone.onNodeWithTag("handle-FIRST").assertExists(); phone.onNodeWithTag("handle-LAST").assertExists()
        phone.onNodeWithText("Copy").performClick(); phone.waitForIdle()
        assertEquals("two", clipboard.primaryClip?.getItemAt(0)?.text.toString())
        phone.onNodeWithText("Copy").assertDoesNotExist()
        assertEquals("nothing of it leaves the phone", emptyList<String>(), live.keys)

        clipboard.setPrimaryClip(ClipData.newPlainText(null, "ls\nrm x"))
        phone.onNodeWithTag("terminal").performTouchInput { longClick(Offset(5 * cell.x, cell.y / 2)) }
        phone.waitForIdle()
        phone.onNodeWithText("Paste").performClick(); phone.waitForIdle()
        assertEquals(listOf("paste ls\nrm x"), live.keys)
    }

    @Test fun aFingerThatGoesOnLooksBackAndTypesNothing() {
        val live = draw()
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        phone.onNodeWithTag("terminal").performTouchInput { down(Offset(100f, 100f)); repeat(20) { moveBy(Offset(0f, cell.y)) }; up() }
        phone.waitForIdle()
        assertTrue("${live.keys}", live.keys.isNotEmpty() && live.keys.all { it == "older" } && live.keys.size in 5..7)
    }

    @Test fun whoHearsTheScreenHearsItsRowsAndNoHiddenSign() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val live = draw()
        phone.onNodeWithText("one two three").assertExists(); phone.onNodeWithText("four").assertExists()
        live.glass = Glass(20, listOf(listOf(Cell("a", 1, Pen()), Cell("b\u202e", 1, Pen()), Cell("c", 1, Pen(looks = setOf(Pen.Look.HIDDEN))), Cell("d", 1, Pen()))), null)
        phone.waitForIdle()
        val heard = phone.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::all).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        assertTrue("$heard", heard.any { it.startsWith("ab") && it.endsWith("d") } && heard.none { '\u202e' in it || 'c' in it && it.startsWith("ab") })
        phone.onNodeWithText("one two three").assertDoesNotExist()
    }
    /** Without eyes there is no place to point at: the row itself leads to the question. */
    @Test fun whoHearsTheScreenCanOpenAnAddress() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val live = draw()
        fun actions(row: String) = phone.onNodeWithText(row).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals("a row without one", emptyList<String>(), actions("one two three").map { it.label })
        live.glass = Glass(60, listOf("see https://example.org/a and http://localhost:3000").map { row -> row.map { Cell(it.toString(), 1, Pen()) } }, null)
        phone.waitForIdle()
        val both = actions("see https://example.org/a and http://localhost:3000")
        assertEquals(listOf("Open example.org?", "Open localhost?"), both.map { it.label })
        phone.runOnUiThread { assertTrue(both.last().action()) }
        phone.waitForIdle()
        phone.onNodeWithTag("address").assertTextEquals("http://localhost:3000")
        assertEquals(null, shadowOf(phone.activity).nextStartedActivity)
        assertEquals("no key goes to her", emptyList<String>(), live.keys)
    }
    @Test fun twoPagesOfOneHostAreToldApart() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val live = draw()
        val row = "https://example.org/a https://example.org/b https://example.net/c"
        live.glass = Glass(80, listOf(row.map { Cell(it.toString(), 1, Pen()) }), null)
        phone.waitForIdle()
        val said = phone.onNodeWithText(row).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Open example.org/a?", "Open example.org/b?", "Open example.net?"), said.map { it.label })
        phone.runOnUiThread { assertTrue(said[1].action()) }
        phone.waitForIdle()
        phone.onNodeWithTag("address").assertTextEquals("https://example.org/b")
    }
    private fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)

    @Test @Config(qualifiers = "tr-rTR-w320dp-h534dp", fontScale = 2f) fun aSmallPhoneWithVeryLargeLettersHasAllKeys() {
        val live = draw()
        live.canFit = true; live.droppedKeys = true; phone.waitForIdle()
        for (name in listOf(R.string.key_escape, R.string.key_one, R.string.key_two, R.string.key_three, R.string.key_up, R.string.key_enter, R.string.key_tab, R.string.key_back_tab,
            R.string.key_control, R.string.key_left, R.string.key_down, R.string.key_right, R.string.open_the_keyboard, R.string.fit_to_phone)) {
            phone.onNodeWithContentDescription(phone.activity.getString(name)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
        phone.onNodeWithText(phone.activity.getString(R.string.terminal_ok)).assertIsDisplayed()
        assertTrue("room for a picture: ${live.room}", live.room.second >= 10)
    }

    @Test @Config(qualifiers = "tr-rTR-w320dp-h534dp", fontScale = 2f) fun withVeryLargeLettersTheQuestionBeforeFittingIsReadToItsEnd() {
        val live = draw()
        live.canFit = true; phone.waitForIdle()
        tap("Telefona sığdır")
        phone.readsToTheEnd("Oradaki geçmişinde bazı satırlar iki kez görünür.", "Telefona sığdır", "İptal")
        assertEquals("not before the yes", emptyList<String>(), live.keys)
    }

    /** As the card of a question: no key goes while another app's window lies over ours, also when it covers only the words. */
    @Test fun underAnotherWindowNoKeyGoesAndItSaysWhy() {
        val clipboard = phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(null, "ls"))
        val live = draw(Habits(knowsTheFit = true))
        live.canFit = true; phone.waitForIdle()
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        val keys = listOf("One" to "1", "Two" to "2", "Three" to "3", "Enter" to "ENTER", "Up" to "UP", "Left" to "LEFT", "Down" to "DOWN", "Right" to "RIGHT", "Tab" to "TAB",
            "Shift and tab" to "BACK_TAB", "Fit to phone" to "fit true")
        for (flag in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) {
            live.log.clear()
            for ((name, _) in keys) touch(phone.onNodeWithContentDescription(name), flag)
            assertEquals("covered", emptyList<String>(), live.keys)
            phone.onNodeWithText(COVERED).assertIsDisplayed()
            touch(phone.onNodeWithContentDescription("Escape"), flag)
            assertEquals("to leave stays free", listOf("ESCAPE"), live.keys)
            live.log.clear()
            for ((name, _) in keys) touch(phone.onNodeWithContentDescription(name), 0)
            assertEquals("the same finger, nothing over it", keys.map { it.second }, live.keys)
            phone.onNodeWithText(COVERED).assertDoesNotExist()

            live.log.clear()
            phone.onNodeWithTag("terminal").performTouchInput { longClick(Offset(5 * cell.x, cell.y / 2)) }
            phone.waitForIdle()
            touch(phone.onNodeWithText("Paste"), flag)
            assertEquals("covered", emptyList<String>(), live.keys)
            touch(phone.onNodeWithText("Paste"), 0)
            assertEquals(listOf("paste ls"), live.keys)
            phone.onNodeWithText("Paste").assertDoesNotExist()
        }
    }

    /** The phone's keyboard cannot look for other windows. So it opens only by a touch in sight, and a covered one closes it. */
    @Test fun theKeyboardOpensOnlyInSightAndACoveredTouchClosesIt() {
        draw()
        val phoneKeyboard = shadowOf(phone.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
        fun isOpen(): Boolean { phone.waitForIdle(); shadowOf(Looper.getMainLooper()).idle(); return phoneKeyboard.isSoftInputVisible }
        val picture = phone.onNodeWithTag("terminal")
        val key = phone.onNodeWithContentDescription("Open the keyboard")
        assertFalse("closed at first", isOpen())
        for (flag in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) for (opens in listOf(picture, key)) {
            touch(opens, flag)
            assertFalse("covered", isOpen())
            phone.onNodeWithText(COVERED).assertIsDisplayed()
            touch(opens, 0)
            assertTrue("in sight", isOpen())
            phone.onNodeWithText(COVERED).assertDoesNotExist()
            for (other in listOf(picture, phone.onNodeWithContentDescription("One"))) {
                touch(other, flag)
                assertFalse("a covered touch closes it", isOpen())
                phone.onNodeWithText(COVERED).assertIsDisplayed()
                touch(opens, 0)
                assertTrue("and one in sight opens it again", isOpen())
            }
            touch(key, flag)
            assertFalse(isOpen())
        }
    }

    /** Who only watches cannot allow anything here, and may read under any window. */
    @Test fun whoOnlyWatchesIsNotToldOfAnotherWindow() {
        now = reach(Refusal.Why.OLD_CORE)
        draw()
        touch(phone.onNodeWithTag("terminal"), MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        phone.onNodeWithText(COVERED).assertDoesNotExist()
    }

    @Test fun thePriceOfFittingIsNotAcceptedUnderAnotherWindow() {
        val live = draw()
        live.canFit = true; phone.waitForIdle()
        tap("Fit to phone")
        touch(phone.onNodeWithText("Fit to phone"), MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertEquals(emptyList<String>(), live.keys)
        touch(phone.onNodeWithText("Fit to phone"), 0)
        assertEquals(listOf("fit true"), live.keys)
    }

    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun whileThePageTakesKeysNoOtherAppDrawsOverIt() {
        shadowOf(phone.activity.application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        fun hides() = phone.activity.window.attributes.let { it.javaClass.getField("privateFlags").getInt(it) } and 0x00080000 != 0
        draw()
        assertTrue(hides())
        now = reach(Refusal.Why.SPLIT); phone.waitForIdle()
        assertFalse("who only looks answers nothing", hides())
    }

    /** Another app can put an address into the clipboard. To make text of it would open it, with the rights of this app. */
    @Test fun anAddressInTheClipboardIsNotOpened() {
        val clipboard = phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newRawUri("a file", Uri.parse("content://io.github.umitkacar.kovanz.files/computer.json")))
        val live = draw()
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        phone.onNodeWithTag("terminal").performTouchInput { longClick(Offset(5 * cell.x, cell.y / 2)) }
        phone.waitForIdle()
        phone.onNodeWithText("Paste").performClick(); phone.waitForIdle()
        assertEquals(emptyList<String>(), live.keys)
    }

    /** A finger as Android gives it to the window, with what Android knows about other windows over it. */
    private fun touch(on: SemanticsNodeInteraction, flags: Int) {
        val node = on.fetchSemanticsNode()
        val view = (node.root as RootForTest as ViewRootForTest).view
        val at = node.boundsInRoot.center
        val now = SystemClock.uptimeMillis()
        phone.runOnUiThread {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val finger = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
                val place = MotionEvent.PointerCoords().apply { x = at.x; y = at.y; pressure = 1f; size = 1f }
                val event = MotionEvent.obtain(now, now + if (action == MotionEvent.ACTION_UP) 20 else 0, action, 1, arrayOf(finger), arrayOf(place), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        phone.mainClock.advanceTimeBy(100)
        phone.waitForIdle()
    }

    // The drawing itself

    private val painter = TerminalPainter(24f, 2f)
    private fun picture(glass: Glass, marked: Marked? = null, isAwake: Boolean = true): Bitmap =
        Bitmap.createBitmap((glass.columns * painter.cell.x).toInt(), (glass.rows.size * painter.cell.y).toInt(), Bitmap.Config.ARGB_8888)
            .also { painter.draw(Canvas(it), glass, Dots.ZERO, it.width.toFloat(), it.height.toFloat(), marked, isAwake) }
    private fun Bitmap.at(row: Int, column: Int, x: Float = 0.5f, y: Float = 0.06f) = Integer.toHexString(getPixel(((column + x) * painter.cell.x).toInt(), ((row + y) * painter.cell.y).toInt()))
    private fun Bitmap.colours(row: Int, column: Int, width: Int = 1): Set<Int> {
        val left = (column * painter.cell.x).toInt() + 1
        val top = (row * painter.cell.y).toInt()
        return (left until ((column + width) * painter.cell.x).toInt()).flatMap { x -> (top until (top + painter.cell.y).toInt()).map { getPixel(x, it) } }.toSet()
    }
    private val paper = Integer.toHexString(Ink.paper.toArgb())

    @Test fun eachColourStandsInItsOwnCell() {
        val red = Pen(paper = Tint.Numbered(1))
        val drawn = picture(Glass(6, listOf(listOf(Cell("a", 1, Pen()), Cell("日", 2, red), Cell("b", 1, red), Cell("c", 1, Pen()))), null))
        assertEquals(listOf(paper, "ffc23621", "ffc23621", "ffc23621", paper, paper), (0..5).map { drawn.at(0, it) })
    }

    @Test fun aLetterNeverLiesOverTheNextOne() {
        // Wider than its cell in nearly every font.
        val drawn = picture(Glass(3, listOf(listOf(Cell("\u2e3b", 1, Pen()), Cell(" ", 1, Pen()), Cell(" ", 1, Pen()))), null))
        assertEquals(setOf(Ink.paper.toArgb()), drawn.colours(0, 1, 2))
        assertTrue("it is drawn", drawn.colours(0, 0).size > 1)
    }

    @Test fun aDotHasTheColourOfItsText() {
        val green = picture(Glass(1, listOf(listOf(Cell("\u23fa", 1, Pen(ink = Tint.True(0, 200, 0))))), null))
        assertEquals("ff00c800", green.at(0, 0, y = 0.55f))
        assertTrue("no picture in it", green.colours(0, 0).all { it ushr 16 and 0xff <= 0x10 && it and 0xff <= 0x0a })
    }

    @Test fun turnedMarkedAndHiddenLetters() {
        fun one(vararg looks: Pen.Look) = Glass(1, listOf(listOf(Cell("x", 1, Pen(looks = looks.toSet())))), null)
        assertEquals(Integer.toHexString(Ink.text.toArgb()), picture(one(Pen.Look.TURNED)).at(0, 0))
        val place = TextPlace(0, 0)
        assertEquals(Integer.toHexString(Ink.cursor.toArgb()), picture(one(), Marked.of(place, place)).at(0, 0))
        assertEquals("nothing of a hidden letter is seen", setOf(Ink.paper.toArgb()), picture(one(Pen.Look.HIDDEN)).colours(0, 0))
        assertEquals("nor when the cursor stands on it", setOf(Ink.cursor.toArgb()), picture(Glass(1, one(Pen.Look.HIDDEN).rows, Cursor(0, 0))).colours(0, 0))
    }

    @Test fun aCursorThatTakesNoKeyIsOnlyAFrame() {
        val glass = Glass(2, listOf(emptyList()), Cursor(0, 1))
        val mark = Integer.toHexString(Ink.cursor.toArgb())
        assertEquals(mark, picture(glass).at(0, 1, y = 0.5f))
        assertEquals(paper, picture(glass, isAwake = false).at(0, 1, y = 0.5f))
        assertEquals("a line before the letter", listOf(mark, paper), picture(Glass(2, glass.rows, glass.cursor, 6)).let { listOf(it.at(0, 1, x = 0.1f, y = 0.5f), it.at(0, 1, x = 0.8f, y = 0.5f)) })
    }

    private companion object {
        const val COVERED = "Another app draws over this one. Close it, then allow."
        fun glass(picture: String) = picture.split('\n').map { row -> row.map { Cell(it.toString(), 1, Pen()) } }.let { rows -> Glass(40, rows + List(12 - rows.size) { emptyList() }, Cursor(1, 4)) }
    }
}
