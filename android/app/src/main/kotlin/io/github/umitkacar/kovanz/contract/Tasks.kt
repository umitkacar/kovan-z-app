package io.github.umitkacar.kovanz.contract

import org.json.JSONArray
import org.json.JSONObject

/** A folder on the computer in which agents work or have worked. The phone knows its [id] and never sends a path. */
data class Project(
    val id: String, val name: String,
    /** Where it lies, as a person writes it: `~/work/garden`. */
    val place: String?,
    val agents: Int, val lastMs: Long?,
    /** Whether a new agent asks here before she acts. Null: the computer cannot tell. */
    val asks: Boolean?,
) {
    companion object {
        /** The answer to `GET /v2/projects`. */
        fun all(reply: Reply): List<Project> = reply.data.needList("projects").map {
            Project(it.needText("id"), it.needText("name"), it.text("where"), it.count("agents"), it.number("last_ms"), it.opt("asks") as? Boolean)
        }
    }
}

/** One text for an agent. The computer reads the [state] from what she really does; nobody sets it by hand. */
data class Task(
    val id: String, val project: String, val text: String, val state: State, val why: Why?, val agent: Agent?,
    val madeMs: Long, val sinceMs: Long, val result: String?, val isResultCut: Boolean, /** What went with it, by name. */ val files: List<TalkFile> = emptyList(),
    /** Whether she got the text. Null: an older computer does not say it. */ val isTyped: Boolean? = null,
    /** Whether this phone has given it. Null: an older computer does not say it. */ val isMine: Boolean? = null,
) {
    /** [UNKNOWN] is what the computer itself calls so. A word this app does not know is [OTHER], never a good one. */
    enum class State { WAITING, WORKING, NEEDS_YOU, DONE, UNKNOWN, OTHER }

    /** Why it waits (up to [FULL]), or why nobody knows what became of it. */
    enum class Why { BUSY, DRAFT, STARTING, TRUST, FULL, ENDED, /** Her conversation was begun anew, before or after she got it: [isTyped]. */ CLEARED, LATE, UNCERTAIN, REFUSED, NO_FILE, OTHER }

    data class Agent(val name: String, val id: AgentId?) {
        companion object {
            /** The answer to a new agent. Null: she runs, and the computer cannot name her yet. */
            fun begun(reply: Reply): Agent? = reply.good().let { body ->
                if (body.present("agent") == null) null else body.needObject("agent").let { Agent(it.needText("name"), AgentId(it.needText("pin"), it.needText("process"))) }
            }
        }
    }

    /** Nobody has begun it. */
    val canBeDropped: Boolean get() = state == State.WAITING

    /** It is over. A state of tomorrow is not, whatever reason stands beside it. */
    val canBeForgotten: Boolean get() = state == State.DONE || state == State.UNKNOWN

    companion object {
        /** The answer to `GET /v2/tasks`, newest first. */
        fun all(reply: Reply): List<Task> = reply.data.needList("tasks").map(::read)

        /** The answer to a new task. */
        fun given(reply: Reply): Task = read(reply.good().needObject("task"))

        private fun read(task: JSONObject) = Task(
            task.needText("id"), task.needText("project"), task.needText("text"), word<State>(task.text("state")) ?: State.OTHER,
            task.present("why")?.let { word<Why>(it as? String) ?: Why.OTHER },
            (task.present("agent") as? JSONObject)?.let { she ->
                val pin = she.text("pin")
                val process = she.text("process")
                Agent(she.needText("name"), if (pin != null && process != null) AgentId(pin, process) else null)
            },
            task.needNumber("made_ms"), task.number("since_ms") ?: task.needNumber("made_ms"), task.text("result"), task.isTrue("result_cut"),
            (task.present("files") as? JSONArray)?.let(TalkFile::all).orEmpty(), task.opt("typed") as? Boolean, task.opt("mine") as? Boolean,
        )
    }
}
