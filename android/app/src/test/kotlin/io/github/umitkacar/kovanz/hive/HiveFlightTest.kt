package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveFlight.Point
import io.github.umitkacar.kovanz.hive.HiveFlight.Spot
import kotlin.math.hypot
import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the bees are, case by case as HiveFlightTests of the iPhone app at 38a59a30. */
class HiveFlightTest {
    private val t0 = 1_778_307_200_000L
    private val flight = HiveFlight(Point(0.8, 0.8), Point(0.17, 0.6), crowd = 3)

    private fun ms(seconds: Double) = t0 + (seconds * 1000).roundToLong()
    private fun session(states: Map<String, String>, id: String = "$1") = Session(id, "main", states.map { (id, state) -> pane(id, Pane.State.valueOf(state.uppercase())) })
    private fun story(vararg readings: Pair<Double, List<String>>) = readings.fold(HiveStory()) { story, (time, states) ->
        story.read(listOf(session(states.withIndex().associate { (n, state) -> "%$n" to state })), ms(time))
    }

    /** The same seat the app would give her, moved to the turn and trip a test asks for. */
    private fun spot(worker: HiveStory.Worker, at: Double, tripMs: Long? = null, isStill: Boolean = false, turn: Int = 0): Spot? {
        var seat = HivePlaces().updated(listOf(worker))[worker.id]
        if (turn > 0) {
            val crowd = story(0.0 to List(turn + 1) { "blocked" }).workers
            seat = HivePlaces().updated(crowd)[crowd[turn].id]
        }
        if (tripMs != null) {
            val trip = (tripMs - t0) / 1000.0
            seat = HivePlaces().updated(story(trip - 1 to listOf("idle"), trip to listOf("working")).workers).updated(listOf(worker))[worker.id]
        }
        return flight.spot(worker, seat, ms(at), isStill)
    }

    private fun distance(a: Spot, b: Spot) = hypot(a.x - b.x, a.y - b.y)
    private fun assertNear(message: String, a: Spot, b: Spot) = assertTrue("$message: ${distance(a, b)}", distance(a, b) < 0.03)

    @Test fun eachWorkerHasHerOwnRhythmOf14To20Seconds() {
        val periods = (0 until 40).map { HiveFlight.period("main %$it") }
        assertTrue(periods.all { it in 14.0..20.0 })
        assertTrue(periods.map { (it * 10).toInt() }.toSet().size > 20)
        assertEquals(HiveFlight.period("main %1"), HiveFlight.period("main %1"), 0.0)
    }

    @Test fun aWorkingAgentGoesOutComesHomeAndRestsAgainAndAgain() {
        val worker = story(0.0 to listOf("working")).workers[0]
        var inside = 0
        var open = 0
        var trips = 0
        var before: Spot? = null
        for (step in 0 until (HiveFlight.period(worker.id) * 3 * 30).toInt()) {
            val now = spot(worker, step / 30.0)
            if (now?.size == 1.0) open += 1
            if (now == null) inside += 1
            if (step > 0 && before == null && now != null) trips += 1
            if (now != null && before != null) assertNear("a jump at $step", now, before)
            // She is only ever lost from sight, and found again, in the doorway.
            val seen = now ?: before
            if ((now == null) != (before == null) && step > 0 && seen != null) {
                assertTrue(hypot(seen.x - 0.8, seen.y - 0.8) < 0.02)
                assertTrue(seen.isInGate)
            }
            before = now
        }
        assertEquals(3, trips)
        assertTrue(open > inside * 4)
        assertTrue(inside > 60)
    }

    @Test fun nobodyElseFlies() {
        val story = story(0.0 to listOf("idle", "done", "blocked", "down", "unknown"))
        assertEquals(3, story.workers.size)
        for (step in 0 until 600) {
            assertNull(spot(story.workers[0], step / 10.0))
            assertNull(spot(story.workers[1], step / 10.0))
            assertEquals(flight.queen.x + 0.20, spot(story.workers[2], step / 10.0)!!.x, 0.001)
        }
    }

    @Test fun startingWorkLeavesThroughTheGate() {
        val worker = story(0.0 to listOf("idle"), 3.0 to listOf("working")).workers[0]
        assertNull(spot(worker, 3.0))
        assertEquals(true, spot(worker, 3.2)?.isInGate)
        assertEquals(1.0, spot(worker, 6.0)!!.size, 0.0)
    }

