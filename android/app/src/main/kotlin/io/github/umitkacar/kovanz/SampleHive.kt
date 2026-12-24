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

/** What the visitor answered to her question: which choice, and how many seconds after the start. */
data class SampleAnswer(val name: String, val n: Int, val atSeconds: Long)

data class SampleAgent(
    val name: String,
    val state: AgentState,
    val task: SampleText,
    val question: SampleText?,
    /** Work that ends by itself: after how many seconds, and how she is then. */
    val ends: End?,
    /** What follows on each answer to her question, by the number of the choice; the seconds count from the answer. */
    val outcomes: Map<Int, End> = emptyMap(),
) {
    data class End(val afterSeconds: Long, val state: AgentState, val task: SampleText)

    /** She as she is so many seconds after the start. */
    fun at(seconds: Long) = if (ends != null && seconds >= ends.afterSeconds) copy(state = ends.state, task = ends.task, ends = null) else this

    /** The same after the visitor's [answer]. An answer that her question does not have changes nothing. */
    fun at(seconds: Long, answer: SampleAnswer?): SampleAgent {
        val outcome = answer?.let { outcomes[it.n] }
        if (answer == null || outcome == null || seconds < answer.atSeconds) return at(seconds)
        val answered = copy(question = null, outcomes = emptyMap())
        return if (seconds < answer.atSeconds + outcome.afterSeconds) answered.copy(state = AgentState.WORKING) else answered.copy(state = outcome.state, task = outcome.task)
    }
}

/** The hive a person can look at before any computer is connected. The same file as in the iPhone app. */
class SampleHive private constructor(val computer: SampleText, private val agents: List<SampleAgent>) {
    fun at(seconds: Long, answers: List<SampleAnswer> = emptyList()): List<SampleAgent> = agents.map { agent -> agent.at(seconds, answers.firstOrNull { it.name == agent.name }) }

    fun nextChangeAfter(seconds: Long, answers: List<SampleAnswer> = emptyList()): Long? = agents.mapNotNull { agent ->
        val answer = answers.firstOrNull { it.name == agent.name }
        answer?.let { agent.outcomes[it.n]?.let { end -> it.atSeconds + end.afterSeconds } } ?: agent.ends?.afterSeconds
    }.filter { it > seconds }.minOrNull()

    companion object {
        const val FILE = "sample-hive.json"
        /** So long she works on an answer, as in the iPhone app. */
        const val THINKING_SECONDS = 3L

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
            outcomes = json.optJSONObject("question")?.let(::outcomes).orEmpty().mapValues { (_, then) ->
                SampleAgent.End(THINKING_SECONDS, AgentState.of(then.getString("state")), SampleText.of(then.getJSONObject("task")))
            },
        )

        /** What the file writes for each choice. A choice that points to another one leads one step on: a file that points in a circle ends here. */
        internal fun outcomes(question: JSONObject): Map<Int, JSONObject> {
            val choices = question.getJSONArray("choices").let { all -> List(all.length(), all::getJSONObject) }
            val then = choices.associate { it.getInt("n") to it.getJSONObject("then") }
            return then.mapNotNull { (n, one) -> (if (one.has("same_as")) then[one.getInt("same_as")] else one)?.takeUnless { it.has("same_as") }?.let { n to it } }.toMap()
        }
    }
}
