package io.github.umitkacar.kovanz.talk

import android.app.Application
import android.media.AudioDeviceInfo
import android.media.AudioManager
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
import org.robolectric.shadows.AudioDeviceInfoBuilder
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
            assertTrue("no second one is made", ShadowSpeechRecognizer.getLatestSpeechRecognizer() === asked)
            val opened = made().lastRecognizerIntent != null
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

    /** Android gives every recogniser of an app the same service, and with the end of one it closes that under the others: they hear nothing. */
    @Test fun theOneThatAnsweredListensToo() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        ear.asks("en-US") { answers += it; assertTrue(ear.listen("en-US") {}) }
        idle()
        val asked = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        made().triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        idle()
        assertEquals(listOf(Hearing.YES), answers)
        assertTrue("a second one was made to listen", asked === ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertFalse("its service was closed under it", made().isDestroyed)
        assertEquals("en-US", made().lastRecognizerIntent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        ear.close()
        idle()
        assertTrue("the microphone stays open", made().isDestroyed)
    }

    /** Touched, let go and touched again before the phone has said anything: the end of a first recogniser would close the service of the second. */
    @Test fun twoQuickTouchesHaveOneRecognizer() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val talk = TalkEar(ear, CoroutineScope(Dispatchers.Unconfined), {})
        var field = ""
        fun touch() { talk.start({ field }, "en-US", { true }) { field = it }; idle() }
        touch()
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        talk.stop()
        idle()
        assertFalse("closed while the next one needs its service", made().isDestroyed)
        touch()
        assertTrue("a second one was made", first === ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        made().triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        idle()
        assertEquals(TalkEar.Phase.LISTENING, talk.phase)
        made().triggerOnPartialResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Good morning")) })
        idle()
        assertEquals("Good morning", field)
        talk.stop()
        idle()
        assertTrue("the microphone stays open", made().isDestroyed)
    }

    @Test fun anAnswerForWhoHasLetGoOpensNoMicrophone() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val talk = TalkEar(ear, CoroutineScope(Dispatchers.Unconfined), {})
        talk.start({ "" }, "en-US", { true }) {}
        idle()
        talk.stop()
        made().triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        idle()
        assertEquals(TalkEar.Phase.OFF, talk.phase)
        assertNull("it listens", made().lastRecognizerIntent)
        assertTrue("it is not closed", made().isDestroyed)
    }

    /** One page goes and another one comes within one piece of work. Android ends a recogniser only behind that, and the service with it. */
    @Test fun aNewOneIsMadeOnlyBehindTheEndOfTheOld() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val yes = RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build()
        ear.asks("en-US") { assertTrue(ear.listen("en-US") {}) }
        idle()
        made().triggerSupportResult(yes)
        idle()
        val old = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertFalse("it listens, or this shows nothing", made().isDestroyed)
        ear.close()
        PhoneEar(app).asks("en-US") { answers += it }
        assertTrue("a new one has reached for the service that is about to close", old === ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        idle()
        assertTrue("the old one is gone", shadowOf(old).isDestroyed)
        assertFalse("nobody was asked", old === ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        made().triggerSupportResult(yes)
        idle()
        assertEquals(listOf(Hearing.YES), answers)
    }

    /** Its late answer would end it, and the service under the question of the next page. */
    @Test fun aQuestionEndsWithItsPage() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        ear.asks("en-US") { answers += it }
        idle()
        val old = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        ear.leave()
        idle()
        assertTrue("its question stays open behind the page", shadowOf(old).isDestroyed)
        shadowOf(old).triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PhoneEar.UNANSWERED_MS + 100))
        assertEquals("nobody is there to be told", emptyList<Hearing>(), answers)
        // Gone before anybody was asked: nobody is.
        ear.asks("en-US") { answers += it }
        ear.leave()
        idle()
        assertTrue("one is made for a page that is gone", old === ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        // The same page may come back.
        ear.asks("en-US") { answers += it }
        idle()
        made().triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        idle()
        assertEquals(listOf(Hearing.YES), answers)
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

    /** Full stops and commas nobody says aloud: the recogniser is asked to set them. */
    @Test fun theWordsComeWithTheirStops() {
        assertTrue(ear.listen("en-US") {})
        idle()
        assertEquals(RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY, made().lastRecognizerIntent.getStringExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING))
    }

    private val audio = app.getSystemService(AudioManager::class.java)

    /** As long as somebody speaks, and not a moment longer. */
    @Test fun musicGetsQuieterMeanwhile() {
        assertEquals(Hearing.YES, asks("en-US", RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build()))
        assertNull("a question touches no sound", shadowOf(audio).lastAudioFocusRequest)
        assertTrue(ear.listen("en-US") {})
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, shadowOf(audio).lastAudioFocusRequest?.durationHint)
        assertNull(shadowOf(audio).lastAbandonedAudioFocusRequest)
        ear.close()
        assertEquals(shadowOf(audio).lastAudioFocusRequest!!.audioFocusRequest, shadowOf(audio).lastAbandonedAudioFocusRequest)
    }

    /** A person speaks one sentence. Then [happens], and what the page shows and what the field holds is told. */
    private fun speaks(happens: () -> Unit): Pair<TalkEar.Phase, String> {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        var field = ""
        val talk = TalkEar(PhoneEar(app), CoroutineScope(Dispatchers.Unconfined), {})
        talk.start({ field }, "en-US", { true }) { field = it }
        idle()
        made().triggerSupportResult(RecognitionSupport.Builder().addInstalledOnDeviceLanguage("en-US").build())
        idle()
        val listens = made()
        listens.triggerOnPartialResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Good morning")) })
        idle()
        assertEquals(TalkEar.Phase.LISTENING, talk.phase)
        happens()
        idle()
        val phase = talk.phase
        assertEquals("the microphone", phase == TalkEar.Phase.OFF, listens.isDestroyed)
        assertNull("nothing went wrong", talk.trouble)
        talk.stop()
        return phase to field
    }

    private fun goes(type: Int) {
        val device = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
        shadowOf(audio).addInputDevice(device, true)
        idle()
        shadowOf(audio).removeInputDevice(device, true)
    }

    /** Nobody should speak into a microphone that is not there any more. */
    @Test fun aHeadsetThatGoesClosesTheMicrophone() {
        for (headset in listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET))
            assertEquals("$headset", TalkEar.Phase.OFF to "Good morning", speaks { goes(headset) })
        assertEquals("it had no microphone", TalkEar.Phase.LISTENING to "Good morning", speaks { goes(AudioDeviceInfo.TYPE_WIRED_HEADPHONES) })
    }

    /** What is said to a caller goes into no field: neither when it rings, nor when the call was there before. */
    @Test fun aCallClosesTheMicrophone() {
        for (mode in listOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)) {
            // Over the net: the recogniser may have set that one itself, for a headset. Whoever takes such a call leaves the app.
            val phase = if (mode == AudioManager.MODE_IN_COMMUNICATION) TalkEar.Phase.LISTENING else TalkEar.Phase.OFF
            assertEquals("$mode", phase to "Good morning", speaks { audio.mode = mode })
            val before = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            assertFalse("$mode", ear.listen("en-US") {})
            assertEquals("$mode", before, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            audio.mode = AudioManager.MODE_NORMAL
        }
        assertTrue("afterwards it listens again", ear.listen("en-US") {})
    }

    /** Whoever was silent has made no mistake, and what a person can mend has a word of its own. */
    @Test fun eachErrorHasItsOwnEnd() {
        val named = mapOf(
            SpeechRecognizer.ERROR_NO_MATCH to null, SpeechRecognizer.ERROR_SPEECH_TIMEOUT to null,
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS to TalkEar.Trouble.NOT_ALLOWED, SpeechRecognizer.ERROR_AUDIO to TalkEar.Trouble.NO_SOUND,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED to TalkEar.Trouble.NO_LANGUAGE, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE to TalkEar.Trouble.NO_LANGUAGE,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY to TalkEar.Trouble.NOT_READY,
        )
        for ((error, trouble) in named) {
            val told = mutableListOf<Heard>()
            assertTrue(ear.listen("en-US") { told += it })
            idle()
            made().triggerOnError(error)
            idle()
            assertEquals("$error", listOf<Heard>(Heard.End(trouble)), told)
            ear.close()
        }
    }

    @Test fun whoHasStoppedIsToldNothingMore() {
        val told = mutableListOf<Heard>()
        assertTrue(ear.listen("en-US") { told += it })
        idle()
        ear.close()
        goes(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        audio.mode = AudioManager.MODE_IN_CALL
        idle()
        assertEquals(emptyList<Heard>(), told)
    }

    /**
     * There is one place in the app that makes a recogniser, and it makes the one that Android calls on-device. The ordinary one, the
     * page of another app that listens, and the wish to stay offline are not there: each of them may send the sound away.
     */
    @Test fun noOtherRecognizerIsEverMade() {
        val root = File(System.getProperty("kovanz.main")!!).resolve("kotlin/io/github/umitkacar/kovanz")
        val sources = root.walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources were read", sources.size > 50)
        // Without the comments: they may name what is not done. By their whole way: two files in two folders may have one name.
        val codes = sources.associate { it.relativeTo(root).invariantSeparatorsPath to it.readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("(?m)//.*$"), "") }
        assertEquals("each of them is looked at", sources.size, codes.size)
        fun naming(word: String) = codes.filterValues { word in it }.keys
        assertEquals(setOf("talk/PhoneEar.kt"), naming("android.speech.Recogni") + naming("android.speech.SpeechRecognizer") + naming("createOnDeviceSpeechRecognizer"))
        for (never in listOf("createSpeechRecognizer", "PREFER_OFFLINE", "triggerModelDownload", "android.speech.*", "MediaRecorder", "AudioRecord", "ACTION_WEB_SEARCH", "ACTION_VOICE_SEARCH")) assertEquals(never, emptySet<String>(), naming(never))
        // The word for listening goes to the recogniser of the phone alone, never to a page of another app.
        assertEquals(setOf("talk/PhoneEar.kt"), naming("ACTION_RECOGNIZE_SPEECH"))
        assertFalse("startActivity" in codes.getValue("talk/PhoneEar.kt"))
    }
}
