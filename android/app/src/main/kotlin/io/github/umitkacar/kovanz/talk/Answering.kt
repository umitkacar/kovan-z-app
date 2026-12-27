package io.github.umitkacar.kovanz.talk

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.Tap
import java.util.UUID
import kotlinx.coroutines.delay

/** What became of an answer to a question. */
enum class AnswerResult {
    SENT,
    /** Another question stands there now, or none: somebody at the computer was faster. Nothing was sent. */
    QUESTION_CHANGED,
    /** The same, and it is certain that somebody at the computer answered it. */
    ANSWERED_THERE,
    /** Nothing was sent. */
    AGENT_ENDED, CHANGED, CLOCK,
    /** Nothing was sent: the answer was too long on its way. */
    LATE,
    /** Nothing was sent: this question cannot be answered from here. */
    NOT_POSSIBLE,
    /** No word came, or none that can be read. Ask again with the same id: it counts only once. */
    NO_ANSWER,
    /** The computer itself does not know. The person looks at the terminal. */
    UNCERTAIN,
}

/** Keeps what the person answered. [begins] comes before anything leaves the phone, [ends] once behind it; null: nothing has left it. */
interface AnswerBook {
    fun begins(question: Question, choice: Question.Choice): UUID
    fun ends(id: UUID, result: AnswerResult?)
}

/** Nothing was sent, and the same tap can go well a moment later. */
internal val AnswerResult.canGoAgain get() = this == AnswerResult.CLOCK || this == AnswerResult.LATE

/**
 * Carries one answer to the computer: choice, hash of the question, agent and the id that counts only once. It tries nothing
 * again by itself. [NoSignature]: this call did not leave the phone. [tap]: when the person chose; null for a no, which is never too late.
 */
fun interface AnswerWay { suspend fun answer(n: Int, hash: String, agent: AgentId, id: UUID, tap: Tap?): AnswerResult }

/**
 * Everything on the glass is, sign for sign, what she asked. A text with hidden signs looks different from what it says, and
 * nobody can allow what cannot be read.
 */
val Question.canBeAllowed: Boolean
    get() = !isCut && !isAltered && hidesNothing

private val Question.hidesNothing get() = (listOfNotNull(title, detail, command) + choices.map { it.label }).all { TalkText.clean(it) == it.replace("\t", "    ") }

/** Another name for a session at the computer is all that is needed for a yes from here. */
val Question.needsAnotherName: Boolean get() = isBlockedByAName && !isCut && hidesNothing

/** The choices that may go from here. To a question that nobody can read whole there is only a no: a choice of a kind that this app does not know could be a yes. */
val Question.open: List<Question.Choice>
    get() = if (!isAnswerable) emptyList() else if (canBeAllowed) choices else choices.filter { it.role == Question.Role.DENY }

/**
 * One yes, one no, at most one that holds for good, and nothing else: then the two words "Allow" and "Deny" say it all. With a second one
 * of a kind, or one of another, every choice is shown with its own words, or one would be left out.
 */
val Question.isPlainPermission: Boolean
    get() {
        fun count(role: Question.Role) = choices.count { it.role == role }
        return count(Question.Role.ALLOW) == 1 && count(Question.Role.DENY) == 1 && count(Question.Role.ALWAYS) <= 1 && count(Question.Role.OTHER) == 0
    }

/** What holds from now on is asked once more, wherever it stands. */
val Question.Choice.asksOnceMore: Boolean get() = role == Question.Role.ALWAYS

/**
 * One question on the glass and the one answer to it (Answering of the iPhone app). It draws nothing and knows no words of a
 * language. For the main thread only.
 */
class Answering(private val nowMs: () -> Long = SystemClock::elapsedRealtime, private val pauseMs: Long = 1_000, private val book: AnswerBook? = null) {
    sealed interface Phase {
        data object Ready : Phase
        data class Sending(val n: Int) : Phase
        data class Sent(val n: Int) : Phase
        /** Nothing was sent, and why. */
        data class Failed(val why: AnswerResult) : Phase
        /** Nothing left the phone, for it could not sign. The person may try again. */
        data class Unsigned(val why: NoSignature.Why) : Phase
        /** Nobody knows whether it arrived: the person looks at the terminal. */
        data object Unsure : Phase
    }

    /** What became of the answer to [question], also when that one has gone since. Each is another one, however alike they are. */
    class End(val question: Question, val phase: Phase, /** Another one has been answered since. */ val isOlder: Boolean = false)

    /** The last one. */
    var end by mutableStateOf<End?>(null)
        private set
    private var told: End? = null
    /** The question that was answered last. */
    private var newest: String? = null
    /** Two pages can stand side by side, and one of them says it. */
    fun isFirstToSay(end: End): Boolean = (end !== told).also { told = end }
    /** A screen reader has read it from the card, so no page says it once more. */
    fun wasRead(phase: Phase) { end?.takeIf { it.phase === phase }?.let { told = it } }

    var question by mutableStateOf<Question?>(null)
        private set
    var agent by mutableStateOf<AgentId?>(null)
        private set
    var phase by mutableStateOf<Phase>(Phase.Ready)
        private set
    private var sinceMs = 0L
    /** When the last word came. */
    private var saidMs = 0L
    /** When the person answered, and again when the computer had it. */
    private var givenMs = 0L

