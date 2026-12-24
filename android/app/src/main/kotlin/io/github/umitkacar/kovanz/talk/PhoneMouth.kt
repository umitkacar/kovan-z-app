package io.github.umitkacar.kovanz.talk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice

/**
 * The speech app that the person has chosen for the phone. The answer is handed to it: it is another app, so only voices are used that
 * need no net, and it gets nothing before the person asks for a reading.
 */
class PhoneMouth(context: Context) : Mouth {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(AudioManager::class.java)
    private var speech: TextToSpeech? = null
    /** Null while it wakes. */
    private var isAwake: Boolean? = null
    private val waiting = mutableListOf<(List<SpeechVoice>) -> Unit>()
    private var last = ""
    private var ended: (() -> Unit)? = null
    private var count = 0

    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    /** Music gets quieter meanwhile. A call, or another app that takes the sound: she is silent then and does not begin again by herself. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener({ change -> if (change != AudioManager.AUDIOFOCUS_GAIN) cutOff() }, main).build()
    /** The headphones have gone. Android stops nobody by itself, and what comes next would be heard by everybody in the room. */
    private val headphones = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = cutOff() }
    private var watchesHeadphones = false

    override fun voices(told: (List<SpeechVoice>) -> Unit) {
        when (isAwake) {
            true -> return told(all())
            false -> return told(emptyList())
            null -> waiting += told
        }
        if (speech != null) return
        speech = TextToSpeech(app) { status -> main.post { woke(status == TextToSpeech.SUCCESS) } }
    }

    private fun woke(isThere: Boolean) {
        val mouth = speech ?: return
        isAwake = isThere
        if (isThere) {
            mouth.setAudioAttributes(attributes)
            mouth.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) = Unit
                override fun onDone(id: String) { main.post { if (id == last) finish() } }
                @Suppress("OVERRIDE_DEPRECATION") override fun onError(id: String) = failed(id)
                override fun onError(id: String, code: Int) = failed(id)
                private fun failed(id: String) { main.post { if (id.substringBefore('.') == last.substringBefore('.')) { mouth.stop(); finish() } } }
            })
        }
        val voices = if (isThere) all() else emptyList()
        val asked = waiting.toList()
        waiting.clear()
        for (one in asked) one(voices)
    }

    /** Some speech apps have none to tell, and some throw. */
    private fun phoneVoices(): Set<Voice> = try { speech?.voices.orEmpty() } catch (_: RuntimeException) { emptySet() }

    private fun all() = phoneVoices().map { SpeechVoice(it.name, it.locale.language, it.isNetworkConnectionRequired, TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty(), it.quality) }

    override fun say(pieces: List<String>, voice: SpeechVoice, ended: () -> Unit): Boolean {
        val mouth = speech ?: return false
        val chosen = phoneVoices().firstOrNull { it.name == voice.name && !it.isNetworkConnectionRequired }
        if (chosen == null || mouth.setVoice(chosen) != TextToSpeech.SUCCESS || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        app.registerReceiver(headphones, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        watchesHeadphones = true
        this.ended = ended
        val turn = ++count
        val short = pieces.flatMap { it.chunkedAtBlanks(TextToSpeech.getMaxSpeechInputLength() - 1) }
        last = "$turn.${short.lastIndex}"
        short.forEachIndexed { i, piece ->
            if (mouth.speak(piece, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), "$turn.$i") != TextToSpeech.SUCCESS) { beSilent(); return false }
            mouth.playSilentUtterance(150, TextToSpeech.QUEUE_ADD, "$turn.pause")
        }
        return true
    }

    override fun beSilent() {
        ended = null
        last = ""
        speech?.stop()
        letGo()
    }

    override fun close() {
        beSilent()
        waiting.clear()
        speech?.shutdown()
        speech = null
        isAwake = null
    }

    private fun cutOff() {
        speech?.stop()
        finish()
    }

    private fun finish() {
        val told = ended ?: return
        ended = null
        letGo()
        told()
    }

    private fun letGo() {
        audio.abandonAudioFocusRequest(focus)
        if (watchesHeadphones) app.unregisterReceiver(headphones)
        watchesHeadphones = false
    }
}

/** Pieces of at most [most] letters, cut at a blank where there is one. */
internal fun String.chunkedAtBlanks(most: Int): List<String> {
    val out = mutableListOf<String>()
    var rest = this
    while (rest.length > most) {
        val blank = rest.lastIndexOfAny(charArrayOf(' ', '\n'), most)
        // Never between the two halves of one sign.
        val cut = if (blank > 0) blank else if (rest[most - 1].isHighSurrogate()) most - 1 else most
        out += rest.take(cut)
        rest = rest.drop(cut).trimStart()
    }
    return if (rest.isEmpty()) out else out + rest
}
