package io.github.umitkacar.kovanz.contract

import java.util.UUID
import org.json.JSONObject

/**
 * What goes along with a message that the computer may keep, made once when the person sends it and, but for [oldMs], the same for every try.
 * [line] says to her when it was written, in the language of the person. [seenMs]: the time of her last word that the person had
 * seen, by the clock of the computer; 0: none. [talk]: the [TalkPage.source] of the talk that they had before them; in another one the
 * computer does not type it, however late it comes there. Null: they had none.
 */
data class Keep(val line: String, val seenMs: Long, /** She reads the line in any case. */ val always: Boolean = false, val talk: String? = null,
    /** So long ago the person has sent it, for the two hours of the computer count from there. Taken anew for each call, and never on the disk. Null: nobody can say it. */ val oldMs: Long? = null)

/** What became of a message that the computer has taken. */
sealed interface Kept {
    data object Sent : Kept
    /** [untilMs]: then it comes back. */
    data class Waits(val why: Refusal.Why, val untilMs: Long) : Kept
    /** It was not typed, but for [Why.UNCERTAIN]. */
    data class Back(val why: Why) : Kept

    /** [CLEARED]: her conversation is over. [SPOKEN]: she has said something since, and a command can bear no line that says so. [DROPPED]: the person took it back, and the phone may not have heard it. */
    enum class Why { LATE, ENDED, CLEARED, SPOKEN, REFUSED, NO_FILE, UNCERTAIN, DROPPED }

    /** One of the list, where each stands for a day after its end: [id] is that of the message. */
    data class Row(val id: UUID, val agent: AgentId, val kept: Kept, /** What she is called there. Null: the computer does not say it. */ val name: String? = null)

    companion object {
        /** Null: the computer itself does not know. A reason that this app does not know is no promise that nothing was typed. */
        internal fun of(said: JSONObject): Kept? = when (said.needText("result")) {
            "sent" -> Sent
            "waits" -> Waits(word<Refusal.Why>(said.text("why")) ?: Refusal.Why.UNKNOWN, said.needNumber("until_ms"))
            "back" -> Back(word<Why>(said.text("why")) ?: Why.UNCERTAIN)
            else -> null
        }

        /** All or nothing: nobody knows what became of one that is not in the list, so a row that cannot be read must not be left out. */
        fun all(reply: Reply): List<Row> = reply.good().needList("kept").map { row ->
            val id = try { UUID.fromString(row.needText("id")) } catch (e: IllegalArgumentException) { throw NotTheContract("id") }
            Row(id, AgentId(row.needText("pin"), row.needText("process")), of(row) ?: Back(Why.UNCERTAIN), TalkText.seen(row.text("name")).takeIf { it.isNotEmpty() })
        }
    }
}
