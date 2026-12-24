package io.github.umitkacar.kovanz.link

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The list of the computers, and the name over the hive. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class ComputersPageTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private fun one(n: Int) = PairedComputer(listOf(Address("192.168.0.$n", 8765)), "%064x".format(n), "0123456789abcdef", "computer $n", "key-$n")
    private val done = mutableListOf<String>()
    private var all by mutableStateOf(emptyList<PairedComputer>())
    private var further by mutableStateOf(emptyList<String>())
    private var glances by mutableStateOf(emptyMap<String, Glance>())

    private fun show(count: Int) {
        all = (1..count).map(::one)
        screen.setContent {
            ComputersPage(all, all.associate { it.id to it.name }, one(1).id, glances, { done += "look" }, { done += "go ${it.last()}" }, { id, name -> done += "name ${id.last()} $name" }, { done += "unpair ${it.key}" }, { done += "another" }, { done += "close" }, further, { done += "further" }, { done += "introduce $it" })
        }
        screen.waitForIdle()
        assertEquals("it looks as soon as it opens", listOf("look", "further"), done)
        done.clear()
    }
    private fun more(name: String, what: String) { screen.onNodeWithContentDescription("$name · More").performScrollTo().performClick(); screen.onNodeWithText(what).performClick() }
    private fun rows() = screen.onAllNodesWithTag("one").fetchSemanticsNodes().map { row -> row.config[SemanticsProperties.Text].map { it.text } to row.config[SemanticsProperties.Selected] }

    @Test fun eachRowSaysHowItIsThereAndWhichIsOpen() {
        show(5)
        assertEquals("nothing is said that nobody knows", listOf("computer 2", "192.168.0.2:8765") to false, rows()[1])
        glances = mapOf(one(1).id to Glance.Answers(0), one(2).id to Glance.Answers(1), one(3).id to Glance.Answers(4), one(4).id to Glance.Silent, one(5).id to Glance.Unclear)
        screen.waitForIdle()
        assertEquals(listOf("It answers · nobody waits", "1 agent waits", "4 agents wait", "It does not answer", null), rows().map { (words, _) -> words.getOrNull(1).takeIf { words.size == 3 } })
        assertEquals(listOf(true, false, false, false, false), rows().map { it.second })
        screen.onNodeWithText("computer 3").performClick()
        assertEquals(listOf("go 3"), done)
        glances = mapOf(one(1).id to Glance.Answers(0, isWhole = false), one(2).id to Glance.Answers(1, isWhole = false))
        screen.waitForIdle()
        assertEquals("a session there could not be read: that is no word about nobody", listOf("It answers", "1 agent waits"), rows().take(2).map { it.first[1] })
    }

    @Test fun aPullAsksAllOfThemAgain() {
        show(2)
        screen.onRoot().performTouchInput { swipeDown(startY = height * 0.2f, endY = height * 0.9f) }
        screen.waitForIdle()
        assertEquals("and nobody is opened", listOf("look", "further"), done)
    }

    @Test fun aNameOfTheirOwn() {
        show(2)
        more("computer 2", "Name on this phone")
        assertEquals("the others stay in sight", 1, screen.onAllNodesWithTag("one").fetchSemanticsNodes().size)
        screen.onNode(hasSetTextAction()).performTextReplacement("cellar")
        screen.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<String>(), done)
        more("computer 2", "Name on this phone")
        screen.onNode(hasSetTextAction()).performTextReplacement("attic")
        screen.onNodeWithText("OK").performClick()
        assertEquals(listOf("name 2 attic"), done)
        screen.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    /** The question names the one that is meant and what goes, and only the yes counts. */
    @Test fun whoIsUnpairedIsNamedFirst() {
        show(2)
        more("computer 2", "Unpair")
        screen.onNodeWithText("Unpair from computer 2?").assertExists()
        screen.onNodeWithText("Your unsent messages for it go as well. The others stay paired.").assertExists()
        screen.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<String>(), done)
        more("computer 2", "Unpair")
        screen.onNodeWithText("Unpair").performClick()
        assertEquals(listOf("unpair key-2"), done)
    }

    @Test fun theLastOneHasNoOthersThatStay() {
        show(1)
        more("computer 1", "Unpair")
        screen.onNodeWithText("Unpair from computer 1?").assertExists()
        assertTrue(screen.onAllNodesWithText("The others stay paired.", substring = true).fetchSemanticsNodes().isEmpty())
        screen.onNodeWithText("Your unsent messages to its agents go with it.").assertExists()
    }

    @Test fun eightAreTheMost() {
        show(7)
        screen.onNodeWithTag("another").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("another"), done)
        all = (1..8).map(::one)
        screen.onNodeWithTag("another").performScrollTo().assertIsNotEnabled()
        screen.onNodeWithText("Eight computers are the most. Take one off first.").assertExists()
    }

    /** Whom the open one can introduce stands below the list, and only where there is room for one more. */
    @Test fun whomTheOpenOneKnowsIsOffered() {
        show(7)
        screen.onNodeWithText("Known to computer 1").assertDoesNotExist()
        further = listOf("studio", "garden-pc")
        screen.onNodeWithText("Known to computer 1").performScrollTo().assertExists()
        screen.onNodeWithText("It can bring this phone there without a code to scan.").assertExists()
        screen.onNodeWithText("garden-pc").performScrollTo().performClick()
        assertEquals(listOf("introduce garden-pc"), done)
        all = (1..8).map(::one)
        screen.waitForIdle()
        screen.onNodeWithText("garden-pc").assertDoesNotExist()
    }

    @Test fun theNameOverTheHiveLeadsToThemAndSaysThatSomebodyWaits() {
        var waits by mutableStateOf(false)
        screen.setContent { ComputerTitle("studio", waits) { done += "change" } }
        fun said() = screen.onNodeWithTag("computer").fetchSemanticsNode().config
        assertEquals(listOf("Computer: studio"), said()[SemanticsProperties.ContentDescription])
        assertEquals("Shows your computers", said()[SemanticsActions.OnClick].label)
        assertTrue(SemanticsProperties.StateDescription !in said())
        screen.onNodeWithTag("waits", useUnmergedTree = true).assertDoesNotExist()
        waits = true
        screen.waitForIdle()
        assertEquals("An agent waits on another computer.", said()[SemanticsProperties.StateDescription])
        screen.onNodeWithTag("computer").performClick()
        assertEquals(listOf("change"), done)
    }
}
