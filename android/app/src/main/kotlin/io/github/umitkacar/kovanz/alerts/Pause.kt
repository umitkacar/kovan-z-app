package io.github.umitkacar.kovanz.alerts

/**
 * How close two sounds may come. A new one who waits is worth a sound, but one whose question changes all the time counts as new every few
 * seconds, and a phone that rings all day gets switched off. So after a sound there is none for a minute, and each one that comes close
 * behind another makes the next wait twice as long. When nobody has waited for a whole minute, it is over: the person was there, at the
 * computer perhaps.
 */
internal class Pause(private val ticks: () -> Long) {
    private var rangMs: Long? = null
    private var lastsMs = LEAST_MS
    /** Since when nobody waits. */
    private var emptyMs: Long? = null

    /** Null: it may ring now. */
    fun leftMs(): Long? = rangMs?.let { it + lastsMs - ticks() }?.takeIf { it > 0 }

    fun rang() {
        val now = ticks()
        val isClose = rangMs?.let { now - it < 2 * lastsMs } == true
        lastsMs = if (isClose) minOf(2 * lastsMs, LONGEST_MS) else LEAST_MS
        rangMs = now
    }

    /** The person is there. */
    fun ends() { rangMs = null }

    fun nobodyWaits() { if (emptyMs == null) emptyMs = ticks() }
    fun somebodyWaits() {
        if (emptyMs?.let { ticks() - it >= LEAST_MS } == true) ends()
        emptyMs = null
    }

    companion object {
        const val LEAST_MS = 60_000L
        const val LONGEST_MS = 8 * 60_000L
    }
}
