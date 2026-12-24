package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The page about the sounds: a touch chooses, is kept and is heard. */
class SoundChoosingTest {
    private val told = mutableListOf<String>()
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val waits = mutableListOf<() -> Unit>()
    private var isSlow = false
    private var kept = SoundChoice()
    private val speaker = object : Speaker {
        override fun load(files: Collection<String>, then: () -> Unit) { if (isSlow) waits += then else then() }
        override fun start(file: String, atMs: Long) = true.also { told += file }
        override fun fade(file: String, overMs: Long) { told += "$file out" }
        override fun lengthMs(file: String) = 11_550L
    }
    private val later: (Long, () -> Unit) -> Unit = { wait, act -> timers += wait to act }
    private val sounds = Sounds(speaker, { Surroundings(isInFront = true, isRingerOn = true) }, { kept }, { "tr" }, { 0 }, later)
    private val page = SoundChoosing(sounds, kept, { kept = it }, later)
    private fun heard() = told.toList().also { told.clear() }

    @Test fun aPieceIsChosenKeptAndHeardToItsEnd() {
        page.piece(Song.HONEY)
        assertEquals(Song.HONEY, kept.song)
        assertEquals(Song.HONEY, page.heard)
        assertEquals(listOf("song-honey-tr"), heard())
        assertEquals("without the beginning before the motif", 10_000L, timers.single().first)
        timers.single().second()
        assertNull(page.heard)
    }

    @Test fun aSecondTouchIsSilentAndTheChoiceStays() {
        page.piece(Song.HONEY)
        page.piece(Song.HONEY)
        assertEquals(listOf("song-honey-tr", "song-honey-tr out"), heard())
        assertNull(page.heard)
        assertEquals(Song.HONEY, kept.song)
    }

    /** The end of the first piece must not take the mark from the second one. */
    @Test fun anOlderPieceThatEndsChangesNothing() {
        page.piece(Song.HONEY)
        page.piece(Song.FEAST)
        timers.first().second()
        assertEquals(Song.FEAST, page.heard)
    }

    @Test fun whoLeavesWhileAPieceIsReadHearsNothing() {
        isSlow = true
        page.piece(Song.WALK)
        page.stop()
        waits.forEach { it() }
        assertEquals(emptyList<String>(), heard())
        assertNull(page.heard)
    }

    @Test fun theSwitchesAreKeptAndHeard() {
        page.music(false)
        assertFalse(kept.switches.song)
        assertEquals(emptyList<String>(), heard())
        page.music(true)
        assertEquals(listOf("song-evening-tr"), heard())
        page.calls(false)
        assertEquals("silence for silence", emptyList<String>(), heard())
        page.calls(true)
        assertEquals(listOf("wings-calls"), heard().filterNot { it.endsWith("out") })
        page.touches(false)
        assertEquals(emptyList<String>(), heard())
        page.touches(true)
        assertEquals(listOf("wings-tap"), heard())
    }

    @Test fun aSetIsKeptBeforeItIsHeard() {
        page.set(SoundSet.BELL)
        assertEquals(SoundSet.BELL, kept.set)
        timers.forEach { it.second() }
        assertEquals(listOf("bell-tap", "bell-key", "bell-honey"), heard())
    }

    @Test fun eachTouchOnAVoiceTakesTheNextPitch() {
        repeat(5) { page.voice(State.WORKING) }
        assertEquals((1..5).map { "working$it" }.toSet(), heard().toSet())
        page.voice(State.DOWN)
        assertEquals(listOf("down"), heard())
    }
}
