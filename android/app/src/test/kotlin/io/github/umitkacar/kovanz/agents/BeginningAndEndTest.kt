package io.github.umitkacar.kovanz.agents

import io.github.umitkacar.kovanz.agents.Beginning.Phase
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.outside.Moment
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
        val taps = mutableListOf<Tap>()
        var onFolders: () -> Unit = {}
        var onClose: () -> Unit = {}
        var hold: CompletableDeferred<Unit>? = null
        fun set(asks: Boolean?) { folders = listOf(folder("garden", asks)) + folders.drop(1) }
        var holdFolders: CompletableDeferred<Unit>? = null
        var isReading = false
        override suspend fun folders(): FoldersRead { onFolders(); holdFolders?.let { isReading = true; it.await() }; return read ?: FoldersRead.Page(folders) }
        override suspend fun begin(project: String, id: UUID, tap: Tap): BeginResult { began += project to id; taps += tap; hold?.await(); return starts.removeFirstOrNull() ?: BeginResult.NoAnswer }
        override suspend fun close(agent: AgentId, seen: String, id: UUID, tap: Tap): CloseResult { closed += seen to id; taps += tap; onClose(); hold?.await(); return ends.removeFirstOrNull() ?: CloseResult.NO_ANSWER }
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

    /** The folders are read between the tap and the call, and that can take its time. */
    @Test fun aStartCountsFromTheTapAndNotFromTheFolders() = runBlocking {
        val desk = Desk()
        var now = 5_000L
        val page = Beginning(desk, pauseMs = 0, nowMs = { now })
        page.look(null)
        desk.onFolders = { now += 40_000 }
        page.start()
        assertEquals(List(Beginning.TRIES) { Tap(5_000) }, desk.taps)
        assertEquals("nobody knows whether she started", Phase.Unsure, page.phase)
        desk.taps.clear()
        page.start()
        assertEquals("another tap is one of its own", Tap(45_000), desk.taps.first())
    }

    @Test fun anEndCountsFromItsTap() = runBlocking {
        val desk = Desk()
        var now = 5_000L
        val ending = Ending({ now }, pauseMs = 0)
        ending.ask("m")
        now += Ending.SETTLING_MS
        desk.onClose = { now += 20_000 }
        ending.end(id, desk)
        assertEquals(List(Ending.TRIES) { Tap(5_000 + Ending.SETTLING_MS) }, desk.taps)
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

    @Test fun aDoubtOutlivesANewLookAndAnotherFolder() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        page.start()
        assertEquals(Phase.Unsure, page.phase)
        for (read in listOf(null, FoldersRead.Lost, FoldersRead.Unsigned, null)) {
            desk.read = read
            page.look(page.chosen)
            assertEquals("the folders were read, and nobody knows more of her: $read", Phase.Unsure, page.phase)
        }
        page.choose("shelf")
        assertEquals("there nothing was started", Phase.Ready, page.phase)
        page.choose("garden")
        assertEquals(Phase.Unsure, page.phase)
        desk.starts += began
        page.start()
        assertEquals(Phase.Began(her), page.phase)
        assertEquals("one wish, one agent", 1, desk.began.map { it.second }.toSet().size)
        page.leave()
        page.enter("garden")
        assertEquals("the computer has spoken, and the doubt is over", Phase.Ready, page.phase)
    }

    /** Whoever starts one elsewhere meanwhile would else start a second one in the first folder. */
    @Test fun aStartElsewhereDoesNotForgetTheDoubt() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        page.start()
        page.choose("shelf")
        desk.starts += began
        page.start()
        assertEquals(Phase.Began(her), page.phase)
        page.leave()
        page.enter("garden")
        assertEquals(Phase.Unsure, page.phase)
        desk.starts += began
        page.start()
        assertEquals("one id for each folder", listOf("garden" to 1, "shelf" to 1), desk.began.groupBy({ it.first }, { it.second }).map { (folder, ids) -> folder to ids.toSet().size })
    }

    /** The computer has said that nobody was started, and a new look does not make a doubt of it again. */
    @Test fun aCertainNoEndsTheDoubt() = runBlocking {
        for (no in listOf(BeginResult.TooMany, BeginResult.NoProject, BeginResult.NoClaude)) {
            val desk = Desk()
            val page = page(desk)
            page.look(null)
            desk.starts += listOf(BeginResult.NoAnswer, no, BeginResult.Clock)
            page.start()
            assertEquals(Phase.Failed(no), page.phase)
            page.look(page.chosen)
            assertEquals("$no", Phase.Ready, page.phase)
            page.start()
            assertEquals("about this try alone, and there is no other one in doubt", Phase.Failed(BeginResult.Clock), page.phase)
        }
    }

    @Test fun whatAnotherFolderSaidIsNotAboutThisOne() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        page.start()
        page.choose("shelf")
        desk.starts += BeginResult.TooMany
        page.start()
        assertEquals(Phase.Failed(BeginResult.TooMany), page.phase)
        page.choose("garden")
        assertEquals(Phase.Unsure, page.phase)
    }

    // A doubt after the page, and after the app.

    private val note = StartsNote()
    private var moment = Moment(1_000_000_000_000, 500_000, 7)
    private fun waits(ms: Long) { moment = moment.copy(wallMs = moment.wallMs + ms, ticksMs = moment.ticksMs + ms) }
    /** The page after the app was started anew: of the last one only the [note] is left. */
    private fun anew(desk: Desk) = Beginning(desk, Beginnings(note) { moment }, pauseMs = 0)

    @Test fun aDoubtOutlivesTheApp() = runBlocking {
        val desk = Desk(asks = null)
        val page = anew(desk)
        page.look(null)
        repeat(2) { page.start() }
        assertEquals(Phase.Unsure, page.phase)
        waits(Beginnings.DOUBT_MS - 1)
        val again = anew(desk)
        again.enter("garden")
        assertEquals("the person reads it before the next tap", Phase.Unsure, again.phase)
        desk.starts += listOf(BeginResult.Clock, BeginResult.NoAnswer, BeginResult.NoAnswer, began)
        again.start()
        assertEquals("a refusal at the door says nothing about the try before the end of the app", Phase.Unsure, again.phase)
        again.start()
        assertEquals(Phase.Began(her), again.phase)
        assertEquals("one wish, one agent", 1, desk.began.map { it.second }.toSet().size)
        val next = anew(desk)
        next.enter("garden")
        assertEquals("she has begun: the next one is another wish", Phase.Ready to null, next.phase to note.written)
    }

    /** The computer gives the same agent for the same id. Hours later that is one who has ended, not a new one. */
    @Test fun anOldDoubtIsNotForThePageThatOpens() = runBlocking {
        val desk = Desk()
        val page = anew(desk)
        page.enter(null)
        page.start()
        waits(Beginnings.DOUBT_MS)
        page.look(page.chosen)
        page.enter(null)
        assertEquals("under an open page the id stays, also when the phone is turned", Phase.Unsure, page.phase)
        page.leave()
        page.enter("garden")
        assertEquals(Phase.Ready, page.phase)
        page.start()
        assertEquals(2, desk.began.map { it.second }.toSet().size)
        waits(Beginnings.DOUBT_MS)
        val later = anew(desk)
        later.enter("garden")
        assertEquals("nor after the end of the app", Phase.Ready, later.phase)
    }

    @Test fun theAgeOfADoubtIsNotThatOfTheClockOnTheWall() = runBlocking {
        val day = 24 * 60 * 60_000L
        for ((then, isDoubt) in listOf(
            moment.copy(wallMs = moment.wallMs + day, ticksMs = moment.ticksMs + 1) to true,
            moment.copy(wallMs = moment.wallMs - day, ticksMs = moment.ticksMs + Beginnings.DOUBT_MS) to false,
            // The phone was started anew: only the wall can say it.
            Moment(moment.wallMs + 60_000, 20_000, 8) to true,
            Moment(moment.wallMs + day, 20_000, 8) to false,
            Moment(moment.wallMs - day, 20_000, 8) to false,
        )) {
            val before = moment
            val desk = Desk()
            note.written = null
            anew(desk).run { look(null); start() }
            moment = then
            val page = anew(desk)
            page.enter("garden")
            assertEquals("$then", if (isDoubt) Phase.Unsure else Phase.Ready, page.phase)
            moment = before
        }
    }

    @Test fun whoComesBackBeforeTheWordFindsTheDoubt() = runBlocking {
        val desk = Desk()
        val page = anew(desk)
        page.look(null)
        desk.hold = CompletableDeferred()
        val work = launch { page.start() }
        while (desk.began.isEmpty()) yield()
        val again = anew(desk)
        again.enter("garden")
        assertEquals("it is on its way, and nobody has the word yet", Phase.Unsure, again.phase)
        work.cancelAndJoin()
        assertEquals("the end of the page is no word either", Phase.Unsure, page.phase)
        desk.hold = null
        desk.starts += began
        again.start()
        assertEquals(1, desk.began.map { it.second }.toSet().size)
    }

    /** Two pages of one computer: the word comes to the older one, and the newer one has not heard it. */
    @Test fun aWordThatComesToTheOldPageStartsNoSecondOne() = runBlocking {
        for (asks in listOf(true, null)) {
            note.written = null
            val desk = Desk(asks)
            val old = anew(desk)
            old.look(null)
            if (asks == null) old.start()
            val hold = CompletableDeferred<Unit>()
            desk.hold = hold
            desk.starts += began
            val work = launch { old.start() }
            while (desk.began.isEmpty()) yield()
            val new = anew(desk)
            new.enter("garden")
            assertEquals(Phase.Unsure, new.phase)
            hold.complete(Unit)
            work.join()
            new.start()
            assertEquals("asks: $asks", Phase.Ready to 1, new.phase to desk.began.size)
        }
    }

    /** The other way round: the newer page was told that she began, and only then the older one gives up. */
    @Test fun aLateSilenceBringsNoOldStartBack() = runBlocking {
        val desk = Desk()
        val old = anew(desk)
        old.look(null)
        val hold = CompletableDeferred<Unit>()
        desk.hold = hold
        val work = launch { old.start() }
        while (desk.began.isEmpty()) yield()
        val new = anew(desk)
        new.enter("garden")
        desk.hold = null
        desk.starts += began
        new.start()
        assertEquals(Phase.Began(her), new.phase)
        hold.complete(Unit)
        work.join()
        assertNull("nothing of it is written down again", note.written)
        val next = anew(desk)
        next.enter("garden")
        next.start()
        assertEquals("the next wish is another one", 2, desk.began.map { it.second }.toSet().size)
    }

    /** A certain no is written down as well: it is no doubt after the end of the app. */
    @Test fun aCertainNoIsNoDoubtLater() = runBlocking {
        val desk = Desk()
        val page = anew(desk)
        page.look(null)
        desk.starts += BeginResult.TooMany
        page.start()
        val again = anew(desk)
        again.enter("garden")
        assertEquals(Phase.Ready, again.phase)
    }

    /** The phone is full. After the end of the app nobody would know of the start, and the page would offer a second one. */
    @Test fun aStartWhoseNumberCannotBeSavedIsNotAskedFor() = runBlocking {
        var isFull = true
        val full = object : StartsNote() { override suspend fun isKept() = !isFull }
        val desk = Desk()
        val page = Beginning(desk, Beginnings(full) { moment }, pauseMs = 0)
        page.look(null)
        page.start()
        assertEquals(Phase.Failed(BeginResult.NotKept) to emptyList<Any>(), page.phase to desk.began)
        page.look(page.chosen)
        assertEquals("nothing has left the phone, so nothing is in doubt", Phase.Ready to null, page.phase to full.written)
        isFull = false
        page.start()
        assertEquals("now it is asked for, and no answer comes", Phase.Unsure to Beginning.TRIES, page.phase to desk.began.size)
        isFull = true
        page.start()
        assertEquals("the doubt about the first one stays, and nobody is asked", Phase.Unsure to Beginning.TRIES, page.phase to desk.began.size)
        isFull = false
        desk.starts += began
        page.start()
        assertEquals("one wish, one agent", Phase.Began(her) to 1, page.phase to desk.began.map { it.second }.toSet().size)
    }

    @Test fun aNoteThatCannotBeReadIsAnEmptyOne() {
        for (damaged in listOf("", "{", "[1]", """[["garden","no id",true,true,1,2,3]]""", """[["garden"]]""")) {
            note.written = damaged
            val drafts = Beginnings(note) { moment }
            assertNull(damaged, drafts["garden"])
            val new = Beginnings.Draft(asks = null, isDoubtful = true)
            drafts["garden"] = new
            assertEquals(new, Beginnings(note) { moment }["garden"])
        }
    }

    @Test fun aDoubtIsNoYesForAnotherWord() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        page.start()
        val before = desk.began.size
        desk.set(false)
        page.look(page.chosen)
        page.start()
        assertEquals("the glass says now that she would not ask, and nobody has said yes to that", Phase.Warns to before, page.phase to desk.began.size)
        desk.starts += began
        page.start()
        assertEquals(Phase.Began(her), page.phase)
        assertEquals("the first one may run already: a new id would start a second", 1, desk.began.map { it.second }.toSet().size)
    }

    @Test fun whatWasBrokenOffBeforeItLeftIsNoDoubt() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.holdFolders = CompletableDeferred()
        val work = launch { page.start() }
        while (!desk.isReading) yield()
        work.cancelAndJoin()
        assertEquals("the folders were still being read", Phase.Ready to 0, page.phase to desk.began.size)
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

    @Test fun withoutASignatureNothingIsUncertain() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        desk.read = FoldersRead.Unsigned
        page.look(null)
        assertEquals(Phase.Unsigned, page.phase)
        desk.read = null
        page.look(null)
        desk.read = FoldersRead.Unsigned
        page.start()
        assertEquals("the folder is read first, and that is signed too", Phase.Failed(BeginResult.Unsigned) to 0, page.phase to desk.began.size)
        desk.read = null
        desk.starts += BeginResult.Unsigned
        page.start()
        assertEquals("another try at once meets the same", Phase.Failed(BeginResult.Unsigned) to 1, page.phase to desk.began.size)
        desk.starts += listOf(BeginResult.NoAnswer, BeginResult.Unsigned, BeginResult.NotReached)
        page.start()
        assertEquals("the first of these may have started her", Phase.Unsure, page.phase)
        desk.read = FoldersRead.Unsigned
        page.start()
        assertEquals("and that stays so", Phase.Unsure, page.phase)
    }

    @Test fun aComputerThatIsNotThereStartsNobody() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.starts += List(3) { BeginResult.NotReached }
        page.start()
        assertEquals(Phase.Failed(BeginResult.NotReached) to 3, page.phase to desk.began.size)
        desk.starts += listOf(BeginResult.NotReached, began)
        page.start()
        assertEquals(Phase.Began(her), page.phase)
    }

    @Test fun whoRunsIsNotTakenBackByALaterTry() = runBlocking {
        for (later in listOf(BeginResult.Unsigned, BeginResult.Clock, BeginResult.NotReached, BeginResult.KovanFailed)) {
            val desk = Desk()
            val page = page(desk)
            page.look(null)
            desk.starts += listOf(unnamed, later, later)
            page.start()
            assertEquals("$later", Phase.Began(null) to false, page.phase to page.kovanFailed)
        }
    }

    /** The computer spoke, KOVAN there did not. That is a doubt too, and the person has somewhere to look. */
    @Test fun whenKovanDoesNotSayItThePersonHasSomewhereToLook() = runBlocking {
        val desk = Desk()
        val page = page(desk)
        page.look(null)
        desk.starts += List(3) { BeginResult.KovanFailed }
        page.start()
        assertEquals(Phase.Unsure to true, page.phase to page.kovanFailed)
        desk.starts += listOf(BeginResult.KovanFailed, BeginResult.NoAnswer, BeginResult.NoAnswer)
        page.start()
        assertEquals("the last word counts", Phase.Unsure to false, page.phase to page.kovanFailed)
        desk.starts += listOf(BeginResult.KovanFailed, began)
        page.start()
        assertEquals(Phase.Began(her) to false, page.phase to page.kovanFailed)
        assertEquals("one agent in all", 1, desk.began.map { it.second }.toSet().size)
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

    @Test fun whatNeverLeftThePhoneClosedNobody() = runBlocking {
        for ((words, end) in listOf(
            listOf(CloseResult.UNSIGNED) to CloseResult.UNSIGNED, List(3) { CloseResult.NOT_REACHED } to CloseResult.NOT_REACHED, listOf(CloseResult.NOT_REACHED, CloseResult.UNSIGNED) to CloseResult.UNSIGNED,
            listOf(CloseResult.NO_ANSWER, CloseResult.UNSIGNED, CloseResult.NOT_REACHED) to CloseResult.NO_ANSWER,
        )) {
            val desk = Desk()
            val card = card()
            desk.ends += words
            card.end(desk)
            assertEquals("$words", Ending.Phase.Failed(end) to words.size, card.phase to desk.closed.size)
        }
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
            no(503, "busy") to BeginResult.NoAnswer, no(502, "kovan_failed") to BeginResult.KovanFailed, no(500, "tomorrow") to BeginResult.NoAnswer,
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
