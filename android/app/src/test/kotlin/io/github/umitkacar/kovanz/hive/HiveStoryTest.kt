package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveStory.Beat
import io.github.umitkacar.kovanz.hive.HiveStory.Mood
import io.github.umitkacar.kovanz.hive.HiveStory.Passage
import io.github.umitkacar.kovanz.hive.HiveStory.Place
import io.github.umitkacar.kovanz.hive.HiveStory.Tally.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun pane(id: String, state: Pane.State, name: String = "a", agent: String? = "claude") =
    Pane(id, name, agent, state, detail = null, needsAttention = false, reach = null, window = "0 w")

/** Who moves and what is felt, case by case as HiveStoryTests of the iPhone app at 38a59a30, the tally at 18988105. */
class HiveStoryTest {
    private val t0 = 1_000_000_000L

    /** "-" is a window without an agent, with a state that would give an agent a bee. */
    private fun reading(vararg panes: Pair<String, String>, session: String = "main", isUnavailable: Boolean = false, name: String = "a") =
        Session("$$session", session, panes.map { (id, state) -> if (state == "-") pane(id, Pane.State.IDLE, "zsh", agent = null) else pane(id, Pane.State.valueOf(state.uppercase()), name) }, isUnavailable)

    private fun HiveStory.at(seconds: Int, vararg sessions: Session) = read(sessions.toList(), t0 + seconds * 1000L)
    private fun story(vararg states: String) = states.foldIndexed(HiveStory()) { n, story, state -> story.at(n * 3, reading("%1" to state)) }

    @Test fun theFirstReadingMovesNobody() {
        val story = HiveStory().at(0, reading("%1" to "working", "%2" to "idle", "%3" to "blocked", "%4" to "done"))
        assertEquals(listOf(Place.OUT, Place.HOME, Place.AT_QUEEN, Place.HOME), story.workers.map { it.place })
        assertTrue(story.workers.all { it.from == null && it.sinceMs == null && it.passage == null })
        assertEquals(listOf(false, false, false, true), story.workers.map { it.hasHoney })
        assertNull(story.beat)
        assertEquals(Mood.CALLING, story.mood)
    }

    @Test fun everyChangeOfPlace() {
        fun check(before: String, after: String, from: Place?, passage: Passage?) {
            val worker = story(before, after).workers.first()
            assertEquals("$before -> $after", from, worker.from)
            assertEquals("$before -> $after", if (from == null) null else t0 + 3_000, worker.sinceMs)
            assertEquals("$before -> $after", passage, worker.passage)
        }
        check("idle", "working", Place.HOME, Passage.LEAVES)
        check("done", "working", Place.HOME, Passage.LEAVES)
        check("idle", "blocked", Place.HOME, Passage.LEAVES)
        check("working", "idle", Place.OUT, Passage.COMES_HOME)
        check("working", "done", Place.OUT, Passage.COMES_HOME)
        check("blocked", "idle", Place.AT_QUEEN, Passage.COMES_HOME)
        check("working", "blocked", Place.OUT, null)
        check("blocked", "working", Place.AT_QUEEN, null)
        for ((before, after) in listOf("idle" to "done", "done" to "idle", "working" to "working", "blocked" to "blocked")) check(before, after, null, null)
    }

    @Test fun aFlightKeepsItsStartWhileTheStateStays() {
        val worker = story("idle", "working", "working", "working").workers.first()
        assertEquals(Place.HOME, worker.from)
        assertEquals(t0 + 3_000, worker.sinceMs)
    }

    @Test fun onlyDoneBringsHoney() {
        assertTrue(story("working", "done").workers[0].hasHoney)
        assertFalse(story("working", "idle").workers[0].hasHoney)
        assertFalse(story("done", "working").workers[0].hasHoney)
    }

    @Test fun aPauseStartsAfresh() {
        for ((gap, moves) in listOf(15 to true, 16 to false, 3600 to false, -5 to false)) {
            val story = HiveStory().at(0, reading("%1" to "idle")).at(gap, reading("%1" to "blocked"))
            assertEquals(Place.AT_QUEEN, story.workers[0].place)
            assertEquals("gap $gap", moves, story.workers[0].from != null)
            assertEquals("gap $gap", moves, story.beat != null)
        }
    }

