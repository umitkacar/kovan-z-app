package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Work
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkReadingTest {
    private fun item(id: String, who: TalkItem.Who = TalkItem.Who.AGENT) = TalkItem(id, 0, who, id, isCut = false, work = null, said = null)
    private fun page(vararg ids: String, source: String = "s-1", hasMore: Boolean = false, doing: Work? = null) =
        TalkPage(source, "c-" + ids.lastOrNull(), ids.map { item(it, if (it.startsWith("me")) TalkItem.Who.ME else TalkItem.Who.AGENT) }, hasMore, doing)
    private val TalkReading.ids get() = items.map { it.id }
    private val work = Work(read = 0, edited = 0, ran = 1, other = 0, failed = 0, steps = emptyList())
    private val open = TalkReading().latest(page("a", "b", hasMore = true), 10)

    @Test fun pagesOfOneTalkJoinWithoutDoubles() {
        val more = open.newer(page("b", "c"), 20)!!
        assertEquals(listOf("a", "b", "c"), more.ids)
        assertEquals("c-c" to 20L, more.cursor to more.readAtMs)
        assertEquals("an older page is still to be had", true, more.hasMore)
        assertEquals(listOf("x", "a", "b", "c"), more.older(page("x", "a")).ids)
        assertEquals(listOf("a"), TalkReading().latest(page("a", "a"), 1).ids)
    }

    @Test fun twoTalksAreNeverJoined() {
        assertNull(open.newer(page("c", source = "s-2"), 20))
        assertEquals(open, open.older(page("x", source = "s-2")))
        val other = open.seen("b").latest(page("c", source = "s-2"), 20)
        assertEquals(listOf("c"), other.ids)
        assertEquals("the place in the old talk says nothing here", null to null, other.lastRead to other.firstUnread)
    }

    @Test fun theOldestPageEndsTheWayBack() {
        assertTrue(open.older(page("x", hasMore = true)).hasMore)
        assertEquals(false, open.older(page("x")).hasMore)
        assertEquals("an empty page would be asked for again and again", false, open.older(page(hasMore = true)).hasMore)
    }

    @Test fun theFirstUnreadIsHersAndStays() {
        val kept = TalkReading(source = "s-1", lastRead = "b")
        val back = kept.latest(page("a", "b", "me1", "c", "d"), 1)
        assertEquals("c", back.firstUnread)
        assertEquals("c", back.seen("d").newer(page("e"), 2)!!.firstUnread)
        assertNull("nothing came since", kept.latest(page("a", "b"), 1).firstUnread)
        assertNull("only I have written", kept.latest(page("b", "me1"), 1).firstUnread)
        assertEquals("the place is older than the page", "x", kept.latest(page("x", "y"), 1).firstUnread)
        assertNull("a talk opened for the first time", open.firstUnread)
    }

    @Test fun thePlaceNeverGoesBack() {
        val seen = open.seen("b")
        assertEquals("b", seen.lastRead)
        assertEquals("b", seen.seen("a").lastRead)
        assertEquals("b", seen.seen("unknown").lastRead)
        assertEquals("and it goes on", "b", open.seen("a").seen("b").lastRead)
    }

    @Test fun aLostLineKeepsWhatWasReadAndMovesNothing() {
        val busy = open.newer(page("c", doing = work), 20)!!
        val lost = busy.lost()
        assertEquals(busy.ids to 20L, lost.ids to lost.readAtMs)
        assertEquals(TalkReading.Activity.Doing(work), busy.activity(isWorking = true, asks = false))
        assertNull("an old reading", lost.activity(isWorking = true, asks = false))
        assertNull("she stands still", busy.activity(isWorking = true, asks = true))
        assertNull("she has ended her work", busy.activity(isWorking = false, asks = false))
        assertEquals(TalkReading.Activity.Thinking, open.activity(isWorking = true, asks = false))
        assertEquals(TalkReading.Phase.READY, lost.newer(page("d"), 30)!!.phase)
    }
}
