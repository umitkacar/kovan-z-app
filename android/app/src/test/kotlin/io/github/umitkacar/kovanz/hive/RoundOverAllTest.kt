package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.RoundOverAll.Companion.Needed
import io.github.umitkacar.kovanz.hive.RoundOverAll.End
import io.github.umitkacar.kovanz.hive.RoundOverAll.Held
import io.github.umitkacar.kovanz.hive.RoundOverAll.OnItsWay
import io.github.umitkacar.kovanz.hive.RoundOverAll.Place
import io.github.umitkacar.kovanz.hive.RoundOverAll.Word
import io.github.umitkacar.kovanz.link.There
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which computer comes next, what may be said of it, and when that was all. */
class RoundOverAllTest {
    private var now = 1_000_000L
    private val way = RoundOverAll { now }
    /** Each computer has a new one, as in the app. */
    private var round = Round()

    private fun pane(id: String, state: State = State.BLOCKED, process: String? = "1.1") =
        Pane(id, "agent$id", "claude", state, null, state == State.DONE, Reach(process?.let { AgentId("p$id", it) }, true, null, state == State.BLOCKED, null, emptyList(), pin = "p$id", doneMs = 100))
    private fun failed(id: String) = pane(id, State.UNKNOWN).copy(detail = "last_turn_failed")
    /** Asked for in this moment. */
    private fun reading(vararg panes: Pane, hole: Boolean = false, beganMs: Long = now, inbox: Inbox = Inbox(emptyList(), emptyList(), true)) =
        HiveReading().read(listOf(Session("$0", "work", panes.toList())) + if (hole) listOf(Session("$1", "play", emptyList(), isUnavailable = true)) else emptyList(), 1, beganMs, inbox)
    private fun inbox(vararg items: Inbox.Item) = Inbox(items.toList(), emptyList(), true)
    private fun calls(id: String) = Inbox.Item("pane", "blocked", "work", id, null, null, 1, false, null, null)
    private val handoff = Inbox.Item("handoff", "pending", "work", "%1", null, null, 1, false, "a", "b")
    private val one = There.Some(1, true)
    /** One, and she stands still because her last turn has failed. */
    private val oneFailed = There.Some(1, true, failed = 1)
    private fun at() = round.here?.agent?.pin?.drop(1)

    /** The person taps at the name of the next computer, and everything goes well there. */
    private fun goesTo(to: String, from: HiveReading, others: List<Pair<String, There>>, there: () -> HiveReading, mine: Round.Mine = Round.Mine()) {
        assertTrue("$to is the next", way.leave(to, round, from, others, mine))
        round = Round()
        now += 500
        assertNotNull("somebody is there", way.goOn(round, there()))
    }

    @Test fun oneComputerAfterTheOtherInTheOrderOfTheList() {
        val others = listOf("b" to There.Nobody, "c" to There.Some(2, false), "d" to one)
        way.begin("a")
        assertEquals("the one where nobody waits is no stop", "c", way.next(others))
        assertFalse("a tap leads only to the name that stood there", way.leave("d", round, reading(), others))
        assertEquals(Place.On("a"), way.place)
        goesTo("c", reading(), others, { reading(pane("%1"), pane("%2")) })
        assertEquals(Place.On("c") to "%1", way.place to at())
        val behind = listOf("a" to There.Nobody, "b" to There.Nobody, "d" to one)
        assertEquals("d", way.next(behind))
        goesTo("d", reading(), behind, { reading(pane("%1")) })
        assertNull(way.next(listOf("a" to There.Nobody, "b" to There.Nobody, "c" to There.Nobody)))
    }

    /** What stood there before the change is of another moment, and at first of another computer. */
    @Test fun onlyAReadingThatWasAskedForAfterTheTapOpensTheWay() {
        way.begin("a")
        val old = reading(pane("%1"))
        now += 1
        assertTrue(way.leave("b", round, reading(), listOf("b" to one)))
        assertEquals(Word.Asking, way.word(old))
        assertNull(way.goOn(round, old))
        assertNull("nobody has a page there yet", round.here)
        assertEquals(Word.Some(2), way.word(reading(pane("%1"), pane("%2", State.DONE))))
        // Whoever leaves the app there finds it begun anew.
        val before = reading(pane("%1"))
        now += 60_000
        way.comesBack()
        assertEquals(Word.Asking, way.word(before))
        assertEquals(Word.Some(1), way.word(reading(pane("%1"))))
    }

