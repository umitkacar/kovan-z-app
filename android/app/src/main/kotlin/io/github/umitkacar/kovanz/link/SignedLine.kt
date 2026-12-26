package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Purpose
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.RequestSigner
import io.github.umitkacar.kovanz.contract.TooLate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Signs each call, when it has its line: the one place for that, so here a tap that is too old ends, by [ticks], a clock that also goes on
 * while the phone sleeps. [device] is null only for the claim. When the two clocks differ, the computer's counts, for this line alone.
 */
class SignedLine(private val line: PinnedLine, fingerprint: String, device: String?, key: PhoneKey, private val phone: () -> Long = System::currentTimeMillis, purpose: Purpose = Purpose.ACTS, private val ticks: () -> Long = SystemClock::elapsedRealtime) {
    @Volatile private var ahead = 0L
    private val signer = RequestSigner(device, fingerprint, key, { phone() + ahead }, purpose = purpose)

    /**
     * A call that the computer refused for its time or its random word did nothing, so it goes out once more, signed anew.
     * "Repeated" can also mean that the first one had arrived before and was carried out. When the second one does not leave the phone
     * then, nobody may read that nothing was sent: that is no answer.
     */
    suspend fun send(call: Call): Answer {
        ThisVersion.check(call)
        val first = once(call)
        val refusal = if (first.status == 401) first.reply.refusal else null
        when (refusal?.kind) {
            Refusal.Kind.CLOCK -> ahead = (refusal.nowMs ?: return first) - phone()
            Refusal.Kind.REPEATED -> return try { once(call) }
            catch (e: NoSignature) { throw NoAnswer(NoAnswer.Why.LINE, e) }
            catch (e: TooLate) { throw NoAnswer(NoAnswer.Why.LINE, e) }
            catch (e: NoAnswer) { throw if (e.why == NoAnswer.Why.LINE) e else NoAnswer(NoAnswer.Why.LINE, e) }
            else -> return first
        }
        return once(call)
    }

    /**
     * Opens a terminal; [call] is one of [Call.terminal]. A clock that the computer refuses ends it as lost: the question whether
     * this phone is still on the list sets it right, and the next one opens.
     */
    suspend fun terminal(call: Call, ticks: () -> Long = SystemClock::elapsedRealtime): TerminalLink {
        ThisVersion.check(call)
        val began = ticks()
        val headers = withContext(Dispatchers.IO) { signer.headers(call) }
        return TerminalLine(headers.getValue("Kovan-Time").toLong() - began, ticks, ::isListed) { line.open(call, headers, it) }
    }

    private suspend fun isListed(): Boolean? = try {
        val answer = send(Call.agents())
        when { answer.status == 200 -> true; answer.reply.refusal?.kind == Refusal.Kind.UNAUTHORIZED -> false; else -> null }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private suspend fun once(call: Call): Answer {
        var isAsked = false
        return try {
            line.send(call) {
                if (call.tap?.isOver(ticks()) == true) throw TooLate()
                isAsked = true
                signer.headers(call)
            }
        } catch (e: NoAnswer) {
            // It had no line, so nobody has asked the key yet. One that is lost or refuses is said also when the computer is silent. This
            // signature goes nowhere, and it is never one under a tap.
            if (!isAsked) withContext(Dispatchers.IO) { signer.headers(if (call.tap == null) call else Call.agents()) }
            throw e
        }
    }
}
