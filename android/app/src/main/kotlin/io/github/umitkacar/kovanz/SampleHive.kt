package io.github.umitkacar.kovanz

import org.json.JSONObject

/** How an agent is, by the names the computer uses for it. */
enum class AgentState(val id: String) {
    WORKING("working"), NEEDS_YOU("blocked"), DONE("done"), STANDBY("idle");

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id } ?: error("no state $id")
    }
}

/** A text in both languages. A missing one fails the reading, so it can never reach the screen. */
data class SampleText(val en: String, val tr: String) {
    operator fun get(language: String) = if (language == "tr") tr else en

    companion object {
        fun of(json: JSONObject) = SampleText(json.getString("en"), json.getString("tr"))
    }
}

data class SampleAgent(
    val name: String,
    val state: AgentState,
    val task: SampleText,
    val question: SampleText?,
    /** Work that ends by itself: after how many seconds, and how she is then. */
    val ends: End?,
) {
    data class End(val afterSeconds: Long, val state: AgentState, val task: SampleText)

    /** She as she is so many seconds after the start. */
    fun at(seconds: Long) = if (ends != null && seconds >= ends.afterSeconds) copy(state = ends.state, task = ends.task, ends = null) else this
}

/** The hive a person can look at before any computer is connected. The same file as in the iPhone app. */
class SampleHive private constructor(val computer: SampleText, private val agents: List<SampleAgent>) {
    fun at(seconds: Long): List<SampleAgent> = agents.map { it.at(seconds) }

    fun nextChangeAfter(seconds: Long): Long? = agents.mapNotNull { it.ends?.afterSeconds }.filter { it > seconds }.minOrNull()

    companion object {
        const val FILE = "sample-hive.json"

        fun read(text: String): SampleHive {
            val json = JSONObject(text)
            check(json.getInt("version") == 1) { "a sample hive of another version" }
            val rows = json.getJSONArray("agents")
            return SampleHive(SampleText.of(json.getJSONObject("computer")), List(rows.length()) { agent(rows.getJSONObject(it)) })
        }

        private fun agent(json: JSONObject) = SampleAgent(
            name = json.getString("name"),
            state = AgentState.of(json.getString("state")),
            task = SampleText.of(json.getJSONObject("task")),
            question = json.optJSONObject("question")?.let { SampleText.of(it.getJSONObject("title")) },
            ends = json.optJSONObject("finishes")?.let {
                SampleAgent.End(it.getLong("after_s"), AgentState.of(it.getString("state")), SampleText.of(it.getJSONObject("task")))
            },
        )
    }
}
