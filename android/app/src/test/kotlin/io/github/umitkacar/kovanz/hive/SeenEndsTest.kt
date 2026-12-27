package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which finished agents are news, case by case as SeenEndsTests of the iPhone app. */
@RunWith(RobolectricTestRunner::class)
class SeenEndsTest {
    private fun pane(id: String, state: Pane.State = Pane.State.DONE, at: Long? = 100, process: String? = "1.1", attention: Boolean = true) =
        Pane(id, id, "codex", state, null, attention, Reach(process?.let { AgentId("p$id", it) }, false, null, false, null, emptyList(), doneMs = at))
    private fun hive(vararg panes: Pane, hole: Boolean = false) = listOf(Session("$0", "work", panes.toList())) + if (hole) listOf(Session("$1", "play", emptyList(), isUnavailable = true)) else emptyList()
    private fun inbox(vararg items: Pair<String, String>, more: String = "") =
        Inbox.of(JSONObject("""{"complete":true,"captured_ms":5100,"errors":[],"items":[${items.joinToString(",") { (id, state) -> """{"id":"$id","session":"work","kind":"pane","state":"$state"$more}""" }}]}"""))
    private fun reading(inbox: Inbox, seen: SeenEnds, vararg panes: Pane) = HiveReading(seen = seen).read(hive(*panes), 1, inbox = inbox)
    private fun HiveReading.names() = news.map { it.id }

    @Test fun anEndThatWasSeenIsNoNewsAndTheNextOneIs() {
        val report = inbox("%1" to "done", "%2" to "done")
        assertEquals(listOf("%1", "%2"), reading(report, SeenEnds(), pane("%1"), pane("%2")).names())
        val seen = SeenEnds().with(listOf(pane("%1")), hive(pane("%1"), pane("%2")))
        assertEquals("nothing new to keep", seen, seen.with(listOf(pane("%1")), hive(pane("%1"), pane("%2"))))
        assertEquals(listOf("%2"), reading(report, seen, pane("%1"), pane("%2")).names())
        assertEquals("she worked and finished again while the phone was away: only the time tells it", listOf("%1", "%2"), reading(report, seen, pane("%1", at = 200), pane("%2")).names())
        assertEquals("the clock was set back before she finished again", listOf("%1", "%2"), reading(report, seen, pane("%1", at = 50), pane("%2")).names())
        assertEquals("another program in the same pane", listOf("%1", "%2"), reading(report, seen, pane("%1", process = "2.2"), pane("%2")).names())
    }

    /** Of a computer that is not open only the numbers are known, and its book is the same. */
    @Test fun byTheNumbersAloneTheBookIsTheSame() {
        val panes = arrayOf(pane("%1"), pane("%2"), pane("%3", Pane.State.WORKING))
        val old = SeenEnds().with(listOf(pane("%2"), pane("%4")), hive(pane("%2"), pane("%4")))
        val there = SeenEnds.among(hive(*panes))
        assertEquals("whoever works has no end", setOf(AgentId("p%1", "1.1"), AgentId("p%2", "1.1")), there)
        assertEquals(old.with(listOf(pane("%1")), hive(*panes)), old.with(mapOf(AgentId("p%1", "1.1") to 100L), there))
        assertFalse("whoever has gone leaves it", old.with(mapOf(AgentId("p%1", "1.1") to 100L), there).holds(pane("%4")))
        for (doubt in listOf(SeenEnds.among(hive(*panes, hole = true)), SeenEnds.among(emptyList()))) {
            assertNull(doubt)
            assertTrue("a hole throws nobody out", old.with(mapOf(AgentId("p%1", "1.1") to 100L), doubt).run { holds(pane("%4")) && holds(pane("%1")) })
        }
        assertSame("nothing new to keep", old, old.with(mapOf(AgentId("p%2", "1.1") to 100L), there))
    }

    @Test fun whatIsTakenBackIsNewsAgain() {
        val panes = arrayOf(pane("%1"), pane("%2"))
        val seen = SeenEnds().with(panes.toList(), hive(*panes))
        assertEquals("the other one stays away", listOf("%1"), reading(inbox("%1" to "done", "%2" to "done"), seen.without(listOf(pane("%1"))), *panes).names())
        assertEquals("another end of hers was never put away", seen, seen.without(listOf(pane("%1", at = 200), pane("%2", at = null))))
        assertEquals(SeenEnds(), seen.without(panes.toList()))
    }

    @Test fun whoeverWaitsIsNeverHidden() {
        val panes = arrayOf(pane("%1"), pane("%2"))
        val seen = SeenEnds().with(panes.toList(), hive(*panes))
        for (report in listOf(inbox("%1" to "blocked", "%2" to "turn failed"), inbox("%1" to "done", "%2" to "done", more = ""","needs_review":true"""))) {
            assertEquals("the number and the list are the same", 2 to listOf("%1", "%2"), report.waiting to report.calls.map { it.id })
            val now = reading(report, seen, *panes)
            assertEquals("they stand above the news", emptyList<String>(), now.names())
            assertEquals("and no swipe takes them away", listOf(null, null), report.items.map(now::end))
        }
    }

    /** An older host, a program without a record, an agent whose process is not certain, one that works, and one of whom the list of the agents says nothing. */
    @Test fun withoutATimeNothingIsMarkedAndTheRowStays() {
        val report = inbox("%1" to "done")
        for (other in listOf(pane("%1", at = null), pane("%1", process = null), pane("%1", Pane.State.WORKING))) {
            assertFalse(SeenEnds.canMark(other))
            val seen = SeenEnds().with(listOf(other), hive(other))
            assertEquals(SeenEnds() to listOf("%1"), seen to reading(report, seen, other).names())
        }
        assertEquals(listOf("%1"), reading(report, SeenEnds()).names())
    }