    /** Whenever the good news comes, also when she is inside at that moment, it is seen, and she ends at home. */
    @Test fun finishedWorkIsAlwaysSeenComingHomeWithHoney() {
        for (tenth in 0 until 200 step 7) {
            val at = tenth / 10.0
            val before = story(at - 1 to listOf("working")).workers[0]
            val after = story(at - 1 to listOf("working"), at to listOf("done")).workers[0]
            assertTrue(after.hasHoney)
            assertTrue("not seen at $at", (0 until 38).mapNotNull { spot(after, at + it * 0.05) }.any { it.size > 0.6 })
            assertNull(spot(after, at + HiveFlight.PASSAGE + 0.01))
            // She starts where she was.
            val old = spot(before, at)
            val new = spot(after, at + 0.02)
            if (old?.size == 1.0 && new != null) assertNear("at $at", old, new)
        }
    }

    @Test fun aChangeAfterAKnownDepartureStartsWhereSheWas() {
        val out = story(0.0 to listOf("idle"), 3.0 to listOf("working")).workers[0]
        val home = story(0.0 to listOf("idle"), 3.0 to listOf("working"), 9.0 to listOf("done")).workers[0]
        assertNear("where she was", spot(out, 9.0)!!, spot(home, 9.05, tripMs = HiveFlight.tripStart(out))!!)
    }

    @Test fun aBlockedAgentEndsAtTheQueenAndGoesBackToTheAir() {
        val calls = story(0.0 to listOf("working"), 3.0 to listOf("blocked")).workers[0]
        assertEquals(0.37, spot(calls, 6.0)!!.x, 0.001)
        val back = story(0.0 to listOf("blocked"), 3.0 to listOf("working")).workers[0]
        for (step in 0 until 90) {
            val now = spot(back, 3 + step / 30.0)
            assertNotNull("she is never gone on the way back", now)
            assertFalse(now!!.isInGate)
            assertTrue(now.size > 0.99)
        }
    }

    @Test fun thoseWhoWaitDoNotCoverEachOther() {
        val calls = story(0.0 to listOf("blocked")).workers[0]
        val spots = (0 until 8).map { spot(calls, 0.0, isStill = true, turn = it)!! }
        for ((i, a) in spots.withIndex()) for (b in spots.drop(i + 1)) assertTrue(distance(a, b) > 0.08)
    }

    @Test fun aCrowdIsSmallerAndSpreadOut() {
        val many = HiveFlight(flight.gate, flight.queen, crowd = 16)
        assertTrue(many.length < flight.length / 1.8)
        assertEquals(many.length, HiveFlight(flight.gate, flight.queen, crowd = 60).length, 0.0)
        val workers = story(0.0 to List(16) { "working" }).workers
        val places = HivePlaces().updated(workers)
        var near = 0
        var pairs = 0
        for (half in 0 until 120) {
            val open = workers.mapNotNull { many.spot(it, places[it.id], ms(half / 2.0), isStill = false) }.filter { it.size == 1.0 }
            for ((i, a) in open.withIndex()) for (b in open.drop(i + 1)) { pairs += 1; if (distance(a, b) < 0.05) near += 1 }
        }
        assertTrue("they may cross, not travel together: $near of $pairs", near.toDouble() / pairs < 0.01)
    }

    @Test fun theStillPictureShowsEveryPlaceAtOnce() {
        val workers = story(0.0 to listOf("idle", "idle", "idle"), 3.0 to listOf("working", "blocked", "done")).workers
        for (time in listOf(3.0, 3.4, 50.0)) {
            assertEquals(1.0, spot(workers[0], time, isStill = true)!!.size, 0.0)
            assertEquals(spot(workers[1], 3.0, isStill = true), spot(workers[1], time, isStill = true))
            assertNull(spot(workers[2], time, isStill = true))
        }
    }

    /**
     * One reading after another, with the places kept as the app keeps them: how far each worker moves in the 1/30 s around the
     * last reading, for all who are seen before and after it.
     */
    private fun jumps(vararg readings: Map<String, String>, every: Double = 3.0): Map<String, Double> {
        var story = HiveStory()
        var places = HivePlaces()
        var before = emptyMap<String, Spot>()
        val last = (readings.size - 1) * every
        fun spots(at: Double) = story.workers.mapNotNull { worker -> flight.spot(worker, places[worker.id], ms(at), isStill = false)?.let { worker.pane to it } }.toMap()
        for ((n, reading) in readings.withIndex()) {
            if (n == readings.size - 1) before = spots(last)
            story = story.read(listOf(session(reading.toSortedMap())), ms(n * every))
            places = places.updated(story.workers)
        }
        val after = spots(last + 1 / 30.0)
        return before.filterKeys { it in after }.mapValues { (pane, spot) -> distance(spot, after.getValue(pane)) }
    }

