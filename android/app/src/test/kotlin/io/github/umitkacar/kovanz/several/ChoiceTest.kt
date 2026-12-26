package io.github.umitkacar.kovanz.several

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkItem.Who
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.talk.TalkRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Who gets a message to several, and with which words before the eyes. */
@RunWith(RobolectricTestRunner::class)
class ChoiceTest {
    private fun agent(number: Int) = AgentId("1.2.$number", "70.$number")
    private fun reach(number: Int) = Reach(agent(number), true, null, false, null, emptyList(), keeps = true)
    private fun pane(number: Int, state: State = State.IDLE, reach: Reach? = reach(number), detail: String? = null) = Pane("%$number", "agent-$number", "claude", state, detail, false, reach)
    private fun session(vararg panes: Pane, isUnavailable: Boolean = false) = Session("s", "garden", panes.toList(), isUnavailable)
    private fun choice(vararg panes: Pane, doubts: Set<AgentId> = emptySet()) = Choice(listOf(session(*panes) to panes.toList())) { it in doubts }
    private fun said(vararg texts: String, atMs: Long = 1_000, isCut: Boolean = false, hasMore: Boolean = false) =
        TalkRead.Page(TalkPage("r", "c", texts.mapIndexed { i, text -> TalkItem("i$i-$atMs", atMs + i, Who.AGENT, text, isCut, null, null) }, hasMore, null))
    private fun Choice.one(number: Int) = people.single { it.pane.id == "%$number" }
    private fun Choice.names() = ticked.map { it.pane.name }

    @Test fun whatBecomesOfItForEach() {
        fun gets(pane: Pane, isInDoubt: Boolean = false) = Gets.of(pane, isInDoubt)
        assertEquals(Gets.AT_ONCE, gets(pane(1)))
        assertEquals(Gets.AT_ONCE, gets(pane(1, State.DONE)))
        assertEquals(Gets.WHEN_FREE, gets(pane(1, State.WORKING)))
        assertEquals("a draft at the computer holds it up", Gets.WHEN_FREE, gets(pane(1, State.UNKNOWN, detail = "composer_has_text")))
        assertEquals("her turn is over, though badly", Gets.AT_ONCE, gets(pane(1, State.UNKNOWN, detail = "last_turn_failed")))
        assertEquals(Gets.ASKS, gets(pane(1, State.BLOCKED)))
        assertEquals("the question comes before the state", Gets.ASKS, gets(pane(1, reach = reach(1).copy(asks = true))))
        assertEquals(Gets.IN_DOUBT, gets(pane(1), isInDoubt = true))
        assertEquals("an older computer", Gets.NOT_FROM_HERE, gets(pane(1, reach = reach(1).copy(keeps = false))))
        assertEquals("no talk", Gets.NOT_FROM_HERE, gets(pane(1, reach = reach(1).copy(hasTalk = false))))
        assertEquals(Gets.NOT_FROM_HERE, gets(pane(1, reach = reach(1).copy(refusal = Refusal.Why.UNKNOWN))))
        assertEquals(Gets.NOT_FROM_HERE, gets(pane(1, reach = null)))
        assertEquals("a shell", Gets.NOT_FROM_HERE, gets(Pane("%1", "sh", null, State.IDLE, null, false, reach(1))))
    }

    @Test fun aQuestionInPlainWordsIsNotTicked() {
        for (text in listOf("Shall I delete the old branch?", "Which one do you want?\n\n- the first\n- the second", "要删除吗？", "هل أحذفه؟")) {
            val choice = choice(pane(1))
            choice.read(agent(1), said("Ready.", text))
            assertEquals(text, emptyList<String>(), choice.names())
            assertTrue("with the question before their eyes a person can", choice.tick(choice.one(1), true))
            assertEquals(listOf("agent-1"), choice.names())
        }
        val choice = choice(pane(1))
        choice.read(agent(1), said("Shall I?", "It is done."))
        assertEquals("only her last message counts", listOf("agent-1"), choice.names())
    }

