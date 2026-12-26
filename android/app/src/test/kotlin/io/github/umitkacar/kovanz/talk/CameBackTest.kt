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
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.OtherComputers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.id
import io.github.umitkacar.kovanz.talk.TalkMemory.AtTheComputer
import io.github.umitkacar.kovanz.talk.TalkMemory.Note
import io.github.umitkacar.kovanz.talk.TalkMemory.Outgoing
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        /** How often a message was handed over. */
        var tries = 0
        private fun answer(): SayResult { tries += 1; return checkNotNull(hears) { "nothing is sent from here" } }
        /** Its list comes when this is done. */
        var hold: CompletableDeferred<Unit>? = null
        /** What the phone still knows while the computer is asked to drop one. */
        var atTheDrop: (UUID) -> Unit = {}
        override suspend fun latest(agent: AgentId): TalkRead = if (hasTalk) TalkRead.Page(TalkPage("r", "c", emptyList(), false, null)) else TalkRead.NoTalk
        /** Her talk has a name. */
        var hasTalk = true
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = answer()
        override suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?): SayResult = answer()
        override suspend fun kept(): KeptRead {
            lists += 1
            hold?.await()
            return if (isGone) KeptRead.Lost else KeptRead.Rows(book.map { (id, one) -> Kept.Row(id, one.first, one.second, if (one.first == ada) adas else null) })
        }
        override suspend fun dropSaid(id: UUID): DropResult { atTheDrop(id); dropped += id; return drops }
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

    /** The computer has let go of it while her talk was closed. Her talk is no less certain than the Inbox, and the words are free. */
    @Test fun whatTheInboxGotBackIsInHerFieldAndNoDoubt() = runBlocking {
        val id = gives("to ada", ada, 1)
        val late = gives("too late", ada, 2, Kept.Back(Why.LATE))
        memory().change(id, memory().kept().single { it.message.id == id }.copy(isWanted = true))
        back().look()
        assertEquals("or this shows nothing", Why.DROPPED, memory().kept().single { it.message.id == id }.back)
        fun room() = TalkRoom(ada, computer, memory(), { atMs }, steadyMs = { atMs }).also { it.update(Reach(ada, true, null, false, null, emptyList(), keeps = true), Pane.State.WORKING) }
        val room = room()
        assertEquals("before any look", "to ada" to listOf(late), room.draft to room.kept.map { it.message.id })
        room.look()
        room.save()
        assertEquals("the note has it once, as words of the field", listOf(late), memory().kept().map { it.message.id })
        val next = room()
        next.look()
        assertEquals("and the next run as well", "to ada" to listOf(late), next.draft to next.kept.map { it.message.id })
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
        assertEquals("it holds back those behind it, so the computer has to know", id to 2, back.no?.first to back.all.size)
        back.isOpened()
        assertEquals("said once, not tomorrow again", null, back.no)
        val seen = mutableListOf<Any?>()
        computer.atTheDrop = { seen += back.all.size to back.asks }
        back.remove(other)
        assertEquals("it goes first, and nobody waits for the computer", listOf<Any?>(1 to null), seen)
        assertEquals("this one was not typed, so the phone alone decides", listOf("to ada" to Why.UNCERTAIN), back.shown())
        computer.drops = DropResult.DROPPED
        back.remove(id)
        assertEquals("a doubt stands there until the computer has answered", 1 to id, seen.last())
        assertEquals(null to emptyList<Any>(), back.no to back.all)
        assertEquals(emptyList<Any>(), memory().kept())
        assertEquals("no empty note stays", 0, File(place.root, "talk").listFiles()!!.size)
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
        assertEquals(Note(draft = "more"), memory().load(ada.pin + "\n" + ada.process))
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
        assertEquals("the note could not be written", 0 to 1, back.all.size to memory().kept().size)
        inTheWay.parentFile!!.deleteRecursively()
        back.look()
        assertEquals(0 to Note(draft = "still writing"), back.all.size to memory().load(key))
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
        assertEquals("once, and not also from the note", listOf(CameBack.One(room.kept.single().message, Why.CLEARED, ada, "ada")), back.all)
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
        assertEquals(listOf(CameBack.One(message, Why.UNCERTAIN, ada, going = TalkRoom.Fate.Unsure)), back.all)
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
            back.remove(id)
            assertEquals(listOf(id to failed), back.all.map { it.message.id to it.going })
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
                override suspend fun agents() = emptyList<Session>()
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
                override suspend fun agents() = listOf(Session("s", "s", listOf(her)))
                override val back: CameBack = this@CameBackTest.back()
                override fun close() = Unit
            }
        }
        gives("to ada", ada, 1)
        val hold = CompletableDeferred<Unit>().also { computer.hold = it }
        val look = launch { others.look(listOf(PairedComputer(listOf(Address("192.168.0.2", 8765)), "%064x".format(2), "0123456789abcdef", "studio", "key"))) }
        while (computer.lists == 0) delay(5)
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
        while (!room.isWatched) delay(5)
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
        while (computer.lists == lists) delay(5)
        val removal = launch { back.remove(id) }
        delay(50)
        hold.complete(Unit)
        look.join()
        removal.join()
        assertEquals("nothing was handed over", tries, computer.tries)
        assertEquals(Triple(null, emptyList<Any>(), listOf(first)), Triple(room.outgoing, back.all, room.kept.map { it.message.id }))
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