    @Test fun unknownIsNotAChangeAndHidesHerFromTheSecondReadingOn() {
        val once = story("idle", "working", "unknown")
        assertEquals("one reading: she stays, also in mid-flight", story("idle", "working").workers, once.workers)
        assertEquals(1, once.tally.working)
        assertTrue(story("working", "unknown", "unknown").workers.isEmpty())
        assertTrue(story("working", "unknown", "unknown", "unknown").workers.isEmpty())
        assertTrue("never seen in a known state", story("unknown").workers.isEmpty())
        for (doubt in listOf(arrayOf("unknown"), arrayOf("unknown", "unknown"))) {
            assertNull(story("working", *doubt, "working").workers[0].from)
            assertEquals(Place.OUT, story("working", *doubt, "done").workers[0].from)
            assertEquals(Beat.Kind.HONEY, story("working", *doubt, "done").beat?.kind)
        }
    }

    @Test fun anAgentThatStillWaitsAfterUnknownIsNotFeltAgain() {
        assertEquals(1, story("working", "blocked", "unknown", "blocked").beat?.count)
        assertEquals(1, story("working", "blocked", "unknown", "unknown", "blocked").beat?.count)
    }

    /** KOVAN calls that "unknown" too, though it has read her. Who waits is said on the home screen as well, and stays there when the app is left. */
    @Test fun whoHoldsADraftWaitsNoMoreFromTheFirstReadingOn() {
        val draft = Session("\$main", "main", listOf(pane("%1", Pane.State.UNKNOWN).copy(detail = "composer_has_text")))
        for (waits in listOf(failed, reading("%1" to "blocked"))) {
            val story = HiveStory().at(0, waits)
            assertEquals(1, story.tally.waiting)
            val next = story.at(3, draft)
            assertEquals(Triple(0, 1, Mood.CALM), Triple(next.tally.waiting, next.tally.unclear, next.mood))
            assertEquals("nobody knows more of her, and the same is no news", 0, next.at(6, waits).beat?.count ?: 0)
        }
        assertEquals("whoever worked stays for one reading as ever", 1, story("working").at(3, draft).tally.working)
    }

    // ---- her last turn has failed: KOVAN calls that "unknown", and she waits at the queen like one who asks

    private val failed = Session("\$main", "main", listOf(pane("%1", Pane.State.UNKNOWN).copy(detail = "last_turn_failed")))

    @Test fun whoseTurnHasFailedWaitsAtTheQueen() {
        val first = HiveStory().at(0, failed)
        assertEquals(HiveStory.Tally(waiting = 1) to Mood.CALLING, first.tally to first.mood)
        assertEquals(listOf(Place.AT_QUEEN), first.workers.map { it.place })
        assertNull("nothing is felt on the first reading", first.beat)
        val then = HiveStory().at(0, reading("%1" to "working")).at(3, failed)
        assertEquals(Beat(Beat.Kind.NEEDS_YOU, 1, pane = "%1"), then.beat)
        assertEquals(Place.OUT to Place.AT_QUEEN, then.workers.single().run { from to place })
        val later = then.at(6, failed).at(9, failed)
        assertEquals("she is not out of sight, and called once", listOf(1, 1, 0), listOf(later.tally.waiting, later.beat?.count, later.tally.unclear))
        assertEquals("somebody has written to her", HiveStory.Tally(working = 1) to Mood.CALM, later.at(12, reading("%1" to "working")).run { tally to mood })
    }

    @Test fun aTurnThatFailsAfterAQuestionIsNoSecondCall() {
        val story = HiveStory().at(0, reading("%1" to "working")).at(3, reading("%1" to "blocked")).at(6, failed)
        assertEquals(1 to 1, story.beat?.count to story.tally.waiting)
        assertNull(HiveStory().at(0, Session("\$main", "main", listOf(failed.panes.single().copy(agent = null)))).workers.firstOrNull())
    }

