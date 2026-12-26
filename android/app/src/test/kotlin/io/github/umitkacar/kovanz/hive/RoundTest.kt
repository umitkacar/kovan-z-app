package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who comes next, and when nobody does. */
class RoundTest {
    private fun pane(id: String, state: State = State.BLOCKED, process: String? = "1.1", at: Long? = 100) =
        Pane(id, "agent$id", "claude", state, null, state == State.DONE, Reach(process?.let { AgentId("p$id", it) }, true, null, state == State.BLOCKED, null, emptyList(), pin = "p$id", doneMs = at))
    private fun failed(id: String) = pane(id, State.UNKNOWN).copy(detail = "last_turn_failed")
    private fun item(id: String, ageMs: Long?, state: String = "blocked") = Inbox.Item("pane", state, "work", id, null, null, ageMs, false, null, null)
    private fun reading(vararg panes: Pane, items: List<Inbox.Item> = emptyList(), hole: Boolean = false, seen: SeenEnds = SeenEnds()) =
        HiveReading(seen = seen).read(listOf(Session("$0", "work", panes.toList())) + if (hole) listOf(Session("$1", "play", emptyList(), isUnavailable = true)) else emptyList(), 1, inbox = Inbox(items, emptyList(), true))
    private fun names(reading: HiveReading) = Round.waiting(reading).map { it.agent.pin.drop(1) }
    private fun Round.names(reading: HiveReading) = coming(reading).map { (_, pane) -> pane.id }
    private fun Round.at() = here?.agent?.pin?.drop(1)
    /** The person taps at the one whose name stands there. */
    private fun Round.taps(reading: HiveReading, isInDoubt: Boolean) = goOn(reading, coming(reading).firstOrNull()?.second?.reach?.agent ?: AgentId("p%9", "1.1"), Round.Mine(isInDoubt))
    private val three = reading(pane("%1"), pane("%2"), pane("%3"))
    private fun round(reading: HiveReading = three) = Round().also { it.begin(reading) }

    @Test fun whoeverAsksComesFirstAndTheLongestWaitBeforeTheOthers() {
        val all = reading(pane("%1", State.DONE), failed("%2"), pane("%3"), pane("%4"), pane("%5"), pane("%6", State.WORKING), items = listOf(item("%3", 10), item("%4", 5_000), item("%5", null)))
        assertEquals(listOf("%4", "%3", "%5", "%2", "%1"), names(all))
    }

    /** A handoff has no page, one of whom nobody is certain none that is hers, and an end that was seen is no news. */
    @Test fun whoeverCannotBeOpenedIsNotCounted() {
        val seen = SeenEnds().with(listOf(pane("%4", State.DONE)), emptyList())
        val all = reading(pane("%1"), pane("%2", process = null), pane("%4", State.DONE), pane("%5", State.DONE), pane("%6").copy(agent = null), items = listOf(Inbox.Item("handoff", "pending", "work", "h1", null, null, 1, false, "a", "b")), seen = seen)
        assertEquals(listOf("%1", "%5"), names(all))
    }

    @Test fun oneAfterTheOtherUntilThatWasAll() {
        val round = round()
        assertEquals("%1" to listOf("%2", "%3"), round.at() to round.names(three))
        val now = reading(pane("%1", State.WORKING), pane("%2"), pane("%3"))
        round.hears(now)
        assertEquals("nobody goes on alone", "%1", round.at())
        assertFalse(round.isAsked)
        assertEquals("%2", round.taps(now, false)?.second?.id)
        assertEquals("%2" to listOf("%3"), round.at() to round.names(now))
        val last = reading(pane("%1", State.WORKING), pane("%2", State.WORKING), pane("%3"))
        round.hears(last)
        round.taps(last, false)
        assertFalse("%3", round.names(last).isNotEmpty() || !round.isAsked)
        val done = reading(pane("%1", State.WORKING), pane("%2", State.WORKING), pane("%3", State.WORKING))
        round.hears(done)
        assertTrue(!round.isAsked && round.isWhole(done))
        assertNull("nobody is left, and nothing changes", round.taps(done, false))
        assertEquals("%3", round.at())
    }

    @Test fun whoeverIsPutOffComesOnceMoreBehindTheOthers() {
        val round = round()
        round.taps(three, false)
        assertEquals("%2" to listOf("%3", "%1"), round.at() to round.names(three))
        round.hears(three)
        assertEquals("the next reading changes nothing", "%2" to listOf("%3", "%1"), round.at() to round.names(three))
    }

