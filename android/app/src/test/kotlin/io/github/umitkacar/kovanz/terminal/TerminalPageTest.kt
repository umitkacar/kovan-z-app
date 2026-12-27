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
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.goesAndComesBack
import io.github.umitkacar.kovanz.isFocused
import io.github.umitkacar.kovanz.isReadAloud
import io.github.umitkacar.kovanz.isThereForAReader
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.keyboard
import io.github.umitkacar.kovanz.readsToTheEnd
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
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
        override var readAtMs: Long? = null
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
        /** What the computer reads back, and how often it was asked for it. */
        var reads: suspend () -> Lines? = { null }
        var asked = 0
        override suspend fun wholeLines(): Lines? { asked += 1; return reads() }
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
    private lateinit var focus: FocusManager
    /** She may ask something. */
    private var asks = false
    private val made = mutableListOf<Kept>()
    private var older = 0
    private val clicks = mutableListOf<Boolean>()
    private var another by mutableStateOf<(() -> Unit)?>(null)

    private fun draw(habits: Habits = Habits(), isAgent: Boolean = true, show: (@Composable () -> Unit) -> Unit = { phone.setContent(it) }, make: () -> Kept = { Kept() }): Kept {
        val page: @Composable () -> Unit = { focus = LocalFocusManager.current; InTheLanguageOfTheTexts { HiveTheme { TerminalPage(now, isAgent, habits, { make().also { made += it } }, { asks }, tooOld = { older += 1 }, another = another) { clicks += it } } } }
        show(page)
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
            TerminalEnd.Lost to "The line is broken. This is the last picture.", TerminalEnd.AgentEnded to "She has ended. This is her last picture.",
            TerminalEnd.Changed to "Her window on the computer has changed. Open her again from the hive.", TerminalEnd.Late to "Your key came too late and was not typed.",
            TerminalEnd.NotCertain("CSI ?99h") to "The app cannot show this screen correctly. Open it again, or look at the computer.", TerminalEnd.Closed to "The computer has closed this terminal.",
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

    /** A line that is over leaves its picture on the glass, and nobody shall take it for now. */
    @Test fun anOldPictureSaysOfWhenItIsAndIsPaler() {
        val live = draw()
        live.glass = Glass(40, List(60) { "one two three".map { Cell(it.toString(), 1, Pen()) } }, null)
        live.readAtMs = 1_797_801_049_282
        fun readAt() = phone.onAllNodesWithTag("read-at").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString { it.text } }
        /** The brightest place of her lines, below the notice. */
        fun light(): Float { phone.waitForIdle(); return phone.onNodeWithTag("terminal").captureToImage().toPixelMap().run { (0 until width).maxOf { x -> (height / 4 until height).maxOf { y -> this[x, y].luminance() } } } }
        val full = light()
        assertEquals("a picture of now", emptyList<String>(), readAt())
        for (end in listOf(TerminalEnd.Lost, TerminalEnd.Changed, TerminalEnd.Late, TerminalEnd.Closed, TerminalEnd.TakenOff)) {
            live.phase = OpenTerminal.Phase.Ended(end)
            assertTrue("$end is paler", light() < full * 0.8f)
            assertTrue("$end: ${readAt()}", readAt().single().startsWith("Showing the last reading from "))
        }
        live.isTryingAgain = true; phone.waitForIdle()
        assertEquals("the next picture is on its way", emptyList<String>(), readAt())
        live.isTryingAgain = false; live.phase = OpenTerminal.Phase.Ended(TerminalEnd.AgentEnded)
        assertEquals("this one stays true", full, light(), 0.01f)
        assertEquals(emptyList<String>(), readAt())
        live.phase = OpenTerminal.Phase.Ended(TerminalEnd.Lost); live.glass = null; phone.waitForIdle()
        assertEquals("no picture, no hour", emptyList<String>(), readAt())
    }

    /** Somebody else is in her place: the same button leads there, also when she herself cannot be opened any more. */
    /** The computer could not be reached at all, so there is no picture that could be the last one. */
    @Test fun aLineThatNeverOpenedPromisesNoPicture() {
        val live = draw(make = { Kept().also { it.glass = null } })
        live.phase = OpenTerminal.Phase.Ended(TerminalEnd.Lost); phone.waitForIdle()
        phone.onNodeWithText("The line is broken.").assertIsDisplayed()
        phone.onNodeWithText("Open again").assertIsDisplayed()
    }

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
        assertEquals("the second tap of a thumb", emptyList<String>(), live.keys)
        phone.mainClock.advanceTimeBy(700)
        phone.onNodeWithText("Fit to phone").performClick(); phone.waitForIdle()
        assertTrue(habits.knowsTheFit)
        live.isFitted = true; phone.waitForIdle()
        tap("Give her window its old size back")
        live.isFitted = false; phone.waitForIdle()
        tap("Fit to phone")
        assertEquals(listOf("fit true", "fit false", "fit true"), live.keys)
        assertTrue("${live.room}", live.room.first in 40..60 && live.room.second in 30..60)
    }

    @Test fun theQuestionAboutHerWindowGoesWithThePerson() {
        val habits = Habits()
        val live = draw(habits)
        live.canFit = true; phone.waitForIdle()
        tap("Fit to phone")
        phone.onNodeWithText("Fit her window to this phone?").assertExists()
        phone.activityRule.scenario.goesAndComesBack(); phone.waitForIdle()
        phone.onNodeWithText("Fit her window to this phone?").assertDoesNotExist()
        assertFalse("nobody has read what it costs", habits.knowsTheFit)
        assertFalse("fit true" in live.log)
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

    private fun copied() = (phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text.toString()
    /** What stands in the clipboard when the menu has gone. */
    private fun copiesTwoRows(live: Kept): String {
        choosesTwoRows(live)
        phone.waitUntil(5_000) { phone.onAllNodesWithText("Copy").fetchSemanticsNodes().isEmpty() }
        return copied()
    }
    /** From the first letter to the second row, and the touch on Copy. */
    private fun choosesTwoRows(live: Kept) {
        val clipboard = phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(null, "nothing yet"))
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        live.asked = 0
        phone.onNodeWithTag("terminal").performTouchInput { down(Offset(cell.x / 2, cell.y / 2)); advanceEventTime(800); moveTo(Offset(3.5f * cell.x, 1.5f * cell.y)); up() }
        phone.waitForIdle()
        phone.onNodeWithText("Copy").performClick()
    }

    private fun marksTheFirstWord() {
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        phone.onNodeWithTag("terminal").performTouchInput { longClick(Offset(1.5f * cell.x, cell.y / 2)) }
        phone.waitForIdle()
    }

    /** Pasted into a shell the two rows would be two commands. */
    @Test fun aLineThatTheEdgeHasBrokenIsCopiedWhole() {
        val row = "tar -czf the-whole-garden-of-yesterday.t"
        val live = draw(make = { Kept("$row\ngz garden") })
        fun reads(vararg lines: String, isScreenOnly: Boolean = false) { live.reads = { Lines(lines.toList(), hasMore = false, isScreenOnly, atMs = 0) } }
        reads("${row}gz garden")
        assertEquals("${row}gz g" to 1, copiesTwoRows(live) to live.asked)
        reads("${row}gz garden", isScreenOnly = true)
        assertEquals("her program draws the whole screen, and there nobody can trust it", "$row\ngz g", copiesTwoRows(live))
        live.reads = { null }
        assertEquals("no answer", "$row\ngz g", copiesTwoRows(live))
        live.reads = { awaitCancellation() }
        assertEquals("none within a second", "$row\ngz g" to 1, copiesTwoRows(live) to live.asked)
        live.glass = glass("one two three\nfour")
        phone.waitForIdle()
        assertEquals("no row reaches the edge, so nobody is asked", "one two three\nfour" to 0, copiesTwoRows(live) to live.asked)
        assertEquals("and nothing is typed", emptyList<String>(), live.keys)
    }

    /** The touch on Copy counts all the same. */
    @Test fun whoLeavesThePageWhileTheComputerIsAskedGetsTheRows() {
        val row = "tar -czf the-whole-garden-of-yesterday.t"
        val live = draw(make = { Kept("$row\ngz garden") })
        live.reads = { awaitCancellation() }
        choosesTwoRows(live)
        assertEquals("the computer has not answered", "nothing yet" to 1, copied() to live.asked)
        phone.activity.runOnUiThread { phone.activity.setContent { } }; phone.waitForIdle()
        assertEquals("row by row", "$row\ngz g", copied())
    }

    /** What stood in the clipboard before would run in the shell. */
    @Test fun whileTheComputerIsAskedNothingOldIsPasted() {
        val row = "tar -czf the-whole-garden-of-yesterday.t"
        val live = draw(make = { Kept("$row\ngz garden") })
        val answer = CompletableDeferred<Lines>()
        live.reads = { answer.await() }
        choosesTwoRows(live)
        phone.onNodeWithText("Copy").assertExists()
        phone.onNodeWithText("Paste").assertDoesNotExist()
        answer.complete(Lines(listOf("${row}gz garden"), hasMore = false, isScreenOnly = false, atMs = 0))
        phone.waitUntil(5_000) { phone.onAllNodesWithText("Copy").fetchSemanticsNodes().isEmpty() }
        marksTheFirstWord()
        phone.onNodeWithText("Paste").performClick(); phone.waitForIdle()
        assertEquals(listOf("paste ${row}gz g"), live.keys)
    }

    @Test fun theLastTouchOnCopyIsTheOneInTheClipboard() {
        val row = "tar -czf the-whole-garden-of-yesterday.t"
        val live = draw(make = { Kept("$row\ngz garden") })
        val answer = CompletableDeferred<Lines?>()
        live.reads = { answer.await() }
        choosesTwoRows(live)
        val cell = TerminalPainter(12f * phone.density.density, phone.density.density).cell
        phone.onNodeWithTag("handle-LAST").performTouchInput { down(center); moveBy(Offset(0f, -viewConfiguration.touchSlop - cell.y)); moveBy(Offset(cell.x / 2, 0f)) }
        phone.waitForIdle()
        phone.onNodeWithText("Copy").assertDoesNotExist()
        phone.onNodeWithTag("handle-LAST").performTouchInput { up() }
        phone.waitForIdle()
        assertEquals("the first one is still on its way", "nothing yet", copied())
        phone.onNodeWithText("Copy").performClick(); phone.waitForIdle()
        assertEquals("tar -", copied())
        answer.complete(null)
        phone.waitForIdle()
        assertEquals("the answer for the first one came later", "tar -", copied())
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
        assertEquals("a row without one", rowActions, actions("one two three").map { it.label })
        live.glass = Glass(60, listOf("see https://example.org/a and http://localhost:3000").map { row -> row.map { Cell(it.toString(), 1, Pen()) } }, null)
        phone.waitForIdle()
        val both = actions("see https://example.org/a and http://localhost:3000")
        assertEquals(listOf("Open example.org?", "Open localhost?") + rowActions, both.map { it.label })
        phone.runOnUiThread { assertTrue(both[1].action()) }
        phone.waitForIdle()
        phone.onNodeWithTag("address").assertTextEquals("http://localhost:3000")
        assertEquals(null, shadowOf(phone.activity).nextStartedActivity)
        assertEquals("no key goes to her", emptyList<String>(), live.keys)
    }
    /** They hear it row by row, and would paste one half of a command. */
    @Test fun whoHearsTheScreenCopiesTheWholeLine() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val before = "ls -lhat the-whole-garden-of-yesterday.t"
        val row = "tar -czf the-whole-garden-of-yesterday.t"
        val live = draw(make = { Kept("$before\n$row\ngz garden\nls") })
        live.reads = { Lines(listOf(before, "${row}gz garden", "ls"), hasMore = false, isScreenOnly = false, atMs = 0) }
        fun copies(heard: String): String {
            live.asked = 0
            (phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(null, "nothing yet"))
            val copy = phone.onNodeWithText(heard).fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Copy this line" }
            phone.runOnUiThread { assertTrue(copy.action()) }
            phone.waitUntil(5_000) { copied() != "nothing yet" }
            return copied()
        }
        /** Once, and then the ear finds nothing on its way through the picture. */
        fun isTold(): Boolean {
            phone.mainClock.advanceTimeBy(300); phone.waitForIdle()
            val isThere = phone.onAllNodesWithContentDescription("Copied the whole line.").fetchSemanticsNodes().isNotEmpty()
            phone.mainClock.advanceTimeBy(6_000); phone.waitForIdle()
            phone.onNodeWithContentDescription("Copied the whole line.").assertDoesNotExist()
            return isThere
        }
        assertEquals("from its first row", "${row}gz garden" to 1, copies(row) to live.asked)
        assertTrue("more than the row that was heard", isTold())
        assertEquals("a line of just this width stays alone", before to 1, copies(before) to live.asked)
        assertFalse("it is what was heard", isTold())
        assertEquals("from its last one", "${row}gz garden" to 1, copies("gz garden") to live.asked)
        assertTrue("a second time too", isTold())
        assertEquals("nobody is asked for a short one", "ls" to 0, copies("ls") to live.asked)
        live.reads = { null }
        assertEquals("no answer", "gz garden", copies("gz garden"))
    }

    /** The same word on top of itself is no change, and then the ear gets nothing the second time. */
    @Test fun aSecondLineWithinAFewSecondsIsToldAnew() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val row = "tar -czf the-whole-garden-of-yesterday.t"
        val live = draw(make = { Kept("$row\ngz garden") })
        live.reads = { Lines(listOf("${row}gz garden"), hasMore = false, isScreenOnly = false, atMs = 0) }
        val told = phone.onNodeWithContentDescription("Copied the whole line.")
        for (time in listOf("first", "second")) {
            (phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(null, "nothing yet"))
            val copy = phone.onNodeWithText(row).fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Copy this line" }
            phone.runOnUiThread { assertTrue(copy.action()) }
            phone.waitUntil(5_000) { copied() != "nothing yet" }
            phone.waitForIdle()
            assertTrue("$time time: not yet", phone.onAllNodesWithContentDescription("Copied the whole line.").fetchSemanticsNodes().isEmpty())
            phone.mainClock.advanceTimeBy(300); phone.waitForIdle()
            told.assertExists("$time time")
            assertEquals("a line lies over it", true, told.fetchSemanticsNode().let { word -> phone.runOnUiThread<Boolean> { word.isThereForAReader() } })
        }
    }

    @Test fun twoPagesOfOneHostAreToldApart() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val live = draw()
        val row = "https://example.org/a https://example.org/b https://example.net/c"
        live.glass = Glass(80, listOf(row.map { Cell(it.toString(), 1, Pen()) }), null)
        phone.waitForIdle()
        val said = phone.onNodeWithText(row).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Open example.org/a?", "Open example.org/b?", "Open example.net?") + rowActions, said.map { it.label })
        phone.runOnUiThread { assertTrue(said[1].action()) }
        phone.waitForIdle()
        phone.onNodeWithTag("address").assertTextEquals("https://example.org/b")
    }
    /** An agent can write more of them into one line than Compose takes. The others are in the line that is copied. */
    @Test fun aLineOfManyAddressesDoesNotEndTheAppForTheEar() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val live = draw()
        val row = (1..40).joinToString(" ") { "http://a$it" }
        live.glass = Glass(500, listOf(row.map { Cell(it.toString(), 1, Pen()) }), null)
        phone.waitForIdle()
        val said = phone.onNodeWithText(row).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals((1..26).map { "Open a$it?" } + rowActions, said)
    }
    /** An agent hides the cursor and draws a mark of her own. Of a pane that is higher than the glass the last words are seen, where her question stands, and not the top (the walk of 24 December). */
    @Test fun whereTheCursorIsHiddenTheGlassStandsAtTheLastWords() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val live = draw()
        fun words(last: Int) = ((1..last).map { n -> "row $n.".map { Cell(it.toString(), 1, Pen()) } } + listOf(listOf(Cell(" ", 1, Pen()))) + List(99 - last) { emptyList<Cell>() }).let { Glass(40, it, null, sight = lastWords(it)) }
        live.glass = words(70)
        phone.waitForIdle()
        phone.onNodeWithText("row 70.").assertExists()
        phone.onNodeWithText("row 1.").assertDoesNotExist()
        live.glass = words(74)
        phone.waitForIdle()
        phone.onNodeWithText("row 74.").assertExists()
        // What fits stands at its beginning.
        live.glass = words(3)
        phone.waitForIdle()
        phone.onNodeWithText("row 1.").assertExists()
    }
    private val rowActions = listOf("Copy this line", "Older lines", "Newer lines", "Larger", "Smaller")

    /** The eye has a finger that goes on, and one that stays. */
    @Test fun whoHearsTheScreenLooksBackAndTakesALineAlong() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        val live = draw()
        fun does(what: String) {
            val one = phone.onNodeWithText("one two three").fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == what }
            phone.runOnUiThread { assertTrue(one.action()) }
            phone.waitForIdle()
        }
        does("Older lines")
        assertEquals(listOf("older"), live.keys)
        does("Newer lines")
        assertEquals(listOf("older", "newer"), live.keys)
        does("Copy this line")
        val clipboard = phone.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("one two three", clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertEquals("nothing is typed", listOf("older", "newer"), live.keys)
    }

    /** Whoever hears the screen may see a little, and never comes to the picture as a whole. */
    @Test fun whoHearsTheScreenChoosesTheSizeAtALine() {
        phone.activity.isReadAloud()
        val habits = Habits(12f)
        draw(habits)
        fun does(what: String) { phone.onNodeWithText("one two three").fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == what }.let { one -> phone.runOnUiThread { assertTrue(one.action()) } }; phone.waitForIdle() }
        does("Larger")
        assertEquals(14.4f, habits.letters, 0.1f)
        does("Smaller")
        assertEquals(12f, habits.letters, 0.1f)
    }

    /** A switch and a keyboard have no finger on the glass, and get no lines of their own. */
    @Test fun whoHasNoFingerForItLooksBackAndChoosesTheSize() {
        val habits = Habits(12f)
        val live = draw(habits)
        fun actions() = phone.onNodeWithContentDescription("The picture of the terminal").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        fun does(what: String) { actions().single { it.label == what }.let { one -> phone.runOnUiThread { assertTrue(one.action()) } }; phone.waitForIdle() }
        assertEquals(listOf("Older lines", "Newer lines", "Larger", "Smaller"), actions().map { it.label })
        does("Older lines")
        assertEquals(listOf("older"), live.keys)
        does("Larger")
        assertEquals("and the phone remembers it", 14.4f, habits.letters, 0.01f)
        repeat(5) { does("Larger") }
        assertEquals(22f, habits.letters, 0.01f)
        does("Smaller")
        assertEquals(18.3f, habits.letters, 0.1f)
        assertEquals("nothing is typed", listOf("older"), live.keys)
    }
    @Test @Config(qualifiers = "en-rUS-w800dp-h400dp-land") fun onItsSideNobodyChoosesTheSize() {
        draw()
        val said = phone.onNodeWithContentDescription("The picture of the terminal").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Older lines", "Newer lines"), said.map { it.label })
    }
    private fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)

    private val allKeys = listOf(R.string.key_escape, R.string.key_one, R.string.key_two, R.string.key_three, R.string.key_up, R.string.key_enter, R.string.key_tab, R.string.key_back_tab,
        R.string.key_control, R.string.key_left, R.string.key_down, R.string.key_right, R.string.open_the_keyboard)
    /** Four letters of eleven have room in 36: "ctrl" and "tab" with its arrow. In so many rows the keys stand. */
    private fun rowsOfReadableKeys(): Int {
        draw()
        return allKeys.map { name ->
            phone.onNodeWithContentDescription(phone.activity.getString(name)).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(35.9.dp).fetchSemanticsNode().boundsInRoot.top
        }.distinct().size
    }
    @Test @Config(qualifiers = "en-rUS-w320dp-h534dp") fun aSmallPhoneHasItsKeysInTwoRows() = assertEquals(2, rowsOfReadableKeys())
    @Test @Config(qualifiers = "en-rUS-w800dp-h400dp-land") fun onItsSideTheyAreOneRow() = assertEquals(1, rowsOfReadableKeys())
    /** Beside another app the glass is lower than it is wide, and still narrow. */
    @Test @Config(qualifiers = "en-rUS-w411dp-h400dp-land") fun aLowPartOfTheGlassIsNoPhoneOnItsSide() = assertEquals(2, rowsOfReadableKeys())
    @Test @Config(qualifiers = "en-rUS-w240dp-h640dp") fun aNarrowPartOfTheGlassHasThreeRows() = assertEquals(3, rowsOfReadableKeys())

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

    /** Whether the page has the phone's keyboard open. */
    private fun isOpen(): Boolean {
        phone.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        return shadowOf(phone.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).isSoftInputVisible
    }

    /** A phone that is turned makes the page and her line anew. */
    @Test fun whoeverWasTypingTypesOnWhenThePhoneIsTurned() {
        val turns = StateRestorationTester(phone)
        draw(show = { turns.setContent(it) }) { Kept().apply { if (made.isNotEmpty()) phase = OpenTerminal.Phase.Opening } }
        touch(phone.onNodeWithTag("terminal"), 0)
        for (way in listOf("on its side", "and back")) {
            assertTrue("$way: it was open", isOpen())
            phone.keyboard()
            val before = made.last()
            turns.emulateSavedInstanceStateRestore()
            assertFalse("$way: the new line takes no key yet", isOpen())
            assertTrue("$way: it is another line", made.last() !== before)
            made.last().phase = OpenTerminal.Phase.Live
            assertTrue("$way: it is open again", isOpen())
            phone.key(phone.activity.window, KeyEvent.KEYCODE_A)
            assertEquals(way, listOf("a"), made.last().keys)
        }
    }

    @Test fun whatWasClosedStaysClosedWhenThePhoneIsTurned() {
        val turns = StateRestorationTester(phone)
        var next: OpenTerminal.Phase = OpenTerminal.Phase.Live
        draw(show = { turns.setContent(it) }) { Kept().apply { phase = next } }
        fun opens() { touch(phone.onNodeWithTag("terminal"), 0); assertTrue("in sight", isOpen()); phone.keyboard() }
        fun turn() { turns.emulateSavedInstanceStateRestore(); phone.waitForIdle() }
        opens(); phone.keyboard(0); turn()
        assertFalse("the person had closed it", isOpen())
        opens(); touch(phone.onNodeWithTag("terminal"), MotionEvent.FLAG_WINDOW_IS_OBSCURED); turn()
        assertFalse("a covered touch had closed it", isOpen())
        opens(); next = OpenTerminal.Phase.Ended(TerminalEnd.Closed); turn()
        made.last().phase = OpenTerminal.Phase.Live
        assertFalse("the new line had ended, and the person opened another one", isOpen())
        opens(); next = OpenTerminal.Phase.Opening; turn()
        now = reach(Refusal.Why.SPLIT); made.last().phase = OpenTerminal.Phase.Live
        assertFalse("meanwhile this phone may only look", isOpen())
        now = reach()
        assertFalse("and that was long ago", isOpen())
        opens(); turn()
        touch(phone.onNodeWithTag("terminal"), MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        made.last().phase = OpenTerminal.Phase.Live
        assertFalse("a covered touch came before the new line", isOpen())
    }

    /** She may have begun to ask while the phone was turned, and the next letter was meant for something else. */
    @Test fun noKeyboardOpensByItselfWhereSheMayAsk() {
        val turns = StateRestorationTester(phone)
        draw(show = { turns.setContent(it) }) { Kept().apply { if (made.isNotEmpty()) phase = OpenTerminal.Phase.Opening } }
        touch(phone.onNodeWithTag("terminal"), 0)
        assertTrue(isOpen())
        phone.keyboard()
        turns.emulateSavedInstanceStateRestore()
        asks = true
        made.last().phase = OpenTerminal.Phase.Live
        assertFalse("she may ask something", isOpen())
        phone.keyboard(0)
        asks = false
        turns.emulateSavedInstanceStateRestore()
        made.last().phase = OpenTerminal.Phase.Live
        assertFalse("it was closed when the phone was turned again", isOpen())
        touch(phone.onNodeWithTag("terminal"), 0)
        assertTrue("a touch opens it", isOpen())
    }

    /** The door puts the page away and brings it back, as a turn does, but somebody else may have had the phone meanwhile. */
    @Test fun whoeverComesBackLaterOpensTheKeyboardThemselves() {
        var isThere by mutableStateOf(true)
        draw(show = { page -> phone.setContent { val kept = rememberSaveableStateHolder(); if (isThere) kept.SaveableStateProvider("hive", page) } })
        for ((gone, opens) in listOf(1L to true, 6L to false)) {
            if (!isOpen()) touch(phone.onNodeWithTag("terminal"), 0)
            assertTrue("$gone: open", isOpen())
            phone.keyboard()
            isThere = false
            assertFalse("$gone: no page, no keyboard", isOpen())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(gone))
            isThere = true
            assertEquals("after $gone seconds", opens, isOpen())
        }
    }

    /** The phone's keyboard cannot look for other windows. So it opens only by a touch in sight, and a covered one closes it. */
    @Test fun theKeyboardOpensOnlyInSightAndACoveredTouchClosesIt() {
        draw()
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

    /** Whoever goes by keys sees where they stand, and still reads the first letter of every line. */
    @Test fun theRingLiesAroundHerLinesAndNotOnThem() {
        draw()
        val picture = phone.onNodeWithContentDescription("The picture of the terminal")
        phone.beginsWithKeys(phone.activity.window)
        // The first place on the page. Tab would not lead away: her terminal takes it.
        assertTrue("the focus is on her lines", picture.isFocused)
        fun ring(of: SemanticsNodeInteraction) = of.captureToImage().toPixelMap().run { (0 until width).sumOf { x -> (0 until height).count { y -> this[x, y] == Color(0xFFFBF6EC) } } }
        assertTrue("there is one", ring(phone.onRoot()) > 1_000)
        assertEquals("on her lines", 0, ring(picture))
    }

    /** A real keyboard cannot tell of another window either. The last touch did, and it counts until one comes in sight. */
    @Test fun underAnotherWindowNoRealKeyGoesUntilATouchInSight() {
        val live = draw()
        val picture = phone.onNodeWithTag("terminal")
        touch(picture, 0)
        fun types() { for (code in listOf(KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_ESCAPE)) phone.key(phone.activity.window, code) }
        types()
        assertEquals("in sight", listOf("y", "ENTER", "ESCAPE"), live.keys)
        live.log.clear()
        touch(picture, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        types()
        assertEquals("only the way out", listOf("ESCAPE"), live.keys)
        phone.onNodeWithText(COVERED).assertIsDisplayed()
        live.log.clear()
        touch(picture, 0)
        types()
        assertEquals("and again", listOf("y", "ENTER", "ESCAPE"), live.keys)
    }

    private val answering = listOf(KeyEvent.KEYCODE_Y to 0, KeyEvent.KEYCODE_1 to 0, KeyEvent.KEYCODE_SPACE to 0, KeyEvent.KEYCODE_ENTER to 0, KeyEvent.KEYCODE_NUMPAD_ENTER to 0, KeyEvent.KEYCODE_TAB to 0,
        KeyEvent.KEYCODE_TAB to (KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON), KeyEvent.KEYCODE_DEL to 0, KeyEvent.KEYCODE_C to (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON),
        KeyEvent.KEYCODE_DPAD_UP to (KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON), KeyEvent.KEYCODE_ESCAPE to (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
    private val harmless = listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_ESCAPE)
    private fun types() { for ((code, meta) in answering + harmless.map { it to 0 }) phone.key(phone.activity.window, code, meta) }
    private fun goThrough(live: Kept, where: String) {
        live.log.clear(); types()
        assertEquals(where, answering.size + harmless.size, live.keys.size)
        phone.onNodeWithText(BY_TOUCH).assertDoesNotExist()
    }

    /** The last touch says only that no window was there at that moment. So no key answers a question where one could come. */
    @Test fun whereAnotherAppCouldLieOverThePageNoRealKeyAnswersAQuestion() {
        val live = draw()
        touch(phone.onNodeWithTag("terminal"), 0)
        goThrough(live, "she asks nothing")
        asks = true
        live.log.clear()
        phone.key(phone.activity.window, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
        phone.onNodeWithText(BY_TOUCH).assertDoesNotExist()
        types()
        assertEquals("the arrows move the mark, and Escape leaves", listOf("UP", "DOWN", "LEFT", "RIGHT", "ESCAPE"), live.keys)
        phone.onNodeWithText(BY_TOUCH).assertIsDisplayed()
        live.log.clear()
        touch(phone.onNodeWithContentDescription("Two"), 0)
        touch(phone.onNodeWithContentDescription("Enter"), 0)
        assertEquals("a finger answers", listOf("2", "ENTER"), live.keys)
        phone.onNodeWithText(BY_TOUCH).assertDoesNotExist()
        types()
        asks = false
        live.log.clear()
        phone.key(phone.activity.window, KeyEvent.KEYCODE_Y)
        assertEquals("half a line is worse than none", emptyList<String>(), live.keys)
        touch(phone.onNodeWithTag("terminal"), 0)
        goThrough(live, "and she asks no more")
    }

    /** The new page has the focus only when somebody gives it, here as Tab would. */
    private fun turned(turns: StateRestorationTester): Kept {
        turns.emulateSavedInstanceStateRestore()
        phone.onNodeWithContentDescription("The picture of the terminal").performSemanticsAction(SemanticsActions.RequestFocus)
        phone.waitForIdle()
        return made.last()
    }

    /** To turn the phone is no touch in sight. */
    @Test fun whatTheLastTouchToldIsKnownWhenThePhoneIsTurned() {
        val turns = StateRestorationTester(phone)
        val before = draw(show = { turns.setContent(it) })
        touch(phone.onNodeWithTag("terminal"), MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        val live = turned(turns)
        assertTrue("it is another line", live !== before)
        phone.onNodeWithText(COVERED).assertIsDisplayed()
        for (code in listOf(KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_ESCAPE)) phone.key(phone.activity.window, code)
        assertEquals("only the way out", listOf("ESCAPE"), live.keys)
        touch(phone.onNodeWithTag("terminal"), 0)
        goThrough(live, "a touch in sight")
        phone.onNodeWithText(COVERED).assertDoesNotExist()
        goThrough(turned(turns), "and that is known behind the next turn")
    }

    /** The first half of the line stands with her, and not on the page that has gone. */
    @Test fun theRestOfALineIsHeldAlsoWhenThePhoneIsTurned() {
        val turns = StateRestorationTester(phone)
        draw(show = { turns.setContent(it) })
        touch(phone.onNodeWithTag("terminal"), 0)
        asks = true
        phone.key(phone.activity.window, KeyEvent.KEYCODE_Y)
        phone.onNodeWithText(BY_TOUCH).assertIsDisplayed()
        asks = false
        val live = turned(turns)
        phone.key(phone.activity.window, KeyEvent.KEYCODE_ENTER)
        assertEquals("she asks no more, and it is still half a line", emptyList<String>(), live.keys)
        phone.onNodeWithText(BY_TOUCH).assertIsDisplayed()
        touch(phone.onNodeWithTag("terminal"), 0)
        goThrough(live, "a touch frees them")
    }

    /** A keyboard app gets a real key before the page does, and may send it on as a text. So the key is taken before that. */
    @Test fun aKeyThatIsHeldBackDoesNotReachTheKeyboardApp() {
        val live = draw()
        touch(phone.onNodeWithTag("terminal"), 0)
        fun isTaken(code: Int) = phone.runOnUiThread {
            phone.activity.window.decorView.dispatchKeyEventPreIme(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, 0, 1, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD))
        }
        assertFalse("she asks nothing", isTaken(KeyEvent.KEYCODE_Y))
        asks = true
        for (code in harmless + KeyEvent.KEYCODE_SHIFT_LEFT + KeyEvent.KEYCODE_VOLUME_UP) assertFalse(KeyEvent.keyCodeToString(code), isTaken(code))
        assertTrue("held before the keyboard app", isTaken(KeyEvent.KEYCODE_Y))
        assertTrue(isTaken(KeyEvent.KEYCODE_ENTER))
        phone.waitForIdle()
        phone.onNodeWithText(BY_TOUCH).assertIsDisplayed()
        assertEquals(emptyList<String>(), live.keys)
    }

    /** A person with a screen reader touches nothing that the page could see, and would never get the keyboard back. */
    @Test fun whatAScreenReaderPressesFreesTheKeysAndARealKeyDoesNot() {
        val live = draw()
        val picture = phone.onNodeWithContentDescription("The picture of the terminal")
        touch(picture, 0)
        fun y() = phone.key(phone.activity.window, KeyEvent.KEYCODE_Y)
        asks = true
        y()
        asks = false
        phone.beginsWithKeys(phone.activity.window)
        phone.runOnIdle { focus.moveFocus(FocusDirection.Next) }
        phone.key(phone.activity.window, KeyEvent.KEYCODE_ENTER)
        assertEquals("a real Enter on the first key of the bar", listOf("ESCAPE"), live.keys)
        phone.runOnIdle { focus.moveFocus(FocusDirection.Previous) }
        assertTrue(picture.isFocused)
        y()
        assertEquals("a real key frees nothing", listOf("ESCAPE"), live.keys)
        phone.onNodeWithText(BY_TOUCH).assertIsDisplayed()
        phone.onNodeWithContentDescription("Up").performSemanticsAction(SemanticsActions.OnClick)
        phone.waitForIdle()
        phone.onNodeWithText(BY_TOUCH).assertDoesNotExist()
        y()
        assertEquals("a screen reader does", listOf("ESCAPE", "UP", "y"), live.keys)
    }

    /** It is the window that is asked, and not the number of the version. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun whereOtherAppsAreKeptAwayAKeyAnswers() {
        shadowOf(phone.activity.application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        asks = true
        val live = draw()
        touch(phone.onNodeWithTag("terminal"), 0)
        goThrough(live, "nobody can draw over the page")
    }
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun whereTheyWereNotKeptAwayNoKeyAnswersOnANewPhoneEither() {
        asks = true
        val live = draw()
        touch(phone.onNodeWithTag("terminal"), 0)
        types()
        assertEquals(listOf("UP", "DOWN", "LEFT", "RIGHT", "ESCAPE"), live.keys)
    }

    /** The way to the places of the app. They are free also under another window, for they only lead away. */
    @Test fun whatLeadsOutIsNotTyped() {
        val live = draw()
        val picture = phone.onNodeWithTag("terminal")
        touch(picture, 0)
        val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val both = ctrl or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        val out = listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3)
        for (code in out) phone.key(phone.activity.window, code, both)
        assertEquals("nothing of it is typed", emptyList<String>(), live.keys)
        phone.key(phone.activity.window, KeyEvent.KEYCODE_1, ctrl)
        phone.key(phone.activity.window, KeyEvent.KEYCODE_4, both)
        assertEquals("the others are hers", 2, live.keys.size)
        assertEquals("ctrl 1", live.keys.first())
        live.log.clear()
        phone.key(phone.activity.window, KeyEvent.KEYCODE_1, both, onTheGlass = true)
        assertEquals("from the glass it is hers too", 1, live.keys.size)
        live.log.clear()
        touch(picture, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
        fun isTaken(code: Int) = phone.runOnUiThread { phone.activity.window.decorView.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, both, 1, 0)) }
        assertEquals("the page of the app hears of these alone", listOf(false, false, false, true), (out + KeyEvent.KEYCODE_4).map(::isTaken))
        assertEquals(emptyList<String>(), live.keys)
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
        phone.mainClock.advanceTimeBy(700)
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

    /** As a press, as a line end that a keyboard writes, and with ctrl. */
    @Test fun eachEnterIsHeardHoweverItComes() {
        val own = Kept()
        var heard = 0
        val terminal = HeardTerminal(own) { heard += 1 }
        terminal.press(TerminalKey.ENTER)
        assertEquals("nobody may type", 0, heard)
        terminal.takesKeys = true
        terminal.press(TerminalKey.ENTER)
        terminal.type("\n")
        terminal.type("m", control = true)
        assertEquals(3, heard)
        terminal.press(TerminalKey.DOWN)
        terminal.type("yes")
        terminal.type("j", control = true)
        terminal.paste("one\ntwo")
        assertEquals("nothing of it is said to her yet", 3, heard)
        assertEquals("all of it arrives", listOf("ENTER", "ENTER", "\n", "ctrl m", "DOWN", "yes", "ctrl j", "paste one\ntwo"), own.log)
    }

    private companion object {
        const val BY_TOUCH = "Another app could be covering this page, and this phone cannot rule that out. Answer by touch, not by key."
        const val COVERED = "Another app draws over this one. Close it, then allow."
        fun glass(picture: String) = picture.split('\n').map { row -> row.map { Cell(it.toString(), 1, Pen()) } }.let { rows -> Glass(40, rows + List(12 - rows.size) { emptyList() }, Cursor(1, 4)) }
    }
}
