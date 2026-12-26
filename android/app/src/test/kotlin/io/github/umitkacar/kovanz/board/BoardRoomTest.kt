package io.github.umitkacar.kovanz.board

import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.board.BoardRoom.Phase
import io.github.umitkacar.kovanz.contract.Board
import io.github.umitkacar.kovanz.contract.Feed
import io.github.umitkacar.kovanz.contract.LookAlikes
import io.github.umitkacar.kovanz.link.Notice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The two lists of the owner: what comes, what stays, and what goes. Case by case as BoardTests of the iPhone app. */
@RunWith(RobolectricTestRunner::class)
class BoardRoomTest {
    /** A computer with messages 1, 2, 3 ... A place is the file and how many stand before it. */
    private class Lists : BoardWay {
        var file = "a"
        var last = 0
        var page = 3
        var left = 0
        val asked = mutableListOf<String>()
        var boardTrouble: ListRead<Nothing>? = null
        var feedTrouble: ListRead<Nothing>? = null
        var holdBoard: CompletableDeferred<Unit>? = null
        var holdFeed: CompletableDeferred<Unit>? = null
        var title = "one"

        override suspend fun board(): ListRead<Board> {
            asked += "board"
            val read = boardTrouble ?: ListRead.Page(Board("Garden", listOf(Board.Row("1", title, false, "ada", null, Board.State.WORKING, 1, LookAlikes.NONE)), false, 0, 1))
            holdBoard?.await()
            return read
        }
        override suspend fun feed(after: String?, before: String?): ListRead<Feed> {
            asked += "after $after before $before"
            val read = feedTrouble ?: pageOf(after, before)
            holdFeed?.await()
            return read
        }
        private fun pageOf(after: String?, before: String?): ListRead<Feed> {
            if (before != null) {
                val end = before.toInt() - 1
                return ListRead.Page(answer(maxOf(0, end - page) until end, true, end - page > 0))
            }
            val place = after?.takeIf { it.substringBefore('-') == file }?.substringAfter('-')?.toInt()
            if (place != null) return ListRead.Page(answer(place until minOf(last, place + BoardRoom.AT_ONCE), true, place > 0))
            return ListRead.Page(answer(maxOf(0, last - page) until last, after == null, last > page))
        }
        private fun answer(at: IntRange, isComplete: Boolean, hasEarlier: Boolean) = Feed("Garden", at.map { message("${it + 1}") }, "$file-${at.last + 1}", isComplete, hasEarlier, left)
        fun message(id: String, answers: String? = null) = Feed.Message(id, "ada", "ben", "text $id", false, 1, answers, true, true, LookAlikes.NONE)
    }

    private val lists = Lists()
    private var isInSight = true
    private val room = BoardRoom(lists) { isInSight }
    private val shown get() = room.messages.map { it.id.toInt() }

    @Test fun newOnesComeBehindAndNoneTwice() = runBlocking {
        lists.last = 4
        room.refresh()
        assertEquals(Phase.LIVE to Phase.LIVE, room.boardPhase to room.feedPhase)
        assertEquals("the newest page", listOf(2, 3, 4), shown)
        assertTrue(room.hasEarlier)
        lists.last = 6
        room.refresh()
        room.refresh()
        assertEquals(listOf(2, 3, 4, 5, 6), shown)
        assertFalse(room.hasGap)
        assertEquals("only what is new is asked for", listOf("after null before null", "after a-4 before null", "after a-6 before null"), lists.asked.filter { it != "board" })
    }

    @Test fun afterALongWhileAllOfThemCome() = runBlocking {
        lists.last = 3
        room.refresh()
        lists.last = 503
        room.refresh()
        assertEquals((1..503).toList(), shown)
        assertEquals("one answer holds 200", 4, lists.asked.count { it != "board" })
    }

    /** The list has no end, the memory has. The oldest go, and they can be fetched again. */
    @Test fun neverMoreThanAThousand() = runBlocking {
        lists.last = 3
        room.refresh()
        assertFalse(room.hasEarlier)
        repeat(6) { lists.last += 180; room.refresh() }
        assertEquals((84..1083).toList(), shown)
        assertTrue(room.hasEarlier)
        room.readEarlier()
        assertEquals((81..1083).toList(), shown)
        room.refresh()
        assertEquals("nothing new came, so nobody takes them away under the finger", (81..1083).toList(), shown)
    }

    @Test fun theEarlierPages() = runBlocking {
        lists.last = 8
        room.refresh()
        room.readEarlier()
        assertEquals(listOf(3, 4, 5, 6, 7, 8), shown)
        assertTrue(room.hasEarlier)
        room.readEarlier()
        assertEquals((1..8).toList(), shown)
        assertFalse(room.hasEarlier)
        val before = lists.asked.size
        room.readEarlier()
        assertEquals("there is nothing before the first one", before, lists.asked.size)
    }

