package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.talk.SpokenText.Language.ENGLISH
import io.github.umitkacar.kovanz.talk.SpokenText.Language.TURKISH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Who reads and when she is silent. The mouth here writes down what it is told; how it sounds is heard on a phone alone. */
@RunWith(RobolectricTestRunner::class)
class TalkVoiceTest {
    private val told = mutableListOf<String>()
    private val quiet = mutableListOf<Boolean>()
    private var all = listOf(SpeechVoice("tr", "tr", false, true, 300), SpeechVoice("en", "en", false, true, 300))
    private var isSlow = false
    private var isRefused = false
    private val wakes = mutableListOf<() -> Unit>()
    private val ends = mutableListOf<() -> Unit>()
    private val mouth = object : Mouth {
        override fun voices(told: (List<SpeechVoice>) -> Unit) { if (isSlow) wakes += { told(all) } else told(all) }
        override fun say(pieces: List<String>, voice: SpeechVoice, ended: () -> Unit): Boolean { if (isRefused) return false; told += "${voice.name}: ${pieces.joinToString(" / ")}"; ends += ended; return true }
        override fun beSilent() { told += "silent" }
        override fun close() { told += "closed" }
    }
    private val voice = TalkVoice(mouth, { _, it -> if (it == TURKISH) "Kod ekranda." else "The code is on the screen." }, { quiet += it })

    @Test fun anAnswerIsReadInItsOwnLanguageAndTheHiveIsQuiet() {
        voice.press("1", "Hazır, şimdi bak:\n```\nx\n```", ENGLISH)
        assertEquals("1", voice.reading)
        assertEquals(listOf("tr: Hazır, şimdi bak: / Kod ekranda."), told)
        assertEquals(listOf(true), quiet)
        ends.last()()
        assertNull(voice.reading)
        assertEquals(listOf(true, false), quiet)
    }

    @Test fun theSameButtonStopsIt() {
        voice.press("1", "The tests are done.", ENGLISH)
        voice.press("1", "The tests are done.", ENGLISH)
        assertNull(voice.reading)
        assertEquals("silent", told.last())
        assertEquals(listOf(true, false), quiet)
    }

    /** The end of the first one must not take the mark from the second. */
    @Test fun anOlderReadingThatEndsChangesNothing() {
        voice.press("1", "The first one.", ENGLISH)
        voice.press("2", "The second one.", ENGLISH)
        ends.first()()
        assertEquals("2", voice.reading)
        assertEquals(true, quiet.last())
    }

    /** The speech app needs a moment to wake. Whoever has gone meanwhile must not be read out into the room. */
    @Test fun whoLeavesBeforeItBeginsHearsNothing() {
        isSlow = true
        voice.press("1", "The tests are done.", ENGLISH)
        assertEquals("the button shows it at once", "1", voice.reading)
        voice.stop()
        wakes.forEach { it() }
        assertEquals(listOf("silent"), told)
        assertNull(voice.reading)
    }

    @Test fun withoutAVoiceOfThePhoneNothingIsHandedOver() {
        all = listOf(SpeechVoice("tr-net", "tr", true, true, 500))
        voice.press("1", "Hazır, şimdi bak.", TURKISH)
        assertEquals("1", voice.isWithoutVoice)
        assertNull(voice.reading)
        assertEquals(emptyList<String>(), told)
        assertEquals(emptyList<Boolean>(), quiet)
        voice.stop()
        assertNull("the sentence goes with the page", voice.isWithoutVoice)
    }

    /** During a call the phone gives nobody the sound. The button must not only jump back. */
    @Test fun aPhoneThatRefusesIsNamed() {
        isRefused = true
        voice.press("1", "The tests are done.", ENGLISH)
        assertEquals("1", voice.isRefused)
        assertNull(voice.reading)
        assertEquals("the hive may sing again", false, quiet.last())
        isRefused = false
        voice.press("1", "The tests are done.", ENGLISH)
        assertNull(voice.isRefused)
        assertEquals("1", voice.reading)
    }

    @Test fun nobodyReadsWhileAQuestionWaitsOrWhatHasNoWords() {
        voice.press("1", "The tests are done.", ENGLISH, mayRead = false)
        voice.press("2", "…", ENGLISH)
        assertNull(voice.reading)
        assertEquals(emptyList<String>(), told)
    }

    @Test fun thePageThatGoesLetsTheSpeechAppGo() {
        voice.press("1", "The tests are done.", ENGLISH)
        voice.close()
        assertEquals(listOf("silent", "closed"), told.takeLast(2))
        assertEquals(false, quiet.last())
    }
}
