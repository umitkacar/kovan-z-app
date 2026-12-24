package io.github.umitkacar.kovanz.happened

import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.happened.HappenedRoom.Phase
import io.github.umitkacar.kovanz.happened.HappenedRoom.Span
import io.github.umitkacar.kovanz.link.Notice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "What happened": the mark is the phone's, and it moves only when the person has seen the page. Case by case as HappenedRoomTests of the iPhone app. */
@RunWith(RobolectricTestRunner::class)
class HappenedRoomTest {
    /** A computer with a book of places 0, 1, 2 ... One row stands behind each. */
    private class Book : HappenedWay {
        var id = "a"
        var last = 0
        var begun = 0L
        var now = 200_000_000L
        val asked = mutableListOf<String?>()
        var trouble: HappenedRead? = null
        var hold: CompletableDeferred<Unit>? = null
        fun write(count: Int = 1) { last += count; now += 100_000 }
        fun beginAnew() { id = "b"; last = 1; begun = now; now += 100_000 }

        override suspend fun happened(after: String?): HappenedRead {
            asked += after
            val read = trouble ?: page(after)
            hold?.await()
            return read
        }
        private fun page(after: String?): HappenedRead {
            val knows = after?.substringBefore('-') == id
            val place = if (knows) after!!.substringAfter('-').toInt() else 0
            val rows = (place until last).reversed().map { Happened.Row("bee ${it + 1}", AgentId("p$it", "7.1"), 1, now, 0, null, null, null) }
            return HappenedRead.Page(Happened(rows, "$id-$last", if (knows) now - 150_000 else maxOf(begun, now - 86_400_000), after == null || knows, false, now))
        }
    }

    private val book = Book()
    private var mark: SeenMark? = null
    private var isInSight = true
    private fun room() = HappenedRoom(book, mark, { mark = it }) { isInSight }
    private val HappenedRoom.names get() = told?.rows?.map { it.name }

    @Test fun theFirstLookIsTheLastDayAndTheNextOneBeginsBehindIt() = runBlocking {
        book.write(2)
        val first = room()
        assertEquals(Phase.STARTING to null, first.phase to first.span)
        first.refresh()
        assertEquals(Phase.LIVE to Span.LastDay, first.phase to first.span)
        assertEquals(listOf("bee 2", "bee 1"), first.names)
        val looked = first.told!!.atMs
        first.hasBeenSeen()
        book.write()
        val second = room()
        second.refresh()
        assertEquals(listOf("bee 3"), second.names)
        assertEquals("the time of the look, by the computer's clock", Span.SinceLook(looked), second.span)
    }

    @Test fun nothingGoesAwayWhileThePageStandsThere() = runBlocking {
        val room = room()
        book.write()
        room.refresh()
        room.hasBeenSeen() // the app goes to the background and comes back, or her page lies over this one
        book.write()
        room.refresh()
        assertEquals(listOf("bee 2", "bee 1"), room.names)
        assertEquals("one visit asks from one place", listOf<String?>(null, null), book.asked)
    }

    @Test fun aPageThatNobodyLeftMovesNothing() = runBlocking {
        book.write()
        room().refresh()
        val next = room()
        next.refresh()
        assertEquals("a reading is not a look", listOf("bee 1"), next.names)
        assertNull(mark)
    }

    @Test fun withoutAReadingThereIsNothingToHaveSeen() = runBlocking {
        book.write()
        room().run { refresh(); hasBeenSeen() }
        val kept = mark
        book.write()
        book.trouble = HappenedRead.Lost()
        val blind = room()
        blind.refresh()
        assertEquals(Phase.OLD, blind.phase)
        blind.hasBeenSeen()
        assertEquals(kept, mark)
        book.trouble = null
        val next = room()
        next.refresh()
        assertEquals(listOf("bee 2"), next.names)
    }

    @Test fun aBookBegunAnewIsNotCalledSinceTheLook() = runBlocking {
        book.write(3)
        room().run { refresh(); hasBeenSeen() }
        book.now += 50_000
        val begun = book.now
        book.beginAnew()
        val next = room()
        next.refresh()
        assertEquals(false, next.told!!.isComplete)
        assertEquals("it tells only from its own beginning", Span.From(begun), next.span)
        book.now += 200_000_000
        next.refresh()
        assertEquals(Span.LastDay, next.span)
    }

    @Test fun anOldComputerAndOneThatIsGone() = runBlocking {
        val room = room()
        book.write()
        room.refresh()
        book.trouble = HappenedRead.Lost()
        room.refresh()
        assertEquals(Phase.OLD, room.phase)
        assertEquals("the last reading stays", listOf("bee 1"), room.names)
        assertEquals("nobody has answered", null, room.fault)
        val read = room.readAtMs
        assertTrue("it has the time at which it was read", read != null)
        val busy = Notice(R.string.server_error, "503: busy")
        book.trouble = HappenedRead.Lost(busy)
        room.refresh()
        assertEquals(listOf(Phase.OLD, busy, read), listOf(room.phase, room.fault, room.readAtMs))
        book.trouble = HappenedRead.Unasked
        room.refresh()
        assertEquals("nobody looks, so nothing changes", listOf(Phase.OLD, busy, read), listOf(room.phase, room.fault, room.readAtMs))
        book.trouble = HappenedRead.OldHost
        room.refresh()
        assertEquals(Phase.OLD_HOST to null, room.phase to room.told)
        book.trouble = HappenedRead.Lost()
        room.refresh()
        assertEquals("it does not tell it, whether it answers now or not", Phase.OLD_HOST, room.phase)
        room.hasBeenSeen()
        assertNull(mark)
    }

    @Test fun anAnswerThatComesLateTakesNothingBack() = runBlocking {
        val room = room()
        book.write()
        val hold = CompletableDeferred<Unit>()
        book.hold = hold
        val slow = launch { room.refresh() }
        while (book.asked.isEmpty()) yield()
        book.hold = null
        book.write()
        room.refresh()
        hold.complete(Unit) // the first question is answered after the second one
        slow.join()
        assertEquals(listOf("bee 2", "bee 1"), room.names)
    }

    @Test fun behindTheClosedDoorNothingIsReadAndNothingIsSeen() = runBlocking {
        val room = room()
        book.write()
        room.refresh()
        isInSight = false
        book.write()
        room.refresh()
        assertEquals("nobody reads behind the door", listOf("bee 1") to 1, room.names to book.asked.size)
        room.hasBeenSeen()
        assertNull(mark)
        isInSight = true
        room.refresh()
        room.hasBeenSeen()
        assertEquals(listOf("bee 2", "bee 1") to "a-2", room.names to mark?.cursor)
    }

    @Test fun aMarkIsKeptInOneLine() {
        val mark = SeenMark("5b0c9e2f7a1d4c38-1f4", 1797801049282)
        assertEquals(mark, SeenMark.read(mark.written))
        for (odd in listOf("", " ", "7", "7 ", "x a-1", "a-1")) assertNull(odd, SeenMark.read(odd))
    }
}
