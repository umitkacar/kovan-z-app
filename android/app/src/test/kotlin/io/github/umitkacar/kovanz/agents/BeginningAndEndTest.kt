package io.github.umitkacar.kovanz.agents

import io.github.umitkacar.kovanz.agents.Beginning.Phase
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Task
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The two pages that start and end an agent, against a computer whose words are written down before: the cases of BeginningAndEndTests of the iPhone app. */
@RunWith(RobolectricTestRunner::class)
class BeginningAndEndTest {
    private class Desk(asks: Boolean? = true) : AgentWay {
        var folders = listOf(folder("garden", asks), folder("shelf", true))
        var read: FoldersRead? = null
        var starts = mutableListOf<BeginResult>()
        var ends = mutableListOf<CloseResult>()
        val began = mutableListOf<Pair<String, UUID>>()
        val closed = mutableListOf<Pair<String, UUID>>()
        var hold: CompletableDeferred<Unit>? = null
        fun set(asks: Boolean?) { folders = listOf(folder("garden", asks)) + folders.drop(1) }
        override suspend fun folders() = read ?: FoldersRead.Page(folders)
        override suspend fun begin(project: String, id: UUID): BeginResult { began += project to id; hold?.await(); return starts.removeFirstOrNull() ?: BeginResult.NoAnswer }
        override suspend fun close(agent: AgentId, seen: String, id: UUID): CloseResult { closed += seen to id; hold?.await(); return ends.removeFirstOrNull() ?: CloseResult.NO_ANSWER }
        companion object { fun folder(name: String, asks: Boolean?) = Project(name, name, "~/$name", 0, null, asks) }
    }
    private val id = AgentId("1.2.3", "70.99")
    private val her = Task.Agent("kovan-garden", id)
    private val began = BeginResult.Began(her)
    private val unnamed = BeginResult.Began(null)
    private fun page(desk: Desk) = Beginning(desk, pauseMs = 0)

    // A new one.