    @Test fun beforeAPlaceThatIsGoneNothingStands() = runBlocking {
        lists.last = 8
        room.refresh()
        lists.feedTrouble = ListRead.No.NO_PLACE
        room.readEarlier()
        assertFalse(room.hasEarlier)
        assertEquals("the reading itself is good", Phase.LIVE to listOf(6, 7, 8), room.feedPhase to shown)
    }

    /** A press while a reading is on its way is not lost, and the two do not mix. */
    @Test fun aPressWaitsForTheReading() = runBlocking {
        lists.last = 8
        room.refresh()
        val hold = CompletableDeferred<Unit>().also { lists.holdFeed = it }
        val one = launch { room.refresh() }
        yield(); yield()
        val other = launch { room.readEarlier() }
        yield()
        lists.holdFeed = null
        hold.complete(Unit)
        one.join(); other.join()
        assertEquals((3..8).toList(), shown)
    }

    @Test fun aListThatWasBegunAnew() = runBlocking {
        lists.last = 8
        room.refresh()
        lists.file = "b"
        lists.last = 2
        room.refresh()
        assertEquals(listOf(1, 2), shown)
        assertTrue("something may be missing", room.hasGap)
        lists.last = 3
        room.refresh()
        assertEquals(listOf(1, 2, 3), shown)
        assertTrue("it is still so", room.hasGap)
    }

    @Test fun whatWasLeftOutIsCounted() = runBlocking {
        lists.last = 8
        lists.left = 2
        room.refresh()
        assertEquals(2, room.leftOut)
        lists.last = 9
        room.refresh()
        assertEquals(4, room.leftOut)
        room.readEarlier()
        assertEquals(6, room.leftOut)
        lists.file = "b"
        room.refresh()
        assertEquals("another list", 2, room.leftOut)
        lists.last = 0
        lists.file = "c"
        room.refresh()
        assertEquals("nothing but what was left out", 2 to 0, room.leftOut to shown.size)
        lists.feedTrouble = ListRead.No.NONE
        room.refresh()
        assertEquals(0, room.leftOut)
    }

    /** The oldest ones go when there are too many, and what was counted with them is not between those that are shown. */
    @Test fun whatWasLeftOutGoesWithTheOldest() = runBlocking {
        lists.last = 3
        lists.left = 5
        room.refresh()
        lists.left = 0
        lists.last = 503
        room.refresh()
        lists.last = 603
        lists.left = 2
        room.refresh()
        assertEquals(7, room.leftOut)
        lists.last = 1_003
        lists.left = 0
        room.refresh()
        assertEquals("the first three have gone", BoardRoom.MOST to 4, shown.size to shown.first())
        assertEquals(2, room.leftOut)
        room.readEarlier()
        assertEquals("nothing goes for what was just fetched", 1_003 to 2, shown.size to room.leftOut)
    }

    @Test fun whatStaysAndWhatGoes() = runBlocking {
        lists.last = 2
        room.refresh()
        for ((no, phase) in listOf(ListRead.No.BUSY to Phase.LIVE, ListRead.Lost() to Phase.OLD)) {
            lists.boardTrouble = no
            lists.feedTrouble = no
            room.refresh()
            assertEquals("$no", listOf(phase, phase, 1, 2), listOf(room.boardPhase, room.feedPhase, room.board!!.rows.size, shown.size))
        }
        for ((no, phase) in listOf(ListRead.No.UNREADABLE to Phase.UNREADABLE, ListRead.No.NONE to Phase.NONE)) {
            lists.boardTrouble = null
            lists.feedTrouble = null
            room.refresh()
            assertEquals(listOf(1, 2), shown)
            lists.boardTrouble = no
            lists.feedTrouble = no
            room.refresh()
            assertEquals("$no", phase to phase, room.boardPhase to room.feedPhase)
            assertNull("$no", room.board)
            assertEquals("$no", emptyList<Int>(), shown)
        }
        lists.boardTrouble = ListRead.Lost()
        lists.feedTrouble = ListRead.Lost()
        room.refresh()
        assertEquals("no answer does not bring back what is not for this phone", Phase.NONE to Phase.NONE, room.boardPhase to room.feedPhase)
    }

