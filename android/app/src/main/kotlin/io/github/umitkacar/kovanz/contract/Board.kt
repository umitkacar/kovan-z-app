package io.github.umitkacar.kovanz.contract

import org.json.JSONObject

/** The list of tasks that a program of the person's own writes at the computer. KOVAN's own tasks ([Task]) are something else. */
data class Board(
    val name: String,
    /** The newest change first. */ val rows: List<Row>,
    /** There are others that are not shown. */ val hasMore: Boolean,
    /** Rows that the computer could not read, or keeps to itself. */ val leftOut: Int,
    val writtenMs: Long,
) {
    /** In the order of the page: whoever works stands above whoever is done. [OTHER]: a word that this app does not know. */
    enum class State { WORKING, CHECKING, WAITING, OTHER, DONE }

    data class Row(val id: String, val title: String, /** The title was longer. */ val isCut: Boolean, val owner: String, val checker: String?, val state: State, val changedMs: Long, val lookAlikes: LookAlikes)

    /** Each state that somebody is in; in each the newest first, as the computer has them. */
    val groups: List<Pair<State, List<Row>>> get() = State.entries.map { state -> state to rows.filter { it.state == state } }.filter { it.second.isNotEmpty() }

    companion object {
        /** The answer to `GET /v2/board`. */
        fun of(reply: Reply): Board = reply.data.let { data ->
            Board(TalkText.cleanLine(data.needText("name")), data.needList("tasks").map(::row), data.needYesOrNo("more"), data.needCount("left_out"), data.needNumber("written_ms"))
        }

        private fun row(row: JSONObject) = Row(
            row.needText("id"), TalkText.cleanLine(row.needText("title")), row.isTrue("cut"), TalkText.cleanLine(row.needText("owner")),
            row.present("checker")?.let { TalkText.cleanLine(row.needText("checker")) }, word<State>(row.needText("state")) ?: State.OTHER, row.needNumber("changed_ms"), LookAlikes.of(row),
        )
    }
}

/** A page of the messages that the agents write to each other, the oldest first. */
data class Feed(
    val name: String, val messages: List<Message>,
    /** A place in the computer's list. The phone gives it back as it is and reads nothing in it. */ val cursor: String,
    /** False: this is the newest page, and something before it may be missing. */ val isComplete: Boolean,
    val hasEarlier: Boolean, /** As [Board.leftOut]. */ val leftOut: Int,
) {
    data class Message(
        val id: String, val from: String, val to: String, val text: String, /** The text was longer. */ val isCut: Boolean, val sentMs: Long,
        /** The id of the message that this one answers. */ val answers: String?,
        /** The word of the program that writes the list, and not of KOVAN. Whatever is no plain yes is a no. */ val isChecked: Boolean,
        /** False: it woke nobody. Null: that is not known. */ val reaches: Boolean?,
        val lookAlikes: LookAlikes,
    )

    companion object {
        /** The answer to `GET /v2/feed`. */
        fun of(reply: Reply): Feed = reply.data.let { data ->
            Feed(TalkText.cleanLine(data.needText("name")), data.needList("messages").map(::message), data.needText("cursor"), data.needYesOrNo("complete"), data.needYesOrNo("earlier"), data.needCount("left_out"))
        }

        private fun message(row: JSONObject) = Message(
            row.needText("id"), TalkText.cleanLine(row.needText("from")), TalkText.cleanLine(row.needText("to")), TalkText.clean(row.needText("text")), row.isTrue("cut"), row.needNumber("sent_ms"),
            row.present("answers")?.let { row.needText("answers") }, row.isTrue("checked"), row.opt("reaches") as? Boolean, LookAlikes.of(row),
        )
    }
}
