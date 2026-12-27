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
    /** She rests and a program that she has started runs on, a server for example. KOVAN calls that "working", and only its `work_mode` says it. */
    val isBackground: Boolean = false,
) {
    /** Her last turn ended in an error, and nobody has done anything about it since. KOVAN calls that "unknown", and only its [detail] says it, as in its inbox. */
    val hasFailed: Boolean get() = state == State.UNKNOWN && detail == "last_turn_failed"
    /** Words stand in her input box that nobody has sent, perhaps for hours. KOVAN calls that "unknown" too, though it has read her: she rests. */
    val holdsDraft: Boolean get() = state == State.UNKNOWN && detail == "composer_has_text"

    /** A state this app does not know is [UNKNOWN], never a good one. */
    enum class State { WORKING, BLOCKED, IDLE, DONE, DOWN, UNKNOWN }

    // A reach that cannot be read opens nothing; the pane still shows its state.
    internal constructor(pane: JSONObject) : this(pane, (pane.present("reach") as? JSONObject)?.takeIf { it.text("pin") != null }?.let(::Reach))

    private constructor(pane: JSONObject, reach: Reach?) : this(
        pane.needText("id"), pane.text("name") ?: pane.needText("id"), pane.text("agent"),
        when {
            // Whoever has a question waits. KOVAN calls her "working" until it has read it on her screen, and that can take as long as the question stands.
            reach?.asks == true -> State.BLOCKED
            restsBefore(pane) -> State.IDLE
            else -> word<State>(pane.text("state")) ?: State.UNKNOWN
        },
        pane.text("detail"), pane.isTrue("attention"), reach, pane.text("window"), pane.text("task"), restsBefore(pane),
    )

    private companion object {
        /** This one word alone. Without a word, with "waiting" (helpers work for her) and with one of tomorrow it is her work. */
        fun restsBefore(pane: JSONObject) = pane.text("state") == "working" && pane.text("work_mode") == "background"
    }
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
    /** Null: the computer cannot tell, or is an older one. */
    val project: ProjectWord? = null,
    /** When she had her last word, by the clock of the computer. Null: she is not done, or the computer cannot tell. */
    val doneMs: Long? = null,
    /** She works, and the computer can hand her a message in the middle of it. Only a true says so. */
    val takesNow: Boolean = false,
    /** While she is not free the computer keeps a message for her. Only a true says so, and an older computer is never asked. */
    val keeps: Boolean = false,
    /** She works and takes none, and only her version of Claude Code stands in the way. Null: it does not, or the computer says nothing that this app knows. */
    val notNow: NotNow? = null,
) {
    /** What her version has to do with it: nobody has tried the key with it, it did nothing on this computer, or the owner has keys of their own for it. */
    enum class NotNow { UNTRIED, FAILS, OWN_KEYS }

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
        (reach.present("project") as? JSONObject)?.let { ProjectWord.of(it) },
        reach.number("done_ms"), reach.isTrue("now"), reach.isTrue("keeps"), word<NotNow>(reach.text("now_why")),
    )
}

/**
 * In which project an agent works, as the computer says it: a word made out of the address of its remote, which leads nobody back to
 * the address. Two computers with the same word have the same project.
 */
data class ProjectWord(
    val same: String,
    /** Null: none is checked out. */
    val branch: String? = null,
    /** Something is not committed. Null: the computer cannot tell. */
    val isOpen: Boolean? = null,
) {
    companion object {
        private val shape = Regex("[A-Za-z0-9_-]{22}")

        /** Null: what stands there is no word of a project. Nothing is said then, and she herself is shown as always. */
        internal fun of(project: JSONObject): ProjectWord? = project.text("same")?.takeIf(shape::matches)?.let { same ->
            ProjectWord(same, TalkText.cleanLine(project.text("branch")).takeIf { it.isNotBlank() }, project.opt("open") as? Boolean)
        }
    }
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
    /** Words of the command that read as something else than they are. They are named and forbid nothing. */
    val lookAlikes: LookAlikes = LookAlikes.NONE,
    /** What she wants to use, as she calls it. Null: the computer does not say it. */
    val tool: String? = null,
    /** The computer says that it is no wish to run something: a plan, or a question of her own. One that says nothing of the kind means a command. */
    private val isSaidToBeWords: Boolean = false,
    /** What the computer itself says among her words. An older one names nothing. */
    val ownWords: List<OwnWord> = emptyList(),
    /** The name of a session is all that keeps the computer from offering a yes: with another name it does. */
    val isBlockedByAName: Boolean = false,
) {
    /** Nothing of [command] runs, it is there to be read. What can be allowed is never words: the letters of a command warn a person before a yes. */
    val isWords: Boolean get() = isSaidToBeWords && choices.all { it.role == Role.DENY }

    data class Choice(val n: Int, val label: String, val role: Role)

    /** [text] stands at the end of this [line] of the command, counted from 0. */
    data class OwnWord(val code: String, val line: Int, val text: String)

    /** A kind that this app does not know is [OTHER]: it could be a yes. */
    enum class Role { ALLOW, ALWAYS, DENY, OTHER }

    internal constructor(question: JSONObject) : this(
        question.needText("hash"), question.needText("title"), question.text("detail"), question.text("command"),
        // A command is whole and as she wrote it only when the computer says both.
        question.present("command") != null && question.opt("command_cut") != false,
        question.present("command") != null && question.opt("command_altered") != false,
        question.isTrue("answerable"),
        question.needList("choices").map { Choice(it.needNumber("n").also { n -> if (n !in 1..99) throw NotTheContract("n") }.toInt(), it.needText("label"), word<Role>(it.needText("role")) ?: Role.OTHER) },
        LookAlikes.of(question),
        question.text("tool")?.let(TalkText::cleanLine)?.takeIf { it.isNotBlank() },
        question.text("kind").let { !it.isNullOrEmpty() && it != "permission" },
        // They only say something in another language. One that cannot be read takes no question away.
        question.optJSONArray("own_words")?.let { all -> (0 until all.length()).mapNotNull { all.optJSONObject(it) } }.orEmpty().mapNotNull { one ->
            val line = one.number("line")?.takeIf { it in 0..Int.MAX_VALUE } ?: return@mapNotNull null
            OwnWord(one.text("code") ?: return@mapNotNull null, line.toInt(), one.text("text") ?: return@mapNotNull null)
        },
        question.text("altered_by") == "session_name",
    )
}
