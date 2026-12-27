package io.github.umitkacar.kovanz.hive

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.PageCheck
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.hive.WhatTheySaid.End
import io.github.umitkacar.kovanz.isReadAloud
import io.github.umitkacar.kovanz.ledTo
import io.github.umitkacar.kovanz.takesTheFrame
import io.github.umitkacar.kovanz.talk.TalkRead
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page "What they said": what stands on it, and when words count as read. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h700dp")
class WhatTheySaidPageTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var now = 1_000L
    private val room = WhatTheySaid { now }
    private val led = mutableListOf<Pair<String, End?>>()
    private val gone = mutableListOf<String>()
    private var again = 0
    private var closed = 0
    private var isUnder by mutableStateOf(false)
    private val place = SaidPlace(room, { "$it-pc" }, {}, {}, {}, { again += 1 }, { on, end -> led += on to end }, { gone += it }, LazyListState())

    private fun agent(n: Int) = AgentId("p$n", "$n.1")
    private fun end(n: Int) = End(agent(n), n * 100L)
    private fun her(n: Int, state: Pane.State = Pane.State.DONE, name: String = "ada$n", at: Long = n * 100L) =
        Pane("%$n", name, "claude", state, null, state == Pane.State.DONE, Reach(agent(n), true, null, state == Pane.State.BLOCKED, null, emptyList(), doneMs = at))
    private fun hears(on: String, vararg panes: Pane, hole: Boolean = false) = phone.runOnUiThread {
        room.hears(on, listOf(Session("$0", "work", panes.toList())) + if (hole) listOf(Session("$1", "play", emptyList(), isUnavailable = true)) else emptyList(), SeenEnds(), now)
    }
    private fun says(on: String, n: Int, words: String, isCut: Boolean = false, end: End = end(n)) = phone.runOnUiThread {
        room.reads(on, end, TalkRead.Page(TalkPage("s", "c", listOf(TalkItem("i", 1, TalkItem.Who.AGENT, words, isCut, null, null)), false, null)))
    }
    private fun show(vararg on: String) {
        phone.runOnUiThread { room.begin(on.toList()) }
        phone.setContent { HiveTheme { CompositionLocalProvider(LocalIsUnder provides isUnder) { WhatTheySaidPage(place) { closed += 1 } } } }
        phone.waitForIdle()
    }
    private fun passes(ms: Long = WhatTheySaid.MOMENT_MS + 200) { now += ms; phone.mainClock.advanceTimeBy(ms); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); phone.waitForIdle() }
    private fun read(): Map<AgentId, Long> { var read = emptyMap<AgentId, Long>(); phone.runOnUiThread { read = room.takesRead().flatMap { it.ends.entries }.associate { it.key to it.value } }; return read }
    private fun has(words: String) = phone.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun goesTo(words: String) = phone.onNode(hasScrollAction()).performScrollToNode(hasText(words, substring = true))
    private val long = (1..40).joinToString("\n\n") { "Paragraph $it of a long answer." }

    /** One of the four conditions: words of two computers stand on one glass. */
    @Test fun eachBlockNamesItsComputer() {
        show("house", "garden")
        for (on in listOf("house", "garden")) hears(on, her(1, name = "ada"))
        says("house", 1, "The windows are clean.")
        says("garden", 1, "The roses are watered.")
        phone.waitForIdle()
        fun top(words: String) = phone.onAllNodesWithText(words).onFirst().fetchSemanticsNode().boundsInRoot.top
        val order = listOf("house-pc", "The windows are clean.", "garden-pc", "The roses are watered.")
        assertEquals(order, order.sortedBy(::top))
        assertEquals("a heading for each", 2, phone.onAllNodesWithTag("said-on").fetchSemanticsNodes().count { SemanticsProperties.Heading in it.config })
    }

    /** Another one: nobody says yes here, and nobody writes. */
    @Test fun nothingOnItAllowsAnything() {
        show("house")
        val asks = Question("h", "Bash", "Delete the build folder", "rm -r build", isCut = false, isAltered = false, isAnswerable = true, listOf(Question.Choice(1, "Yes", Question.Role.ALLOW), Question.Choice(3, "No", Question.Role.DENY)))
        val eve = her(2, Pane.State.BLOCKED, "eve").run { copy(reach = reach!!.copy(question = asks)) }
        hears("house", her(1), eve, her(3, Pane.State.BLOCKED, "zoe"))
        says("house", 1, "Done.")
        phone.waitForIdle()
        for (word in listOf("Allow", "Deny", "Yes", "Delete the build", "rm -r", "eve", "zoe")) assertFalse(word, has(word))
        assertEquals(0, phone.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
        phone.onNodeWithText("2 agents need you · house-pc").performClick()
        assertEquals("a number, and the way to them", listOf<Pair<String, End?>>("house" to null), led)
    }

    @Test fun whatStoodOnTheGlassIsReadAndWhatLiesBelowIsNot() {
        show("house")
        hears("house", *(1..6).map { her(it) }.toTypedArray())
        for (n in 1..6) says("house", n, (1..8).joinToString("\n\n") { "Line $it of $n." })
        passes(300)
        assertEquals("a glance is no reading", emptyMap<AgentId, Long>(), read())
        passes()
        assertEquals("the latest stands first", mapOf(agent(6) to 600L), read())
        goesTo("Line 1 of 4.")
        passes()
        assertEquals(500L, read()[agent(5)])
        assertFalse("the last one never stood there", agent(1) in read())
    }

    @Test fun longWordsAreFoldedAndNotReadBefore() {
        show("house")
        hears("house", her(1))
        says("house", 1, "$long\n\nShall I go on?")
        passes()
        assertFalse(has("Paragraph 40"))
        assertTrue("what is folded may hold her question", has("Her last message may have a question in it"))
        assertEquals(emptyMap<AgentId, Long>(), read())
        phone.onNodeWithText("The whole answer").performClick()
        passes()
        assertEquals("unfolded, and its end is not on the glass", emptyMap<AgentId, Long>(), read())
        phone.onNode(hasScrollAction()).performScrollToIndex(5)
        passes()
        assertEquals(mapOf(agent(1) to 100L), read())
    }

    @Test fun onlyWordsThatAreThereAreRead() {
        show("house")
        hears("house", her(1), her(2), her(3))
        says("house", 2, "half of it", isCut = true)
        phone.runOnUiThread { room.reads("house", end(3), TalkRead.Lost) }
        passes()
        assertTrue(has("Her last words are being read"))
        assertTrue(has("The rest is too long for the phone."))
        assertTrue(has("Her last words could not be read"))
        assertEquals(emptyMap<AgentId, Long>(), read())
        phone.onNodeWithText("Try again").performClick()
        assertEquals("she is asked for once more", listOf(end(3), end(1)), room.wanted("house"))
    }

    /** The moment belongs to one end: the new words begin another one. */
    @Test fun newWordsUnderTheEyeBeginTheirOwnMoment() {
        show("house")
        hears("house", her(1))
        says("house", 1, "the first")
        passes(300)
        hears("house", her(1, at = 900))
        says("house", 1, "the second", end = End(agent(1), 900))
        passes(400)
        assertTrue(has("She has finished again."))
        assertEquals(emptyMap<AgentId, Long>(), read())
        passes()
        assertEquals(mapOf(agent(1) to 900L), read())
    }

    @Test fun underAnotherPageNothingIsRead() {
        isUnder = true
        show("house")
        hears("house", her(1))
        says("house", 1, "words")
        passes()
        assertEquals(emptyMap<AgentId, Long>(), read())
        phone.runOnIdle { isUnder = false }
        // The page hears of it before the clock goes on.
        phone.waitForIdle()
        passes()
        assertEquals(mapOf(agent(1) to 100L), read())
    }

    /** A reader scrolls by itself, and what stands on the glass was not heard. */
    @Test fun byEarOnlyTheEndUnderTheFrameIsRead() {
        phone.runOnUiThread { phone.activity.isReadAloud() }
        show("house")
        hears("house", her(1), her(2))
        for (n in 1..2) says("house", n, "Begin of $n.\n\nEnd of $n.")
        passes()
        assertEquals(emptyMap<AgentId, Long>(), read())
        fun frameOn(words: String) = phone.onNodeWithText(words).fetchSemanticsNode().let { node -> phone.runOnUiThread { node.takesTheFrame() } }
        frameOn("Begin of 1.")
        passes()
        assertEquals("she has more to say", emptyMap<AgentId, Long>(), read())
        frameOn("End of 1.")
        passes()
        assertEquals(mapOf(agent(1) to 100L), read())
    }

    /** The button under the frame of a screen reader goes away with the press, and the frame would fall somewhere on the page. */
    @Test fun whoPressesByEarGoesOnAtHerWords() {
        phone.runOnUiThread { phone.activity.isReadAloud() }
        show("house")
        hears("house", her(1))
        says("house", 1, long)
        passes()
        fun presses(words: String) {
            phone.onNodeWithText(words).performScrollTo().fetchSemanticsNode().let { node -> phone.runOnUiThread { node.takesTheFrame() } }
            passes(400)
            phone.onNodeWithText(words).performClick()
            passes(400)
        }
        presses("The whole answer")
        assertEquals("whole, from the beginning", long.replace("\n\n", "|"), phone.ledTo().single())
        phone.runOnUiThread { room.reads("house", end(1), TalkRead.Lost) }
        passes(2_000)
        presses("Try again")
        assertEquals(listOf("Her last words are being read…"), phone.ledTo())
    }

    @Test fun allSeenTakesThoseOfThatMomentAndStaysWhereItIs() {
        show("house")
        phone.onNodeWithText("All seen").assertIsNotEnabled()
        hears("house", her(1), her(2))
        says("house", 1, long)
        passes()
        says("house", 2, "just now $long")
        phone.onNodeWithText("All seen").assertIsEnabled().performClick()
        assertEquals("whoever came with the press is news", mapOf(agent(1) to 100L), read())
        passes()
        phone.onNodeWithText("All seen").performClick()
        assertEquals(mapOf(agent(2) to 200L), read())
        phone.waitForIdle()
        phone.onNodeWithText("All seen").assertIsNotEnabled()
        assertEquals("no row goes away under the eye", 2, room.all.single().ones.size)
    }

    @Test fun aSilentOneIsNamedAndThatWasNotAll() {
        show("house", "garden")
        assertEquals(2, phone.onAllNodesWithText("Looking for anything new…").fetchSemanticsNodes().size)
        hears("house")
        phone.runOnUiThread { room.isSilent("garden", now) }
        phone.waitForIdle()
        assertTrue(has("Nothing new.") && has("garden-pc does not answer."))
        assertTrue("it is said too", SemanticsProperties.LiveRegion in phone.onNodeWithText("garden-pc does not answer.").fetchSemanticsNode().config)
        assertFalse(has("That was all"))
        phone.onNodeWithText("Try again").performClick()
        phone.waitForIdle()
        assertEquals(1, again)
        phone.runOnUiThread { room.isUnclear("garden", now) }
        phone.onNodeWithText("To its hive").performClick()
        assertEquals(listOf("garden"), gone)
        hears("garden", hole = true)
        phone.waitForIdle()
        assertTrue(has("There may be more on garden-pc."))
        assertFalse(has("That was all"))
        hears("garden")
        phone.waitForIdle()
        assertTrue(has("That was all that is new."))
    }

    @Test fun herNameLeadsToHerAndSaysWhenSheIsGone() {
        show("house")
        hears("house", her(1), her(2))
        for (n in 1..2) says("house", n, "words $n")
        phone.waitForIdle()
        phone.onNodeWithText("ada1", useUnmergedTree = true).performClick()
        assertEquals(listOf<Pair<String, End?>>("house" to end(1)), led)
        phone.runOnUiThread { room.goes(WhatTheySaid.Way("house", end(1))) }
        phone.waitForIdle()
        assertEquals(1, phone.onAllNodesWithTag("on-the-way", useUnmergedTree = true).fetchSemanticsNodes().size)
        phone.runOnUiThread { room.isGone("house", end(1)); room.hasGone(WhatTheySaid.Way("house", end(1))) }
        phone.waitForIdle()
        assertEquals(0, phone.onAllNodesWithTag("on-the-way", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(has("She has ended.") && has("words 1"))
        hears("house", her(1, Pane.State.BLOCKED), her(2))
        phone.waitForIdle()
        assertTrue("she is there, and asks", has("She needs you now.") && !has("She has ended."))
    }

    /** Her terminal went with her program. */
    @Test fun whoeverHasEndedHasNoTerminalToLookAt() {
        show("house")
        hears("house", her(1).run { copy(reach = reach!!.copy(hasTalk = false)) })
        phone.waitForIdle()
        assertTrue(has("What she said cannot be read here. In her terminal"))
        phone.runOnUiThread { room.isGone("house", end(1)) }
        phone.waitForIdle()
        assertTrue(has("She has ended."))
        assertFalse("nobody is sent to a terminal that is gone", has("In her terminal"))
    }

    /** What Android keeps for a page leaves the memory of the app. */
    @Test fun noNameAndNoWordIsKeptForThePage() {
        val kept = SaveableStateRegistry(null) { true }
        phone.runOnUiThread { room.begin(listOf("house")) }
        phone.setContent { HiveTheme { CompositionLocalProvider(LocalSaveableStateRegistry provides kept) { WhatTheySaidPage(place) {} } } }
        hears("house", *(1..6).map { her(it, name = "marigold$it") }.toTypedArray())
        for (n in 1..6) says("house", n, "secret of $n\n\n$long")
        phone.waitForIdle()
        phone.onAllNodesWithText("The whole answer").onFirst().performClick()
        goesTo("marigold3")
        phone.waitForIdle()
        val all = phone.runOnIdle { kept.performSave() }.toString()
        for (word in listOf("marigold", "secret", "house")) assertFalse("$word in $all", word in all)
    }

    @Test fun shortWordsStandThereWholeAndLongOnesEndWithAWord() {
        assertNull(headOf("short"))
        assertNull("sixteen lines are not folded", headOf((1..16).joinToString("\n")))
        assertEquals((1..9).joinToString("\n") + "…", headOf((1..17).joinToString("\n")))
        val words = "seven77 ".repeat(200)
        val head = headOf(words)!!
        assertTrue(head, head.length <= 501 && head.endsWith("seven77…"))
        assertTrue("no sign is cut in two", headOf("🐝".repeat(600))!!.dropLast(1).all { it.isSurrogate() } && headOf("a" + "🐝".repeat(600))!!.dropLast(1).drop(1).length % 2 == 0)
    }

    private fun isWell(page: String) {
        show("house", "garden")
        hears("house", her(1, name = "the agent who waters all the roses"), her(2, Pane.State.BLOCKED))
        says("house", 1, "$long\n\nShall I go on?")
        phone.runOnUiThread { room.isSilent("garden", now) }
        phone.waitForIdle()
        PageCheck(phone).run { look(page); assertEquals(emptyList<PageCheck.Wrong>(), wrong) }
    }
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun itIsWholeInTheLargestLetters() = isWell("said")
    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun itIsWholeInTheLargestLettersInTurkish() = isWell("said-tr")
    @Test @Config(qualifiers = "en-rUS-w700dp-h340dp-land") fun itIsWholeOnALowGlass() = isWell("said-low")
}
