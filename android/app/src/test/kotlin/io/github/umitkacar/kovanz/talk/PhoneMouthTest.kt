package io.github.umitkacar.kovanz.talk

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

/** The mouth of the phone, up to the speech app. What is heard then no test shows. */
@RunWith(RobolectricTestRunner::class)
class PhoneMouthTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val quiet = mutableListOf<Boolean>()
    private val voice = TalkVoice(PhoneMouth(app), { _, _ -> "" }, { quiet += it })
    private val speech get() = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
    private val main = shadowOf(Looper.getMainLooper())
    private val gone = Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    private fun watching() = shadowOf(app).getReceiversForIntent(gone)

    @Before fun thePhoneHasAVoice() = ShadowTextToSpeech.addVoice(Voice("en-here", Locale.US, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet()))

    /** Up to the first word, and not to the last one. */
    private fun begins() {
        voice.press("1", "The tests are done.", SpokenText.Language.ENGLISH)
        if (quiet.isEmpty()) {
            speech.onInitListener.onInit(TextToSpeech.SUCCESS)
            repeat(200) { if (quiet.isEmpty()) main.runOneTask() }
        }
        assertEquals("1", voice.reading)
        assertEquals(true, quiet.last())
        assertFalse(speech.isStopped)
    }

    /** Whoever listened alone does not want the rest to be heard in the room. */
    @Test fun withoutTheHeadphonesNothingMoreIsSaid() {
        begins()
        watching().single().onReceive(app, gone)
        assertTrue(speech.isStopped)
        assertNull("the button reads again", voice.reading)
        assertEquals(listOf(true, false), quiet)
        assertEquals("nobody watches a phone that is silent", 0, watching().size)
        begins()
        assertEquals("through the phone, for the person has asked for it", 2, speech.spokenTextList.size)
    }

    /** A call, or another app that takes the sound. When it gives it back nobody expects the rest any more. */
    @Test fun whoTakesTheSoundEndsTheReading() {
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        for (taken in listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)) {
            quiet.clear()
            begins()
            val said = speech.spokenTextList.size
            val listens = audio.lastAudioFocusRequest!!.listener
            listens.onAudioFocusChange(taken)
            assertTrue("$taken", speech.isStopped)
            assertNull("$taken: the button reads again", voice.reading)
            assertEquals(listOf(true, false), quiet)
            assertEquals("nobody watches a phone that is silent", 0, watching().size)
            listens.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            assertNull("nothing begins again by itself", voice.reading)
            assertEquals(said, speech.spokenTextList.size)
        }
    }

    /** What Android says about a voice: one that sends the words away, and one that is only offered and not on the phone yet. */
    @Test fun anAnswerGoesOnlyToAVoiceThatIsOnThePhone() {
        ShadowTextToSpeech.addVoice(Voice("tr-net", Locale.forLanguageTag("tr-TR"), Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, true, emptySet()))
        ShadowTextToSpeech.addVoice(Voice("tr-offered", Locale.forLanguageTag("tr-TR"), Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, false, setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)))
        voice.press("1", "Testler geçti, şimdi hazır.", SpokenText.Language.TURKISH)
        speech.onInitListener.onInit(TextToSpeech.SUCCESS)
        main.idle()
        assertEquals("1", voice.isWithoutVoice)
        assertEquals("nothing is handed over", emptyList<String>(), speech.spokenTextList)
        ShadowTextToSpeech.addVoice(Voice("tr-here", Locale.forLanguageTag("tr-TR"), Voice.QUALITY_LOW, Voice.LATENCY_NORMAL, false, emptySet()))
        voice.press("1", "Testler geçti, şimdi hazır.", SpokenText.Language.TURKISH)
        assertNull(voice.isWithoutVoice)
        assertEquals("the worse one, for it is here", "tr-here", speech.currentVoice.name)
        assertEquals(1, speech.spokenTextList.size)
    }

    @Test fun itWatchesOnlyWhileItSpeaks() {
        assertEquals(0, watching().size)
        begins()
        assertEquals(1, watching().size)
        main.idle()
        assertNull("it has said all", voice.reading)
        assertEquals(0, watching().size)
        begins()
        voice.stop()
        assertEquals(0, watching().size)
        voice.close()
    }
}