    @Test fun anUnreadableSessionKeepsNamesAndMemory() {
        var story = HiveStory().at(0, reading("%1" to "working", name = "planner")).at(3, reading(isUnavailable = true))
        assertEquals(listOf("planner"), story.workers.map { it.name })
        // Out of sight, then the session cannot be read, then she is done: still one real change.
        story = story.at(6, reading("%1" to "unknown")).at(9, reading("%1" to "unknown"))
        assertTrue(story.workers.isEmpty())
        story = story.at(12, reading(isUnavailable = true))
        assertTrue("she does not come back because the session went away", story.workers.isEmpty())
        story = story.at(15, reading("%1" to "unknown"))
        assertTrue("nor for one reading after that", story.workers.isEmpty())
        assertEquals(Place.OUT, story.at(18, reading("%1" to "done", name = "planner")).workers[0].from)
    }

    @Test fun aNewNameIsTakenAtOnceAndMovesNobody() {
        val story = HiveStory().at(0, reading("%1" to "working", name = "planner")).at(3, reading("%1" to "working", name = "builder"))
        assertEquals("builder", story.workers[0].name)
        assertNull(story.workers[0].from)
        // An automatic name gives way to the window's, as on every other screen.
        assertEquals("w", story.at(6, reading("%1" to "working", name = "claude %1")).workers[0].name)
    }

    @Test fun theSamePaneTwiceInOneReadingIsOneWorker() {
        val story = HiveStory().at(0, reading("%1" to "idle", "%1" to "idle"))
        assertEquals(1, story.workers.size)
        assertEquals(1, story.tally.resting)
    }

    @Test fun downIsGoneAndComesBackWithoutAFlight() {
        assertTrue(story("working", "down").workers.isEmpty())
        assertNull(story("working", "down", "idle").workers[0].from)
    }

    @Test fun windowsWithoutAnAgentAreNoWorkers() =
        assertEquals(listOf("%2"), HiveStory().at(0, reading("%1" to "-", "%2" to "idle")).workers.map { it.pane })

    @Test fun aNewAgentAppearsInPlace() {
        var story = HiveStory().at(0, reading("%1" to "idle")).at(3, reading("%1" to "idle", "%2" to "done"))
        assertNull(story.workers[1].from)
        assertNull("a new agent that is already done did not bring anything", story.beat)
        story = story.at(6, reading("%1" to "idle", "%2" to "done", "%3" to "blocked"))
        assertNull(story.workers[2].from)
        assertEquals("a new agent that waits still needs the person", Beat.Kind.NEEDS_YOU, story.beat?.kind)
    }

    @Test fun aSessionThatCannotBeReadKeepsItsWorkers() {
        var story = HiveStory().at(0, reading("%1" to "blocked"), reading("%2" to "idle", session = "other"))
            .at(3, reading(isUnavailable = true), reading("%2" to "working", session = "other"))
        assertEquals(listOf(Place.AT_QUEEN, Place.OUT), story.workers.map { it.place })
        assertEquals(Mood.CALLING, story.mood)
        story = story.at(6, reading("%1" to "working"), reading("%2" to "working", session = "other"))
        assertEquals(Place.AT_QUEEN, story.workers[0].from)
    }

    @Test fun aClosedPaneAndAClosedSessionLeaveNobodyBehind() {
        var story = HiveStory().at(0, reading("%1" to "blocked", "%2" to "idle")).at(3, reading("%2" to "idle"))
        assertEquals(listOf("%2"), story.workers.map { it.pane })
        assertEquals(Mood.CALM, story.mood)
        story = story.at(6)
        assertTrue(story.workers.isEmpty())
        assertEquals(HiveStory.Tally(), story.tally)
    }

    @Test fun theSamePaneIdInTwoSessionsIsTwoWorkers() {
        val story = HiveStory().at(0, reading("%1" to "idle"), reading("%1" to "working", session = "other"))
        assertEquals(2, story.workers.map { it.id }.toSet().size)
    }

    @Test fun theQueenSleepsWhileTheComputerIsAway() {
        var story = story("idle", "working").lostTheComputer()
        assertEquals(Mood.ASLEEP, story.mood)
        assertEquals(Place.OUT, story.workers[0].place)
        assertNull("nobody is still on her way", story.workers[0].from)
        story = story.at(9, reading("%1" to "working"))
        assertEquals(Mood.CALM, story.mood)
        assertNull(story.workers[0].from)
    }

