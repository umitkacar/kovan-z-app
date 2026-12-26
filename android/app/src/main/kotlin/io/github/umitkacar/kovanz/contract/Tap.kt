package io.github.umitkacar.kovanz.contract

/**
 * When the person tapped, by a clock that also goes on while the phone sleeps (SystemClock.elapsedRealtime). A yes holds for the moment in
 * which it was given: half a minute later nothing is signed for it any more, neither at a further try nor over another address.
 */
data class Tap(val atMs: Long) {
    /** Also of a tap that is still to come: then the two moments are not of one clock. */
    fun isOver(nowMs: Long): Boolean = nowMs - atMs !in 0 until COUNTS_MS

    companion object {
        /** So long a phone asks again with the same id (contract, the part on what is too late). */
        const val COUNTS_MS = 30_000L
    }
}

/** The tap was too old before this call was signed, so the call has not left the phone. */
class TooLate : Exception()
