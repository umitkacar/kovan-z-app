package io.github.umitkacar.kovanz.agents

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Tap
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What became of the wish to end her. */
enum class CloseResult {
    /** Her program is gone. */
    CLOSED,
    /** She had ended before. */
    ENDED,
    /** Nothing was done: she does something else than the person saw. */
    MOVED_ON,
    /** Nothing was done: her pane is gone, or another program stands in it. */
    CHANGED,
    /** Nothing was done: somebody has written half a message to her at the computer. */
    DRAFT,
    /** Nothing was done: somebody looks back in her terminal. */
    SCROLLED,
    /** Nothing was done: the computer cannot tell what she does. */
    UNCLEAR,
    /** Nothing was done: the clocks are too far apart. */
    CLOCK,
    /** Nothing was done: it does not go from here now. */
    NOT_POSSIBLE,
    /** Nothing was done: the tap was too old when it arrived. */
    LATE,
    /** Nothing was sent: the phone could not sign. */
    UNSIGNED,
    /** Nothing was sent: the computer was not there. */
    NOT_REACHED,
    /** The line broke before the word came. The same id may be sent again: it counts only once. */
    NO_ANSWER,
    /** She was asked to end and still runs. Nobody ends her by force. */
    UNCERTAIN;

    companion object {
        /** Whatever this app does not understand is [NO_ANSWER]: nobody knows then what was done. */
        fun of(reply: Reply): CloseResult = when (reply.refusal?.kind) {
            null -> try { if (reply.isClosed) CLOSED else UNCERTAIN } catch (_: NotTheContract) { NO_ANSWER }
            Refusal.Kind.AGENT_ENDED -> ENDED
            Refusal.Kind.NOT_READY -> when (reply.refusal.why) {
                Refusal.Why.OVER -> MOVED_ON
                Refusal.Why.LATE -> LATE
                Refusal.Why.DRAFT -> DRAFT
                Refusal.Why.SCROLLED -> SCROLLED
                Refusal.Why.UNKNOWN -> UNCLEAR
                else -> NOT_POSSIBLE
            }
            Refusal.Kind.CHANGED -> CHANGED
            Refusal.Kind.REFUSED, Refusal.Kind.BAD_REQUEST, Refusal.Kind.PAIRING_REFUSED, Refusal.Kind.NOT_FOUND, Refusal.Kind.UNAUTHORIZED -> NOT_POSSIBLE
            Refusal.Kind.CLOCK -> CLOCK
            else -> NO_ANSWER
        }
    }
}

/**
 * The one question before an agent is ended (Ending of the iPhone app). What the person saw counts: when she begins something else
 * while the card is open, the button goes and the person looks again. For the main thread only.
 */
class Ending(private val nowMs: () -> Long = SystemClock::elapsedRealtime, private val pauseMs: Long = 1_000) {
    sealed interface Phase {
        data object Idle : Phase
        /** The card is open. [seen]: how she stood when it opened. */
        data class Asks(val seen: String) : Phase
        /** Something has happened since. */
        data object MovedOn : Phase
        data object Sending : Phase
        data object Over : Phase
        /** She still stands there, and why. */
        data class Failed(val why: CloseResult) : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.Idle)
        private set
    /** The person has not said yes, or it did not count. */
    val waitsForAYes: Boolean get() = phase == Phase.Idle || phase is Phase.Asks || phase == Phase.MovedOn
    private var sinceMs = 0L
    /** When the word of the computer came, and how she stood on the card that it is about. */
    private var saidMs = Long.MAX_VALUE
    private var saidAbout: String? = null

    /** The person opens the card, or looks again. */
    fun ask(seen: String) {
        if (phase == Phase.Sending || phase == Phase.Over) return
        phase = Phase.Asks(seen)
        sinceMs = nowMs()
        saidMs = Long.MAX_VALUE
        saidAbout = null
    }

    /**
     * Each reading while she is there, asked for at [beganMs]. No word counts more than what is seen after it: she is there, so she has
     * not ended; or she stands as she stood, so the tap was only too old.
     */
    fun show(moment: String?, beganMs: Long? = null) {
        (phase as? Phase.Asks)?.let { if (it.seen != moment) phase = Phase.MovedOn }
        if (beganMs == null || beganMs <= saidMs) return
        if (phase == Phase.Over) phase = Phase.Failed(CloseResult.UNCERTAIN)
        if (phase == Phase.MovedOn && moment != null && saidAbout == moment) phase = Phase.Failed(CloseResult.LATE)
    }

    /** The card is closed without an end. */
    fun keep() { if (phase != Phase.Sending && phase != Phase.Over) phase = Phase.Idle }

    /** False: nothing was asked of the computer. */
    suspend fun end(agent: AgentId, way: AgentWay): Boolean {
        val seen = (phase as? Phase.Asks)?.seen ?: return false
        if (nowMs() - sinceMs < SETTLING_MS) return false
        phase = Phase.Sending
        val id = UUID.randomUUID()
        val tap = Tap(nowMs())
        var result = CloseResult.NO_ANSWER
        var isDoubtful = false
        try {
            for (attempt in 1..TRIES) {
                result = way.close(agent, seen, id, tap)
                // About a try whose answer was lost these say nothing.
                if (isDoubtful && result in ABOUT_THIS_TRY) result = CloseResult.NO_ANSWER
                if (result == CloseResult.NO_ANSWER) isDoubtful = true
                if (result != CloseResult.NO_ANSWER && result != CloseResult.NOT_REACHED || attempt == TRIES) break
                delay(pauseMs)
            }
        } catch (e: CancellationException) {
            phase = Phase.Failed(CloseResult.NO_ANSWER)
            throw e
        }
        saidMs = nowMs()
        saidAbout = seen
        phase = when (result) {
            CloseResult.CLOSED, CloseResult.ENDED -> Phase.Over
            CloseResult.MOVED_ON -> Phase.MovedOn
            else -> Phase.Failed(result)
        }
        return true
    }

    companion object {
        /** The button comes where something else stood a moment ago. A finger on its way does not count. */
        const val SETTLING_MS = 600L
        internal const val TRIES = 3
        private val ABOUT_THIS_TRY = setOf(CloseResult.CLOCK, CloseResult.LATE, CloseResult.NOT_POSSIBLE, CloseResult.UNSIGNED, CloseResult.NOT_REACHED)
    }
}
