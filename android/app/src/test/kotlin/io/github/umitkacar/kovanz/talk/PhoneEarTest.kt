package io.github.umitkacar.kovanz.talk

import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionSupport
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

/** Which recogniser is asked, and that no other one is ever made. What a real phone hears no test shows. */
@RunWith(RobolectricTestRunner::class)
class PhoneEarTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val ear = PhoneEar(app)
    private val answers = mutableListOf<Hearing>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun made(): ShadowSpeechRecognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    private fun asks(language: String, support: RecognitionSupport): Hearing {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        answers.clear()
        ear.asks(language) { answers += it }
        idle()
        made().triggerSupportResult(support)
        idle()
        assertTrue("the one that was only asked is gone", made().isDestroyed)
        assertNull("nothing is loaded", made().latestModelDownloadIntent)
        return answers.single()
    }

    /** Only what is on the phone now counts: neither what could be loaded nor what is heard through the network. */
    @Test fun onlyAnInstalledLanguageIsOne() {
        assertEquals(Hearing.YES, asks("tr-TR", RecognitionSupport.Builder().addInstalledOnDeviceLanguage("tr-TR").build()))
        assertEquals("English is English", Hearing.YES, asks("en-US", RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-GB").build()))
        assertEquals(Hearing.NO_LANGUAGE, asks("tr-TR", RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US")
            .addSupportedOnDeviceLanguage("tr-TR").addPendingOnDeviceLanguage("tr-TR").addOnlineLanguage("tr-TR").build()))
    }

    /** It listens in the tag that is on the phone: "en-GB" is there, and "en-US" would have to be loaded. */
    @Test fun itListensInTheTagThatIsInstalled() {
        fun listensIn(vararg installed: String): String? {
            assertEquals(Hearing.YES, asks("en-US", RecognitionSupport.Builder().apply { installed.forEach(::addInstalledOnDeviceLanguage) }.build()))
            assertTrue(ear.listen("en-US") {})
            idle()
            return made().lastRecognizerIntent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)
        }
        assertEquals("en-GB", listensIn("tr-TR", "en-GB"))
        assertEquals("the person's own one first", "en-US", listensIn("en-GB", "en-US"))
    }

    @Test fun aServiceThatNeverAnswersIsClosed() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        ear.asks("en-US") { answers += it }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PhoneEar.UNANSWERED_MS - 100))
        assertEquals(emptyList<Hearing>(), answers)
        assertFalse(made().isDestroyed)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertEquals(listOf(Hearing.CANNOT_SAY), answers)
        assertTrue(made().isDestroyed)
    }

    /** An error is no word about the language: the service may not know the question, or refuse it. */
    @Test fun anErrorIsNoWordAboutTheLanguage() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        for (error in listOf(SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)) {
            answers.clear()
            ear.asks("en-US") { answers += it }
            idle()
            made().triggerSupportError(error)
            idle()
            assertEquals("$error", listOf(Hearing.CANNOT_SAY), answers)
            assertTrue("$error", made().isDestroyed)
        }
    }

    /** The four answers with the ear of the phone itself, and the microphone counted: a recogniser listens in the first case alone. */
    @Test fun onlyAnInstalledLanguageOpensTheMicrophone() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        fun opens(answer: ((ShadowSpeechRecognizer) -> Unit)?): Boolean {
            val talk = TalkEar(PhoneEar(app), CoroutineScope(Dispatchers.Unconfined), {})
            talk.start({ "" }, "en-US", { true }) {}
            idle()
            val asked = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            assertNull("a question opens nothing", made().lastRecognizerIntent)
            if (answer != null) answer(made()) else shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PhoneEar.UNANSWERED_MS + 100))
            idle()
            val opened = ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== asked && made().lastRecognizerIntent != null
            assertEquals(if (opened) TalkEar.Phase.LISTENING else TalkEar.Phase.OFF, talk.phase)
            talk.stop()
            return opened
        }
        assertEquals(listOf(true, false, false, false), listOf(
            opens { it.triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build()) },
            opens { it.triggerSupportResult(RecognitionSupport.Builder().addSupportedOnDeviceLanguage("en-US").build()) },
            opens { it.triggerSupportError(SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) },
            opens(null),
        ))
    }

    @Test fun aPhoneWithoutOneIsNotAskedFurther() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        ear.asks("en-US") { answers += it }
        assertEquals(listOf(Hearing.NO_LANGUAGE), answers)
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun beforeAndroid13NobodyListens() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        ear.asks("en-US") { answers += it }
        assertEquals(listOf(Hearing.TOO_OLD), answers)
        assertFalse(ear.listen("en-US") {})
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    /** Android's own word about the recogniser that it made, read where it keeps it. */
    private fun isOnDevice(made: SpeechRecognizer): Boolean {
        fun field(of: Any, isIt: (java.lang.reflect.Field) -> Boolean) = of.javaClass.declaredFields.firstOrNull(isIt)?.let { it.isAccessible = true; it.get(of) }
        val inner = field(made) { SpeechRecognizer::class.java.isAssignableFrom(it.type) } ?: made
        return field(inner) { it.name == "mOnDevice" } as Boolean
    }

    /** The source is read below. This one looks at what is made while it runs, for the question and for the listening. */
    @Test fun whatIsAskedAndWhatListensIsTheOneOnTheDevice() {
        assertFalse("the ordinary one is told apart", isOnDevice(SpeechRecognizer.createSpeechRecognizer(app)))
        assertEquals(Hearing.YES, asks("tr-TR", RecognitionSupport.Builder().addInstalledOnDeviceLanguage("tr-TR").build()))
        assertTrue("asked", isOnDevice(ShadowSpeechRecognizer.getLatestSpeechRecognizer()!!))
        assertTrue(ear.listen("tr-TR") {})
        idle()
        assertTrue("listens", isOnDevice(ShadowSpeechRecognizer.getLatestSpeechRecognizer()!!))
    }

    @Test fun theWordsComeAndTheMicrophoneCloses() {
        val told = mutableListOf<Heard>()
        assertTrue(ear.listen("tr-TR") { told += it })
        idle()
        val recognizer = made()
        val asked = recognizer.lastRecognizerIntent
        assertEquals("tr-TR", asked.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        fun words(text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        recognizer.triggerOnPartialResults(words("günaydın"))
        recognizer.triggerOnResults(words("Günaydın"))
        idle()
        assertEquals(listOf(Heard.Words("günaydın", false), Heard.Words("Günaydın", true), Heard.End()), told)
        ear.close()
        idle()
        assertTrue(recognizer.isDestroyed)
    }

    /**
     * There is one place in the app that makes a recogniser, and it makes the one that Android calls on-device. The ordinary one, the
     * page of another app that listens, and the wish to stay offline are not there: each of them may send the sound away.
     */
    @Test fun noOtherRecognizerIsEverMade() {
        val sources = File(System.getProperty("kovanz.main")!!).resolve("kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources were read", sources.size > 50)
        // Without the comments: they may name what is not done.
        val codes = sources.associate { it.name to it.readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("(?m)//.*$"), "") }
        fun naming(word: String) = codes.filterValues { word in it }.keys
        assertEquals(setOf("PhoneEar.kt"), naming("android.speech.Recogni") + naming("android.speech.SpeechRecognizer") + naming("createOnDeviceSpeechRecognizer"))
        for (never in listOf("createSpeechRecognizer", "PREFER_OFFLINE", "triggerModelDownload", "android.speech.*", "MediaRecorder", "AudioRecord", "ACTION_WEB_SEARCH", "ACTION_VOICE_SEARCH")) assertEquals(never, emptySet<String>(), naming(never))
        // The word for listening goes to the recogniser of the phone alone, never to a page of another app.
        assertEquals(setOf("PhoneEar.kt"), naming("ACTION_RECOGNIZE_SPEECH"))
        assertFalse("startActivity" in codes.getValue("PhoneEar.kt"))
    }
}