    /** A line that says nothing holds nobody for good, but files can be taken away by the person. */
    @Test fun anAnswerOnItsWayHoldsForHalfAMinuteAtMost() {
        way.begin("a")
        val answer = setOf(OnItsWay(Held.ANSWER))
        assertEquals(Held.ANSWER, way.holds(answer))
        now += RoundOverAll.HOLDS_MS - 1
        assertEquals(Held.ANSWER, way.holds(answer))
        now += 1
        assertNull(way.holds(answer))
        assertNull(way.holds(emptySet()))
        assertEquals("another one has its own time", Held.ANSWER, way.holds(answer))
    }

    /** The button in the hive waits for it before there is a round, and opens. The step behind it must not begin to wait anew. */
    @Test fun whatWasWaitedForInTheHiveHoldsTheFirstStepNoMore() {
        val those = setOf(OnItsWay(Held.OTHERS))
        assertEquals(Held.OTHERS, way.holds(those))
        now += RoundOverAll.HOLDS_MS
        assertNull(way.holds(those))
        way.begin("a")
        assertNull("the half minute was over at the tap", way.holds(those))
    }
    /** Files go for a while already when the person answers. With the change both would be broken off. */
    @Test fun eachThatIsOnItsWayHasItsOwnTime() {
        way.begin("a")
        assertEquals(Held.FILES, way.holds(setOf(OnItsWay(Held.FILES))))
        now += RoundOverAll.HOLDS_MS + 10_000
        val both = setOf(OnItsWay(Held.FILES), OnItsWay(Held.ANSWER))
        assertEquals("the answer has only just begun", Held.ANSWER, way.holds(both))
        now += RoundOverAll.HOLDS_MS
        assertEquals("it hides no files that still go", Held.FILES, way.holds(both))
    }

    /** One that is never confirmed must not use up the time of the next one. */
    @Test fun eachAnswerHasItsOwnTime() {
        way.begin("a")
        val adas = OnItsWay(Held.ANSWER, "ada")
        val eves = OnItsWay(Held.ANSWER, "eve")
        assertEquals(Held.ANSWER, way.holds(setOf(adas)))
        now += RoundOverAll.HOLDS_MS
        assertNull(way.holds(setOf(adas)))
        assertEquals("hers has only just begun", Held.ANSWER, way.holds(setOf(adas, eves)))
        now += RoundOverAll.HOLDS_MS
        assertNull(way.holds(setOf(adas, eves)))
    }

    /** Another page can lie over the one before a computer for as long as it likes, and nobody asks that computer meanwhile. */
    @Test fun aReadingOfLongAgoOpensNothing() {
        way.begin("a")
        way.leave("b", round, reading(), listOf("b" to one))
        val there = reading(pane("%1"))
        now += 10_000
        assertEquals("a slow line is no silence", Word.Some(1), way.word(there))
        now += 50_000
        assertEquals("it is not of now", Word.Asking, way.word(there))
        assertNull(way.goOn(round, there))
        assertEquals(Word.Some(1), way.word(reading(pane("%1"))))
    }

    /** What was open there at an earlier visit would show, so the page before it stays until the hive stands at her. */
    @Test fun theHiveIsLedToTheFirstOneOfTheComputer() {
        way.begin("a")
        assertEquals(1 to 3, way.step(2))
        way.leave("b", round, reading(), listOf("b" to one, "c" to one))
        assertEquals(2 to 3, way.step(2))
        assertNull(way.leadsTo)
        way.goOn(round, reading(pane("%1")))
        assertEquals("p%1", way.leadsTo!!.second.reach!!.agent!!.pin)
        way.arrived()
        assertNull(way.leadsTo)
        way.goOn(round, reading(pane("%1")))
        assertNull("the page has gone, and leads nowhere any more", way.leadsTo)
    }

    @Test fun whatIsSaidOfAComputerIsNeverMoreThanItHasSaid() {
        way.begin("a")
        assertNull("there is no such page now", way.word(reading()))
        way.leave("b", round, reading(), listOf("b" to one))
        assertEquals(Word.Nobody, way.word(reading(pane("%1", State.WORKING))))
        assertEquals("a session could not be read", Word.Perhaps, way.word(reading(hole = true)))
        assertEquals("she waits, and has no page", Word.Perhaps, way.word(reading(pane("%1", process = null))))
        assertEquals("this phone is off its list", Word.Unclear, way.word(HiveReading().off()))
        val lost = reading(pane("%1")).lost()
        assertEquals("one lost call is no silence", Word.Some(1), way.word(lost))
        assertEquals("nobody has answered here yet", Word.Asking, way.word(HiveReading().lost()))
        now += RoundOverAll.PATIENCE_MS
        assertEquals("the reading is still of now", Word.Some(1), way.word(lost))
        assertEquals(Word.Silent, way.word(HiveReading().lost()))
        now += LAST_WORD_MS
        assertEquals(Word.Silent, way.word(lost))
        assertEquals("it answers after all", Word.Some(1), way.word(reading(pane("%1"))))
    }

