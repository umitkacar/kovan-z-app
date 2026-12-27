package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal.Why
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkItem.Who
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.talk.TalkRoom.Failure
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A message for somebody who works, at a computer that keeps it for her. */
@RunWith(RobolectricTestRunner::class)
class WaitsAtTheComputerTest {
    /** A computer that keeps the rules of the contract: a book of those that wait, and another of those that she has. */
    private inner class Computer : TalkWay {
        val book = linkedMapOf<UUID, Kept>()
        val typed = mutableListOf<UUID>()
        val gives = mutableListOf<Triple<UUID, Keep, Boolean>>()
        /** How long ago each of these was written, as the call says it. */
        val olds = mutableListOf<Long?>()
        val taps = mutableListOf<Tap>()
        val plain = mutableListOf<String>()
        val dropped = mutableListOf<UUID>()
        /** Taken off its list, and nobody knows whether she has read them. */
        private val unknown = mutableSetOf<UUID>()
        /** What it still knows of an id that its list does not name any more. */
        val remembers = mutableMapOf<UUID, SayResult>()
        var lists = 0
        /** How often it was asked to let go of one. */
        var drops = 0
        var items = listOf(TalkItem("i1", 1_000, Who.AGENT, "Ready.", false, null, null))
        /** The name of the talk that she is in. Null: there is none that is hers for certain. */
        var talk: String? = "r"
        var isFree = false
        var isFull = false
        var losesAnswers = false
        /** The calls are still on their way, and [arrive] later. */
        var isSlow = false
        private val late = mutableListOf<() -> Unit>()
        /** What the next call hears. */
        var hears: SayResult? = null
        var isGone = false
        /** What happens while it writes its list. */
        var atTheList: () -> Unit = {}
        /** An older one than before. */
        var knowsNoList = false
        var hold: CompletableDeferred<Unit>? = null

        private fun takes(id: UUID) { if (id !in dropped && id !in typed && id !in book) book[id] = Kept.Waits(Why.WORKING, atMs + TalkRoom.KEPT_MS) }
        fun arrive() { late.forEach { it() }; late.clear() }
        fun types(id: UUID) { book[id] = Kept.Sent; typed += id; items = items + TalkItem("said-$id", atMs, Who.ME, "words", false, null, id) }
        fun says(text: String) { items = items + TalkItem("i${items.size + 1}", 1_000L * (items.size + 1), Who.AGENT, text, false, null, null) }

        override suspend fun latest(agent: AgentId): TalkRead = if (isGone) TalkRead.Lost else talk?.let { TalkRead.Page(TalkPage(it, "c", items, false, null)) } ?: TalkRead.NoTalk
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult { plain += text; return SayResult.NotReady(Why.WORKING) }
        override suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?): SayResult {
            if (isGone) return SayResult.NotSent
            gives += Triple(id, keep.copy(oldMs = null), now != null)
            olds += keep.oldMs
            now?.let { taps += it }
            yield()
            if (isSlow) { late += { takes(id) }; return SayResult.NoAnswer }
            hears?.let { hears = null; return it }
            remembers[id]?.let { return it }
            if (id in dropped) return SayResult.Taken(Kept.Back(Kept.Why.DROPPED))
            if (id !in typed && id !in book) {
                if (isFull) return SayResult.NotReady(Why.WORKING)
                takes(id)
                // In a doubt it waits.
                if (id in book && keep.talk != null && talk != null && keep.talk != talk) book[id] = Kept.Back(Kept.Why.CLEARED)
            }
            if (id !in typed && (isFree || now != null) && book.filterValues { it != Kept.Sent }.keys.first() == id && book[id] is Kept.Waits) types(id)
            hold?.await()
            return if (losesAnswers) SayResult.NoAnswer else book[id]?.takeIf { it != Kept.Sent }?.let { SayResult.Taken(it) } ?: SayResult.Sent
        }
        /** Of the same phone, given by another page than hers. */
        val besides = mutableListOf<Kept.Row>()
        override suspend fun kept(): KeptRead {
            lists += 1
            atTheList()
            return if (isGone) KeptRead.Lost else if (knowsNoList) KeptRead.NotThere else KeptRead.Rows(besides + book.map { (id, kept) -> Kept.Row(id, agent, kept) })
        }
        override suspend fun dropSaid(id: UUID): DropResult {
            if (isGone) return DropResult.NO_ANSWER
            drops += 1
            if (knowsNoList) return DropResult.NOT_THERE
            if (id in typed) return DropResult.BEGUN
            if (book[id] == Kept.Back(Kept.Why.UNCERTAIN)) { book -= id; unknown += id }
            if (id in unknown) return DropResult.UNKNOWN
            dropped += id
            book -= id
            return DropResult.DROPPED
        }
    }

    @get:Rule val place = TemporaryFolder()
    private var atMs = 1_797_800_000_000L
    /** So far the clock of the phone was set. */
    private var setMs = 0L
    /** How often the phone was started. */
    private var start: Int? = 7
    private val computer = Computer()
    private val agent = AgentId("1.2.3", "70.99")
    private val reach = Reach(agent, true, null, false, null, emptyList(), keeps = true, takesNow = true)
    private fun memory() = TalkMemory(File(place.root, "talk"))
    /** The app, begun anew. */
    private fun room(reach: Reach = this.reach, memory: TalkMemory = memory()) = TalkRoom(agent, computer, memory, { atMs + setMs }, steadyMs = { atMs }, start = { start }).also { it.update(reach, State.WORKING) }
    private suspend fun TalkRoom.gives(words: String): UUID { draft = words; send(LINE, LATE); return checkNotNull(newest) }
    private fun TalkRoom.fates() = kept.map { fateOf(it) }
    private fun waitsThere() = Kept.Waits(Why.WORKING, atMs + TalkRoom.KEPT_MS)
    private fun waits(isBehind: Boolean = false, why: Why = Why.WORKING, untilMs: Long = atMs + TalkRoom.KEPT_MS) = Fate.AtTheComputer(why, untilMs, isBehind)

    @Test fun itLeavesWhileSheWorksAndTheFieldIsFree() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        assertEquals(listOf(waits()), room.fates())
        assertNull("nothing of it waits on the phone", room.outgoing)
        room.draft = "two"
        assertTrue(room.canSend)
        room.send(LINE)
        assertEquals("in the order in which they were given", listOf("one", "two"), room.kept.map { it.message.text })
        assertEquals(id, computer.gives.first().first)
        computer.types(id)
        room.look()
        room.look()
        assertEquals("she has the first, and the talk shows it", listOf("two"), room.kept.map { it.message.text })
        assertEquals("no word of today's way", emptyList<String>(), computer.plain)
    }

    /** An older computer hears what it has always heard, and is asked for no list. */
    @Test fun withoutTheWordNothingIsNew() = runBlocking {
        val room = room(reach.copy(keeps = false))
        room.look()
        room.draft = "one"
        room.send(LINE)
        room.look()
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        assertNull(room.outgoing!!.keep)
        room.update(reach.copy(keeps = false), State.IDLE)
        room.look()
        assertEquals(listOf("one"), computer.plain)
        assertEquals(0 to 0, computer.gives.size to computer.lists)
    }

    /** What was loaded and never stood on the screen was not seen: an old yes would answer it. */
    @Test fun herLastWordIsTheOneThatWasSeen() = runBlocking {
        val room = room()
        room.look()
        room.gives("nothing seen yet")
        room.seen("i1")
        computer.says("Shall I delete the old folder?")
        room.look()
        room.gives("yes")
        room.seen("i2")
        room.gives("no")
        assertEquals(listOf(0L, 1_000L, 2_000L), computer.gives.map { it.second.seenMs })
        assertEquals(setOf(LINE), computer.gives.map { it.second.line }.toSet())
    }

    /** One that came back is forgotten there after a day. The same id would be a new message then, and she would get it a day late. */
    @Test fun behindTheAnswerItIsNeverSaidOnceMore() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        repeat(3) { atMs += 60_000; room.look() }
        computer.book[id] = Kept.Back(Kept.Why.LATE)
        val later = room()
        computer.book -= id
        atMs += 30 * 3_600_000L
        later.look()
        later.look()
        assertEquals(1, computer.gives.size)
        assertEquals("nobody can tell any more", listOf(Fate.Uncertain), later.fates())
        assertEquals(emptyList<UUID>(), computer.typed)
    }

    /** The phone was locked meanwhile, and she has said so much since that the message is not on the last page of the talk. */
    @Test fun theComputerSaysThatSheHasIt() = runBlocking {
        val id = room().run { look(); gives("one") }
        computer.book[id] = Kept.Sent
        val room = room()
        room.look()
        assertEquals(listOf(Fate.Sent), room.fates())
        room.look()
        assertEquals("it stands in the talk now, however far up", emptyList<Fate>(), room.fates())
        assertEquals(emptyList<TalkMemory.AtTheComputer>(), room().kept)
    }

    /** The computer has lost its list. Nobody may call that sent, and the person can have the words back. */
    @Test fun oneThatIsMissingMayHaveArrived() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        room.gives("two")
        computer.book -= id
        computer.remembers[id] = SayResult.Uncertain
        room.look()
        assertEquals("and nothing waits for it there", listOf(Fate.Uncertain, waits()), room.fates())
        computer.typed += id
        room.takeBack(id)
        assertEquals("one" to listOf(waits()), room.draft to room.fates())
    }

    /** The answer was lost: the computer is asked for its list, and only then for the message. */
    @Test fun aLostAnswerIsFoundInTheList() = runBlocking {
        val room = room()
        room.look()
        computer.losesAnswers = true
        room.gives("one")
        assertEquals(Fate.Unsure, room.fate)
        room.look()
        assertEquals(listOf(waits()) to 1, room.fates() to computer.gives.size)
        assertNull(room.outgoing)
    }

    @Test fun aLostCallIsMadeOnceMoreWithTheSameWords() = runBlocking {
        val room = room()
        room.look()
        computer.losesAnswers = true
        val id = room.gives("one")
        computer.book.clear()
        computer.losesAnswers = false
        atMs += 60_000
        room.look()
        assertEquals(listOf(waits()), room.fates())
        assertEquals("the same line and the same time for each try", 1, computer.gives.toSet().size)
        assertEquals(listOf(id, id), computer.gives.map { it.first })
    }

    /** She has begun anew while it was on its way. The words were for the talk before, and the computer is told which one that was. */
    @Test fun itComesIntoNoOtherTalkThanItsOwn() = runBlocking {
        val room = room()
        room.look()
        computer.isGone = true
        val id = room.gives("yes, all of them")
        computer.isGone = false
        computer.talk = "r2"
        room.look()
        assertEquals("the same name for each try, whatever the page shows by now", listOf("r"), computer.gives.map { it.second.talk })
        assertEquals(listOf(Fate.Failed(Failure.CLEARED)) to emptyList<UUID>(), room.fates() to computer.typed)
        assertEquals("the name stands on the disk with it", "r", room().kept.single().message.keep?.talk)
        room.takeBack(id)
        assertEquals("yes, all of them", room.draft)
        room.gives("yes, all of them")
        assertEquals("and now it is meant for this one", listOf("r", "r2") to listOf(waits()), computer.gives.map { it.second.talk } to room.fates())
    }

    /** Whoever begins the app without a network has the talk of the last time before them. */
    @Test fun behindARestartTheTalkOfTheLastTimeIsNamed() = runBlocking {
        room().run { look(); save() }
        computer.isGone = true
        val room = room()
        room.look()
        room.gives("one")
        computer.isGone = false
        computer.talk = "r2"
        room.look()
        assertEquals(listOf("r") to listOf(Fate.Failed(Failure.CLEARED)), computer.gives.map { it.second.talk } to room.fates())
    }

    /** The words of the last one stand there all the same. The computer waits until it knows, and does not take whatever comes. */
    @Test fun whileHerTalkHasNoNameTheLastOneIsNamed() = runBlocking {
        val room = room()
        room.look()
        computer.talk = null
        room.look()
        room.gives("yes, all of them")
        assertEquals("r" to listOf(waits()), computer.gives.single().second.talk to room.fates())
    }

    /** There is no page of her talk, so nothing says for which one it was. It goes once, and never once more by itself. */
    @Test fun withoutANameItIsNotSaidOnceMore() = runBlocking {
        computer.talk = null
        val room = room()
        room.look()
        computer.losesAnswers = true
        room.gives("one")
        assertEquals(Fate.Unsure, room.fate)
        assertNull(computer.gives.single().second.talk)
        computer.book.clear()
        room.look()
        assertEquals(1 to listOf<Fate>(Fate.Uncertain), computer.gives.size to room.fates())
    }

    /** Two hours after it was sent it could mean something else. */
    @Test fun aLostCallOfLongAgoIsNotMadeAgain() = runBlocking {
        val room = room()
        room.look()
        computer.losesAnswers = true
        room.gives("one")
        computer.book.clear()
        atMs += TalkRoom.KEPT_MS + 1
        room.look()
        assertEquals(listOf<Fate>(Fate.Uncertain) to 1, room.fates() to computer.gives.size)
        room.draft = "two"
        assertTrue("and the field is free", room.canSend)
    }

    /** Android has ended the app between the word on the disk and the answer. */
    @Test fun afterARestartTheListIsAskedAndNothingIsSaid() = runBlocking {
        val room = room()
        room.look()
        computer.hold = CompletableDeferred()
        room.draft = "one"
        val sends = launch { room.send(LINE) }
        while (computer.book.isEmpty()) yield()
        val next = room()
        sends.cancelAndJoin()
        assertEquals("nobody has asked yet, and it still goes", listOf<Fate>(Fate.Unsure), next.fates())
        next.look()
        assertEquals(listOf(waits()) to 1, next.fates() to computer.gives.size)
    }

    /** The two hours of the computer count from the writing. The clock on the wall was turned meanwhile, and nobody waited longer for that. */
    @Test fun eachTrySaysHowLongAgoItWasWritten() = runBlocking {
        val room = room()
        room.look()
        computer.isGone = true
        room.gives("one")
        computer.isGone = false
        atMs += 5_400_000
        setMs = 3_600_000
        computer.losesAnswers = true
        room.look()
        computer.book.clear()
        computer.losesAnswers = false
        atMs += 60_000
        room.look()
        assertEquals(listOf<Long?>(5_400_000, 5_460_000), computer.olds)
    }

    /** The app has begun anew, and the phone has not. */
    @Test fun behindANewStartItsAgeIsStillCertain() = runBlocking {
        cutOff()
        atMs += 5_400_000
        setMs = 30_000
        room().run { repeat(2) { look() } }
        assertEquals(listOf<Long?>(0, 5_400_000), computer.olds)
    }

    /** Then only the clock on the wall can say it, and one that was turned back says nothing. */
    @Test fun behindAnotherStartOfThePhoneTheClockOnTheWallSaysIt() = runBlocking {
        for ((set, old) in listOf(5_000L to 65_000L, -3_600_000L to null)) {
            start = 7
            setMs = 0
            val id = room().run { look(); gives("one") }
            computer.book.clear()
            computer.remembers[id] = SayResult.Sent
            start = 8
            atMs += 60_000
            setMs = set
            room().look()
            assertEquals("$set", listOf<Long?>(0, old), computer.olds.takeLast(2))
        }
    }

    /** The list says nothing about it, and the computer knows its id. */
    @Test fun whoIsMissingIsAskedFor() = runBlocking {
        val room = room()
        room.look()
        val ids = listOf("one", "two", "three").map { room.gives(it) }
        val first = computer.gives.first()
        computer.book -= ids[0]
        computer.remembers[ids[0]] = SayResult.NoAnswer
        room.look()
        assertEquals("a silent computer has said nothing", listOf(waits(), waits(), waits()), room.fates())
        assertEquals("the same call, and not in the middle of her work", first, computer.gives.last())
        computer.remembers[ids[0]] = SayResult.Sent
        room.look()
        assertEquals(listOf("two", "three"), room.kept.filter { !it.isSent }.map { it.message.text })
        computer.book -= ids[1]
        computer.remembers[ids[1]] = SayResult.Taken(Kept.Back(Kept.Why.DROPPED))
        room.look()
        assertEquals("the person had taken it back", "two" to listOf(waits()), room.draft to room.kept.filter { !it.isSent }.map { room.fateOf(it) })
        computer.book -= ids[2]
        atMs += TalkRoom.KEPT_MS + TalkMemory.TOLD_MS + 1
        val calls = computer.gives.size
        room.look()
        assertEquals("ids of long ago may be new to it", calls to listOf<Fate>(Fate.Uncertain), computer.gives.size to room.kept.filter { !it.isSent }.map { room.fateOf(it) })
    }

    /** The computer keeps its book for each pairing. For the next one the same id is a new message, and its promise to drop one that it does not know is about nothing. */
    @Test fun aNewPairingNeitherSendsItAgainNorCallsItDropped() = runBlocking {
        fun paired(by: String) = TalkRoom(agent, computer, TalkMemory(File(place.root, "talk"), by), { atMs }, steadyMs = { atMs }).also { it.update(reach, State.WORKING) }
        val old = paired("first")
        old.look()
        val id = old.gives("one")
        assertEquals("the same pairing goes on", listOf(waits()), paired("first").also { it.look() }.fates())
        val calls = computer.gives.size
        computer.book.clear()
        val next = paired("second")
        assertEquals("known before anybody is asked", listOf<Fate>(Fate.Uncertain), next.fates())
        next.look()
        assertEquals(calls to listOf<Fate>(Fate.Uncertain), computer.gives.size to next.fates())
        next.gives("two")
        assertEquals("one that nobody can ask for holds back no other", listOf(Fate.Uncertain, waits()), next.fates())
        next.takeBack(id)
        assertEquals("she may have read it, and that is said", Triple("one", true, emptyList<UUID>()), Triple(next.draft, next.mayBeRead, computer.dropped))
    }

    /** Only the word of the computer that it never typed them takes the doubt from the words. */
    @Test fun theDoubtStaysWithTheWordsThatComeBack() = runBlocking {
        val room = room()
        room.look()
        for (isDropped in listOf(true, false)) {
            val id = room.gives("one")
            computer.book[id] = Kept.Back(Kept.Why.UNCERTAIN)
            room.look()
            if (isDropped) computer.book -= id
            room.takeBack(id)
            assertEquals("$isDropped", "one" to !isDropped, room.draft to room.mayBeRead)
            room.draft = "one more"
            assertEquals("they stand there still", !isDropped, room.mayBeRead)
            room.save()
            assertEquals("also hours later, in the next app", "one more" to !isDropped, room().run { draft to mayBeRead })
            room.draft = ""
            assertFalse(room.mayBeRead)
        }
    }

    @Test fun oneThatNobodyAnswersForComesToThePersonAfterTwoHours() = runBlocking {
        val room = room()
        room.look()
        computer.isSlow = true
        val id = room.gives("one")
        repeat(2) { room.look() }
        atMs += TalkRoom.KEPT_MS - 1
        room.look()
        assertEquals("the phone still asks", Fate.Unsure to 4, room.fate to computer.gives.size)
        atMs += 1
        room.look()
        assertEquals(listOf<Fate>(Fate.Uncertain) to 4, room.fates() to computer.gives.size)
        room.takeBack(id)
        assertEquals("one" to emptyList<Fate>(), room.draft to room.fates())
    }

    @Test fun eachReasonHasItsWord() = runBlocking {
        val room = room()
        room.look()
        // Whatever was dropped is in the field again and has none.
        val fates = (Kept.Why.entries - Kept.Why.DROPPED).map { why ->
            val id = room.gives("one")
            computer.book[id] = Kept.Back(why)
            room.look()
            room.fates().single().also { room.takeBack(id) }
        }
        assertEquals(listOf(Failure.LATE, Failure.ENDED, Failure.CLEARED, Failure.SPOKEN, Failure.REFUSED, Failure.NO_FILE).map { Fate.Failed(it) } + Fate.Uncertain, fates)
    }

    /** It is over, so it stands there also when the computer has forgotten it. */
    @Test fun oneThatCameBackStaysUntilThePersonHasIt() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.book[id] = Kept.Back(Kept.Why.CLEARED)
        room.look()
        computer.book.clear()
        val lists = computer.lists
        room.look()
        assertEquals(listOf(Fate.Failed(Failure.CLEARED)) to lists, room.fates() to computer.lists)
        room.draft = "two"
        room.takeBack(id)
        assertEquals("one\ntwo" to emptyList<Fate>(), room.draft to room.fates())
        assertEquals("the computer need not tell it any longer", listOf(id), computer.dropped)
        assertEquals("one\ntwo" to 0, room().run { draft to kept.size })
    }

    @Test fun theOneBehindAnUncertainOneSaysSo() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        room.gives("two")
        assertEquals(listOf(waits(), waits()), room.fates())
        computer.book[first] = Kept.Back(Kept.Why.UNCERTAIN)
        room.look()
        assertEquals(listOf(Fate.Uncertain, waits(isBehind = true)), room.fates())
        // Her record shows it after all.
        computer.types(first)
        room.look()
        assertEquals(listOf(waits()), room.fates())
    }

    /** A message to several agents is in no note of hers, and the computer keeps the order of all that this phone has given. */
    @Test fun aDoubtOfAnotherPageHoldsHersBack() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        fun stands(agent: AgentId, kept: Kept) { computer.besides.clear(); computer.besides += Kept.Row(UUID.randomUUID(), agent, kept) }
        fun now() = room.fates().single() to room.canGoNow(room.kept.single())
        for ((what, kept, expected) in listOf(
            Triple("a doubt", Kept.Back(Kept.Why.UNCERTAIN), waits(isBehind = true) to false),
            Triple("one that came back holds nobody up", Kept.Back(Kept.Why.LATE), waits() to true),
            Triple("one that she has", Kept.Sent, waits() to true),
            Triple("one that was given earlier goes first", Kept.Waits(Why.WORKING, atMs + TalkRoom.KEPT_MS - 1), waits() to false),
            Triple("one that was given later does not", Kept.Waits(Why.WORKING, atMs + TalkRoom.KEPT_MS + 1), waits() to true),
        )) {
            stands(agent, kept)
            room.look()
            assertEquals(what, expected, now())
        }
        stands(AgentId("1.2.4", "70.98"), Kept.Back(Kept.Why.UNCERTAIN))
        room.look()
        assertEquals("of somebody else", waits() to true, now())
        stands(agent, Kept.Back(Kept.Why.UNCERTAIN))
        room.look()
        room.sendNow(id)
        assertEquals("the computer would only say that it waits", 1, computer.gives.size)
        computer.besides.clear()
        room.look()
        assertEquals("it was let go of", waits() to true, now())
    }

    /** The first try is slow and the second hears a no. That no knows nothing of the first. */
    @Test fun aNoDoesNotFreeTheWords() = runBlocking {
        val room = room()
        room.look()
        computer.isSlow = true
        val id = room.gives("one")
        computer.isSlow = false
        computer.isFull = true
        room.look()
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        room.takeBack()
        assertEquals("not without the computer", "" to id, room.draft to room.outgoing?.id)
        room.takeBack(id)
        assertEquals("one" to listOf(id), room.draft to computer.dropped)
        computer.isFull = false
        computer.arrive()
        room.send(LINE)
        assertEquals("the words stand there once", listOf(room.newest), computer.book.keys.toList())
        assertNotEquals(id, room.newest)
    }

    /** The app has ended behind the no. A draft would be a new message. */
    @Test fun afterARestartANoIsStillNoEnd() = runBlocking {
        val room = room()
        room.look()
        computer.isFull = true
        val id = room.gives("one")
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        val next = room()
        assertEquals("" to listOf(id), next.draft to next.kept.map { it.message.id })
        next.takeBack(id)
        assertEquals("one" to listOf(id), next.draft to computer.dropped)
    }

    /** Whatever the computer says about one try: the words come back behind its word that it lets go of all of them. */
    @Test fun behindEachFailureItIsAskedFirst() = runBlocking {
        for ((said, why) in listOf(SayResult.AgentEnded to Failure.ENDED, SayResult.Changed to Failure.CHANGED, SayResult.BadText to Failure.BAD_TEXT, SayResult.NoFile to Failure.NO_FILE)) {
            val room = room()
            room.look()
            computer.hears = said
            val id = room.gives("one")
            assertEquals(Fate.Failed(why), room.fate)
            computer.isGone = true
            room.takeBack(id)
            assertEquals("$why: a silent computer frees nothing", Triple("", listOf<Fate>(Fate.Uncertain), TalkRoom.Asked(id, isNow = false)), Triple(room.draft, room.fates(), room.missed))
            computer.isGone = false
            room.takeBack(id)
            assertEquals("$why", Triple("one", emptyList<Fate>(), id), Triple(room.draft, room.fates(), computer.dropped.last()))
            room.draft = ""
        }
    }

    /** The computer is not reached: nothing has ever left the phone, so nothing is in doubt and nobody has to be asked. */
    @Test fun whatNeverLeftIsHereStill() = runBlocking {
        for (said in listOf(null, SayResult.TakenOff)) {
            val room = room()
            room.look()
            computer.isGone = said == null
            computer.hears = said
            val id = room.gives("one")
            repeat(if (said == null) 3 else 0) { atMs += 10_000; room.look(); assertEquals("look $it", Fate.Waiting(Why.UNKNOWN), room.fate) }
            assertEquals("a draft behind a restart", "one" to emptyList<Fate>(), room().run { look(); draft to fates() })
            computer.isGone = true
            room.takeBack(id)
            assertEquals("$said", Triple("one", null, emptyList<UUID>()), Triple(room.draft, room.fate, computer.dropped))
            computer.isGone = false
        }
    }

    /** The clocks are too far apart: it was not even looked at, and a wrong clock takes no words away. */
    @Test fun aWrongClockTakesNothingAway() = runBlocking {
        val room = room()
        room.look()
        computer.hears = SayResult.Clock
        val id = room.gives("one")
        assertEquals(Fate.Failed(Failure.CLOCK), room.fate)
        assertEquals("a draft behind a restart", "one", room().run { look(); draft })
        computer.isGone = true
        room.takeBack(id)
        assertEquals("one" to null, room.draft to room.outgoing)
    }

    /** Only this try stayed on the phone. The one before it may have arrived. */
    @Test fun oneThatMayHaveLeftStaysOpen() = runBlocking {
        val room = room()
        room.look()
        computer.isSlow = true
        room.gives("one")
        computer.isGone = true
        repeat(3) { atMs += 10_000; room.look(); assertEquals("look $it", Fate.Unsure, room.fate) }
        assertEquals("" to listOf<Fate>(Fate.Unsure), room().run { draft to fates() })
    }

    /** It was handed over, the computer never got it, and the app ended. Its id. */
    private suspend fun cutOff(words: String = "one", memory: TalkMemory = memory()): UUID {
        val room = room(memory = memory)
        room.look()
        computer.isSlow = true
        val id = room.gives(words)
        computer.isSlow = false
        assertEquals(Fate.Unsure, room.fate)
        return id
    }

    /** The person sent it, so it goes: with her talk open, once it has stood there, and behind a list that has come. */
    @Test fun whatWasCutOffGoesWhileHerTalkStandsThere() = runBlocking {
        val id = cutOff()
        computer.isGone = true
        val next = room()
        repeat(3) { next.look() }
        assertEquals("no list has come", Triple(listOf<Fate>(Fate.Unsure), true, 1), Triple(next.fates(), next.hasNoLine, computer.gives.size))
        computer.isGone = false
        val third = room()
        repeat(3) { third.asksForKept() }
        assertEquals("nobody sees her talk", listOf<Fate>(Fate.Unsure) to 1, third.fates() to computer.gives.size)
        third.look()
        assertEquals("the first look only shows it", listOf<Fate>(Fate.Unsure) to 1, third.fates() to computer.gives.size)
        repeat(3) { third.asksForKept() }
        assertEquals("nobody sees her talk any more", 1, computer.gives.size)
        third.look()
        assertEquals(listOf(waits()) to listOf(id, id), third.fates() to computer.gives.map { it.first })
        assertEquals("the same words for the same talk", 1, computer.gives.map { it.second }.toSet().size)
        repeat(3) { third.look() }
        assertEquals("and that was all", 2, computer.gives.size)
    }

    /** The Inbox asks for all agents, and nobody has opened her talk since the app began anew. */
    @Test fun whatWasCutOffIsADoubtForTheInbox() = runBlocking {
        cutOff()
        val next = room()
        repeat(3) { next.asksForKept() }
        assertNull(next.going)
        assertEquals(1, computer.gives.size)
    }

    /** One of them can be set, and the other begins anew with the phone. When they do not agree nobody knows how old it is. */
    @Test fun twoClocksHaveToSayThatItIsNotOld() = runBlocking {
        for ((passed, set) in listOf(TalkRoom.KEPT_MS to 0L, 0L to 61_000L, 0L to -61_000L, TalkRoom.KEPT_MS to -TalkRoom.KEPT_MS, -3_600_000L to 3_700_000L)) {
            cutOff()
            val calls = computer.gives.size
            atMs += passed
            setMs += set
            val next = room()
            repeat(3) { next.look() }
            assertEquals("$passed, $set", listOf<Fate>(Fate.Uncertain) to calls, next.fates() to computer.gives.size)
            next.takeBack(next.kept.single().message.id)
            next.draft = ""
            next.save()
        }
        cutOff()
        val calls = computer.gives.size
        atMs += TalkRoom.KEPT_MS - 1
        room().run { repeat(2) { look() } }
        assertEquals("a moment before the two hours", calls + 1, computer.gives.size)
    }

    /** The look begins in time, and its list comes behind the two hours. */
    @Test fun aSlowListDoesNotMakeTheTwoHoursLonger() = runBlocking {
        cutOff()
        val calls = computer.gives.size
        atMs += TalkRoom.KEPT_MS - 1
        val next = room()
        next.look()
        computer.atTheList = { atMs += 2 }
        next.look()
        assertEquals(calls, computer.gives.size)
    }

    /** Her page is closed, or another computer is open. [said] is the first word of the computer behind the silence. */
    private suspend fun theInboxBehind(said: SayResult, isElsewhere: Boolean): Pair<UUID, CameBack> {
        val room = room()
        room.look()
        computer.isGone = true
        val id = room.gives("one")
        if (isElsewhere) assertTrue(room.staysBehind())
        val back = CameBack(computer, memory(), { listOf(room) }, { atMs })
        back.look()
        assertEquals("or this shows nothing", listOf(id), back.all.map { it.message.id })
        computer.isGone = false
        computer.hears = said
        back.look()
        assertEquals("it was asked", null, computer.hears)
        return id to back
    }

    /** It has five of them already, or could not look at her for a moment. The page has said that it goes by itself. */
    @Test fun whatTheComputerCannotTakeYetStaysInTheInboxAndGoes() = runBlocking {
        for (isElsewhere in listOf(false, true)) {
            val (id, back) = theInboxBehind(SayResult.NotReady(Why.UNKNOWN), isElsewhere)
            assertEquals("elsewhere: $isElsewhere", listOf(id), back.all.map { it.message.id })
            back.look()
            assertEquals("the next look brings it there", true, id in computer.book)
            assertTrue(memory().save(TalkMemory.Note(), TalkMemory.keyOf(agent)))
        }
    }

    /** She has ended meanwhile, so no page of hers can say it. */
    @Test fun whatCannotGoAnyMoreIsSaidInTheInbox() = runBlocking {
        for (isElsewhere in listOf(false, true)) {
            val (id, back) = theInboxBehind(SayResult.AgentEnded, isElsewhere)
            assertEquals("elsewhere: $isElsewhere", listOf(id to Fate.Failed(Failure.ENDED)), back.all.map { it.message.id to it.going })
            assertTrue(memory().save(TalkMemory.Note(), TalkMemory.keyOf(agent)))
        }
    }

    /** Whoever sends right behind a start of the phone and starts it once more: both clocks agree, and one of them has counted from somewhere else. */
    @Test fun behindAnotherStartOfThePhoneNothingGoes() = runBlocking {
        for (then in listOf(8, null)) {
            start = 7
            val id = cutOff()
            val calls = computer.gives.size
            start = then
            val next = room()
            repeat(3) { next.look() }
            assertEquals("$then", listOf<Fate>(Fate.Uncertain) to calls, next.fates() to computer.gives.size)
            next.takeBack(id)
            next.draft = ""
            next.save()
        }
        start = null
        cutOff()
        val calls = computer.gives.size
        room().run { repeat(3) { look() } }
        assertEquals("a phone that never says it", calls, computer.gives.size)
    }

    /** A command means the moment in which it was written, and without the name of her talk the words could come into the next one. */
    @Test fun aCommandAndOneWithoutANameStayWithThePerson() = runBlocking {
        val id = cutOff("/clear")
        val next = room()
        repeat(3) { next.look() }
        assertEquals(listOf<Fate>(Fate.Uncertain) to 1, next.fates() to computer.gives.size)
        next.takeBack(id)
        assertEquals("/clear" to emptyList<Fate>(), next.draft to next.fates())
        next.draft = ""
        next.save()
        computer.talk = null
        cutOff()
        val last = room()
        repeat(3) { last.look() }
        assertEquals(listOf<Fate>(Fate.Uncertain) to 2, last.fates() to computer.gives.size)
    }

    /** The phone was paired anew meanwhile. */
    @Test fun whatWasCutOffDoesNotGoWithAnotherPairing() = runBlocking {
        fun memory(pairing: String) = TalkMemory(File(place.root, "talk"), pairing)
        cutOff(memory = memory("first"))
        val next = room(memory = memory("second"))
        repeat(3) { next.look() }
        assertEquals(listOf<Fate>(Fate.Uncertain) to 1, next.fates() to computer.gives.size)
    }

    /** The computer had it before the app ended, and nobody heard that. */
    @Test fun behindANewStartTheComputerSaysWhatItHas() = runBlocking {
        cutOff()
        computer.arrive()
        val next = room()
        next.look()
        assertEquals(listOf(waits()) to 1, next.fates() to computer.gives.size)
    }

    /** The version before this one sent nothing by itself behind a new start, and its page said so. */
    @Test fun aNoteOfTheLastVersionSendsNothing() = runBlocking {
        cutOff()
        val file = File(place.root, "talk").listFiles()!!.single { it.isFile }
        val note = JSONObject(file.readText())
        note.getJSONObject("outgoing").run { for (word in listOf("steady", "late", "start")) remove(word) }
        file.writeText(note.toString())
        val next = room()
        repeat(3) { next.look() }
        assertEquals(listOf<Fate>(Fate.Uncertain) to 1, next.fates() to computer.gives.size)
    }

    /** She would read the second before the first. */
    @Test fun theNextWordsWaitForWhatWasCutOff() = runBlocking {
        val first = cutOff()
        val next = room()
        next.look()
        val second = next.gives("two")
        assertEquals(1 to second, computer.gives.size to next.outgoing?.id)
        next.look()
        next.look()
        assertEquals(listOf(first, first, second), computer.gives.map { it.first })
        assertEquals(listOf(waits(), waits()), next.fates())
    }

    /** The first one goes only while her talk stands there, and the second waits for it. So the Inbox does not say that it goes by itself. */
    @Test fun behindWhatWasCutOffNothingGoesWhileHerTalkIsClosed() = runBlocking {
        val first = cutOff()
        val next = room()
        next.look()
        computer.isGone = true
        val second = next.gives("two")
        computer.isGone = false
        atMs += 60_000
        val back = CameBack(computer, memory(), { listOf(next) }, { atMs })
        repeat(2) { back.look() }
        assertEquals("nothing was handed over", listOf(first), computer.gives.map { it.first })
        assertEquals("the Inbox says that her talk has to be opened", true, back.all.single { it.message.id == second }.isHeld)
        repeat(2) { next.look() }
        assertEquals(listOf(first, first, second), computer.gives.map { it.first })
    }

    /** The person could not see it go, so she hears when it was written. */
    @Test fun whatWasCutOffSaysThatItComesLate() = runBlocking {
        cutOff()
        atMs += TalkRoom.LATE_MS + 1
        room().run { repeat(2) { look() } }
        assertEquals(listOf(false to LINE, true to LATE), computer.gives.map { it.second.run { always to line } })
    }

    @Test fun oneThatComesLateSaysSoToHer() = runBlocking {
        for ((words, isSaid) in listOf("one" to true, "/compact" to false)) {
            val room = room()
            room.look()
            computer.isGone = true
            room.gives(words)
            computer.isGone = false
            atMs += TalkRoom.LATE_MS + 1
            room.look()
            assertEquals("$words: a command can bear no line", isSaid to (if (isSaid) LATE else LINE), computer.gives.last().second.run { always to line })
        }
    }

    /** The computer is silent, so the words stay. But the wish is heard: they do not go when it is there again, and not in the next run. */
    @Test fun whoWantsItBackDoesNotSendIt() = runBlocking {
        val id = cutOff()
        val next = room()
        next.look()
        computer.isGone = true
        next.takeBack(id)
        assertEquals("" to listOf<Fate>(Fate.Uncertain), next.draft to next.fates())
        assertTrue("and the page says it", next.isWantedBack(next.kept.single()))
        computer.isGone = false
        next.look()
        assertEquals("the phone has asked for it by itself", "one" to listOf(id), next.draft to computer.dropped)
        for (room in listOf(next, room())) repeat(3) { room.look() }
        assertEquals(1, computer.gives.size)
    }

    /** The computer has it and would give it to her. The app has ended behind the tap. */
    @Test fun theWishIsStillThereInTheNextRun() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.isGone = true
        room.takeBack(id)
        assertEquals("" to listOf(waits()), room.draft to room.fates())
        val next = room()
        next.look()
        assertTrue(next.isWantedBack(next.kept.single()))
        computer.isGone = false
        next.look()
        assertEquals("one" to listOf(id), next.draft to computer.dropped)
        assertEquals(emptyMap<UUID, Kept>() to emptyList<Fate>(), computer.book to next.fates())
    }

    /** The last word of the person counts. */
    @Test fun sendNowTakesTheWishAway() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.isGone = true
        room.takeBack(id)
        room.sendNow(id)
        computer.isGone = false
        room.look()
        assertEquals(emptyList<UUID>() to listOf(waits()), computer.dropped to room.fates())
        assertFalse(room.isWantedBack(room.kept.single()))
    }

    /** Its answer was lost, so the phone would send it once more by itself. */
    @Test fun whatMayBeOnItsWayIsHeldBackToo() = runBlocking {
        val room = room()
        room.look()
        computer.isSlow = true
        val id = room.gives("one")
        assertEquals("or this shows nothing", Fate.Unsure, room.fate)
        room.holdsBack()
        assertEquals("another run of the app knows it too", null to true, room.outgoing to memory().kept().single().isWanted)
        computer.isSlow = false
        computer.arrive()
        room.look()
        assertEquals("it was sent once, and she never gets it", Triple("one", listOf(id), 1), Triple(room.draft, computer.dropped, computer.gives.size))
        assertEquals(emptyList<UUID>(), computer.typed)
    }

    /** The app ended while it was on its way, and it would go as soon as her talk stands there. She was stopped, and would begin anew with it. */
    @Test fun whatTheRunBeforeLeftDoesNotGoBehindAHold() = runBlocking {
        for (hold in listOf<(TalkRoom) -> Unit>({ it.holdsBack() }, { it.wantsBack(emptyList()) })) {
            val id = cutOff()
            val calls = computer.gives.size
            val room = room()
            room.look()
            assertTrue("or this shows nothing", room.kept.single().isGoing)
            hold(room)
            assertEquals("the next run knows it too", false to true, memory().kept().single().run { isGoing to isWanted })
            repeat(3) { room.look() }
            assertEquals("it was not sent once more, and its words are back", Triple(calls, "one", true), Triple(computer.gives.size, room.draft, id in computer.dropped))
            room.draft = ""
            room.save()
        }
    }

    /** This computer cannot be asked to let go of it. So the phone at least does not send it once more to somebody who was stopped. */
    @Test fun whatNobodyKeepsIsNotSentOnceMoreWhenAllIsHeld() = runBlocking {
        val old = object : TalkWay by computer { override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult { computer.plain += text; return SayResult.NoAnswer } }
        val room = TalkRoom(agent, old, memory(), { atMs }, steadyMs = { atMs }).also { it.update(reach.copy(keeps = false), State.IDLE) }
        room.look()
        room.draft = "one"
        room.send(LINE)
        assertEquals("or this shows nothing", Fate.Unsure to listOf("one"), room.fate to computer.plain)
        room.holdsBack()
        repeat(3) { room.look() }
        assertEquals("the person decides", Fate.Uncertain to listOf("one"), room.fate to computer.plain)
    }

    /** Her page is not there. In the field of somebody who ends nobody would look for the words, so they wait in the note, where the Inbox finds them. */
    @Test fun whatNeverLeftWaitsInTheNoteWhenAllIsHeld() = runBlocking {
        val room = room()
        room.look()
        computer.isGone = true
        room.gives("one")
        assertTrue("or this shows nothing", room.fate is Fate.Waiting)
        room.holdsBack()
        assertEquals("" to null, room.draft to room.outgoing)
        assertEquals("the next run knows it too", listOf("one" to Kept.Why.DROPPED), memory().kept().map { it.message.text to it.back })
        val inbox = CameBack(computer, memory(), { listOf(room) }, { atMs })
        inbox.endsTheOld()
        assertEquals("the Inbox names it", listOf("one" to Kept.Why.DROPPED), inbox.all.map { it.message.text to it.why })
        computer.isGone = false
        room.look()
        assertEquals("her page stands there again", "one" to emptyList<Any>(), room.draft to room.kept)
        assertEquals("nothing goes by itself, and the computer is asked for nothing", 0 to 0, computer.gives.size to computer.drops)
    }

    /** The person looks at her talk while all are stopped. */
    @Test fun whatNeverLeftLiesInTheFieldAgainWhenAllIsHeld() = runBlocking {
        val room = room()
        room.look()
        val page = launch { room.looks(60_000) }
        while (!room.isWatched) yield()
        computer.isGone = true
        room.gives("one")
        assertTrue("or this shows nothing", room.fate is Fate.Waiting)
        room.holdsBack()
        assertEquals(Triple("one", null, emptyList<Any>()), Triple(room.draft, room.outgoing, room.kept))
        page.cancelAndJoin()
        computer.isGone = false
        room.look()
        assertEquals("nothing goes by itself", 0, computer.gives.size)
    }

    /** The list did not name it, and the phone asks for it with its id in the same moment. */
    @Test fun aWishWhileItIsAskedForIsNotForgotten() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.book -= id
        val answer = CompletableDeferred<Unit>().also { computer.hold = it }
        computer.losesAnswers = true
        val look = launch { room.look() }
        while (computer.gives.size < 2) yield()
        val back = launch { room.takeBack(id) }
        while (room.asked == null) yield()
        computer.isGone = true
        answer.complete(Unit)
        look.join()
        back.join()
        assertEquals("the wish stands above what the look brings", "" to true, room.draft to room.isWantedBack(room.kept.single()))
        computer.isGone = false
        room.look()
        assertEquals("one" to listOf(id), room.draft to computer.dropped)
    }

    /** One is taken back and the next words are given while the phone still asks for an earlier one. */
    @Test fun theNextWordsAreNotLostBehindAWish() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        computer.losesAnswers = true
        val second = room.gives("two")
        assertEquals(Fate.Unsure, room.fate)
        computer.losesAnswers = false
        computer.book -= first
        val answer = CompletableDeferred<Unit>().also { computer.hold = it }
        val look = launch { room.look() }
        while (computer.gives.size < 3) yield()
        val back = launch { room.takeBack(second) }
        while (room.outgoing != null) yield()
        val third = launch { room.gives("three") }
        while (room.outgoing == null) yield()
        answer.complete(Unit)
        for (one in listOf(look, back, third)) one.join()
        room.look()
        assertEquals("two" to listOf("one", "three"), room.draft to room.kept.map { it.message.text })
        assertEquals(listOf(second), computer.dropped)
    }

    /** Also of one whose answer was lost in this run. */
    @Test fun whileNobodyKnowsItCanComeBack() = runBlocking {
        val room = room()
        room.look()
        computer.isSlow = true
        val id = room.gives("one")
        computer.isSlow = false
        assertTrue(room.canTakeBack)
        computer.isGone = true
        room.takeBack(id)
        assertEquals(listOf<Fate>(Fate.Uncertain), room.fates())
        computer.isGone = false
        repeat(3) { room.look() }
        computer.arrive()
        assertEquals("one" to 1, room.draft to computer.gives.size)
        assertEquals("the call that came late finds that it was dropped", emptyMap<UUID, Kept>(), computer.book)
    }

    /** The person has read that nothing was sent, and has perhaps done something else since. */
    @Test fun whatFailedDoesNotGoInTheNextRun() = runBlocking {
        val room = room()
        room.look()
        computer.hears = SayResult.Changed
        room.gives("one")
        assertEquals(Fate.Failed(Failure.CHANGED), room.fate)
        val next = room()
        repeat(3) { next.look() }
        assertEquals(listOf<Fate>(Fate.Uncertain) to 1, next.fates() to computer.gives.size)
    }

    /** The page is closed and the app is open: the look for all agents brings it there. */
    @Test fun itGoesAlsoWhileThePageIsClosed() = runBlocking {
        for (isLost in listOf(false, true)) {
            val room = room()
            room.look()
            if (isLost) computer.isSlow = true else computer.isGone = true
            val id = room.gives("one")
            computer.isSlow = false
            computer.isGone = true
            room.asksForKept()
            assertEquals(id to if (isLost) Fate.Unsure else Fate.Waiting(Why.UNKNOWN), room.going?.let { it.first.id to it.second })
            assertTrue(room.hasNoLine)
            computer.isGone = false
            room.asksForKept()
            assertEquals("$isLost", waits() to null, room.fates().last() to room.going)
        }
    }

    /** A command means the moment in which it was written, and her page has said that it goes only there. */
    @Test fun aCommandNeverGoesWhileThePageIsClosed() = runBlocking {
        for (isLost in listOf(false, true)) {
            val room = room()
            room.look()
            if (isLost) computer.isSlow = true else computer.isGone = true
            val id = room.gives("/clear")
            computer.isSlow = false
            computer.isGone = false
            val calls = computer.gives.size
            repeat(3) { room.asksForKept() }
            assertEquals("$isLost: nobody sees her page", calls to id, computer.gives.size to room.outgoing?.id)
            assertEquals(if (isLost) Fate.Unsure else Fate.Waiting(Why.UNKNOWN), room.fate)
            assertFalse("the Inbox must not promise it", room.goesAlone)
            // The person has sent this one, and it is there.
            if (isLost) {
                computer.arrive()
                room.asksForKept()
                assertEquals(waits() to null, room.fates().last() to room.outgoing)
            }
            assertEquals("no other call", calls, computer.gives.size)
        }
    }

    /** The computer had no room for it, and a try can still be on its way. So the next visit asks for it back, and the words come when it has let go of the id. */
    @Test fun aCommandWithoutRoomIsAskedBackAtTheNextVisit() = runBlocking {
        val room = room()
        room.look()
        computer.isFull = true
        val id = room.gives("/clear")
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        computer.isFull = false
        computer.isGone = true
        room.isVisitedAnew()
        room.look()
        assertEquals("nobody has let go of it", "" to listOf(id), room.draft to room.kept.map { it.message.id })
        assertTrue("and the wish stands", room.isWantedBack(room.kept.single()))
        computer.isGone = false
        room.look()
        assertEquals("/clear" to listOf(id), room.draft to computer.dropped)
        assertEquals("not given once more", 1 to emptyList<Fate>(), computer.gives.size to room.fates())
        assertNull(room.outgoing)
    }

    /** The phone lay there over night with her talk open. Behind a restart it would be a draft, too. */
    @Test fun nothingOfYesterdayGoesByItself() = runBlocking {
        for (keeps in listOf(true, false)) {
            val room = room(reach.copy(keeps = keeps))
            room.look()
            if (keeps) computer.isFull = true
            val id = room.gives("one")
            assertTrue(room.fate is Fate.Waiting)
            computer.isFull = false
            val calls = computer.gives.size + computer.plain.size
            atMs += TalkRoom.KEPT_MS + 1
            room.update(reach.copy(keeps = keeps), State.IDLE)
            repeat(3) { room.look() }
            assertEquals("$keeps", Fate.Failed(Failure.LATE) to calls, room.fate to computer.gives.size + computer.plain.size)
            room.takeBack(id)
            assertEquals("one" to null, room.draft to room.outgoing)
            room.draft = ""
            room.save()
        }
    }

    /** A no of the computer is no word about an earlier try, and without the name of her talk it could come into the next one. */
    @Test fun withoutANameANoIsTheLastWord() = runBlocking {
        computer.talk = null
        val room = room()
        room.look()
        computer.isFull = true
        room.gives("one")
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        computer.isFull = false
        repeat(3) { room.look() }
        assertEquals(1 to listOf<Fate>(Fate.Uncertain), computer.gives.size to room.fates())
    }

    /** The computer has spoken of it and does not name it any more. It may be new there, and nothing says for which talk it was. */
    @Test fun oneWithoutANameIsNotAskedFor() = runBlocking {
        computer.talk = null
        val room = room()
        room.look()
        val id = room.gives("one")
        assertEquals(listOf(waits()), room.fates())
        computer.book -= id
        room.look()
        assertEquals(listOf<Fate>(Fate.Uncertain) to 1, room.fates() to computer.gives.size)
    }

    /** An older computer than before takes no name along, so the phone looks itself. */
    @Test fun theOldWayDoesNotLeadIntoAnotherTalk() = runBlocking {
        val room = room()
        room.look()
        computer.isFull = true
        val id = room.gives("one")
        room.update(reach.copy(keeps = false), State.IDLE)
        computer.talk = "r2"
        repeat(3) { room.look() }
        assertEquals(Triple(Fate.Failed(Failure.CLEARED), listOf(id), emptyList<String>()), Triple(room.fate, computer.dropped, computer.plain))
        room.takeBack(checkNotNull(room.outgoing).id)
        assertEquals("one" to null, room.draft to room.outgoing)
    }

    /** It keeps none any more while the page is closed, and nobody looks there into which talk the words would go. */
    @Test fun withoutHerPageNothingGoesTheOldWay() = runBlocking {
        val room = room()
        room.look()
        computer.isGone = true
        room.gives("one")
        computer.isGone = false
        room.update(reach.copy(keeps = false), State.IDLE)
        computer.talk = "r2"
        repeat(3) { room.asksForKept() }
        assertEquals(emptyList<String>() to emptyList<UUID>(), computer.plain to computer.dropped)
        room.look()
        assertEquals("the page sees that it is another talk", Fate.Failed(Failure.CLEARED) to emptyList<String>(), room.fate to computer.plain)
    }

    /** Nobody sees then in which talk she is. */
    @Test fun withoutANameNothingGoesWhileThePageIsClosed() = runBlocking {
        val room = room()
        computer.talk = null
        room.look()
        computer.isGone = true
        val id = room.gives("one")
        computer.isGone = false
        computer.talk = "r"
        repeat(3) { room.asksForKept() }
        assertEquals(0 to id, computer.gives.size to room.outgoing?.id)
        room.look()
        assertEquals("only here", listOf(id), computer.gives.map { it.first })
    }

    /** The computer does not know whether she has read it. That stands on the page before the words come back, and never behind that. */
    @Test fun whatSheMayHaveReadComesBackOnlyToWhoeverKnowsIt() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.book[id] = Kept.Back(Kept.Why.UNCERTAIN)
        assertEquals("so it stood there", listOf(waits()), room.fates())
        room.takeBack(id)
        assertEquals("" to listOf<Fate>(Fate.Uncertain), room.draft to room.fates())
        room.takeBack(id)
        assertEquals("one" to emptyList<Fate>(), room.draft to room.fates())
    }

    /** She is not one of those any more for whom it keeps messages. */
    @Test fun theOldWayGetsAnotherId() = runBlocking {
        val room = room()
        room.look()
        computer.isFull = true
        val id = room.gives("one")
        room.update(reach.copy(keeps = false), State.IDLE)
        computer.isGone = true
        room.look()
        assertEquals("nobody has let go of it", emptyList<String>() to id, computer.plain to room.outgoing?.id)
        computer.isGone = false
        room.look()
        assertEquals(listOf(id) to listOf("one"), computer.dropped to computer.plain)
        assertNotEquals(id, room.outgoing?.id)
        assertNull(room.outgoing?.keep)
    }

    /** Whoever has the words in the field and at the computer would send them twice. */
    @Test fun itComesBackOnlyWhenTheComputerLetsGo() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.isGone = true
        room.takeBack(id)
        assertEquals("" to listOf(waits()), room.draft to room.fates())
        assertEquals(TalkRoom.Asked(id, isNow = false), room.missed)
        computer.isGone = false
        room.takeBack(id)
        assertEquals("one" to emptyList<Fate>(), room.draft to room.fates())
        assertNull(room.missed)
        assertEquals(emptyMap<UUID, Kept>(), computer.book)
    }

    /** One question at a time: the buttons of the others stand there and do nothing. */
    @Test fun whileTheComputerIsAskedNothingElseIs() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        val second = room.gives("two")
        val hold = CompletableDeferred<Unit>()
        computer.hold = hold
        val now = launch { room.sendNow(first) }
        while (room.asked == null) yield()
        assertEquals(TalkRoom.Asked(first, isNow = true) to true, room.asked to room.canGoNow(room.kept.first()))
        val others = launch { room.takeBack(second); room.sendNow(first) }
        yield()
        hold.complete(Unit)
        now.join()
        others.join()
        assertEquals("the second stays there", emptyList<UUID>(), computer.dropped)
        assertEquals(3 to null, computer.gives.size to room.asked)
        assertEquals(listOf("two"), room.kept.filter { !it.isSent }.map { it.message.text })
    }

    /** The computer is slow with something else, and the press waits for that. */
    @Test fun aNowCountsFromThePressAndNotFromTheCall() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        computer.hold = CompletableDeferred()
        room.draft = "two"
        val given = launch { room.send(LINE) }
        while (computer.gives.size < 2) yield()
        val pressedMs = atMs
        val press = launch { room.sendNow(first) }
        while (room.asked == null) yield()
        atMs += 60_000
        computer.hold!!.complete(Unit)
        given.join()
        press.join()
        assertEquals(listOf(Tap(pressedMs)), computer.taps)
    }

    /** The computer is slow to say what became of the first, and the words of the second are nowhere else. */
    @Test fun whatIsTakenBackWhileAnotherIsAskedForIsNotLost() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        computer.isFull = true
        val second = room.gives("two")
        computer.isFull = false
        computer.book -= first
        val answer = CompletableDeferred<Unit>().also { computer.hold = it }
        val look = launch { room.look() }
        while (computer.gives.size < 3) yield()
        val back = launch { room.takeBack(second) }
        while (room.outgoing != null) yield()
        answer.complete(Unit)
        look.join()
        back.join()
        assertEquals("two" to listOf(second), room.draft to computer.dropped)
        assertEquals(listOf(first), room.kept.map { it.message.id })
        assertEquals("two", room().draft)
    }

    /** She may have it, and the page says so until the list knows better. */
    @Test fun aLostAnswerToNowIsSaid() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.isGone = true
        room.sendNow(id)
        assertEquals(TalkRoom.Asked(id, isNow = true) to listOf(waits()), room.missed to room.fates())
        room.look()
        assertEquals("nobody knows more yet", TalkRoom.Asked(id, isNow = true), room.missed)
        computer.isGone = false
        room.look()
        assertNull(room.missed)
        computer.losesAnswers = true
        room.sendNow(id)
        assertEquals(TalkRoom.Asked(id, isNow = true) to listOf(id), room.missed to computer.typed)
        room.look()
        room.look()
        assertEquals(null to emptyList<Fate>(), room.missed to room.fates())
    }

    @Test fun whatSheHasCannotComeBack() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.types(id)
        room.takeBack(id)
        assertEquals("", room.draft)
        room.look()
        assertEquals("the talk shows it", emptyList<Fate>(), room.fates())
    }

    /** It cannot open its book at that moment. An earlier try may be in there. */
    @Test fun aComputerThatCannotLookEndsNoDoubt() = runBlocking {
        val room = room()
        room.look()
        computer.losesAnswers = true
        room.draft = "one"
        room.send(LINE)
        val id = room.outgoing!!.id
        computer.book.clear()
        computer.remembers[id] = SayResult.NoAnswer
        room.look()
        assertEquals("it may have been taken", Fate.Unsure to true, room.fate to room.outgoing!!.tried)
        computer.remembers[id] = SayResult.Taken(waitsThere())
        room.look()
        assertEquals(listOf(waits()), room.fates())
        computer.remembers[id] = SayResult.NoAnswer
        room.look()
        assertEquals("nor does it begin one", listOf(waits()), room.fates())
    }

    /** She has it, and the phone has not heard it yet: in the field it would go once more. */
    @Test fun whatSheHasDoesNotComeBackInDoubt() = runBlocking {
        val room = room()
        room.look()
        computer.losesAnswers = true
        room.gives("one")
        computer.book.clear()
        val next = room()
        next.look()
        val id = next.kept.single().message.id
        computer.types(id)
        next.takeBack(id)
        assertEquals("the list says that she has it", "" to emptyList<Fate>(), next.draft to next.fates().filter { it != Fate.Sent })
    }

    /** The computer spoke of the doubt once, she has it by now, and its list says so for a day alone. Nobody asks for it any more, so the tap is all that is left. */
    @Test fun aDoubtOfLongAgoComesBackWithTheTap() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.book[id] = Kept.Back(Kept.Why.UNCERTAIN)
        room.look()
        assertEquals("the list names it", listOf<Fate>(Fate.Uncertain) to true, room.fates() to room.kept.single().isKnown)
        computer.book -= id
        computer.typed += id
        atMs += TalkRoom.KEPT_MS + TalkMemory.TOLD_MS + 1
        val next = room()
        repeat(3) { next.look() }
        assertEquals("" to listOf<Fate>(Fate.Uncertain), next.draft to next.fates())
        next.takeBack(id)
        assertEquals(Triple("one", emptyList<Fate>(), true), Triple(next.draft, next.fates(), next.mayBeRead))
    }

    /** Two are wanted back and she has both, but the list names neither. What is asked for one must not begin anew what is asked for the other. */
    @Test fun twoOfThemDoNotCallEachOther() = runBlocking {
        val room = room()
        room.look()
        val (first, second) = room.gives("one") to room.gives("two")
        for (id in listOf(first, second)) { computer.typed += id; computer.remembers[id] = SayResult.Uncertain }
        computer.book.clear()
        fun calls() = Triple(computer.lists, computer.drops, computer.gives.size)
        computer.isGone = true
        for (id in listOf(first, second)) room.takeBack(id)
        assertEquals(listOf(true, true), room.kept.map(room::isWantedBack))
        computer.isGone = false
        val (lists, drops, gives) = calls()
        room.look()
        assertEquals("one list, and each once", Triple(lists + 1, drops + 2, gives + 2), calls())
        assertEquals("" to listOf<Fate>(Fate.Uncertain, Fate.Uncertain), room.draft to room.fates())
        computer.isGone = true
        room.takeBack(second)
        computer.isGone = false
        room.takeBack(first)
        assertEquals("the tap for one and the wish for the other", Triple(lists + 2, drops + 4, gives + 2), calls())
        assertEquals("one" to listOf(second), room.draft to room.kept.map { it.message.id })
        room.look()
        assertEquals("nobody is asked any more", drops + 4, computer.drops)
    }

    /** Said once more there it could go to her in the moment before the word that takes it back. */
    @Test fun whatIsTakenBackMeanwhileIsNotSaidOnceMore() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        val second = room.gives("two")
        computer.book.clear()
        val hold = CompletableDeferred<Unit>()
        computer.hold = hold
        val look = launch { room.look() }
        while (computer.gives.size < 3) yield()
        assertEquals("the first is asked for, and no answer comes", first, computer.gives.last().first)
        val tap = launch { room.takeBack(second) }
        while (room.asked == null) yield()
        computer.hold = null
        hold.complete(Unit)
        look.join()
        tap.join()
        assertEquals(listOf(first, second, first), computer.gives.map { it.first })
        assertEquals(listOf(second) to "two", computer.dropped to room.draft)
        assertEquals("the first waits as before", listOf(first), room.kept.map { it.message.id })
    }

    @Test fun onlyTheFirstGoesNow() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        val second = room.gives("two")
        assertEquals(listOf(true, false), room.kept.map { room.canGoNow(it) })
        room.sendNow(second)
        assertEquals("not a word", 2, computer.gives.size)
        room.sendNow(first)
        assertEquals(listOf(first), computer.typed)
        assertEquals(Triple(first, computer.gives.first().second, true), computer.gives.last())
        room.look()
        assertEquals(listOf(second), room.kept.map { it.message.id })
        val command = room.gives("/clear")
        computer.types(second)
        room.look()
        room.look()
        assertEquals(listOf(command to false), room.kept.map { it.message.id to room.canGoNow(it) })
    }

    /** The reason stands where the button would stand, and nowhere else. */
    @Test fun whyTheFirstCannotGoNow() = runBlocking {
        val fails = reach.copy(takesNow = false, notNow = Reach.NotNow.FAILS)
        val room = room(fails)
        room.look()
        val first = room.gives("one")
        room.gives("two")
        fun reasons() = room.kept.map { room.whyNotNow(it) }
        assertEquals(listOf(Reach.NotNow.FAILS, null), reasons())
        room.sendNow(first)
        assertEquals("nothing is tried", 2, computer.gives.size)
        assertNull("none waits on the phone", room.whyNotNow)
        for ((what, one) in listOf("she takes it" to (fails.copy(takesNow = true) to State.WORKING), "she rests" to (fails to State.IDLE), "she asks" to (fails.copy(asks = true) to State.WORKING), "the computer says nothing" to (fails.copy(notNow = null) to State.WORKING))) {
            room.update(one.first, one.second)
            assertEquals(what, listOf(null, null), reasons())
        }
        room.update(fails, State.WORKING)
        atMs += TalkRoom.KEPT_MS
        assertEquals("its time is over", listOf(null, null), reasons())
    }

    /** Somebody at the computer has written to her as well. The message waits on, and nothing else on the page would tell that the press was heard. */
    @Test fun aPressThatDoesNothingIsSaid() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        for (says in listOf(SayResult.Taken(waitsThere()), SayResult.NotReady(Why.WORKING), SayResult.Clock)) {
            assertTrue(room.canGoNow(room.kept.single()))
            computer.hears = says
            room.sendNow(id)
            assertEquals("$says", id to null, room.didNotGo to room.missed)
            room.look()
            assertEquals("there is time to read it", id, room.didNotGo)
        }
        computer.hears = SayResult.NoAnswer
        room.sendNow(id)
        assertEquals("nobody knows that", null to TalkRoom.Asked(id, isNow = true), room.didNotGo to room.missed)
        room.look()
        computer.hears = SayResult.Taken(Kept.Waits(Why.DRAFT, atMs + TalkRoom.KEPT_MS))
        room.sendNow(id)
        assertNull("the page names the draft", room.didNotGo)
        room.look()
        room.sendNow(id)
        assertEquals(listOf(id) to null, computer.typed to room.didNotGo)
    }

    /** "It goes on waiting" would stand below "You asked for it back". */
    @Test fun theWordOfAnEarlierPressGoesWithTheWish() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.hears = SayResult.Taken(waitsThere())
        room.sendNow(id)
        assertEquals(id, room.didNotGo)
        computer.isGone = true
        room.takeBack(id)
        assertEquals(null to true, room.didNotGo to room.isWantedBack(room.kept.single()))
    }

    /** She is no longer one for whom the computer keeps messages. So the message goes on under another id, and the press was for it all the same. */
    @Test fun aPressThatDoesNothingIsSaidUnderTheNewIdToo() = runBlocking {
        val room = room()
        room.look()
        computer.isFull = true
        val before = room.gives("one")
        room.update(reach.copy(keeps = false), State.WORKING)
        room.sendNow()
        assertEquals(listOf(before) to listOf("one"), computer.dropped to computer.plain)
        assertEquals(Fate.Waiting(Why.WORKING), room.fate)
        assertFalse(room.outgoing!!.id == before)
        assertEquals(room.outgoing!!.id, room.didNotGo)
    }

    /** The computer does not count it any more, so the next one is the first. */
    @Test fun whatCameBackStandsBeforeNothing() = runBlocking {
        val room = room()
        room.look()
        val first = room.gives("one")
        computer.isFull = true
        room.draft = "two"
        room.send(LINE)
        assertEquals("the first still waits", Fate.Waiting(Why.WORKING) to false, room.fate to room.canSendNow)
        computer.book[first] = Kept.Back(Kept.Why.UNCERTAIN)
        room.look()
        assertEquals("nothing goes behind a doubt", Fate.Waiting(Why.WORKING) to false, room.fate to room.canSendNow)
        computer.book[first] = Kept.Back(Kept.Why.LATE)
        room.look()
        assertEquals(listOf(Fate.Failed(Failure.LATE)) to Fate.Waiting(Why.WORKING), room.fates() to room.fate)
        assertTrue(room.canSendNow)
        room.sendNow()
        assertEquals("it is still full", room.outgoing!!.id, room.didNotGo)
    }

    /** She works, and the message waits for something else too. Neither the button nor another version would help it. */
    @Test fun oneThatWaitsForMoreThanHerWorkCannotGoNow() = runBlocking {
        val fails = reach.copy(takesNow = false, notNow = Reach.NotNow.FAILS)
        val room = room()
        room.look()
        val first = room.gives("one")
        for (why in listOf(Why.DRAFT, Why.SCROLLED, Why.QUESTION, Why.WORKING)) {
            computer.book[first] = Kept.Waits(why, atMs + TalkRoom.KEPT_MS)
            room.update(reach, State.WORKING)
            room.look()
            assertEquals("the button, $why", why == Why.WORKING, room.canGoNow(room.kept.single()))
            room.update(fails, State.WORKING)
            assertEquals("the reason, $why", Reach.NotNow.FAILS.takeIf { why == Why.WORKING }, room.whyNotNow(room.kept.single()))
        }
    }

    /** The page is old and the computer silent. Behind the two hours the same id may be a new message. */
    @Test fun behindTheTwoHoursNothingGoesNow() = runBlocking {
        val room = room()
        room.look()
        room.gives("one")
        computer.isGone = true
        atMs += TalkRoom.KEPT_MS
        room.look()
        assertEquals(listOf(false), room.kept.map { room.canGoNow(it) })
    }

    /** It has five already. Then it is as without this: one waits on the phone. */
    @Test fun aFullComputerLeavesItOnThePhone() = runBlocking {
        val room = room()
        room.look()
        computer.isFull = true
        room.update(reach, State.IDLE, isBackground = true)
        room.draft = "one"
        room.send(LINE)
        assertEquals(Fate.Waiting(Why.WORKING) to 0, room.fate to room.kept.size)
        repeat(9) { atMs += 10_000; room.look() }
        assertFalse("no older computer is blamed", room.isHeldByHerProgram)
        computer.isFull = false
        room.look()
        assertNull(room.fate)
        assertEquals(listOf(waits()), room.fates())
        assertEquals("written when it was sent", 1, computer.gives.map { it.second }.toSet().size)
    }

    /** Somebody has put an older one there. It knows nothing of the messages, and "not sent" would be a guess. */
    @Test fun anOlderComputerThanBeforeMakesItUncertain() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        computer.knowsNoList = true
        room.look()
        assertEquals(listOf(Fate.Uncertain), room.fates())
        room.takeBack(id)
        assertEquals("one", room.draft)
    }

    /** She asks something: nobody can write to her then, and the list is asked on. */
    @Test fun aQuestionHidesNothing() = runBlocking {
        val room = room()
        room.look()
        val id = room.gives("one")
        room.update(reach.copy(asks = true, keeps = false), State.BLOCKED)
        computer.book[id] = Kept.Waits(Why.QUESTION, atMs + 5)
        room.look()
        assertEquals(listOf(waits(why = Why.QUESTION, untilMs = atMs + 5)), room.fates())
    }

    @Test fun aSilentComputerChangesNothing() = runBlocking {
        val room = room()
        room.look()
        room.gives("one")
        val before = room.fates()
        computer.isGone = true
        repeat(3) { room.look() }
        assertEquals(before, room.fates())
        assertEquals("and after a restart", before, room().fates())
    }

    private companion object {
        const val LINE = "[Written at 14:38, before your last words]"
        const val LATE = "[Written at 14:38, perhaps before your last words]"
    }
}
