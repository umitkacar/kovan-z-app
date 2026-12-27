package io.github.umitkacar.kovanz.talk

import android.content.ClipboardManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.PageKeys
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.isReadAloud
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.ledTo
import io.github.umitkacar.kovanz.takesTheFrame
import java.io.File
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The talk drawn from tests/contract/v2/talk.json, read as the app reads a computer's answer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class TalkViewTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var reading by mutableStateOf(TalkReading())
    private var asks by mutableStateOf(false)
    private var hasCard by mutableStateOf(false)
    /** How often the person was led to a message of theirs, which stands there then. */
    private var toMine by mutableStateOf(0)
    private val seen = mutableListOf<String>()
    private var older = 0
    private var pages: PageKeys? = null
    /** The person came for what stands at the end. */
    private var atTheEnd = false
    private var toQuestion by mutableIntStateOf(0)
    /** Another one is another question. */
    private var askedId by mutableStateOf<String?>(null)
    /** How high the card is, and whether it has stood its moment. */
    private var cardHeight = 300.dp
    private var counts = false
    /** How high the talk may be. */
    private var most by mutableStateOf(Dp.Unspecified)

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    private fun page(change: (JSONObject) -> Unit = {}): TalkPage {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "talk.json").readText()).getJSONObject("reply")
        change(reply.getJSONObject("body").getJSONObject("data"))
        return TalkPage.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray()))
    }
    private fun words(id: String, text: String, atMs: Long = 1797801049282) = JSONObject().put("id", id).put("at_ms", atMs).put("who", "agent").put("cut", false).put("text", text)
    /** A talk of so many of her answers, each one several lines high. */
    private fun long(from: Int, to: Int, more: Boolean = false) = page { data ->
        data.put("items", JSONArray((from..to).map { words("n$it", "answer $it\n\nline\n\nline\n\nline") })).put("more", more).put("doing", JSONObject.NULL)
    }
    private fun draw(first: TalkReading, sets: (@Composable () -> Unit) -> Unit = phone::setContent) {
        reading = first
        sets { InTheLanguageOfTheTexts { HiveTheme { TalkView(reading, reading.activity(isWorking = true, asks), Modifier.heightIn(max = most), pages = pages, mine = if (toMine > 0) ({ Box(Modifier.testTag("my-message").fillMaxWidth().height(80.dp)) }) else null, toMine = toMine, asked = if (hasCard) ({ val isUnder = LocalIsUnder.current; counts = hasStoodAMoment(isUnder) && !isUnder; Box(Modifier.testTag("card").fillMaxWidth().height(cardHeight)) }) else null, askedId = askedId, atTheEnd = atTheEnd, toQuestion = toQuestion, seen = { seen += it }) { older++ } } } }
        phone.waitForIdle()
    }
    private fun texts(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }

    @Test fun theTalkOfTheContract() {
        draw(TalkReading().latest(page(), 1797801049282))
        phone.onNodeWithText("Testleri çalıştır, sonra özetle.").assertIsDisplayed()
        phone.onNodeWithText("110 test geçti, hata yok.").assertIsDisplayed()
        assertEquals(listOf("12 files read · 2 edited · 1 command run"), texts("work"))
        assertEquals("one time, at the beginning", 1, texts("time").size)
        assertEquals("the step that runs, and no count of it as done", listOf("Bash  swift build"), texts("now"))
        phone.onNodeWithText("Earlier in this talk").performClick()
        assertEquals(1, older)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h800dp") fun inTurkish() {
        draw(TalkReading().latest(page { it.put("doing", JSONObject.NULL) }, 1797801049282))
        assertEquals(listOf("12 dosya okudu · 2 dosya düzenledi · 1 komut çalıştırdı"), texts("work"))
        assertEquals(listOf("Düşünüyor"), texts("now"))
    }

    @Test fun aTapOpensTheStepsOfHerWork() {
        draw(TalkReading().latest(page(), 1))
        assertEquals(emptyList<String>(), texts("step"))
        phone.onNodeWithTag("work").performClick()
        assertEquals(listOf("Bash|swift test", "Read|Hive.swift"), texts("step"))
        phone.onNodeWithTag("work").performClick()
        assertEquals(emptyList<String>(), texts("step"))
    }

    private fun refused() = JSONObject(File(System.getProperty("kovanz.contract")!!, "talk.json").readText()).getJSONObject("refused").getJSONObject("work")

    /** Somebody said No to a step: it has not run, and nothing here says that it ran or failed. */
    @Test fun aDeniedStepHasNotRun() {
        val denied = refused()
        draw(TalkReading().latest(page { data -> data.getJSONArray("items").getJSONObject(1).put("work", denied); data.put("doing", denied) }, 1))
        assertEquals(listOf("1 denied, not run"), texts("work"))
        assertEquals("one that was denied is not the step that runs", listOf("Bash  Remove the old build|1 denied, not run"), texts("now"))
        phone.onNodeWithContentDescription("Denied, not run").assertDoesNotExist()
        phone.onNodeWithTag("work").performClick()
        assertEquals(listOf("Bash|Remove the old build"), texts("step"))
        phone.onNodeWithContentDescription("Denied, not run").assertIsDisplayed()
    }

    /** Red alone would say it only to whoever sees it, and sees red. */
    @Test fun aStepThatFailedSaysSo() {
        draw(TalkReading().latest(page { data -> data.getJSONArray("items").getJSONObject(1).getJSONObject("work").apply { put("failed", 1); getJSONArray("steps").getJSONObject(0).put("ok", false) } }, 1))
        phone.onNodeWithContentDescription("failed").assertDoesNotExist()
        phone.onNodeWithTag("work").performClick()
        phone.onNodeWithContentDescription("failed").assertIsDisplayed()
        assertEquals("the word is read with the step", 1, phone.onAllNodesWithTag("step").fetchSemanticsNodes().count { "failed" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun aStepIsWholeInTheLargestLetters() {
        val title = "python3 -m unittest tests.test_everything_that_a_phone_asks_of_the_computer"
        draw(TalkReading().latest(page { data -> data.getJSONArray("items").getJSONObject(1).getJSONObject("work").getJSONArray("steps").getJSONObject(0).put("title", title) }, 1))
        phone.onNodeWithTag("work").performClick()
        phone.isWhole(title, lines = 8)
    }

    /** Two lines of large letters hold no more than the beginning of a command. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun whatRunsNowIsWholeInTheLargestLetters() {
        val title = "python3 -m unittest tests.test_everything_that_a_phone_asks_of_the_computer"
        draw(TalkReading().latest(page { data -> data.getJSONObject("doing").getJSONArray("steps").getJSONObject(0).put("title", title) }, 1))
        phone.isWhole("Bash  $title", lines = 8)
    }

    /** Side and colour say to the eye who wrote it, and a finger marks what it wants to have. */
    @Test fun whoHearsTheTalkKnowsMyWordsAndCopiesAnyMessage() {
        draw(TalkReading().latest(page(), 1))
        assertEquals("You", phone.onNodeWithTag("mine").fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        val clipboard = phone.activity.getSystemService(ClipboardManager::class.java)
        for (words in listOf("Testleri çalıştır, sonra özetle.", "110 test geçti, hata yok.")) {
            val one = phone.onNodeWithText(words).fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
            assertEquals("Copy", one.label)
            phone.runOnUiThread { assertTrue(one.action()) }
            assertEquals(words, clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
    }

    /** Four blanks look like a tab, and make does not run them. */
    @Test fun aCopiedMakefileKeepsItsTabs() {
        val file = "all: app\n\t./build app\ntest:\n\t./run tests"
        draw(TalkReading().latest(page { it.put("items", JSONArray(listOf(words("1", "Here:\tit is\n\n```make\n$file\n```")))) }, 1))
        val drawn = phone.onNodeWithText("./build app", substring = true).fetchSemanticsNode().config
        assertEquals("the glass draws blanks", file.replace("\t", "    "), drawn[SemanticsProperties.Text].single().text)
        val clipboard = phone.activity.getSystemService(ClipboardManager::class.java)
        phone.runOnUiThread { assertTrue(drawn[SemanticsActions.CustomActions].single().action()) }
        val whole = "Here:    it is\n\n```make\n$file\n```"
        assertEquals("by an action of the box", whole, clipboard.primaryClip!!.getItemAt(0).text.toString())
        clipboard.clearPrimaryClip()
        phone.onNodeWithTag("copy").performClick()
        assertEquals("by the button", whole, clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test fun deniedAndFailedStandBesideEachOther() {
        draw(TalkReading().latest(page { data -> data.getJSONArray("items").getJSONObject(1).put("work", refused().put("ran", 3).put("failed", 3)) }, 1))
        assertEquals(listOf("3 commands run · 2 failed · 1 denied, not run"), texts("work"))
    }

    @Test fun codeKeepsItsColumnsAndNothingOfHersIsHidden() {
        val code = "a  b\n" + "x".repeat(200)
        draw(TalkReading().latest(page { it.put("items", JSONArray(listOf(words("1", "## Done\n\n1. first\n\n```\n$code\n```").put("cut", true), JSONObject().put("id", "2").put("at_ms", 1).put("who", "agent").put("newer", 1)))) }, 1))
        phone.onNodeWithText("Done").assertIsDisplayed()
        assertEquals(1, phone.onAllNodesWithTag("code").fetchSemanticsNodes().size)
        val height = phone.onNodeWithText(code).fetchSemanticsNode().size.height
        assertTrue("two lines of code, not wrapped: $height", height < 80 * phone.density.density)
        phone.onNodeWithText("The rest is too long for the phone. It is on the computer.").assertIsDisplayed()
        phone.onNodeWithText("Something this app cannot show").assertIsDisplayed()
    }

    @Test fun aTimeStandsAfterAQuarterOfAnHourOfSilence() {
        val start = 1797801049282
        val at = listOf(start, start + 15 * 60_000, start + 30 * 60_000 + 1)
        draw(TalkReading().latest(page { it.put("items", JSONArray(at.mapIndexed { i, ms -> words("$i", "w$i", ms) })) }, start))
        assertEquals(2, texts("time").size)
    }

    @Test fun aQuestionStandsAfterHerLastWordsAndComesIntoSight() {
        draw(TalkReading().latest(long(1, 20), 1))
        phone.runOnIdle { asks = true; hasCard = true }
        phone.waitForIdle()
        phone.onNodeWithTag("card").assertIsDisplayed()
        val card = phone.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        assertTrue("below her words", phone.onNodeWithText("answer 20").fetchSemanticsNode().boundsInRoot.bottom <= card.top)
        assertTrue("whole: $card", card.height >= 299 * phone.density.density)
    }

    @Test fun aQuestionCanBeAnsweredWithoutATalk() {
        hasCard = true
        draw(TalkReading().withoutTalk())
        phone.onNodeWithText("No record of this talk").assertIsDisplayed()
        phone.onNodeWithTag("card").assertIsDisplayed()
    }

    @Test fun itOpensAtTheEndAndMovesOnWithHer() {
        draw(TalkReading().latest(long(1, 20), 1))
        phone.onNodeWithText("answer 20").assertIsDisplayed()
        phone.onNodeWithText("Latest").assertDoesNotExist()
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.waitForIdle()
        phone.onNodeWithText("answer 24").assertIsDisplayed()
        assertEquals("n24", seen.last())
    }

    /** [turns]: Android makes the page anew. Else only its height changes, as with a keyboard. */
    private fun theEndStaysInALowerGlass(turns: Boolean) {
        val page = StateRestorationTester(phone)
        draw(TalkReading().latest(long(1, 20), 1), page::setContent)
        for (height in listOf(240.dp, 700.dp, 400.dp)) {
            most = height
            if (turns) page.emulateSavedInstanceStateRestore()
            phone.waitForIdle()
            // In the lowest one her answer is higher than the glass, and its last line is what stands there.
            if (height > 240.dp) phone.onNodeWithText("answer 20").assertIsDisplayed()
            phone.onNodeWithTag("copy").assertIsDisplayed()
            phone.onNodeWithText("Latest").assertDoesNotExist()
        }
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.waitForIdle()
        phone.onNodeWithText("answer 24").assertIsDisplayed()
    }
    @Test fun theEndStaysWhenThePageBecomesLower() = theEndStaysInALowerGlass(turns = false)
    @Test fun theEndStaysWhenThePhoneIsTurned() = theEndStaysInALowerGlass(turns = true)

    /** [first] sends the talk on a way, and [then] comes before it has arrived. Each is drawn by itself: two changes in one drawing would be no such moment. [isShort]: the way to the end of a few words is over within some frames, so [then] comes as soon as the talk has left its place. */
    private fun onItsWay(first: () -> Unit, isShort: Boolean = false, then: () -> Unit) {
        fun range() = phone.onNodeWithTag("talk").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun place() = range().value()
        fun changes(what: () -> Unit) = phone.runOnUiThread { what(); Snapshot.sendApplyNotifications() }
        phone.mainClock.autoAdvance = false
        val before = place()
        changes(first)
        if (isShort) {
            var frames = 0
            while (place() == before && frames++ < 30) phone.mainClock.advanceTimeByFrame()
            assertTrue("it has left and is not at the end: $before, ${place()}", place() != before && range().run { value() < maxValue() })
        } else {
            phone.mainClock.advanceTimeBy(80)
            val one = place()
            phone.mainClock.advanceTimeByFrame()
            assertTrue("it moves: $before, $one, ${place()}", one != before && place() != one)
        }
        changes(then)
        phone.mainClock.autoAdvance = true
        phone.waitForIdle()
    }

    /** Her second answer comes while the talk is on its way to the first one. */
    @Test fun twoAnswersInOneMomentLeaveTheReaderAtTheEnd() {
        draw(TalkReading().latest(long(1, 20), 1))
        onItsWay({ reading = reading.newer(long(21, 24), 2)!! }, isShort = true) { reading = reading.newer(long(25, 28), 3)!! }
        phone.onNodeWithText("answer 28").assertIsDisplayed()
        phone.onNodeWithText("Latest").assertDoesNotExist()
    }

    /** The person has read back and is led to her question, and the words that she wrote before it come while the talk is on its way there. The question is higher than the glass and begins at its upper edge. */
    private fun herLastWordsDoNotHoldTheQuestionBack() {
        asks = true; hasCard = true; cardHeight = 1_600.dp
        draw(TalkReading().latest(long(1, 20), 1))
        repeat(2) { phone.onNodeWithTag("talk").performTouchInput { swipeDown() }; phone.waitForIdle() }
        onItsWay({ toQuestion += 1 }) { reading = reading.newer(long(21, 23), 2)!! }
        val top = phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y
        assertTrue("its head stands at the upper edge: $top", top >= 0 && top < 20 * phone.density.density)
    }
    @Test fun herLastWordsComeWhileTheQuestionIsBrought() = herLastWordsDoNotHoldTheQuestionBack()
    @Test @Config(fontScale = 2f) fun theyComeInTheLargestLetters() = herLastWordsDoNotHoldTheQuestionBack()

    /**
     * The page opens from an alert with what the app knew before: the question before this one. That goes, the new one comes, and then the words that
     * she wrote before it, each in a reading of its own. How many frames lie between them nobody knows.
     */
    private fun theQuestionBeforeDoesNotHoldTheNewOneBack() {
        asks = true; hasCard = true; askedId = "before"; atTheEnd = true; toQuestion = 1; cardHeight = 1_600.dp
        draw(TalkReading().latest(long(1, 20), 1))
        phone.mainClock.autoAdvance = false
        fun changes(frames: Int, what: () -> Unit) {
            phone.runOnUiThread { what(); Snapshot.sendApplyNotifications() }
            repeat(frames) { phone.mainClock.advanceTimeByFrame() }
        }
        var last = 20
        for (gone in listOf(0, 1, 3, 12)) for (between in listOf(0, 1, 3, 12)) {
            changes(gone) { hasCard = false; asks = false }
            changes(between) { hasCard = true; asks = true; askedId = "now $gone $between" }
            changes(0) { reading = reading.newer(long(last + 1, last + 2), last.toLong())!! }
            last += 2
            phone.mainClock.advanceTimeBy(3_000)
            val top = phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y
            assertTrue("$gone frames without a card, $between before her words: its head stands at $top", top >= 0 && top < 20 * phone.density.density)
        }
        phone.mainClock.autoAdvance = true
    }
    @Test fun theQuestionBeforeIsGoneAndTheNewOneStandsAtTheUpperEdge() = theQuestionBeforeDoesNotHoldTheNewOneBack()
    @Test @Config(fontScale = 2f) fun andInTheLargestLetters() = theQuestionBeforeDoesNotHoldTheNewOneBack()

    /**
     * A talk that stayed behind comes back with its old words when its computer is opened again. Her new question stands there from the first moment,
     * and what she wrote before it comes [frames] later.
     */
    private fun oldWordsDoNotHoldTheQuestionBack(frames: Int) {
        asks = true; hasCard = true; askedId = "now"; atTheEnd = true; toQuestion = 1; cardHeight = 1_600.dp
        phone.mainClock.autoAdvance = false
        draw(TalkReading().latest(long(1, 20), 1))
        repeat(frames) { phone.mainClock.advanceTimeByFrame() }
        phone.runOnUiThread { reading = reading.newer(long(21, 24), 2)!!; Snapshot.sendApplyNotifications() }
        phone.mainClock.advanceTimeBy(3_000)
        val top = phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y
        phone.mainClock.autoAdvance = true
        assertTrue("her words came $frames frames later: its head stands at $top", top >= 0 && top < 20 * phone.density.density)
    }
    @Test fun aTalkThatStayedBehindShowsTheNewQuestionFromItsHead() = oldWordsDoNotHoldTheQuestionBack(0)
    @Test fun alsoWhenItsWordsComeInTheMiddleOfTheWay() = oldWordsDoNotHoldTheQuestionBack(5)
    @Test fun andWhenTheyComeBehindIt() = oldWordsDoNotHoldTheQuestionBack(90)
    @Test @Config(fontScale = 2f) fun andSoInTheLargestLetters() = oldWordsDoNotHoldTheQuestionBack(5)

    /** They were at the end and are led to a message of theirs, which has no room beside her question. Her words that come now do not take them away from it. */
    @Test fun herWordsDoNotTakeThemFromTheirMessage() {
        most = 300.dp; asks = true; hasCard = true; cardHeight = 260.dp
        draw(TalkReading().latest(long(1, 20), 1))
        phone.onNodeWithTag("card").assertIsDisplayed()
        onItsWay({ toMine += 1 }) { reading = reading.newer(long(21, 24), 2)!! }
        phone.onNodeWithTag("my-message").assertIsDisplayed()
    }

    /** All of it was on the glass, and now it is not. */
    @Test fun aShortTalkThatHasNoRoomAnyMoreShowsItsEnd() {
        val page = StateRestorationTester(phone)
        draw(TalkReading().latest(long(1, 3), 1), page::setContent)
        phone.onNodeWithText("answer 1").assertIsDisplayed()
        most = 240.dp
        page.emulateSavedInstanceStateRestore()
        phone.waitForIdle()
        phone.onNodeWithTag("copy").assertIsDisplayed()
        phone.onNodeWithText("Latest").assertDoesNotExist()
    }

    @Test fun aReaderWhoWentBackStaysThere() {
        draw(TalkReading().latest(long(1, 20), 1))
        phone.onNodeWithTag("talk").performTouchInput { swipeDown() }
        phone.onNodeWithText("Latest").assertIsDisplayed()
        // All answers are equally high, so a place without its words would say little.
        fun first() = texts("hers").first() to phone.onAllNodesWithTag("hers").fetchSemanticsNodes().first().positionInRoot
        val before = first()
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.waitForIdle()
        assertEquals(before, first())
        phone.onNodeWithText("Latest").performClick()
        phone.onNodeWithText("answer 24").assertIsDisplayed()
        phone.onNodeWithText("Latest").assertDoesNotExist()
    }

    /** By keys as by a finger: whoever has turned back stays there, and at the end the talk moves on with her again. */
    @Test fun whoeverTurnsAPageBackStaysThere() {
        pages = PageKeys()
        draw(TalkReading().latest(long(1, 20), 1))
        fun turn(way: Int) { phone.runOnUiThread { pages!!.turn!!(way) }; phone.waitForIdle() }
        // The list keeps some that have left the glass, so to be there is not to be seen.
        fun places() = phone.onAllNodesWithTag("hers").fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.map { it.positionInRoot }
        turn(-1)
        phone.onNodeWithText("Latest").assertIsDisplayed()
        phone.onNodeWithText("answer 20").assertIsNotDisplayed()
        val before = places()
        assertTrue("some are seen", before.size > 2)
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.waitForIdle()
        assertEquals(before, places())
        repeat(12) { turn(1) }
        phone.onNodeWithText("answer 24").assertIsDisplayed()
        phone.runOnIdle { reading = reading.newer(long(25, 26), 3)!! }
        phone.waitForIdle()
        phone.onNodeWithText("answer 26").assertIsDisplayed()
    }

    @Test fun itOpensAtTheFirstUnread() {
        draw(TalkReading(source = "s-1", lastRead = "n5").latest(long(1, 20), 1))
        val mark = phone.onNodeWithTag("unread").assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
        assertTrue("at the top: $mark", mark < 60 * phone.density.density)
        phone.onNodeWithText("answer 6").assertIsDisplayed()
        phone.onNodeWithText("answer 20").assertDoesNotExist()
        phone.onNodeWithText("Latest").assertIsDisplayed()
        assertTrue("what is below the edge was not seen: $seen", "n20" !in seen)
    }

    /** The new words above it wait for the reader. */
    @Test fun whoeverTouchedAMessageIsLedToIt() {
        toMine = 1
        pages = PageKeys()
        draw(TalkReading(source = "s-1", lastRead = "n5").latest(long(1, 20), 1))
        phone.onNodeWithTag("my-message").assertIsDisplayed()
        assertEquals("nothing above it counts as read", emptyList<String>(), seen)
        phone.onNodeWithTag("to-the-new").assertIsDisplayed()
        repeat(4) { phone.runOnUiThread { pages!!.turn!!(-1) }; phone.waitForIdle() }
        phone.onNodeWithTag("my-message").assertDoesNotExist()
        phone.runOnIdle { toMine = 2 }
        phone.waitForIdle()
        phone.onNodeWithTag("my-message").assertIsDisplayed()
        phone.runOnIdle { reading = reading.copy(source = "s-2") }
        phone.waitForIdle()
        phone.onNodeWithTag("my-message").assertDoesNotExist()
        phone.onNodeWithTag("unread").assertIsDisplayed()
    }

    private val muchUnread get() = TalkReading(source = "s-1", lastRead = "n5").latest(long(1, 20), 1)
    private fun passes(ms: Long) { phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }

    /** What is new stays unread until the person has been there, and one touch leads there. */
    @Test fun whoeverCameForHerQuestionBeginsThere() {
        asks = true; hasCard = true; atTheEnd = true
        draw(muchUnread)
        phone.onNodeWithTag("card").assertIsDisplayed()
        phone.onNodeWithTag("unread").assertDoesNotExist()
        passes(2_000)
        assertEquals("nothing above the question counts as read", emptyList<String>(), seen)
        phone.onNodeWithTag("to-the-new").performClick()
        phone.waitForIdle()
        val mark = phone.onNodeWithTag("unread").assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
        assertTrue("at the top: $mark", mark < 60 * phone.density.density)
        phone.onNodeWithTag("to-the-new").assertDoesNotExist()
        assertTrue("now it is read, and not what lies below: $seen", seen.isNotEmpty() && "n20" !in seen)
        phone.onNodeWithText("Latest").performClick()
        phone.onNodeWithTag("card").assertIsDisplayed()
        assertEquals("n20", seen.last())
    }

    /** The card is drawn a moment after the words, and what she says meanwhile leads nobody away from it. */
    @Test fun aCardThatComesAMomentLaterIsWaitedFor() {
        asks = true; atTheEnd = true
        draw(muchUnread)
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.waitForIdle()
        phone.onNodeWithTag("card").assertDoesNotExist()
        phone.runOnIdle { hasCard = true }
        phone.waitForIdle()
        phone.onNodeWithTag("card").assertIsDisplayed()
        phone.onNodeWithTag("to-the-new").assertIsDisplayed()
    }

    @Test fun aQuestionThatIsGoneLeavesThePersonAtHerNewestWords() {
        atTheEnd = true
        draw(muchUnread)
        phone.onNodeWithText("answer 20").assertIsDisplayed()
        phone.onNodeWithTag("card").assertDoesNotExist()
        phone.onNodeWithTag("to-the-new").assertIsDisplayed()
        assertEquals(emptyList<String>(), seen)
    }

    /** All that is new fits above the question: then there is no way to it, and it is read. */
    @Test fun whatIsNewAndOnTheGlassNeedsNoWay() {
        asks = true; hasCard = true; atTheEnd = true
        draw(TalkReading(source = "s-1", lastRead = "n19").latest(long(1, 20), 1))
        phone.onNodeWithTag("unread").assertIsDisplayed()
        phone.onNodeWithTag("card").assertIsDisplayed()
        phone.onNodeWithTag("to-the-new").assertDoesNotExist()
        assertEquals("n20", seen.last())
    }

    /** The talk is read anew and nothing in it is new any more: no way leads to a place that is not there, and she counts as read again. */
    @Test fun withoutAPlaceOfTheNewThereIsNoWayToIt() {
        asks = true; hasCard = true; atTheEnd = true
        draw(muchUnread)
        phone.onNodeWithTag("to-the-new").assertIsDisplayed()
        phone.runOnIdle { reading = reading.copy(firstUnread = null) }
        phone.waitForIdle()
        phone.onNodeWithTag("to-the-new").assertDoesNotExist()
        assertEquals("n20", seen.lastOrNull())
    }

    /** Of a long command the person reads the beginning before the buttons. */
    @Test fun aQuestionHigherThanTheGlassBeginsWithItsHead() {
        asks = true; hasCard = true; atTheEnd = true; toQuestion = 1; cardHeight = 1_600.dp
        draw(muchUnread)
        val top = phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y
        assertTrue("its head is on the glass: $top", top >= 0 && top < 120 * phone.density.density)
        phone.onNodeWithText("Latest").assertIsDisplayed()
        // A note takes some of the room: nobody is moved on to the buttons.
        phone.runOnIdle { most = 500.dp }
        phone.waitForIdle()
        assertEquals(top, phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y, 1f)
    }

    /** Where few words have room "Latest" would lie over the very ones of the question. Whoever goes away from it has the way back. */
    private fun nothingLiesOverTheQuestion() {
        asks = true; hasCard = true; atTheEnd = true; toQuestion = 1; cardHeight = 1_600.dp
        draw(muchUnread)
        assertTrue("her card is on the glass", phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y >= 0)
        phone.onNodeWithText("Latest").assertDoesNotExist()
        repeat(2) { phone.onNodeWithTag("talk").performTouchInput { swipe(topCenter + Offset(0f, 10f), bottomCenter - Offset(0f, 10f), 1_000) }; phone.waitForIdle() }
        phone.onNodeWithText("Latest").assertIsDisplayed()
    }
    @Test @Config(fontScale = 2f) fun inTheLargestLettersNothingLiesOverTheQuestion() = nothingLiesOverTheQuestion()
    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land-xhdpi") fun onItsSideNothingLiesOverTheQuestion() = nothingLiesOverTheQuestion()

    /** One touch brings the card under a finger. Then it stands its moment first, also when an edge of it was there before. */
    @Test fun aCardThatIsBroughtStandsItsMomentAgain() {
        asks = true; hasCard = true; atTheEnd = true
        draw(muchUnread)
        assertFalse("it has only just come", counts)
        passes(700)
        assertTrue(counts)
        val glass = phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot.bottom
        phone.onNodeWithTag("talk").performTouchInput { swipe(center, center + Offset(0f, 180.dp.toPx()), 1_000) }
        phone.waitForIdle()
        assertTrue("an edge of it is left", phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y < glass)
        passes(700)
        assertTrue("the finger alone takes nothing away", counts)
        phone.onNodeWithText("Latest").performClick()
        phone.waitForIdle()
        assertFalse("it stands its moment again", counts)
        passes(700)
        assertTrue(counts)
    }

    /** Without room it is drawn and nobody sees it. */
    @Test fun aCardWithoutRoomDoesNotStand() {
        most = 0.dp
        asks = true; hasCard = true; atTheEnd = true
        draw(muchUnread)
        passes(2_000)
        assertFalse("nobody could see it", counts)
        phone.runOnIdle { most = Dp.Unspecified }
        phone.waitForIdle()
        assertFalse(counts)
        passes(700)
        assertTrue(counts)
    }

    /** Keyboard, field and notes can take the whole glass. */
    @Test fun anAnswerWithoutRoomWasNotSeen() {
        most = 0.dp
        draw(TalkReading(source = "s-1", lastRead = "n5").latest(long(1, 20), 1))
        assertEquals(emptyList<String>(), seen)
        phone.runOnIdle { most = Dp.Unspecified }
        phone.waitForIdle()
        assertTrue("now it was: $seen", seen.isNotEmpty())
    }

    @Test fun olderWordsComeInAboveAndNothingJumps() {
        draw(TalkReading(source = "s-1", lastRead = "n10").latest(long(11, 30, more = true), 1))
        phone.onNodeWithTag("talk").performTouchInput { swipeDown() }
        phone.onNodeWithText("Earlier in this talk").performClick()
        phone.runOnIdle { reading = reading.older(long(1, 10)) }
        phone.waitForIdle()
        val place = phone.onNodeWithText("answer 11").assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
        assertTrue("the old first one is still at the top: $place", place < 120 * phone.density.density)
        phone.onNodeWithText("Earlier in this talk").assertDoesNotExist()
    }

    @Test fun whenTheComputerIsSilentTheTalkStaysAndSaysSo() {
        draw(TalkReading().latest(page(), 1797801049282))
        assertEquals(emptyList<String>(), texts("old"))
        phone.runOnIdle { reading = reading.lost() }
        phone.onNodeWithText("110 test geçti, hata yok.").assertIsDisplayed()
        assertTrue(phone.onNodeWithText("The computer does not answer. Last read:", substring = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text.contains(":10"))
        assertEquals("nothing goes on for certain", emptyList<String>(), texts("now"))
    }

    /** Behind /clear her talk has no name for a moment. The words of before stand there, and a message waits. */
    @Test fun oldWordsWithoutATalkSayWhy() {
        draw(TalkReading().latest(page(), 1797801049282))
        phone.runOnIdle { reading = reading.withoutTalk() }
        phone.onNodeWithText("110 test geçti, hata yok.").assertIsDisplayed()
        phone.onNodeWithText("No record of this talk").assertIsDisplayed()
        phone.runOnIdle { reading = reading.latest(page(), 1797801049282) }
        assertEquals(emptyList<String>(), texts("old"))
    }

    @Test fun aQuestionStopsTheMovingLine() {
        draw(TalkReading().latest(page(), 1))
        assertEquals(1, texts("now").size)
        phone.runOnIdle { asks = true }
        assertEquals(emptyList<String>(), texts("now"))
    }

    /** The talk with a field under it, in which the person writes. The answer: how often the keyboard was put away since then. */
    private fun whileWriting(first: TalkReading): () -> Int {
        var away = 0
        val keyboard = object : SoftwareKeyboardController {
            override fun show() {}
            override fun hide() { away++ }
        }
        reading = first
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) { Column {
                TalkView(reading, null, Modifier.weight(1f), seen = {}) {}
                BasicTextField(rememberTextFieldState(), Modifier.testTag("field").fillMaxWidth().height(48.dp))
            } } } }
        }
        phone.onNodeWithTag("field").performClick().assertIsFocused()
        away = 0
        return { away }
    }

    /** Whoever drags the talk wants to read it. They stay in the field, as after Back: what was marked in her words stays marked, and a real keyboard writes on. */
    @Test fun aFingerThatDragsTheTalkPutsTheKeyboardAway() {
        val away = whileWriting(TalkReading().latest(long(1, 20), 1))
        phone.onNodeWithTag("talk").performTouchInput { swipeDown() }
        phone.onNodeWithText("Latest").assertIsDisplayed()
        assertEquals(1, away())
        phone.onNodeWithTag("field").assertIsFocused()
    }

    /** The talk moves by itself with each of her words, and nobody who writes loses the keyboard by that. */
    @Test fun herNextWordsLeaveTheKeyboard() {
        val away = whileWriting(TalkReading().latest(long(1, 20), 1))
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.onNodeWithText("answer 24").assertIsDisplayed()
        assertEquals(0, away())
    }

    /** "New" alone says to nobody who does not see the arrow where it leads. */
    @Test fun theWayToTheNewSaysToTheEarWhatItDoes() {
        asks = true; hasCard = true; atTheEnd = true
        draw(muchUnread)
        assertEquals("go to the first new message", phone.onNodeWithTag("to-the-new").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }

    @Test fun nothingToShowIsSaidInWords() {
        draw(TalkReading())
        phone.onNodeWithText("Reading the talk").assertIsDisplayed()
        phone.runOnIdle { reading = reading.lost() }
        phone.onNodeWithText("The computer does not answer").assertIsDisplayed()
        phone.runOnIdle { reading = reading.withoutTalk() }
        phone.onNodeWithText("No record of this talk").assertIsDisplayed()
        phone.runOnIdle { reading = reading.latest(page { it.put("items", JSONArray()) }, 1) }
        phone.onNodeWithText("Nothing said yet").assertIsDisplayed()
    }

    private fun hearsTheCard() = phone.onNodeWithTag("card").fetchSemanticsNode().let { phone.runOnUiThread { it.takesTheFrame() } }
    private fun ledBehindTheCard(first: TalkReading): List<String> {
        phone.activity.isReadAloud()
        hasCard = true; asks = true; atTheEnd = true
        draw(first)
        hearsTheCard()
        phone.mainClock.autoAdvance = false
        phone.runOnUiThread { hasCard = false; asks = false }
        phone.waitForIdle()
        phone.mainClock.advanceTimeBy(500)
        phone.waitForIdle()
        return phone.ledTo()
    }

    /** Her question has its answer, and the card goes under the frame of a screen reader: it goes on at what she does now. */
    @Test fun whoHeardHerQuestionGoesOnAtWhatSheDoes() =
        assertEquals(listOf("She is thinking"), ledBehindTheCard(TalkReading().latest(page { it.put("doing", JSONObject.NULL) }, 1)))

    @Test fun orWithoutATalkAtTheWordsThatSaySo() =
        assertEquals(1, ledBehindTheCard(TalkReading()).size)

    private val quiet get() = TalkReading().latest(page { it.put("doing", JSONObject.NULL) }, 1)
    /** What stands under the frame of the reader, as Android finds it. Two are equal when they are the same place of the page. Null: the frame stands nowhere. */
    private fun framed(): AccessibilityNodeInfo? = (phone.onRoot().fetchSemanticsNode().root as ViewRootForTest).view.accessibilityNodeProvider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
    private fun framesWhatIsLedTo() {
        val led = phone.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true), useUnmergedTree = true).fetchSemanticsNode()
        phone.runOnUiThread { led.takesTheFrame() }
        phone.mainClock.advanceTimeBy(1_000)
        phone.waitForIdle()
    }
    private fun then(change: () -> Unit) { phone.runOnUiThread(change); phone.waitForIdle(); phone.mainClock.advanceTimeBy(500); phone.waitForIdle() }

    /** She has done it, and the line that said so goes under the frame that was led there. */
    @Test fun whoWasLedToWhatSheDoesGoesOnWhenSheHasDoneIt() {
        ledBehindTheCard(quiet)
        framesWhatIsLedTo()
        then { asks = true }
        assertEquals("the line has gone, or this shows nothing", 0, texts("now").size)
        assertTrue("her newest words", phone.ledTo().single().contains("110 test geçti, hata yok."))
    }

    /** Led to her newest words, and she goes on with her work. */
    @Test fun theFrameStaysOnHerWordsWhenSheWorksOn() {
        phone.activity.isReadAloud()
        hasCard = true; asks = true; atTheEnd = true
        draw(quiet)
        hearsTheCard()
        phone.mainClock.autoAdvance = false
        then { hasCard = false }
        framesWhatIsLedTo()
        val before = checkNotNull(framed()) { "the frame stands there, or this shows nothing" }
        assertTrue("on all of her words at once, or this shows nothing", before.isScreenReaderFocusable)
        then { asks = false }
        assertEquals(1, texts("now").size)
        assertEquals("the words under the frame are the same ones", before, framed())
        assertTrue("and they are still one stop, though something stands below them now", framed()!!.isScreenReaderFocusable)
    }
}
