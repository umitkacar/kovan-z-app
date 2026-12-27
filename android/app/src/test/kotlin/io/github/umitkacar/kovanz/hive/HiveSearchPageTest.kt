package io.github.umitkacar.kovanz.hive

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.isReadAloud
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.keyboard
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.share.FromOutside
import io.github.umitkacar.kovanz.share.Wish
import io.github.umitkacar.kovanz.standsAboveTheKeyboard
import io.github.umitkacar.kovanz.takesTheFrame
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.wayOfTheReader
import java.io.File
import kotlinx.coroutines.MainScope
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The search in the hive as a person sees and hears it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class HiveSearchPageTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val asked = mutableListOf<Call>()
    private val ways = ComputerWays { call ->
        asked += call
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve(if (call.path == "/v2/file") "file-limits.json" else "${call.path.removePrefix("/v2/")}.json").readText()).getJSONObject("reply")
        Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())
    }
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun room(agent: AgentId) = rooms.getOrPut(agent) { HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, pauseMs = 1), ways, MainScope()) }

    private val store = listOf(Written(1, "release-notes", "unknown", detail = "last_turn_failed"), Written(2, "courier", "working"), Written(3, "logs", agent = false))
    private val garden = listOf(Written(4, "web-shop", "done"), Written(5, "web-shop-2", "blocked"), Written(6, "tester"))
    private fun hive(vararg sessions: Pair<String, List<Written>>, unreadable: Set<String> = emptySet()) = HiveReading().read(sessionsOf(*sessions, unreadable = unreadable), 1)
    private val six get() = hive("store" to store, "garden" to garden)
    private var reading by mutableStateOf(HiveReading())
    private var wish by mutableStateOf<Wish?>(null)
    private var computer by mutableStateOf("first")
    /** All that the pages give to Android, for a new start of the app. */
    private var keeps: SaveableStateRegistry? = null

    private fun show(first: HiveReading = six, look: Look = Look.LIST, refresh: (suspend () -> Unit)? = null) {
        reading = first
        LookStore(phone.activity).look = look
        phone.setContent { HiveTheme {
            keeps = LocalSaveableStateRegistry.current
            rememberSaveable { mutableStateOf("canary") }
            rememberSaveableStateHolder().SaveableStateProvider(computer) { ComputerHive(reading, HiveStory().read(reading.sessions, 0), null, "test-host", ::room, {}, {}, tasks = { _, _ -> }, begins = { _, _ -> }, refresh = refresh, outside = wish?.let { FromOutside(null, it, null) { wish = null } }) }
        } }
    }
    private fun reads(next: HiveReading) { phone.runOnIdle { reading = reading.read(next.sessions, 1) }; phone.waitForIdle() }
    private fun opens() { phone.onNodeWithTag("finds").performClick(); phone.waitForIdle() }
    private fun types(words: String) { phone.onNodeWithTag("wanted").performTextInput(words); phone.waitForIdle() }
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun has(words: String) = phone.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()

    @Test fun aWordLeavesWhoFitsAndBackLeadsOut() {
        show()
        opens()
        phone.onNodeWithTag("places").assertDoesNotExist()
        types("web")
        assertEquals(listOf(true, true, false, false), listOf("web-shop", "web-shop-2", "tester", "store").map(::has))
        back()
        assertEquals("the hive is as it was", listOf(true, true, 1, 0), listOf(has("tester"), has("store"), count("places"), count("wanted")))
        opens()
        phone.onNodeWithTag("wanted").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    /** From the comb as well. There it is rows too. */
    @Test fun itIsThereInTheHive() {
        show(look = Look.HIVE)
        opens()
        types("courier")
        assertEquals(1 to 0, count("agent") to count("comb"))
    }

    @Test fun whatIsTypedGoesNowhere() {
        show(refresh = { ways.happened(null) })
        phone.waitForIdle()
        asked.clear()
        opens()
        types("geheimwort")
        phone.mainClock.advanceTimeBy(5_000)
        phone.waitForIdle()
        assertEquals("nothing is asked of the computer", emptyList<Call>(), asked)
        val all = phone.runOnIdle { written(keeps!!.performSave()) }
        assertTrue("the test sees what is kept", "canary" in all)
        assertFalse("the word is kept outside the app", "geheimwort" in all)
    }
    private fun written(one: Any?): String = when (one) {
        is Map<*, *> -> one.entries.joinToString { written(it.key) + "=" + written(it.value) }
        is Iterable<*> -> one.joinToString(transform = ::written)
        is Array<*> -> one.joinToString(transform = ::written)
        else -> one.toString()
    }

    @Test fun whoeverLeavesTheAppEndsTheSearch() {
        show()
        opens()
        types("web")
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertEquals(listOf(0, 1), listOf(count("wanted"), count("places")))
    }

    @Test fun herPageLeadsBackToTheSameSearch() {
        show()
        opens()
        types("web")
        phone.onNodeWithText("web-shop-2").performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("title").assertExists()
        back()
        assertEquals(listOf(true, false), listOf(has("web-shop-2"), has("tester")))
        phone.onNodeWithTag("wanted").assertIsDisplayed()
    }

    @Test fun whoeverComesFromOutsideDoesNotFindTheSearchInTheWay() {
        show()
        opens()
        types("web")
        phone.runOnIdle { wish = Wish.WHO_WAITS }
        phone.waitForIdle()
        assertEquals(1 to 0, count("inbox") to count("wanted"))
        phone.onNodeWithText("Hive").performClick()
        phone.waitForIdle()
        assertEquals(1 to 0, count("places") to count("wanted"))
    }

    @Test fun nobodyIsSaidWithTheStateThatIsChosen() {
        show()
        opens()
        phone.onNodeWithText("stopped at an error · 1").performClick().assertIsSelected()
        types("web")
        phone.onNodeWithText("No agent under “stopped at an error” matches “web”.").assertIsDisplayed()
        phone.onNodeWithTag("among-all").performClick()
        phone.waitForIdle()
        assertTrue(has("web-shop"))
        types("zzz")
        phone.onNodeWithText("No agent matches “webzzz”.").assertIsDisplayed().assert(isHeading())
        phone.onNodeWithTag("not-whole").assertDoesNotExist()
        reads(hive("store" to store, "garden" to emptyList(), unreadable = setOf("garden")))
        phone.onNodeWithText("Some sessions could not be read.").assertIsDisplayed()
    }

    /** The bar with the number of who waits is covered, so the number stands here. */
    @Test fun whoWaitsIsCountedWhileOneSearches() {
        show(hive("store" to store, "garden" to listOf(Written(4, "web-shop"), Written(5, "web-shop-2"), Written(6, "tester"))))
        opens()
        types("cour")
        phone.onNodeWithText("needs you").assertExists("also when nobody waits")
        reads(six)
        phone.onNodeWithText("needs you · 1").assertExists()
        assertTrue("the search goes on", has("courier"))
    }

    @Test fun aPullAsksWhoItIsNow() {
        var pulls = 0
        show(refresh = { pulls += 1 })
        opens()
        phone.onNodeWithText("working · 1").performClick()
        phone.waitForIdle()
        reads(hive("store" to listOf(store[0], Written(2, "courier", "done"), store[2]), "garden" to garden))
        assertTrue("she stays under the finger", has("courier"))
        phone.onNodeWithText("courier").performTouchInput { swipeDown(startY = 0f, endY = 900f) }
        phone.waitForIdle()
        assertEquals(1, pulls)
        assertFalse(has("courier"))
    }

    @Test fun theWayThereComesWithSixAndStays() {
        show(hive("store" to store, "garden" to garden.take(2)))
        phone.onNodeWithTag("finds").assertDoesNotExist()
        reads(six)
        phone.onNodeWithTag("finds").assertIsDisplayed()
        reads(hive("store" to store, "garden" to garden.take(2)))
        phone.onNodeWithTag("finds").assertIsDisplayed()
    }

    @Test fun anotherComputerHasItsOwnWayThere() {
        show()
        phone.onNodeWithTag("finds").assertIsDisplayed()
        phone.runOnIdle { computer = "second"; reading = hive("store" to store) }
        phone.waitForIdle()
        phone.onNodeWithTag("finds").assertDoesNotExist()
    }

    @Test fun withoutAQuestionNobodyIsMissed() {
        show()
        opens()
        reads(hive("store" to emptyList()))
        phone.onNodeWithTag("nobody").assertDoesNotExist()
        types("a")
        phone.onNodeWithText("No agent matches “a”.").assertIsDisplayed()
    }

    /** Her page comes beside the search, and what is typed next is meant for her. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h800dp") fun whoeverOpensHerHasLeftTheField() {
        show()
        opens()
        types("web")
        phone.onNodeWithTag("wanted").assertIsFocused()
        phone.onNodeWithText("web-shop-2").performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("title").assertExists()
        phone.onNodeWithTag("wanted").assertIsNotFocused()
    }

    /** The hive was away for a while. The search and its word are still there when she is left. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h800dp") fun backLeavesHerBeforeTheSearch() {
        show()
        opens()
        types("web")
        phone.onNodeWithText("web-shop-2").performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("hive-beside").performClick()
        assertEquals(0 to 1, count("wanted") to count("title"))
        back()
        assertEquals("the hive first", 1 to 1, count("wanted") to count("title"))
        back()
        assertEquals("then she", 1 to 0, count("wanted") to count("title"))
        phone.onNodeWithTag("wanted").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("web")))
        back()
        assertEquals("then the search", 0, count("wanted"))
    }

    private fun theBarHasOneLine() {
        show()
        val tops = listOf(phone.onNodeWithTag("finds"), phone.onNodeWithTag("begins"), phone.onNode(hasText("Tasks") or hasText("İşler"))).map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y }
        for (top in tops) assertEquals("$tops", tops[0], top, 1f)
    }
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp") fun theBarHasOneLineOnASmallGlass() = theBarHasOneLine()
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun alsoWithTheLargestLetters() = theBarHasOneLine()
    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun alsoInTurkish() = theBarHasOneLine()

    /** On its side, with the keyboard: the field and who is found, and what is chosen can still be seen. */
    @Test @Config(qualifiers = "en-rUS-w700dp-h360dp-land") fun aLowGlassHasTheFieldAndARow() {
        show()
        opens()
        phone.onNodeWithText("done · 1").performClick()
        types("web")
        phone.onNodeWithTag("states").assertExists()
        phone.keyboard()
        assertEquals(listOf(0, 0, 1), listOf(count("states"), count("begins"), count("chosen")))
        phone.standsAboveTheKeyboard("the field", phone.onNodeWithTag("wanted"))
        phone.onNodeWithTag("chosen").assertIsDisplayed()
        assertEquals("what a touch does, for the ear", "look among all", phone.onNodeWithTag("chosen").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        phone.onNodeWithText("web-shop").assertIsDisplayed()
        phone.onNodeWithTag("chosen").performClick()
        phone.waitForIdle()
        assertEquals("all of them again", 0, count("chosen"))
        phone.standsAboveTheKeyboard("the field", phone.onNodeWithTag("wanted"))
    }

    /** The line of the states goes away with the keyboard. When it is back, the chosen one is on the glass. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h360dp") fun theChosenStateIsSeenAgainWithoutTheKeyboard() {
        show()
        opens()
        phone.onNodeWithText("standby · 1").performScrollTo().performClick()
        phone.keyboard()
        assertEquals(listOf(0, 1), listOf(count("states"), count("chosen")))
        phone.keyboard(0)
        phone.onNodeWithText("standby · 1").assertIsSelected().assertIsDisplayed()
    }

    /** The longest state is chosen on the narrowest glass, and there is a field to type in. */
    @Test @Config(qualifiers = "tr-rTR-w320dp-h360dp") fun aNarrowGlassLeavesRoomForTheField() {
        show()
        opens()
        phone.onNodeWithText("sizi bekliyor · 1").performClick()
        types("web")
        phone.keyboard()
        phone.onNodeWithTag("wanted").assertWidthIsAtLeast(80.dp)
        phone.onNodeWithTag("chosen").assertIsDisplayed()
    }

    /** The field stands below the rows, and the ear comes to it first. From there the way leads on: who is meant, who was found, and out. */
    private fun theEarGoesForward(name: String) {
        show()
        opens()
        types("web")
        val page = phone.onRoot().fetchSemanticsNode()
        val way = phone.runOnUiThread { page.wayOfTheReader() }
        fun at(node: SemanticsNode) = way.indexOf(node.id)
        // The line of the states goes on beyond the edge, and the way leads through what is on the glass.
        val states = phone.onNodeWithTag("states").fetchSemanticsNode().children.filter { !it.boundsInRoot.isEmpty }
        assertTrue("$name: ${states.size} states on the glass, or this shows nothing", states.size > 1)
        val places = listOf(phone.onNodeWithTag("wanted").fetchSemanticsNode(), states.first(), states.last(), phone.onAllNodesWithTag("agent").fetchSemanticsNodes().first(), phone.onAllNodesWithTag("agent").fetchSemanticsNodes().last(), phone.onNodeWithTag("closes").fetchSemanticsNode()).map(::at)
        assertTrue("$name: all of them are on the way: $places", -1 !in places)
        assertEquals("$name: field, states, rows, close", places.sorted(), places)
    }
    @Test fun theFieldIsHeardBeforeTheRows() = theEarGoesForward("a phone")
    @Test @Config(qualifiers = "en-rUS-w1000dp-h800dp-land") fun alsoOnAWideGlass() = theEarGoesForward("a tablet")

    /** The page of the search goes under the frame of a screen reader. Android would put it on the first button of the hive. */
    @Test fun whoeverClosesTheSearchByEarIsAtItsButton() {
        phone.activity.isReadAloud()
        show()
        opens()
        phone.mainClock.autoAdvance = false
        val out = phone.onNodeWithTag("closes").fetchSemanticsNode()
        phone.runOnUiThread { out.takesTheFrame() }
        phone.onNodeWithTag("closes").performSemanticsAction(SemanticsActions.OnClick)
        // Behind a clock that stands still nobody has told Compose of the change yet.
        phone.waitForIdle()
        phone.mainClock.advanceTimeBy(100)
        phone.onNodeWithTag("finds").assertIsNotFocused()
        phone.mainClock.advanceTimeBy(400)
        phone.onNodeWithTag("finds").assertIsFocused()
    }

    @Test fun theNumberIsSaidOnce() {
        show()
        opens()
        phone.mainClock.autoAdvance = false
        fun said() = phone.onNodeWithTag("how-many").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        phone.onNodeWithTag("wanted").performTextInput("web")
        phone.mainClock.advanceTimeBy(200)
        assertEquals("the letters still come", "", said())
        phone.mainClock.advanceTimeBy(600)
        assertEquals("2 found", said())
        fun isNews() = SemanticsProperties.LiveRegion in phone.onNodeWithTag("how-many").fetchSemanticsNode().config
        assertTrue("it is said by itself", isNews())
        phone.runOnUiThread { reading = reading.read(sessionsOf("store" to store, "garden" to garden + Written(7, "web-mail")), 1) }
        phone.mainClock.advanceTimeBy(500)
        assertEquals(3, count("agent"))
        assertEquals("while it is being said it stays as it is", "2 found", said())
        phone.mainClock.advanceTimeBy(2_500)
        // It used to stay the old one for good, and whoever came back to it heard another number than the one that stands there.
        assertEquals("whoever goes there hears the number of now", "3 found", said())
        assertFalse("a reading is no news for the ear", isNews())
        phone.onNodeWithTag("wanted").performTextInput("zzz")
        phone.mainClock.advanceTimeBy(800)
        assertEquals("No agent matches “webzzz”.", said())
    }

    /** The eye reads it below the rows. */
    @Test fun theEarHearsThatNotAllCouldBeRead() {
        show()
        opens()
        reads(hive("store" to store, "garden" to emptyList(), unreadable = setOf("garden")))
        phone.mainClock.autoAdvance = false
        fun said() = phone.onNodeWithTag("how-many").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        phone.onNodeWithTag("wanted").performTextInput("zzz")
        phone.mainClock.advanceTimeBy(800)
        assertEquals("No agent matches “zzz”.\nSome sessions could not be read.", said())
        phone.runOnUiThread { reading = reading.read(sessionsOf("store" to store, "garden" to garden), 1) }
        phone.mainClock.advanceTimeBy(3_000)
        assertEquals("now it is certain", "No agent matches “zzz”.", said())
    }

    /** With 120 agents each letter draws the rows that stand on the glass, and no others. */
    @Test fun aLetterDrawsOnlyWhatCanBeSeen() {
        show(hive(*Array(12) { s -> "session $s" to List(10) { Written(s * 10 + it, "agent ${s * 10 + it}") } }))
        opens()
        val rows = composed { types("a") }.getValue("CellBee")
        assertTrue("$rows rows", rows in 3..40)
    }

    @Test fun whyAFolderIsThere() {
        show(hive("store" to store, "garden" to garden.take(2) + Written(6, "tester", folder = "~/work/letters")))
        opens()
        types("lett")
        phone.onNode(hasTestTag("agent") and hasText("~/work/letters")).assertExists()
        phone.onNodeWithTag("how-many").assertExists()
        assertEquals(1, count("agent"))
    }

    /** At a real keyboard the list moves with each step beyond the glass, and the person stays where they stand. */
    @Test fun tabGoesToEveryOneWhoWasFound() {
        show(hive("store" to (1..30).map { Written(it, "agent-$it") }))
        opens()
        val window = phone.activity.window
        phone.beginsWithKeys(window)
        val reached = linkedSetOf<String>()
        repeat(60) {
            phone.key(window, KeyEvent.KEYCODE_TAB)
            reached += phone.onAllNodesWithTag("agent").fetchSemanticsNodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.flatMap { it.config[SemanticsProperties.Text] }.map { it.text }.filter { it.startsWith("agent-") }
        }
        assertEquals("$reached", 30, reached.size)
    }

    /** Whoever moves the list with a finger wants to read it: the keyboard goes. */
    @Test fun aFingerOnTheListLeavesTheField() {
        show(hive("store" to (1..30).map { Written(it, "agent-$it") }))
        opens()
        phone.onNodeWithTag("wanted").performClick()
        phone.onNodeWithTag("wanted").assertIsFocused()
        phone.onNodeWithTag("hits").performTouchInput { swipeUp() }
        phone.waitForIdle()
        phone.onNodeWithTag("wanted").assertIsNotFocused()
    }
}