    /** The two lists of one answer are read one after the other: she can be done in the one and something else in the other. */
    @Test fun onlyAnEndLeavesTheNews() {
        val panes = arrayOf(pane("%1"), pane("%2"), pane("%3"))
        val now = reading(inbox("%1" to "down", "%2" to "unsent input", "%3" to "a word of tomorrow"), SeenEnds().with(panes.toList(), hive(*panes)), *panes)
        assertEquals(listOf("%1", "%2", "%3"), now.names())
        assertTrue(now.inbox!!.items.all { now.end(it) == null })
    }

    @Test fun whoIsGoneLeavesTheBookAndWhoCannotBeReadStays() {
        val first = SeenEnds().with(listOf(pane("%1")), hive(pane("%1")))
        for (hole in listOf(emptyList(), hive(pane("%2"), hole = true))) assertTrue("she may be there all the same", first.with(listOf(pane("%2")), hole).holds(pane("%1")))
        val next = first.with(listOf(pane("%2")), hive(pane("%2")))
        assertEquals(false to true, next.holds(pane("%1")) to next.holds(pane("%2")))
    }

    @Test fun itIsReadAsItWasWritten() {
        val panes = listOf(pane("%1"), pane("%2", at = 1_797_800_362_651))
        val seen = SeenEnds().with(panes, hive(*panes.toTypedArray()))
        assertEquals(seen, SeenEnds.read(seen.written))
        for (damaged in listOf("", "{}", "[1]", """[["p%1","1.1"]]""", """[["p%1","1.1","soon"]]""", seen.written.dropLast(3))) assertEquals(damaged, SeenEnds(), SeenEnds.read(damaged))
    }

    @Test fun howLongAgoIsByTheComputersOwnClock() {
        val report = inbox("%1" to "done", "%2" to "idle")
        fun since(at: Long, of: Inbox = report) = reading(of, SeenEnds(), pane("%1", at = at), pane("%2", Pane.State.IDLE)).let { now -> of.items.map(now::sinceDone) }
        assertEquals(listOf(5000L, null), since(100))
        assertEquals("never a time to come: the clock was set back", listOf(null, null), since(9000))
        assertEquals("an older host does not say when", listOf(null, null), since(100, report.copy(capturedMs = null)))
    }

    /** The computer says no more than that nothing is new, and the reading is the same one: only its times go on. */
    @Test fun theAgesGoOnWhileNothingIsNew() {
        fun now(report: Inbox, agedMs: Long = 0) = HiveReading().read(hive(pane("%1")), 1, 1, report, agedMs)
        fun HiveReading.age() = age(inbox!!.items.single())
        for ((now, age) in listOf(now(inbox("%1" to "done")) to 5_000L, now(inbox("%1" to "done", more = ""","age_ms":180000""")) to 180_000L)) {
            assertEquals(age, now.age())
            assertSame(now, now.again(7, 8, agedMs = 3_000))
            assertEquals(age + 3_000, now.age())
            assertEquals(7L to 8L, now.readAtMs to now.beganMs)
        }
        assertEquals("a new reading can begin with lists of before", 8_000L, now(inbox("%1" to "done"), agedMs = 3_000).age())
    }

    @Test fun aComputerThatWasSilentIsThereAgainWithNothingNew() {
        val now = HiveReading().read(hive(pane("%1")), 1)
        val again = now.lost().again(2)
        assertEquals(listOf(HiveReading.Link.LIVE, 2L), listOf(again.link, again.readAtMs))
        assertSame(now.sessions, again.sessions)
        val story = HiveStory().read(now.sessions, 1).lostTheComputer()
        assertTrue(story.again(now.sessions, 2).answers)
    }

    /** The dot in the hive says "not seen yet". It never says so of an end that the list calls seen. */
    @Test fun theHiveSaysTheSameAsTheList() {
        val seen = SeenEnds().with(listOf(pane("%1")), hive(pane("%1")))
        val now = reading(inbox("%1" to "done", "%2" to "done"), seen, pane("%1"), pane("%2"))
        assertEquals(listOf(false, true), listOf(pane("%1"), pane("%2")).map(now::isUnseen))
        assertTrue(now.isUnseen(pane("%1", at = 200)))
        assertFalse("nor of one that KOVAN calls seen", now.isUnseen(pane("%2", attention = false)))
    }

    /** What was seen outlives a computer that is silent or has the phone off its list, and every new reading. */
    @Test fun theReadingsComeAndGoAndTheBookStays() {
        val seen = SeenEnds().with(listOf(pane("%1")), hive(pane("%1")))
        val now = reading(inbox("%1" to "done"), seen, pane("%1"))
        for (next in listOf(now.lost(), now.off(), now.off().read(hive(pane("%1")), 2))) assertEquals(seen, next.seen)
        assertNull("nothing of a hive is shown then", now.off().inbox)
    }

    /** A key in her terminal is let through only while the reading is of now. One that brought nothing new says how it is now as well. */
    @Test fun nothingNewIsAReadingOfNow() {
        val first = HiveReading().read(hive(pane("%1")), 1, beganMs = 1_000)
        assertTrue(first.isOfNow(1_000 + HiveReading.OF_NOW_MS))
        assertFalse(first.isOfNow(1_001 + HiveReading.OF_NOW_MS))
        val next = first.again(2, beganMs = 4_000)
        assertTrue(next.isOfNow(1_001 + HiveReading.OF_NOW_MS))
        assertFalse("and it grows old as every other one", next.isOfNow(4_001 + HiveReading.OF_NOW_MS))
        assertFalse("nobody answers", next.lost().isOfNow(4_000))
        assertFalse("nobody can say when it was asked for", first.again(3).isOfNow(4_000))
    }
}
