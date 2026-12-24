package io.github.umitkacar.kovanz.talk

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import io.github.umitkacar.kovanz.talk.TalkEar.Trouble
import java.util.Locale

/**
 * The part of the phone that turns speech into text by itself. Only the recogniser that Android calls "on-device" is ever made here:
 * EXTRA_PREFER_OFFLINE is a wish and no promise, and the ordinary recogniser may send the sound away. Before Android 13 nobody can
 * ask which languages the phone understands by itself, so there it does not listen.
 */
class PhoneEar(private val context: Context) : Ear {
    private var recognizer: SpeechRecognizer? = null
    /** The language of the app, and the one on the phone that stands for it: "en-GB" may be there where "en-US" is not. */
    private val installed = mutableMapOf<String, String>()
    private val main = Handler(Looper.getMainLooper())

    override fun asks(language: String, told: (Hearing) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return told(Hearing.TOO_OLD)
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return told(Hearing.NO_LANGUAGE)
        support(language, told)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun support(language: String, told: (Hearing) -> Unit) {
        // One of its own: the question may come while nobody listens.
        val asked = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) } catch (_: UnsupportedOperationException) { return told(Hearing.NO_LANGUAGE) }
        var isOpen = true
        lateinit var end: Runnable
        fun answer(hearing: Hearing) {
            if (!isOpen) return
            isOpen = false
            main.removeCallbacks(end)
            asked.destroy()
            told(hearing)
        }
        // Android tells a listener, and not this callback, when it cannot reach the service: then no answer ever comes, and it is closed again.
        end = Runnable { answer(Hearing.CANNOT_SAY) }
        main.postDelayed(end, UNANSWERED_MS)
        asked.checkRecognitionSupport(intent(language), context.mainExecutor, object : RecognitionSupportCallback {
            // Only what is on the phone now. What could be loaded, or is heard through the network, is not enough.
            override fun onSupportResult(support: RecognitionSupport) {
                val found = support.installedOnDeviceLanguages.filter { Locale.forLanguageTag(it).language == Locale.forLanguageTag(language).language }
                // The person's own one first. The recogniser is asked in the tag that it has, not in one that only resembles it.
                (found.firstOrNull { it.equals(language, ignoreCase = true) } ?: found.firstOrNull())?.let { installed[language] = it } ?: installed.remove(language)
                answer(if (found.isEmpty()) Hearing.NO_LANGUAGE else Hearing.YES)
            }
            override fun onError(error: Int) = answer(Hearing.CANNOT_SAY)
        })
    }

    override fun listen(language: String, told: (Heard) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        close()
        val made = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) } catch (_: UnsupportedOperationException) { return false }
        recognizer = made
        made.setRecognitionListener(object : RecognitionListener {
            private fun words(of: Bundle?, isPause: Boolean) { of?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { told(Heard.Words(it, isPause)) } }
            override fun onPartialResults(partial: Bundle?) = words(partial, isPause = false)
            override fun onResults(results: Bundle?) { words(results, isPause = true); told(Heard.End()) }
            override fun onError(error: Int) = told(Heard.End(troubleOf(error)))
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        made.startListening(intent(installed[language] ?: language))
        return true
    }

    override fun finish() { recognizer?.stopListening() }

    override fun close() {
        val old = recognizer ?: return
        recognizer = null
        old.cancel()
        old.destroy()
    }

    private fun intent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

    internal companion object {
        /** Longer than TalkEar waits, so that it is the one that says why. */
        const val UNANSWERED_MS = 10_000L
    }
}

internal fun troubleOf(error: Int): Trouble? = when (error) {
    // Nobody has said anything. That is an end like any other.
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Trouble.NOT_ALLOWED
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> Trouble.NO_LANGUAGE
    SpeechRecognizer.ERROR_AUDIO -> Trouble.NO_SOUND
    else -> Trouble.NOT_READY
}
