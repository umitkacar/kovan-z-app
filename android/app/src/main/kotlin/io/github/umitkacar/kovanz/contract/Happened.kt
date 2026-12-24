package io.github.umitkacar.kovanz.contract

import org.json.JSONObject

/**
 * What the agents did while the person did not look: one row for each, the latest first. Names and times, and no word of a talk, a
 * question or a task.
 */
data class Happened(
    val rows: List<Row>,
    /** A place in the computer's book. The phone gives it back as it is and reads nothing in it. */ val cursor: String,
    /** From when on it tells. */ val sinceMs: Long,
    /** False: something may be missing. What is told is true all the same. */ val isComplete: Boolean,
    /** Older ones were left out. */ val hasMore: Boolean,
    /** When the computer gave this answer, by its own clock. */ val atMs: Long,
) {
    data class Row(
        val name: String,
        /** This very program. Another one in the same place later is another row. */ val agent: AgentId,
        /** How often a turn of hers was over, however it came to its end, and when the last time. */ val finished: Int, val finishedMs: Long?,
        val asked: Int, val askedMs: Long?,
        val beganMs: Long?, val endedMs: Long?,
    )

    companion object {
        /** The answer to `GET /v2/happened`. */
        fun of(reply: Reply): Happened = reply.data.let { data ->
            Happened(data.needList("agents").map(::row), data.needText("cursor"), data.needNumber("since_ms"), data.yesOrNo("complete"), data.yesOrNo("more"), reply.body.needNumber("captured_ms"))
        }

        private fun row(row: JSONObject) = Row(
            TalkText.cleanLine(row.needText("name")), AgentId(row.needText("pin"), row.needText("process")),
            row.times("finished"), row.moment("finished_ms"), row.times("asked"), row.moment("asked_ms"), row.moment("began_ms"), row.moment("ended_ms"),
        )

        private fun JSONObject.yesOrNo(name: String) = opt(name) as? Boolean ?: throw NotTheContract(name)
        private fun JSONObject.times(name: String) = needNumber(name).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        /** Null: not in this time. */
        private fun JSONObject.moment(name: String) = if (present(name) == null) null else needNumber(name)
    }
}
