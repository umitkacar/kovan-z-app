package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What speaks. The one of the phone is PhoneMouth. All calls and all answers are on the main thread. */
interface Mouth {
    /** Wakes the speech app and tells its voices; none when there is no such app. */
    fun voices(told: (List<SpeechVoice>) -> Unit)
    /** Says the pieces one after the other. [ended] comes once: at the end, or when the phone takes the sound away. False when the phone refused the voice or the sound: then nothing was said, and [ended] does not come. */
    fun say(pieces: List<String>, voice: SpeechVoice, ended: () -> Unit): Boolean
    fun beSilent()
    /** The page is gone: the speech app is let go. */
    fun close()
}

/** Reads an answer aloud with a voice of the phone (TalkVoice of the iPhone app). */
class TalkVoice(
    private val mouth: Mouth,
    /** The words for a piece of code or a table, in the language of the answer: the voice of the answer says them. */
    private val lookWords: (Spoken, SpokenText.Language) -> String,
    /** The hive is quiet as long as somebody reads. */
    private val isReading: (Boolean) -> Unit,
) {
    /** The answer that is being read, by its place in the talk. */
    var reading by mutableStateOf<String?>(null); private set
    /** The phone has no voice for the language of this answer that works without the net. */
    var isWithoutVoice by mutableStateOf<String?>(null); private set
    /** The phone did not let this answer be read now, for example during a call. */
    var isRefused by mutableStateOf<String?>(null); private set
    /** Each reading has its number: an older one may still say that it has ended. */
    private var turn = 0

    /** The same answer again stops it. [mayRead]: nobody reads into a room while a question waits. */
    fun press(item: String, text: String, language: SpokenText.Language, mayRead: Boolean = true) {
        if (reading == item) return stop()
        stop()
        val pieces = SpokenText.of(text)
        if (pieces.isEmpty() || !mayRead) return
        val mine = ++turn
        val spoken = SpokenText.languageOf(pieces, language)
        reading = item
        mouth.voices { all ->
            // The person may have stopped it, or gone, while the speech app was waking.
            if (mine != turn) return@voices
            val voice = SpeechVoice.best(all, spoken)
            if (voice == null) {
                reading = null
                isWithoutVoice = item
                return@voices
            }
            isReading(true)
            val isHeard = mouth.say(pieces.map { if (it is Spoken.Words) it.text else lookWords(it, spoken) }, voice) { if (mine == turn) end() }
            if (!isHeard) {
                end()
                isRefused = item
            }
        }
    }

    /** Also when the page goes, the door closes, a question comes or the phone is locked. */
    fun stop() {
        isWithoutVoice = null
        isRefused = null
        if (reading == null) return
        turn++
        mouth.beSilent()
        end()
    }

    fun close() {
        stop()
        mouth.close()
    }

    private fun end() {
        reading = null
        isReading(false)
    }
}
