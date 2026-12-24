package io.github.umitkacar.kovanz.contract

import org.json.JSONArray
import org.json.JSONObject

/** What KOVAN has for the person: who waits, who is done or gone, and what one agent hands to another (InboxReport of the iPhone app). */
data class Inbox(val items: List<Item>, /** The computer's own words about what it could not read. */ val errors: List<String>, /** False: something may be missing, and nobody can say that nothing waits. */ val isComplete: Boolean, /** When the computer made it, by its own clock. */ val capturedMs: Long? = null) {
    /** What stands still until the person does something: the number at the bottom. An agent that has finished is good news and no call. */
    val waiting get() = calls.size
    val calls get() = items.filter { it.isWaiting }

    data class Item(
        /** "pane" for an agent; everything else is a handoff. */ val kind: String, /** KOVAN's word. One that this app does not know is shown as it came. */ val state: String,
        val session: String, val id: String, val name: String?, val task: String?, val ageMs: Long?, val needsReview: Boolean, val from: String?, val to: String?,
    ) {
        val isPane get() = kind == "pane"
        val isWaiting get() = !isPane || needsReview || state == "blocked" || state == TURN_FAILED
    }

    companion object {
        /** Beside the states of a pane the Inbox has two of its own. */
        const val TURN_FAILED = "turn failed"
        const val UNSENT_INPUT = "unsent input"

        /** From the answer to `GET /v2/agents`. Null: there is none, or it cannot be read. That never hides the agents. */
        fun of(reply: Reply): Inbox? = try { (reply.data.present("inbox") as? JSONObject)?.let(::of) } catch (_: NotTheContract) { null }

        internal fun of(json: JSONObject): Inbox {
            // Without a list it is an incomplete report and never an empty one: that nothing waits comes only from a real empty list.
            val listed = json.present("items") as? JSONArray
            val errors = json.present("errors")
            return Inbox(
                listed?.objects().orEmpty().map { Item(it.text("kind") ?: "pane", it.text("state") ?: "unknown", it.text("session").orEmpty(), it.needText("id"), it.text("name"), it.text("task"), it.number("age_ms"), it.isTrue("needs_review"), it.text("from"), it.text("to")) },
                (errors as? JSONArray)?.let { list -> (0 until list.length()).mapNotNull { list.opt(it) as? String } }.orEmpty(),
                json.isTrue("complete") && listed != null && (errors == null || errors is JSONArray && errors.length() == 0),
                json.number("captured_ms"),
            )
        }
    }
}
