package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which question is a new one, reading by reading. */
@RunWith(RobolectricTestRunner::class)
class QuestionsAreSaidTest {
    private val known = KnownQuestions()
    private fun asks(hash: String?, process: String = "1.1", id: String = "%1") = Pane(id, "bee$id", "claude", State.BLOCKED, null, false,
        Reach(AgentId("1.2.3", process), true, null, true, hash?.let { Question(it, "Run this command?", null, "ls", false, false, true, emptyList()) }, emptyList()))
    private fun rests(state: State = State.WORKING, detail: String? = null) = asks(null).copy(state = state, detail = detail)
    private fun reads(vararg panes: Pane, isUnavailable: Boolean = false) = known.read(listOf(Session("$1", "main", panes.toList(), isUnavailable))).map { it.place.second to it.hash }

    @Test fun whatStandsThereAtTheFirstReadingIsNoNews() {
        assertEquals(emptyList<Any>(), reads(asks("a")))
        assertEquals(emptyList<Any>(), reads(asks("a")))
        assertEquals(listOf("%1" to "b"), reads(asks("b")))
        assertEquals(emptyList<Any>(), reads(asks("b")))
    }

    @Test fun eachOneIsNewOnce() {
        reads(rests())
        assertEquals(listOf("%1" to "a"), reads(asks("a")))
        assertEquals("the others stay known", listOf("%2" to "c"), reads(asks("a"), asks("c", id = "%2")))
        assertEquals(emptyList<Any>(), reads(rests(), asks("c", id = "%2")))
        assertEquals("she has gone on, and asks again", listOf("%1" to "b"), reads(asks("b"), asks("c", id = "%2")))
        assertEquals("another one in her place", listOf("%1" to "b"), reads(asks("b", process = "2.2"), asks("c", id = "%2")))
    }

    /** The computer sees first that she asks, and reads a moment later what. */
    @Test fun aQuestionThatIsReadLaterIsTheSame() {
        reads(rests())
        assertEquals(listOf("%1" to null), reads(asks(null)))
        assertEquals(emptyList<Any>(), reads(asks("a")))
        assertEquals(emptyList<Any>(), reads(asks(null)))
        assertEquals(emptyList<Any>(), reads(asks("a")))
        assertEquals(listOf("%1" to "b"), reads(asks("b")))
    }

    @Test fun whatCouldNotBeReadForAMomentIsNotNewBehindIt() {
        reads(rests())
        reads(asks("a"))
        assertEquals(emptyList<Any>(), reads(rests(State.UNKNOWN)))
        assertEquals(emptyList<Any>(), reads(asks("a")))
        assertEquals(emptyList<Any>(), reads(isUnavailable = true))
        assertEquals(emptyList<Any>(), reads(asks("a")))
    }

    @Test fun aTurnThatHasFailedAsksNothing() {
        reads(rests())
        assertEquals(emptyList<Any>(), reads(rests(State.UNKNOWN, "last_turn_failed")))
        assertEquals("and a question behind it is one", listOf("%1" to "a"), reads(asks("a")))
    }
}