    @Test fun wordsThatCouldNotBeReadCountAsAQuestion() {
        for (read in listOf(TalkRead.Lost, TalkRead.NoTalk, TalkRead.Changed, said(hasMore = true), said("It is do", isCut = true))) {
            val choice = choice(pane(1))
            choice.read(agent(1), read)
            assertTrue("$read", choice.one(1).words!!.isQuestion)
            assertFalse("$read, and nobody says that she asked", choice.one(1).words!!.asks)
            assertEquals("$read", emptyList<String>(), choice.names())
        }
        val silent = choice(pane(1))
        silent.read(agent(1), said())
        assertEquals("she has said nothing at all", listOf("agent-1"), silent.names())
    }

    @Test fun nobodyIsTickedBeforeHerWordsAreRead() {
        val choice = choice(pane(1), pane(2, State.BLOCKED))
        choice.tick(choice.one(1), true)
        assertEquals(emptyList<String>(), choice.names())
        choice.read(agent(1), said("Ready."))
        choice.read(agent(2), said("Ready."))
        choice.tick(choice.one(2), true)
        assertEquals("nothing is given into a question", listOf("agent-1"), choice.names())
    }

    @Test fun theTwentyFirstIsRefused() {
        val panes = (1..21).map { pane(it) }.toTypedArray()
        val choice = choice(*panes)
        for (number in 1..21) choice.read(agent(number), said("Ready."))
        assertEquals("the app never cuts the list by itself", emptyList<String>(), choice.names())
        for (number in 1..20) assertTrue(choice.tick(choice.one(number), true))
        assertFalse(choice.tick(choice.one(21), true))
        assertEquals(20, choice.ticked.size)
        assertTrue("one who has it can be ticked again", choice.tick(choice.one(3), true))
        choice.tick(choice.one(3), false)
        assertTrue(choice.tick(choice.one(21), true))
        choice.untickAll()
        assertEquals(0, choice.ticked.size)
    }

    @Test fun twentyAreTicked() {
        val choice = choice(*(1..20).map { pane(it) }.toTypedArray(), pane(21, State.BLOCKED))
        for (number in 1..21) choice.read(agent(number), said("Ready."))
        assertEquals("one who cannot get it does not count", 20, choice.ticked.size)
    }

    @Test fun nobodyGoesAwayWithoutAWordWhileThePersonWrites() {
        val choice = choice(pane(1), pane(2), pane(3))
        for (number in 1..3) choice.read(agent(number), said("Ready."))
        choice.tick(choice.one(3), false)
        choice.write()
        choice.read(agent(2), said("Shall I go on?", atMs = 5_000))
        assertEquals(listOf("agent-1"), choice.names())
        assertEquals("she stays in her place", listOf("agent-1", "agent-2"), choice.names.map { it.pane.name })
        assertTrue(choice.one(2).hasLostIt)
        choice.update(listOf(session(pane(2), pane(3))))
        assertEquals(emptyList<String>(), choice.names())
        assertEquals(Gets.ENDED, choice.one(1).gets)
        assertEquals(listOf("agent-1", "agent-2"), choice.names.map { it.pane.name })
        choice.lookOnce()
        choice.chooseAgain()
        assertFalse("whoever chooses anew looks at it anew", choice.looksOnce)
        assertEquals(0, choice.names.size)
    }

    @Test fun aNewReadingMovesNobodyAndAddsNobody() {
        val choice = choice(pane(1), pane(2), pane(3))
        for (number in 1..3) choice.read(agent(number), said("Ready."))
        choice.update(listOf(session(pane(4), pane(3), pane(2, State.WORKING), pane(1, reach = reach(1).copy(agent = agent(9))))))
        assertEquals(listOf("%1", "%2", "%3"), choice.people.map { it.pane.id })
        assertEquals("another program is somebody else", listOf(Gets.ENDED, Gets.WHEN_FREE, Gets.AT_ONCE), choice.people.map { it.gets })
        assertEquals(listOf("agent-2", "agent-3"), choice.names())
        choice.update(listOf(session(isUnavailable = true)))
        assertEquals("a session that could not be read says nothing", listOf("agent-2", "agent-3"), choice.names())
    }

