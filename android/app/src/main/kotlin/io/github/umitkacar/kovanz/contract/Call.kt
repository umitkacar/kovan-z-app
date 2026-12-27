package io.github.umitkacar.kovanz.contract

import org.json.JSONArray
import org.json.JSONObject

/** Which agent: the computer's name of the pane and the program that runs in it. The phone sends both back unread. */
data class AgentId(val pin: String, val process: String)

/** One call of contract version 2, exactly as it goes over the wire. What is sent must be what was signed. */
class Call private constructor(
    val method: String, val path: String, val query: String, val body: ByteArray,
    /** The tap without which this call may not go. Null: it can go at any time. */ val tap: Tap? = null,
) {
    /** What stands after the address of the computer. */
    val target: String get() = if (query.isEmpty()) path else "$path?$query"

    /** The body is the file itself. Its SHA-256 goes along in a header: the computer checks the signature before it reads. */
    val isFile: Boolean get() = method == "POST" && path == FILE
    /** The answer takes its time: a file over a slow line, there or here, or a computer that calls another one, for which it has twelve seconds. */
    val isLong: Boolean get() = isFile || bringsFile || path == INTRODUCE

    /** The answer is a file itself, and no words about one. */
    val bringsFile: Boolean get() = method == "GET" && path == GIVEN

    /** It waits for news, and is signed by the key that can do nothing else. */
    val listens: Boolean get() = method == "GET" && path == LISTEN

    /** A stop, or a no to a question. It goes before all others, and it is never too late: whoever says it wants her to do nothing more. */
    val holdsBack: Boolean get() = path == STOP || path == ANSWER && tap == null

    companion object {
        private const val STOP = "/v2/stop"
        private const val ANSWER = "/v2/answer"
        private const val FILE = "/v2/file"
        private const val INTRODUCE = "/v2/machines/introduce"
        private const val GIVEN = "/v2/given"
        private const val LISTEN = "/v2/listen"

        /** [state]: the word of the last answer ([Reply.state]). When it still holds, the computer says no more than that. */
        fun agents(state: String? = null) = if (state == null) get("/v2/agents") else get("/v2/agents", "state" to state)

        fun talk(agent: AgentId) = get("/v2/talk", *agent.pairs())
        fun talkAfter(agent: AgentId, cursor: String) = get("/v2/talk", "after" to cursor, *agent.pairs())
        fun talkBefore(agent: AgentId, item: String) = get("/v2/talk", "before" to item, *agent.pairs())

        /** In the size of the pane, so nothing on the computer moves. [asShell]: the computer said that this is a plain shell
         *  ([TerminalWord.Open.isShell]). It opens it again then, whoever stands in front now. */
        fun terminal(agent: AgentId, asShell: Boolean = false) = get("/v2/terminal", *agent.pairs(), *shell(asShell))
        fun terminal(agent: AgentId, columns: Int, rows: Int, asShell: Boolean = false) = get(
            "/v2/terminal", "columns" to columns.coerceIn(20, 500).toString(), *agent.pairs(), "rows" to rows.coerceIn(5, 300).toString(), *shell(asShell),
        )
        private fun shell(isOne: Boolean) = if (isOne) arrayOf("shell" to "1") else emptyArray()

        /** What stood in her terminal. An older computer does not know the call. */
        fun lines(agent: AgentId) = get("/v2/lines", *agent.pairs())

        /** What a person can write to her with a "/" in front. An older computer does not know the call. */
        fun commands(agent: AgentId) = get("/v2/commands", *agent.pairs())

        /** What is not committed in the folder in which she works. An older computer does not know the call. */
        fun changes(agent: AgentId) = get("/v2/changes", *agent.pairs())
        /** The lines of one [file], by the id that the list gave it. */
        fun change(agent: AgentId, file: String) = get("/v2/change", *agent.pairs(), "id" to file)

        /**
         * The same [id] never types twice. [files] are ids of files that the computer has already; it takes [FileLimits.withWords] at most.
         * [now]: the tap for the middle of her work, only where [Reach.takesNow] says so. An older computer hears what it has always heard.
         * [keep]: the computer may keep it for her, only where [Reach.keeps] says so.
         */
        fun say(agent: AgentId, id: String, text: String, files: List<String> = emptyList(), now: Tap? = null, keep: Keep? = null): Call {
            val words = mutableListOf<Pair<String, Any>>("id" to id, "pin" to agent.pin, "process" to agent.process, "text" to text)
            if (files.isNotEmpty()) words += "files" to JSONArray(files)
            if (now != null) words += "now" to true
            if (keep != null) words += "keep" to JSONObject().put("line", keep.line).put("seen_ms", keep.seenMs).apply { if (keep.always) put("always", true); keep.talk?.let { put("talk", it) }; keep.oldMs?.let { put("old_ms", it) } }
            return post("/v2/say", *words.toTypedArray(), tap = now)
        }

        /** What this phone has given and what waits there or came back, for all agents. An older computer does not know the call. */
        fun kept() = get("/v2/kept")

        /** Takes back one that waits, or takes away the word that it came back. */
        fun dropSaid(id: String) = post("/v2/say/drop", "id" to id)

        /** What this computer takes. An older one does not know the call. */
        fun fileLimits() = get(FILE)

        /** The same [id] with the same bytes is the same file. */
        fun file(id: String, name: String, bytes: ByteArray) = Call("POST", FILE, query("id" to id, "name" to name), bytes)

        /** Takes back a file that no message has used. */
        fun forgetFile(id: String) = post("$FILE/forget", "id" to id)

        /** The copy of a file that an agent has given, whole. */
        fun given(id: String) = get(GIVEN, "id" to id)

        /** Takes that copy out of the talk. Her own file stays. */
        fun forgetGiven(id: String) = post("$GIVEN/forget", "id" to id)

        /** [hash] names the question that the person read, [n] the choice. The same [id] counts only once. [tap] is null for a no alone. */
        fun answer(agent: AgentId, id: String, hash: String, n: Int, tap: Tap?) =
            post(ANSWER, "hash" to hash, "id" to id, "n" to n, "pin" to agent.pin, "process" to agent.process, tap = tap)

        /** One Esc for the [turn] that the person saw, and for no later one. The same [id] presses nothing a second time. */
        fun stop(agent: AgentId, id: String, turn: String) =
            post(STOP, "id" to id, "pin" to agent.pin, "process" to agent.process, "turn" to turn)

        /** Claude Code starts in the folder of this [project]. The same [id] never starts a second one. */
        fun begin(id: String, project: String, tap: Tap) = post("/v2/agents/new", "id" to id, "project" to project, tap = tap)

        /** Her program is asked to end. [moment] is the [Reach.moment] that the person saw. The same [id] counts only once. */
        fun close(agent: AgentId, id: String, moment: String, tap: Tap) =
            post("/v2/agents/close", "id" to id, "moment" to moment, "pin" to agent.pin, "process" to agent.process, tap = tap)

        /** The computers that this one can introduce. An older one does not know the call. */
        fun machines() = get("/v2/machines")
        /** Brings the phone to the one of this [name]. The same [id] gets the same answer for a minute, and never a second code. */
        fun introduce(id: String, name: String) = post(INTRODUCE, "id" to id, "name" to name)

        /** What the computer can say about itself. Only when the person asks. An older one does not know the call. */
        fun check() = get("/v2/check")

        /** What the agents did since the place [after], which the computer gave with an answer before. Null: the last 24 hours. An older one does not know the call. */
        fun happened(after: String? = null) = if (after == null) get("/v2/happened") else get("/v2/happened", "after" to after)

        /** The two lists that the owner names for this phone. An older computer does not know the calls, and one without such a list, or for another phone, says the same. */
        fun board() = get("/v2/board")
        /** The newest messages, those behind the place [after], or those before the message [before]. */
        fun feed(after: String? = null, before: String? = null) = get("/v2/feed", *listOfNotNull(after?.let { "after" to it }, before?.let { "before" to it }).toTypedArray())

        /** [key]: the public half of the key that listens. A new one takes the place of the old one. An older host does not know the call. */
        fun listenOn(key: ByteArray) = post("$LISTEN/on", "listen_key" to base64url(key))
        fun listenOff() = post("$LISTEN/off")

        /** Whether somebody waits. The answer comes when that is no longer as in [turn], or after a while. Null: the first call. */
        fun listen(turn: String?) = if (turn == null) get(LISTEN) else get(LISTEN, "turn" to turn)

        /** For whom this computer sends alerts on, whichever phone they wake. An older one does not know the call. */
        fun passes() = get("/v2/pass")
        /** [row]: the id of one of them. */
        fun endPassing(row: String) = post("/v2/pass/end", "id" to row)

        fun projects() = get("/v2/projects")
        fun tasks(project: String? = null) = if (project == null) get("/v2/tasks") else get("/v2/tasks", "project" to project)

        /**
         * For [agent] alone; null: the computer takes one of this project, or starts one. The same [id] gives one task only. [files] are
         * ids of files that the computer has already, and only for one whose [FileLimits] say so ([FileLimits.withTasks]).
         * [tap]: only a task that names nobody holds for its moment, for that one can start an agent.
         */
        fun give(id: String, project: String, text: String, agent: AgentId? = null, files: List<String> = emptyList(), tap: Tap?): Call {
            val words = arrayOf<Pair<String, Any>>("agent" to (agent?.let { JSONObject().put("pin", it.pin).put("process", it.process) } ?: JSONObject.NULL), "id" to id, "project" to project, "text" to text)
            val holds = tap.takeIf { agent == null }
            return if (files.isEmpty()) post("/v2/tasks", *words, tap = holds) else post("/v2/tasks", *words, "files" to JSONArray(files), tap = holds)
        }

        /** Takes back a task that nobody has begun. */
        fun drop(id: String) = post("/v2/tasks/drop", "id" to id)

        /** Deletes a finished one, with its text and its result. */
        fun forget(id: String) = post("/v2/tasks/forget", "id" to id)

        /** The first step of pairing: [code] is that of the QR code, [key] the public half of this phone's key. */
        fun claim(code: String, deviceName: String, key: ByteArray) =
            post("/v2/pair", "code" to code, "device_name" to deviceName.take(64), "key" to base64url(key))

        /** The second step, again and again: has the person at the computer answered? */
        fun poll(code: String, claim: String) = post("/v2/pair", "claim" to claim, "code" to code)

        private fun AgentId.pairs() = arrayOf("pin" to pin, "process" to process)

        private fun get(path: String, vararg query: Pair<String, String>) =
            Call("GET", path, query(*query), ByteArray(0))

        private fun query(vararg query: Pair<String, String>) = query.joinToString("&") { (name, value) -> "$name=${encoded(value)}" }

        private fun post(path: String, vararg body: Pair<String, Any>, tap: Tap? = null) =
            Call("POST", path, "", JSONObject().apply { body.forEach { (name, value) -> put(name, value) } }.toString().toByteArray(), tap)

        /** Letters, digits and `-._~` stay, everything else is written as %XX. */
        private fun encoded(text: String) = text.toByteArray().joinToString("") { byte ->
            val sign = byte.toInt().toChar()
            if (sign in 'a'..'z' || sign in 'A'..'Z' || sign in '0'..'9' || sign in "-._~") sign.toString() else "%%%02X".format(java.util.Locale.ROOT, byte)
        }
    }
}