    /** Each list has its own trouble, and while nobody looks nothing changes. */
    @Test fun whatCameInThePlaceOfAListIsKeptBesideIt() = runBlocking {
        lists.last = 2
        val (busy, odd) = listOf(Notice(R.string.computer_is_busy), Notice(R.string.unexpected_reply, "x"))
        assertEquals(null to null, room.boardReadAtMs to room.feedReadAtMs)
        room.refresh()
        val read = room.boardReadAtMs to room.feedReadAtMs
        assertTrue("$read", read.first != null && read.second != null)
        lists.boardTrouble = ListRead.Unasked
        lists.feedTrouble = ListRead.Unasked
        room.refresh()
        assertEquals("the phone is locked", Phase.LIVE to Phase.LIVE, room.boardPhase to room.feedPhase)
        lists.boardTrouble = ListRead.Lost(busy)
        lists.feedTrouble = ListRead.Lost(odd)
        room.refresh()
        assertEquals(listOf(Phase.OLD, Phase.OLD, busy, odd), listOf(room.boardPhase, room.feedPhase, room.boardFault, room.feedFault))
        assertEquals("the time is that of what is shown", read, room.boardReadAtMs to room.feedReadAtMs)
        lists.feedTrouble = ListRead.Lost()
        room.refresh()
        assertEquals("now nobody answers", busy to null, room.boardFault to room.feedFault)
        lists.boardTrouble = null
        lists.feedTrouble = null
        room.refresh()
        assertEquals(Phase.LIVE to Phase.LIVE, room.boardPhase to room.feedPhase)
        lists.boardTrouble = ListRead.No.UNREADABLE
        lists.feedTrouble = ListRead.No.UNREADABLE
        room.refresh()
        assertEquals("nothing is shown, so nothing was read", null to null, room.boardReadAtMs to room.feedReadAtMs)
    }

    /** The way to the page stands there only when the computer has said that there is a list. */
    @Test fun thereIsAPageOnlyWhenTheComputerSaysSo() = runBlocking {
        assertFalse("nobody has asked", room.isThere)
        for ((board, feed) in listOf(ListRead.Lost() to ListRead.Lost(), ListRead.Lost() to ListRead.No.NONE, ListRead.No.NONE to ListRead.Lost(), ListRead.No.BUSY to ListRead.No.NONE, ListRead.No.NONE to ListRead.No.NONE)) {
            lists.boardTrouble = board
            lists.feedTrouble = feed
            room.refresh()
            assertFalse("$board, $feed", room.isThere)
        }
        lists.feedTrouble = ListRead.No.UNREADABLE
        room.refresh()
        assertTrue("one of the two is enough, also when it cannot be read", room.isThere)
        lists.feedTrouble = ListRead.Lost()
        room.refresh()
        assertTrue("silence takes nothing back", room.isThere)
        lists.feedTrouble = ListRead.No.BUSY
        room.refresh()
        assertTrue("nor does a list that is being written", room.isThere)
        lists.feedTrouble = ListRead.No.NONE
        room.refresh()
        assertFalse(room.isThere)
        lists.boardTrouble = null
        room.refresh()
        assertTrue(room.isThere)
        lists.boardTrouble = ListRead.No.BUSY
        room.refresh()
        assertTrue("the board neither", room.isThere)
    }

    /** One line that broke, or the door that was closed at that moment, would hide the page for as long as the Inbox stands open. */
    @Test fun itIsAskedAgainUntilBothHaveSpoken() = runBlocking {
        lists.boardTrouble = ListRead.No.NONE
        lists.feedTrouble = ListRead.Lost()
        isInSight = false
        val seeking = launch { room.seek(everyMs = 1) }
        delay(50)
        assertEquals("behind the closed door", emptyList<String>(), lists.asked)
        isInSight = true
        withTimeout(10_000) { while (lists.asked.size < 6) yield() }
        assertTrue("one says no and one is silent", seeking.isActive && !room.isThere)
        lists.feedTrouble = ListRead.No.BUSY
        val before = lists.asked.size
        withTimeout(10_000) { while (lists.asked.size < before + 4) yield() }
        assertTrue("it is being written", seeking.isActive)
        lists.feedTrouble = null
        withTimeout(10_000) { seeking.join() }
        assertTrue(room.isThere)
        lists.feedTrouble = ListRead.No.NONE
        val after = lists.asked.size
        withTimeout(10_000) { room.seek(everyMs = 1) }
        assertEquals("a no is an answer, and one time is enough", after + 2, lists.asked.size)
    }

    @Test fun anOlderReadingOfTheBoardNeverReplacesANewerOne() = runBlocking {
        val hold = CompletableDeferred<Unit>().also { lists.holdBoard = it }
        val old = launch { room.refresh() }
        yield(); yield()
        lists.holdBoard = null
        lists.title = "two"
        room.refresh()
        hold.complete(Unit)
        old.join()
        assertEquals("two", room.board!!.rows.single().title)
    }

    @Test fun behindAClosedDoorNothingIsAsked() = runBlocking {
        lists.last = 8
        isInSight = false
        room.refresh()
        assertEquals(emptyList<String>(), lists.asked)
        isInSight = true
        room.refresh()
        val before = lists.asked.size
        isInSight = false
        room.readEarlier()
        assertEquals(before, lists.asked.size)
    }

    @Test fun whatIsAnsweredIsNamedOnlyWhenItIsShown() = runBlocking {
        lists.last = 4
        room.refresh()
        assertEquals("text 2", room.answered(lists.message("9", answers = "2"))?.text)
        assertNull("it stands further back", room.answered(lists.message("9", answers = "1")))
        assertNull(room.answered(lists.message("9")))
    }
}