    /** Else nobody would ever leave a computer on which one is put off. */
    @Test fun whoeverIsPutOffComesBehindTheOtherComputers() {
        val two = reading(pane("%1"), pane("%2"))
        way.begin("a")
        round.begin(two)
        assertFalse(round.comesAgain(two))
        round.goOn(two, AgentId("p%2", "1.1"))
        assertTrue("the first one was put off, and the next computer comes before her", round.comesAgain(two))
        goesTo("b", two, listOf("b" to one), { reading(pane("%7")) })
        assertEquals("%7", at())
        assertEquals("two still wait on the first one", "a", way.next(listOf("a" to There.Some(2, true))))
        assertNull("somebody at the desk has answered both", way.next(listOf("a" to There.Nobody)))
        goesTo("a", reading(), listOf("a" to There.Some(2, true)), { reading(pane("%1"), pane("%2")) })
        assertFalse(round.comesAgain(two))
    }

    /** It is counted there as long as it stands, and one look is enough. */
    @Test fun anErrorThatWasLookedAtCallsNobodyBack() {
        val there = reading(failed("%1"))
        way.begin("a")
        round.begin(there)
        goesTo("b", there, listOf("b" to one), { reading(pane("%7")) })
        assertNull(way.next(listOf("a" to oneFailed)))
        val more = listOf("a" to There.Some(2, true, failed = 1))
        assertEquals("somebody has come since", "a", way.next(more))
        goesTo("a", reading(), more, { reading(failed("%1"), pane("%2")) })
        assertEquals("only she", "%2" to emptyList<Any>(), at() to round.coming(reading(failed("%1"), pane("%2"))))
    }

    /** The error goes, and somebody asks: as many as before, and it is not the same. */
    @Test fun aQuestionInThePlaceOfAnErrorCallsThePersonBack() {
        val there = reading(failed("%1"))
        way.begin("a")
        round.begin(there)
        goesTo("b", there, listOf("b" to one), { reading(pane("%7")) })
        way.nears(true)
        assertEquals("the error alone", null to End.All, way.next(listOf("a" to oneFailed)) to way.end { listOf("a" to oneFailed) })
        assertEquals("she waits", "a" to End.Open(1, 2, listOf("a" to one)), way.next(listOf("a" to one)) to way.end { listOf("a" to one) })
    }

    /** They stand in the Inbox, and have no page in the round. On the page of an agent it is the same (RoundTest). */
    @Test fun aHandoffThatWaitsThereIsNeverCalledNobody() {
        way.begin("a")
        way.leave("b", round, reading(), listOf("b" to one))
        val rests = pane("%1", State.WORKING)
        assertEquals(Word.Nobody, way.word(reading(rests)))
        val there = reading(rests, inbox = inbox(handoff))
        assertEquals("a handoff", Word.Perhaps, way.word(there))
        assertEquals("one who is to be looked through", Word.Perhaps, way.word(reading(rests, inbox = inbox(calls("%1").copy(needsReview = true)))))
        assertEquals("whoever is in no session", Word.Perhaps, way.word(reading(rests, inbox = inbox(calls("%7")))))
        assertEquals("an Inbox that nobody could read", Word.Perhaps, way.word(reading(rests).copy(inbox = null)))
        assertTrue(way.pass("c", there, listOf("a" to There.Nobody, "c" to one)))
        way.nears(true)
        val waits = listOf("a" to There.Nobody, "b" to There.Perhaps)
        assertEquals("a glance from here sees it too", End.Open(2, 3, listOf("b" to There.Perhaps)), way.end { waits })
        assertNull("and it leads nobody in a circle", way.next(waits))
        assertEquals("somebody has taken it", End.All, way.end { listOf("a" to There.Nobody, "b" to There.Nobody) })
    }

    /** Her call stands in the Inbox of that moment too. It has a page, and the number says when she has got her answer. */
    @Test fun whoeverWasPutOffAndHasGotAnAnswerLeavesNothingOpen() {
        val there = reading(pane("%1"), inbox = inbox(calls("%1")))
        way.begin("a")
        round.begin(there)
        goesTo("b", there, listOf("b" to one), { reading(pane("%7")) })
        way.nears(true)
        assertEquals(End.All, way.end { listOf("a" to There.Nobody) })
    }

    /** Her error is counted there still, and her call stood in the Inbox. The person has looked at her, and nothing else waited. */
    @Test fun anErrorThatWasLookedAtLeavesNothingOpenThroughItsCall() {
        val there = reading(failed("%1"), inbox = inbox(calls("%1").copy(state = "turn failed")))
        way.begin("a")
        round.begin(there)
        goesTo("b", there, listOf("b" to one), { reading(pane("%7")) })
        way.nears(true)
        assertEquals(End.All, way.end { listOf("a" to oneFailed) })
    }

