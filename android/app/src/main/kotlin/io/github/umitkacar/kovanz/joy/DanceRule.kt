package io.github.umitkacar.kovanz.joy

/**
 * When the bees dance: an agent has finished (DanceRule of the iPhone app). A dance covers the screen for three seconds, so it
 * is rare: never while an agent waits for the person, never while the person types or listens, and once for all that finish
 * close together. The times are milliseconds of one clock.
 */
class DanceRule {
    private var lastMs: Long? = null

    /**
     * [isFinished]: the news of this reading is that an agent has finished, and not that one needs the person.
     * [waiting]: how many agents wait for the person now. [isBusy]: the person types, or an answer is read aloud.
     */
    fun starts(isFinished: Boolean, waiting: Int, isBusy: Boolean, nowMs: Long): Boolean {
        if (!isFinished || !isFree(waiting, isBusy) || lastMs.isWithin(REST_MS, nowMs)) return false
        lastMs = nowMs
        return true
    }

    companion object {
        /** After a dance began, whoever finishes within this time gets the short sound only. */
        const val REST_MS = 20_000L

        /**
         * Also while the film runs. A question that comes must be seen at once: nothing may lie over it, and no tap that was
         * meant for the film may reach its buttons.
         */
        fun isFree(waiting: Int, isBusy: Boolean) = waiting == 0 && !isBusy
    }
}

/** When a flight is heard: a hive with many agents always moves, and a buzz for each would be noise. */
class BuzzRule {
    private var lastMs: Long? = null

    fun sounds(nowMs: Long): Boolean {
        if (lastMs.isWithin(REST_MS, nowMs)) return false
        lastMs = nowMs
        return true
    }

    companion object { const val REST_MS = 6_000L }
}

/** False also when the clock was set back: a time that is still to come holds nobody up. */
private fun Long?.isWithin(restMs: Long, nowMs: Long) = this != null && nowMs - this in 0 until restMs