    /** The computer has taken the answer, and no reading has heard of it yet. */
    @Test fun whoeverWasJustAnsweredIsNotTheNextOne() {
        val round = round()
        round.goOn(three, AgentId("p%2", "1.1"), Round.Mine(isAnswered = true))
        assertEquals("%2" to listOf("%3"), round.at() to round.names(three))
        round.hears(reading(pane("%1", State.WORKING), pane("%2"), pane("%3")))
        round.hears(three)
        assertEquals("her next question brings her back", listOf("%3", "%1"), round.names(three))
        val quick = round()
        quick.goOn(three, AgentId("p%2", "1.1"), Round.Mine(isAnswered = true))
        quick.hears(three)
        assertEquals("also when no reading has seen her at work", listOf("%3", "%1"), quick.names(three))
    }

    /** Between the drawing and the tap the first one may have been answered at the computer. */
    @Test fun aTapLeadsOnlyToTheNameThatStoodThere() {
        val round = round()
        assertNull(round.goOn(three, AgentId("p%3", "1.1")))
        assertEquals("%1" to listOf("%2", "%3"), round.at() to round.names(three))
    }

    /** The name in the row changes only when that one is gone. */
    @Test fun whoeverComesLaterStandsBehind() {
        val round = round()
        val now = reading(pane("%4"), pane("%1"), pane("%2"), pane("%3"), items = listOf(item("%4", 900_000)))
        round.hears(now)
        assertEquals(listOf("%2", "%3", "%4"), round.names(now))
        val gone = reading(pane("%4"), pane("%1"), pane("%2", State.WORKING), pane("%3"))
        round.hears(gone)
        assertEquals("answered at the computer", listOf("%3", "%4"), round.names(gone))
        round.hears(three)
        assertEquals("she asks anew, and has lost her place", listOf("%3", "%2"), round.names(three))
    }

    /** One look at an error or an end is enough, however long it stands there. The next one of hers is another. */
    @Test fun whatWasLookedAtDoesNotComeAgain() {
        val all = reading(failed("%1"), pane("%2", State.DONE, at = null), pane("%3", State.DONE))
        val round = round(all)
        assertFalse(round.isAsked)
        round.taps(all, false)
        round.hears(all)
        round.taps(all, false)
        round.hears(all)
        assertEquals("%3" to emptyList<String>(), round.at() to round.names(all))
        assertTrue(round.isWhole(all))
        round.hears(reading(pane("%1", State.WORKING), pane("%2", State.WORKING), pane("%3", State.DONE)))
        val anew = reading(failed("%1"), pane("%2"), pane("%3", State.DONE))
        round.hears(anew)
        assertEquals("both need the person once more", listOf("%2", "%1"), round.names(anew))
    }

    /** She rests, and nobody knows whether my answer or my message arrived. */
    @Test fun aDoubtComesOnceMore() {
        val round = round()
        val now = reading(pane("%1", State.IDLE), pane("%2"), pane("%3"))
        round.hears(now)
        round.taps(now, true)
        round.hears(now)
        assertEquals("%2" to listOf("%3", "%1"), round.at() to round.names(now))
        val ended = reading(pane("%2"), pane("%3"))
        round.hears(ended)
        assertEquals("nobody can look at it any more", listOf("%3"), round.names(ended))
    }

    @Test fun anotherProgramInHerPaneIsSomebodyElse() {
        val round = round()
        val other = reading(pane("%1"), pane("%2", process = "9.9"), pane("%3"))
        round.hears(other)
        assertEquals(listOf("1.1", "9.9"), round.coming(other).map { (_, pane) -> pane.reach?.agent?.process })
        assertEquals("the new one came last", listOf("%3", "%2"), round.names(other))
        val hers = reading(pane("%1", State.WORKING, process = "9.9"), pane("%2"), pane("%3"))
        round.hears(hers)
        assertFalse("she has ended, and asks nothing any more", round.isAsked)
    }

