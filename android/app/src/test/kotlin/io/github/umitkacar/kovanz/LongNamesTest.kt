package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.umitkacar.kovanz.answers.MyAnswer
import io.github.umitkacar.kovanz.answers.MyAnswerRow
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.happened.HappenedRow
import io.github.umitkacar.kovanz.hive.AgentRow
import io.github.umitkacar.kovanz.hive.Handoff
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.look
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.link.LocalHasNoComputerLine
import io.github.umitkacar.kovanz.talk.AgentFrame
import io.github.umitkacar.kovanz.talk.TerminalSide
import io.github.umitkacar.kovanz.tasks.TaskRow
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A new agent has the name of her project's folder, up to 30 letters, and the second one there a "-2" behind it. Two that are drawn alike
 * would be one for the person: the pictures of such names are held against each other.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w320dp-h640dp")
class LongNamesTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var name by mutableStateOf("")
    private val folder = "release-notes-for-the-web-shop"

    private fun toldApart(tag: String, what: @Composable (String) -> Unit) {
        phone.setContent { HiveTheme { what(name) } }
        fun picture(of: String): Int {
            phone.runOnIdle { name = of }
            phone.waitForIdle()
            return phone.onNodeWithTag(tag, useUnmergedTree = true).captureToImage().toPixelMap().let { map -> List(map.width * map.height) { map[it % map.width, it / map.width] }.hashCode() }
        }
        val second = picture("$folder-2")
        assertEquals("the same name is drawn the same", second, picture("$folder-2"))
        assertNotEquals("the end of her name is not there", second, picture("$folder-3"))
        assertNotEquals("the beginning of her name is not there", second, picture("w${folder.drop(1)}-2"))
    }

    @Test fun inARow() = toldApart("agent") { AgentRow(PaneLook.WORKING, Worker.SCOUT, it, "working", "") {} }

    @Test fun inWhatHasHappened() = toldApart("did") { HappenedRow(Happened.Row(it, AgentId("p", "1.1"), 1, null, 0, null, null, null), it, Worker.SCOUT, isOpen = false) {} }

    @Test fun inWhatIHaveAnswered() = toldApart("answer") {
        MyAnswerRow(MyAnswer(UUID(0, 1), 0, it, AgentId("p", "1.1"), "Bash", MyAnswer.Said.ALLOWED, MyAnswer.Fate.ARRIVED), it, Worker.SCOUT, isThere = true, isOpen = false) {}
    }

    @Test fun inACellOfTheComb() = toldApart("cell") { Honeycomb { CombCell(it, "working", "", it, Color.Red, calls = false, picture = null, hasHoney = false) } }

    @Test fun overHerPage() = toldApart("title") { AgentFrame(it, Pane("%1", "claude %1", "claude", Pane.State.WORKING, null, false, null), {}) {} }

    /** Her terminal has the whole height, and her name a narrow edge beside it. */
    @Test @Config(qualifiers = "en-rUS-w640dp-h320dp-land") fun besideHerTerminal() =
        toldApart("title") { AgentFrame(it, Pane("%1", "claude %1", "claude", Pane.State.WORKING, null, false, null), {}, terminal = TerminalSide(true, {}) {}) {} }

    /** A key answers there and goes to that computer. With a keyboard the edge has few lines, and her name gives way first. */
    @Test @Config(qualifiers = "en-rUS-w640dp-h320dp-land") fun theComputerIsWholeBesideHerTerminalAndHerNameGivesWay() {
        val long = "$folder-$folder"
        var height by mutableStateOf(320.dp)
        phone.setContent {
            HiveTheme {
                CompositionLocalProvider(LocalComputerName provides "garden-pc in the long corridor, number 2", LocalHasNoComputerLine provides true) {
                    Box(Modifier.height(height).testTag("glass")) { AgentFrame(long, Pane("%1", "claude %1", "claude", Pane.State.WORKING, null, false, null), {}, terminal = TerminalSide(true, {}) {}) {} }
                }
            }
        }
        for (now in listOf(320.dp, 140.dp)) {
            phone.runOnIdle { height = now }
            phone.waitForIdle()
            val glass = phone.onNodeWithTag("glass").getUnclippedBoundsInRoot()
            val whose = phone.onNodeWithTag("whose", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("$now: both of its lines, and not ${whose.height}", whose.height >= 28.dp)
            assertTrue("$now: on the glass, and not down to ${whose.bottom}", whose.bottom <= glass.bottom)
            val name = phone.layoutOf(phone.onNodeWithText(long, useUnmergedTree = true))
            assertTrue("$now: something of her name is there", name.lineCount > 0 && name.size.height > 0)
            if (now == 140.dp) assertTrue("her name is cut", name.isLineEllipsized(name.lineCount - 1))
        }
    }

    /** The bar cuts a long name in the middle, and its letters do not grow. While it lies over the page nothing under it counts as seen. */
    private fun aFingerThatStaysShowsItWhole(terminal: TerminalSide? = null) {
        var isCovered = false
        phone.setContent { HiveTheme { AgentFrame("$folder-2", Pane("%1", "claude %1", "claude", Pane.State.WORKING, null, false, null), {}, terminal = terminal) { isCovered = LocalIsCovered.current } } }
        val whole = phone.onNodeWithTag("whole-name", useUnmergedTree = true)
        phone.onNodeWithTag("title").performTouchInput { down(center) }
        phone.mainClock.advanceTimeBy(100)
        whole.assertDoesNotExist()
        assertEquals("a touch is none that stays", false, isCovered)
        phone.mainClock.advanceTimeBy(1_000)
        phone.waitForIdle()
        val layout = phone.layoutOf(whole)
        assertEquals("$folder-2", layout.layoutInput.text.text)
        assertEquals("nothing is cut", listOf(false, false), listOf(layout.didOverflowHeight, (0 until layout.lineCount).any { layout.isLineEllipsized(it) }))
        assertEquals("in the letters of the person", phone.activity.resources.configuration.fontScale, layout.layoutInput.density.fontScale)
        assertEquals(true, isCovered)
        phone.onNodeWithTag("title").performTouchInput { up() }
        phone.waitForIdle()
        whole.assertDoesNotExist()
        assertEquals(false, isCovered)
    }
    @Test fun aFingerThatStaysOnHerNameShowsItWhole() = aFingerThatStaysShowsItWhole()
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersToo() = aFingerThatStaysShowsItWhole()
    @Test @Config(qualifiers = "en-rUS-w640dp-h320dp-land", fontScale = 2f) fun andBesideHerTerminal() = aFingerThatStaysShowsItWhole(TerminalSide(true, {}) {})

    private fun saysWhatSheDoes() {
        var pane by mutableStateOf<Pane?>(null)
        phone.setContent { HiveTheme { AgentFrame("garden", pane, {}, terminal = TerminalSide(true, {}) { Box(Modifier.testTag("her-terminal").fillMaxSize()) }) {} } }
        fun terminal() = phone.onNodeWithTag("her-terminal").fetchSemanticsNode().boundsInRoot
        val room = terminal()
        phone.breaksOnlyBetweenWords(phone.activity.getString(R.string.not_there_now), lines = 2)
        for (state in Pane.State.entries) for (isBackground in listOf(false, true)) {
            val now = Pane("%1", "claude %1", "claude", state, null, false, null, isBackground = isBackground)
            phone.runOnIdle { pane = now }
            phone.breaksOnlyBetweenWords(phone.activity.getString(now.look.word), lines = 2)
            assertEquals("her terminal has the same room while she is $state", room, terminal())
        }
    }
    @Test @Config(qualifiers = "en-rUS-w640dp-h320dp-land", fontScale = 2f) fun noWordOfWhatSheDoesIsBrokenBesideHerTerminal() = saysWhatSheDoes()
    @Test @Config(qualifiers = "tr-rTR-w640dp-h320dp-land", fontScale = 2f) fun norInTurkish() = saysWhatSheDoes()

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun withTheLargestLettersNothingOfHerNameIsMissing() {
        phone.setContent { HiveTheme { Box(Modifier.padding(16.dp)) { AgentRow(PaneLook.WORKING, Worker.SCOUT, "$folder-2", "working", "") {} } } }
        phone.isWhole("$folder-2", lines = 5)
    }

    private fun inATask() {
        val task = Task("t", "p", "Write the notes", Task.State.WORKING, null, Task.Agent("$folder-2", null), 0, 0, null, false)
        phone.setContent { HiveTheme { TaskRow(task, Project("p", folder, null, 1, null, null), saysMine = true, 300_500, isLeaving = false, mayRemove = false, {}) {} } }
        phone.isWhole(phone.onNodeWithText("$folder-2 · $folder", substring = true, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text, lines = 99)
    }
    @Test fun aTaskSaysWholeWhoWorksWhereAndSinceWhen() = inATask()
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun soItDoesWithTheLargestLetters() = inATask()

    private fun inAHandoff() {
        phone.setContent { HiveTheme { Handoff(Inbox.Item("handoff", "queued", "main", "h", null, null, null, false, "$folder-2", "$folder-3"), "", null) } }
        phone.isWhole("Handoff $folder-2 → $folder-3", lines = 99)
    }
    @Test fun aHandoffNamesBothWhole() = inAHandoff()
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun andAlsoWithTheLargestLetters() = inAHandoff()
}