    @Test fun oneTapStartsHerWhereSheAsks() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        desk.starts += began
        page.look("gone long ago")
        assertEquals("the folder of the last time is gone: the first one", Phase.Ready to "garden", page.phase to page.chosen)
        page.start()
        assertEquals(Phase.Began(her), page.phase)
        page.start()
        page.choose("shelf")
        page.look(null)
        assertEquals("a second tap starts nobody", listOf("garden"), desk.began.map { it.first })
        assertEquals(Phase.Began(her), page.phase)
    }

    @Test fun whereSheWouldNotAskTheFirstTapOnlySaysSo() = runBlocking {
        for (asks in listOf(false, null)) {
            val desk = Desk(asks)
            val page = page(desk)
            desk.starts += began
            page.look(null)
            page.start()
            assertEquals(Phase.Warns to 0, page.phase to desk.began.size)
            page.start()
            assertEquals(Phase.Began(her) to 1, page.phase to desk.began.size)
        }
    }

    @Test fun aYesCountsForTheWordThatStoodThere() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.set(null)
        page.start()
        assertEquals("the glass said that she asks, the computer says it no more", Phase.Warns, page.phase)
        assertNull(page.target!!.asks)
        desk.set(false)
        page.start()
        assertEquals("the yes was for another word", Phase.Warns, page.phase)
        page.choose("shelf")
        page.choose("garden")
        assertEquals("another choice takes the yes back", Phase.Ready, page.phase)
        page.start()
        assertEquals(Phase.Warns to 0, page.phase to desk.began.size)
    }

    @Test fun aFolderThatHasGoneStartsNobodyElsewhere() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.folders = desk.folders.drop(1)
        page.start()
        assertEquals(Phase.Failed(BeginResult.NoProject), page.phase)
        assertNull(page.target)
        assertEquals(0, desk.began.size)
    }

    @Test fun aLostAnswerNeverStartsTwo() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.starts += listOf(BeginResult.NoAnswer, BeginResult.NoAnswer, BeginResult.NoAnswer, BeginResult.NotAllowed, BeginResult.Clock, began)
        page.start()
        assertEquals(Phase.Unsure, page.phase)
        page.start()
        assertEquals("a refusal at the door says nothing about the try before", Phase.Began(her), page.phase)
        assertEquals(1 to 6, desk.began.map { it.second }.toSet().size to desk.began.size)
    }

    @Test fun whoeverCouldNotBeNamedIsAskedForWithTheSameId() = runBlocking {
        for ((words, end) in listOf(listOf(unnamed, began) to her, listOf(unnamed, BeginResult.NoAnswer, BeginResult.NoAnswer) to null, listOf(unnamed, unnamed, unnamed) to null)) {
            val desk = Desk()
            val page = page(desk)
            page.look(null)
            desk.starts += words
            page.start()
            assertEquals("she runs, and that is not taken back", Phase.Began(end), page.phase)
            assertEquals(1 to words.size, desk.began.map { it.second }.toSet().size to desk.began.size)
        }
    }

    @Test fun anotherFolderIsAnotherStart() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.starts += listOf(BeginResult.TooMany, began)
        page.start()
        assertEquals(Phase.Failed(BeginResult.TooMany), page.phase)
        page.choose("shelf")
        page.start()
        assertEquals(listOf("garden", "shelf"), desk.began.map { it.first })
        assertNotEquals(desk.began[0].second, desk.began[1].second)
    }

    @Test fun aComputerThatIsOldOrSilentSaysSo() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        desk.read = FoldersRead.OldHost
        page.look(null)
        assertEquals(Phase.OldHost, page.phase)
        desk.read = FoldersRead.Lost
        page.look(null)
        assertEquals(Phase.Silent, page.phase)
        desk.read = null
        page.look(null)
        desk.read = FoldersRead.Lost
        page.start()
        assertEquals("nothing was started: the folder could not be read anew", Phase.Failed(BeginResult.NoAnswer) to 0, page.phase to desk.began.size)
    }

    @Test fun tooLateMeansThatNobodyWasStarted() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.starts += listOf(BeginResult.Late, began)
        page.start()
        assertEquals(Phase.Failed(BeginResult.Late), page.phase)
        page.start()
        assertEquals(Phase.Began(her), page.phase)
        assertEquals("nothing was started under it, so it may be used again", 1, desk.began.map { it.second }.toSet().size)
        val doubt = page(desk)
        desk.starts += listOf(BeginResult.NoAnswer, BeginResult.Late, BeginResult.Late)
        doubt.look(null)
        doubt.start()
        assertEquals("it is said about the second try, and the first may have started her", Phase.Unsure, doubt.phase)
    }

    /** Leaving is not taking back, and nobody is led to an agent when they no longer stand before the page. */
    @Test fun whoLeavesIsNotCalledBack() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.enter(null)
        page.choose("shelf")
        page.enter(null)
        assertEquals("the phone was turned", "shelf", page.chosen)
        desk.hold = CompletableDeferred()
        desk.starts += began
        val work = launch { page.start() }
        while (desk.began.isEmpty()) yield()
        page.leave()
        assertEquals(Phase.Sending, page.phase)
        desk.hold!!.complete(Unit)
        work.join()
        assertEquals("she runs, and the hive shows her", Phase.Looking, page.phase)
        page.enter("garden")
        assertEquals(Phase.Ready to "garden", page.phase to page.chosen)
        // Back before the word came: then the page leads to her.
        desk.hold = CompletableDeferred()
        desk.starts += began
        val second = launch { page.start() }
        while (desk.began.size < 2) yield()
        page.leave()
        page.enter(null)
        desk.hold!!.complete(Unit)
        second.join()
        assertEquals(Phase.Began(her), page.phase)
    }

    @Test fun aStartThatWasBrokenOffKeepsItsId() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.hold = CompletableDeferred()
        val work = launch { page.start() }
        while (desk.began.isEmpty()) yield()
        work.cancelAndJoin()
        assertEquals(Phase.Unsure, page.phase)
        page.leave()
        page.enter(null)
        assertEquals("nobody is certain, and that stays said", Phase.Unsure, page.phase)
        desk.hold = null
        desk.starts += listOf(BeginResult.NotAllowed, began)
        page.start()
        assertEquals(Phase.Began(her), page.phase)
        assertEquals(1 to 3, desk.began.map { it.second }.toSet().size to desk.began.size)
    }

    // Her end.

    private var now = 10_000L
    private fun card(seen: String = "rests") = Ending({ now }, pauseMs = 0).also { it.ask(seen); now += Ending.SETTLING_MS }
    private suspend fun Ending.end(desk: Desk) = end(id, desk)

    @Test fun sheIsClosedAsThePersonSawHer() = runBlocking {
        val desk = Desk()
        val card = card("rests at 7")
        desk.ends += CloseResult.CLOSED
        card.show("rests at 7")
        assertTrue(card.end(desk))
        assertEquals(Ending.Phase.Over, card.phase)
        assertFalse(card.end(desk))
        assertEquals(listOf("rests at 7"), desk.closed.map { it.first })
    }

    /** Rest looks like rest: a question, a program behind her, and work that is over again have each another word. */
    @Test fun whenSomethingHappensTheButtonGoes() = runBlocking {
        for (then in listOf("asks at 8", "rests with a program at 8", "works at 8", "rests at 9", null)) {
            val desk = Desk()
            val card = card("rests at 7")
            card.show(then)
            assertEquals(Ending.Phase.MovedOn, card.phase)
            assertFalse(card.end(desk))
            card.show("rests at 7")
            assertEquals("it does not come back under the finger", Ending.Phase.MovedOn, card.phase)
            card.ask("rests at 9")
            assertEquals(Ending.Phase.Asks("rests at 9"), card.phase)
            assertEquals(0, desk.closed.size)
        }
        val desk = Desk()
        val card = card()
        desk.ends += CloseResult.MOVED_ON
        card.end(desk)
        assertEquals("the computer saw it first", Ending.Phase.MovedOn, card.phase)
    }

    @Test fun noWordCountsMoreThanWhatIsSeenAfterIt() = runBlocking {
        for ((word, phase) in listOf(CloseResult.CLOSED to Ending.Phase.Over, CloseResult.ENDED to Ending.Phase.Over, CloseResult.MOVED_ON to Ending.Phase.MovedOn)) {
            val desk = Desk()
            val card = card("rests at 7")
            val before = now
            desk.ends += word
            now += 1_000
            card.end(desk)
            card.show("rests at 7", before)
            assertEquals("that reading was under way before the word came", phase, card.phase)
            now += 2_000
            card.show("rests at 7", now)
            assertEquals("she stands there as she stood", Ending.Phase.Failed(if (word == CloseResult.MOVED_ON) CloseResult.LATE else CloseResult.UNCERTAIN), card.phase)
        }
        val desk = Desk()
        val card = card("rests at 7")
        desk.ends += CloseResult.MOVED_ON
        card.end(desk)
        now += 2_000
        card.show("asks at 8", now)
        assertEquals("she did begin something else", Ending.Phase.MovedOn, card.phase)
        card.ask("asks at 8")
        assertEquals(Ending.Phase.Asks("asks at 8"), card.phase)
    }

    @Test fun tooLateMeansThatNothingWasClosed() = runBlocking {
        val desk = Desk()
        val card = card()
        desk.ends += listOf(CloseResult.LATE, CloseResult.CLOSED)
        card.end(desk)
        assertEquals(Ending.Phase.Failed(CloseResult.LATE), card.phase)
        assertFalse("first the person looks again", card.end(desk))
        card.ask("rests")
        now += Ending.SETTLING_MS
        card.end(desk)
        assertEquals(Ending.Phase.Over, card.phase)
    }

    @Test fun aFingerOnItsWayDoesNotClose() = runBlocking {
        val desk = Desk()
        val card = Ending({ now }, pauseMs = 0)
        assertFalse("nobody has asked", card.end(desk))
        card.ask("rests")
        now += Ending.SETTLING_MS - 1
        assertFalse(card.end(desk))
        card.keep()
        now += 5_000
        assertFalse(card.end(desk))
        assertEquals(0, desk.closed.size)
    }

    @Test fun aLostAnswerIsAskedForWithTheSameId() = runBlocking {
        val desk = Desk()
        val card = card("t1")
        desk.ends += listOf(CloseResult.NO_ANSWER, CloseResult.NOT_POSSIBLE, CloseResult.CLOSED)
        card.end(desk)
        assertEquals(Ending.Phase.Over, card.phase)
        assertEquals(1 to 3, desk.closed.map { it.second }.toSet().size to desk.closed.size)
    }

    @Test fun nobodyEndsHerASecondTimeByForce() = runBlocking {
        for (word in listOf(CloseResult.UNCERTAIN, CloseResult.DRAFT, CloseResult.SCROLLED, CloseResult.UNCLEAR, CloseResult.CHANGED, CloseResult.CLOCK, CloseResult.NOT_POSSIBLE)) {
            val desk = Desk()
            val card = card()
            desk.ends += word
            card.end(desk)
            assertEquals(Ending.Phase.Failed(word), card.phase)
            now += 5_000
            assertFalse(card.end(desk))
            assertEquals(1, desk.closed.size)
        }
    }

    // What the computer says.

    private fun reply(status: Int, body: String) = Reply.read(status, """{"version":2,$body}""".toByteArray())

    @Test fun theWordsOfTheComputer() {
        fun no(status: Int, error: String, why: String? = null) = reply(status, """"error":"$error"${why?.let { ""","why":"$it"""" }.orEmpty()}""")
        for ((said, means) in listOf(
            no(409, "no_project") to BeginResult.NoProject, no(409, "too_many") to BeginResult.TooMany, no(409, "no_claude") to BeginResult.NoClaude, no(404, "not_found") to BeginResult.OldHost, no(401, "clock") to BeginResult.Clock,
            no(409, "not_ready", "late") to BeginResult.Late, no(409, "not_ready", "over") to BeginResult.Late, no(409, "not_ready", "a new word") to BeginResult.NotAllowed,
            no(409, "refused") to BeginResult.NotAllowed, no(400, "bad_request") to BeginResult.NotAllowed, no(401, "unauthorized") to BeginResult.NotAllowed,
            no(503, "busy") to BeginResult.NoAnswer, no(502, "kovan_failed") to BeginResult.NoAnswer, no(500, "tomorrow") to BeginResult.NoAnswer,
            reply(200, """"agent":null""") to unnamed, reply(200, """"agent":{"name":"x"}""") to BeginResult.NoAnswer,
        )) assertEquals("${said.status} ${said.body}", means, BeginResult.of(said))
        for ((said, means) in listOf(
            reply(200, """"result":"closed"""") to CloseResult.CLOSED, reply(200, """"result":"unknown"""") to CloseResult.UNCERTAIN, reply(200, """"done":true""") to CloseResult.NO_ANSWER,
            no(409, "agent_ended") to CloseResult.ENDED, no(409, "changed") to CloseResult.CHANGED, no(401, "clock") to CloseResult.CLOCK,
            no(409, "not_ready", "over") to CloseResult.MOVED_ON, no(409, "not_ready", "late") to CloseResult.LATE, no(409, "not_ready", "draft") to CloseResult.DRAFT,
            no(409, "not_ready", "scrolled") to CloseResult.SCROLLED, no(409, "not_ready", "unknown") to CloseResult.UNCLEAR, no(409, "not_ready", "split") to CloseResult.NOT_POSSIBLE, no(409, "not_ready") to CloseResult.NOT_POSSIBLE,
            no(409, "refused") to CloseResult.NOT_POSSIBLE, no(404, "not_found") to CloseResult.NOT_POSSIBLE,
            no(503, "busy") to CloseResult.NO_ANSWER, no(502, "kovan_failed") to CloseResult.NO_ANSWER, no(500, "tomorrow") to CloseResult.NO_ANSWER,
        )) assertEquals("${said.status} ${said.body}", means, CloseResult.of(said))
    }
}
