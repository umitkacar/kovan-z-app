package io.github.umitkacar.kovanz.search

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.search.SearchRoom.Phase
import io.github.umitkacar.kovanz.search.SearchRoom.Side
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import java.io.File
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The page of the search without its drawing. On the iPhone this part lives in the page and has no test of its own. */
@RunWith(RobolectricTestRunner::class)
class SearchRoomTest {
    private class Computer(count: Int) : TalkWay {
        var record = "r"
        val items = List(count) { TalkItem("i$it", 0, if (it % 2 == 0) TalkItem.Who.ME else TalkItem.Who.AGENT, "word $it", false, null, null) }
        var asked = 0
        var trouble: TalkRead? = null
        /** Holds the pages before the last one. */
        var hold: CompletableDeferred<Unit>? = null
        var repeats = false
        var laterRecord: String? = null
        private fun page(some: List<TalkItem>, more: Boolean) = TalkRead.Page(TalkPage(record, "c", some, more, null))
        override suspend fun latest(agent: AgentId): TalkRead { asked += 1; return trouble ?: page(items.takeLast(30), items.size > 30) }
        override suspend fun newer(agent: AgentId, cursor: String): TalkRead = TalkRead.Lost
        override suspend fun older(agent: AgentId, item: String): TalkRead {
            asked += 1
            if (repeats) { check(asked < 10) { "asked without end" }; return page(items.takeLast(30), true) }
            hold?.await()
            laterRecord?.let { record = it }
            val before = items.takeWhile { it.id != item }
            return trouble ?: page(before.takeLast(30), before.size > 30)
        }
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = SayResult.NoAnswer
    }

    private val there = LinesRead.There(Lines(listOf("$ make", "word of the terminal"), true, false, 0))
    private fun room(computer: Computer, side: Side = Side.TALK, vararg answers: LinesRead = arrayOf(there)): SearchRoom {
        val left = answers.toMutableList()
        return SearchRoom(AgentId("1.2.3", "70.99"), computer, { left.removeAt(0) }, { it.id }, side, EmptyCoroutineContext, pauseMs = 1)
    }

    @Test fun oneWordOnBothSides() = runBlocking {
        val room = room(Computer(75))
        room.type("word")
        room.readTalk()
        room.readTerminal()
        assertEquals("all pages of the talk", 75, room.count(Side.TALK))
        assertEquals(1, room.count(Side.TERMINAL))
        assertFalse(room.goesOn)
        room.type("word 7")
        room.search()
        assertEquals("7 and 70 to 74", 6, room.count(Side.TALK))
        assertEquals(0, room.count(Side.TERMINAL))
    }

    /** Another thread that begins its work only when the test says so. */
    private class Held : CoroutineDispatcher() {
        var isHolding = false
        val waiting = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { if (isHolding) waiting += block else block.run() }
    }

    /** They come faster than a search ends. The person would see places that do not hold what stands in the field. */
    @Test fun whatWasFoundForOlderLettersIsThrownAway() = runBlocking {
        val away = Held()
        val room = SearchRoom(AgentId("1.2.3", "70.99"), Computer(75), { there }, { it.id }, Side.TALK, away, pauseMs = 1)
        room.readTalk()
        assertEquals(0, room.count(Side.TALK))
        away.isHolding = true
        room.type("word 7")
        val first = launch { room.search() }
        while (away.waiting.isEmpty()) yield()
        room.type("word 60")
        away.isHolding = false
        away.waiting.removeFirst().run()
        first.join()
        assertEquals("nothing for the letters before", 0, room.count(Side.TALK))
        room.search()
        assertEquals(1, room.count(Side.TALK))
    }

    @Test fun whoReadsAlreadyKeepsHisPlaceWhenEarlierMessagesCome() = runBlocking {
        val computer = Computer(75).apply { hold = CompletableDeferred() }
        val room = room(computer)
        room.type("word 60")
        val reading = launch { room.readTalk() }
        while (computer.asked < 2) yield()
        assertTrue(room.goesOn)
        val place = room.places(Side.TALK).single()
        room.open(place)
        val line = room.lines(Side.TALK)!!.lines[place.found.single()]
        computer.hold!!.complete(Unit)
        reading.join()
        val now = room.opened!!
        assertTrue("many lines came before it", now.found.single() > place.found.single())
        assertEquals("word 60", line)
        assertEquals(line, room.lines(Side.TALK)!!.lines[now.found.single()])
        assertEquals(listOf(now), room.places(Side.TALK))
    }

