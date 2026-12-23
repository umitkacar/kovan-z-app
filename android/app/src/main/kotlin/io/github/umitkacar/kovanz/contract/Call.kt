package io.github.umitkacar.kovanz.contract

import org.json.JSONObject

/** Which agent: the computer's name of the pane and the program that runs in it. The phone sends both back unread. */
data class AgentId(val pin: String, val process: String)

/** One call of contract version 2, exactly as it goes over the wire. What is sent must be what was signed. */
class Call private constructor(val method: String, val path: String, val query: String, val body: ByteArray) {
    /** What stands after the address of the computer. */
    val target: String get() = if (query.isEmpty()) path else "$path?$query"

    companion object {
        fun agents() = get("/v2/agents")

        fun talk(agent: AgentId) = get("/v2/talk", *agent.pairs())
        fun talkAfter(agent: AgentId, cursor: String) = get("/v2/talk", "after" to cursor, *agent.pairs())
        fun talkBefore(agent: AgentId, item: String) = get("/v2/talk", "before" to item, *agent.pairs())

        /** In the size of the pane, so nothing on the computer moves. */
        fun terminal(agent: AgentId) = get("/v2/terminal", *agent.pairs())
        fun terminal(agent: AgentId, columns: Int, rows: Int) = get(
            "/v2/terminal", "columns" to columns.coerceIn(20, 500).toString(), *agent.pairs(), "rows" to rows.coerceIn(5, 300).toString(),
        )

        /** The same [id] never types twice. */
        fun say(agent: AgentId, id: String, text: String) =
            post("/v2/say", "id" to id, "pin" to agent.pin, "process" to agent.process, "text" to text)

        /** [hash] names the question that the person read, [n] the choice. The same [id] counts only once. */
        fun answer(agent: AgentId, id: String, hash: String, n: Int) =
            post("/v2/answer", "hash" to hash, "id" to id, "n" to n, "pin" to agent.pin, "process" to agent.process)

        /** One Esc for the [turn] that the person saw, and for no later one. The same [id] presses nothing a second time. */
        fun stop(agent: AgentId, id: String, turn: String) =
            post("/v2/stop", "id" to id, "pin" to agent.pin, "process" to agent.process, "turn" to turn)

        fun projects() = get("/v2/projects")
        fun tasks(project: String? = null) = if (project == null) get("/v2/tasks") else get("/v2/tasks", "project" to project)

        /** For [agent] alone; null: the computer takes one of this project, or starts one. The same [id] gives one task only. */
        fun give(id: String, project: String, text: String, agent: AgentId? = null) =
            post("/v2/tasks", "agent" to (agent?.let { JSONObject().put("pin", it.pin).put("process", it.process) } ?: JSONObject.NULL), "id" to id, "project" to project, "text" to text)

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
            Call("GET", path, query.joinToString("&") { (name, value) -> "$name=${encoded(value)}" }, ByteArray(0))

        private fun post(path: String, vararg body: Pair<String, Any>) =
            Call("POST", path, "", JSONObject().apply { body.forEach { (name, value) -> put(name, value) } }.toString().toByteArray())

        /** Letters, digits and `-._~` stay, everything else is written as %XX. */
        private fun encoded(text: String) = text.toByteArray().joinToString("") { byte ->
            val sign = byte.toInt().toChar()
            if (sign in 'a'..'z' || sign in 'A'..'Z' || sign in '0'..'9' || sign in "-._~") sign.toString() else "%%%02X".format(java.util.Locale.ROOT, byte)
        }
    }
}
