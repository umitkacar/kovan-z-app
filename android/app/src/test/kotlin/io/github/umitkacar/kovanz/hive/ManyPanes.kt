package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** A pane as the contract writes one, with these things changed. [agent] false: a plain shell. */
internal class Written(val id: Int, val name: String, val state: String = "idle", val folder: String = "~/work/tools", val task: String = "", val agent: Boolean = true, val detail: String = "", val program: String = "$id.1")

/** The sessions of the contract's answer, read as the app reads a computer's. [unreadable]: the names of those that the computer could not read. */
internal fun sessionsOf(vararg sessions: Pair<String, List<Written>>, unreadable: Set<String> = emptySet()): List<Session> {
    val body = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONObject("reply").getJSONObject("body")
    val data = body.getJSONObject("data")
    val sample = data.getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).toString()
    data.put("sessions", JSONArray(sessions.mapIndexed { i, (name, panes) ->
        JSONObject().put("session", name).put("id", "$$i").put("panes", JSONArray(panes.map { one ->
            JSONObject(sample).put("id", "%${one.id}").put("name", one.name).put("state", one.state).put("detail", one.detail).put("task", one.task).put("attention", false).apply {
                if (!one.agent) put("agent", JSONObject.NULL)
                val reach = getJSONObject("reach").put("pin", "1.2.3.4.${one.id}").put("process", one.program).put("folder", one.folder)
                // The one of the contract is at work. Whoever is not has no turn.
                if (one.state != "working") reach.put("turn", JSONObject.NULL)
            }
        }))
    }))
    return Session.all(Reply.read(200, body.toString().toByteArray())).map { if (it.name in unreadable) it.copy(isUnavailable = true) else it }
}
