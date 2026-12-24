package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.link.Offer.Companion.atMost
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The computer did not take the phone. */
class NotPaired(val why: Why) : Exception(why.name) {
    enum class Why {
        /** The person said no, or the code is wrong, used or too old. A new code is needed. */
        REFUSED,
        /** The right computer, but its KOVAN does not know this way of pairing yet. */
        OLD_COMPUTER,
        /** Nobody at the computer answered in time. */
        NOBODY,
    }
}

/** So many times more in a row a broken line is tried while the person decides. */
private const val MORE = 3

/**
 * Pairs the phone with one computer: a new key, the claim signed with it, and then the word of the person at the
 * computer. Only after that word is anything kept, and only then does an older pairing with the same computer end.
 */
class Pairer(
    private val keys: Keys,
    private val store: PairedPlace,
    private val every: Duration = 1.seconds,
    private val patience: Duration = 5.minutes,
    /** So long the claim waits for a network, for example while the phone still joins the Wi-Fi. */
    private val network: Duration = 1.minutes,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** [onCode] brings the six digits for the person to compare, [onNoNetwork] comes once when the claim has to wait. */
    suspend fun pair(offer: Offer, deviceName: String, onNoNetwork: () -> Unit = {}, onCode: (String) -> Unit): PairedComputer {
        val name = withContext(Dispatchers.IO) { keys.make() }
        var stands = false
        try {
            val line = PinnedLine(offer.address, offer.fingerprint)
            val claim = claim(offer, deviceName, line, withContext(Dispatchers.IO) { keys.open(name) }, onNoNetwork)
            onCode(claim.confirmCode)
            val paired = answer(offer, claim, line)
            val computer = PairedComputer(listOf(offer.address), offer.fingerprint, paired.deviceId, paired.computer?.atMost(64)?.ifEmpty { null } ?: offer.name ?: offer.address.host, name)
            withContext(NonCancellable + Dispatchers.IO) {
                store.write(computer)
                stands = true
                // An old key that cannot be taken away does the new pairing no harm.
                runCatching { store.keys()?.let { keys.forgetAllBut(it + name) } }
            }
            return computer
        } catch (e: Throwable) {
            // Whoever leaves while it is written down is paired: then the key belongs to it.
            if (!stands) withContext(NonCancellable + Dispatchers.IO) { runCatching { keys.forget(name) } }
            throw e
        }
    }

    private suspend fun claim(offer: Offer, deviceName: String, line: PinnedLine, key: PhoneKey, onNoNetwork: () -> Unit): Reply.Claim {
        val signed = SignedLine(line, offer.fingerprint, null, key, clock)
        val call = Call.claim(offer.code, deviceName, key.publicKey)
        val end = TimeSource.Monotonic.markNow() + network
        var told = false
        while (true) {
            try { return read(signed.send(call)).claim } catch (e: NoAnswer) {
                if (e.why != NoAnswer.Why.NOT_SENT || (end - every).hasPassedNow()) throw e
            }
            if (!told) onNoNetwork()
            told = true
            delay(every)
        }
    }

    private suspend fun answer(offer: Offer, claim: Reply.Claim, line: PinnedLine): Reply.Paired {
        val call = Call.poll(offer.code, claim.secret)
        val end = TimeSource.Monotonic.markNow() + patience
        var broken = 0
        var last: NoAnswer? = null
        // On the way to the computer the phone changes its network or goes dark. Asking again is harmless: the claim is this
        // phone's own, and after a yes that was lost the computer refuses it; it never takes a second phone.
        while (end.hasNotPassedNow()) {
            try {
                read(line.send(call)).paired?.let { return it }
                broken = 0
                last = null
            } catch (e: NoAnswer) {
                when (e.why) {
                    NoAnswer.Why.NOT_SENT -> Unit
                    NoAnswer.Why.LINE -> if (++broken > MORE) throw e
                    NoAnswer.Why.WRONG_COMPUTER -> throw e
                }
                last = e
            }
            delay(every)
        }
        throw last ?: NotPaired(NotPaired.Why.NOBODY)
    }

    private fun read(answer: Answer): Reply {
        if (answer.status == 404) throw NotPaired(NotPaired.Why.OLD_COMPUTER)
        val reply = answer.reply
        val refusal = reply.refusal ?: return reply
        throw if (refusal.kind == Refusal.Kind.PAIRING_REFUSED) NotPaired(NotPaired.Why.REFUSED) else Refused(refusal)
    }
}
