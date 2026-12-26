package io.github.umitkacar.kovanz.link

import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply

/**
 * Why the paired computer gave no reading, in the words of the check of the connection, where a person can do something about it.
 * Null: the page itself says what came, or that the computer is out of reach. The pairing is whole, so nothing here says that it failed.
 */
internal fun silence(e: Exception): Notice? = when {
    e is NoSignature -> sentence(e)
    e !is Refused -> null
    e.refusal.kind == Refusal.Kind.KOVAN_FAILED -> Notice(R.string.check_kovan_off)
    e.refusal.kind == Refusal.Kind.CLOCK -> Notice(R.string.check_clock)
    else -> null
}

/** What came in the place of a reading. Null: nobody has answered. An error is never said as silence. */
internal fun fault(e: Exception): Notice? = when {
    e is NotTheContract -> Notice(R.string.unexpected_reply, e.message)
    e is Refused -> silence(e) ?: when (e.refusal.kind) {
        Refusal.Kind.UNAUTHORIZED -> Notice(R.string.phone_not_known_now)
        Refusal.Kind.NOT_FOUND -> Notice(R.string.server_does_not_offer)
        // It has said so itself, and every page that shows this asks again.
        Refusal.Kind.BUSY -> Notice(R.string.computer_is_busy)
        Refusal.Kind.UNKNOWN -> Notice(R.string.server_error, "${e.status}")
        else -> Notice(R.string.server_error, "${e.status}: ${e.refusal.kind.name.lowercase().replace('_', ' ')}")
    }
    else -> silence(e)
}

/** What stood in the way of a pairing, or of a signature. */
internal fun sentence(e: Exception): Notice? = when (e) {
    is Offer.Invalid -> Notice(R.string.not_a_pairing_code, e.fault.name.lowercase().replace('_', ' '))
    is NotPaired -> Notice(if (e.why == NotPaired.Why.OLD_COMPUTER) R.string.computer_too_old else R.string.not_paired)
    is NoAnswer -> Notice(R.string.no_answer)
    is NoSignature -> e.why.sentence?.let { Notice(it) }
    is Refused -> Notice(R.string.pairing_failed, e.refusal.kind.name.lowercase())
    is NotTheContract -> Notice(R.string.pairing_failed, e.message)
    else -> Notice(R.string.pairing_failed, e.javaClass.simpleName)
}

/** What the person can do about it, for something that they have to try once more. */
@get:StringRes internal val NoSignature.Why.sentence: Int? get() = when (this) {
    NoSignature.Why.NO_SCREEN_LOCK -> R.string.needs_screen_lock
    NoSignature.Why.NOT_RELEASED -> R.string.unlock_once
    NoSignature.Why.LOST -> R.string.key_lost
    NoSignature.Why.FAILED -> R.string.could_not_sign
    // Nobody looks, so nobody is told.
    NoSignature.Why.AWAY -> null
}

/**
 * The same for something that the phone tries again by itself. Whoever reads it holds a phone that is open: a locked one is [NoSignature.Why.AWAY].
 * Nobody is told to unpair, here or above: that takes a message along that still waits.
 */
@get:StringRes internal val NoSignature.Why.sentenceMeanwhile: Int? get() = when (this) {
    NoSignature.Why.NOT_RELEASED, NoSignature.Why.FAILED -> R.string.cannot_sign_now
    else -> sentence
}

/** The same for a no that came as an answer. */
internal fun fault(reply: Reply): Notice? = reply.refusal?.let { fault(Refused(it, reply.status)) }