    /** What the person took away does not come back with her next words. */
    @Test fun aTickComesByItselfOnlyOnce() {
        val choice = choice(pane(1))
        choice.read(agent(1), said("Shall I?"))
        choice.read(agent(1), said("I went on.", atMs = 5_000))
        assertEquals(emptyList<String>(), choice.names())
        choice.tick(choice.one(1), true)
        choice.read(agent(1), said("And this?", atMs = 9_000))
        assertEquals("nobody has weighed this question", emptyList<String>(), choice.names())
    }

    /** She works in between, and asks the same once more. That is another question. */
    @Test fun theSameQuestionAskedAgainIsWeighedAgain() {
        val choice = choice(pane(1))
        choice.read(agent(1), said("Shall I go on?"))
        choice.tick(choice.one(1), true)
        choice.read(agent(1), said("Shall I go on?"))
        assertEquals("the one before their eyes", listOf("agent-1"), choice.names())
        choice.read(agent(1), said("Shall I go on?", atMs = 5_000))
        assertEquals(emptyList<String>(), choice.names())
    }

    /** The computer gives all texts of one answer the same time. */
    @Test fun ofTextsOfOneMomentTheLastCounts() {
        fun together(vararg texts: String) = TalkRead.Page(TalkPage("r", "c", texts.mapIndexed { i, text -> TalkItem("i$i", 5, Who.AGENT, text, false, null, null) }, false, null))
        assertEquals("Shall I?", LastWords.of(together("Ready.", "Shall I?")).text)
        assertEquals("Ready.", LastWords.of(together("Shall I?", "Ready.")).text)
    }

    @Test fun theWordsKnowFromWhichTalkTheyAre() {
        assertEquals("r", LastWords.of(said("Ready.")).talk)
        assertEquals("she has said nothing yet", "r", LastWords.of(said()).talk)
        assertEquals("her words are further up", "r", LastWords.of(said(hasMore = true)).talk)
        for (read in listOf(TalkRead.Lost, TalkRead.NoTalk, TalkRead.Changed)) assertNull("$read", LastWords.of(read).talk)
        val choice = choice(pane(1))
        choice.read(agent(1), said("Ready."))
        val anew = said("Ready.").page.copy(source = "s")
        choice.read(agent(1), TalkRead.Page(anew))
        assertEquals("the same words in another talk", "s", choice.one(1).words?.talk)
        assertEquals(listOf("agent-1"), choice.names())
    }

    /** The last page shows her words once more, and the yes is for those. */
    @Test fun whoBeginsAnewBehindTheLastPageGetsNothingInTheNewTalk() {
        val choice = choice(pane(1))
        choice.read(agent(1), said("Ready."))
        choice.write()
        choice.lookOnce()
        choice.read(agent(1), TalkRead.Page(said().page.copy(source = "s")))
        assertEquals(listOf("agent-1"), choice.names())
        assertEquals("nobody has weighed the new one", "r", choice.one(1).talk)
        choice.writeAgain()
        choice.lookOnce()
        assertEquals("now it stood there from the beginning", "s", choice.one(1).talk)
    }

    @Test fun wordsThatComeOnTheLastPageBringTheirTalk() {
        val choice = choice(pane(1))
        choice.read(agent(1), TalkRead.Lost)
        choice.tick(choice.one(1), true)
        choice.write()
        choice.lookOnce()
        assertNull(choice.one(1).talk)
        choice.read(agent(1), said("Ready."))
        assertEquals(listOf("agent-1") to "r", choice.names() to choice.one(1).talk)
    }

    @Test fun theEndOfABlockOfCodeIsNoSentence() {
        assertEquals("make check", sentence("Run this:\n\n```\nmake check\n```", isQuestion = false))
        assertEquals("only signs", "👍", sentence("👍", isQuestion = false))
    }

    @Test fun whoeverHasTakenAllTicksAwayGetsNoneBack() {
        val choice = choice(pane(1), pane(2))
        choice.read(agent(1), said("Ready."))
        choice.untickAll()
        choice.read(agent(2), said("Ready."))
        assertEquals("she was read behind it", emptyList<String>(), choice.names())
        assertTrue(choice.tick(choice.one(2), true))
        assertEquals("by hand", listOf("agent-2"), choice.names())
    }