    /**
     * The question of the last reading. The same one changes nothing. A new one waits a moment before it can be answered,
     * also when it is the first: something else was at that place on the glass.
     *
     * [isCertain] is false when the line is broken and nobody knows what stands there now. Then an answer that is on its way
     * keeps its question, or the person would never read that nobody knows whether it arrived.
     *
     * [beganMs]: when this reading was asked for. A computer that names the question changed while the same one stands there in a
     * later reading has only taken the tap for too old, and the choices come back.
     */
    fun show(question: Question?, agent: AgentId?, isCertain: Boolean = true, beganMs: Long? = null) {
        val isLater = beganMs != null && beganMs > saidMs
        if (isCertain && isLater && question != null && question.hash == this.question?.hash && agent == this.agent && phase == Phase.Failed(AnswerResult.QUESTION_CHANGED)) {
            phase = Phase.Failed(AnswerResult.LATE)
            end = End(question, phase)
            sinceMs = nowMs()
        }
        if (question == this.question && agent == this.agent) return
        if (!isCertain && underway != null) return
        val isAnother = question?.hash != this.question?.hash || agent != this.agent
        // Another name for a session can bring a yes to the same question, and it comes to where the no stood alone.
        if (isAnother || question?.open != this.question?.open) sinceMs = nowMs()
        this.question = question
        this.agent = agent
        if (isAnother) phase = Phase.Ready
    }

    /** The question whose answer has left the phone. Its card has no buttons, so it may stay when the line breaks. */
    val underway: Question? get() = when (phase) {
        is Phase.Sending, is Phase.Sent, Phase.Unsure -> question
        Phase.Ready, is Phase.Failed, is Phase.Unsigned -> null
    }

    /**
     * The computer lets go of a question with its answer, and her screen shows it for a moment more. In between she seems to wait for something
     * that nobody can read. For so long that is no news, and the card of the answer stays. Only for a reading that names no question.
     */
    val settlesForMs: Long get() = when (phase) {
        is Phase.Sending, is Phase.Sent -> (ON_HER_SCREEN_MS - (nowMs() - givenMs)).coerceAtLeast(0)
        Phase.Ready, is Phase.Failed, is Phase.Unsigned, Phase.Unsure -> 0
    }

    /** The choice belongs to [hash], the question that the person read. False: nothing was done. */
    suspend fun answer(n: Int, hash: String, way: AnswerWay): Boolean {
        val question = question ?: return false
        val agent = agent ?: return false
        if (question.hash != hash) return false
        val choice = question.open.firstOrNull { it.n == n } ?: return false
        // After a no that sent nothing the person may try again.
        if (phase != Phase.Ready && phase !is Phase.Unsigned && (phase as? Phase.Failed)?.why?.canGoAgain != true) return false
        if (nowMs() - sinceMs < SETTLING_MS) return false
        val sending = Phase.Sending(n)
        phase = sending
        givenMs = nowMs()
        newest = hash
        val id = UUID.randomUUID()
        // A kind that this app does not know could be a yes. It counts from here, and not from the end of the writing.
        val tap = if (choice.role == Question.Role.DENY) null else Tap(nowMs())
        val written = book?.begins(question, choice)
        // Meanwhile a reading may have brought another question. This word is not about that one.
        fun isStillAsked() = this.question?.hash == hash && this.agent == agent && phase == sending
        var result = AnswerResult.NO_ANSWER
        var isFirst = true
        try {
            for (attempt in 1..TRIES) {
                result = way.answer(n, hash, agent, id, tap)
                // These are about this try alone. About a try whose answer was lost they say nothing.
                if (!isFirst && (result == AnswerResult.CLOCK || result == AnswerResult.LATE || result == AnswerResult.NOT_POSSIBLE)) result = AnswerResult.NO_ANSWER
                if (result != AnswerResult.NO_ANSWER || attempt == TRIES) break
                isFirst = false
                delay(pauseMs)
            }
        } catch (e: Exception) {
            // Unsigned at the first try: nothing went out, and the person may try again. Else the word may have arrived,
            // also when whoever waited for it has gone.
            val isHere = e is NoSignature && isFirst
            if (written != null) book?.ends(written, if (isHere) null else AnswerResult.NO_ANSWER)
            // Behind a locked phone nobody looks, so nobody is told.
            val isThere = isStillAsked()
            if (!isHere) end = End(question, Phase.Unsure, newest != hash)
            if (isThere) phase = if (!isHere) Phase.Unsure else if (e.why == NoSignature.Why.AWAY) Phase.Ready else Phase.Unsigned(e.why)
            // Its card says it. Whoever called hears it only when the card has gone, and not when an earlier try may have arrived: there they say that nothing was sent.
            if (e is NoSignature && (isThere || !isHere)) return !isHere
            throw e
        }
        // Also when another question stands there by now.
        if (written != null) book?.ends(written, result)
        val became = when (result) {
            AnswerResult.SENT -> Phase.Sent(n)
            AnswerResult.NO_ANSWER, AnswerResult.UNCERTAIN -> Phase.Unsure
            else -> Phase.Failed(result)
        }
        end = End(question, became, newest != hash)
        if (!isStillAsked()) return true
        saidMs = nowMs()
        givenMs = saidMs
        phase = became
        return true
    }

    companion object {
        /** A thumb that was on its way to the question before must not meet the new one. */
        const val SETTLING_MS = 600L
        /** So long her screen may still show what was answered. */
        internal const val ON_HER_SCREEN_MS = 4_000L
        internal const val TRIES = 3
    }
}
