package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.talk.TalkRead
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What is known of the computers that are not open, and when it is forgotten. */
@RunWith(RobolectricTestRunner::class)
class OtherComputersTest {
    private val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("agents.json").readText()).getJSONObject("reply")
    private val all = Session.all(Reply.read(200, reply.getJSONObject("body").toString().toByteArray()))
    private fun hive(state: Pane.State) = all.map { s -> s.copy(panes = s.panes.filter { it.id == "%0" }.map { it.copy(state = state) }) }
    private fun one(n: Int, key: String = "key-$n") = PairedComputer(listOf(Address("192.168.0.$n", 8765)), "%064x".format(n), "0123456789abcdef", "computer $n", key)

    private inner class Line(val key: String) : OtherComputers.Line {
        var asked = 0
        var isClosed = false
        var hasForgotten = false
        override fun forgets() { hasForgotten = true }
        override suspend fun look(): Computer.Look { asked++; return Computer.Look(answers.getValue(key)(), inboxes.getOrDefault(key, Inbox(emptyList(), emptyList(), true))) }
        override suspend fun talk(agent: AgentId) = TalkRead.NoTalk
        override fun close() { isClosed = true }
    }
    private val lines = mutableListOf<Line>()
    private val answers = mutableMapOf<String, suspend () -> List<Session>>()
    /** What waits there for the person. Where nothing else is said: nothing, and that is certain. */
    private val inboxes = mutableMapOf<String, Inbox?>()
    private var now = 1_000_000L
    private val others = OtherComputers({ now }) { one -> Line(one.key).also { lines += it } }

    @Test fun eachSaysWhetherSomebodyWaitsAndNoMore() = runTest {
        answers["key-1"] = { hive(Pane.State.BLOCKED) }
        answers["key-2"] = { hive(Pane.State.WORKING) }
        answers["key-3"] = { throw NoAnswer(NoAnswer.Why.LINE) }
        answers["key-4"] = { throw NoAnswer(NoAnswer.Why.WRONG_COMPUTER) }
        answers["key-5"] = { throw NoSignature(NoSignature.Why.LOST) }
        answers["key-6"] = { throw NoSignature(NoSignature.Why.AWAY) }
        others.look((1..6).map(::one))
        assertEquals(mapOf(1 to Glance.Answers(1), 2 to Glance.Answers(0), 3 to Glance.Silent, 4 to Glance.Unclear, 5 to Glance.Unclear).mapKeys { one(it.key).id }, others.glances)
        assertTrue(others.somebodyWaits)
        answers["key-1"] = { hive(Pane.State.WORKING) }
        others.look((1..6).map(::one))
        assertFalse(others.somebodyWaits)
        assertEquals("one line for each, and it stays", 6, lines.size)
    }

    /** The page of what they said needs to know whether an answer is older than itself. Nothing of it stays here. */
    @Test fun eachAnswerIsPassedOnWithTheMomentInWhichItWasAskedFor() = runTest {
        val told = mutableListOf<Triple<String, Pair<Glance, Int?>, Long>>()
        others.told = { pairing, glance, sessions, beganMs -> told += Triple(pairing, glance to sessions?.size, beganMs) }
        val answer = CompletableDeferred<Unit>()
        answers["key-1"] = { answer.await(); hive(Pane.State.DONE) }
        answers["key-2"] = { throw NoAnswer(NoAnswer.Why.LINE) }
        answers["key-3"] = { throw NoAnswer(NoAnswer.Why.WRONG_COMPUTER) }
        answers["key-4"] = { throw NoSignature(NoSignature.Why.AWAY) }
        launch { others.look((1..4).map(::one)) }
        runCurrent()
        now += 5_000
        answer.complete(Unit)
        runCurrent()
        assertEquals("nobody was asked behind a dark glass", setOf(Triple("key-1", Glance.Answers(0) to all.size, 1_000_000L), Triple("key-2", Glance.Silent to null, 1_000_000L), Triple("key-3", Glance.Unclear to null, 1_000_000L)), told.toSet())
        val her = AgentId("p", "1.1")
        assertEquals(listOf<TalkRead?>(TalkRead.NoTalk, null), listOf("key-1", "key-9").map { others.talk(it, her) })
    }

    /** A silent one takes its time, and the page of what they said asks the others again meanwhile. */
    @Test fun oneCanBeAskedAloneAndAllForgetTogether() = runTest {
        for (n in 1..2) answers["key-$n"] = { hive(Pane.State.WORKING) }
        others.look((1..2).map(::one))
        others.look((1..2).map(::one), only = "key-2")
        assertEquals(mapOf("key-1" to 1, "key-2" to 2), lines.associate { it.key to it.asked })
        assertTrue(lines.none { it.hasForgotten })
        others.forgets()
        assertTrue(lines.all { it.hasForgotten })
    }

    /** Else an alert that was touched is called over while she still waits there. */
    @Test fun aSessionThatCouldNotBeReadIsNotNobody() = runTest {
        answers["key-1"] = { listOf(Session("s", "s", emptyList(), isUnavailable = true)) }
        answers["key-2"] = { hive(Pane.State.UNKNOWN) }
        answers["key-3"] = { hive(Pane.State.BLOCKED) + Session("s", "s", emptyList(), isUnavailable = true) }
        others.look((1..3).map(::one))
        assertEquals(mapOf(1 to Glance.Answers(0, isWhole = false, isOnPages = false), 2 to Glance.Answers(0, isWhole = false, isOnPages = false), 3 to Glance.Answers(1, isWhole = false, isOnPages = false)).mapKeys { one(it.key).id }, others.glances)
    }

    /** Unknown, and read all the same: one waits, and the other one rests. */
    @Test fun aFailedTurnIsCountedThereAndADraftIsNot() = runTest {
        fun says(detail: String) = hive(Pane.State.UNKNOWN).map { s -> s.copy(panes = s.panes.map { it.copy(detail = detail) }) }
        answers["key-1"] = { says("last_turn_failed") }
        answers["key-2"] = { says("composer_has_text") }
        others.look((1..2).map(::one))
        assertEquals(mapOf(one(1).id to Glance.Answers(1, failed = 1), one(2).id to Glance.Answers(0)), others.glances)
        assertTrue(others.somebodyWaits)
    }

    /** One that takes its time holds nobody up, and is not asked a second time meanwhile. */
    @Test fun theSlowOneIsAskedOnce() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers["key-1"] = { slow.await(); hive(Pane.State.BLOCKED) }
        answers["key-2"] = { hive(Pane.State.WORKING) }
        val both = listOf(one(1), one(2))
        launch { others.look(both) }
        launch { others.look(both) }
        runCurrent()
        assertEquals(setOf(one(2).id), others.glances.keys)
        assertEquals(1, lines.single { it.key == "key-1" }.asked)
        slow.complete(Unit)
        runCurrent()
        assertTrue(others.somebodyWaits)
    }

    /** Whoever asks while the same question is on its way gets its answer, and not the one of before. */
    @Test fun aSecondLookWaitsForTheAnswerOfTheFirst() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers["key-1"] = { hive(Pane.State.WORKING) }
        others.look(listOf(one(1)))
        answers["key-1"] = { slow.await(); hive(Pane.State.BLOCKED) }
        launch { others.look(listOf(one(1))) }
        var seen: Glance? = null
        launch { others.look(listOf(one(1))); seen = others.glances[one(1).id] }
        runCurrent()
        assertEquals(null, seen)
        slow.complete(Unit)
        runCurrent()
        assertEquals(Glance.Answers(1), seen)
        assertEquals(2, lines.single().asked)
    }

    @Test fun whoIsOpenedOrPairedAnewIsForgottenAtOnce() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers["key-1"] = { hive(Pane.State.BLOCKED) }
        answers["key-2"] = { slow.await(); hive(Pane.State.BLOCKED) }
        val hers = ProjectWord("TTNCqQHpNMHIhg7HbzFdgg", "main", true)
        launch { others.look(listOf(one(1), one(2))) }
        runCurrent()
        assertTrue(others.somebodyWaits)
        assertEquals(1, others.same(hers).size)
        others.are(listOf(one(2, "anew")))
        assertEquals(emptyMap<String, Glance>(), others.glances)
        assertEquals(listOf(true, true, false), lines.map { it.isClosed })
        slow.complete(Unit)
        runCurrent()
        assertEquals("an answer to the old pairing says nothing about the new one", emptyMap<String, Glance>(), others.glances)
        assertEquals("nor about its projects", emptyList<SameProject>(), others.same(hers))
    }

    private fun there(vararg numbers: Int) = numbers.map { others.there(one(it).id) }

    /** Whoever has only finished there waits for nothing, and the round does not go there for her. */
    @Test fun whoHasOnlyFinishedThereDoesNotWait() = runTest {
        answers["key-1"] = { hive(Pane.State.DONE) }
        inboxes["key-1"] = Inbox(listOf(Inbox.Item("pane", "done", "demo", "%0", null, null, null, false, null, null)), emptyList(), true)
        others.look(listOf(one(1)))
        assertEquals(listOf(There.Nobody), there(1))
    }

    /** Silence, and a session that cannot be read, are never called nobody. */
    @Test fun whoWaitsThereAsFarAsItIsKnown() = runTest {
        val unread = Session("s", "s", emptyList(), isUnavailable = true)
        answers["key-1"] = { hive(Pane.State.BLOCKED) }
        answers["key-2"] = { hive(Pane.State.BLOCKED) + unread }
        answers["key-3"] = { hive(Pane.State.WORKING) }
        answers["key-4"] = { hive(Pane.State.WORKING) + unread }
        answers["key-5"] = { throw NoAnswer(NoAnswer.Why.LINE) }
        answers["key-6"] = { throw NoAnswer(NoAnswer.Why.WRONG_COMPUTER) }
        answers["key-7"] = { throw NoSignature(NoSignature.Why.AWAY) }
        assertEquals("nobody was asked yet", listOf(There.Unknown), there(1))
        others.look((1..7).map(::one))
        assertEquals(listOf(There.Some(1, true), There.Some(1, false), There.Nobody, There.Perhaps, There.Silent, There.Unclear, There.Unknown), there(1, 2, 3, 4, 5, 6, 7))
        others.are((2..7).map(::one))
        assertEquals("it is open now", listOf(There.Unknown), there(1))
    }

    /** They stand in the Inbox alone. Whoever goes through all computers is told so, and the page of the computers counts agents as before. */
    @Test fun aHandoffThatWaitsThereIsNotNobody() = runTest {
        fun waits(kind: String, id: String = "%0", needsReview: Boolean = false) = Inbox(listOf(Inbox.Item(kind, "blocked", all.first().name, id, null, null, 1, needsReview, null, null)), emptyList(), true)
        for (n in 1..6) answers["key-$n"] = { hive(if (n == 6) Pane.State.BLOCKED else Pane.State.WORKING) }
        inboxes["key-2"] = waits("handoff")
        inboxes["key-3"] = waits("pane", needsReview = true)
        inboxes["key-4"] = null
        inboxes["key-5"] = Inbox(emptyList(), emptyList(), false)
        inboxes["key-6"] = waits("pane")
        others.look((1..6).map(::one))
        assertEquals(listOf(There.Nobody, There.Perhaps, There.Perhaps, There.Perhaps, There.Perhaps, There.Some(1, true)), there(1, 2, 3, 4, 5, 6))
        assertEquals("her own call is on her page", Glance.Answers(1), others.glances[one(6).id])
        assertEquals("a handoff is no agent", Glance.Answers(0, isOnPages = false), others.glances[one(2).id])
        inboxes["key-2"] = Inbox(emptyList(), emptyList(), true)
        others.look((1..6).map(::one))
        assertEquals("somebody has taken it", listOf(There.Nobody), there(2))
    }

    /** An error that the person has looked at stands there for hours, and a question is something else. */
    @Test fun howManyHaveFailedIsKnownToo() = runTest {
        answers["key-1"] = { hive(Pane.State.BLOCKED) + hive(Pane.State.UNKNOWN).map { one -> one.copy(panes = one.panes.map { it.copy(detail = "last_turn_failed") }) } }
        others.look(listOf(one(1)))
        assertEquals(listOf(There.Some(2, true, failed = 1)), there(1))
    }

    /** The phone comes out of a pocket with the number of an hour ago. That nobody waits, or that a computer is silent, was an hour ago as well. */
    @Test fun anOldNumberIsNone() = runTest {
        answers["key-1"] = { hive(Pane.State.BLOCKED) }
        answers["key-2"] = { hive(Pane.State.WORKING) }
        answers["key-3"] = { throw NoAnswer(NoAnswer.Why.LINE) }
        val all = (1..3).map(::one)
        others.look(all)
        now += OtherComputers.FRESH_MS
        assertEquals(listOf(There.Some(1, true), There.Nobody, There.Silent), there(1, 2, 3))
        now += 1
        assertEquals(List(3) { There.Unknown }, there(1, 2, 3))
        assertEquals("the list says it as before", Glance.Answers(1), others.glances[one(1).id])
        // Behind a lock nothing is asked, so what is there grows no younger.
        answers["key-1"] = { throw NoSignature(NoSignature.Why.AWAY) }
        others.look(all)
        assertEquals(listOf(There.Unknown, There.Nobody, There.Silent), there(1, 2, 3))
    }

    /** She begins to wait while the answer is on its way. Whoever wants to know how it stands now needs an answer that was asked for from now on. */
    @Test fun anAnswerIsOfTheMomentInWhichItWasAskedFor() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers["key-1"] = { slow.await(); hive(Pane.State.WORKING) }
        launch { others.look(listOf(one(1))) }
        runCurrent()
        now += 5_000
        val since = now
        slow.complete(Unit)
        runCurrent()
        assertEquals("it has answered", There.Nobody, others.there(one(1).id))
        assertEquals("but to what was asked before", There.Unknown, others.there(one(1).id, since))
        others.look(listOf(one(1)))
        assertEquals(There.Nobody, others.there(one(1).id, since))
    }

    private val garden = "g".repeat(22)
    private val letters = "l".repeat(22)
    private val mine = ProjectWord(garden, "main", true)
    /** One agent in each of these projects. */
    private fun at(vararg words: ProjectWord?) = all.map { s -> s.copy(panes = words.map { word -> s.panes.first { it.id == "%0" }.let { it.copy(reach = it.reach!!.copy(project = word)) } }) }

    @Test fun theSameProjectOnAnotherComputer() = runTest {
        val (a, b) = one(1) to one(2)
        answers["key-1"] = { at(ProjectWord(garden, "main", false), ProjectWord(letters, "main", true), null) }
        answers["key-2"] = { at(ProjectWord(garden, "bees", true), ProjectWord(garden, "main", true)) }
        assertEquals("nobody was asked yet", emptyList<SameProject>(), others.same(mine))
        others.look(listOf(a, b))
        assertEquals("what matters most stands first", listOf(SameProject(b.id, "main", true, true), SameProject(a.id, "main", true, false)), others.same(mine))
        assertEquals(listOf(SameProject(a.id, "main", false, false), SameProject(b.id, "bees", false, false)), others.same(mine.copy(branch = "third")))
        assertEquals("nobody can tell", listOf(false, false), others.same(mine.copy(isOpen = null)).map { it.areBothOpen })
        assertEquals("another project", listOf(SameProject(a.id, "main", true, true)), others.same(mine.copy(same = letters)))
        assertEquals(emptyList<SameProject>(), others.same(null))
        answers["key-1"] = { at(ProjectWord(garden, null, true)) }
        others.look(listOf(a))
        assertEquals("no branch is not the same branch", listOf(SameProject(a.id, null, false, false)), others.same(mine.copy(branch = null)))
        answers["key-1"] = { at(ProjectWord(garden, "main", null)) }
        others.look(listOf(a))
        assertEquals("the other one cannot tell", listOf(SameProject(a.id, "main", true, false)), others.same(mine))
    }

    /** What is known says something for ninety seconds, and nothing when it is certain that it holds no more. */
    @Test fun aWordOfAProjectGrowsOld() = runTest {
        val both = listOf(one(1), one(2))
        fun where() = others.same(mine).map { it.computer }
        for (key in listOf("key-1", "key-2")) answers[key] = { at(mine) }
        others.look(both)
        assertEquals(both.map { it.id }, where())
        now += 90_000
        assertEquals(2, where().size)
        now += 1
        assertEquals("an old word says nothing", emptyList<String>(), where())
        others.look(both)
        answers["key-2"] = { throw NoAnswer(NoAnswer.Why.LINE) }
        now += 30_000
        others.look(both)
        assertEquals("silent for a moment", 2, where().size)
        now += 61_000
        others.look(both)
        assertEquals("and for too long", listOf(one(1).id), where())
        answers["key-1"] = { throw NoAnswer(NoAnswer.Why.WRONG_COMPUTER) }
        others.look(both)
        assertEquals("it does not know this phone any more", emptyList<String>(), where())
        answers["key-1"] = { at(mine) }
        others.look(both)
        assertEquals(1, where().size)
        answers["key-1"] = { at(null) }
        others.look(both)
        assertEquals("she has gone to something else", emptyList<String>(), where())
        answers["key-1"] = { at(mine) }
        others.look(both)
        others.are(listOf(one(2)))
        assertEquals("opened or taken off, and its words with it", emptyList<String>(), where())
    }
}
