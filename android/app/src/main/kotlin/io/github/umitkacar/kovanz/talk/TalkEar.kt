package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the phone can do for whoever wants to speak. */
enum class Hearing {
    YES,
    /** This Android cannot say whether it understands the language by itself. */
    TOO_OLD,
    /** The phone cannot turn this language into text by itself. */
    NO_LANGUAGE,
    /** The part of the phone that knows it gave no answer, or an error. That is no word about the language. */
    CANNOT_SAY,
}

/** What listens. The one of the phone is PhoneEar. All calls and all answers are on the main thread. */
interface Ear {
    /** Asks only the part of the phone that understands words by itself. There is no way from here to one that needs the network. */
    fun asks(language: String, told: (Hearing) -> Unit)
    /** False when the microphone could not be opened: then nothing is heard, and nothing more is told. */
    fun listen(language: String, told: (Heard) -> Unit): Boolean
    /** The microphone closes, and the last words may still come. */
    fun finish()
    /** At once. Nothing that was heard is kept. */
    fun close()
    /** The page goes: a question that is still open ends with it, and nobody is told anything any more. */
    fun leave() = close()
}

sealed interface Heard {
    /** [isPause]: this part is said to its end. */
    data class Words(val text: String, val isPause: Boolean) : Heard
    /** Nothing more comes. Null: an end like any other, also when nobody has said anything. */
    data class End(val why: TalkEar.Trouble? = null) : Heard
}

/**
 * Speaking instead of typing (TalkEar of the iPhone app). The phone itself understands the words: without that nothing is heard at
 * all. No sound is stored and no word is logged. The words go into the field, behind what stands there, and never further by themselves.
 */
class TalkEar(private val ear: Ear, private val scope: CoroutineScope, /** The hive is quiet as long as somebody speaks. */ private val isListening: (Boolean) -> Unit, /** What the phone said when it was asked with the right given. */ private val answered: (Hearing) -> Unit = {}, /** The page is in front. The phone may take seconds to answer, and nobody is heard by a page they have turned away from. */ private val isInFront: () -> Boolean = { true }, private val pause: suspend (Long) -> Unit = ::delay) {
    enum class Phase { OFF, ASKING, LISTENING, ENDING }
    enum class Trouble { NOT_ALLOWED, NO_LANGUAGE, NOT_READY, NO_SOUND }

    var phase by mutableStateOf(Phase.OFF); private set
    /** The page says it, and the person closes it. */
    var trouble by mutableStateOf<Trouble?>(null)
    /** The field with the words in it. Another text in the field is the hand of the person, and it comes first. */
    var draft = ""; private set

    private var words = SpokenWords("")
    private var quiet: Job? = null
    /** Each listening has its own number: a late word of an older one is not taken. */
    private var turn = 0

    /**
     * [mayListen] asks the person when the phone has not yet: only now, at the first touch, and never before. [write] belongs to
     * the field of one agent; after [stop] nothing reaches it any more. [before] is the field at the moment when the listening
     * begins: whoever wrote on while the phone was asked keeps every letter.
     */
    fun start(before: () -> String, language: String, mayListen: suspend () -> Boolean, write: (String) -> Unit) {
        if (phase != Phase.OFF) return
        val mine = ++turn
        phase = Phase.ASKING
        trouble = null
        scope.launch {
            val may = mayListen()
            if (mine != turn) return@launch
            if (!may) return@launch refuse(Trouble.NOT_ALLOWED)
            // The person has said yes. The phone may stay silent all the same, and then this ends by itself.
            quiet = scope.launch {
                pause(PATIENCE_MS)
                quiet = null
                if (mine != turn || phase != Phase.ASKING) return@launch
                answered(Hearing.CANNOT_SAY)
                refuse(Trouble.NOT_READY)
            }
            ear.asks(language) { hearing ->
                if (mine != turn || phase != Phase.ASKING) return@asks
                answered(hearing)
                if (hearing != Hearing.YES) return@asks refuse(if (hearing == Hearing.CANNOT_SAY) Trouble.NOT_READY else Trouble.NO_LANGUAGE)
                if (!isInFront()) return@asks stop()
                draft = before()
                words = SpokenWords(draft)
                isListening(true)
                phase = Phase.LISTENING
                if (!ear.listen(language) { if (mine == turn) hear(it, write) }) return@asks refuse(Trouble.NO_SOUND)
                if (mine == turn && phase == Phase.LISTENING) endsAfter(PATIENCE_MS)
            }
        }
    }

    /** The person has said it all. The last words may still come, for a moment. */
    fun finish() {
        if (phase != Phase.LISTENING) return stop()
        phase = Phase.ENDING
        ear.finish()
        endsAfter(LAST_WORDS_MS)
    }

    /** At once, and nothing more goes into the field: the door closes, the app goes back, another page opens, or the person writes. */
    fun stop() {
        if (phase == Phase.OFF) return
        turn++
        quiet?.cancel()
        quiet = null
        ear.close()
        words = SpokenWords("")
        draft = ""
        phase = Phase.OFF
        isListening(false)
    }

    private fun refuse(why: Trouble) {
        stop()
        trouble = why
    }

    private fun hear(heard: Heard, write: (String) -> Unit) {
        when (heard) {
            is Heard.Words -> {
                words = words.hear(heard.text, heard.isPause)
                if (words.draft == draft) return
                draft = words.draft
                write(draft)
                if (phase == Phase.LISTENING) endsAfter(PATIENCE_MS)
            }
            // Whoever has said something has it in the field: that the phone gave up afterwards is no trouble of theirs.
            is Heard.End -> if (heard.why != null && phase == Phase.LISTENING && !words.hasWords) refuse(heard.why) else stop()
        }
    }

    private fun endsAfter(ms: Long) {
        quiet?.cancel()
        quiet = scope.launch {
            pause(ms)
            // It ends itself here, so it must not be the one that is cancelled in the middle of it.
            quiet = null
            if (phase == Phase.LISTENING) finish() else stop()
        }
    }

    internal companion object {
        /** So long without a new word, and the microphone closes by itself. */
        const val PATIENCE_MS = 8_000L
        const val LAST_WORDS_MS = 1_500L
    }
}
