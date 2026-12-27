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

/** The word of the computer to the wish: one of [StopResult], or [GoesOnWith]. */
sealed interface StopAnswer

/** The turn is over, and so many messages waited in her own terminal: she goes on with them at once. */
data class GoesOnWith(val count: Int) : StopAnswer

/** What became of the wish to stop her. */
enum class StopResult : StopAnswer {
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
        fun of(reply: Reply): StopAnswer = when (reply.refusal?.kind) {
            null -> try { if (!reply.isStopped) UNCERTAIN else if (reply.queued > 0) GoesOnWith(reply.queued) else STOPPED } catch (_: NotTheContract) { NO_ANSWER }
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
fun interface StopWay : SignedWay { suspend fun stop(turn: String, agent: AgentId, id: UUID): StopAnswer }

/** The one wish, tried until a word comes. [StopResult.NOT_SENT]: none of its tries has left the phone. */
internal suspend fun StopWay.untilAWordComes(turn: String, agent: AgentId, pauseMs: Long): StopAnswer {
    val id = UUID.randomUUID()
    var answer: StopAnswer = StopResult.NO_ANSWER
    var hasGone = false
    for (attempt in 1..Stopping.TRIES) {
        answer = stop(turn, agent, id)
        // These are about this try alone. About a try whose answer was lost they say nothing.
        if (hasGone && (answer == StopResult.CLOCK || answer == StopResult.LATE || answer == StopResult.NOT_POSSIBLE || answer == StopResult.NOT_SENT)) answer = StopResult.NO_ANSWER
        if (answer != StopResult.NOT_SENT) hasGone = true
        if (answer != StopResult.NO_ANSWER && answer != StopResult.NOT_SENT || attempt == Stopping.TRIES) break
        delay(pauseMs)
    }
    return answer
}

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
    /** She was stopped, and goes on with so many messages that waited in her terminal. It is true as long as that turn lasts. */
    var goesOnWith by mutableStateOf<Int?>(null)
        private set
    /** The computer said that the key has stopped her. False behind [Phase.Over], for then she had finished by herself. */
    var hasStoppedHer by mutableStateOf(false)
        private set
    /** To stop [turn]. [next]: the first other turn that a reading has shown since then. She goes on with that one, and with no later one. */
    private class Wish(val turn: String) { var next: String? = null }
    /** The last one. */
    private var wish: Wish? = null
    /** Why the last wish did not leave the phone, where that was the key and not the line. */
    var noSignature: NoSignature.Why? = null
        private set
    /** A question stood in the way, and a later reading shows her in the same turn still. */
    private var isAskedAnew by mutableStateOf(false)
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
            // The question may be answered by now, and she works on. The computer looks again before it presses anything.
            if (turn != null && isLater && phase == Phase.Failed(StopResult.QUESTION) && !isAskedAnew) { isAskedAnew = true; sinceMs = nowMs() }
            if (turn == null || !isLater || phase != Phase.Stopped && phase != Phase.Over) return
            phase = Phase.GoesOn
            hasStoppedHer = false
            goesOnWith = null
            sinceMs = nowMs()
            return
        }
        wish?.let { wish ->
            // A reading can be quicker than the word.
            if (turn != null && turn != wish.turn && wish.next == null && (goesOnWith == null || nowMs() - saidMs < SOON_MS)) wish.next = turn
            // Without a turn she is between the two, or behind the second one.
            else if (turn != null || wish.next != null) goesOnWith = null
        }
        this.turn = turn
        // She stopped, and rests now: that stays true until she works again.
        if (turn == null && (phase == Phase.Stopped || phase == Phase.Over)) { phase = Phase.Stopped; return }
        phase = Phase.Ready
        hasStoppedHer = false
        sinceMs = nowMs()
    }

    /** There is something to stop, and nobody has tried yet, or nothing went out that she could have heard, or it did not help. */
    val isPossible: Boolean get() = turn != null && (phase == Phase.Ready || phase == Phase.GoesOn || (phase as? Phase.Failed)?.why in AGAIN || phase == Phase.Failed(StopResult.QUESTION) && isAskedAnew)

    /** False: nothing was done. */
    suspend fun stop(agent: AgentId, way: StopWay): Boolean {
        val turn = turn ?: return false
        if (!isPossible || nowMs() - sinceMs < SETTLING_MS) return false
        phase = Phase.Sending
        isAskedAnew = false
        hasStoppedHer = false
        goesOnWith = null
        val mine = Wish(turn).also { wish = it }
        // She may be in another turn by now. This word is not about that one.
        fun isStillAsked() = wish === mine && this.turn == turn && phase == Phase.Sending
        val answer = try { way.untilAWordComes(turn, agent, pauseMs)
        } catch (e: CancellationException) {
            // Whoever waited for the word has gone, and the key may have been pressed.
            if (isStillAsked()) phase = Phase.Unsure
            throw e
        }
        val count = (answer as? GoesOnWith)?.count
        val result = if (answer is StopResult) answer else StopResult.STOPPED
        // The turn that it is about can stand there already.
        val isNextThere = wish === mine && mine.next != null && mine.next == this.turn
        if (count != null && (isStillAsked() || isNextThere)) goesOnWith = count
        if (!isStillAsked()) return true
        saidMs = nowMs()
        noSignature = way.noSignature.takeIf { result == StopResult.NOT_SENT }
        hasStoppedHer = result == StopResult.STOPPED
        phase = when (result) {
            StopResult.STOPPED -> Phase.Stopped
            StopResult.OVER -> Phase.Over
            StopResult.NO_ANSWER, StopResult.UNCERTAIN -> Phase.Unsure
            else -> Phase.Failed(result)
        }
        return true
    }

    companion object {
        /** The button comes by itself, where something else stood a moment ago. A finger on its way does not count. */
        const val SETTLING_MS = 600L
        internal const val TRIES = 3
        /** She takes what waited within a second. A turn that begins later is about something else. */
        internal const val SOON_MS = 15_000L
        /** Nothing went out that she could have heard, and the same tap can go well a moment later. */
        private val AGAIN = setOf(StopResult.CLOCK, StopResult.NOT_SENT, StopResult.LATE)
    }
}
