package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Kept.Why
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computer
import io.github.umitkacar.kovanz.link.Computer.Look
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.OtherComputers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.id
import io.github.umitkacar.kovanz.talk.TalkMemory.AtTheComputer
import io.github.umitkacar.kovanz.talk.TalkMemory.Note
import io.github.umitkacar.kovanz.talk.TalkMemory.Outgoing
import io.github.umitkacar.kovanz.talk.TalkMemory.Removal
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What came back from a computer, also of agents whose talk nobody can open any more. */
@RunWith(RobolectricTestRunner::class)
class CameBackTest {
    /** What the computer says of each message. It names whose they are. */
    private inner class Computer : TalkWay {
        val book = linkedMapOf<UUID, Pair<AgentId, Kept>>()
        val dropped = mutableListOf<UUID>()
        var drops = DropResult.DROPPED
        var lists = 0
        /** What it calls her by now. */
        var adas: String? = "ada"
        var isGone = false
        /** What a page of hers hears. Null: nothing is sent from here. */
        var hears: SayResult? = null
        /** What went along with the last one. */
        var keep: Keep? = null
        /** How often a message was handed over. */
        var tries = 0
        private fun answer(): SayResult { tries += 1; return checkNotNull(hears) { "nothing is sent from here" } }
        /** Its list comes when this is done. */
        var hold: CompletableDeferred<Unit>? = null
        /** What the phone still knows while the computer is asked to drop one. */
        var atTheDrop: (UUID) -> Unit = {}
        override suspend fun latest(agent: AgentId): TalkRead = if (hasTalk) TalkRead.Page(TalkPage("r", "c", items, false, null)) else TalkRead.NoTalk
        /** What her talk shows. */
        var items = emptyList<TalkItem>()
        /** Her talk has a name. */
        var hasTalk = true
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = answer()
        override suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?): SayResult { this.keep = keep; return answer() }
        override suspend fun kept(): KeptRead {
            lists += 1
            hold?.await()
            return if (isGone) KeptRead.Lost else KeptRead.Rows(book.map { (id, one) -> Kept.Row(id, one.first, one.second, if (one.first == ada) adas else null) })
        }
        /** Its answer to that comes when this is done. */
        var holdsDrop: CompletableDeferred<Unit>? = null
        override suspend fun dropSaid(id: UUID): DropResult { atTheDrop(id); dropped += id; holdsDrop?.await(); return drops }
    }

    @get:Rule val place = TemporaryFolder()
    private val ada = AgentId("1.2.3", "70.99")
    private val eve = AgentId("1.2.4", "71.99")
    private var atMs = 1_797_800_000_000L
    private val waits = Kept.Waits(Refusal.Why.WORKING, atMs + TalkRoom.KEPT_MS)
    private val folder get() = File(place.root, "talk")
    private val computer = Computer()
    private fun memory() = TalkMemory(File(place.root, "talk"))
    private fun back(rooms: () -> Collection<TalkRoom> = { emptyList() }) = CameBack(computer, memory(), rooms, { atMs })
    private fun isOnTheDisk(words: String) = folder.listFiles().orEmpty().any { it.isFile && words in it.readText().replace("to ada", "") }
    private fun CameBack.shown() = all.map { it.message.text to it.why }
    /** What never comes is red, and does not hold up the whole run. */
    private suspend fun waitsWhile(isSo: () -> Boolean) { withTimeoutOrNull(20_000) { while (isSo()) delay(5); true } ?: throw AssertionError("it never came") }
    /** What the rows say of the removals. */
    private fun CameBack.removals() = all.map { it.message.text to it.removal }

    /** One that waits in her note, as her talk has left it. */
    private fun gives(words: String, to: AgentId, sentMs: Long, was: Kept = waits): UUID {
        val message = Outgoing(words, tried = true, keep = Keep("[x]", 0), sentMs = sentMs)
        val key = to.pin + "\n" + to.process
        val note = memory().load(key)
        assertEquals(true, memory().save(note.copy(kept = note.kept + AtTheComputer(message, waits.untilMs, Refusal.Why.WORKING).after(was)), key, atMs))
        computer.book[message.id] = to to was
        return message.id
    }

    @Test fun oneOfSomebodyWhoHasEndedIsFound() = runBlocking {
        val first = gives("to ada", ada, 2)
        val other = gives("to eve", eve, 1)
        val back = back()
        back.look()
        assertEquals("both wait", emptyList<Any>(), back.all)
        assertFalse("nothing came back, so no name is written down", isOnTheDisk("\"ada\""))
        computer.book[first] = ada to Kept.Back(Why.ENDED)
        computer.book[other] = eve to Kept.Back(Why.LATE)
        back.look()
        assertEquals(listOf("to eve" to Why.LATE, "to ada" to Why.ENDED), back.shown())
        assertEquals("the computer says whose they are", listOf(eve to null, ada to "ada"), back.all.map { it.agent to it.name })
        computer.isGone = true
        val next = back()
        next.look()
        assertEquals("a silent computer takes nothing away, but for the run of each", back.shown() to listOf(null to null, null to "ada"), next.shown() to next.all.map { it.agent to it.name })
    }

    /** The computer names one for a day alone. A week later the person still wants to know for whom it was. */
    @Test fun herNameStaysBesideWhatCameBack() = runBlocking {
        val late = gives("to ada", ada, 1, Kept.Back(Why.LATE))
        val doubt = gives("and this", ada, 2, Kept.Back(Why.UNCERTAIN))
        back().look()
        computer.book.clear()
        atMs = waits.untilMs + 7 * 86_400_000L
        val back = back()
        back.look()
        assertEquals(listOf("to ada" to "ada", "and this" to "ada"), back.all.map { it.message.text to it.name })
        back.remove(late)
        assertTrue("the other one has it still", isOnTheDisk("\"ada\""))
        back.remove(doubt)
        assertFalse("it goes with the message", isOnTheDisk("\"ada\""))
    }

    /** Her open talk hears by itself that one came back. */
    @Test fun herNameStaysAlsoWhenHerTalkWasOpen() = staysBehindHerTalk { _, _ -> }

    /** And when the computer had no name for her then, the Inbox hears it. */
    @Test fun herOpenTalkLearnsHerNameFromTheInbox() {
        computer.adas = null
        staysBehindHerTalk { room, id ->
            assertEquals(listOf(id), room.kept.map { it.message.id })
            computer.adas = "ada"
            back { listOf(room) }.look()
        }
    }

    private fun staysBehindHerTalk(between: suspend (TalkRoom, UUID) -> Unit) = runBlocking {
        val id = gives("to ada", ada, 1)
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING) }
        computer.book[id] = ada to Kept.Back(Why.CLEARED)
        room.look()
        between(room, id)
        room.save()
        computer.isGone = true
        assertEquals(listOf("ada"), back().also { it.look() }.all.map { it.name })
        room.takeBack(id)
        room.save()
        assertEquals("the words are in the field, and the name is nowhere", "to ada" to false, room.draft to isOnTheDisk("\"ada\""))
    }

    @Test fun whatTheComputerCallsHerStandsAboveTheNote() = runBlocking {
        gives("to ada", ada, 1, Kept.Back(Why.LATE))
        back().look()
        computer.adas = "ada of the garden"
        assertEquals(listOf("ada of the garden"), back().also { it.look() }.all.map { it.name })
        computer.adas = null
        assertEquals("no name is no other name", listOf("ada of the garden"), back().also { it.look() }.all.map { it.name })
    }

    /** The name is for what came back alone. */
    @Test fun aDoubtThatWaitsAfterAllHasNoName() = runBlocking {
        val id = gives("to ada", ada, 1, Kept.Back(Why.UNCERTAIN))
        val back = back()
        back.look()
        assertTrue(isOnTheDisk("\"ada\""))
        computer.book[id] = ada to waits
        back.look()
        assertEquals(emptyList<Any>() to false, back.all to isOnTheDisk("\"ada\""))
    }

    @Test fun aNameThatCannotBeWrittenIsAllThatIsLost() = runBlocking {
        gives("to ada", ada, 1, Kept.Back(Why.LATE))
        val before = memory().kept()
        val inTheWay = File(folder, folder.listFiles()!!.single().name + ".next/x").also { it.mkdirs() }
        assertEquals(listOf("ada"), back().also { it.look() }.all.map { it.name })
        assertEquals(before, memory().kept())
        computer.isGone = true
        assertEquals(listOf("to ada" to null), back().also { it.look() }.all.map { it.message.text to it.name })
        inTheWay.parentFile!!.deleteRecursively()
        computer.isGone = false
        back().look()
        computer.isGone = true
        assertEquals("with the next look it stays", listOf("ada"), back().also { it.look() }.all.map { it.name })
    }

    @Test fun nobodyIsAskedWhenNothingWasGivenAway() = runBlocking {
        val back = back()
        back.look()
        assertEquals(0, computer.lists)
        val id = gives("to ada", ada, 1, Kept.Back(Why.ENDED))
        back.look()
        computer.book -= id
        back.look()
        back.look()
        assertEquals("once, for whose it was", 1, computer.lists)
        assertEquals(listOf("to ada" to Why.ENDED), back.shown())
    }

    /** The app has ended behind a tap that the computer did not answer, and nobody has opened her talk since. */
    @Test fun oneThatIsWantedBackIsAskedForWithoutHerPage() = runBlocking {
        val id = gives("to ada", ada, 1)
        memory().change(id, memory().kept().single().copy(isWanted = true))
        computer.drops = DropResult.NO_ANSWER
        val back = back()
        back.look()
        assertEquals("she may still get it", emptyList<Any>() to true, back.all to memory().kept().single().isWanted)
        computer.drops = DropResult.DROPPED
        back.look()
        assertEquals(listOf("to ada" to Why.DROPPED) to listOf(id, id), back.shown() to computer.dropped)
        assertEquals(false, memory().kept().single().isWanted)
    }

    /** Everything is held, and the computer does not answer to it. */
    @Test fun allThatWaitAreAskedForUntilTheComputerAnswers() = runBlocking {
        val hers = gives("to ada", ada, 1)
        val other = gives("to eve", eve, 2)
        val doubt = gives("a doubt", eve, 3, Kept.Back(Why.UNCERTAIN))
        gives("too late", eve, 4, Kept.Back(Why.LATE))
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING) }
        val back = back { listOf(room) }
        computer.drops = DropResult.NO_ANSWER
        back.wantsBack(emptyList())
        assertEquals("nobody was asked yet", emptyList<UUID>(), computer.dropped)
        assertEquals("a doubt that the computer has not named is no message that waits", setOf(hers, other), memory().kept().filter { it.isWanted }.map { it.message.id }.toSet())
        back.look()
        assertEquals("both may still go", setOf(hers, other), memory().kept().filter { it.isWanted }.map { it.message.id }.toSet())
        computer.drops = DropResult.DROPPED
        back.look()
        assertEquals("nobody has her talk before them", "" to listOf("to ada" to Why.DROPPED, "to eve" to Why.DROPPED), room.draft to memory().kept().filter { it.message.id == hers || it.message.id == other }.sortedBy { it.message.sentMs }.map { it.message.text to it.back })
        room.look()
        assertEquals("her page", "to ada" to 0, room.draft to room.kept.size)
        back.wantsBack(listOf(doubt))
        assertEquals("the computer has named it", listOf(doubt), memory().kept().filter { it.isWanted }.map { it.message.id })
    }

    /** Taken back without a line, and then her page was left. In the field of somebody who ends nobody would look for the words. */
    @Test fun whatComesBackBehindAClosedPageWaitsInTheInbox() = runBlocking {
        gives("to ada", ada, 1)
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        computer.drops = DropResult.NO_ANSWER
        room.takeBack(room.kept.single().message.id)
        assertEquals("or this shows nothing", "" to listOf(true), room.draft to room.kept.map { it.isWanted })
        computer.drops = DropResult.DROPPED
        val back = back { listOf(room) }
        repeat(2) { back.look() }
        val said = listOf("to ada" to Why.DROPPED)
        assertEquals("" to said, room.draft to back.shown())
        assertEquals("she has ended, and the app began anew", said, back().also { it.look() }.shown())
        room.look()
        assertEquals("her page stands there again", "to ada" to emptyList<Any>(), room.draft to back.all)
        assertEquals("and the words are nowhere twice", emptyList<Any>(), memory().kept())
    }

    /** The look for all agents was the one that heard it, and the person has her talk before them. */
    @Test fun whatComesBackWhileHerPageIsThereIsInTheField() = runBlocking {
        gives("to ada", ada, 1)
        val room = room(Pane.State.WORKING, keeps = true)
        val page = launch { room.looks(60_000) }
        waitsWhile { room.kept.none { it.isKnown } || computer.lists == 0 }
        computer.drops = DropResult.NO_ANSWER
        room.takeBack(room.kept.single().message.id)
        computer.drops = DropResult.DROPPED
        val back = back { listOf(room) }
        back.look()
        assertEquals("to ada" to emptyList<Any>(), room.draft to back.all)
        page.cancel()
        page.join()
    }

    /** The tap goes on without her page, and its answer comes behind it. */
    @Test fun whoLeavesBeforeTheAnswerFindsItInTheInbox() = runBlocking {
        val id = gives("to ada", ada, 1)
        val room = room(Pane.State.WORKING, keeps = true)
        val page = launch { room.looks(60_000) }
        waitsWhile { computer.lists == 0 }
        val answer = CompletableDeferred<Unit>().also { computer.holdsDrop = it }
        val tap = launch { room.takeBack(id) }
        waitsWhile { computer.dropped.isEmpty() }
        page.cancel()
        page.join()
        answer.complete(Unit)
        tap.join()
        val back = back { listOf(room) }
        back.look()
        assertEquals("" to listOf("to ada" to Why.DROPPED), room.draft to back.shown())
        room.look()
        assertEquals("to ada" to emptyList<Any>(), room.draft to back.all)
    }

    /** It was on its way when the app ended, and nobody has opened her talk since. It would go as soon as somebody does. */
    @Test fun whatTheRunBeforeLeftIsWantedBackToo() = runBlocking {
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0, talk = "r"), sentMs = atMs, steadyMs = atMs, start = 7)
        assertTrue(memory().save(Note(outgoing = message), ada.pin + "\n" + ada.process))
        assertTrue("or this shows nothing", memory().kept().single().isGoing)
        val back = back()
        computer.drops = DropResult.NO_ANSWER
        back.wantsBack(emptyList())
        assertEquals(false to true, memory().kept().single().run { isGoing to isWanted })
        computer.hears = SayResult.NoAnswer
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }, start = { 7 }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING) }
        repeat(3) { room.look() }
        assertEquals("she was stopped, and nothing goes to her by itself", 0, computer.tries)
        computer.drops = DropResult.DROPPED
        room.look()
        assertEquals("to ada" to listOf(message.id), room.draft to computer.dropped.distinct())
    }

    /** In the note of whoever has no page now, and in the hands of a room. */
    @Test fun ofEachMessageItIsKnownWhetherItsWordsAreHere() = runBlocking {
        val asked = Outgoing("to eve", tried = true, keep = Keep("[x]", 0), sentMs = atMs)
        val waits = Outgoing("one more for eve", tried = true, keep = Keep("[x]", 0), sentMs = atMs)
        assertTrue(memory().save(Note(outgoing = waits, kept = listOf(TalkMemory.AtTheComputer(asked, Long.MAX_VALUE))), eve.pin + "\n" + eve.process))
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING) }
        computer.hears = SayResult.NoAnswer
        room.draft = "to ada"
        room.send("[x]")
        assertEquals(setOf(asked.id, waits.id, room.outgoing!!.id), back { listOf(room) }.inTalks())
        File(folder, "one.json/x").mkdirs()
        assertNull("words can stand in a note that cannot be read now", back { listOf(room) }.inTalks())
        assertEquals("the others are there all the same", setOf(asked.id, waits.id, room.outgoing!!.id), back { listOf(room) }.onTheDisk())
        folder.listFiles()!!.single { it.isFile && "to ada" in it.readText() }.delete()
        assertEquals("what a room has in its hands alone is not", setOf(asked.id, waits.id), back { listOf(room) }.onTheDisk())
    }

    /** What her open talk is just sending is in its hands. */
    @Test fun whatARoomHoldsIsNotTakenOutOfItsNote() = runBlocking {
        val key = ada.pin + "\n" + ada.process
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING) }
        room.look()
        computer.hears = SayResult.NoAnswer
        room.draft = "to ada"
        room.send("[x]")
        assertEquals("or this shows nothing", TalkRoom.Fate.Unsure to room.outgoing?.id, room.fate to memory().load(key).outgoing?.id)
        back { listOf(room) }.wantsBack(emptyList())
        assertEquals(room.outgoing?.id, memory().load(key).outgoing?.id)
    }

    /** The computer has let go of it while her talk was closed. Her talk is no less certain than the Inbox, and the words are free. */
    @Test fun whatTheInboxGotBackIsInHerFieldAndNoDoubt() = runBlocking {
        val id = gives("to ada", ada, 1)
        val late = gives("too late", ada, 2, Kept.Back(Why.LATE))
        memory().change(id, memory().kept().single { it.message.id == id }.copy(isWanted = true))
        back().look()
        assertEquals("or this shows nothing", Why.DROPPED, memory().kept().single { it.message.id == id }.back)
        fun room() = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING) }
        val room = room()
        room.look()
        assertEquals("to ada" to listOf(late), room.draft to room.kept.map { it.message.id })
        room.save()
        assertEquals("the note has it once, as words of the field", listOf(late), memory().kept().map { it.message.id })
        val next = room()
        next.look()
        assertEquals("and the next run as well", "to ada" to listOf(late), next.draft to next.kept.map { it.message.id })
    }

    /** She asks something, so her card stands in the hive and her talk lives in a new run of the app. Nobody has opened her page. */
    @Test fun whatTheInboxGotBackStaysThereUntilHerPageOpens() = runBlocking {
        val id = gives("to ada", ada, 1)
        memory().change(id, memory().kept().single().copy(isWanted = true))
        back().look()
        val room = room(Pane.State.WORKING, keeps = true)
        val back = back { listOf(room) }
        repeat(2) { back.look() }
        room.save()
        val said = listOf("to ada" to Why.DROPPED)
        assertEquals("" to said, room.draft to back.shown())
        assertEquals("she has ended, and the app began anew", said, back().also { it.look() }.shown())
        // A look for all is under way when her page opens.
        val list = CompletableDeferred<Unit>().also { computer.hold = it }
        gives("one more", ada, 2)
        val busy = room(Pane.State.WORKING, keeps = true)
        val look = launch { busy.asksForKept() }
        val asked = computer.lists
        waitsWhile { computer.lists == asked }
        val page = launch { busy.looks(60_000) }
        waitsWhile { !busy.isWatched }
        assertEquals("at once, and no row calls it uncertain", "to ada" to listOf("one more"), busy.draft to busy.kept.map { it.message.text })
        list.complete(Unit)
        look.join()
        page.cancel()
        page.join()
        assertEquals("once", "to ada", busy.draft)
    }

    @Test fun whatSheHasLeavesTheNote() = runBlocking {
        val id = gives("to ada", ada, 1)
        computer.book[id] = ada to Kept.Sent
        val back = back()
        back.look()
        assertEquals(emptyList<Any>() to emptyList<Any>(), back.all to memory().kept())
    }

    /** Her own talk can still ask for it with the id, so the note is left as it is. */
    @Test fun oneThatTheListDoesNotNameIsADoubt() = runBlocking {
        val id = gives("to ada", ada, 1)
        computer.book -= id
        val before = memory().kept()
        val back = back()
        back.look()
        assertEquals(listOf("to ada" to Why.UNCERTAIN), back.shown())
        assertEquals(before, memory().kept())
        computer.book[id] = ada to waits
        back.look()
        assertEquals("it was there after all", emptyList<Any>(), back.all)
    }

    @Test fun whoWantsItNoLongerIsRidOfIt() = runBlocking {
        val id = gives("to ada", ada, 1, Kept.Back(Why.UNCERTAIN))
        val other = gives("to eve", eve, 2, Kept.Back(Why.LATE))
        val back = back()
        back.look()
        computer.drops = DropResult.NO_ANSWER
        back.remove(id)
        assertEquals("it holds back those behind it, so the computer has to know", listOf("to ada" to Removal.ASKED, "to eve" to null), back.removals())
        val seen = mutableListOf<Any?>()
        computer.atTheDrop = { seen += back.all.size to back.asks }
        back.remove(other)
        assertEquals("it goes first, and nobody waits for the computer", listOf<Any?>(1 to null), seen)
        assertEquals("this one was not typed, so the phone alone decides", listOf("to ada" to Why.UNCERTAIN), back.shown())
        computer.drops = DropResult.DROPPED
        back.remove(id)
        assertEquals("a doubt stands there until the computer has answered", 1 to id, seen.last())
        assertEquals(emptyList<Any>() to emptyList<Any>(), back.all to memory().kept())
        assertEquals("no empty note stays", 0, File(place.root, "talk").listFiles()!!.size)
    }

    /** Android can end the app before the computer has answered. In the next run only the disk knows the wish, and she would get the message as soon as she is ready. */
    @Test fun theWishIsOnTheDiskBeforeTheComputerIsAsked() = runBlocking {
        for ((name, wish) in listOf<Pair<String, suspend (CameBack, UUID) -> Unit>>("removed" to { back, id -> back.remove(id) }, "given on" to { back, id -> back.frees(id) })) {
            val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0, talk = "r"), sentMs = atMs)
            memory().save(Note(outgoing = message), TalkMemory.keyOf(ada), atMs)
            val asItWas = File(place.root, name)
            computer.isGone = true
            computer.atTheDrop = { folder.copyRecursively(asItWas) }
            val back = back()
            back.look()
            assertEquals("$name: or this shows nothing", listOf("to ada" to Why.UNCERTAIN), back.shown())
            wish(back, message.id)
            computer.atTheDrop = {}
            computer.dropped.clear()
            computer.isGone = false
            computer.book[message.id] = ada to waits
            CameBack(computer, TalkMemory(asItWas), { emptyList() }, { atMs }).look()
            assertEquals("$name: the next run asks for it back", listOf(message.id), computer.dropped)
            computer.dropped.clear()
            computer.book.clear()
            memory().change(message.id, null)
        }
    }

    /** No answer came to the wish, and the app was ended. Of the one that was removed nothing stays, and the words of the other are the person's again. */
    @Test fun whatWasRemovedLiesInNoFieldAndWhatWasToBeGivenOnComesBack() = runBlocking {
        for ((isRemoved, draft) in listOf(true to "", false to "to ada")) for (isOpened in listOf(false, true)) {
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            // The list does not name it yet.
            computer.book -= id
            computer.drops = DropResult.NO_ANSWER
            back().let { it.look(); if (isRemoved) it.remove(id) else it.frees(id) }
            val still = back()
            still.look()
            assertEquals("nobody has answered, so it stands there", listOf("to ada" to Why.UNCERTAIN), still.shown())
            computer.drops = DropResult.DROPPED
            computer.book[id] = ada to waits
            if (!isOpened) back().let { it.look(); assertEquals(if (isRemoved) emptyList() else listOf("to ada" to Why.DROPPED), it.shown()) }
            val room = room(Pane.State.WORKING, keeps = true)
            repeat(2) { room.look() }
            room.save()
            assertEquals("removed: $isRemoved, her talk came first: $isOpened", Triple(draft, 0, 0), Triple(room.draft, room.kept.size, memory().kept().size))
            room.draft = ""
            room.save()
            computer.book.clear()
        }
    }

    /** A room writes her note itself. One that failed still says why, and an earlier try can be under way all the same. */
    @Test fun theWishStandsInTheNoteOfARoomThatLives() {
        val failed = TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED)
        val room = leaves(SayResult.NotSent, SayResult.AgentEnded to failed)
        val id = room.outgoing!!.id
        val seen = mutableListOf<Pair<Boolean, Boolean>>()
        computer.atTheDrop = { asked -> seen += memory().kept().single { it.message.id == asked }.run { isWanted to isRemoved } }
        computer.drops = DropResult.NO_ANSWER
        val back = back { listOf(room) }
        runBlocking {
            back.look()
            back.frees(id)
            assertEquals("and here it says why still", failed, room.fate)
            back.remove(id)
            assertEquals(listOf(true to false, true to true), seen)
            assertEquals("whoever removed it does not need the reason", null to listOf(Removal.ASKED), room.fate to room.kept.map(room::removalOf))
            back.frees(id)
            assertEquals("the last word counts", true to false, seen.last())
            // The next wish is for a message of another agent, and her room hears of it too.
            back.remove(gives("to eve", eve, atMs, Kept.Back(Why.UNCERTAIN)))
            assertEquals("and the first one stays", true to false, memory().kept().single { it.message.id == id }.run { isWanted to isRemoved })
            computer.drops = DropResult.BEGUN
            back.frees(id)
        }
        assertEquals("with an answer the wish is over", false to false, memory().kept().single { it.message.id == id }.run { isWanted to isRemoved })
    }

    /** One that failed still stood in her talk when all were stopped. Only the words that the person still needs come into the field again. */
    @Test fun aStopOfAllBringsBackNothingThatWasRemoved() {
        val wishes = listOf<Triple<String, String, suspend (CameBack, UUID) -> Unit>>(
            Triple("removed", "", { back, id -> back.remove(id) }), Triple("to be given on", "to ada", { back, id -> back.frees(id) }), Triple("no wish", "to ada", { _, _ -> }),
        )
        for ((name, draft, wish) in wishes) {
            val room = leaves(SayResult.NotSent, SayResult.AgentEnded to TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED))
            val id = room.outgoing!!.id
            computer.drops = DropResult.NO_ANSWER
            val back = back { listOf(room) }
            runBlocking {
                back.look()
                wish(back, id)
                assertEquals("$name: or this shows nothing", id, room.outgoing?.id ?: room.kept.single().message.id)
                val isInATalk = id in back.inTalks()!!
                back.wantsBack(listOf(id))
                computer.drops = DropResult.DROPPED
                computer.book[id] = ada to waits
                repeat(2) { room.look() }
                assertEquals(name, Triple(draft, draft.isNotEmpty(), 0), Triple(room.draft, isInATalk, room.kept.size))
            }
            computer.book.clear()
        }
    }

    /** A look asks for one that was removed, and meanwhile the person needs it after all. Its words are nowhere else. */
    @Test fun whatIsGivenOnWhileALookAsksForItIsNotRemoved() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        computer.drops = DropResult.NO_ANSWER
        back().let { it.look(); it.remove(id) }
        computer.drops = DropResult.DROPPED
        computer.atTheDrop = { memory().wants(id, isRemoved = false) }
        back().look()
        assertEquals(listOf(Why.DROPPED to false), memory().kept().map { it.back to it.isRemoved })
    }

    /** It holds back there whatever stands behind it, so the row goes only when the computer has let go of it. */
    @Test fun aDoubtThatWasRemovedIsAskedForUntilTheComputerAnswers() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        computer.drops = DropResult.NO_ANSWER
        back().let { it.look(); it.remove(id) }
        val next = back()
        next.look()
        assertEquals(listOf(id, id) to listOf("to ada" to Removal.ASKED), computer.dropped to next.removals())
        computer.drops = DropResult.DROPPED
        next.look()
        assertEquals("she does not get it, so there is nothing to say", Triple(3, emptyList<Any>(), emptyList<Any>()), Triple(computer.dropped.size, next.all, memory().kept()))
    }

    /** The computer cannot say that she does not get it. Her row was the only place where the person could read that, so it stays until they have. */
    @Test fun whatWasRemovedTooLateSaysSoUntilThePersonHasReadIt() = runBlocking {
        for (answer in listOf(DropResult.BEGUN, DropResult.UNKNOWN, DropResult.NOT_THERE)) for (isAtOnce in listOf(true, false)) for (lives in listOf(false, true)) {
            val name = "$answer, at once: $isAtOnce, her talk lives: $lives"
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val room = if (lives) room(Pane.State.WORKING, keeps = true) else null
            val back = back { listOfNotNull(room) }
            back.look()
            computer.drops = if (isAtOnce) answer else DropResult.NO_ANSWER
            back.remove(id)
            if (!isAtOnce) {
                assertEquals("$name: or this shows nothing", listOf("to ada" to Removal.ASKED), back.removals())
                computer.drops = answer
                back.look()
            }
            assertEquals(name, listOf("to ada" to Removal.TOO_LATE), back.removals())
            assertFalse("$name: the row says it, and no window", back.hadGone)
            computer.dropped.clear()
            back.look()
            val next = back()
            next.look()
            assertEquals("$name: so it does in the next run", listOf("to ada" to Removal.TOO_LATE) to "ada", next.removals() to next.all.single().name)
            assertEquals("$name: and nobody is asked any more", emptyList<UUID>(), computer.dropped)
            back.remove(id)
            assertEquals("$name: the person has read it", Triple(emptyList<Any>(), emptyList<Any>(), emptyList<UUID>()), Triple(back.all, memory().kept(), computer.dropped))
            room?.save()
            assertFalse(name, isOnTheDisk("to ada"))
            computer.book.clear()
        }
    }

    /** Nobody answered when the person removed it. By then the list knows more. */
    @Test fun theListAnswersToARemovalToo() = runBlocking {
        val cases = listOf(
            Triple(Kept.Sent, DropResult.NO_ANSWER, Removal.TOO_LATE), Triple(waits, DropResult.DROPPED, null), Triple(waits, DropResult.BEGUN, Removal.TOO_LATE), Triple(waits, DropResult.NO_ANSWER, Removal.ASKED),
            Triple(Kept.Back(Why.LATE), DropResult.NO_ANSWER, null), Triple(Kept.Back(Why.UNCERTAIN), DropResult.UNKNOWN, Removal.TOO_LATE), Triple(null, DropResult.DROPPED, null), Triple(null, DropResult.NO_ANSWER, Removal.ASKED),
        )
        for ((row, answer, removal) in cases) for (lives in listOf(false, true)) {
            val name = "$row, $answer, her talk lives: $lives"
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val room = if (lives) room(Pane.State.WORKING, keeps = true) else null
            val back = back { listOfNotNull(room) }
            computer.drops = DropResult.NO_ANSWER
            back.look()
            back.remove(id)
            assertEquals("$name: or this shows nothing", listOf("to ada" to Removal.ASKED), back.removals())
            if (row == null) computer.book -= id else computer.book[id] = ada to row
            computer.drops = answer
            back.look()
            assertEquals(name, listOfNotNull(removal).map { "to ada" to it }, back.removals())
            assertEquals("$name: on the disk as well", listOfNotNull(removal), memory().run { kept().map { removalOf(it, atMs) } })
            room?.let { assertEquals("$name: and in her talk nothing of it lies in the field", "", it.draft) }
            memory().change(id, null)
            computer.book.clear()
        }
    }

    /** Her page shows it before any list has named it. */
    @Test fun whatHerTalkShowsWasRemovedTooLate() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val room = room(Pane.State.WORKING, keeps = true)
        val back = back { listOf(room) }
        room.look()
        back.look()
        computer.drops = DropResult.NO_ANSWER
        back.remove(id)
        computer.isGone = true
        computer.items = listOf(TalkItem("7", atMs, TalkItem.Who.ME, "to ada", false, null, id))
        room.look()
        assertEquals(listOf(Removal.TOO_LATE), room.kept.map(room::removalOf))
        back.look()
        assertEquals(listOf("to ada" to Removal.TOO_LATE), back.removals())
        room.putsAway(id)
        assertEquals("read in her talk, so the Inbox has it no more", Triple(emptyList<Any>(), emptyList<Any>(), emptyList<Any>()), Triple(room.kept, back.all, memory().kept()))
    }

    /** Her talk stands open, and whatever it writes down it writes with the mark. The words lie in no field, and it says and sends nothing of it by itself. */
    @Test fun anOpenTalkKeepsTheMarkOfARemoval() = runBlocking {
        computer.hears = SayResult.NoAnswer
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        val id = room.gives("to ada", "[x]")
        val back = back { listOf(room) }
        assertEquals("or this shows nothing", id to TalkRoom.Fate.Unsure, room.outgoing?.id to room.fate)
        computer.drops = DropResult.NO_ANSWER
        back.remove(id)
        val tries = computer.tries
        room.draft = "more"
        room.save()
        repeat(2) { room.look() }
        assertEquals(listOf(true to true), memory().kept().map { it.isRemoved to it.isWanted })
        assertEquals("it is not handed over again", tries, computer.tries)
        assertNull("it does not go now either", room.kept.firstOrNull(room::canGoNow))
        room.sendNow(id)
        assertEquals(tries to listOf(Removal.ASKED), computer.tries to room.kept.map(room::removalOf))
        computer.drops = DropResult.DROPPED
        room.look()
        assertEquals("the computer has let go of it", Triple("more", emptyList<Any>(), emptyList<Any>()), Triple(room.draft, room.kept, back.all))
    }

    /** The button in her talk was drawn before it was removed on another page. */
    @Test fun sendNowDoesNotUndoARemoval() = runBlocking {
        val id = gives("to ada", ada, atMs)
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true, takesNow = true), Pane.State.WORKING) }
        room.look()
        val one = room.kept.single()
        assertTrue("or this shows nothing", room.canGoNow(one))
        computer.drops = DropResult.NO_ANSWER
        back { listOf(room) }.remove(id, isHeld = true)
        assertEquals(listOf(Removal.ASKED), room.kept.map(room::removalOf))
        room.sendNow(id)
        assertEquals(0 to listOf(Removal.ASKED), computer.tries to room.kept.map(room::removalOf))
    }

    /** The person looks into her talk, as the row says, and needs the words after all. */
    @Test fun theWordsOfARemovalCanComeBackInHerTalk() = runBlocking {
        for ((answer, removal) in listOf(DropResult.NO_ANSWER to Removal.ASKED, DropResult.BEGUN to Removal.TOO_LATE)) {
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val room = room(Pane.State.WORKING, keeps = true)
            room.look()
            val back = back { listOf(room) }
            back.look()
            computer.drops = answer
            back.remove(id)
            assertEquals(listOf(removal), room.kept.map(room::removalOf))
            computer.drops = DropResult.DROPPED
            room.takeBack(id)
            assertEquals("$answer", Triple("to ada", emptyList<Any>(), emptyList<Any>()), Triple(room.draft, room.kept, back.all))
            room.draft = ""
            room.save()
            computer.book.clear()
        }
    }

    /** The question of the Inbox is on its way, and in her talk the person takes the words back. That was the last word. */
    @Test fun whatIsWantedInHerTalkMeanwhileIsNotRemoved() = runBlocking {
        for (answer in listOf(DropResult.DROPPED, DropResult.BEGUN, DropResult.NO_ANSWER)) {
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val room = room(Pane.State.WORKING, keeps = true)
            room.look()
            val back = back { listOf(room) }
            back.look()
            computer.drops = answer
            val holds = CompletableDeferred<Unit>().also { computer.holdsDrop = it }
            val removal = launch { back.remove(id) }
            waitsWhile { computer.dropped.isEmpty() }
            val wish = launch { room.takeBack(id) }
            waitsWhile { room.kept.firstOrNull()?.isRemoved == true }
            holds.complete(Unit)
            listOf(removal, wish).forEach { it.join() }
            computer.holdsDrop = null
            assertEquals("$answer: only what she does not get comes back into the field", if (answer == DropResult.DROPPED) "to ada" else "", room.draft)
            assertEquals("$answer", emptyList<Any>(), back.removals().filter { it.second != null } + room.kept.filter { it.isRemoved })
            room.draft = ""
            room.kept.forEach { room.forgets(it.message.id) }
            room.save()
            computer.book.clear()
            computer.dropped.clear()
        }
    }

    /** Its words stand in the field of another agent by then, and before that the person had read that she may have it. */
    @Test fun whatWasGivenOnGoesWithoutAWord() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val back = back()
        back.look()
        computer.drops = DropResult.UNKNOWN
        assertTrue(back.frees(id))
        back.isGivenOn(id)
        back.remove(id)
        assertEquals(emptyList<Any>() to emptyList<Any>(), back.all to memory().kept())
    }

    /** The computer knows nothing of the pairing of then, and behind the last day of a message she does not get it any more. */
    @Test fun whatNobodyCanBeAskedForGoesAtOnce() = runBlocking {
        fun back(pairing: String) = CameBack(computer, TalkMemory(folder, pairing = pairing), nowMs = { atMs })
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0), sentMs = atMs, pairing = "first")
        for ((name, pairing, later) in listOf(Triple("another pairing", "second", 0L), Triple("a day behind its time", "first", TalkRoom.KEPT_MS + TalkMemory.TOLD_MS))) {
            val thenMs = atMs
            assertTrue(memory().save(Note(kept = listOf(AtTheComputer.unknown(message))), TalkMemory.keyOf(ada), atMs))
            atMs += later
            computer.drops = DropResult.NO_ANSWER
            val back = back(pairing)
            back.look()
            assertEquals("$name: or this shows nothing", listOf("to ada" to Why.UNCERTAIN), back.shown())
            back.remove(message.id)
            assertEquals(name, emptyList<Any>() to emptyList<Any>(), back.all to memory().kept())
            atMs = thenMs
        }
    }

    /** The phone was paired anew while nobody had answered to the removal. The computer has no word about it for this pairing. */
    @Test fun aRemovalOfAnEarlierPairingWasTooLate() = runBlocking {
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0), sentMs = atMs, pairing = "first")
        assertTrue(memory().save(Note(kept = listOf(AtTheComputer.unknown(message).copy(isWanted = true, isRemoved = true))), TalkMemory.keyOf(ada), atMs))
        for ((pairing, removal) in listOf("first" to Removal.ASKED, "second" to Removal.TOO_LATE)) {
            computer.drops = DropResult.NO_ANSWER
            val back = CameBack(computer, TalkMemory(folder, pairing = pairing), nowMs = { atMs })
            back.look()
            assertEquals(pairing, listOf("to ada" to removal), back.removals())
        }
    }

    /** She may have it, and that is all that anybody knows. The next message to her does not wait for the eyes of the person. */
    @Test fun whatWasRemovedTooLateHoldsNothingBack() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val back = back()
        back.look()
        for ((answer, isInDoubt) in listOf(DropResult.NO_ANSWER to true, DropResult.UNKNOWN to false)) {
            computer.drops = answer
            back.remove(id)
            back.look()
            assertEquals("$answer", isInDoubt to isInDoubt, TalkRoom.isInDoubt(ada, memory(), atMs) to memory().lying(atMs).mayStillGo)
        }
        assertEquals("a stop of all wants nothing of it back", emptySet<UUID>(), back.inTalks())
        back.wantsBack(listOf(id))
        assertEquals(listOf("to ada" to Removal.TOO_LATE), back.also { it.look() }.removals())
    }

    /** A look had read the notes when the person said it. */
    @Test fun aLookOnItsWayDoesNotHideARemoval() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        gives("to eve", eve, atMs + 1)
        val back = back()
        back.look()
        computer.drops = DropResult.NO_ANSWER
        val hold = CompletableDeferred<Unit>().also { computer.hold = it }
        val lists = computer.lists
        val look = launch { back.look() }
        waitsWhile { computer.lists == lists }
        back.remove(id)
        assertEquals(listOf("to ada" to Removal.ASKED), back.removals())
        hold.complete(Unit)
        look.join()
        assertEquals(listOf("to ada" to Removal.ASKED), back.removals())
        assertEquals(listOf(true, false), memory().kept().map { it.isRemoved }.sortedDescending())
    }

    /** It had read in the list that she has it, and was still busy with another one when the person removed it. */
    @Test fun aLookThatKnewThatSheHasItTakesNoWordAway() = runBlocking {
        for (answer in listOf(DropResult.BEGUN, DropResult.NO_ANSWER)) {
            val another = gives("another", ada, atMs)
            val id = gives("to ada", ada, atMs + 1, Kept.Back(Why.UNCERTAIN))
            assertTrue(memory().wants(another))
            val back = back()
            fun removal() = back.all.firstOrNull { it.message.id == id }?.removal
            computer.drops = DropResult.NO_ANSWER
            back.look()
            computer.book[id] = ada to Kept.Sent
            computer.dropped.clear()
            val holds = CompletableDeferred<Unit>().also { computer.holdsDrop = it }
            val look = launch { back.look() }
            waitsWhile { computer.dropped.isEmpty() }
            computer.holdsDrop = null
            computer.drops = answer
            back.remove(id)
            assertEquals("$answer: or this shows nothing", listOf(another, id) to if (answer == DropResult.BEGUN) Removal.TOO_LATE else Removal.ASKED, computer.dropped to removal())
            holds.complete(Unit)
            look.join()
            assertEquals("$answer", Removal.TOO_LATE, removal())
            assertTrue("$answer: on the disk as well", memory().run { kept().any { it.message.id == id && removalOf(it, atMs) == Removal.TOO_LATE } })
            memory().run { change(another, null); change(id, null) }
            computer.book.clear()
        }
    }

    /** One is asked for already, and the computer takes its time. The next yes is not lost. */
    @Test fun twoRemovalsGoOneBehindTheOther() = runBlocking {
        val those = listOf("to ada" to ada, "to eve" to eve).map { (words, to) -> gives(words, to, atMs, Kept.Back(Why.UNCERTAIN)) }
        val back = back()
        back.look()
        val holds = CompletableDeferred<Unit>().also { computer.holdsDrop = it }
        val both = those.map { id -> launch { back.remove(id) } }
        waitsWhile { computer.dropped.isEmpty() }
        delay(50)
        assertEquals("the other one waits", listOf(those.first()) to those.first(), computer.dropped to back.asks)
        holds.complete(Unit)
        both.forEach { it.join() }
        assertEquals(Triple(those, emptyList<Any>(), emptyList<Any>()), Triple(computer.dropped, back.all, memory().kept()))
    }

    /** One waits for its turn behind another one. What became of that one the person is still to read. */
    @Test fun theNextRemovalTakesNoWordAway() = runBlocking {
        for (isRemoved in listOf(true, false)) {
            val (first, second) = listOf("to ada" to ada, "to eve" to eve).map { (words, to) -> gives(words, to, atMs, Kept.Back(Why.UNCERTAIN)) }
            val back = back()
            back.look()
            // A look has just heard that she has it.
            if (isRemoved) memory().run { change(first, kept().single { it.message.id == first }, null) }
            computer.drops = if (isRemoved) DropResult.BEGUN else DropResult.NO_ANSWER
            computer.dropped.clear()
            val holds = CompletableDeferred<Unit>().also { computer.holdsDrop = it }
            val both = listOf(launch { if (isRemoved) back.remove(first) else back.frees(first) }, launch { back.remove(second) })
            waitsWhile { computer.dropped.isEmpty() }
            delay(50)
            assertEquals("or this shows nothing", listOf(first), computer.dropped)
            holds.complete(Unit)
            both.forEach { it.join() }
            assertEquals("removed: $isRemoved", if (isRemoved) true to null else false to (first to CameBack.No.NOT_FREED), back.hadGone to back.no)
            assertEquals("removed: $isRemoved", if (isRemoved) Removal.TOO_LATE else Removal.ASKED, back.all.single { it.message.id == second }.removal)
            memory().run { change(first, null); change(second, null) }
            computer.book.clear()
        }
    }

    /** The disk refuses. The row says what the person did, and the page that the phone cannot keep it. */
    @Test fun aRemovalThatCannotBeWrittenStandsThereAllTheSame() = runBlocking {
        for ((answer, removal) in listOf(DropResult.NO_ANSWER to Removal.ASKED, DropResult.BEGUN to Removal.TOO_LATE)) {
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val back = back()
            back.look()
            val inTheWay = folder.listFiles()!!.map { File(folder, it.name + ".next") }.onEach { assertTrue(it.mkdir()) }
            computer.drops = answer
            back.remove(id)
            assertEquals("$answer", listOf("to ada" to removal) to true, back.removals() to back.isNotWritten)
            assertFalse("$answer: or this shows nothing", isOnTheDisk("\"removed\""))
            back.look()
            assertEquals("$answer: a look changes nothing of it", listOf("to ada" to removal) to true, back.removals() to back.isNotWritten)
            back.endsTheOld()
            assertEquals("$answer: nor does a silent computer", listOf("to ada" to removal) to true, back.removals() to back.isNotWritten)
            inTheWay.forEach { it.delete() }
            back.endsTheOld()
            assertEquals("$answer: a later look has done it", Triple(listOf("to ada" to removal), false, true), Triple(back.removals(), back.isNotWritten, isOnTheDisk("\"removed\"")))
            memory().change(id, null)
            computer.book.clear()
        }
    }

    /** The next run of the app: whatever only this one remembers is gone. */
    private fun nextRun(): TalkMemory = File(place.root, "next").let { next -> next.deleteRecursively(); folder.copyRecursively(next); next.listFiles { file -> file.isDirectory }!!.forEach { it.delete() }; TalkMemory(next) }
    private fun refuses(): List<File> = folder.listFiles()!!.map { File(folder, it.name + ".next") }.onEach { assertTrue(it.mkdir()) }

    /** The app had ended while it was on its way, so her talk brings it there when it opens. The disk refused the wish, and that talk reads the disk. */
    @Test fun aRemovalThatCannotBeWrittenHoldsForATalkThatOpensLater() = runBlocking {
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0, talk = "r"), sentMs = atMs)
        assertTrue(memory().save(Note(source = "r", outgoing = message), TalkMemory.keyOf(ada), atMs))
        assertEquals("or this shows nothing", listOf(true), memory().kept().map { it.isGoing })
        val rooms = mutableListOf<TalkRoom>()
        val back = back { rooms }
        back.look()
        val inTheWay = refuses()
        computer.drops = DropResult.NO_ANSWER
        back.remove(message.id)
        computer.hears = SayResult.Sent
        val room = room(Pane.State.WORKING, keeps = true).also(rooms::add)
        repeat(3) { room.look(); back.look() }
        assertEquals("it is not handed over again", 0 to listOf(Removal.ASKED), computer.tries to room.kept.map(room::removalOf))
        assertEquals(listOf("to ada" to Removal.ASKED) to true, back.removals() to back.isNotWritten)
        inTheWay.forEach { it.delete() }
        back.look()
        assertEquals("the next run knows it too", false to listOf(true to true), back.isNotWritten to nextRun().kept().map { it.isRemoved to it.isWanted })
        computer.drops = DropResult.DROPPED
        back.look()
        assertEquals(Triple(emptyList<Any>(), emptyList<Any>(), 0), Triple(back.all, room.kept, computer.tries))
    }

    /** Her talk is closed, and nothing in it changes any more. So the Inbox brings it onto the disk as soon as that takes it. */
    @Test fun whatHerClosedTalkCouldNotWriteTheInboxWrites() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        val back = back { listOf(room) }
        back.look()
        val inTheWay = refuses()
        computer.drops = DropResult.UNKNOWN
        back.remove(id)
        assertEquals("or this shows nothing", Triple(listOf("to ada" to Removal.TOO_LATE), true, false), Triple(back.removals(), back.isNotWritten, isOnTheDisk("\"removed\"")))
        inTheWay.forEach { it.delete() }
        computer.isGone = true
        back.look()
        back.endsTheOld()
        assertFalse(back.isNotWritten)
        assertEquals(listOf(Removal.TOO_LATE), nextRun().run { kept().map { removalOf(it, atMs) } })
    }

    /** The note cannot be read for a moment. That is no word that the message is over. */
    @Test fun aRemovalWaitsForANoteThatCannotBeRead() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val back = back()
        back.look()
        val inTheWay = refuses()
        computer.drops = DropResult.BEGUN
        back.remove(id)
        val note = folder.listFiles()!!.single { it.isFile }
        val aside = File(place.root, "aside")
        assertTrue(note.renameTo(aside) && note.mkdir())
        back.look()
        assertTrue("nobody can say that it is written", back.isNotWritten)
        assertTrue(note.delete() && aside.renameTo(note))
        back.look()
        assertEquals(listOf("to ada" to Removal.TOO_LATE) to true, back.removals() to back.isNotWritten)
        inTheWay.forEach { it.delete() }
        back.look()
        assertEquals(false to listOf(Removal.TOO_LATE), back.isNotWritten to nextRun().run { kept().map { removalOf(it, atMs) } })
    }

    /** As that one, but it cannot be read in the very moment in which the person removes it. The app had ended while it was on its way, so her talk would bring it there. */
    @Test fun aRemovalHoldsForANoteThatCouldNotBeRead() = runBlocking {
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0, talk = "r"), sentMs = atMs)
        assertTrue(memory().save(Note(source = "r", outgoing = message), TalkMemory.keyOf(ada), atMs))
        val rooms = mutableListOf<TalkRoom>()
        val back = back { rooms }
        back.look()
        assertEquals("or this shows nothing", listOf("to ada" to null) to listOf(true), back.removals() to memory().kept().map { it.isGoing })
        val note = folder.listFiles()!!.single()
        val aside = File(place.root, "aside")
        assertTrue(note.renameTo(aside) && note.mkdir())
        computer.drops = DropResult.NO_ANSWER
        back.remove(message.id)
        assertEquals("its row says what came of it", Triple(listOf("to ada" to Removal.ASKED), true, false), Triple(back.removals(), back.isNotWritten, back.hadGone))
        back.look()
        assertEquals("and stays", listOf("to ada" to Removal.ASKED) to true, back.removals() to back.isNotWritten)
        assertTrue(note.delete() && aside.renameTo(note))
        computer.hears = SayResult.Sent
        val room = room(Pane.State.WORKING, keeps = true).also(rooms::add)
        repeat(3) { room.look(); back.look() }
        assertEquals("nor is it handed over later", 0 to listOf(Removal.ASKED), computer.tries to room.kept.map(room::removalOf))
        assertEquals("the next run knows it too", false to listOf(true to true), back.isNotWritten to nextRun().kept().map { it.isRemoved to it.isWanted })
        computer.drops = DropResult.UNKNOWN
        back.look()
        assertEquals(listOf("to ada" to Removal.TOO_LATE), back.removals())
    }

    /** As that one, but in that moment the folder itself cannot be listed, so nobody knows which notes there are. */
    @Test fun aRemovalHoldsForAFolderThatCouldNotBeListed() = runBlocking {
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0, talk = "r"), sentMs = atMs)
        assertTrue(memory().save(Note(source = "r", outgoing = message), TalkMemory.keyOf(ada), atMs))
        val back = back()
        back.look()
        assertEquals("or this shows nothing", listOf("to ada" to null), back.removals())
        val aside = File(place.root, "aside")
        assertTrue(folder.renameTo(aside) && folder.createNewFile())
        computer.drops = DropResult.NO_ANSWER
        back.remove(message.id)
        assertEquals(Triple(listOf("to ada" to Removal.ASKED), true, false), Triple(back.removals(), back.isNotWritten, back.hadGone))
        assertTrue(folder.delete() && aside.renameTo(folder))
        back.look()
        assertEquals("the next run knows it too", false to listOf(true to true), back.isNotWritten to nextRun().kept().map { it.isRemoved to it.isWanted })
    }

    /** What the computer answers is known also while the note cannot be read, and with it what the person has read and put away. */
    @Test fun whatIsPutAwayGoesFromANoteThatCouldNotBeRead() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val back = back()
        back.look()
        val note = folder.listFiles()!!.single()
        val aside = File(place.root, "aside")
        assertTrue(note.renameTo(aside) && note.mkdir())
        computer.drops = DropResult.BEGUN
        back.remove(id)
        assertEquals(listOf("to ada" to Removal.TOO_LATE) to true, back.removals() to back.isNotWritten)
        back.remove(id)
        assertEquals(emptyList<Any>() to true, back.all to back.isNotWritten)
        assertTrue(note.delete() && aside.renameTo(note))
        assertTrue("or this shows nothing", isOnTheDisk(id.toString()))
        back.look()
        assertEquals(Triple(emptyList<Any>(), false, false), Triple(back.all, back.isNotWritten, isOnTheDisk(id.toString())))
    }

    /** Removed, and wanted back in her talk while the disk was full. Then that talk goes, for another computer is opened, and the app lives on. */
    @Test fun whatIsWantedBackWhileTheDiskIsFullStaysThePersons() = runBlocking {
        val id = gives("to ada", ada, atMs)
        val rooms = mutableListOf(room(Pane.State.WORKING, keeps = true).also { it.look() })
        val back = back { rooms }
        back.look()
        computer.drops = DropResult.NO_ANSWER
        back.remove(id)
        assertTrue("or this shows nothing", isOnTheDisk("\"removed\""))
        val inTheWay = refuses()
        rooms.single().takeBack(id)
        assertEquals("or this shows nothing", listOf(true to false), rooms.single().kept.map { it.isWanted to it.isRemoved })
        rooms.clear()
        computer.drops = DropResult.DROPPED
        back.look()
        assertEquals("the words are there", listOf("to ada" to Why.DROPPED) to listOf("to ada" to null), back.shown() to back.removals())
        assertFalse("and nothing that was removed waits for the disk", back.isNotWritten)
        inTheWay.forEach { it.delete() }
        back.look()
        assertEquals("the next run has them too", listOf("to ada" to false), nextRun().kept().map { it.message.text to it.isRemoved })
    }

    /** A second yes to the same one, at once or while the computer is still asked. Nobody has read by then what came of it. */
    @Test fun aSecondYesPutsNothingAwayUnread() = runBlocking {
        for (isAtOnce in listOf(true, false)) {
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val back = back()
            back.look()
            computer.drops = DropResult.BEGUN
            computer.dropped.clear()
            val hold = CompletableDeferred<Unit>().also { computer.holdsDrop = it }
            val first = launch { back.remove(id) }
            waitsWhile { !isAtOnce && computer.dropped.isEmpty() }
            val second = launch { back.remove(id) }
            delay(50)
            hold.complete(Unit)
            listOf(first, second).forEach { it.join() }
            assertEquals("at once: $isAtOnce", listOf(id) to listOf("to ada" to Removal.TOO_LATE), computer.dropped to back.removals())
            back.remove(id)
            assertEquals("read by now", emptyList<Any>() to emptyList<Any>(), back.all to memory().kept())
        }
    }

    /** A look has just heard that it came back, and its row does not say so yet. She does not get it, so there is nothing to say. */
    @Test fun whatHadComeBackByThenGoesWithoutAWord() = runBlocking {
        for (isOpen in listOf(false, true)) for (answer in listOf(DropResult.DROPPED, DropResult.NO_ANSWER)) {
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val room = if (isOpen) room(Pane.State.WORKING, keeps = true).also { it.look() } else null
            val back = back { listOfNotNull(room) }
            back.look()
            computer.book[id] = ada to Kept.Back(Why.LATE)
            if (room != null) room.look() else memory().run { change(id, kept().single().after(Kept.Back(Why.LATE))) }
            assertEquals("or this shows nothing", listOf("to ada" to Why.UNCERTAIN) to listOf(Why.LATE), back.shown() to memory().kept().map { it.back })
            computer.drops = answer
            back.remove(id)
            assertEquals("open: $isOpen, $answer", Triple(emptyList<Any>(), emptyList<Any>(), false), Triple(back.all, memory().kept(), back.hadGone))
            computer.book.clear()
        }
    }

    /** A look has just heard that she has it, and taken it from the disk. Its row still stood there. */
    @Test fun whatSheGotAMomentAgoIsSaid() = runBlocking {
        for (answer in listOf(DropResult.BEGUN, DropResult.NO_ANSWER)) {
            val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
            val back = back()
            back.look()
            memory().run { change(id, kept().single(), null) }
            assertEquals("or this shows nothing", listOf("to ada") to emptyList<Any>(), back.all.map { it.message.text } to memory().kept())
            computer.drops = answer
            back.remove(id)
            assertEquals("$answer", emptyList<Any>() to true, back.all to back.hadGone)
            computer.book.clear()
        }
    }

    /** The computer has let go of it, and her talk is just being read, so its words stand there a moment longer. In that moment the person takes them back into the field. */
    @Test fun whatIsTakenBackWhileItGoesStaysThePersons() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        val back = back { listOf(room) }
        back.look()
        computer.drops = DropResult.DROPPED
        val hold = CompletableDeferred<Unit>().also { computer.hold = it }
        val lists = computer.lists
        val look = launch { room.look() }
        waitsWhile { computer.lists == lists }
        val removal = launch { back.remove(id) }
        waitsWhile { back.all.isNotEmpty() }
        assertEquals("or this shows nothing", listOf(Removal.ASKED), room.kept.map(room::removalOf))
        val wish = launch { room.takeBack(id) }
        waitsWhile { room.kept.single().isRemoved }
        hold.complete(Unit)
        listOf(look, removal, wish).forEach { it.join() }
        assertEquals("to ada" to emptyList<Any>(), room.draft to room.kept)
    }

    /** They were meant for another agent, and that came to nothing. Behind it the phone asks for them as for all others. */
    @Test fun whatWasMeantForAnotherIsAskedForAllTheSame() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        val back = back { listOf(room) }
        back.look()
        computer.drops = DropResult.UNKNOWN
        assertTrue(back.frees(id))
        computer.drops = DropResult.NO_ANSWER
        back.remove(id)
        computer.dropped.clear()
        back.look()
        assertEquals(listOf(id) to listOf("to ada" to Removal.ASKED), computer.dropped to back.removals())
        computer.drops = DropResult.DROPPED
        back.look()
        assertEquals(emptyList<Any>() to emptyList<Any>(), back.all to room.kept)
    }

    /** Between the talks that live and the disk one more opens, and has read the note as it was. */
    @Test fun aTalkThatOpensWhileItIsWrittenHasTheRemovalToo() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        var room: TalkRoom? = null
        var calls = 0
        lateinit var back: CameBack
        back = back { if (back.asks == null || room != null) listOfNotNull(room) else { calls += 1; if (calls == 2) room = room(Pane.State.WORKING, keeps = true); emptyList() } }
        back.look()
        computer.drops = DropResult.BEGUN
        back.remove(id)
        assertEquals("or this shows nothing", 2, calls)
        assertEquals(listOf(Removal.TOO_LATE) to listOf("to ada" to Removal.TOO_LATE), room!!.kept.map(room!!::removalOf) to back.removals())
        room!!.draft = "more"
        room!!.save()
        assertEquals(listOf(Removal.TOO_LATE), memory().run { kept().map { removalOf(it, atMs) } })
    }

    /** Its computer may be silent for good. The words of the other one nobody has removed, so they stay the person's. */
    @Test fun whatWasRemovedEndsAlsoWhenTheComputerStaysSilent() = runBlocking {
        val id = gives("my secret", ada, atMs)
        gives("to eve", eve, atMs + 1)
        fun lies() = memory().kept().map { Triple(it.message.text, it.back, it.isRemoved) }.toSet()
        computer.isGone = true
        computer.drops = DropResult.NO_ANSWER
        atMs = waits.untilMs + 61_000
        back().let { it.look(); assertEquals("or this shows nothing", listOf("my secret" to Why.UNCERTAIN, "to eve" to Why.UNCERTAIN), it.shown()); it.remove(id) }
        atMs = waits.untilMs + TalkMemory.TOLD_MS - 1
        back().look()
        assertEquals("until then she may still get it, so the wish stays", setOf(Triple("my secret", null, true), Triple("to eve", null, false)), lies())
        atMs += 1
        val next = back()
        next.look()
        assertEquals("nobody can say any more what became of it, and the person reads that", listOf("my secret" to Removal.TOO_LATE, "to eve" to null), next.removals())
        next.remove(id)
        assertEquals("what the person removed does not stay on the phone", setOf(Triple("to eve", null, false)), lies())
        assertEquals(false to listOf("to eve" to Why.UNCERTAIN), isOnTheDisk("my secret") to next.shown())
    }

    /** One of a silent computer, removed by the person when its time was over. */
    private suspend fun removesInSilence() {
        val id = gives("my secret", ada, atMs)
        computer.isGone = true
        computer.drops = DropResult.NO_ANSWER
        atMs = waits.untilMs + 61_000
        back().let { it.look(); it.remove(id) }
        assertEquals("or this shows nothing", listOf(true), memory().kept().map { it.isRemoved })
    }

    /** Of a computer that is not open and does not answer nobody looks for what came back. */
    @Test fun whatWasRemovedEndsAlsoAtAComputerThatIsNotOpen() = runBlocking {
        removesInSilence()
        val back = back()
        back.look()
        assertEquals(listOf("my secret" to Removal.ASKED), back.removals())
        atMs = waits.untilMs + TalkMemory.TOLD_MS
        back.endsTheOld()
        assertEquals("no look comes there", listOf("my secret" to Removal.TOO_LATE), back.removals())
        back.remove(back.all.single().message.id)
        assertEquals(emptyList<Any>() to false, back.shown() to isOnTheDisk("my secret"))
    }

    /** The app has begun anew with another computer open, and this one sleeps. What came back from it lies on the disk of the phone. */
    @Test fun aComputerThatSleepsHidesNothingThatCameBack() = runBlocking {
        val others = OtherComputers({ 0L }) {
            object : OtherComputers.Line {
                override suspend fun look(): Computer.Look = throw NoAnswer(NoAnswer.Why.LINE)
                override val back: CameBack = this@CameBackTest.back()
                override fun close() = Unit
            }
        }
        val studio = PairedComputer(listOf(Address("192.168.0.2", 8765)), "%064x".format(2), "0123456789abcdef", "studio", "key")
        gives("to ada", ada, 1, Kept.Back(Why.ENDED))
        gives("it waits there", eve, 2)
        others.look(listOf(studio))
        assertEquals("and nobody was asked for it", listOf("to ada" to Why.ENDED) to 0, others.messages.getValue(studio.id).shown() to computer.lists)
    }

    /** It waits at a computer that is not open and falls silent. Behind its time nobody knows what became of it. */
    @Test fun whoseTimeIsOverIsADoubtAlsoAtAComputerThatSleeps() = runBlocking {
        gives("to ada", ada, atMs)
        val back = back()
        back.endsTheOld()
        assertEquals("it waits still", emptyList<Any>(), back.all)
        atMs = waits.untilMs + 61_000
        back.endsTheOld()
        assertEquals(listOf("to ada" to Why.UNCERTAIN), back.shown())
    }

    /** Her talk was opened meanwhile, and writes her note itself. */
    @Test fun whatWasRemovedLeavesHerTalkToo() = runBlocking {
        removesInSilence()
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        val back = back { listOf(room) }
        back.look()
        assertEquals("until then the wish stands there", listOf(Removal.ASKED), room.kept.map(room::removalOf))
        atMs = waits.untilMs + TalkMemory.TOLD_MS
        back.look()
        assertEquals("and then what came of it", listOf(Removal.TOO_LATE), room.kept.map(room::removalOf))
        back.remove(room.kept.single().message.id)
        assertEquals("her talk has it no more", 0, room.kept.size)
        room.draft = "more"
        room.save()
        assertEquals("nor does it write it down again", "more" to emptyList<Any>(), memory().load(TalkMemory.keyOf(ada)).run { draft to kept })
    }

    /** It says in her talk still why it did not go, and stands in the note with the wish alone. */
    @Test fun oneThatFailedAndWasRemovedLeavesHerTalkToo() {
        val room = leaves(SayResult.NotSent, SayResult.AgentEnded to TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED))
        computer.isGone = true
        computer.drops = DropResult.NO_ANSWER
        val back = back { listOf(room) }
        runBlocking {
            back.look()
            val message = room.outgoing!!
            back.remove(message.id)
            atMs = message.sentMs + TalkRoom.KEPT_MS + TalkMemory.TOLD_MS - 1
            back.look()
            assertEquals("until then the wish stands there", listOf(true) to listOf("to ada" to Removal.ASKED), memory().kept().map { it.isRemoved } to back.removals())
            atMs += 1
            back.look()
            assertEquals("and then what came of it", listOf("to ada" to Removal.TOO_LATE), back.removals())
            back.remove(message.id)
        }
        assertEquals("her talk has it no more", null to emptyList<Any>(), room.outgoing to back.all)
        room.draft = "more"
        room.save()
        assertEquals("nor does it write it down again", "more" to emptyList<Any>(), memory().load(TalkMemory.keyOf(ada)).run { draft to kept })
    }

    /** The page of a doubt that nobody could read any more would be gone with the app, and with it the only word about it. */
    @Test fun behindItsTimeNothingWaitsAnyMore() = runBlocking {
        gives("to ada", ada, 1)
        computer.isGone = true
        back().let { it.look(); assertEquals("it waits there, as far as anybody knows", emptyList<Any>(), it.all) }
        atMs += TalkRoom.KEPT_MS + 61_000
        back().let { it.look(); assertEquals(listOf("to ada" to Why.UNCERTAIN), it.shown()) }
    }

    /** The app ended while it was on its way there, and she has ended as well. */
    @Test fun oneThatWasOnItsWayIsFoundToo() = runBlocking {
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0), sentMs = atMs)
        memory().save(Note(draft = "more", outgoing = message), ada.pin + "\n" + ada.process, atMs)
        computer.book[message.id] = ada to Kept.Back(Why.ENDED)
        val back = back()
        back.look()
        assertEquals(listOf("to ada" to Why.ENDED), back.shown())
        back.remove(message.id)
        assertFalse("it is written, and no look has to say so first", back.isNotWritten)
        assertEquals(Note(draft = "more"), memory().load(ada.pin + "\n" + ada.process))
    }

    /** The disk refuses. The message has gone from the page, but the next run of the app would find it, and her talk could send it. */
    @Test fun aRemovalThatIsNotOnTheDiskIsSaid() = runBlocking {
        val message = Outgoing("to ada", keep = Keep("[x]", 0), sentMs = atMs)
        memory().save(Note(draft = "more", outgoing = message), TalkMemory.keyOf(ada), atMs)
        val back = back()
        back.look()
        assertEquals(listOf("to ada" to null) to false, back.shown() to back.isNotWritten)
        // A folder in the place of the file that is written first: no note can be written, not even by one who may write everything.
        val inTheWay = folder.listFiles()!!.map { File(folder, it.name + ".next") }.onEach { assertTrue(it.mkdir()) }
        back.remove(message.id)
        assertEquals("it is hidden, and the page says why it is not certain", emptyList<Any>() to true, back.shown() to back.isNotWritten)
        assertTrue(isOnTheDisk("\"more\""))
        back.look()
        assertEquals("the disk has it still, and no talk that opens now gets it from there", Triple(true, null, true), Triple(isOnTheDisk(message.id.toString()), memory().load(TalkMemory.keyOf(ada)).outgoing, back.isNotWritten))
        back.endsTheOld()
        assertTrue("a silent computer changes nothing of it: the disk is the phone's own", back.isNotWritten)
        inTheWay.forEach { it.delete() }
        back.endsTheOld()
        assertEquals("a later look has done it", Note(draft = "more") to false, memory().load(TalkMemory.keyOf(ada)) to back.isNotWritten)
    }

    /** An earlier try can still be on its way, so the words are free only when the computer has let go of them. */
    @Test fun aDoubtIsFreeOnlyBehindTheWordOfTheComputer() = runBlocking {
        val id = gives("to ada", ada, 1, Kept.Back(Why.UNCERTAIN))
        val late = gives("to eve", eve, 2, Kept.Back(Why.LATE))
        val back = back()
        back.look()
        for ((answer, no) in listOf(DropResult.NO_ANSWER to CameBack.No.NOT_FREED, DropResult.BEGUN to CameBack.No.BEGUN)) {
            computer.drops = answer
            assertEquals("$answer", false to (id to no), back.frees(id) to back.no)
            assertEquals(listOf(Why.UNCERTAIN, Why.LATE), back.all.map { it.why })
        }
        computer.drops = DropResult.UNKNOWN
        assertEquals("the person knows that she may have read it, and the row says so still", true to Why.UNCERTAIN, back.frees(id) to back.all.first().why)
        computer.drops = DropResult.DROPPED
        assertEquals(true to null, back.frees(id) to back.no)
        back.look()
        assertEquals("it stays until its words have another place", listOf("to ada" to Why.DROPPED, "to eve" to Why.LATE), back.shown())
        computer.dropped.clear()
        assertEquals("whatever came back is free already", true to emptyList<UUID>(), back.frees(late) to computer.dropped)
    }

    /** The computer tells a new pairing nothing about the messages of the one before, and would say of each that it is dropped. */
    @Test fun whatAnEarlierPairingGaveStaysADoubt() = runBlocking {
        val message = Outgoing("to ada", tried = true, keep = Keep("[x]", 0), sentMs = atMs, pairing = "first")
        val key = ada.pin + "\n" + ada.process
        fun paired(by: String) = CameBack(computer, TalkMemory(folder, by), nowMs = { atMs })
        memory().save(Note(kept = listOf(AtTheComputer(message, waits.untilMs))), key, atMs)
        computer.book[message.id] = ada to waits
        assertEquals("it waits", emptyList<Any>(), paired("first").also { it.look() }.all)
        computer.book.clear()
        computer.lists = 0
        val back = paired("second")
        back.look()
        assertEquals("nobody is asked for it", 0 to listOf("to ada" to Why.UNCERTAIN), computer.lists to back.shown())
        assertTrue("the person has read that it is a doubt", back.frees(message.id))
        assertEquals(emptyList<UUID>() to listOf("to ada" to Why.UNCERTAIN), computer.dropped to back.shown())
        computer.drops = DropResult.NO_ANSWER
        back.remove(message.id)
        assertEquals("no answer could tell more", Triple(null, emptyList<Any>(), emptyList<Any>()), Triple(back.no, back.all, memory().kept()))
    }

    /** Whoever has ended has no terminal to look at. The list names a message for a day alone, and behind that her own note says whose it was. */
    @Test fun aDoubtKnowsWhetherSheHasEnded() = runBlocking {
        gives("to ada", ada, 1, Kept.Back(Why.UNCERTAIN))
        gives("to eve", eve, 2, Kept.Back(Why.UNCERTAIN))
        var running: Set<AgentId>? = null
        fun said() = runBlocking { CameBack(computer, memory(), nowMs = { atMs }) { running }.also { it.look() }.all.map { it.agent to it.hasEnded } }
        assertEquals("nobody can say it", listOf(ada to false, eve to false), said())
        running = setOf(eve)
        assertEquals(listOf(ada to true, eve to false), said())
        computer.book.clear()
        assertEquals("the list names none of them", listOf(null to true, eve to false), said())
        running = null
        assertEquals(listOf(null to false, null to false), said())
    }

    @Test fun nobodyHasEndedWhileOneIsNotCertain() {
        fun pane(agent: AgentId?, isAgent: Boolean = true) = Pane("%0", "her", if (isAgent) "claude" else null, Pane.State.IDLE, null, false, agent?.let { Reach(it, true, null, false, null, emptyList()) })
        fun running(vararg panes: Pane) = CameBack.running(listOf(Session("s", "s", panes.toList())))
        assertEquals(setOf(ada), running(pane(ada), pane(null, isAgent = false)))
        assertEquals(null, running(pane(ada), pane(null)))
    }

    /** He writes on Friday, she ends, and he opens the app on Sunday. */
    @Test fun behindItsLastDayItStaysThereAndNobodyAsksAnyMore() = runBlocking {
        val id = gives("to ada", ada, atMs)
        computer.book -= id
        atMs = waits.untilMs + TalkMemory.TOLD_MS + 1
        TalkMemory(folder).prune(nowMs = atMs + 40 * 86_400_000L)
        val back = back()
        back.look()
        val lists = computer.lists
        back.look()
        assertEquals(listOf("to ada" to Why.UNCERTAIN) to lists, back.shown() to computer.lists)
        assertEquals("also in the next app, without a word of the computer", listOf("to ada" to Why.UNCERTAIN), back().also { computer.isGone = true; it.look() }.shown())
    }

    /** She has ended, and her talk stands in memory still. Her field and the one of another agent would both have the words. */
    @Test fun wordsThatAreGivenOnDoNotComeBackToHer() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.UNCERTAIN))
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs })
        val back = back { listOf(room) }
        back.look()
        assertTrue(back.frees(id))
        computer.book[id] = ada to Kept.Back(Why.DROPPED)
        back.look()
        assertEquals("" to listOf("to ada" to Why.DROPPED), room.draft to back.shown())
        back.remove(id)
        assertEquals(0 to 0, room.kept.size to back.all.size)
    }

    /** The words stay in the note when it cannot be written, and the page said that they are gone. */
    @Test fun whatCouldNotBeRemovedGoesWithTheNextLook() = runBlocking {
        val key = ada.pin + "\n" + ada.process
        memory().save(Note(draft = "still writing"), key, atMs)
        val id = gives("to ada", ada, 1, Kept.Back(Why.LATE))
        val inTheWay = File(folder, folder.listFiles()!!.single().name + ".next/x").also { it.mkdirs() }
        val back = back()
        back.look()
        back.remove(id)
        back.look()
        assertEquals("the note could not be written, and the page says so", Triple(0, true, true), Triple(back.all.size, isOnTheDisk(id.toString()), back.isNotWritten))
        inTheWay.parentFile!!.deleteRecursively()
        back.look()
        assertEquals(Triple(0, false, false), Triple(back.all.size, isOnTheDisk(id.toString()), back.isNotWritten))
        assertEquals(Note(draft = "still writing"), memory().load(key))
    }

    /** Her page has just opened, and her note could not be read yet. */
    @Test fun aRoomThatHasNotReadItsNoteHidesNothing() = runBlocking {
        gives("to ada", ada, 1, Kept.Back(Why.LATE))
        val note = folder.listFiles()!!.single()
        val aside = File(place.root, "aside")
        assertTrue(note.renameTo(aside))
        note.mkdir()
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs })
        assertTrue(note.delete() && aside.renameTo(note))
        val back = back { listOf(room) }
        back.look()
        assertEquals(listOf("to ada" to Why.LATE), back.shown())
    }

    /** Her room keeps them in memory and writes its note anew: whoever goes past it would be overwritten. */
    @Test fun aTalkThatLivesKnowsBetterThanItsNote() = runBlocking {
        val id = gives("to ada", ada, 1)
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
        val back = back { listOf(room) }
        back.look()
        assertEquals(emptyList<Any>(), back.all)
        computer.book[id] = ada to Kept.Back(Why.CLEARED)
        back.look()
        assertEquals("once, and not also from the note", listOf(CameBack.One(room.kept.single().message, Why.CLEARED, ada, "ada", canBeAsked = true)), back.all)
        back.remove(id)
        assertEquals(emptyList<Any>() to emptyList<Any>(), room.kept to back.all)
        room.save()
        val other = gives("again", ada, 2, Kept.Back(Why.LATE))
        val next = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
        val again = back { listOf(next) }
        again.look()
        assertEquals(listOf("again" to Why.LATE), again.shown())
        next.takeBack(other)
        assertEquals("it is in the field, and the Inbox says nothing any more", "again" to emptyList<Any>(), next.draft to again.all)
        assertEquals("nothing comes back out of the room", emptyList<Any>(), memory().kept())
    }

    /** Its page is closed, and the phone still brings it there: the Inbox says so. Whoever removes it there has decided. */
    @Test fun oneThatStillGoesIsNamedUntilThePersonDecides() = runBlocking {
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
        computer.hears = SayResult.NoAnswer
        room.draft = "to ada"
        room.send("[x]")
        val message = checkNotNull(room.outgoing)
        val back = back { listOf(room) }
        back.look()
        assertEquals(listOf(CameBack.One(message, Why.UNCERTAIN, ada, going = TalkRoom.Fate.Unsure, canBeAsked = true)), back.all)
        val calls = computer.lists
        computer.hears = null
        val next = back()
        next.look()
        assertEquals("behind a new start nobody has opened her talk, and the computer was only asked", listOf<TalkRoom.Fate?>(null) to calls + 1, next.all.map { it.going } to computer.lists)
        computer.hears = SayResult.NoAnswer
        computer.isGone = true
        computer.drops = DropResult.NO_ANSWER
        back.remove(message.id)
        assertEquals("the computer is silent, so it stays", listOf<TalkRoom.Fate?>(null) to null, back.all.map { it.going } to room.going)
    }

    /** The list of the computer does not know it yet. With two of them on their way nobody could tell which is for whom. */
    @Test fun oneThatStillGoesSaysForWhomItIs() = runBlocking {
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
        computer.hears = SayResult.NoAnswer
        room.draft = "to ada"
        room.send("[x]")
        var name: String? = "ada-2"
        val back = CameBack(computer, memory(), { listOf(room) }, { atMs }, calls = { agent -> name.takeIf { agent == ada } })
        back.look()
        assertEquals(listOf(TalkRoom.Fate.Unsure to "ada-2"), back.all.map { it.going to it.name })
        name = null
        back.look()
        assertEquals("nobody knows it", listOf<String?>(null), back.all.map { it.name })
    }

    /** Before anybody has looked. And whoever stops it then still finds it there. */
    @Test fun oneThatStillGoesIsNamedFromTheFirstMoment() = runBlocking {
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
        computer.hears = SayResult.NoAnswer
        room.draft = "to ada"
        room.send("[x]")
        val back = back { listOf(room) }
        assertEquals(listOf<TalkRoom.Fate?>(TalkRoom.Fate.Unsure), back.all.map { it.going })
        computer.drops = DropResult.NO_ANSWER
        back.remove(room.outgoing!!.id)
        assertEquals("it goes no more, and nobody knows whether she has it", listOf(Why.UNCERTAIN to null), back.all.map { it.why to it.going })
    }

    /** The computer is silent all the time, and nobody opens her talk. */
    @Test fun behindTheTwoHoursNothingIsOnItsWay() = runBlocking {
        for ((hears, end) in listOf(SayResult.NotSent to (null to TalkRoom.Fate.Failed(TalkRoom.Failure.LATE)), SayResult.NoAnswer to (Why.UNCERTAIN to null))) {
            val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
            computer.hears = hears
            room.draft = "to ada"
            room.send("[x]")
            val id = room.outgoing!!.id
            computer.isGone = true
            val back = back { listOf(room) }
            atMs += TalkRoom.KEPT_MS - 1
            back.look()
            assertEquals("$hears: until then it is", true, back.all.single().going.let { it == TalkRoom.Fate.Unsure || it is TalkRoom.Fate.Waiting })
            atMs += 1
            back.look()
            val now = listOf(id to end)
            assertEquals("$hears", now, back.all.map { it.message.id to (it.why to it.going) })
            computer.isGone = false
            // From here on a call would be an error of this test.
            computer.hears = null
            back.look()
            assertEquals("$hears: and nothing goes when the computer is there again", now, back.all.map { it.message.id to (it.why to it.going) })
            room.forgets(id)
        }
    }

    /** She has ended, and the computer is silent now. That nothing was sent is as true as before. */
    @Test fun whatFailedKeepsItsReasonWhileTheComputerIsSilent() {
        val failed = TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED)
        val room = leaves(SayResult.NotSent, SayResult.AgentEnded to failed)
        val id = room.outgoing!!.id
        val back = back { listOf(room) }
        runBlocking {
            back.look()
            computer.drops = DropResult.NO_ANSWER
            assertEquals("nobody knows whether another try is still under way", false, back.frees(id))
            assertEquals(listOf(id to failed), back.all.map { it.message.id to it.going })
            back.remove(id)
            assertEquals("whoever removed it reads what came of that", listOf(id to Removal.ASKED), back.all.map { it.message.id to it.removal })
            computer.drops = DropResult.DROPPED
            back.remove(id)
        }
        assertEquals(emptyList<Any>(), back.all)
    }

    /** The app was ended meanwhile. Whoever opens her talk to look may send it with that. */
    @Test fun whatCanStillGoSaysSoInTheInbox() = runBlocking {
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
        computer.hears = SayResult.NoAnswer
        room.draft = "to ada"
        room.send("[x]")
        val id = room.outgoing!!.id
        val next = back()
        next.look()
        assertEquals(listOf(Triple(id, Why.UNCERTAIN, true)), next.all.map { Triple(it.message.id, it.why, it.goesWhenOpened) })
        next.remove(id)
        assertEquals(emptyList<Any>(), next.all)
    }

    /** Her talk is closed. What hears [first] and [then] after it, and what the Inbox shows behind each: it has named the message, so it says how it ends. */
    private fun leaves(first: SayResult, vararg then: Pair<SayResult?, TalkRoom.Fate?>, between: () -> Unit = {}) = runBlocking {
        assertEquals("nothing is left of the one before", true, memory().save(Note(), ada.pin + "\n" + ada.process, atMs))
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
        computer.hears = first
        room.draft = "to ada"
        room.send("[x]")
        val id = room.outgoing!!.id
        val back = back { listOf(room) }
        back.look()
        for ((hears, fate) in then) {
            computer.hears = hears
            back.look()
            assertEquals("$first, then $hears", listOfNotNull(fate).map { id to it }, back.all.map { it.message.id to it.going })
            between()
        }
        room
    }

    /** The computer has no room for one more, or a full disk. */
    @Test fun aComputerThatTakesNoMoreMakesNobodyThinkThatItArrived() {
        val full = SayResult.NotReady(Refusal.Why.WORKING)
        val stands = TalkRoom.Fate.Waiting(Refusal.Why.WORKING)
        leaves(SayResult.NoAnswer, full to stands, full to stands, SayResult.Sent to null)
        leaves(SayResult.NotSent, full to stands, full to stands, SayResult.Taken(waits) to null)
    }

    /** She was asking when her page was closed, and nobody looks at her since. The computer knows whether she still does. */
    @Test fun aQuestionOfLongAgoDoesNotHoldItBack() = runBlocking {
        val reach = Reach(ada, true, null, false, null, emptyList(), keeps = true)
        val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(reach, Pane.State.WORKING); it.look() }
        computer.hears = SayResult.NoAnswer
        room.draft = "to ada"
        room.send("[x]")
        room.update(reach, Pane.State.BLOCKED)
        val back = back { listOf(room) }
        computer.hears = SayResult.NotReady(Refusal.Why.WORKING)
        back.look()
        assertEquals("or this shows nothing", listOf(room.outgoing!!.id), back.all.map { it.message.id })
        computer.hears = SayResult.Sent
        back.look()
        assertEquals("the computer was asked again, and she has it", emptyList<Any>(), back.all)
    }

    /** The phone keeps to the two hours there too, and then it says so. */
    @Test fun whatFindsNoRoomForTwoHoursCameBack() {
        val full = SayResult.NotReady(Refusal.Why.WORKING)
        leaves(SayResult.NoAnswer, full to TalkRoom.Fate.Waiting(Refusal.Why.WORKING), null to TalkRoom.Fate.Failed(TalkRoom.Failure.LATE), null to TalkRoom.Fate.Failed(TalkRoom.Failure.LATE)) { atMs += TalkRoom.KEPT_MS }
    }

    /** Nothing goes any more behind these, and nobody is asked again: [Computer.hears] is null then. */
    @Test fun oneThatFailedOnItsWayIsSaidToHaveFailed() {
        for ((hears, why) in listOf(SayResult.Clock to TalkRoom.Failure.CLOCK, SayResult.BadText to TalkRoom.Failure.BAD_TEXT, SayResult.NoFile to TalkRoom.Failure.NO_FILE, SayResult.AgentEnded to TalkRoom.Failure.ENDED)) {
            val failed = TalkRoom.Fate.Failed(why)
            val room = leaves(SayResult.NotSent, hears to failed, null to failed)
            runBlocking { room.takeBack(room.outgoing!!.id); room.kept.forEach { room.forgets(it.message.id) } }
            assertEquals("$why: the person has it back", null, room.going)
            room.draft = ""
            room.save()
        }
    }

    /** No page of hers is left. Its words can go to somebody else from here, and they leave the list when the person says so. */
    @Test fun whatNeverReachedOneWhoHasEndedCanBeGivenOn() {
        val room = leaves(SayResult.NotSent, SayResult.AgentEnded to TalkRoom.Fate.Failed(TalkRoom.Failure.ENDED))
        val id = room.outgoing!!.id
        val back = back { listOf(room) }
        runBlocking {
            back.look()
            assertEquals("the words are free", true, back.frees(id))
            assertEquals("and stay until they stand elsewhere", listOf(Triple(id, Why.DROPPED, null)), back.all.map { Triple(it.message.id, it.why, it.going) })
            assertEquals("her field has not got them", "", room.draft)
            back.remove(id)
            back.look()
        }
        assertEquals(emptyList<Any>() to null, back.all to room.going)
    }

    /** It had no room, and then it falls silent: now the line is what is missing, and the app has to stay open. */
    @Test fun theRowDoesNotCallASilentComputerReached() = runBlocking {
        val room = leaves(SayResult.NotSent, SayResult.NotReady(Refusal.Why.WORKING) to TalkRoom.Fate.Waiting(Refusal.Why.WORKING))
        val back = back { listOf(room) }
        val said = listOf(false, true, false).map { isGone ->
            computer.isGone = isGone
            back.look()
            back.all.map { it.going to it.isReached }
        }
        assertEquals(listOf(true, false, true).map { listOf(TalkRoom.Fate.Waiting(Refusal.Why.WORKING) to it) }, said)
    }

    /** The computer keeps nothing for her any more, so her open page gives it in the old way, and nobody knows what came of it. */
    @Test fun whatIsNotCertainAnyMoreIsNotAskedForAgain() = runBlocking {
        val room = leaves(SayResult.NotSent, SayResult.NotSent to TalkRoom.Fate.Waiting(Refusal.Why.UNKNOWN))
        room.update(Reach(ada, true, null, false, null, emptyList(), keeps = false), Pane.State.IDLE)
        computer.hears = SayResult.Uncertain
        room.look()
        assertEquals("or this shows nothing", TalkRoom.Fate.Uncertain, room.fate)
        val back = back { listOf(room) }
        val lists = computer.lists
        back.look()
        assertEquals("the row stays, for the person decides", listOf(room.outgoing!!.id to Why.UNCERTAIN), back.all.map { it.message.id to it.why })
        assertEquals("nothing is left to do for it", lists, computer.lists)
    }

    /** The first word was a no already, and the line was never gone. The person has left her talk since. */
    @Test fun whatWasNotTakenAtOnceIsNamedAndGoes() = runBlocking {
        for (why in listOf(Refusal.Why.WORKING, Refusal.Why.UNKNOWN)) {
            val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
            computer.hears = SayResult.NotReady(why)
            room.draft = "to ada"
            room.send("[x]")
            val id = room.outgoing!!.id
            val back = back { listOf(room) }
            back.look()
            assertEquals("the line is there", listOf(Triple(id, TalkRoom.Fate.Waiting(why), true)), back.all.map { Triple(it.message.id, it.going, it.isReached) })
            computer.hears = SayResult.Taken(waits)
            back.look()
            assertEquals("the computer has it, and the look asked once more with the same id", emptyList<Any>() to listOf(id), back.all to room.kept.map { it.message.id })
            assertEquals(true, memory().save(Note(), ada.pin + "\n" + ada.process, atMs))
        }
    }

    /** The control: whatever went at once is never named. One that found no room is, and the row says truly whether anything brings it there. */
    @Test fun onlyWhatStayedOnThePhoneIsNamed() = runBlocking {
        for ((hears, stays) in listOf(SayResult.Sent to null, SayResult.Taken(waits) to null, SayResult.NotReady(Refusal.Why.WORKING) to TalkRoom.Fate.Waiting(Refusal.Why.WORKING))) {
            val room = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING); it.look() }
            computer.hears = hears
            room.draft = "to ada"
            room.send("[x]")
            val back = back { listOf(room) }
            atMs += 60_000
            back.look()
            assertEquals("$hears", listOfNotNull(stays), back.all.map { it.going })
            if (stays != null) {
                val (tries, isHeld) = computer.tries to back.all.single().isHeld
                back.look()
                assertEquals("it goes with this look, unless the row says that it is held", isHeld, computer.tries == tries)
            }
            assertEquals(true, memory().save(Note(), ada.pin + "\n" + ada.process, atMs))
        }
    }

    /** Nobody opened her talk since, and the app begins anew. The computer names it for a day alone. */
    @Test fun whatSheHasIsNoDoubtInTheNextRun() = runBlocking {
        leaves(SayResult.NoAnswer, SayResult.Sent to null)
        val next = back()
        next.look()
        assertEquals(emptyList<Any>(), next.all)
        assertFalse(isOnTheDisk("[x]"))
    }

    /** The look has read her note already, and her talk reads it now too. The Inbox draws each by its id, so two of one would end the app. */
    @Test fun aTalkThatOpensDuringTheLookMakesNoSecondRow() = runBlocking {
        val id = gives("to ada", ada, atMs, Kept.Back(Why.LATE))
        val rooms = mutableListOf<TalkRoom>()
        val back = CameBack(computer, memory(), { rooms }, { atMs }) { rooms += TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }); setOf(ada) }
        back.look()
        assertEquals("or this shows nothing", listOf(id), rooms.single().kept.map { it.message.id })
        assertEquals(listOf(Triple(id, Why.LATE, ada)), back.all.map { Triple(it.message.id, it.why, it.agent) })
    }

    /** A computer that is not open is asked with the look that is made there anyway, and only while the phone remembers something. */
    @Test fun anotherComputerIsAskedToo() = runBlocking {
        val others = OtherComputers({ 0L }) {
            object : OtherComputers.Line {
                override suspend fun look() = Look(emptyList(), null)
                override val back: CameBack = this@CameBackTest.back()
                override fun close() = Unit
            }
        }
        val studio = PairedComputer(listOf(Address("192.168.0.2", 8765)), "%064x".format(2), "0123456789abcdef", "studio", "key")
        others.look(listOf(studio))
        assertEquals(0 to setOf(studio.id), computer.lists to others.messages.keys)
        gives("to ada", ada, 1, Kept.Back(Why.ENDED))
        others.look(listOf(studio))
        assertEquals(listOf("to ada" to Why.ENDED), others.messages.getValue(studio.id).shown())
        others.are(emptyList())
        assertEquals("whoever is taken off takes them along", emptyMap<Any, Any>(), others.messages)
    }

    /** The list of that computer is slow, and meanwhile the person opens it. The words of its projects neither wait for that nor come back behind it. */
    @Test fun aSlowListBringsNoProjectBack() = runBlocking {
        val mine = ProjectWord("g".repeat(22), "main", true)
        val her = Pane("%0", "her", "claude", Pane.State.IDLE, null, false, Reach(null, false, null, false, null, emptyList(), project = mine))
        val others = OtherComputers({ 0L }) {
            object : OtherComputers.Line {
                override suspend fun look() = Look(listOf(Session("s", "s", listOf(her))), null)
                override val back: CameBack = this@CameBackTest.back()
                override fun close() = Unit
            }
        }
        gives("to ada", ada, 1)
        val hold = CompletableDeferred<Unit>().also { computer.hold = it }
        val look = launch { others.look(listOf(PairedComputer(listOf(Address("192.168.0.2", 8765)), "%064x".format(2), "0123456789abcdef", "studio", "key"))) }
        waitsWhile { computer.lists == 0 }
        assertEquals("they do not wait", 1, others.same(mine).size)
        others.are(emptyList())
        hold.complete(Unit)
        look.join()
        assertEquals("it is open now", emptyList<Any>(), others.same(mine))
    }

    private fun room(state: Pane.State = Pane.State.IDLE, keeps: Boolean = false) = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = keeps), state) }
    /** What the computer has taken at once is not on its way any more. */
    private suspend fun TalkRoom.gives(words: String, line: String = ""): UUID { draft = words; send(line); return (outgoing ?: kept.last().message).id }

    /** The app ended before the computer had a word of them, and it keeps none. */
    @Test fun whatOnlyThePhoneKnowsStandsThereToo() = runBlocking {
        val tried = Outgoing("tried", tried = true)
        memory().save(Note(outgoing = tried), TalkMemory.keyOf(ada), atMs)
        memory().save(Note(draft = "more", outgoing = Outgoing("waits")), TalkMemory.keyOf(eve), atMs)
        memory().save(Note(draft = "build it", outgoing = Outgoing("build it", tried = true, project = "garden")), TalkMemory.NEW_TASK, atMs)
        var running: Set<AgentId>? = null
        val back = CameBack(computer, memory(), nowMs = { atMs }, calls = { mapOf(eve to "eve")[it] }, agents = { running })
        back.look()
        assertEquals("the new task has a page of its own", setOf("tried" to Why.UNCERTAIN, "waits" to null), back.shown().toSet())
        assertTrue("nobody knows whose they are", back.all.none { it.hasEnded || it.agent != null })
        running = setOf(eve)
        back.look()
        val (first, other) = back.all.sortedBy { it.message.text }
        assertEquals(listOf(null, null, true), listOf(first.agent, first.name, first.hasEnded))
        assertEquals(listOf(eve, "eve", false), listOf(other.agent, other.name, other.hasEnded))
        assertEquals("a computer that has none of them is not asked", 0, computer.lists)
        assertTrue(back.frees(tried.id))
        for (one in back.all) back.remove(one.message.id)
        back.look()
        assertEquals("nor when they go", emptyList<Any>() to emptyList<UUID>(), back.all to computer.dropped)
        assertEquals(Note() to Note(draft = "more"), memory().load(TalkMemory.keyOf(ada)) to memory().load(TalkMemory.keyOf(eve)))
        assertEquals("build it", memory().load(TalkMemory.NEW_TASK).outgoing?.text)
    }

    /** With one tap in the Inbox, and as if it had been sent in her talk. */
    @Test fun whatNeverLeftGoesByAWordOfThePerson() = runBlocking {
        computer.hears = SayResult.Sent
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs - 86_400_000)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(keeps = true)
        assertFalse("another one", room.sendWhatNeverLeft(UUID.randomUUID(), "[x]"))
        assertEquals(0, computer.tries)
        assertTrue(room.sendWhatNeverLeft(never.id, "[yesterday]", "[yesterday, late]"))
        assertEquals(1 to "", computer.tries to room.draft)
        assertEquals("she hears when it was written, and of all that she has said since", Keep("[yesterday, late]", 7, always = true, talk = "r"), computer.keep?.copy(oldMs = null))
        assertEquals("and the computer counts its two hours from now", 0L, computer.keep?.oldMs)
        assertFalse("once", room.sendWhatNeverLeft(never.id, "[x]"))
        assertEquals(1, computer.tries)
    }

    /** She asks something, so her card stands in the hive and her talk lives. Nobody has opened her page, and in the field of somebody who ends nobody would look for the words. */
    @Test fun whatNeverLeftStaysInTheInboxUntilHerPageOpens() = runBlocking {
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs - 86_400_000)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(Pane.State.BLOCKED, keeps = true)
        val back = back { listOf(room) }
        repeat(2) { back.look() }
        val said = listOf("to ada" to null)
        assertEquals("" to said, room.draft to back.shown())
        room.save()
        assertEquals("she has ended, and the app began anew", said, back().also { it.look() }.shown())
        room.look()
        assertEquals("her page stands there", "to ada" to emptyList<Any>(), room.draft to back.also { it.look() }.all)
        room.save()
        assertEquals("and the words are in one place", Triple("to ada", null, 0), memory().load(TalkMemory.keyOf(ada)).run { Triple(draft, outgoing, kept.size) })
    }

    /** So many places hold the words, as the next run of the app would find them. */
    private fun places() = memory().load(TalkMemory.keyOf(ada)).run { listOfNotNull(outgoing?.text, draft.takeIf { it.isNotEmpty() }) + kept.map { it.message.text } }

    /** The note is the only truth: it is written in one piece, and the app can end before that and behind it. */
    @Test fun whatNeverLeftIsInOnePlaceWheneverTheAppEnds() = runBlocking {
        memory().save(Note(source = "r", outgoing = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)), TalkMemory.keyOf(ada), atMs)
        val room = room(Pane.State.BLOCKED, keeps = true)
        val back = back { listOf(room) }
        fun shown() = listOf(room.draft, back.all.joinToString { it.message.text })
        assertEquals("nobody has opened her page", listOf("", "to ada") to listOf("to ada"), shown() to places())
        val hold = CompletableDeferred<Unit>().also { computer.hold = it }
        val page = launch { room.looks(60_000) }
        while (!room.isWatched) yield()
        assertEquals("her page stands there, and the computer has not said anything yet", listOf("to ada", "") to listOf("to ada"), shown() to places())
        assertNull("the field has them", memory().load(TalkMemory.keyOf(ada)).outgoing)
        hold.complete(Unit)
        page.cancelAndJoin()
        assertEquals("and it is closed again", listOf("to ada", "") to listOf("to ada"), shown() to places())
    }

    /** Then the field on the glass is a copy, and the next run finds them where they were. */
    @Test fun whatNeverLeftStaysInTheNoteWhenThatCannotBeWritten() = runBlocking {
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(keeps = true)
        assertTrue(folder.setWritable(false))
        try {
            assumeFalse("for root every folder can be written", File(folder, "probe").run { try { createNewFile() } catch (_: IOException) { false } })
            room.look()
            assertEquals(Triple("to ada", true, false), Triple(room.draft, room.isNotSaved, room.isWritten))
            assertEquals("the app ends now", listOf("to ada") to never.id, places() to memory().load(TalkMemory.keyOf(ada)).outgoing?.id)
        } finally { folder.setWritable(true) }
        room.save()
        assertEquals(listOf("to ada") to null, places() to memory().load(TalkMemory.keyOf(ada)).outgoing)
    }

    /** Another computer opens, all are stopped, a month passes, the pairing ends: each of them has to know that words lie here. */
    @Test fun whoeverAsksForWordsHearsOfWhatNeverLeft() = runBlocking {
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(keeps = true)
        val back = back { listOf(room) }
        fun stands(why: String) {
            assertTrue(why, room.hasWords)
            room.save()
            assertTrue(why, room.isWritten)
            assertEquals(why, listOf("to ada" to null) to listOf("to ada"), back.shown() to places())
            assertTrue(why, memory().lying().isOnlyHere)
        }
        stands("nobody has touched it")
        assertFalse("another computer opens, and nothing goes on from here", room.staysBehind())
        stands("another computer is open")
        room.isOpenedAgain()
        room.holdsBack()
        stands("all are stopped")
        assertFalse("nobody has it, so she can get one to several, and she can end", TalkRoom.isInDoubt(ada, memory()))
        memory().prune(nowMs = atMs + 40 * 86_400_000L)
        stands("forty days later")
        assertEquals("nothing goes by itself", 0, computer.tries)
        room.look()
        assertTrue("in the field they are words as well", room.hasWords)
        room.draft = ""
        assertFalse("the person has deleted them", room.hasWords)
    }

    /** What all were stopped for lies in her note until her page opens. It is not sent either. */
    @Test fun whatWasStoppedIsAmongTheWordsThatLieThere() = runBlocking {
        val room = room(keeps = true)
        room.look()
        computer.hears = SayResult.NotSent
        room.gives("to ada", "[x]")
        room.holdsBack()
        assertEquals("" to listOf("to ada" to Why.DROPPED), room.draft to room.kept.map { it.message.text to it.back })
        assertTrue(room.hasWords)
    }

    /** Another app has shared something with her, or a draft lies there. Her page puts both into the field, the older words first, as ever. */
    @Test fun herPageOpensWhileSomethingElseStandsInTheField() = runBlocking {
        computer.hears = SayResult.Sent
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(keeps = true)
        val back = back { listOf(room) }
        room.add("shared")
        assertEquals("shared" to listOf("to ada" to null), room.draft to back.shown())
        assertFalse("and nothing goes before the person has seen both", room.canSend)
        assertFalse(room.sendWhatNeverLeft(never.id, "[x]"))
        assertEquals("they do not go with one tap, and stand where they stood", "shared" to listOf("to ada" to null), room.draft to back.shown())
        room.look()
        assertEquals("to ada\nshared" to emptyList<Any>(), room.draft to back.all)
        assertEquals("in the note too", listOf("to ada\nshared") to 0, places() to computer.tries)
        assertTrue(room.canSend)
    }

    /** Her talk lives, and nobody has opened her page. */
    @Test fun whatNeverLeftIsRemovedWhileHerTalkLives() = runBlocking {
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(keeps = true)
        val back = back { listOf(room) }
        back.look()
        back.remove(never.id)
        assertEquals(emptyList<Any>() to emptyList<String>(), back.all to places())
        room.look()
        assertEquals("her page opens", Triple("", false, 0), Triple(room.draft, room.hasWords, computer.tries))
        assertEquals("nobody but the phone had it", emptyList<UUID>(), computer.dropped)
        assertEquals(emptyList<String>(), places())
    }

    /** The person can turn back on the way to another agent. Only when the words stand there they go from here. */
    @Test fun whatNeverLeftIsGivenToAnotherAgent() = runBlocking {
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(keeps = true)
        val back = back { listOf(room) }
        back.look()
        assertTrue(back.frees(never.id))
        assertEquals("nobody was chosen yet", listOf("to ada" to null) to listOf("to ada"), back.shown() to places())
        back.remove(never.id)
        room.look()
        assertEquals("another agent has them", Triple("", emptyList<Any>(), emptyList<String>()), Triple(room.draft, back.all, places()))
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val next = room(keeps = true)
        assertTrue(back { listOf(next) }.also { it.look() }.frees(never.id))
        next.look()
        assertEquals("the person has turned back, and opens her page", "to ada", next.draft)
    }

    /** The one tap of the Inbox works as before while her talk lives for a question that is over. */
    @Test fun whatNeverLeftGoesByOneTapAlsoWhenHerTalkLives() = runBlocking {
        computer.hears = SayResult.Sent
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room(keeps = true)
        back { listOf(room) }.look()
        assertTrue(room.sendWhatNeverLeft(never.id, "[x]"))
        assertEquals(Triple(1, "", null), Triple(computer.tries, room.draft, memory().load(TalkMemory.keyOf(ada)).outgoing))
    }

    /** The words of another agent were in it: they go to the letter as they were written, and never over a card that lies in the field by then. */
    @Test fun whatNeverLeftWithACardGoesAsItWas() = runBlocking {
        computer.hears = SayResult.Sent
        val head = "[Another agent wrote]"
        fun words(what: String) = checkNotNull(WordsOfAnother.of(head, "eve", "25 December, 14:38", what))
        val never = Outgoing(words("All tests pass.").message("Is that so?")!!, keep = Keep("[old]", 7, talk = "r"), sentMs = atMs)
        fun room() = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }, heads = listOf(head)).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.IDLE) }
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val other = room()
        other.lays(words("So it is."))
        assertFalse(other.sendWhatNeverLeft(never.id, "[x]"))
        assertEquals("the new words have the place that the person gave them, and the line of their own is left", Triple(words("So it is.").marked, "Is that so?", null), Triple(other.card?.marked, other.draft, other.neverLeft?.id))
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        val room = room()
        assertTrue(room.sendWhatNeverLeft(never.id, "[x]"))
        assertEquals(Triple(never.text, null, ""), Triple(room.outgoing?.text, room.card, room.draft))
        assertEquals(1, computer.tries)
    }

    /** The app ends once more before it has left: it is still as old as it is. */
    @Test fun whatIsSentOnceMoreKeepsTheTimeOfItsWriting() = runBlocking {
        computer.hears = SayResult.NotSent
        val writtenMs = atMs - 86_400_000
        val never = Outgoing("to ada", keep = Keep("[old]", 7, talk = "r"), sentMs = writtenMs)
        memory().save(Note(source = "r", outgoing = never), TalkMemory.keyOf(ada), atMs)
        assertTrue(room(keeps = true).sendWhatNeverLeft(never.id, "[x]"))
        val now = checkNotNull(memory().load(TalkMemory.keyOf(ada)).outgoing)
        assertEquals(Triple(false, atMs, writtenMs), Triple(now.tried, now.sentMs, now.writtenMs))
        assertEquals(7L, now.keep?.seenMs)
    }

    /** Then her talk has to stand before the person, with the words in its field. */
    @Test fun whatNeverLeftStaysWhereSomethingIsInTheWay() = runBlocking {
        computer.hears = SayResult.Sent
        fun left(note: Note, words: String = "to ada", talk: String? = "r", sentMs: Long = atMs) = Outgoing(words, keep = Keep("[old]", 0, talk = talk), sentMs = sentMs).also { memory().save(note.copy(outgoing = it), TalkMemory.keyOf(ada), atMs) }
        suspend fun stays(why: String, never: Outgoing, room: TalkRoom = room(keeps = true)) {
            assertFalse(why, room.sendWhatNeverLeft(never.id, "[x]"))
            room.look()
            assertTrue(why, never.text in room.draft)
        }
        stays("another draft lies there", left(Note(source = "r", draft = "half a word")))
        stays("nobody knows her talk", left(Note(), talk = null))
        stays("she is in another talk", left(Note(source = "r"), talk = "s"))
        stays("nobody knows when it was written", left(Note(source = "r"), sentMs = 0))
        stays("a command", left(Note(source = "r"), "/clear"))
        stays("a computer that keeps none", left(Note(source = "r")), room())
        stays("she asks", left(Note(source = "r")), room(Pane.State.BLOCKED, keeps = true))
        val never = left(Note(source = "r"))
        stays("the person has written on", never, room(keeps = true).also { it.draft += " and more" })
        assertEquals(0, computer.tries)
    }

    /** Whoever comes back after the holidays still has to be told. */
    @Test fun oneThatNobodyWasToldOfOutlivesItsNote() {
        for ((key, tried) in listOf("a" to true, "b" to false, TalkMemory.NEW_TASK to true)) memory().save(Note(outgoing = Outgoing(key, tried = tried)), key, atMs)
        memory().prune(nowMs = atMs + 40 * 86_400_000L)
        assertEquals(setOf("a", "b"), memory().inHand().map { it.text }.toSet())
        assertEquals("a new task goes with its note, as before", Note(), memory().load(TalkMemory.NEW_TASK))
    }

    /** While her page is there it goes by itself, and the person sees it there. */
    @Test fun oneThatWaitsStandsThereWhenHerPageIsLeft() = runBlocking {
        val room = room(Pane.State.WORKING)
        val back = back { listOf(room) }
        room.look()
        val page = launch { room.looks(5) }
        waitsWhile { !room.isWatched }
        room.gives("to ada")
        atMs += 60_000
        back.look()
        assertEquals("her page says it", emptyList<Any>(), back.all)
        page.cancel()
        page.join()
        assertEquals("at once, before the next look", listOf(Triple("to ada", null, ada)), back.all.map { Triple(it.message.text, it.why, it.agent) })
        back.look()
        assertEquals("once, and not also from the note", 1, back.all.size)
        room.takeBack()
        assertEquals("to ada" to emptyList<Any>(), room.draft to back.all)
        val more = room.gives("and more")
        atMs += 59_999
        back.look()
        assertEquals("it may still be about to go", emptyList<Any>(), back.all)
        atMs += 1
        back.look()
        assertEquals(listOf(more), back.all.map { it.message.id })
        back.remove(more)
        assertEquals(Triple(null, emptyList<Any>(), emptyList<Any>()), Triple(room.outgoing, back.all, memory().inHand()))
        assertEquals("nothing left the phone", 0, computer.tries)
    }

    /** Her talk would ask for the same message again when it opens, and two agents would have it. */
    @Test fun aLostAnswerIsADoubtAndGoesToOneAlone() = runBlocking {
        computer.hears = SayResult.NoAnswer
        val room = room()
        val back = back { listOf(room) }
        room.look()
        val id = room.gives("to ada")
        assertEquals(listOf("to ada" to Why.UNCERTAIN), back.shown())
        room.look()
        assertEquals("her talk asks again", 2, computer.tries)
        assertTrue(back.frees(id))
        room.look()
        assertEquals("and no more behind that", 2 to listOf("to ada" to Why.UNCERTAIN), computer.tries to back.shown())
    }

    /** Its files keep it in the list when the words have gone to another agent, and within two hours her talk would send it. */
    @Test fun whatIsGivenOnDoesNotGoToHerAsWell() = runBlocking {
        computer.hears = SayResult.Sent
        val room = room(Pane.State.WORKING)
        val back = back { listOf(room) }
        room.look()
        val id = room.gives("to ada")
        atMs += 60_000
        back.look()
        assertTrue(back.frees(id))
        room.update(Reach(ada, true, null, false, null, emptyList()), Pane.State.IDLE)
        room.look()
        assertEquals("she is ready, and nothing goes", 0, computer.tries)
        val given = TalkRoom.Fate.Failed(TalkRoom.Failure.GIVEN_ON)
        assertEquals(given to given, room.fate to back.all.single().going)
        room.takeBack()
        assertEquals("the person can still send it to her", "to ada", room.draft)
    }

    /** Then it does not go any more when her talk opens, so nobody is told that it does. */
    @Test fun oneThatWaitedTooLongIsNotSaidToWait() = runBlocking {
        val room = room(Pane.State.WORKING)
        val back = back { listOf(room) }
        room.look()
        room.gives("to ada")
        atMs += TalkRoom.KEPT_MS + 1
        val late = TalkRoom.Fate.Failed(TalkRoom.Failure.LATE)
        assertEquals(listOf(late), back.all.map { it.going })
        room.look()
        assertEquals("her talk says the same", late to listOf(late), room.fate to back.all.map { it.going })
    }

    /** The computer has had it once, and its book is another one now. She may have read it, also when she has ended since. */
    @Test fun whatTheComputerOnceHadIsNeverSaidNotToHaveArrived() = runBlocking {
        computer.hears = SayResult.Taken(waits)
        val room = room(keeps = true)
        room.look()
        val id = room.gives("to ada", "[x]")
        assertEquals("or this shows nothing", listOf(id), room.kept.map { it.message.id })
        computer.book.clear()
        var isThere = true
        val back = CameBack(computer, memory(), { if (isThere) listOf(room) else emptyList() }, { atMs }, agents = { emptySet() })
        atMs += 60_000
        room.save()
        isThere = false
        back.look()
        assertEquals(listOf(Triple(Why.UNCERTAIN, null, true)), back.all.map { Triple(it.why, it.going, it.hasEnded) })
    }

    /** Its silence proves nothing. What the phone was about to send is a doubt, and what it never tried is still here. */
    @Test fun aSilentComputerMakesNoDoubtCertain() = runBlocking {
        computer.hears = SayResult.NoAnswer
        computer.isGone = true
        for (keeps in listOf(true, false)) {
            val room = room(keeps = keeps)
            room.look()
            val id = room.gives("to ada", if (keeps) "[x]" else "")
            atMs += 60_000
            val back = back { listOf(room) }
            back.look()
            assertEquals("keeps: $keeps", listOf(Triple(Why.UNCERTAIN, TalkRoom.Fate.Unsure, false)), back.all.map { Triple(it.why, it.going, it.goesWhenOpened) })
            room.forgets(id)
            room.save()
        }
        val room = room(Pane.State.WORKING)
        room.look()
        room.gives("not yet")
        atMs += 60_000
        val back = back { listOf(room) }
        back.look()
        assertEquals(listOf(Triple(null, true, false)), back.all.map { Triple(it.why, it.isHeld, it.goesWhenOpened) })
    }

    /** Only where nobody has to do more than that. */
    @Test fun herTalkIsPromisedToSendItOnlyWhereItDoes() = runBlocking {
        val reach = Reach(ada, true, null, false, null, emptyList())
        for ((words, state, goes) in listOf(Triple("to ada", Pane.State.WORKING, true), Triple("/clear", Pane.State.WORKING, false), Triple("to ada", Pane.State.BLOCKED, false))) {
            val room = room(Pane.State.WORKING)
            room.look()
            val id = room.gives(words)
            room.update(reach, state)
            atMs += 60_000
            var running: Set<AgentId>? = setOf(ada)
            val back = CameBack(computer, memory(), { listOf(room) }, { atMs }, agents = { running })
            back.look()
            assertEquals("$words, $state", listOf(true to goes), back.all.map { it.isHeld to it.goesWhenOpened })
            running = null
            assertEquals("$words, $state: the hive is not live", listOf(true to false), back.all.map { it.isHeld to it.goesWhenOpened })
            atMs += TalkRoom.KEPT_MS
            back.look()
            assertEquals("$words, $state: behind the two hours", listOf(TalkRoom.Fate.Failed(TalkRoom.Failure.LATE) to false), back.all.map { it.going to it.goesWhenOpened })
            room.forgets(id)
            room.save()
        }
    }

    /** The computer keeps none for her any more, so it waits for her page. That one gives nothing of an earlier pairing. */
    @Test fun whatAnEarlierPairingGaveIsNotPromised() = runBlocking {
        computer.hears = SayResult.TakenOff
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        room.gives("to ada", "[x]")
        room.update(Reach(ada, true, null, false, null, emptyList()), Pane.State.WORKING)
        atMs += 60_000
        val said = listOf(null, "second").map { pairing ->
            val back = CameBack(computer, TalkMemory(File(place.root, "talk"), pairing = pairing), { listOf(room) }, { atMs }, agents = { setOf(ada) })
            back.look()
            back.all.map { it.isHeld to it.goesWhenOpened }
        }
        assertEquals(listOf(listOf(true to true), listOf(true to false)), said)
    }

    /** Another one of hers lies at the computer, so her talk asks for the list first and hands this one over behind it. */
    @Test fun whatWasRemovedDoesNotGoBehindTheListThatWasOnItsWay() = runBlocking {
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        computer.hears = SayResult.Taken(waits)
        val first = room.gives("first", "[x]")
        computer.book[first] = ada to waits
        computer.hears = SayResult.NotSent
        val id = room.gives("to ada", "[x]")
        val back = back { listOf(room) }
        assertEquals("or this shows nothing", listOf(id to null), back.all.map { it.message.id to it.why })
        computer.hears = SayResult.Sent
        val (tries, lists) = computer.tries to computer.lists
        val hold = CompletableDeferred<Unit>().also { computer.hold = it }
        val look = launch { room.asksForKept() }
        waitsWhile { computer.lists == lists }
        val removal = launch { back.remove(id) }
        delay(50)
        hold.complete(Unit)
        look.join()
        removal.join()
        assertEquals("nothing was handed over", tries, computer.tries)
        assertEquals(Triple(null, emptyList<Any>(), listOf(first)), Triple(room.outgoing, back.all, room.kept.map { it.message.id }))
    }

    /** The question stood there, and in that moment it left. She has it, so nothing is removed. The computer alone has it, so it is asked, and only its word ends the matter. */
    @Test fun whatLeavesWhileItIsToBeRemovedSaysSo() = runBlocking {
        val taken = SayResult.Taken(waits)
        for ((answer, drops, removal) in listOf(Triple(SayResult.Sent, DropResult.BEGUN, null), Triple(taken, DropResult.DROPPED, null), Triple(taken, DropResult.BEGUN, Removal.TOO_LATE), Triple(taken, DropResult.NO_ANSWER, Removal.ASKED))) {
            memory().save(Note(), TalkMemory.keyOf(ada), atMs)
            val room = room(Pane.State.WORKING, keeps = true)
            room.look()
            computer.hears = SayResult.NotSent
            val id = room.gives("to ada", "[x]")
            val back = back { listOf(room) }
            assertEquals("$answer: or this shows nothing", listOf(id to null), back.all.map { it.message.id to it.why })
            computer.hears = answer
            val tries = computer.tries
            room.asksForKept()
            assertEquals("$answer: it left", tries + 1, computer.tries)
            assertFalse("$answer: nobody was told so before", back.hadGone)
            computer.drops = drops
            computer.dropped.clear()
            back.remove(id, isHeld = true)
            val hasArrived = answer == SayResult.Sent
            assertEquals("$answer, $drops: the list says it", hasArrived to listOfNotNull(removal).map { "to ada" to it }, back.hadGone to back.removals())
            assertEquals("$answer, $drops: only the computer can let go of it", listOfNotNull(id.takeIf { !hasArrived }), computer.dropped)
            assertEquals("$answer, $drops: her talk", if (hasArrived) TalkRoom.Fate.Sent to emptyList() else null to listOfNotNull(removal), room.fate to room.kept.map(room::removalOf))
            back.hasReadThatItHadGone()
            assertFalse(back.hadGone)
        }
    }

    /** It lay on the phone all the time, or the person had read that it may have arrived. */
    @Test fun whatDidNotLeaveInThatMomentIsRemovedWithoutAWord() = runBlocking {
        val room = room(Pane.State.WORKING, keeps = true)
        room.look()
        computer.hears = SayResult.NotSent
        val id = room.gives("to ada", "[x]")
        val back = back { listOf(room) }
        assertEquals("or this shows nothing", listOf(id to null), back.all.map { it.message.id to it.why })
        back.remove(id, isHeld = true)
        assertEquals(Triple(false, null, emptyList<Any>()), Triple(back.hadGone, room.outgoing, back.all))
        val doubt = gives("to eve", eve, atMs, Kept.Back(Why.UNCERTAIN))
        back.look()
        assertEquals("or this shows nothing", listOf(doubt), back.all.map { it.message.id })
        back.remove(doubt)
        assertEquals(false to emptyList<Any>(), back.hadGone to back.all)
    }

    /** The notes are read by then, and her room has the same message. Its id is the key of the row. */
    @Test fun aTalkThatOpensInTheMiddleOfALookMakesNoSecondRow() = runBlocking {
        val id = gives("to ada", ada, 1, Kept.Back(Why.LATE))
        back().look()
        val room = room().also { it.look() }
        assertEquals("or this shows nothing", listOf(id), room.kept.map { it.message.id })
        var isOpen = false
        val back = CameBack(computer, memory(), { if (isOpen) listOf(room) else emptyList() }, { atMs }, agents = { isOpen = true; setOf(ada) })
        back.look()
        assertEquals(listOf(id), back.all.map { it.message.id })
    }

    /** It has read her note while that still had the message. */
    @Test fun aTalkThatOpensMeanwhileDoesNotBringItBack() = runBlocking {
        val message = Outgoing("to ada", tried = true)
        memory().save(Note(outgoing = message), TalkMemory.keyOf(ada), atMs)
        val room = room()
        val back = back { if (memory().inHand().isEmpty()) listOf(room) else emptyList() }
        back.look()
        assertEquals(listOf("to ada" to Why.UNCERTAIN), back.shown())
        back.remove(message.id)
        room.save()
        assertEquals(Triple(null, emptyList<Any>(), emptyList<Any>()), Triple(room.outgoing, back.all, memory().inHand()))
    }

    /** This one can say what became of it, so the person is not left with a doubt. */
    @Test fun aComputerThatKeepsMessagesIsAskedForTheLostOne() = runBlocking {
        computer.hears = SayResult.NoAnswer
        for (hasTalk in listOf(false, true)) {
            computer.hasTalk = hasTalk
            val room = room(keeps = true)
            val back = back { listOf(room) }
            room.look()
            val id = room.gives("to ada", "[x]")
            assertEquals(listOf("to ada" to Why.UNCERTAIN), back.shown())
            computer.book[id] = ada to waits
            back.look()
            assertEquals("a talk with a name: $hasTalk. It waits there, and needs nobody", emptyList<Any>() to listOf(id), back.all to room.kept.map { it.message.id })
            room.forgets(id)
            room.save()
        }
    }

    /** She had no talk yet, and the computer had no room. Her page asks for that one no more, so nobody is told to open it. */
    @Test fun oneForATalkWithoutANameIsADoubtInBothPlaces() = runBlocking {
        computer.hears = SayResult.NotReady(Refusal.Why.WORKING)
        computer.hasTalk = false
        val room = room(keeps = true)
        val back = back { listOf(room) }
        room.look()
        val id = room.gives("to ada", "[x]")
        assertEquals("at once, for nobody calls it not sent", listOf("to ada" to Why.UNCERTAIN), back.shown())
        room.look()
        assertEquals(listOf(Triple(id, Why.UNCERTAIN, null)), back().also { room.save(); it.look() }.all.map { Triple(it.message.id, it.why, it.going) })
        assertEquals("it was not handed over again", 1, computer.tries)
    }

    /** The same reason as in her talk, where there is a word for it. */
    @Test fun whatWasRefusedSaysWhy() = runBlocking {
        for ((answer, why) in listOf(SayResult.AgentEnded to TalkRoom.Failure.ENDED, SayResult.NoFile to TalkRoom.Failure.NO_FILE, SayResult.Changed to TalkRoom.Failure.CHANGED, SayResult.BadText to TalkRoom.Failure.BAD_TEXT)) {
            computer.hears = answer
            val room = room()
            room.look()
            val id = room.gives("to ada")
            val back = back { listOf(room) }
            assertEquals("$answer: it does not go when her talk opens, and its words are free", listOf(TalkRoom.Fate.Failed(why) to null), back.all.map { it.going to it.why })
            back.remove(id)
        }
    }

    /** A note that is not of these stays word for word. */
    @Test fun theRestOfANoteStays() = runBlocking {
        val key = ada.pin + "\n" + ada.process
        memory().save(Note(draft = "still writing"), key, atMs)
        val id = gives("to ada", ada, 1, Kept.Back(Why.LATE))
        back().also { it.look() }.remove(id)
        assertEquals(Note(draft = "still writing"), memory().load(key))
    }
}
