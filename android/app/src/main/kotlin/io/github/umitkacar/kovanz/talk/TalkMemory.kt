package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.objects
import io.github.umitkacar.kovanz.contract.text
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * What the phone remembers about the talk with one agent: how far I have read, the text I have not sent, and the message
 * whose fate is not known yet (TalkMemory of the iPhone app). Only Android: a new task that is being written lies here too.
 *
 * A draft can hold private words. The files lie where no backup takes them along, and go when the phone is unpaired. Their
 * names are digests, so a listing names no agent. Each call reads or writes one small file at once.
 */
class TalkMemory(private val folder: File) {
    data class Note(
        /** The newest item I have seen, and the talk it belongs to: after a new session of the agent the old mark means nothing. */
        val source: String? = null,
        val lastRead: String? = null,
        val draft: String = "",
        /** Handed over, or waiting to be. It keeps its id until the computer has answered, so that a second try can never type it twice. */
        val outgoing: Outgoing? = null,
        /** Files that the computer has and that no message has taken yet. The phone keeps their names, never their bytes. */
        val files: List<KeptFile> = emptyList(),
        /** So many more were chosen and are not at the computer. Nothing else is known of them after the app has ended. */
        val missing: Int = 0,
        /** The commands in the draft that came from outside. */
        val pasted: List<String> = emptyList(),
        /** The folder that is marked for it. Only a new task has one. */
        val project: String? = null,
        /** Words from another app that are not in the draft yet: it may be on its way, or in doubt. */
        val next: String = "",
    )

    data class KeptFile(val id: UUID, val name: String, val kind: FileKind)

    /** [tried]: it was handed over at least once, so it may have been typed. */
    data class Outgoing(
        val text: String, val id: UUID = UUID.randomUUID(), val tried: Boolean = false, val files: List<KeptFile> = emptyList(),
        /** As in the draft that it was, for the person can take it back. */ val pasted: List<String> = emptyList(), /** Of a new task alone. */ val project: String? = null,
    )

    /** There is a note and it cannot be read now. It is not the same as no note. */
    class Unreadable(cause: Throwable) : Exception(cause)

    /** How often each folder was cleared. A page that is still open at Unpair must not write its draft back. */
    private val born = clears[folder.path] ?: 0
    private val isOver: Boolean get() = (clears[folder.path] ?: 0) != born

    /**
     * [agent] names one run of one agent (its pin and its process), never only its name: a new agent in the same place must
     * not find another one's draft.
     */
    @Throws(Unreadable::class)
    fun load(agent: String): Note = read(file(agent))?.second ?: Note()

    /** False when it could not be saved: the text on the screen is then the only copy. A note that cannot be read is never replaced: it may hold the id of a message that was already typed. */
    fun save(note: Note, agent: String, nowMs: Long = System.currentTimeMillis()): Boolean = synchronized(clears) {
        if (isOver) return false
        try {
            val file = file(agent)
            read(file)
            if (note == Note()) {
                Files.deleteIfExists(file.toPath())
            } else {
                Files.createDirectories(folder.toPath())
                replace(file, written(note, nowMs))
            }
            true
        } catch (_: IOException) { false } catch (_: Unreadable) { false }
    }

    /** Everything, for Unpair. Whoever holds this memory from before cannot write to it any more. False when something is still there. */
    fun clear(): Boolean = synchronized(clears) {
        clears.merge(folder.path, 1, Int::plus)
        !folder.exists() || folder.deleteRecursively()
    }

    /** Agents end and never come back under the same key. Notes that nobody touched for [days] go. */
    fun prune(days: Int = 30, nowMs: Long = System.currentTimeMillis()) = synchronized(clears) {
        for (file in folder.listFiles().orEmpty()) {
            // What cannot be read stays, and is not judged.
            val saved = try { read(file)?.first } catch (_: Unreadable) { null } ?: continue
            if (nowMs - saved > days * 86_400_000L) file.delete()
        }
    }

    private fun file(agent: String) = File(folder, MessageDigest.getInstance("SHA-256").digest(agent.toByteArray()).joinToString("") { "%02x".format(it) } + ".json")

    /** The whole note or the old one, also when the phone goes dark in between: it holds the mark that a message was tried. */
    private fun replace(file: File, bytes: ByteArray) {
        val next = File(folder, file.name + ".next")
        FileOutputStream(next).use { it.write(bytes); it.fd.sync() }
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** When it was saved, and the note. Null: none, or one that is damaged and holds nothing to keep. */
    private fun read(file: File): Pair<Long, Note>? {
        if (!file.exists()) return null
        val text = try { file.readText() } catch (e: IOException) { throw Unreadable(e) }
        return try {
            val note = JSONObject(text)
            note.getLong("saved") to Note(note.text("source"), note.text("lastRead"), note.getString("draft"), note.optJSONObject("outgoing")?.let {
                Outgoing(it.getString("text"), UUID.fromString(it.getString("id")), it.getBoolean("tried"), files(it), pasted(it), it.text("project"))
            }, files(note), note.optInt("missing"), pasted(note), note.text("project"), note.optString("next"))
        } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null }
    }

    private fun files(of: JSONObject): List<KeptFile> = of.optJSONArray("files")?.objects().orEmpty().map { KeptFile(UUID.fromString(it.getString("id")), it.getString("name"), FileKind.valueOf(it.getString("kind"))) }

    private fun JSONObject.putFiles(files: List<KeptFile>): JSONObject =
        if (files.isEmpty()) this else put("files", JSONArray(files.map { JSONObject().put("id", it.id.toString()).put("name", it.name).put("kind", it.kind.name) }))

    private fun pasted(of: JSONObject): List<String> = of.optJSONArray("pasted")?.let { all -> List(all.length(), all::getString) }.orEmpty()
    private fun JSONObject.putPasted(pasted: List<String>): JSONObject = if (pasted.isEmpty()) this else put("pasted", JSONArray(pasted))

    private fun written(note: Note, nowMs: Long): ByteArray = JSONObject().put("saved", nowMs).put("draft", note.draft)
        .apply { note.source?.let { put("source", it) }; note.lastRead?.let { put("lastRead", it) }; note.project?.let { put("project", it) } }
        .apply { note.outgoing?.let { put("outgoing", JSONObject().put("id", it.id.toString()).put("text", it.text).put("tried", it.tried).putFiles(it.files).putPasted(it.pasted).apply { it.project?.let { project -> put("project", project) } }) } }
        .putFiles(note.files).putPasted(note.pasted).apply { if (note.missing > 0) put("missing", note.missing); if (note.next.isNotEmpty()) put("next", note.next) }
        .toString().toByteArray()

    private companion object { val clears = ConcurrentHashMap<String, Int>() }
}
