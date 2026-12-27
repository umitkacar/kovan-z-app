package io.github.umitkacar.kovanz.talk

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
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
    /** The one that has just said yes, until its answer is read. */
    private var ready: SpeechRecognizer? = null
    /** A question that is still open: who waits for its answer, and what puts an end to it. */
    private class Open(val all: MutableList<(Hearing) -> Unit>) { var end = {} }
    /** By their languages. */
    private val waiting = mutableMapOf<String, Open>()
    /** The language of the app, and the one on the phone that stands for it: "en-GB" may be there where "en-US" is not. */
    private val installed = mutableMapOf<String, String>()
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    /** Music gets quieter meanwhile. That somebody else takes the sound ends nothing here: it may be the recogniser, which is another app. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
    /** Null when nobody listens. */
    private var unwatch: (() -> Unit)? = null

    override fun asks(language: String, told: (Hearing) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return told(Hearing.TOO_OLD)
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return told(Hearing.NO_LANGUAGE)
        support(language, told)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun support(language: String, told: (Hearing) -> Unit) {
        // Android gives every recogniser of an app the same service, and closes it with the end of any of them. So one question is open at a time,
        // whoever touches twice waits for the same answer, and the recogniser that says yes is the one that listens.
        waiting[language]?.let { it.all += told; return }
        val open = Open(mutableListOf(told))
        waiting[language] = open
        // Android puts the end of a recogniser at the end of this thread's work, but a new one reaches for the service at once. Whoever ends one
        // and asks with the next in the same piece of work would get the service that is about to be closed. So the next one waits its turn too.
        val begin = Runnable { if (waiting[language] === open) check(language, open) }
        open.end = { main.removeCallbacks(begin) }
        main.post(begin)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun check(language: String, open: Open) {
        fun tells(hearing: Hearing) { waiting.remove(language); open.all.forEach { it(hearing) } }
        val asked = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) } catch (_: UnsupportedOperationException) { return tells(Hearing.NO_LANGUAGE) }
        lateinit var silent: Runnable
        fun answer(hearing: Hearing) {
            if (waiting[language] !== open) return
            main.removeCallbacks(silent)
            if (hearing == Hearing.YES) ready = asked
            tells(hearing)
            // Nobody listens with it: the language is not there, or the person has let go meanwhile.
            if (hearing != Hearing.YES || ready === asked) { ready = null; asked.destroy() }
        }
        // Android tells a listener, and not this callback, when it cannot reach the service: then no answer ever comes, and it is closed again.
        silent = Runnable { answer(Hearing.CANNOT_SAY) }
        open.end = { main.removeCallbacks(silent); asked.destroy() }
        main.postDelayed(silent, UNANSWERED_MS)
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
        // Somebody is on the phone, or it rings.
        if (audio.mode != AudioManager.MODE_NORMAL) return false
        val made = ready ?: try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) } catch (_: UnsupportedOperationException) { return false }
        ready = null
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
        audio.requestAudioFocus(focus)
        watch { told(Heard.End()) }
        // Full stops and commas. The quick way: the words are read while they are said, and the last ones are waited for only a moment.
        // Only here and not in the question before: a phone that knows the language and sets none still listens.
        made.startListening(intent(installed[language] ?: language).putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY))
        return true
    }

    /** A headset takes its microphone along, and a call needs the person. What was said stands in the field, and nothing begins again by itself. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun watch(isOver: () -> Unit) {
        val headsets = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) { if (removed.any { it.type in headsets }) isOver() }
        }
        // MODE_IN_COMMUNICATION is not one of them: a recogniser that hears through a headset may set it itself.
        val calls = AudioManager.OnModeChangedListener { if (it == AudioManager.MODE_RINGTONE || it == AudioManager.MODE_IN_CALL) isOver() }
        audio.registerAudioDeviceCallback(devices, main)
        audio.addOnModeChangedListener(context.mainExecutor, calls)
        unwatch = { audio.unregisterAudioDeviceCallback(devices); audio.removeOnModeChangedListener(calls) }
    }

    override fun finish() { recognizer?.stopListening() }

    override fun close() {
        val old = recognizer ?: return
        recognizer = null
        unwatch?.invoke()
        unwatch = null
        old.cancel()
        old.destroy()
        audio.abandonAudioFocusRequest(focus)
    }

    override fun leave() {
        val open = waiting.values.toList()
        waiting.clear()
        open.forEach { it.end() }
        close()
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
