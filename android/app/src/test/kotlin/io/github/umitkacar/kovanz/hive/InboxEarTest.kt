package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.hive.InboxEar.One
import org.junit.Assert.assertEquals
import org.junit.Test

/** The order in which places are tried when one has gone from under the frame. */
class InboxEarTest {
    private fun page(vararg heads: Pair<String, List<String>>) = listOf(One("inbox", "inbox")) + heads.flatMap { (head, rows) -> listOf(One(head, head)) + rows.map { One(it, head) } }
    private fun from(left: String, was: List<One>, now: List<One>) = InboxEar.goesOn(InboxEar.Way(was.first { it.key == left }, was), now)

    @Test fun theNextRowThenTheHeadThenTheNextHead() {
        val was = page("waits" to listOf("a", "b", "c"), "news" to listOf("d"))
        assertEquals(listOf("c", "waits", "a", "news", "inbox"), from("b", was, page("waits" to listOf("a", "c"), "news" to listOf("d"))))
        assertEquals("the last one", listOf("waits", "b", "a", "news", "inbox"), from("c", was, page("waits" to listOf("a", "b"), "news" to listOf("d"))))
        assertEquals("the head went with it", listOf("news", "inbox"), from("b", was, page("news" to listOf("d"))))
        assertEquals("the last head", listOf("c", "b", "a", "waits", "inbox"), from("d", was, page("waits" to listOf("a", "b", "c"))))
        assertEquals("a head that has just come", listOf("nobody", "news", "inbox"), from("b", was, page("nobody" to emptyList(), "news" to listOf("d"))))
        assertEquals("nothing is left", listOf("inbox"), from("b", was, page()))
    }

    /** It is another row there: the reader stays at the place, and does not go with her. */
    @Test fun whoGoesToAnotherHeadTakesNobodyAlong() =
        assertEquals("b", from("a", page("waits" to listOf("a", "b"), "news" to emptyList()), page("waits" to listOf("b"), "news" to listOf("a of the news"))).first())
}
