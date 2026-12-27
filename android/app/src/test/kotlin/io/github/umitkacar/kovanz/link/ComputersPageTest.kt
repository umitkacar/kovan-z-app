package io.github.umitkacar.kovanz.link

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextLayoutResult
import io.github.umitkacar.kovanz.goesAndComesBack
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
    private var named by mutableStateOf(emptyMap<String, String>())

    private fun show(count: Int, name: String? = null) {
        all = (1..count).map(::one).map { if (name == null) it else it.copy(name = name) }
        screen.setContent {
            ComputersPage(all, all.associate { it.id to it.name } + named, one(1).id, glances, { done += "look" }, { done += "go ${it.last()}" }, { id, name -> done += "name ${id.last()} $name" }, { done += "unpair ${it.key}" }, { done += "another" }, { done += "close" }, further, { done += "further" }, { done += "introduce $it" })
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

    /** Of each text in the first row: how it stands there, and where. */
    private fun texts() = screen.onAllNodes(hasAnyAncestor(hasTestTag("one")) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().map { node ->
        val layout = mutableListOf<TextLayoutResult>()
        screen.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(layout) }
        layout.single() to node.boundsInRoot
    }

    /** The smallest phone. No sign beside the words takes their room, and the one name of one word stays one. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h1200dp", fontScale = 2f) fun inTheLargestLettersNoNameIsBroken() {
        show(1, "Arbeitsrechner2")
        glances = mapOf(one(1).id to Glance.Silent)
        screen.waitForIdle()
        val (name, place) = texts().first()
        assertEquals("Arbeitsrechner2" to 1, name.layoutInput.text.text to name.lineCount)
        val more = screen.onNodeWithTag("more", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$more $place", more.bottom <= place.top && more.right > place.right)
        assertEquals("the reader aloud hears one place, and beside it the way to more", listOf(listOf("Arbeitsrechner2", "It does not answer", "192.168.0.1:8765") to true), rows())
        more("Arbeitsrechner2", "Unpair")
        assertEquals("the sign in the row is no tap on the row", emptyList<String>(), done)
        screen.onNodeWithText("Cancel").performClick()
        screen.onNodeWithText("Arbeitsrechner2").performClick()
        assertEquals(listOf("go 1"), done)
    }

    @Test fun aPullAsksAllOfThemAgain() {
        show(2)
        screen.onRoot().performTouchInput { swipeDown(startY = height * 0.2f, endY = height * 0.9f) }
        screen.waitForIdle()
        assertEquals("and nobody is opened", listOf("look", "further"), done)
    }

    @Test fun whoCannotPullHasAButtonForIt() {
        show(2)
        screen.onNodeWithContentDescription("Look again").performClick()
        screen.waitForIdle()
        assertEquals(listOf("look", "further"), done)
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

    /** The person came to write: the next key goes into the field, behind the name that stands there. */
    @Test fun theNextKeyGoesIntoTheName() {
        show(2)
        more("computer 2", "Name on this phone")
        screen.waitForIdle()
        screen.onNode(hasSetTextAction()).assertIsFocused()
        screen.onNode(hasSetTextAction()).performTextInput(" upstairs")
        screen.onNodeWithText("OK").performClick()
        assertEquals(listOf("name 2 computer 2 upstairs"), done)
    }

    /** An empty name takes the own one back, and the field says which one that is. */
    @Test fun theEmptyFieldShowsTheNameThatComesBack() {
        show(2)
        val own = all[1].copy(name = "their name")
        all = listOf(all[0], own)
        named = mapOf(own.id to "attic")
        screen.waitForIdle()
        more("attic", "Name on this phone")
        val example = hasText("their name") and hasAnyAncestor(hasTestTag("name"))
        screen.onNode(example, useUnmergedTree = true).assertDoesNotExist()
        screen.onNode(hasSetTextAction()).performTextReplacement("")
        screen.onNode(example, useUnmergedTree = true).assertIsDisplayed()
        screen.onNodeWithText("OK").performClick()
        assertEquals("it is no name that was typed", listOf("name 2 "), done)
    }

    /** The question names the one that is meant and what goes, and only the yes counts. */
    @Test fun whoIsUnpairedIsNamedFirst() {
        show(2)
        more("computer 2", "Unpair")
        screen.onNodeWithText("Unpair from computer 2?").assertExists()
        screen.onNodeWithText("Your unsent messages for it are deleted as well. The others stay paired.").assertExists()
        screen.onNodeWithText("Messages that your computer already has can still reach your agents, for two hours at most after you sent them.").assertExists()
        screen.onNodeWithText("kovan-app revoke on the computer stops them.").assertExists()
        screen.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<String>(), done)
        more("computer 2", "Unpair")
        // The question has to stand on the glass before its moment can pass.
        screen.waitForIdle()
        screen.mainClock.advanceTimeBy(700)
        screen.onNodeWithText("Unpair").performClick()
        assertEquals(listOf("unpair key-2"), done)
    }

    /** Whoever leaves the app is asked anew, and does not type a name twice. */
    @Test fun theQuestionGoesWithThePersonAndTheNameStays() {
        show(2)
        more("computer 2", "Unpair")
        screen.onNodeWithText("Unpair from computer 2?").assertExists()
        screen.activityRule.scenario.goesAndComesBack()
        screen.onNodeWithText("Unpair from computer 2?").assertDoesNotExist()
        more("computer 2", "Name on this phone")
        screen.onNode(hasSetTextAction()).performTextReplacement("attic")
        screen.activityRule.scenario.goesAndComesBack()
        screen.onNodeWithText("OK").performClick()
        assertEquals(listOf("name 2 attic"), done)
    }

    @Test fun theLastOneHasNoOthersThatStay() {
        show(1)
        more("computer 1", "Unpair")
        screen.onNodeWithText("Unpair from computer 1?").assertExists()
        assertTrue(screen.onAllNodesWithText("The others stay paired.", substring = true).fetchSemanticsNodes().isEmpty())
        screen.onNodeWithText("Your unsent messages to its agents are deleted as well.").assertExists()
        screen.onNodeWithText("Messages that your computer already has can still reach your agents, for two hours at most after you sent them.").assertExists()
        screen.onNodeWithText("kovan-app revoke on the computer stops them.").assertExists()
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
        assertEquals("show your computers", said()[SemanticsActions.OnClick].label)
        assertTrue(SemanticsProperties.StateDescription !in said())
        screen.onNodeWithTag("waits", useUnmergedTree = true).assertDoesNotExist()
        waits = true
        screen.waitForIdle()
        assertEquals("An agent waits on another computer.", said()[SemanticsProperties.StateDescription])
        screen.onNodeWithTag("computer").performClick()
        assertEquals(listOf("change"), done)
    }
}
