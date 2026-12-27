package io.github.umitkacar.kovanz.several

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.several.SeveralRoom.Stop
import io.github.umitkacar.kovanz.several.ToSeveral.End
import io.github.umitkacar.kovanz.several.ToSeveral.Why
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.KeptRead
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Where no words are looked for. */
private suspend fun SeveralRoom.putAway(): Boolean = putAway { true }

/** The calls of a message to several, and that nobody gets it twice. */
@RunWith(RobolectricTestRunner::class)
class SeveralRoomTest {
    /** A computer that keeps the rules of the contract: a book of those that wait or came back, and another of those that she has. */
    private inner class Computer : TalkWay {
        val book = linkedMapOf<UUID, Kept>()
        val has = mutableListOf<Pair<Int, UUID>>()
        /** Each call that came, in its order. */
        val calls = mutableListOf<Triple<Int, UUID, Keep>>()
        val texts = mutableSetOf<String>()
        val works = mutableSetOf<Int>()
        /** What it says to this one instead, and whether it has taken the message all the same. */
        val says = mutableMapOf<Int, Pair<SayResult, Boolean>>()
        val dropped = mutableListOf<UUID>()
        var lists = 0
        var isGone = false
        /** It gives its list, and no answer to the wish to let go of one. */
        var keepsAll = false
        var onCall: suspend (Int) -> Unit = {}
        var onList: suspend () -> Unit = {}
        var onDrop: suspend () -> Unit = {}
        /** How long ago the press was, as each call says it. */
        val olds = mutableListOf<Long?>()
        /** Of these it cannot say whether she has read them. */
        val unsure = mutableSetOf<UUID>()
        /** Whose conversation was begun anew, with the new talk. */
        val talks = mutableMapOf<Int, String>()

        private fun take(number: Int, id: UUID, talk: String?) {
            if (id in book || has.any { it.second == id }) return
            if (talk != null && talk != (talks[number] ?: talkOf(number))) book[id] = Kept.Back(Kept.Why.CLEARED)
            else if (number in works) book[id] = Kept.Waits(Refusal.Why.WORKING, atMs + 7_200_000) else has += number to id
        }
        fun types(number: Int, id: UUID) { book -= id; has += number to id }
        private fun told(id: UUID): SayResult = book[id]?.let { SayResult.Taken(it) } ?: SayResult.Sent

        override suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?): SayResult {
            val number = agent.pin.substringAfterLast('.').toInt()
            if (isGone) return SayResult.NoAnswer
            calls += Triple(number, id, keep.copy(oldMs = null))
            olds += keep.oldMs
            texts += text
            val other = says.remove(number)
            if (other == null || other.second) take(number, id, keep.talk)
            onCall(number)
            return other?.first ?: told(id)
        }
        override suspend fun kept(): KeptRead { lists += 1; onList(); return if (isGone) KeptRead.Lost else KeptRead.Rows(book.map { (id, kept) -> Kept.Row(id, AgentId("", ""), kept) } + has.map { (_, id) -> Kept.Row(id, AgentId("", ""), Kept.Sent) }) }
        override suspend fun latest(agent: AgentId): TalkRead = throw AssertionError("nobody needs her talk for it")
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = throw AssertionError("a call without keep")
        override suspend fun dropSaid(id: UUID): DropResult {
            onDrop()
            return when {
                isGone || keepsAll -> DropResult.NO_ANSWER
                id in unsure -> { book -= id; DropResult.UNKNOWN }
                has.any { it.second == id } -> DropResult.BEGUN
                else -> { dropped += id; book -= id; DropResult.DROPPED }
            }
        }
    }

    @get:Rule val place = TemporaryFolder()
    private var atMs = 1_797_800_000_000L
    /** Since the phone was started. */
    private var steadyMs = 5 * 3_600_000L
    private var start = 7
    private val computer = Computer()
    private val folder get() = File(place.root, "talk")
    private val file get() = File(folder, "several.beside")
    private val notes by lazy { TalkMemory(folder) }
    private fun her(number: Int) = AgentId("1.2.$number", "70.$number")
    /** The app, begun anew. */
    private fun room() = SeveralRoom(computer, SeveralMemory(notes), { steadyMs }, { start }) { atMs }
    /** And whatever only this run remembers is gone. */
    private fun nextRun() = File(place.root, "next").let { next -> next.deleteRecursively(); folder.copyRecursively(next); next.listFiles { file -> file.isDirectory }!!.forEach { it.delete() }; SeveralRoom(computer, SeveralMemory(TalkMemory(next)), { steadyMs }, { start }) { atMs } }
    /** The disk takes nothing new for this one. */
    private fun refuses(name: String) = File(folder, "$name.beside.next").also { assertTrue(it.mkdir()) }
    private fun talkOf(number: Int) = "talk-$number"
    private fun person(number: Int, talk: String? = talkOf(number)): Choice.Person {
        val pane = Pane("%$number", "zoe-$number", "claude", if (number in computer.works) State.WORKING else State.IDLE, null, false, Reach(her(number), true, null, false, null, emptyList(), keeps = true))
        return Choice.Person(Session("s", "garden", listOf(pane)), pane, Gets.of(pane, false), LastWords("All is done.", isQuestion = false, talk = "read meanwhile"), isTicked = true, talk = talk)
    }
    private fun SeveralRoom.begins(count: Int) = begin(TEXT, LINE, (1..count).map(::person))
    private fun SeveralRoom.ends() = message!!.ones.associate { it.agent.pin.substringAfterLast('.').toInt() to it.end }.toSortedMap().values.toList()
    private fun SeveralRoom.idOf(number: Int) = message!!.ones.single { it.agent == her(number) }.id
    private fun nobodyHasItTwice() = assertEquals(computer.has.map { it.first }.distinct(), computer.has.map { it.first })

    @Test fun eachGetsItOnceAndThoseAtWorkComeFirst() = runBlocking {
        computer.works += 3
        val room = room()
        assertTrue(room.begins(4))
        assertEquals("nothing goes before it is said", 0, computer.calls.size)
        room.go()
        assertEquals(listOf(3, 1, 2, 4), computer.calls.map { it.first })
        assertEquals(listOf(End.Has, End.Has, End.Waits(Refusal.Why.WORKING, atMs + 7_200_000), End.Has), room.ends())
        assertEquals("each with an id of her own", 4, computer.calls.map { it.second }.toSet().size)
        assertEquals("the line goes before the words of each, whatever she has said, and it is for the talk that the person has read", listOf(3, 1, 2, 4).map { Keep(LINE, 0, always = true, talk = talkOf(it)) }, computer.calls.map { it.third })
        assertEquals(setOf(TEXT), computer.texts)
        assertNull(room.stopped)
        assertFalse(room.isSending)
    }

    @Test fun allOfItIsOnTheDiskBeforeTheFirstCall() = runBlocking {
        val room = room()
        room.begins(3)
        var isFirst = true
        computer.onCall = {
            val there = SeveralMemory(notes).load()!!
            assertEquals(room.message!!.ones.map { it.id }, there.ones.map { it.id })
            if (isFirst) assertEquals("the mark of this one, and of no other", listOf(true, false, false), there.ones.map { it.tried })
            isFirst = false
        }
        room.go()
        assertFalse(isFirst)
    }

    @Test fun whatCannotBeWrittenDownDoesNotGo() = runBlocking {
        val room = room()
        folder.writeText("no folder")
        assertFalse(room.begins(2))
        assertNull(room.message)
        folder.delete()
        assertTrue(room.begins(3))
        // From the first call on the disk takes nothing.
        computer.onCall = { folder.deleteRecursively(); folder.writeText("no folder") }
        room.go()
        assertEquals("a call without a mark could be said again", listOf(1), computer.calls.map { it.first })
        assertEquals(Stop.NOT_KEPT, room.stopped)
        assertEquals(2, room.left)
    }

    /** One lost answer holds nobody up, and the computer says at the end what became of it. */
    @Test fun aLostAnswerIsADoubtAboutHerAlone() = runBlocking {
        computer.works += 1
        computer.says[1] = SayResult.NoAnswer to true
        computer.says[2] = SayResult.NoAnswer to true
        computer.says[3] = SayResult.NoAnswer to false
        val room = room()
        room.begins(4)
        room.go()
        assertEquals(listOf(End.Waits(Refusal.Why.WORKING, atMs + 7_200_000), End.Has, End.Has, End.Has), room.ends())
        assertEquals("whom the list names is not called again", listOf(1, 2, 3, 4, 3), computer.calls.map { it.first })
        assertEquals("the same id", 1, computer.calls.filter { it.first == 3 }.map { it.second to it.third }.toSet().size)
        nobodyHasItTwice()
    }

    /** Three answers are lost and the line with them. Hours later the person sends the rest, and that press is not for the three. */
    @Test fun aPressForTheRestSaysNoOlderDoubtAgain() = runBlocking {
        for (number in 1..3) computer.says[number] = SayResult.NoAnswer to false
        computer.onList = { computer.isGone = true }
        val room = room()
        room.begins(5)
        room.go()
        assertEquals(Stop.NO_LINE to 2, room.stopped to room.left)
        computer.onList = {}
        computer.isGone = false
        atMs += 3 * 3_600_000L
        computer.says[5] = SayResult.NoAnswer to false
        room.go()
        assertEquals("only one of the rest is said once more", listOf(1, 2, 3, 4, 5, 5), computer.calls.map { it.first })
        assertEquals(3, room.message!!.inDoubt)
    }

    /** Nobody could say into which conversation it comes by then. */
    @Test fun withoutHerTalkNothingIsAskedAgainByItself() = runBlocking {
        computer.says[1] = SayResult.NoAnswer to false
        computer.says[2] = SayResult.NoAnswer to false
        val room = room()
        assertTrue(room.begin(TEXT, LINE, listOf(person(1, talk = null), person(2))))
        room.go()
        assertEquals("her words could not be read, so she gets one call", listOf(1, 2, 2), computer.calls.map { it.first })
        assertEquals(Keep(LINE, 0, always = true), computer.calls.first().third)
        assertTrue(room.message!!.ones.single { it.agent == her(1) }.isInDoubt)
        assertEquals(End.Has, room.message!!.ones.single { it.agent == her(2) }.end)
    }

    /** The rest can go much later. The talk that the person has read is on the disk, and she can be in another one by then. */
    @Test fun inAnotherTalkNobodyGetsTheRest() = runBlocking {
        val before = room()
        before.begins(3)
        computer.onCall = { before.leave() }
        before.go()
        computer.onCall = {}
        computer.talks[2] = "begun anew"
        val room = room()
        room.go()
        assertEquals(listOf(1, 2, 3).map(::talkOf), computer.calls.map { it.third.talk })
        assertEquals(listOf(End.Has, End.Back(Kept.Why.CLEARED), End.Has), room.ends())
        assertEquals("it was not typed", listOf(1, 3), computer.has.map { it.first })
    }

    /** Else those who get the rest three hours later would only hear that it is too late. */
    @Test fun theTwoHoursOfTheComputerCountFromThePress() = runBlocking {
        val room = room()
        room.begins(3)
        computer.onCall = { steadyMs += 10_000; if (it == 2) room.leave() }
        room.go()
        steadyMs += 3 * 3_600_000L
        atMs += 3 * 3_600_000L
        room.go()
        assertEquals(listOf(1, 2, 3), computer.calls.map { it.first })
        assertEquals(listOf<Long?>(0, 10_000, 0), computer.olds)
    }

    /** She reads the hour from which her two hours count. The app has begun anew meanwhile. */
    @Test fun whoGetsTheRestReadsTheTimeOfThatPress() = runBlocking {
        val before = room()
        before.begins(3)
        computer.onCall = { before.leave() }
        before.go()
        computer.onCall = {}
        room().go(LATER)
        assertEquals(listOf(1 to LINE, 2 to LATER, 3 to LATER), computer.calls.map { it.first to it.third.line })
        assertEquals("and the same after a sudden end", LATER, SeveralMemory(notes).load()!!.line)
    }

    /** Hours later she may talk of something else, and nobody has looked at it. */
    @Test fun whoeversWordsWereNotReadIsNotAmongTheRestForLong() = runBlocking {
        val before = room()
        before.begin(TEXT, LINE, listOf(person(1), person(2, talk = null), person(3)))
        computer.onCall = { before.leave() }
        before.go()
        computer.onCall = {}
        assertEquals(2, before.left)
        atMs += 2 * 3_600_000L
        assertEquals("two hours are not over", 2, room().left)
        atMs += 1
        val room = room()
        assertEquals("the page offers the rest without her", 1, room.left)
        room.go()
        assertEquals(listOf(1, 3), computer.calls.map { it.first })
        assertEquals(listOf(End.Has, End.Not(Why.LATE), End.Has), room.ends())
        var words: String? = null
        assertTrue("the person can write to her anew", room.handsOver { words = it; true })
        assertEquals(TEXT, words)
        assertTrue(room.canReplace)
    }

    /** The page can stand open all the while. */
    @Test fun behindTwoHoursNoPressBringsItToHer() = runBlocking {
        val room = room()
        room.begin(TEXT, LINE, listOf(person(1), person(2, talk = null)))
        computer.onCall = { room.leave() }
        room.go()
        assertEquals(SeveralRoom.Stop.LEFT, room.stopped)
        atMs += 2 * 3_600_000L + 1
        room.go()
        assertEquals(listOf(1), computer.calls.map { it.first })
        assertEquals(listOf(End.Has, End.Not(Why.LATE)), room.ends())
        assertNull("nothing is left to send", room.stopped)
    }

    /** Without a press the row says it too, and it is heard once. */
    @Test fun theLookSaysThatItIsTooLateForHer() = runBlocking {
        val room = room()
        room.begin(TEXT, LINE, listOf(person(1), person(2, talk = null), person(3)))
        computer.onCall = { room.leave() }
        room.go()
        val ends = room.ends
        atMs += 2 * 3_600_000L + 1
        room.look()
        room.look()
        assertEquals(1 to ends + 1, room.left to room.ends)
        assertEquals("the others can still get it", SeveralRoom.Stop.LEFT, room.stopped)
        assertEquals("it is on the disk", End.Not(Why.LATE), SeveralMemory(notes).load()!!.ones.single { it.talk == null }.end)
    }

    /** The calls themselves take time: the last one can come behind the two hours. */
    @Test fun itIsLookedAtBeforeEachCall() = runBlocking {
        val room = room()
        room.begin(TEXT, LINE, listOf(person(1), person(2, talk = null)))
        computer.onCall = { atMs += 2 * 3_600_000L + 1 }
        room.go()
        assertEquals(listOf(1), computer.calls.map { it.first })
        assertEquals(listOf(End.Has, End.Not(Why.LATE)), room.ends())
    }

    private fun leavesOneWhoWasNotRead() = runBlocking {
        val room = room()
        room.begin(TEXT, LINE, listOf(person(1), person(2, talk = null)))
        computer.onCall = { room.leave() }
        room.go()
        computer.onCall = {}
    }

    /** The person or the network sets the clock of the phone back, and three hours look like one. */
    @Test fun aClockThatIsSetBackGivesHerNoMoreTime() {
        leavesOneWhoWasNotRead()
        steadyMs += 2 * 3_600_000L
        atMs += 3_600_000L
        assertEquals("two hours are not over", 1, room().left)
        steadyMs += 1
        assertEquals(0 to listOf(End.Has, End.Not(Why.LATE)), room().run { left to ends() })
    }

    /** The steady clock begins anew with the phone. All of its time lies behind the press then, and it never says more than has passed. */
    @Test fun behindANewStartOfThePhoneItSaysWhatItKnows() {
        leavesOneWhoWasNotRead()
        steadyMs = 60_000
        atMs += 120_000
        assertEquals("nobody is late behind two minutes", 1, room().left)
        steadyMs = 2 * 3_600_000L + 1
        assertEquals("the phone has run for longer than that since", 0, room().left)
    }

    /** Nobody has looked until the new start runs longer than the old one did at the press: the steady clock alone would say one hour. */
    @Test fun anotherStartOfThePhoneIsKnownByItsNumber() {
        leavesOneWhoWasNotRead()
        steadyMs += 3_600_000L
        assertEquals("the same start, one hour later", 1, room().left)
        start = 8
        assertEquals("six hours lie behind the press for certain", 0, room().left)
    }

    /** One of an earlier version of the app has only the clock on the wall. */
    @Test fun aMessageWithoutTheSteadyClockIsReadToo() {
        leavesOneWhoWasNotRead()
        val old = JSONObject(file.readText())
        old.remove("steady")
        file.writeText(old.toString())
        steadyMs += 9 * 3_600_000L
        assertEquals(1, room().left)
        atMs += 2 * 3_600_000L + 1
        assertEquals(0, room().left)
    }

    @Test fun afterANewStartNoIdIsSaidAgain() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        computer.onCall = { if (it == 2) hold.await() }
        val before = room()
        before.begins(4)
        // The app ends while the second call is on its way.
        val app = launch { before.go() }
        while (computer.calls.size < 2) yield()
        app.cancelAndJoin()
        computer.has.removeAll { it.first == 2 }
        computer.onCall = {}
        val room = room()
        assertEquals("it does not go on by itself", listOf(1, 2), computer.calls.map { it.first })
        assertEquals(Stop.LEFT, room.stopped)
        assertEquals(2, room.left)
        room.look()
        assertTrue("nobody knows of it", room.message!!.ones.single { it.agent == her(2) }.isInDoubt)
        room.go()
        assertEquals("the two that had not been called, and never the doubt", listOf(1, 2, 3, 4), computer.calls.map { it.first })
        assertEquals("with the ids of the first time", room.message!!.ones.map { it.id }, computer.calls.map { it.second })
        assertNull(room.stopped)
        assertTrue(room.message!!.ones.single { it.agent == her(2) }.isInDoubt)
        nobodyHasItTwice()
    }

    @Test fun itPausesWhenTheAppLeavesTheFront() = runBlocking {
        val room = room()
        room.begins(4)
        computer.onCall = { if (it == 2) room.leave() }
        room.go()
        assertEquals("the call on its way may end", listOf(End.Has, End.Has, null, null), room.ends())
        assertEquals(Stop.LEFT to 2, room.stopped to room.left)
        computer.onCall = {}
        room.go()
        assertEquals(List(4) { End.Has }, room.ends())
        nobodyHasItTwice()
    }

    /** About a try before it such a word says nothing. */
    @Test fun aWordAboutOneTryStopsTheRest() = runBlocking {
        for ((says, why) in listOf(SayResult.Clock to Stop.CLOCK, SayResult.TakenOff to Stop.TAKEN_OFF, SayResult.NotSent to Stop.NO_LINE)) {
            val room = room()
            room.begins(3)
            computer.calls.clear()
            computer.says[2] = says to false
            room.go()
            assertEquals("$says", listOf(1, 2), computer.calls.map { it.first })
            assertEquals("$says", listOf(End.Has, null, null), room.ends())
            assertEquals("$says", why to 2, room.stopped to room.left)
            room.putAway()
        }
    }

    @Test fun afterALostTrySuchAWordLeavesTheDoubt() = runBlocking {
        val noes = listOf(SayResult.NotReady(Refusal.Why.WORKING), SayResult.AgentEnded, SayResult.Changed, SayResult.BadText)
        for (says in listOf(SayResult.Clock, SayResult.TakenOff, SayResult.NotSent, SayResult.NoAnswer) + noes) {
            val room = room()
            room.begins(1)
            computer.says[1] = SayResult.NoAnswer to false
            var tries = 0
            computer.onCall = { if (++tries == 1) computer.says[1] = says to false }
            room.go()
            assertEquals("$says", 2, tries)
            assertTrue("$says", room.message!!.ones.single().isInDoubt)
            assertEquals("$says", 0, room.left)
            assertNull("$says", room.stopped)
            room.putAway()
        }
    }

    @Test fun aCertainNoIsOneAndHoldsNobodyUp() = runBlocking {
        computer.says[1] = SayResult.AgentEnded to false
        computer.says[2] = SayResult.Changed to false
        computer.says[3] = SayResult.NotReady(Refusal.Why.WORKING) to false
        val room = room()
        room.begins(4)
        room.go()
        assertEquals(listOf(End.Not(Why.ENDED), End.Not(Why.CHANGED), End.Not(Why.NOT_READY), End.Has), room.ends())
        assertEquals("only she can still get it", 1, room.left)
        val id = room.idOf(3)
        room.go()
        assertEquals(End.Has, room.ends()[2])
        assertEquals("with the same id", id, computer.calls.last().second)
    }

    @Test fun threeLostAnswersAskWhetherTheComputerIsThere() = runBlocking {
        computer.isGone = true
        val room = room()
        room.begins(20)
        room.go()
        assertEquals(1, computer.lists)
        assertEquals(Stop.NO_LINE to 17, room.stopped to room.left)
    }

    @Test fun oneThatWaitedAndIsTyped() = runBlocking {
        computer.works += listOf(1, 2, 3)
        val room = room()
        room.begins(3)
        room.go()
        computer.types(1, room.idOf(1))
        computer.book[room.idOf(2)] = Kept.Back(Kept.Why.ENDED)
        computer.book -= room.idOf(3)
        computer.isGone = true
        val before = room.message
        room.look()
        assertEquals("no answer says nothing", before, room.message)
        computer.isGone = false
        room.look()
        assertEquals(End.Has, room.ends()[0])
        assertEquals(End.Back(Kept.Why.ENDED), room.ends()[1])
        assertTrue("the computer does not know it any more", room.message!!.ones.single { it.agent == her(3) }.isInDoubt)
        room.go()
        assertEquals("and no id is said again for that", 3, computer.calls.size)
        assertEquals("a new start knows as much", room.message, room().message)
    }

    @Test fun eachIsCountedOnce() {
        val ends = listOf(End.Has, End.Has, End.Waits(Refusal.Why.WORKING, 9), End.Back(Kept.Why.UNCERTAIN), End.Back(Kept.Why.LATE), End.Not(Why.ENDED), End.TakenBack, null)
        val message = ToSeveral(TEXT, LINE, 5, ends.mapIndexed { i, end -> ToSeveral.One(her(i), tried = end != null, end = end) })
        assertEquals(listOf(2, 1, 1, 1, 3), message.run { listOf(has, waiting.size, inDoubt, takenBack, hasNot) })
        assertEquals("one can still go", 7, message.gone)
    }

    @Test fun takenBack() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(3)
        room.go()
        computer.types(2, room.idOf(2))
        computer.isGone = true
        assertFalse("nobody answered", room.takeBack())
        assertTrue(room.ends()[0] is End.Waits)
        computer.isGone = false
        assertTrue(room.takeBack())
        assertEquals(End.TakenBack, room.ends()[0])
        assertEquals("she has it by now, and the list says so", End.Has, room.ends()[1])
        assertEquals(listOf(room.idOf(1)), computer.dropped)
        assertNull(room.back)
    }

    /** Android can end the app while one after the other is asked. Whoever was not asked yet would get it in spite of the wish. */
    @Test fun theWishToTakeItBackOutlivesTheApp() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        assertTrue("or this shows nothing", room.ends().all { it is End.Waits })
        computer.onDrop = { awaitCancellation() }
        val asking = launch { room.takeBack() }
        while (!room.isTakingBack) yield()
        yield()
        val next = room() // it knows what is on the disk in this moment
        asking.cancelAndJoin()
        computer.onDrop = {}
        next.look()
        assertEquals("the next run asks each of them", listOf<End?>(End.TakenBack, End.TakenBack), next.ends())
    }

    /** The computer was silent for a while. She has the rest of her work before her, and would get it behind that. */
    @Test fun whatWasTakenBackIsAskedForUntilTheComputerAnswers() = runBlocking {
        computer.works += listOf(1, 2, 3)
        val room = room()
        room.begins(3)
        room.go()
        computer.keepsAll = true
        assertFalse(room.takeBack())
        room.look()
        assertTrue("again no answer", room.message!!.ones.all { it.isWanted && it.end is End.Waits })
        assertFalse("and the wish does not go with the page", room.putAway())
        assertFalse(room.takeBack())
        assertEquals(SeveralRoom.Back.NOT_ALL, room.back)
        computer.keepsAll = false
        computer.types(2, room.idOf(2))
        room.look()
        assertEquals(listOf<End?>(End.TakenBack, End.Has, End.TakenBack), room.ends())
        assertEquals("what was said of the press is over", false to null, room.message!!.ones.any { it.isWanted } to room.back)
        val asked = computer.dropped.size
        room.look()
        assertEquals("nobody is asked for any more", asked, computer.dropped.size)
    }

    /** The disk is full and the computer silent, and nobody but the page can say so. The wish holds as long as the app runs, also when another computer is opened meanwhile. */
    @Test fun aWishThatTheDiskRefusesHoldsAndIsSaid() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        val inTheWay = refuses("several")
        assertFalse("nobody wants anything yet", room.isWishNotWritten)
        computer.isGone = true
        assertFalse(room.takeBack())
        assertTrue(room.isWishNotWritten)
        assertEquals("or this shows nothing", listOf(false, false), nextRun().message!!.ones.map { it.isWanted })
        val later = room()
        assertEquals("whoever reads it in this run knows it", listOf(true, true) to true, later.message!!.ones.map { it.isWanted } to later.isWishNotWritten)
        later.look()
        assertTrue("it refuses again", later.isWishNotWritten)
        assertTrue(inTheWay.delete())
        later.look()
        assertEquals("the computer has still said nothing, and it is written all the same", false to listOf(true, true), later.isWishNotWritten to nextRun().message!!.ones.map { it.isWanted })
        computer.isGone = false
        val next = nextRun()
        next.look()
        assertEquals("so the next run asks for each of them", listOf<End?>(End.TakenBack, End.TakenBack), next.ends())
    }

    /** The disk says something older then, and that costs nothing: the computer is asked once more. */
    @Test fun behindAnAnswerNobodyHearsOfTheDisk() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        refuses("several")
        assertTrue(room.takeBack())
        assertEquals(listOf<End?>(End.TakenBack) to false, room.ends() to room.isWishNotWritten)
        assertEquals("and this run does not ask again", listOf<End?>(End.TakenBack), room().ends())
    }

    /** Its computer is not the open one any more, and neither the wish nor the answer to it comes onto the disk. */
    @Test fun whatTheDiskRefusesIsAskedForWithoutARoomToo() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        val ids = listOf(room.idOf(1), room.idOf(2))
        val inTheWay = refuses("several")
        computer.isGone = true
        assertFalse(room.takeBack())
        computer.isGone = false
        val memory = SeveralMemory(notes)
        repeat(2) { memory.asksForTheWanted(computer) { atMs } }
        assertEquals("each of them once", ids, computer.dropped)
        assertTrue(inTheWay.delete())
        memory.asksForTheWanted(computer) { atMs }
        assertEquals("the disk has the answers now", listOf<End?>(End.TakenBack, End.TakenBack), nextRun().ends())
    }

    /** The page is the only place where they stand then. */
    @Test fun wordsThatCannotBeSavedHideNoPage() = runBlocking {
        computer.says[1] = SayResult.NotSent to false
        val room = room()
        room.begins(2)
        room.go()
        val given = mutableListOf<String?>()
        assertFalse(room.putAway { given += it; false })
        assertEquals(SeveralRoom.Back.NOT_KEPT to 2, room.back to room.left)
        assertTrue(room.putAway { given += it; true })
        assertEquals("the whole text, and nothing is taken away again", 2 to 1, given.size to given.toSet().size)
    }

    /** Its call was lost for good, and the computer says so only when it is asked to let go of it. */
    @Test fun wordsOfACallThatNeverArrivedAreNotHidden() = runBlocking {
        for (isSure in listOf(true, false)) {
            val room = room()
            room.begins(1)
            computer.says[1] = SayResult.NoAnswer to false
            computer.onCall = { computer.onCall = {}; computer.says[1] = SayResult.NoAnswer to false }
            room.go()
            assertTrue(room.message!!.ones.single().isInDoubt)
            if (!isSure) computer.unsure += room.idOf(1)
            val given = mutableListOf<String?>()
            assertTrue(room.putAway { given += it; true })
            assertEquals("the computer has never typed it: $isSure", if (isSure) listOf<String?>(TEXT) else emptyList(), given)
        }
    }

    /** After a day the computer names none of them any more, and gives none. */
    @Test fun aWishOfLongAgoHoldsNoPage() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        computer.isGone = true
        assertFalse(room.takeBack())
        assertFalse("today it could still go to her", room.putAway())
        assertTrue(room.asksOn)
        atMs += 27 * 3_600_000L
        assertFalse("and the phone does not ask for it any more", room.asksOn)
        assertTrue(room.putAway())
    }

    /** What was said of an earlier press does not stand beside a change that worked. */
    @Test fun withNobodyToAskTheOldWordGoes() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        computer.isGone = true
        assertFalse(room.takeBack())
        assertEquals(SeveralRoom.Back.NOT_ALL, room.back)
        computer.isGone = false
        computer.book[room.idOf(1)] = Kept.Back(Kept.Why.LATE)
        room.look()
        val ends = room.ends
        assertTrue(room.takeBack(all = true))
        assertNull(room.back)
        assertEquals("and nothing new is heard", ends, room.ends)
    }

    /** Written on Friday evening, and nobody has looked since. A row that went away would say that all have it. */
    @Test fun whatNotAllHaveStaysUntilThePersonHasReadIt() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(2)
        room.go()
        atMs += 48 * 3_600_000L
        computer.book.clear()
        computer.has.clear()
        val later = room()
        later.look()
        assertEquals("nobody knows of her any more", listOf(null, End.Has), later.ends())
        assertTrue(later.message!!.ones.single { it.agent == her(1) }.isInDoubt)
        assertEquals("with its words", TEXT, SeveralMemory(notes).load()!!.text)
        val lists = computer.lists
        later.look()
        assertEquals("and the computer is not asked for ever", lists, computer.lists)
        assertFalse(later.canBegin)
        assertTrue(later.putAway())
        assertFalse(file.exists())
    }

    /** The computer gives her nothing else of this phone as long as it has a doubt, and without the id nobody could end that. */
    @Test fun aDoubtIsLetGoOfBeforeItIsHidden() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(3)
        room.go()
        val (doubt, waits) = room.idOf(1) to room.idOf(2)
        computer.book[doubt] = Kept.Back(Kept.Why.UNCERTAIN)
        room.look()
        computer.isGone = true
        assertFalse(room.putAway())
        assertEquals("the page says why it stays", SeveralRoom.Back.NOT_AWAY, room.back)
        assertTrue("the id is still here, also behind a restart", SeveralMemory(notes).load()!!.ones.single { it.id == doubt }.isInDoubt)
        computer.isGone = false
        assertTrue(room.putAway())
        assertEquals("whoever waits gets it all the same", listOf(doubt) to setOf(waits), computer.dropped to computer.book.keys)
        assertNull(room.message)
        assertFalse(file.exists())
    }

    /** She still gets it, and the computer can still give it back: nobody else has the words then. */
    @Test fun theWordsOfAHiddenMessageStayAsLongAsItCanComeBack() = runBlocking {
        computer.works += listOf(2, 3)
        val room = room()
        room.begins(3)
        room.go()
        val (has, waits, other) = listOf(1, 2, 3).map { room.idOf(it) }
        assertNull("its page is there", room.hiddenWords(waits))
        assertTrue(room.putAway())
        assertNull(room.message)
        assertTrue("another one can be written", room.canBegin)
        val later = room()
        assertEquals("the next run of the app knows it too", listOf(null, TEXT, TEXT), listOf(has, waits, other).map(later::hiddenWords))
        assertTrue("Unpair says that it may still go", SeveralMemory(notes).lying(atMs).mayStillGo)
        later.letsGoOfHidden(waits)
        assertEquals(listOf(null, TEXT), listOf(waits, other).map(later::hiddenWords))
        atMs += 2 * 3_600_000L + SeveralRoom.AGAIN_MS
        SeveralMemory(notes).prune(atMs)
        assertFalse("nothing can come back any more, so a start of the app deletes them", File(folder, "several-hidden.beside").exists())
        assertFalse(SeveralMemory(notes).lying(atMs).mayStillGo)
    }
    /** All agents were stopped while the computer was silent. No page is left that could ask, and she would get it in the middle of her rest. */
    @Test fun aHiddenMessageIsAskedForUntilTheComputerAnswers() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        val (waits, other) = room.idOf(1) to room.idOf(2)
        assertTrue(room.putAway())
        computer.isGone = true
        room.wantsBack(listOf(waits, UUID.randomUUID()))
        room.look()
        computer.isGone = false
        computer.dropped.clear()
        val later = room()
        later.look()
        assertEquals("the next run of the app asks for it", listOf(waits) to setOf(other), computer.dropped to computer.book.keys)
        assertEquals("nobody knows here whether the words stand elsewhere", listOf(TEXT, TEXT), listOf(waits, other).map(later::hiddenWords))
        repeat(2) { later.look() }
        assertEquals("behind an answer nobody asks", listOf(waits), computer.dropped)
        later.wantsBack(listOf(other))
        later.look()
        assertEquals("the next stop asks again", listOf(waits, other), computer.dropped)
    }
    /** And the disk was full when all were stopped. */
    @Test fun aHiddenMessageIsAskedForWithoutTheDiskToo() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        val waits = room.idOf(1)
        assertTrue(room.putAway())
        val inTheWay = refuses("several-hidden")
        computer.isGone = true
        room.wantsBack(listOf(waits))
        room.look()
        fun wanted() = SeveralMemory(TalkMemory(File(place.root, "next"))).also { nextRun() }.hidden().flatMap { it.wanted }
        assertEquals("or this shows nothing", emptyList<UUID>(), wanted())
        assertTrue(inTheWay.delete())
        room.look()
        assertEquals("the next run of the app knows it", listOf(waits), wanted())
        refuses("several-hidden")
        computer.isGone = false
        repeat(2) { room().look() }
        assertEquals("once, also when the disk does not take the answer", listOf(waits), computer.dropped)
    }
    /** The person is at another computer, so no room is there that could ask. One message is hidden, and the next one has its page. */
    @Test fun withoutARoomTheDiskAloneKnowsWhomToAskFor() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(1)
        room.go()
        val hidden = room.idOf(1)
        assertTrue(room.putAway())
        room.begins(3)
        room.go()
        val (first, second, has) = listOf(1, 2, 3).map { room.idOf(it) }
        computer.isGone = true
        room.wantsBack(emptyList())
        room.wantsBack(listOf(hidden))
        val memory = SeveralMemory(notes)
        memory.asksForTheWanted(computer) { atMs }
        assertEquals("no answer ends no wish", listOf(true, true, false), memory.load()!!.ones.map { it.isWanted })
        computer.isGone = false
        computer.types(2, second)
        repeat(2) { memory.asksForTheWanted(computer) { atMs } }
        assertEquals("each of them once, and nobody who has it", listOf(first, hidden), computer.dropped)
        assertEquals(listOf(first to End.TakenBack, has to End.Has), memory.load()!!.ones.filter { it.id != second }.map { it.id to it.end })
        assertFalse("she has it, and the wish is over", memory.load()!!.ones.any { it.isWanted })
        assertEquals("a room that opens now knows it", End.TakenBack, room().ends().first())
    }
    /** The disk gives one of the two files, and the other one not. */
    @Test fun whoseHiddenPagesCannotBeReadIsAskedForTheOtherOnesAllTheSame() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        val waits = room.idOf(1)
        room.wantsBack(emptyList())
        File(folder, "several-hidden.beside/x").mkdirs()
        SeveralMemory(notes).asksForTheWanted(computer) { atMs }
        assertEquals("the message with a page", listOf(waits), computer.dropped)
    }
    /** The page would go when the computer has answered for the one in doubt, and all are stopped in that time. The report has none of its words. */
    @Test fun aStopWhileThePageIsBeingHiddenKeepsThePage() = runBlocking {
        val (room, waits) = whileItIsPutAway { room, waits -> room.wantsBack(listOf(waits)) }
        assertEquals("the words stand here", TEXT, room.message?.text)
        assertTrue("and the wish with them", room.message!!.ones.single { it.id == waits }.isWanted)
        assertEquals(emptyList<SeveralMemory.Hidden>(), SeveralMemory(notes).hidden())
        room.look()
        assertEquals("she does not get it later", End.TakenBack, room.ends()[1])
        assertTrue("whoever has seen that can put it away", room.putAway())
    }
    @Test fun whatCameBackWhileThePageIsBeingHiddenKeepsThePage() = runBlocking {
        val (room, waits) = whileItIsPutAway { room, waits -> computer.book -= waits; assertTrue(room.wasTakenBack(waits)) }
        assertEquals("the report says that the words are here", TEXT to End.TakenBack, room.message?.text to room.message?.ones?.single { it.id == waits }?.end)
        assertTrue(room.putAway())
    }
    /** One is in doubt and one waits. [comes] before the computer has answered for the doubt. */
    private suspend fun whileItIsPutAway(comes: (SeveralRoom, UUID) -> Unit): Pair<SeveralRoom, UUID> = coroutineScope {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        val waits = room.idOf(2)
        computer.book[room.idOf(1)] = Kept.Back(Kept.Why.UNCERTAIN)
        room.look()
        val answer = CompletableDeferred<Unit>()
        var isAsked = false
        computer.onDrop = { isAsked = true; answer.await() }
        val hides = launch { room.putAway() }
        while (!isAsked) yield()
        comes(room, waits)
        computer.onDrop = {}
        answer.complete(Unit)
        hides.join()
        room to waits
    }
    @Test fun behindItsTimeNobodyAsksForAHiddenMessage() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        val waits = room.idOf(1)
        assertTrue(room.putAway())
        room.wantsBack(listOf(waits))
        atMs += 2 * 3_600_000L + SeveralRoom.AGAIN_MS
        room.look()
        assertEquals("the computer has given it back by itself", emptyList<UUID>(), computer.dropped)
    }

    /** The words are written down, and then the disk does not let go of the page. */
    @Test fun aPageThatCouldNotGoHasItsWordsItself() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        val id = room.idOf(1)
        assertTrue(file.delete())
        File(file, "x").mkdirs()
        repeat(2) { assertFalse(room.putAway()) }
        assertEquals("a second press lays no second one", listOf(setOf(id)), SeveralMemory(notes).hidden().map { it.untilMs.keys })
        assertNull("Stop all tells the page", room.hiddenWords(id))
        file.deleteRecursively()
        assertTrue(room.putAway())
        assertEquals("behind it they are hidden", TEXT, room.hiddenWords(id))
    }
    @Test fun whoseWordsCannotBeKeptThatPageStays() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        File(folder, "several-hidden.beside/x").mkdirs()
        assertFalse(room.putAway())
        assertEquals("it is the phone, and not the computer", SeveralRoom.Back.NOT_KEPT, room.back)
        assertEquals(TEXT, room.message!!.text)
        assertTrue(file.exists())
    }

    /** The next message takes the place of the one with the doubt, and the id would go with it. */
    @Test fun aDoubtOfTheMessageBeforeIsLetGoOf() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        val doubt = room.idOf(1)
        computer.book[doubt] = Kept.Back(Kept.Why.UNCERTAIN)
        computer.book[room.idOf(2)] = Kept.Back(Kept.Why.LATE)
        room.look()
        assertTrue(room.handsOver { true })
        assertTrue(room.begin(TEXT, LINE, listOf(person(2))))
        assertEquals("it is on the disk with the new one", listOf(doubt), SeveralMemory(notes).load()!!.owed)
        computer.keepsAll = true
        room.go()
        assertEquals("nobody has answered", listOf(doubt), room.message!!.owed)
        computer.keepsAll = false
        val later = room()
        later.look()
        assertEquals(listOf(doubt) to emptyList<UUID>(), computer.dropped to later.message!!.owed)
        later.look()
        assertEquals("once is enough", listOf(doubt), computer.dropped)
    }

    /** All agents were stopped, and the computer gave no list and no answer. The third call was lost and may arrive still. */
    @Test fun whatWaitsAtAStopOfAllIsAskedForUntilTheComputerAnswers() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.wantsBack(listOf(UUID.randomUUID()))
        assertNull("there is no message", room.message)
        room.begins(4)
        computer.says[3] = SayResult.NoAnswer to false
        computer.onCall = { if (it == 3) computer.says[3] = SayResult.NoAnswer to false }
        room.go()
        assertTrue("or this shows nothing: ${room.ends()}", room.ends().let { it[0] is End.Waits && it[1] is End.Waits && it[2] == null && it[3] == End.Has })
        room.wantsBack(emptyList())
        assertEquals("on the disk before anybody is asked", listOf(true, true, true, false) to emptyList<UUID>(), SeveralMemory(notes).load()!!.ones.map { it.isWanted } to computer.dropped)
        val next = room()
        computer.keepsAll = true
        next.look()
        assertEquals("again no answer", listOf(true, true, true, false), next.message!!.ones.map { it.isWanted })
        computer.keepsAll = false
        computer.types(2, next.idOf(2))
        next.look()
        assertEquals(listOf<End?>(End.TakenBack, End.Has, End.TakenBack, End.Has), next.ends())
        assertFalse("nobody is asked for any more", next.message!!.ones.any { it.isWanted })
    }

    /** The stop came while a call was out. */
    @Test fun theWishOfAStopHoldsForTheCallThatIsOutAndForNoLaterOne() = runBlocking {
        computer.works += 1
        for (says in listOf(null, SayResult.NotReady(Refusal.Why.WORKING), SayResult.Clock)) {
            val room = room()
            assertTrue(room.begins(1))
            if (says != null) computer.says[1] = says to false
            computer.onCall = { room.wantsBack(emptyList()) }
            room.go()
            computer.onCall = {}
            assertEquals("$says", says == null, room.message!!.ones.single().isWanted)
            // The person sends the rest.
            if (says != null) room.go()
            assertTrue("$says: or this shows nothing", room.ends().single() is End.Waits)
            room.look()
            assertEquals("$says", says == null, room.ends().single() == End.TakenBack)
            room.takeBack()
            assertTrue(room.putAway())
        }
    }

    /** All agents were stopped. The list names nobody whom the computer has let go of. */
    @Test fun whatComesBackWithTheStopOfAllIsNoDoubt() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(2)
        room.go()
        assertTrue("or this shows nothing", room.ends()[0] is End.Waits)
        assertFalse(room.wasTakenBack(UUID.randomUUID()))
        assertEquals(DropResult.DROPPED, computer.dropSaid(room.idOf(1)))
        assertTrue(room.wasTakenBack(room.idOf(1)))
        room.look()
        assertEquals(listOf(End.TakenBack, End.Has), room.ends())
        assertEquals("the next run of the app says the same", listOf(End.TakenBack, End.Has), room().ends())
        assertTrue("its words can go into the field", room.handsOver { true })
    }
    @Test fun anAnswerThatComesBehindTheStopOfAllIsTheOlderWord() = runBlocking {
        computer.works += 1
        val room = room()
        computer.says[1] = SayResult.Taken(Kept.Waits(Refusal.Why.WORKING, 9)) to true
        computer.onCall = { computer.dropSaid(room.idOf(1)); room.wasTakenBack(room.idOf(1)) }
        room.begins(1)
        room.go()
        assertEquals(listOf(End.TakenBack), room.ends())
    }

    /** Its answer was lost, and the list came only behind the next message. */
    @Test fun oneThatOnlyWaitsIsNotTakenBackByTheNextMessage() = runBlocking {
        val doubt = UUID.randomUUID()
        val new = ToSeveral(TEXT, LINE, atMs, listOf(ToSeveral.One(her(2), tried = true, end = End.Has)), notes.pairing, owed = listOf(doubt))
        SeveralMemory(notes).save(new)
        computer.book[doubt] = Kept.Waits(Refusal.Why.WORKING, atMs + 1)
        val room = room()
        room.look()
        assertEquals(emptyList<UUID>() to emptyList<UUID>(), computer.dropped to room.message!!.owed)
        assertTrue(doubt in computer.book)
    }

    /** The computer counts from the arrival, and the rest can go many hours behind the first press. */
    @Test fun aDoubtOfTheRestIsKnownAsLongAsAnyOther() = runBlocking {
        val before = room()
        before.begins(2)
        computer.onCall = { before.leave() }
        before.go()
        computer.onCall = {}
        atMs += 10 * 3_600_000L
        val room = room()
        room.go()
        val doubt = room.idOf(2)
        computer.has.removeAll { it.second == doubt }
        computer.book[doubt] = Kept.Back(Kept.Why.UNCERTAIN)
        SeveralMemory(notes).save(room.message!!.with(doubt) { it.copy(end = null) })
        atMs += 20 * 3_600_000L
        val later = room()
        later.look()
        assertEquals("the computer still names it", End.Back(Kept.Why.UNCERTAIN), later.message!!.ones.single { it.id == doubt }.end)
        assertTrue(later.putAway())
        assertEquals("and has to let go of it", listOf(doubt), computer.dropped)
    }

    /** A lost answer can hide that it only waits, and that one is not taken back by hiding it. */
    @Test fun theListIsAskedBeforeADoubtIsLetGoOf() = runBlocking {
        computer.works += 1
        computer.says[1] = SayResult.NoAnswer to true
        val room = room()
        room.begins(1)
        computer.onList = { computer.isGone = true }
        room.go()
        assertTrue(room.message!!.ones.single().isInDoubt)
        computer.onList = {}
        computer.isGone = false
        assertTrue(room.putAway())
        assertEquals("it still waits for her", 0 to 1, computer.dropped.size to computer.book.size)
    }

    /** Nobody has got them, so they are in no other place. */
    @Test fun wordsThatNobodyTookAreNotLost() = runBlocking {
        for (says in listOf(SayResult.AgentEnded, SayResult.Changed, SayResult.BadText)) {
            val room = room()
            room.begins(2)
            for (number in 1..2) computer.says[number] = says to false
            room.go()
            assertEquals("$says", TEXT, SeveralMemory(notes).load()!!.text)
            assertFalse("$says, and no other takes its place", room.begins(1))
            assertTrue("$says", room.handsOver { it == TEXT })
            assertTrue("$says", room.canBegin)
            room.putAway()
        }
        for (why in listOf(Kept.Why.ENDED, Kept.Why.NO_FILE)) {
            computer.works += 1
            val room = room()
            room.begins(1)
            room.go()
            computer.book[room.idOf(1)] = Kept.Back(why)
            room.look()
            assertEquals("$why", TEXT, SeveralMemory(notes).load()!!.text)
            assertTrue("$why", room.handsOver { it == TEXT })
            room.putAway()
        }
    }

    @Test fun wordsInDoubtStayWithTheirMessage() = runBlocking {
        computer.isGone = true
        val room = room()
        room.begins(1)
        room.go()
        assertTrue(room.message!!.ones.single().isInDoubt)
        assertFalse("she may have them", room.handsOver { throw AssertionError("into the field") })
        assertEquals(TEXT, SeveralMemory(notes).load()!!.text)
        computer.isGone = false
        assertTrue(room.takeBack(all = true))
        assertTrue("now it is certain that she never gets them", room.handsOver { it == TEXT })
    }

    /** The disk takes the field and then no more. At the next start they would stand there once more. */
    @Test fun whatDoesNotGoFromHereGoesFromTheFieldAgain() = runBlocking {
        computer.says[1] = SayResult.BadText to false
        val room = room()
        room.begins(1)
        room.go()
        val aside = File(place.root, "aside")
        val field = mutableListOf<String?>()
        assertFalse(room.handsOver { words -> field += words; if (words != null) { folder.renameTo(aside); folder.writeText("no folder") }; true })
        assertEquals(listOf(TEXT, null), field)
        assertEquals(TEXT, room.message!!.text)
        folder.delete()
        aside.renameTo(folder)
        assertTrue(room.handsOver { it == TEXT })
    }

    /** The host keeps a book for each pairing. The old one may still type what it was given, and to the new one the computer calls it dropped. */
    @Test fun aNewPairingFreesNothingThatTheOldOneGave() = runBlocking {
        computer.works += 1
        computer.says[2] = SayResult.NoAnswer to false
        computer.says[4] = SayResult.AgentEnded to false
        val before = SeveralRoom(computer, SeveralMemory(TalkMemory(folder, "phone-1"))) { atMs }
        before.begins(5)
        // The fifth is never called.
        computer.onCall = { if (it == 4) before.leave() }
        before.go()
        assertEquals(listOf(End.Waits(Refusal.Why.WORKING, atMs + 7_200_000), null, End.Has, End.Not(Why.ENDED), null), before.ends())
        // Its book is empty for the new one.
        computer.book.clear()
        val memory = SeveralMemory(TalkMemory(folder, "phone-2"))
        val room = SeveralRoom(computer, memory) { atMs }
        val doubt = End.Back(Kept.Why.UNCERTAIN)
        assertEquals("at once, and nobody was asked", listOf(doubt, doubt, End.Has, End.Not(Why.ENDED), null), room.ends())
        assertEquals("on the disk too", room.message, memory.load())
        assertTrue(room.takeBack(all = true))
        assertEquals("only she who was never called", listOf(room.idOf(5)), computer.dropped)
        assertEquals(listOf(doubt, doubt, End.Has, End.Not(Why.ENDED), End.TakenBack), room.ends())
        assertFalse(room.message!!.ones.filter { it.end == doubt }.any { it.isFree })
        assertEquals("what is given now belongs to the new one", "phone-2", room.message!!.pairing)
    }

    /** They are never in two places, and never in none. */
    @Test fun theWordsGoIntoTheFieldWhenNobodyGetsThemFromHere() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        val field = mutableListOf<String>()
        fun hands(isWritten: Boolean = true) = room.handsOver { words -> isWritten.also { if (it) field += words!! } }
        room.begins(3)
        room.go()
        assertFalse("two still wait", hands())
        assertEquals(TEXT, SeveralMemory(notes).load()!!.text)
        room.takeBack()
        assertFalse("the disk does not take them there", hands(isWritten = false))
        assertEquals("so they stay here", TEXT, SeveralMemory(notes).load()!!.text)
        assertTrue(hands())
        assertNull(SeveralMemory(notes).load()!!.text)
        assertFalse("once", hands())
        assertEquals(listOf(TEXT), field)
    }

    @Test fun whereNothingCouldBeTakenBackNoWordsCome() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(2)
        room.go()
        computer.types(1, room.idOf(1))
        assertTrue(room.takeBack())
        assertEquals(SeveralRoom.Back.NOTHING, room.back)
        assertFalse(room.handsOver { throw AssertionError("they have it") })
        assertNull(SeveralMemory(notes).load()!!.text)
    }

    /** Two hours were over. Nobody has the words then, and they would be in no place. */
    @Test fun whatCameBackGivesItsWordsBackToo() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        computer.book[room.idOf(1)] = Kept.Back(Kept.Why.LATE)
        room.look()
        assertTrue(room.handsOver { it == TEXT })
        assertTrue("another can take its place", room.begins(1))
    }

    /** An earlier call can still be on its way, so the computer is asked for each before the words get a new id. */
    @Test fun beforeTheWordsAreChangedEachIsAskedFor() = runBlocking {
        val room = room()
        room.begins(4)
        computer.says[1] = SayResult.NotReady(Refusal.Why.WORKING) to false
        computer.says[2] = SayResult.NoAnswer to false
        computer.onCall = { if (it == 2) room.leave() }
        room.go()
        assertEquals("the first and those that were not called", 3, room.left)
        assertFalse("somebody can still get them", room.handsOver { true })
        assertTrue(room.takeBack(all = true))
        assertEquals((1..4).map { room.idOf(it) }.toSet(), computer.dropped.toSet())
        assertEquals(List(4) { End.TakenBack }, room.ends())
        assertEquals(0 to null, room.left to room.stopped)
        assertTrue(room.handsOver { true })
    }

    /** The computer lets go of it and does not know whether she has read it. That is an answer, and it frees nothing. */
    @Test fun whoeverMayHaveReadItIsNotTakenBack() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        computer.unsure += room.idOf(1)
        assertTrue(room.takeBack())
        assertEquals(listOf(End.Back(Kept.Why.UNCERTAIN), End.TakenBack), room.ends())
        assertTrue(room.message!!.ones[0].isInDoubt)
        assertFalse(room.message!!.ones[0].isFree)
    }

    @Test fun withoutAnAnswerTheWordsStayHere() = runBlocking {
        val room = room()
        room.begins(3)
        computer.onCall = { room.leave() }
        room.go()
        computer.isGone = true
        assertFalse(room.takeBack(all = true))
        assertEquals(SeveralRoom.Back.NOT_ALL, room.back)
        assertFalse(room.handsOver { true })
        assertEquals(TEXT, SeveralMemory(notes).load()!!.text)
    }

    /** The list is asked every five seconds. A press meanwhile did nothing, and said nothing. */
    @Test fun aPressWaitsForALookThatIsOnItsWay() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(2)
        room.go()
        val hold = CompletableDeferred<Unit>()
        computer.onList = { hold.await() }
        val look = launch { room.look() }
        while (computer.lists == 0) yield()
        val press = launch { room.takeBack() }
        yield()
        assertTrue(room.isTakingBack)
        computer.onList = {}
        hold.complete(Unit)
        look.join()
        press.join()
        assertEquals(List(2) { End.TakenBack }, room.ends())
        assertNull("whoever of the two has asked, they came back", room.back)
    }

    /** The person takes it back and goes to another computer at once, while the list of a look is still on its way. */
    @Test fun theWishDoesNotWaitForALookThatIsOnItsWay() = runBlocking {
        computer.works += listOf(1, 2)
        val room = room()
        room.begins(3)
        room.go()
        computer.onList = { awaitCancellation() }
        val lists = computer.lists
        val look = launch { room.look() }
        while (computer.lists == lists) yield()
        val press = launch { room.takeBack() }
        while (!room.isTakingBack) yield()
        press.cancelAndJoin()
        look.cancelAndJoin()
        computer.onList = {}
        assertEquals("nobody was asked yet", emptyList<UUID>(), computer.dropped)
        val next = room()
        next.look()
        assertEquals("the wish stood on the disk at the press", listOf<End?>(End.TakenBack, End.TakenBack, End.Has), next.ends())
    }

    @Test fun oneAtATime() = runBlocking {
        computer.works += 1
        val room = room()
        room.begins(1)
        room.go()
        assertFalse("one still waits", room.begins(2))
        assertTrue(room.putAway())
        assertTrue(room.begins(2))
        room.go()
        computer.types(1, room.idOf(1))
        room.look()
        assertTrue("all is over", room.begins(3))
    }

    @Test fun whatIsNotAllowedNeverBegins() {
        val room = room()
        assertFalse(room.begin("/clear and then go on", LINE, listOf(person(1))))
        assertFalse(room.begin("yes, do it", LINE, listOf(person(1))))
        assertFalse(room.begin(TEXT, LINE, (1..21).map(::person)))
        assertFalse(room.begin(TEXT, LINE, emptyList()))
        assertFalse(room.begin(TEXT, "", listOf(person(1))))
        assertFalse(file.exists())
    }

    @Test fun noNameOnTheDiskAndNoWordsLongerThanNeeded() = runBlocking {
        val room = room()
        room.begins(2)
        assertTrue(TEXT in file.readText())
        assertFalse("zoe" in file.readText() || "garden" in file.readText())
        computer.says[2] = SayResult.NotReady(Refusal.Why.WORKING) to false
        room.go()
        assertNotNull("she can still get it", SeveralMemory(notes).load()!!.text)
        room.go()
        assertNull(SeveralMemory(notes).load()!!.text)
        atMs += 25 * 3_600_000L
        assertNull(room().message)
        assertFalse("after a day nothing is left", file.exists())
    }

    @Test fun unpairTakesItAndAnOpenPageDoesNotBringItBack() = runBlocking {
        val room = room()
        room.begins(3)
        computer.onCall = { if (it == 1) TalkMemory(folder).clear() }
        room.go()
        assertFalse(folder.exists())
        assertEquals("behind it nobody is called", listOf(1), computer.calls.map { it.first })
    }

    @Test fun everyEndSurvivesANewStart() {
        val ends = buildList<End?> {
            Kept.Why.entries.forEach { add(End.Back(it)) }
            Why.entries.forEach { add(End.Not(it)) }
            addAll(listOf(null, End.Has, End.TakenBack, End.Waits(Refusal.Why.QUESTION, 9)))
        }
        val message = ToSeveral(TEXT, LINE, 5, ends.mapIndexed { i, end -> ToSeveral.One(her(i), tried = i % 2 == 0, end = end, talk = talkOf(i).takeIf { i % 3 == 0 }) }, owed = listOf(UUID.randomUUID(), UUID.randomUUID()))
        assertTrue(SeveralMemory(notes).save(message))
        assertEquals(message, SeveralMemory(TalkMemory(folder)).load())
        notes.prune(nowMs = atMs * 2)
        assertEquals("it is no note of an agent", message, SeveralMemory(notes).load())
    }

    /** It may name one that somebody has. */
    @Test fun aFileThatCannotBeReadLetsNoOtherBegin() {
        file.mkdirs()
        val room = room()
        assertTrue(room.isUnreadable)
        assertFalse(room.begins(1))
    }

    private companion object {
        const val TEXT = "Commit what you have now, please."
        const val LINE = "[Written at 14:38 to several agents at once]"
        const val LATER = "[Written at 17:40 to several agents at once]"
    }
}