    @Test fun othersStayWhereTheyAreWhenOneCloses() {
        val four = (1..4).associate { "%$it" to "working" }
        for (seconds in listOf(2.0, 3.0, 5.0, 8.0)) for (gone in listOf("%1", "%2")) for (last in listOf(four - gone, four + (gone to "unknown"), four + (gone to "done"))) {
            val moved = jumps(four, last, every = seconds)
            assertTrue(moved.isNotEmpty())
            for ((pane, far) in moved) assertTrue("$pane jumps after $gone", far < 0.03)
        }
    }

    @Test fun othersKeepWaitingWhereTheyAreWhenOneIsAnswered() {
        val three = (1..3).associate { "%$it" to "blocked" }
        for (answered in three.keys) for (state in listOf("working", "idle", "done")) {
            val moved = jumps(three, three + (answered to state))
            assertEquals(3, moved.size)
            for ((pane, far) in moved) assertTrue("$pane jumps when $answered is $state", far < 0.03)
        }
    }

    @Test fun aPlaceIsFreeAgainAndNobodySharesOne() {
        var places = HivePlaces()
        for (round in 0 until 200) {
            val states = (0 until 12).map { if ((it + round) % 5 == 0) "down" else if (it * round % 3 == 0) "blocked" else "working" }
            val workers = story(round.toDouble() to states).workers
            places = places.updated(workers)
            assertEquals(places, places.updated(workers))
            assertEquals(workers.size, workers.map { places[it.id].air }.toSet().size)
            val turns = workers.filter { it.place == HiveStory.Place.AT_QUEEN }.map { places[it.id].turn }
            assertEquals(turns.size, turns.toSet().size)
            assertTrue((turns.maxOrNull() ?: 0) < 12)
            assertTrue((workers.maxOfOrNull { places[it.id].air } ?: 0) < 16)
        }
    }

    /** Agents come and go for days: a new one still gets a place near the front, and the list stays short. */
    @Test fun manyAgentsOverTime() {
        var places = HivePlaces()
        for (n in 0 until 1000) {
            val workers = HiveStory().read(listOf(session(mapOf("%$n" to "working"))), t0).workers
            places = places.updated(workers)
            assertTrue(places[workers[0].id].air < HiveFlight.AIR_PLACES)
        }
    }

    /** The first spot at the queen is taken again as soon as it is free, whether she was answered or her pane closed. */
    @Test fun aFreedSpotAtTheQueenIsTakenAgain() {
        for (left in listOf("working", "down")) {
            val next = story(0.0 to listOf(left, "blocked", "blocked")).workers
            val places = HivePlaces().updated(story(0.0 to listOf("blocked", "blocked", "working")).workers).updated(next)
            assertEquals("after $left", listOf(1, 0), next.filter { it.place == HiveStory.Place.AT_QUEEN }.map { places[it.id].turn })
        }
    }

    /** One who is away for a while finds her place again; after many others have come and gone it is given up. */
    @Test fun aPlaceIsRememberedForAWhile() {
        val one = story(0.0 to listOf("down", "working")).workers
        var places = HivePlaces().updated(story(0.0 to listOf("working", "working")).workers)
        assertEquals(1, places[one[0].id].air)
        places = places.updated(emptyList()).updated(one)
        assertEquals(1, places[one[0].id].air)
        assertTrue(places.remembered <= 2)
        for (n in 0 until 300) {
            places = places.updated(HiveStory().read(listOf(session(mapOf("%1" to "working"), id = "$$n")), t0).workers)
            assertTrue(places.remembered <= 66)
        }
    }

    /**
     * Her picture is 1.4 body lengths wide and high, with the middle of her body at 0.62 of its height. The scene is about twice as
     * wide as high. All of her stays inside: on her loops, on the way out and home, and in a crowd.
     */
    @Test fun nobodyIsCutByTheEdges() {
        val id = story(0.0 to listOf("working")).workers[0].id
        for (crowd in listOf(1, 4, 6, 9, 14, 30)) {
            val flight = HiveFlight(flight.gate, flight.queen, crowd)
            for (air in 0 until 32) for (step in 0 until (HiveFlight.period(id) * 10).toInt()) {
                val spot = flight.flying(id, air, t0, t0 + step * 100L)
                val place = "crowd $crowd, place $air, ${step / 10.0} s"
                assertTrue(place, spot.y - 0.62 * 1.4 * flight.length * spot.size >= 0)
                assertTrue(place, spot.x + 0.7 * flight.length * spot.size / 2 <= 1)
            }
        }
    }
}
