package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is heard when. The speaker here writes down what it is told; whether a phone sounds is seen on a phone alone. */
class SoundsTest {
    private val read = mutableSetOf<String>()
    private val told = mutableListOf<String>()
    private val waits = mutableListOf<() -> Unit>()
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private var isSlow = false
    private var now = 10_000L
    private var phone = Surroundings(isInFront = true, isRingerOn = true)
    private var choice = SoundChoice()

    private val speaker = object : Speaker {
        override fun load(files: Collection<String>, then: () -> Unit) {
            val act = { read += files; then() }
            if (isSlow && !read.containsAll(files)) waits += act else act()
        }
        override fun start(file: String, atMs: Long) = (file in read).also { if (it) told += if (atMs == 0L) file else "$file from $atMs" }
        override fun fade(file: String, overMs: Long) { told += "$file out in $overMs" }
        override fun lengthMs(file: String) = 11_636L
    }
    private val sounds = Sounds(speaker, { phone }, { choice }, { "tr" }, { now }, { wait, act -> timers += wait to act })

    /** The files are read at last. */
    private fun arrives() { while (waits.isNotEmpty()) waits.removeAt(0)() }
    private fun heard() = told.toList().also { told.clear() }

    @Test fun theSongBeginsWithTheSceneAndIsHeardOnce() {
        sounds.open(now) { true }
        assertEquals(listOf("song-evening-tr"), heard())
        sounds.open(now) { true }
        assertEquals("the phone was turned", emptyList<String>(), heard())
    }

    /** The iPhone's was silent for a day: it asked once whether the app was in front, before it was. */
    @Test fun theSongIsHeardAlsoWhenTheAppIsNotYetInFrontAndTheFileComesLate() {
        phone = phone.copy(isInFront = false)
        isSlow = true
        val begin = now
        repeat(2) { sounds.open(begin) { true } }
        assertEquals(emptyList<String>(), heard())
        now += 700
        arrives()
        assertEquals("where the scene is, and once", listOf("song-evening-tr from 700"), heard())
    }

    @Test fun aSceneThatIsOverIsNotPlayedBehindItAndMayBeAskedAgain() {
        sounds.open(now) { false }
        assertEquals(emptyList<String>(), heard())
        phone = phone.copy(hasOtherMusic = true)
        sounds.open(now) { true }
        assertEquals("the person's own music comes first", emptyList<String>(), heard())
        phone = phone.copy(hasOtherMusic = false)
        choice = SoundChoice(SoundSwitches(song = false))
        sounds.open(now) { true }
        assertEquals("without the song the scene has its own", listOf("opening"), heard())
    }

    @Test fun afterTheOpeningEveryTouchIsReady() {
        sounds.open(now) { true }
        heard()
        isSlow = true
        sounds.touch()
        sounds.buzz("%3", State.BLOCKED)
        sounds.play(Tone.Common.DANCE)
        assertEquals(listOf("wings-tap", BeeVoice.name(State.BLOCKED, "%3"), "song-evening-tr out in 800", "dance"), heard())
        assertTrue(waits.isEmpty())
    }

    @Test fun aLateClickIsWorseThanNone() {
        isSlow = true
        sounds.touch(Tone.InSet.KEY)
        arrives()
        assertEquals(emptyList<String>(), heard())
        sounds.touch(Tone.InSet.KEY)
        assertEquals("ready for the next one", listOf("wings-key"), heard())
    }

    @Test fun aCallEndsTheSongAndHoneyDoesNot() {
        sounds.open(now) { true }
        heard()
        sounds.play(Tone.InSet.HONEY)
        assertEquals(listOf("wings-honey"), heard())
        sounds.play(Tone.InSet.CALLS)
        sounds.play(Tone.InSet.CALLS)
        assertEquals("the song goes once", listOf("song-evening-tr out in 800", "wings-calls", "wings-calls"), heard())
    }

    @Test fun whoLeftWhileTheFileWasReadHearsNothing() {
        isSlow = true
        sounds.play(Tone.InSet.CALLS)
        phone = phone.copy(isInFront = false)
        arrives()
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun nothingTalksOverAnAnswerThatIsReadAloud() {
        sounds.open(now) { true }
        sounds.isReading = true
        assertEquals(listOf("song-evening-tr", "song-evening-tr out in 800"), heard())
        sounds.play(Tone.InSet.CALLS)
        sounds.touch()
        sounds.demonstrate(Tone.InSet.HONEY)
        assertEquals(emptyList<String>(), heard())
        sounds.isReading = false
        sounds.touch()
        assertEquals(listOf("wings-tap"), heard())
    }

    /** Android plays on behind another app when nobody stops it. */
    @Test fun whoLeavesTheAppTakesNoMusicAlong() {
        sounds.open(now) { true }
        heard()
        sounds.leaveApp()
        assertEquals(listOf("song-evening-tr out in 0", "opening out in 0", "dance out in 0"), heard())
    }

    @Test fun aTapGoesIntoTheHiveAndTheSoundLeavesWithTheScene() {
        sounds.open(now) { true }
        heard()
        sounds.leaveOpening()
        assertEquals(listOf("opening out in 450", "song-evening-tr out in 450"), heard())
    }

    @Test fun onlyTheLastPieceUnderTheFingerIsHeard() {
        isSlow = true
        val lengths = mutableListOf<Long>()
        sounds.hear(Song.HONEY) { lengths += it }
        sounds.hear(Song.FEAST) { lengths += it }
        arrives()
        assertEquals(listOf("song-feast-tr from 1550"), heard())
        assertEquals(listOf(11_636L - 1_550), lengths)
        sounds.hear(Song.WALK) { lengths += it }
        arrives()
        assertEquals("one music at a time", listOf("song-feast-tr out in 800", "song-walk-tr from 1550"), heard())
        phone = phone.copy(isRingerOn = false)
        sounds.hear(Song.COMB) { lengths += it }
        arrives()
        assertEquals("silence says so", 0L, lengths.last())
    }

    @Test fun aTasteOfASetIsThreeSoundsAndEndsWithTheNextOne() {
        sounds.hear(SoundSet.BELL)
        val first = timers.toList()
        first[0].second()
        sounds.hear(SoundSet.FELT)
        first.drop(1).forEach { it.second() }
        timers.drop(3).forEach { it.second() }
        assertEquals(listOf(0L, 160L, 420L), first.map { it.first })
        assertEquals(listOf("bell-tap", "felt-tap", "felt-key", "felt-honey"), heard())
    }

    @Test fun theSetThatWasChosenIsTheOneThatIsHeard() {
        choice = SoundChoice(set = SoundSet.WOOD)
        for (tone in Tone.InSet.entries) sounds.demonstrate(tone)
        assertEquals(Tone.InSet.entries.map { "wood-${it.key}" }, heard())
    }

    @Test fun whoSwitchedTheSoundsOffStillHearsWhatTheyAskFor() {
        choice = SoundChoice(SoundSwitches(sounds = false, song = false, touches = false))
        sounds.open(now) { true }
        sounds.play(Tone.InSet.CALLS)
        sounds.touch()
        assertEquals(emptyList<String>(), heard())
        sounds.demonstrate(Tone.Voice(State.DONE, "%1"))
        assertEquals(1, heard().size)
    }

    @Test fun everyVoiceIsReadBeforeSheIsTouched() = assertEquals(22, BeeVoice.all.size)
}
