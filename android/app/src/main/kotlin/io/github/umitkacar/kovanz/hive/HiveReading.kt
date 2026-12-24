package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Session

/** What is known of the computer's agents, and whether it is of now. A computer that does not answer changes only the [link]: the last reading stays. */
data class HiveReading(
    val sessions: List<Session> = emptyList(),
    val link: Link = Link.STARTING,
    /** When the computer last answered. Null: never. */
    val readAtMs: Long? = null,
    /** When this reading was asked for, on the clock that only goes on. What the computer said later than that is not in it. */
    val beganMs: Long? = null,
    /** Null: the computer sent none that can be read. */
    val inbox: Inbox? = null,
) {
    enum class Link { STARTING, LIVE, UNREACHABLE, /** The computer has taken this phone off its list. */ OFF }

    fun read(sessions: List<Session>, atMs: Long, beganMs: Long? = null, inbox: Inbox? = null) = HiveReading(sessions, Link.LIVE, atMs, beganMs, inbox)
    fun lost() = copy(link = Link.UNREACHABLE)
    /** Nothing of its hive is shown any more. */
    fun off() = HiveReading(link = Link.OFF)
}
