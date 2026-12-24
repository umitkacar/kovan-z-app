package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Purpose
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.RequestSigner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Signs each call. [device] is null only for the claim. When the two clocks differ, the computer's counts, for this line alone. */
class SignedLine(private val line: PinnedLine, fingerprint: String, device: String?, key: PhoneKey, private val phone: () -> Long = System::currentTimeMillis, purpose: Purpose = Purpose.ACTS) {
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

    private suspend fun once(call: Call) = line.send(call, withContext(Dispatchers.IO) { signer.headers(call) })
}
