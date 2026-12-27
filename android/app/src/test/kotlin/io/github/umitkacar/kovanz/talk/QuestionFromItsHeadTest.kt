package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.layoutOf
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Nobody finds "Allow" on the glass without what it allows (the walk of 24 December, a phone on its side). A question that is higher than
 * the glass stands at its head, whichever way the person came to it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w900dp-h900dp-xhdpi")
class QuestionFromItsHeadTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val turns by lazy { StateRestorationTester(phone) }
    private val upright = DpSize(400.dp, 860.dp)
    private val onItsSide = DpSize(860.dp, 340.dp)
    private val her = AgentId("1.2.3", "70.99")
    private var items = (1..12).map { TalkItem("i$it", it * 1_000L, TalkItem.Who.AGENT, "answer $it\n\nline\n\nline", false, null, null) }
    private var hasTalk = true
    private val talk = object : TalkWay {
        override suspend fun latest(agent: AgentId) = if (hasTalk) TalkRead.Page(TalkPage("r", "c", items, false, null)) else TalkRead.NoTalk
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = SayResult.Sent
        override suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>, tap: Tap): SayResult = SayResult.Sent
        override suspend fun dropSaid(id: UUID) = DropResult.UNKNOWN
    }
    private val room by lazy { TalkRoom(her, talk, TalkMemory(File(place.root, "talk")), { 5_000L }, null) }
    private val answering = Answering({ phone.mainClock.currentTime }, pauseMs = 1)
    private val answered = mutableListOf<Int>()

    /** Twelve lines: whole on a phone that stands upright, and higher than one on its side. */
    private fun question(hash: String, first: String = "make clean") = Question(hash, "Run this command?", null, (listOf(first) + (2..12).map { "make part$it" }).joinToString("\n"), isCut = false, isAltered = false, isAnswerable = true, listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY)))
    private fun waits(question: Question) = Pane("%1", "ada", "claude", State.BLOCKED, null, false, Reach(her, true, null, asks = true, question, emptyList()))
    private var hers by mutableStateOf(Pane("%1", "ada", "claude", State.IDLE, null, false, Reach(her, true, null, false, null, emptyList())))
    /** Not a state: a turn draws the page once, with its new measures. */
    private var glass = upright
    private var lower by mutableStateOf(0.dp)
    private var atTheEnd = false
    private var toQuestion by mutableIntStateOf(0)

    private fun draw(on: DpSize) {
        glass = on
        turns.setContent { InTheLanguageOfTheTexts { HiveTheme { Column(Modifier.size(glass.width, glass.height - lower)) {
            TalkScreen("ada", hers, hers, room, answering, { n, _, _, _, _ -> answered += n; AnswerResult.SENT }, {}, {}, atTheEnd = atTheEnd, toQuestion = toQuestion) {}
        } } } }
        pass()
    }
    private fun pass() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(1_500); phone.waitForIdle() }
    private fun turn(to: DpSize) { glass = to; turns.emulateSavedInstanceStateRestore(); pass() }
    private fun asks(question: Question) { phone.runOnIdle { hers = waits(question) }; pass() }
    /** A finger pushes the talk up, or down, and does not throw it. At the side: "Latest" lies over the middle. */
    private fun pushes(dp: Int) { phone.onNodeWithTag("talk").performTouchInput { Offset(width * 0.1f, centerY).let { swipe(it + Offset(0f, dp.dp.toPx() / 2), it - Offset(0f, dp.dp.toPx() / 2), 1_500) } }; pass() }

    private fun standsAtItsHead(way: String, page: String = "talk") {
        val room = phone.onNodeWithTag(page).fetchSemanticsNode().boundsInRoot
        val card = phone.onNodeWithTag("card").fetchSemanticsNode()
        val top = card.positionInRoot.y
        assertTrue("$way: the card is higher than its room, or this shows nothing: ${card.size.height} of $room", card.size.height > room.height)
        assertTrue("$way: it begins at $top in $room", top >= room.top - 1 && top < room.top + 60 * phone.density.density)
    }

    @Test fun whoeverCameForIt() {
        hers = waits(question("a")); atTheEnd = true
        draw(onItsSide)
        standsAtItsHead("from an alert or the Inbox")
    }

    @Test fun whoeverIsLedToItOnAnOpenPage() {
        hers = waits(question("a"))
        draw(onItsSide)
        pushes(-100)
        phone.runOnIdle { toQuestion += 1 }
        pass()
        standsAtItsHead("led there")
    }

    @Test fun itComesWhileTheTalkIsOpen() {
        draw(onItsSide)
        asks(question("a"))
        standsAtItsHead("it comes")
    }

    @Test fun theNextOneTakesItsPlace() {
        hers = waits(question("a")); atTheEnd = true
        draw(onItsSide)
        repeat(4) { pushes(120) }
        phone.onNodeWithTag("allow").assertIsDisplayed()
        asks(question("b", "make other"))
        standsAtItsHead("the next one")
        phone.onNodeWithText("make other", substring = true).assertIsDisplayed()
    }

    @Test fun thePhoneIsTurned() {
        hers = waits(question("a")); atTheEnd = true
        draw(upright)
        phone.onNodeWithTag("allow").assertIsDisplayed()
        turn(onItsSide)
        standsAtItsHead("turned")
    }

    /** Where they stood in it was measured on another glass. */
    @Test fun thePhoneIsTurnedInTheMiddleOfIt() {
        hers = waits(question("a")); atTheEnd = true
        draw(onItsSide)
        pushes(120)
        assertTrue("they stand in the middle, or this shows nothing", phone.onNodeWithTag("card").fetchSemanticsNode().positionInRoot.y < 0)
        turn(onItsSide)
        standsAtItsHead("turned in the middle")
    }

    @Test fun theGlassGetsLower() {
        hers = waits(question("a")); atTheEnd = true
        draw(upright)
        phone.onNodeWithTag("allow").assertIsDisplayed()
        phone.runOnIdle { lower = 520.dp }
        pass()
        standsAtItsHead("lower")
    }

    /** Whoever has read down to the buttons is not thrown back by a note that takes some of the room. */
    @Test fun whoeverHasReadItStaysAtTheButtons() {
        hers = waits(question("a")); atTheEnd = true
        draw(onItsSide)
        repeat(4) { pushes(120) }
        phone.runOnIdle { lower = 20.dp }
        pass()
        phone.onNodeWithTag("allow").assertIsDisplayed()
    }

    @Test fun latestLeadsToItsHeadFirst() {
        hers = waits(question("a")); atTheEnd = true
        draw(onItsSide)
        repeat(3) { pushes(-120) }
        assertTrue("they have gone up, or this shows nothing", phone.onAllNodesWithTag("card").fetchSemanticsNodes().none { it.positionInRoot.y < phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot.top + 200 })
        phone.onNodeWithText("Latest").performClick()
        pass()
        standsAtItsHead("latest")
        phone.onNodeWithText("Latest").performClick()
        pass()
        phone.onNodeWithTag("allow").assertIsDisplayed()
    }

    @Test fun withoutATalkTheNextOneAndATurnBeginThereToo() {
        hasTalk = false
        hers = waits(question("a"))
        draw(onItsSide)
        beginsOnTheGlass("the first one")
        toTheButtonsWithoutATalk()
        asks(question("b", "make other"))
        beginsOnTheGlass("the next one")
        toTheButtonsWithoutATalk()
        turn(onItsSide)
        beginsOnTheGlass("turned")
    }

    private fun beginsOnTheGlass(way: String) {
        val command = phone.onNodeWithTag("command").fetchSemanticsNode()
        val seen = command.boundsInRoot
        assertTrue("$way: the first line stands at ${command.positionInRoot.y}, and $seen is on the glass", seen.height > 30 * phone.density.density && seen.top <= command.positionInRoot.y + 1)
    }

    private fun toTheButtonsWithoutATalk() {
        phone.onNodeWithTag("allow").performScrollTo()
        pass()
        val command = phone.onNodeWithTag("command").fetchSemanticsNode()
        assertTrue("the command begins above the glass, or this shows nothing", command.boundsInRoot.top > command.positionInRoot.y + 1)
    }

    /** A command higher than the glass, as the first question: from its head down to the buttons, and one touch. */
    @Test fun aLongOneIsReadAndAllowed() {
        readsToTheButtons()
        assertTrue("its command is not on the glass any more, or this shows nothing", beginning() < 0)
        phone.onNodeWithTag("allow").performClick()
        pass()
        assertEquals(listOf(1), answered)
    }

    /** Sixty lines before its first words and sixty behind them. */
    private fun hidden(before: String = "\n".repeat(60)) = question("a").copy(command = before + "rm -r build\n" + (1..60).joinToString("\n") { "make part$it" })

    /** A touch on "Allow" has led to the first words: they stand well inside the glass, with more of the command below them. */
    private fun leadsIntoTheGlass(way: String, asked: Question, on: DpSize = upright) {
        hers = waits(asked); atTheEnd = true
        draw(on)
        phone.onNodeWithTag("talk").performScrollToKey("end")
        pass()
        phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick)
        pass()
        assertEquals("$way: nobody has seen what it allows", emptyList<Int>(), answered)
        val glass = phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot
        val words = phone.onNodeWithText("rm -r build", substring = true, useUnmergedTree = true)
        val lines = phone.layoutOf(words)
        val line = lines.getLineForOffset(lines.layoutInput.text.indexOf("rm -r build"))
        val at = words.fetchSemanticsNode().positionInRoot.y
        val above = at + lines.getLineTop(line) - glass.top
        val below = glass.bottom - (at + lines.getLineBottom(line))
        val more = (line + 1 until lines.lineCount).count { at + lines.getLineBottom(it) <= glass.bottom }
        println("STANDS $way: ${(above / phone.density.density).toInt()} dp below the upper edge, ${(below / phone.density.density).toInt()} dp above the lower one, $more lines under it, glass ${(glass.height / phone.density.density).toInt()} dp")
        assertTrue("$way: $above of ${glass.height} above it", above > glass.height / 4 && above < glass.height / 2)
        assertTrue("$way: $more lines under it", more >= 2)
        phone.onNodeWithTag("talk").performScrollToKey("end")
        pass()
        phone.onNodeWithTag("allow").performClick()
        pass()
        assertEquals("$way: now they have been read", listOf(1), answered)
    }

    @Test fun theFirstWordsStandWellInsideTheGlass() = leadsIntoTheGlass("ordinary letters", hidden())
    @Test @Config(fontScale = 2f) fun soTheyDoInTheLargestLetters() = leadsIntoTheGlass("largest letters", hidden())
    @Test fun soTheyDoOnAPhoneOnItsSide() = leadsIntoTheGlass("on its side", hidden(), onItsSide)
    /** The keyboard takes so much. */
    @Test fun soTheyDoOverTheKeyboard() { lower = 320.dp; leadsIntoTheGlass("over the keyboard", hidden()) }
    @Test @Config(fontScale = 2f) fun soTheyDoOverTheKeyboardInTheLargestLetters() { lower = 320.dp; leadsIntoTheGlass("over the keyboard, largest letters", hidden()) }
    /** Blanks of other kinds than that of the keyboard. To a question with letters that are drawn as nothing there is no yes at all. */
    @Test fun blanksOfOtherKindsAreNoFirstWords() = leadsIntoTheGlass("behind other blanks", hidden(listOf("\u00A0", "\u2003", "\u3000", "\u2007").let { all -> (0 until 60).joinToString("") { all[it % all.size] + "\n" } }))

    private fun glassHeight() = phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot.height
    private fun toAllow() { phone.onNodeWithTag("talk").performScrollToKey("end"); pass() }
    /** Also where the button lies under the edge. */
    private fun allows() = phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick)

    /** Less room than one and a half lines: the first words go before what stands above them, or nobody could ever say yes. */
    @Test @Config(fontScale = 2f) fun onTheLowestGlassTheFirstWordsAreWhole() {
        hers = waits(hidden()); atTheEnd = true
        draw(upright)
        val words = phone.onNodeWithText("rm -r build", substring = true, useUnmergedTree = true)
        val lines = phone.layoutOf(words)
        val line = lines.getLineForOffset(lines.layoutInput.text.indexOf("rm -r build"))
        val high = lines.getLineBottom(line) - lines.getLineTop(line)
        repeat(3) { val more = (glassHeight() - 1.2f * high) / phone.density.density; phone.runOnIdle { lower += more.dp }; pass() }
        assertTrue("less than one and a half lines, or this shows nothing: ${glassHeight()} for $high", glassHeight() > 1.1f * high && glassHeight() < 1.3f * high)
        toAllow()
        allows()
        pass()
        assertEquals("nobody has seen what it allows", emptyList<Int>(), answered)
        val glass = phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot
        val at = words.fetchSemanticsNode().positionInRoot.y
        assertTrue("the line stands from ${at + lines.getLineTop(line)} to ${at + lines.getLineBottom(line)} in $glass", at + lines.getLineTop(line) >= glass.top - 1 && at + lines.getLineBottom(line) <= glass.bottom + 1)
        toAllow()
        allows()
        pass()
        assertEquals("now they have been read", listOf(1), answered)
    }

    /** A first word of two lines on a glass that has no room for both: it is never there whole, and the way to a yes stays open. */
    @Test @Config(fontScale = 2f) fun onAGlassLowerThanTheFirstWordItsFirstLineHasToDo() {
        hers = waits(question("a").copy(command = "\n".repeat(60) + "swiftformatter --all\n" + (1..60).joinToString("\n") { "make part$it" })); atTheEnd = true
        draw(DpSize(240.dp, 860.dp))
        val words = phone.onNodeWithText("swiftformatter --all", substring = true, useUnmergedTree = true)
        val lines = phone.layoutOf(words)
        val first = lines.layoutInput.text.indexOf("swiftformatter")
        val line = lines.getLineForOffset(first)
        assertEquals("its twelfth sign stands in the next line, or this shows nothing", line + 1, lines.getLineForOffset(first + 11))
        val high = lines.getLineBottom(line) - lines.getLineTop(line)
        repeat(3) { val more = (glassHeight() - 1.5f * high) / phone.density.density; phone.runOnIdle { lower += more.dp }; pass() }
        assertTrue("less than two lines, or this shows nothing: ${glassHeight()} for $high", glassHeight() > 1.3f * high && glassHeight() < 1.8f * high)
        toAllow()
        allows()
        pass()
        assertEquals("nobody has seen what it allows", emptyList<Int>(), answered)
        toAllow()
        allows()
        pass()
        assertEquals("the way there has shown its first line", listOf(1), answered)
    }

    /** "Latest" lies over the lowest part of the glass, and the first words can come to stand under it. */
    @Test fun whatLatestLiesOverWasNotSeen() {
        hers = waits(hidden()); atTheEnd = true
        draw(upright)
        val words = phone.onNodeWithText("rm -r build", substring = true, useUnmergedTree = true)
        val lines = phone.layoutOf(words)
        val foot = lines.getLineBottom(lines.getLineForOffset(lines.layoutInput.text.indexOf("rm -r build")))
        fun end() = words.fetchSemanticsNode().positionInRoot.y + foot
        val glass = phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot
        var times = 0
        while (end() > glass.bottom && times < 100) { pushes(if (end() > glass.bottom + 300 * phone.density.density) 200 else 30); times += 1 }
        val latest = phone.onNodeWithText("Latest").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("the line is on the glass and reaches under the button, or this shows nothing: ${end()}, $latest, $glass", end() <= glass.bottom && end() > latest.top + 2)
        toAllow()
        allows()
        pass()
        assertEquals("nobody has seen what it allows", emptyList<Int>(), answered)
        assertTrue("the touch has led to the words, and they stand free: ${end()}", end() > glass.top && end() <= latest.top)
        toAllow()
        allows()
        pass()
        assertEquals("now they have been read", listOf(1), answered)
    }

    /** Between the keyboard and a long draft little is left: "Latest" would lie over the very place where the way to the first words ends. */
    @Test fun onALowGlassTheWayToTheFirstWordsIsNoCircle() {
        hers = waits(hidden()); atTheEnd = true
        draw(upright)
        repeat(3) { val more = glassHeight() / phone.density.density - 100; phone.runOnIdle { lower += more.dp }; pass() }
        assertEquals("a glass of 100 dp, or this shows nothing", 100f, glassHeight() / phone.density.density, 2f)
        toAllow()
        allows()
        pass()
        assertEquals("nobody has seen what it allows", emptyList<Int>(), answered)
        toAllow()
        allows()
        pass()
        assertEquals("now they have been read", listOf(1), answered)
    }

    /** What moves cannot be read: the moment begins when the first words have come to rest. */
    @Test fun theMomentBeginsWhenTheFirstWordsStandStill() {
        hers = waits(hidden()); atTheEnd = true
        draw(upright)
        toAllow()
        phone.mainClock.autoAdvance = false
        val from = beginning()
        val words = phone.onNodeWithText("rm -r build", substring = true, useUnmergedTree = true)
        val lines = phone.layoutOf(words)
        val foot = lines.getLineBottom(lines.getLineForOffset(lines.layoutInput.text.indexOf("rm -r build")))
        // Between the way to the title and the one to the words the page stands too, and they are still under the glass.
        fun areThere() = words.fetchSemanticsNode().positionInRoot.y + foot <= phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot.bottom + 1
        allows()
        var last = from
        var still = 0
        var frames = 0
        while (still < 3 && frames < 200) { phone.mainClock.advanceTimeByFrame(); frames += 1; beginning().let { still = if (it == last && it != from && areThere()) still + 1 else 0; last = it } }
        assertTrue("it has moved and stands, or this shows nothing: $frames frames, from $from to $last", still == 3 && last != from)
        phone.mainClock.advanceTimeBy(500)
        // They have not stood for a moment.
        phone.onNodeWithTag("allow").assertIsNotEnabled()
        phone.mainClock.advanceTimeBy(600)
        phone.onNodeWithTag("allow").assertIsEnabled()
        allows()
        phone.mainClock.advanceTimeByFrame()
        phone.waitForIdle()
        assertEquals("now they have", listOf(1), answered)
    }

    private fun beginning() = phone.onNodeWithTag("command").fetchSemanticsNode().positionInRoot.y

    private fun readsToTheButtons() {
        hers = waits(question("a")); atTheEnd = true
        draw(onItsSide)
        repeat(4) { pushes(120) }
        phone.onNodeWithTag("allow").assertIsDisplayed()
    }

    /** A movement by a finger goes before every other one: the talk cannot go to the head meanwhile, and nothing is allowed. */
    @Test fun theNextOneComesWhileAFingerMovesTheTalk() {
        readsToTheButtons()
        phone.onNodeWithTag("talk").performTouchInput { down(center); moveBy(Offset(0f, 30.dp.toPx())); moveBy(Offset(0f, -30.dp.toPx())) }
        asks(question("b", "make other"))
        assertTrue("its command is not on the glass, or this shows nothing", beginning() < 0)
        phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick)
        pass()
        assertEquals("nobody has seen what it allows", emptyList<Int>(), answered)
        phone.onNodeWithTag("talk").performTouchInput { up() }
        pass()
        standsAtItsHead("the finger has let go")
        repeat(4) { pushes(120) }
        phone.onNodeWithTag("allow").performClick()
        pass()
        assertEquals("it was read from its beginning", listOf(1), answered)
    }

    /** Whoever touches a talk that moves stops it. */
    @Test fun aTouchStopsTheWayToTheHead() {
        readsToTheButtons()
        phone.mainClock.autoAdvance = false
        phone.runOnUiThread { hers = waits(question("b", "make other")) }
        val from = beginning()
        var frames = 0
        while (beginning() < from + 5 && frames < 60) { phone.mainClock.advanceTimeByFrame(); frames += 1 }
        assertTrue("it is on its way, or this shows nothing: from $from to ${beginning()}", beginning() > from && beginning() < phone.onNodeWithTag("talk").fetchSemanticsNode().boundsInRoot.top - 1)
        phone.onNodeWithTag("talk").performTouchInput { down(center) }
        phone.mainClock.advanceTimeByFrame()
        phone.onNodeWithTag("talk").performTouchInput { up() }
        phone.mainClock.autoAdvance = true
        pass()
        standsAtItsHead("a touch on the way")
        assertEquals(emptyList<Int>(), answered)
    }

    @Test fun withoutATalkAFingerGoesFirstToo() {
        hasTalk = false
        hers = waits(question("a"))
        draw(onItsSide)
        toTheButtonsWithoutATalk()
        phone.onNodeWithTag("allow").performTouchInput { down(center); moveBy(Offset(0f, 30.dp.toPx())); moveBy(Offset(0f, -30.dp.toPx())) }
        asks(question("b", "make other"))
        phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick)
        pass()
        assertEquals("nobody has seen what it allows", emptyList<Int>(), answered)
        phone.onNodeWithTag("allow").performTouchInput { cancel() }
        pass()
        beginsOnTheGlass("the finger has let go")
    }
}