    /** Twenty could get it at first. One more is free by now, and the last who is read finds no room. */
    @Test fun whoeverFindsNoRoomIsNotLeftOutWithoutAWord() {
        val panes = (1..20).map { pane(it) }
        val choice = choice(*panes.toTypedArray(), pane(21, State.BLOCKED))
        choice.update(listOf(session(*panes.toTypedArray(), pane(21))))
        for (number in 1..20) choice.read(agent(number), said("Ready."))
        assertFalse(choice.isOneLeftOut)
        choice.read(agent(21), said("Ready."))
        assertEquals(20 to true, choice.ticked.size to choice.isOneLeftOut)
    }

    /** The reason is that of the moment: she may be free again before the person looks. */
    @Test fun theReasonOfALostTickStays() {
        val choice = choice(pane(1), pane(2))
        for (number in 1..2) choice.read(agent(number), said("Ready."))
        choice.update(listOf(session(pane(1, State.BLOCKED), pane(2))))
        choice.update(listOf(session(pane(1), pane(2))))
        choice.read(agent(2), said("It is do", atMs = 5_000, isCut = true))
        assertEquals(Gets.AT_ONCE to Gets.ASKS, choice.one(1).run { gets to lost!!.gets })
        assertEquals(Gets.AT_ONCE to "It is do", choice.one(2).lost!!.run { gets to words!!.text })
        choice.tick(choice.one(1), true)
        assertNull("ticked by hand", choice.one(1).lost)
    }

    @Test fun herWordsAreOldWhenSheStandsOtherwise() {
        val choice = choice(pane(1))
        assertFalse(choice.one(1).isRead)
        choice.read(agent(1), said("Ready."))
        assertTrue(choice.one(1).isRead)
        val before = choice.one(1).stands
        choice.update(listOf(session(pane(1, State.WORKING))))
        assertFalse(choice.one(1).isRead)
        choice.read(agent(1), said("Ready."), before)
        assertFalse("asked for before she began", choice.one(1).isRead)
        choice.read(agent(1), TalkRead.Lost)
        assertTrue("an answer is one, or the computer would be asked without end", choice.one(1).isRead)
        choice.readsTheLostAnew()
        assertFalse(choice.one(1).isRead)
    }

    @Test fun whoeverStandsInTwoSessionsStandsHereOnce() {
        val choice = Choice(listOf(session(pane(1)) to listOf(pane(1)), Session("t", "attic", listOf(pane(1)), false) to listOf(pane(1)))) { false }
        choice.read(agent(1), said("Ready."))
        assertEquals(listOf("agent-1"), choice.names())
        assertEquals(1, choice.people.size)
    }

    /** Nothing is left out of a question, and of anything else the end is enough. */
    @Test fun whatStandsUnderHerName() {
        assertEquals("Which one?\nOr both?", sentence("I looked.\nWhich one?\n\n- a\n- b\nOr both?\nTell me.", isQuestion = true))
        assertEquals("It is green.", sentence("I ran the tests.\n\nIt is green.\n", isQuestion = false))
        assertEquals("cut, and without a mark", "It is do", sentence("It is do", isQuestion = true))
        assertEquals("", sentence("", isQuestion = false))
    }

    @Test fun someTextsDoNotGoToSeveral() {
        for (text in listOf("/clear and then go on", " !rm -r build and more", "#a note for all of you", "&now go on with it", "\u200B/clear and then go on")) assertEquals(text, NotForSeveral.COMMAND, NotForSeveral.of(text))
        for (text in listOf("yes", "1", "go on", "yes, do it", "evet - devam et 🐝", "tamam")) assertEquals(text, NotForSeveral.SHORT, NotForSeveral.of(text))
        assertEquals(NotForSeveral.EMPTY, NotForSeveral.of(" \n\u200B"))
        assertNull(NotForSeveral.of("Commit what you have now."))
        assertNull(NotForSeveral.of("Elinizdeki işi bitirip özet yazın."))
    }
}
