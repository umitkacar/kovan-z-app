package io.github.umitkacar.kovanz.contract

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** A piece of a talk, oldest first: the answer to `GET /v2/talk`. */
data class TalkPage(
    /** Which record it comes from. Another source is another talk: never join the two. */
    val source: String,
    /** Where the next reading goes on. */
    val cursor: String,
    val items: List<TalkItem>,
    /** There is more before the first item. */
    val hasMore: Boolean,
    /** What she is doing now, new at every reading. */
    val doing: Work?,
) {
    companion object {
        fun of(reply: Reply): TalkPage = reply.data.let { page ->
            TalkPage(page.needText("source"), page.needText("cursor"), page.needList("items").map(::TalkItem), page.isTrue("more"), (page.present("doing") as? JSONObject)?.let(::Work))
        }
    }
}

/** One thing said or done. An item never changes. */
data class TalkItem(
    val id: String,
    val atMs: Long,
    val who: Who,
    /** Null together with [work]: something that a newer computer knows and this app cannot show. The rest stays readable. */
    val text: String?,
    /** The computer shortened a very long text. */
    val isCut: Boolean,
    val work: Work?,
    /** The id that the message got when it was sent from a phone. */
    val said: UUID?,
    /** What went along with a message from a phone. */
    val files: List<TalkFile> = emptyList(),
) {
    enum class Who { ME, AGENT }

    internal constructor(item: JSONObject) : this(
        item.needText("id"), item.needNumber("at_ms"), word<Who>(item.needText("who")) ?: throw NotTheContract("who"), item.text("text"), item.isTrue("cut"),
        (item.present("work") as? JSONObject)?.let(::Work),
        item.text("said")?.let { try { UUID.fromString(it) } catch (e: IllegalArgumentException) { null } },
        (item.present("files") as? JSONArray)?.let(TalkFile::all).orEmpty(),
    )
}

/** What she did between two sentences: files read and edited, commands run. */
data class Work(val read: Int, val edited: Int, val ran: Int, val other: Int, val failed: Int, val steps: List<Step>) {
    /** [ok] is null while it still runs, or when she did not say. */
    data class Step(val tool: String, val title: String, val ok: Boolean?)

    internal constructor(work: JSONObject) : this(
        work.count("read"), work.count("edited"), work.count("ran"), work.count("other"), work.count("failed"),
        (work.present("steps") as? JSONArray)?.objects().orEmpty().map { Step(it.needText("tool"), it.needText("title"), it.opt("ok") as? Boolean) },
    )
}

internal fun JSONObject.count(name: String) = (number(name) ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