    @Test fun anotherRecordOrABrokenLineEndsTheReadingBackAndKeepsWhatIsThere() = runBlocking {
        val other = Computer(75).apply { laterRecord = "another" }
        val one = room(other)
        one.readTalk()
        assertEquals("two talks are never joined", 30 * 3 - 1, one.lines(Side.TALK)!!.lines.size)
        assertTrue("a search has not seen all", one.lines(Side.TALK)!!.hasMore)
        val broken = Computer(75).apply { hold = CompletableDeferred() }
        val two = room(broken)
        val reading = launch { two.readTalk() }
        while (broken.asked < 2) yield()
        broken.trouble = TalkRead.Lost
        broken.hold!!.complete(Unit)
        reading.join()
        assertEquals(30 * 3 - 1, two.lines(Side.TALK)!!.lines.size)
        assertFalse(two.goesOn)
    }

    /** It says that there is more, and sends what is there already. */
    @Test fun aComputerThatSendsTheSamePageAgainIsNotAskedWithoutEnd() = runBlocking {
        val computer = Computer(75).apply { repeats = true }
        val room = room(computer)
        room.readTalk()
        assertEquals("the end of the talk, and one page before it", 2, computer.asked)
        assertFalse(room.goesOn)
        assertEquals(30 * 3 - 1, room.lines(Side.TALK)!!.lines.size)
        assertTrue("a search has not seen all", room.lines(Side.TALK)!!.hasMore)
    }

    @Test fun thereIsAnEndToTheReadingBack() = runBlocking {
        val computer = Computer(2_000)
        val room = room(computer)
        room.readTalk()
        assertTrue(computer.asked <= SearchRoom.MOST / 30 + 1)
        assertTrue(room.lines(Side.TALK)!!.hasMore)
    }

    @Test fun whatIsNotThereIsNamed() = runBlocking {
        val computer = Computer(0).apply { trouble = TalkRead.NoTalk }
        val room = room(computer, Side.TERMINAL, LinesRead.Ended)
        room.readTalk()
        room.readTerminal()
        assertEquals(Phase.None, room.talk)
        assertEquals(Phase.Ended, room.terminal)
        assertEquals("she stays on the side of the person", Side.TERMINAL, room.side)
        computer.trouble = TalkRead.Lost
        room.readTalk()
        assertEquals(Phase.Broken, room.talk)
        computer.trouble = TalkRead.Changed
        room.readTalk()
        assertEquals("another one stands there, and the computer has said so", Phase.None, room.talk)
    }

    @Test fun anOlderComputerHasOneSideAndABusyOneIsAskedAgain() = runBlocking {
        val old = room(Computer(3), Side.TERMINAL, LinesRead.None)
        old.readTerminal()
        assertFalse(old.hasTerminal)
        assertEquals(Side.TALK, old.side)
        val busy = room(Computer(3), Side.TERMINAL, LinesRead.Busy, LinesRead.Busy, there)
        busy.readTerminal()
        assertTrue(busy.terminal is Phase.There)
        val always = room(Computer(3), Side.TERMINAL, LinesRead.Busy, LinesRead.Busy, LinesRead.Busy)
        always.readTerminal()
        assertEquals(Phase.Broken, always.terminal)
    }

    @Test fun otherLettersAndAnotherSideCloseTheOpenedPlace() = runBlocking {
        val room = room(Computer(3))
        room.type("word")
        room.readTalk()
        room.open(room.places(Side.TALK).first())
        room.show(Side.TERMINAL)
        assertNull(room.opened)
        room.show(Side.TALK)
        room.open(room.places(Side.TALK).first())
        room.type("wor")
        assertNull(room.opened)
    }

    @Test fun everyAnswerHasItsMeaning() {
        fun result(name: String): LinesRead {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
            return LinesRead.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray()))
        }
        assertTrue(result("lines") is LinesRead.There)
        assertEquals(LinesRead.None, result("not-found"))
        assertEquals(LinesRead.Ended, result("agent-ended"))
        assertEquals(LinesRead.Ended, result("changed"))
        assertEquals(LinesRead.Busy, result("busy"))
        assertEquals(LinesRead.Lost, result("kovan-failed"))
    }
}
