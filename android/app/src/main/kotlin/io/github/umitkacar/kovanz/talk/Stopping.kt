package io.github.umitkacar.kovanz.talk

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.SignedWay
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What became of the wish to stop her. */
enum class StopResult {
    /** The turn is over. */
    STOPPED,
    /** Nothing was pressed: the computer says that it was over before. An older one says so too when the wish came too late. */
    OVER,
    /** A question stands there now, and the key would say no to it. Nothing was pressed. */
    QUESTION,
    /** Nothing was pressed: the clocks of the phone and the computer are too far apart. */
    CLOCK,
    /** Nothing was pressed: the wish was too long on its way. */
    LATE,
    /** Nothing was pressed: it does not go from here now. */
    NOT_POSSIBLE,
    /** The call never left the phone. */
    NOT_SENT,
    /** The line broke before the word came. The same id may be sent again: it counts only once. */
    NO_ANSWER,
    /** The key went out and nobody saw the end. A second one could mean something else to her, so nobody presses again. */
    UNCERTAIN;

    companion object {
        fun of(reply: Reply): StopResult = when (reply.refusal?.kind) {
            null -> try { if (reply.isStopped) STOPPED else UNCERTAIN } catch (_: NotTheContract) { NO_ANSWER }
            Refusal.Kind.NOT_READY -> when (reply.refusal.why) {
                Refusal.Why.OVER -> OVER
                Refusal.Why.LATE -> LATE
                Refusal.Why.QUESTION -> QUESTION
                else -> NOT_POSSIBLE
            }
            Refusal.Kind.AGENT_ENDED -> OVER
            Refusal.Kind.CHANGED, Refusal.Kind.REFUSED, Refusal.Kind.BAD_REQUEST, Refusal.Kind.NOT_FOUND, Refusal.Kind.UNAUTHORIZED -> NOT_POSSIBLE
            Refusal.Kind.CLOCK -> CLOCK
            else -> NO_ANSWER
        }
    }
}

/** Carries one wish to the computer, and tries nothing again by itself. It throws nothing but the end of the page (cancellation). */
fun interface StopWay : SignedWay { suspend fun stop(turn: String, agent: AgentId, id: UUID): StopResult }

/**
 * The turn she is in and the one wish to stop it (Stopping of the iPhone app at 38a59a30). It draws nothing and knows no words
 * of a language. For the main thread only.
 */
class Stopping(private val nowMs: () -> Long = SystemClock::elapsedRealtime, private val pauseMs: Long = 1_000) {
    sealed interface Phase {
        data object Ready : Phase
        data object Sending : Phase
        data object Stopped : Phase
        /** The computer says that she had finished. That is no success before a reading shows it. */
        data object Over : Phase
        /** The computer said that she had stopped, and a later reading shows her at the same work. */
        data object GoesOn : Phase
        /** Nothing was pressed, and why. */
        data class Failed(val why: StopResult) : Phase
        /** Nobody knows whether she stopped: the person looks at the terminal. */
        data object Unsure : Phase
    }

    /** Null while she does not work, and with a computer that cannot stop her. */
    var turn by mutableStateOf<String?>(null)
        private set
    var phase by mutableStateOf<Phase>(Phase.Ready)
        private set
    /** Why the last wish did not leave the phone, where that was the key and not the line. */
    var noSignature: NoSignature.Why? = null
        private set
    private var sinceMs = 0L
    /** When the last word came. */
    private var saidMs = 0L

    /**
     * The turn of the last reading, which was asked for at [beganMs]. Another turn is another button; the same one keeps what was
     * done. But no word stands over an agent that works: when a reading that began after "stopped" or "over" still shows the same
     * turn, she can be stopped again. One that was on its way before the word knows nothing about it.
     */
    fun show(turn: String?, beganMs: Long? = null) {
        val isLater = beganMs != null && beganMs > saidMs
        // While the wish is on its way a reading without a turn may well be its effect. The word itself comes soon.
        if (turn == null && phase == Phase.Sending) return
        if (turn == null && phase == Phase.Over && !isLater) return
        if (turn == this.turn) {
            if (turn == null || !isLater || phase != Phase.Stopped && phase != Phase.Over) return
            phase = Phase.GoesOn
            sinceMs = nowMs()
            return
        }
        this.turn = turn
        // She stopped, and rests now: that stays true until she works again.
        if (turn == null && (phase == Phase.Stopped || phase == Phase.Over)) { phase = Phase.Stopped; return }
        phase = Phase.Ready
        sinceMs = nowMs()
    }

    /** There is something to stop, and nobody has tried yet, or nothing went out that she could have heard, or it did not help. */
    val isPossible: Boolean get() = turn != null && (phase == Phase.Ready || phase == Phase.GoesOn || (phase as? Phase.Failed)?.why in AGAIN)

    /** False: nothing was done. */
    suspend fun stop(agent: AgentId, way: StopWay): Boolean {
        val turn = turn ?: return false
        if (!isPossible || nowMs() - sinceMs < SETTLING_MS) return false
        phase = Phase.Sending
        val id = UUID.randomUUID()
        // She may be in another turn by now. This word is not about that one.
        fun isStillAsked() = this.turn == turn && phase == Phase.Sending
        var result = StopResult.NO_ANSWER
        var hasGone = false
        try {
            for (attempt in 1..TRIES) {
                result = way.stop(turn, agent, id)
                // These are about this try alone. About a try whose answer was lost they say nothing.
                if (hasGone && (result == StopResult.CLOCK || result == StopResult.LATE || result == StopResult.NOT_POSSIBLE)) result = StopResult.NO_ANSWER
                if (result != StopResult.NOT_SENT) hasGone = true
                if (result != StopResult.NO_ANSWER && result != StopResult.NOT_SENT || attempt == TRIES) break
                delay(pauseMs)
            }
        } catch (e: CancellationException) {
            // Whoever waited for the word has gone, and the key may have been pressed.
            if (isStillAsked()) phase = Phase.Unsure
            throw e
        }
        if (!isStillAsked()) return true
        saidMs = nowMs()
        noSignature = way.noSignature.takeIf { result == StopResult.NOT_SENT }
        phase = when (result) {
            StopResult.STOPPED -> Phase.Stopped
            StopResult.OVER -> Phase.Over
            StopResult.NO_ANSWER, StopResult.UNCERTAIN -> Phase.Unsure
            // Only the last try stayed on the phone: one before it may have been heard.
            StopResult.NOT_SENT -> if (hasGone) Phase.Unsure else Phase.Failed(result)
            else -> Phase.Failed(result)
        }
        return true
    }

    companion object {
        /** The button comes by itself, where something else stood a moment ago. A finger on its way does not count. */
        const val SETTLING_MS = 600L
        internal const val TRIES = 3
        /** Nothing went out that she could have heard, and the same tap can go well a moment later. */
        private val AGAIN = setOf(StopResult.CLOCK, StopResult.NOT_SENT, StopResult.LATE)
    }
}