    /** The card of an answer that may not have arrived is gone with her room, so the way remembers it. */
    @Test fun whereSomethingIsInDoubtThePersonComesOnceMore() {
        val there = reading(pane("%1"))
        way.begin("a")
        round.begin(there)
        goesTo("b", there, listOf("b" to one), { reading(pane("%7")) }, Round.Mine(isInDoubt = true))
        assertNull("nobody goes to a silent one", way.next(listOf("a" to There.Silent)))
        assertEquals("nobody asks there any more, and it is not known why", "a", way.next(listOf("a" to There.Nobody)))
        assertTrue(way.leave("a", round, reading(), listOf("a" to There.Nobody)))
        assertEquals("she needs nobody", Word.Some(0, doubts = 1), way.word(reading(pane("%1", State.WORKING))))
        assertEquals("another one does", Word.Some(1, doubts = 1), way.word(reading(pane("%1", State.WORKING), pane("%2"))))
        // Only what was read since the page stands there counts.
        assertEquals("she herself does", Word.Some(1), way.word(reading(pane("%1"))))
        round = Round()
        assertNotNull(way.goOn(round, reading(pane("%1", State.WORKING))))
        assertEquals("%1", at())
        assertEquals("one look, and nothing is in doubt any more", emptyList<AgentId>(), round.leave().doubts)
    }

    /** Whoever has no page is counted there for ever. The way does not go in a circle for them, and does not call them nobody. */
    @Test fun whoeverHasNoPageLeadsNobodyInACircle() {
        way.begin("a")
        way.leave("b", round, reading(), listOf("b" to one))
        val there = reading(pane("%1", process = null))
        assertEquals(Word.Perhaps, way.word(there))
        assertTrue(way.pass("c", there, listOf("a" to There.Nobody, "c" to one)))
        assertNull(way.next(listOf("a" to There.Nobody, "b" to one)))
        now += 10
        way.nears(true)
        assertEquals(End.Open(2, 3, listOf("b" to one)), way.end { listOf("a" to There.Nobody, "b" to one) })
    }

    /** It is left out for now, and not forgotten. */
    @Test fun aSilentComputerComesWhenItAnswers() {
        way.begin("a")
        way.leave("b", round, reading(), listOf("b" to one, "c" to one))
        now += RoundOverAll.PATIENCE_MS
        assertTrue(way.pass("c", HiveReading().lost(), listOf("a" to There.Nobody, "c" to one)))
        assertEquals(Place.Before("c", now), way.place)
        assertNull(way.next(listOf("a" to There.Nobody, "b" to There.Silent)))
        assertEquals("b", way.next(listOf("a" to There.Nobody, "b" to one)))
    }

    /** "That was all" is of now, and of every computer. */
    @Test fun theEndIsSaidOnlyWhenAllHaveBeenAskedOnceMore() {
        way.begin("a")
        assertNull("not at its end", way.end { emptyList() })
        way.nears(true)
        val since = now
        now += 5
        way.nears(true)
        var asked = 0L
        assertEquals(End.Asking, way.end { asked = it; listOf("b" to There.Nobody, "c" to There.Unknown) })
        assertEquals("since it came to its end, and not since the last drawing", since, asked)
        assertEquals(End.All, way.end { listOf("b" to There.Nobody, "c" to There.Nobody) })
        for (one in listOf(There.Silent, There.Perhaps, There.Unclear)) assertEquals("$one", End.Open(2, 3, listOf("c" to one)), way.end { listOf("b" to There.Nobody, "c" to one) })
        way.nears(false)
        assertNull("somebody has come", way.end { emptyList() })
    }

    @Test fun theButtonCountsAllOfThem() {
        assertNull(RoundOverAll.needed(1, listOf(There.Nobody, There.Silent)))
        assertEquals("as with one computer", Needed(2, 1), RoundOverAll.needed(2, emptyList()))
        assertEquals(Needed(5, 2), RoundOverAll.needed(2, listOf(There.Some(3, false), There.Perhaps)))
        assertEquals("nobody here, and one there", Needed(1, 1), RoundOverAll.needed(0, listOf(one)))
    }

    @Test fun whoeverEndsItHasNothingLeftOfIt() {
        way.begin("a")
        way.leave("b", round, reading(), listOf("b" to one))
        way.stop()
        assertNull(way.place)
        assertNull(way.word(reading(pane("%1"))))
        assertEquals("as if nobody had been there", "a", way.next(listOf("a" to one)))
    }
}