    /** Neither an old reading nor a hole in one says that somebody was answered. */
    @Test fun whatCannotBeReadSaysNothing() {
        val round = round()
        val none = reading(pane("%1", State.WORKING), pane("%2", State.WORKING), pane("%3", State.WORKING))
        round.hears(none.lost())
        assertEquals(true to listOf("%2", "%3"), round.isAsked to round.names(three))
        assertFalse("nor that nobody waits", round.isWhole(none.lost()))
        val hole = reading(pane("%2", State.WORKING), hole = true)
        round.hears(hole)
        assertTrue("her session may be the one", round.isAsked)
        assertEquals("she can not be opened now", emptyList<String>(), round.names(hole))
        assertNull(round.taps(hole, false))
        assertFalse(round.isWhole(hole))
        round.hears(three)
        assertEquals(listOf("%3", "%2"), round.names(three))
        val doubt = reading(pane("%1"), pane("%2"), pane("%3", process = null))
        round.hears(doubt)
        round.hears(three)
        assertEquals("nor does a program that nobody is certain of", listOf("%3", "%2"), round.names(three))
    }

    @Test fun aWaitingOneWhoCannotBeOpenedIsNoEndOfTheRound() {
        val now = reading(pane("%1", State.WORKING), pane("%2", process = null))
        val round = round()
        round.hears(reading(pane("%1", State.WORKING), pane("%2", State.WORKING), pane("%3", State.WORKING)))
        round.hears(now)
        assertEquals(emptyList<String>() to false, round.names(now) to round.isWhole(now))
        assertTrue(Round().isWhole(reading(pane("%1", State.WORKING))))
        assertFalse("nor a session that cannot be read", Round().isWhole(reading(pane("%1", State.WORKING), hole = true)))
        assertFalse("nor one of whom nobody knows who she is", Round().isWhole(reading(pane("%1", State.WORKING), pane("%2", State.WORKING, process = null))))
    }

    /** The row is drawn with a reading before the round has heard it, and behind an answer it still stands on the one from before. */
    @Test fun whatIsNotHeardYetIsNoEnd() {
        val two = reading(pane("%1"), pane("%2", State.DONE))
        val round = round(two)
        round.goOn(two, AgentId("p%2", "1.1"), Round.Mine(isAnswered = true))
        assertEquals(false to emptyList<String>(), round.isAsked to round.names(two))
        assertFalse("nobody knows yet that the answer has helped", round.isWhole(two))
        val now = reading(pane("%1", State.WORKING), pane("%2", State.DONE))
        round.hears(now)
        assertTrue(round.isWhole(now))
        assertFalse("somebody new", round.isWhole(reading(pane("%1", State.WORKING), pane("%2", State.DONE), pane("%4"))))
        assertFalse("nor somebody who is done, and is no call", round.isWhole(reading(pane("%1", State.WORKING), pane("%2", State.DONE), pane("%4", State.DONE))))
    }

    /** They stand in the Inbox, and have no page in the round. */
    @Test fun aHandoffThatWaitsIsNoEndEither() {
        val rests = pane("%1", State.WORKING)
        fun handoff(kind: String) = Inbox.Item(kind, "pending", "work", "%1", null, null, 1, kind == "pane", "a", "b")
        assertTrue(Round().isWhole(reading(rests)))
        assertFalse(Round().isWhole(reading(rests, items = listOf(handoff("handoff")))))
        assertFalse("nor one who is to be looked through", Round().isWhole(reading(rests, items = listOf(handoff("pane")))))
        assertFalse("nor whoever is in no session", Round().isWhole(reading(rests, items = listOf(item("%7", 5)))))
        assertFalse("nor an Inbox that nobody could read", Round().isWhole(reading(rests).copy(inbox = null)))
    }

    /** She goes on, and stops at the next error before any reading has seen her at work. It looks like the first one. */
    @Test fun anErrorBehindMyMessageIsAnotherOne() {
        val all = reading(failed("%1"), pane("%2", State.DONE))
        val round = round(all)
        round.goOn(all, AgentId("p%2", "1.1"), Round.Mine(hasWritten = true))
        round.hears(all)
        assertEquals(listOf("%1"), round.names(all))
    }

    /** Words that went to her in her terminal are a message too. They belong to her alone, and to this visit. */
    @Test fun norIsAnErrorBehindWordsInHerTerminalTheSame() {
        val all = reading(failed("%1"), failed("%2"), failed("%3"))
        val round = round(all)
        round.entered(AgentId("p%1", "1.1"))
        round.taps(all, false)
        round.hears(all)
        assertEquals(listOf("%3", "%1"), round.names(all))
        round.entered(AgentId("p%1", "1.1"))
        round.taps(all, false)
        round.hears(all)
        assertEquals("the second was only looked at", listOf("%1"), round.names(all))
    }

    @Test fun withoutARoundNothingIsHeard() {
        val round = round()
        round.end()
        round.hears(three)
        assertEquals(null to emptyList<String>(), round.at() to round.names(three))
    }
}
