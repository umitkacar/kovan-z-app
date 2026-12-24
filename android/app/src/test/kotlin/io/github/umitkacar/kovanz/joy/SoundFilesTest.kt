package io.github.umitkacar.kovanz.joy

import io.github.umitkacar.kovanz.contract.Pane.State
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Both apps play the same files. One that nobody plays or that is missing here is a difference between the two phones. */
class SoundFilesTest {
    private val iPhone = File(System.getProperty("kovanz.sounds")!!).listFiles()!!.filter { it.extension == "m4a" }
    private val own = File(System.getProperty("kovanz.main")!!, "assets").listFiles()!!.filter { it.extension == "flac" }

    /** Android does not promise to play Apple's lossless format: the phone would be silent and say nothing about it. */
    @Test fun noSoundComesInAFormatThatAPhoneMayNotPlay() {
        val lossless = iPhone.filter { "alac" in it.readText(Charsets.ISO_8859_1) }.map { it.nameWithoutExtension }
        assertEquals(lossless.toSortedSet(), own.map { it.nameWithoutExtension }.toSortedSet())
        assertEquals(43, lossless.size)
        for (file in iPhone.filter { it.nameWithoutExtension !in lossless }) assertTrue(file.name, "mp4a" in file.readText(Charsets.ISO_8859_1))
        for (file in own) assertEquals(file.name, "fLaC", file.readText(Charsets.ISO_8859_1).take(4))
    }

    @Test fun everyFileOfTheIPhoneIsPlayedAndNoOtherIsNamed() {
        val there = iPhone.map { it.nameWithoutExtension }.toSortedSet()
        val agents = (0 until 5).map { "%$it" }
        val named = Song.entries.flatMap { listOf(it.file("tr"), it.file("en")) } +
            SoundSet.entries.flatMap { set -> Tone.InSet.entries.map { it.file(set) } } +
            Tone.Common.entries.map { it.file(SoundSet.WINGS) } +
            State.entries.flatMap { state -> agents.map { Tone.Voice(state, it).file(SoundSet.WINGS) } }
        assertEquals(there, named.toSortedSet())
        assertEquals(78, there.size)
    }

    @Test fun aChoiceThatIsNotKnownIsTheFirstOne() {
        assertEquals(Song.EVENING, Song.of(null))
        assertEquals(Song.EVENING, Song.of("a song of tomorrow"))
        assertEquals(SoundSet.WINGS, SoundSet.of("organ"))
        for (song in Song.entries) assertEquals(song, Song.of(song.key))
        for (set in SoundSet.entries) assertEquals(set, SoundSet.of(set.key))
    }

    @Test fun aThirdLanguageHearsTheEnglishBees() = assertEquals("song-walk-en", Song.WALK.file("de"))
}
