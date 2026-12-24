package io.github.umitkacar.kovanz.outside

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What may be said outside the app, and how old it is. */
class OutsideTest {
    private val minute = 60_000L
    private val read = Moment(1_000_000_000_000, 500_000, 7)
    private fun Moment.later(ms: Long) = copy(wallMs = wallMs + ms, ticksMs = ticksMs + ms)
    private fun said(now: Moment, vararg words: Pair<String, Word?>) = Outside.of(words.map { it.first }, words.mapNotNull { (key, word) -> word?.let { key to it } }.toMap(), now)

    @Test fun aNumberIsAsOldAsItsReading() {
        val word = Word.read(2, 5, read)
        assertEquals(Outside.Known(2, 5, 0, false, 0), said(read, "a" to word))
        assertEquals(Outside.Known(2, 5, 4 * minute, false, 0), said(read.later(4 * minute), "a" to word))
    }

    @Test fun whoTurnsTheClockMakesNothingYounger() {
        val now = read.later(40 * minute)
        assertEquals(40 * minute, read.ageMs(now.copy(wallMs = read.wallMs)))
        assertEquals(40 * minute, read.ageMs(now.copy(wallMs = read.wallMs - 600 * minute)))
        val started = Moment(read.wallMs + 20 * minute, 90_000, 8)
        assertEquals("after a start only the wall can say it", 20 * minute, read.ageMs(started))
        assertNull(read.ageMs(started.copy(wallMs = read.wallMs - 1)))
        assertEquals(Outside.LongAgo(null), said(started.copy(wallMs = read.wallMs - 1), "a" to Word.read(2, 5, read)))
    }

    @Test fun aPhoneThatDoesNotCountItsStartsIsAskedForTheWall() {
        val unknown = read.copy(start = -1)
        assertEquals(20 * minute, unknown.ageMs(Moment(read.wallMs + 20 * minute, read.ticksMs + 1, -1)))
    }

    @Test fun afterAnHourNoNumberIsLeft() {
        val word = Word.read(2, 5, read)
        assertEquals(Outside.Known(2, 5, Outside.COUNTS_MS - 1, false, 0), said(read.later(Outside.COUNTS_MS - 1), "a" to word))
        assertEquals(Outside.LongAgo(read.wallMs), said(read.later(Outside.COUNTS_MS), "a" to word))
        assertEquals("never read", Outside.LongAgo(null), said(read, "a" to null))
    }

    @Test fun whoOnlyListensNamesNoNumber() {
        assertEquals(Outside.Known(null, null, minute, false, 0), said(read.later(minute), "a" to Word.heard(true, read)))
        assertEquals(Outside.Known(0, null, minute, false, 0), said(read.later(minute), "a" to Word.heard(false, read)))
    }

    @Test fun aSilentComputerSaysWhatWasBefore() =
        assertEquals(Outside.Known(2, 5, minute, true, 0, isWhole = false), said(read.later(minute), "a" to Word.read(2, 5, read).copy(state = Word.State.SILENT)))

    @Test fun severalComputersAreOneSumAsOldAsItsOldestPart() {
        val now = read.later(10 * minute)
        val first = Word.read(2, 5, read)
        val second = Word.read(1, 3, read.later(9 * minute))
        assertEquals(Outside.Known(3, 8, 10 * minute, false, 0), said(now, "a" to first, "b" to second))
        assertEquals("the silent one is not in it", Outside.Known(1, 3, minute, false, 1, isWhole = false), said(now, "a" to first.copy(state = Word.State.SILENT), "b" to second))
        assertEquals("nor the one that was never read", Outside.Known(1, 3, minute, false, 1, isWhole = false), said(now, "a" to null, "b" to second))
        assertEquals("nor one of long ago", Outside.Known(1, 3, minute, false, 1, isWhole = false), said(now, "a" to Word.read(2, 5, read.later(-Outside.COUNTS_MS)), "b" to second))
        assertEquals("one that nobody counted leaves no sum", Outside.Known(null, null, 10 * minute, false, 0), said(now, "a" to first, "b" to Word.heard(true, now)))
        assertEquals("all are silent", Outside.Known(3, 8, 10 * minute, true, 0, isWhole = false), said(now, "a" to first.copy(state = Word.State.SILENT), "b" to second.copy(state = Word.State.SILENT)))
    }

    @Test fun aComputerThatDoesNotKnowEverybodyIsCountedAndNotWhole() {
        val partly = Word.read(0, 5, read, isWhole = false)
        assertEquals(Outside.Known(0, 5, 0, false, 0, isWhole = false), said(read, "a" to partly))
        assertEquals(Outside.Known(2, 8, 0, false, 0, isWhole = false), said(read, "a" to partly, "b" to Word.read(2, 3, read)))
    }

    @Test fun behindADoorNoNumberIsSaid() {
        fun closed(vararg words: Pair<String, Word>) = Outside.of(listOf("a", "b"), words.toMap(), read.later(minute), isClosed = true)
        assertEquals("numbers that should not be there", Outside.Closed(null), closed("a" to Word.read(2, 5, read), "b" to Word.read(1, 3, read)))
        assertEquals(Outside.Closed(minute), closed("a" to Word.heard(true, read), "b" to Word.heard(false, read)))
        assertEquals("the rest was not read, and she waits all the same", Outside.Closed(minute), closed("a" to Word.heard(true, read).copy(state = Word.State.PARTLY)))
        assertEquals(Outside.Closed(null), closed("a" to Word.heard(false, read)))
        assertEquals("nobody knows whether she still waits", Outside.Closed(null), closed("a" to Word.heard(true, read).copy(state = Word.State.SILENT)))
        assertEquals("long ago", Outside.Closed(null), closed("a" to Word.heard(true, read.later(-Outside.COUNTS_MS))))
        assertEquals("nothing to guard", Outside.Unpaired, Outside.of(emptyList(), emptyMap(), read, isClosed = true))
    }

    @Test fun withoutAComputerNothingIsSaid() {
        assertEquals(Outside.Unpaired, said(read))
        val off = Word(null, null, read, Word.State.OFF)
        assertEquals(Outside.Unpaired, said(read, "a" to off))
        assertEquals(Outside.Known(1, 3, 0, false, 1), said(read, "a" to off, "b" to Word.read(1, 3, read)))
        assertEquals("numbers of a pairing that is gone", Outside.Unpaired, Outside.of(emptyList(), mapOf("a" to Word.read(2, 5, read)), read))
    }
}
