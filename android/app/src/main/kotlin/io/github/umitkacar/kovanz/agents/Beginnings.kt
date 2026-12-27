package io.github.umitkacar.kovanz.agents

import android.os.SystemClock
import io.github.umitkacar.kovanz.outside.Moment
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Where the starts of one computer are written down. This one forgets with the app. */
open class StartsNote {
    open var written: String? = null
    /** Whether what was written is on the disk. */
    open suspend fun isKept(): Boolean = true
}

/**
 * The starts on one computer whose fate is not known, by folder (Beginnings of the iPhone app). They outlive the page, and with a [note]
 * on the disk the app too: whoever comes back in a doubt must not start a second one beside the first.
 */
class Beginnings(
    private val note: StartsNote = StartsNote(),
    private val now: () -> Moment = { Moment(System.currentTimeMillis(), SystemClock.elapsedRealtime(), start = 0) },
) {
    /** A start keeps its id until the computer has spoken, also when the person asks again or tries another folder meanwhile. */
    data class Draft(
        val id: UUID = UUID.randomUUID(),
        /** What the computer said of the folder when the person tapped. A yes counts for that word alone. */ val asks: Boolean? = null,
        /** A try of it got no answer, so she may have been started. */ val isDoubtful: Boolean = false,
    )
    private class Kept(val draft: Draft, val at: Moment)

    operator fun get(project: String): Draft? = read()[project]?.draft
    /** Null: the computer has spoken. */
    operator fun set(project: String, draft: Draft?) = write(if (draft == null) read() - project else read() + (project to Kept(draft, now())))

    /** Whether all of them are on the disk, and not only in this run of the app. */
    suspend fun areKept(): Boolean = note.isKept()

    /** Only when a page opens: under an open page nothing changes its id. A start whose age nobody can say is an old one. */
    fun pageOpens() {
        val now = now()
        val all = read()
        val young = all.filterValues { kept -> kept.at.ageMs(now)?.let { it < DOUBT_MS } == true }
        if (young.size < all.size) write(young)
    }

    private fun write(all: Map<String, Kept>) {
        note.written = if (all.isEmpty()) null else JSONArray(all.map { (project, kept) ->
            JSONArray(listOf(project, kept.draft.id.toString(), kept.draft.asks ?: JSONObject.NULL, kept.draft.isDoubtful, kept.at.wallMs, kept.at.ticksMs, kept.at.start))
        }).toString()
    }

    private fun read(): Map<String, Kept> = try {
        val all = JSONArray(note.written ?: "[]")
        (0 until all.length()).associate { i ->
            all.getJSONArray(i).run { getString(0) to Kept(Draft(UUID.fromString(getString(1)), opt(2) as? Boolean, getBoolean(3)), Moment(getLong(4), getLong(5), getInt(6))) }
        }
    } catch (_: JSONException) { emptyMap() } catch (_: IllegalArgumentException) { emptyMap() }

    internal companion object {
        /** By then she stands in the hive, or she never came. Later the same id would bring her back, who may have ended long ago. */
        const val DOUBT_MS = 10 * 60_000L
    }
}
