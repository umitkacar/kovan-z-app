package io.github.umitkacar.kovanz.contract

import org.json.JSONArray
import org.json.JSONObject

/** One session of the computer and its panes. */
data class Session(
    val id: String, val name: String, val panes: List<Pane>,
    /** KOVAN could not read this session now. [error] is its own word about it. */
    val isUnavailable: Boolean = false, val error: String? = null,
) {
    companion object {
        /** The answer to `GET /v2/agents`. */
        fun all(reply: Reply): List<Session> = reply.data.needList("sessions").map { session ->
            val name = session.needText("session")
            Session(session.text("id") ?: name, name, (session.present("panes") as? JSONArray)?.objects().orEmpty().map(::Pane),
                session.isTrue("unavailable"), session.text("error"))
        }
    }
}

/** A pane of the computer. An agent works in it when [agent] is not null. */
data class Pane(
    val id: String, val name: String, val agent: String?, val state: State, val detail: String?, val needsAttention: Boolean, val reach: Reach?,
    /** Number and name of her window, and what she says she works on. */
    val window: String? = null, val task: String? = null,
) {
    /** A state this app does not know is [UNKNOWN], never a good one. */
    enum class State { WORKING, BLOCKED, IDLE, DONE, DOWN, UNKNOWN }

    internal constructor(pane: JSONObject) : this(
        pane.needText("id"), pane.text("name") ?: pane.needText("id"), pane.text("agent"), word<State>(pane.text("state")) ?: State.UNKNOWN,
        pane.text("detail"), pane.isTrue("attention"),
        // A reach that cannot be read opens nothing; the pane still shows its state.
        (pane.present("reach") as? JSONObject)?.takeIf { it.text("pin") != null }?.let(::Reach),
        pane.text("window"), pane.text("task"),
    )
}

/** What a phone can do with an agent beside seeing her state. */
data class Reach(
    /** Null: the computer is not certain which program runs there. Then nothing is typed. */
    val agent: AgentId?,
    val hasTalk: Boolean,
    /** Null: typing is possible. */
    val refusal: Refusal.Why?,
    /** A question stands there, and a message now would answer it. True also when it could not be read. */
    val asks: Boolean,
    val question: Question?,
    /** The last lines of her screen while she waits, for a question that nobody could name. */
    val screen: List<String>,
    /** The turn in which she works now, to name it in a stop. Null: there is nothing to stop. */
    val turn: String? = null,
    /** The pane itself. It is known also when its program is not certain. */
    val pin: String? = agent?.pin,
    /** She can be ended from here. */
    val closes: Boolean = false,
    /** A word for what she does and since when. The phone gives it back and does not read it. */
    val moment: String? = null,
    /** A program that she has started runs behind her, also while she rests. */
    val runsBehind: Boolean = false,
    /** Where she works. */
    val folder: String? = null,
) {
    /** Keys can go to her terminal. A message needs more: see [asks]. */
    val canType: Boolean get() = refusal == null && agent != null

    internal constructor(reach: JSONObject) : this(
        reach.text("process")?.takeIf { it.isNotEmpty() }?.let { process -> reach.needText("pin").takeIf { it.isNotEmpty() }?.let { AgentId(it, process) } },
        reach.isTrue("talk"),
        // A refusal that cannot be read is still a refusal.
        reach.present("refusal")?.let { word<Refusal.Why>(it as? String) ?: Refusal.Why.UNKNOWN },
        // And a question that cannot be read is still a question: nobody writes a message over it.
        reach.present("question") != null,
        (reach.present("question") as? JSONObject)?.let { try { Question(it) } catch (e: NotTheContract) { null } },
        (reach.present("screen") as? JSONArray)?.let { lines -> (0 until lines.length()).mapNotNull { lines.opt(it) as? String } }.orEmpty(),
        reach.text("turn")?.takeIf { it.isNotEmpty() },
        reach.text("pin")?.takeIf { it.isNotEmpty() },
        reach.isTrue("closes"), reach.text("moment")?.takeIf { it.isNotEmpty() }, reach.isTrue("background"), reach.text("folder")?.takeIf { it.isNotEmpty() },
    )
}

/** A question an agent asks. An answer names its [hash], so it can never reach another question. */
data class Question(
    val hash: String,
    val title: String,
    /** Her own words about it. She can write anything over any command, so it is never the head of a question. */
    val detail: String?,
    val command: String?,
    /** The computer sent only the beginning of the command, or put something else in the place of signs that cannot be shown. */
    val isCut: Boolean,
    val isAltered: Boolean,
    /** False: only the terminal can answer. */
    val isAnswerable: Boolean,
    val choices: List<Choice>,
) {
    data class Choice(val n: Int, val label: String, val role: Role)

    /** A kind that this app does not know is [OTHER]: it could be a yes. */
    enum class Role { ALLOW, ALWAYS, DENY, OTHER }

    internal constructor(question: JSONObject) : this(
        question.needText("hash"), question.needText("title"), question.text("detail"), question.text("command"),
        // A command is whole and as she wrote it only when the computer says both.
        question.present("command") != null && question.opt("command_cut") != false,
        question.present("command") != null && question.opt("command_altered") != false,
        question.isTrue("answerable"),
        question.needList("choices").map { Choice(it.needNumber("n").also { n -> if (n !in 1..99) throw NotTheContract("n") }.toInt(), it.needText("label"), word<Role>(it.needText("role")) ?: Role.OTHER) },
    )
}