    @Test fun oneBeatPerReadingAndNeedsYouWins() {
        var story = HiveStory().at(0, reading("%1" to "working", "%2" to "working", "%3" to "working")).at(3, reading("%1" to "done", "%2" to "blocked", "%3" to "idle"))
        assertEquals(Beat(Beat.Kind.NEEDS_YOU, 1, pane = "%2"), story.beat)
        story = story.at(6, reading("%1" to "done", "%2" to "blocked", "%3" to "idle"))
        assertEquals("nothing new, nothing to feel", 1, story.beat?.count)
        story = story.at(9, reading("%1" to "done", "%2" to "blocked", "%3" to "blocked"))
        assertEquals(Beat(Beat.Kind.NEEDS_YOU, 2, pane = "%3"), story.beat)
        assertNull("coming and going without news is not felt", story("idle", "working", "idle").beat)
    }

    @Test fun theBeatKnowsWhoHasFinished() {
        var story = HiveStory()
        fun read(ada: String, lodos: String, at: Int) { story = story.at(at, reading("%1" to ada, session = "one", name = "ada"), reading("%1" to lodos, session = "two", name = "lodos")) }
        read("working", "working", 0)
        read("done", "done", 3)
        assertEquals(Beat(Beat.Kind.HONEY, 1, listOf("ada", "lodos"), "%1"), story.beat)
        read("done", "working", 6)
        read("done", "done", 9)
        assertEquals("who was done before has not finished again", listOf("lodos"), story.beat?.who)
        read("working", "done", 12)
        read("done", "blocked", 15)
        assertEquals("a call names nobody here", Beat(Beat.Kind.NEEDS_YOU, 3, pane = "%1"), story.beat)
    }

    @Test fun theTallyCountsStates() {
        val story = HiveStory().at(0, reading("%1" to "working", "%2" to "working", "%3" to "idle", "%4" to "done", "%5" to "blocked", "%6" to "down", "%7" to "-"))
        assertEquals(HiveStory.Tally(working = 2, resting = 1, done = 1, waiting = 1, down = 1), story.tally)
    }

    @Test fun whoeverWaitsIsSaidFirstWhenTheComputerIsSilent() {
        fun parts(vararg states: String, outOfReach: Boolean = true) = HiveStory().at(0, reading(*states.mapIndexed { i, state -> "%$i" to state }.toTypedArray())).tally.parts(outOfReach)
        assertEquals(listOf(Part.WAITING to 1), parts("blocked"))
        assertEquals(listOf(Part.WAITING to 1, Part.WORKING to 2), parts("working", "blocked", "working"))
        assertEquals("the headline says who waits", listOf(Part.WORKING to 2), parts("working", "blocked", "working", outOfReach = false))
        assertEquals(emptyList<Any>(), parts("blocked", outOfReach = false))
        assertEquals(listOf(Part.UNCLEAR to 1, Part.DOWN to 1), parts("down", "unknown"))
        assertEquals(listOf(Part.RESTING to 1, Part.DONE to 1), parts("idle", "done", "down"))
        assertEquals(emptyList<Any>(), HiveStory.Tally().parts(outOfReach = true))
    }

    @Test fun anEmptyReadingIsAReading() {
        assertFalse(HiveStory().hasReading)
        assertFalse("silence is no reading", HiveStory().lostTheComputer().hasReading)
        val story = HiveStory().at(0)
        assertTrue(story.hasReading)
        assertTrue("what was read is old then, and not unknown", story.lostTheComputer().hasReading)
    }

    @Test fun anAgentWhoseStateNobodyKnowsIsNotNobody() {
        fun HiveStory.counts() = tally.run { listOf(unclear, down, resting, unread) }
        var story = HiveStory().at(0, reading("%1" to "unknown", "%2" to "down", "%3" to "-"), reading("%4" to "idle", session = "other"))
        assertEquals("down is a known state, and a window without an agent is not counted", listOf(1, 1, 1, 0), story.counts())
        story = story.at(3, reading(isUnavailable = true), reading("%4" to "unknown", session = "other"))
        assertEquals("a session that cannot be read keeps hers; one who was known has her bee", listOf(1, 1, 1, 1), story.counts())
        story = story.at(6, reading("%1" to "working"))
        assertEquals(HiveStory.Tally(working = 1), story.tally)
        assertEquals(HiveStory.Tally(), story.at(9).tally)
        assertEquals("nobody knows whether that one is empty", HiveStory.Tally(unread = 1), HiveStory().at(0, reading(isUnavailable = true)).tally)
    }
}
