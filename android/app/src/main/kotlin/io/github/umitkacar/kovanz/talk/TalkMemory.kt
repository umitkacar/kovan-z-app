package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.needNumber
import io.github.umitkacar.kovanz.contract.objects
import io.github.umitkacar.kovanz.contract.text
import io.github.umitkacar.kovanz.contract.word
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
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
class TalkMemory(
    private val folder: File,
    /** What the computer calls the pairing of now. It keeps its book of messages for each pairing alone, and a phone that is paired anew is another one there. */ internal val pairing: String? = null,
) {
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
        /** Those that the computer has taken, in the order in which they were given. */
        val kept: List<AtTheComputer> = emptyList(),
        /** She may have read what stands in the draft. */
        val mayBeRead: Boolean = false,
    )

    data class KeptFile(val id: UUID, val name: String, val kind: FileKind)

    /** [tried]: it was handed over at least once, so it may have been typed. */
    data class Outgoing(
        val text: String, val id: UUID = UUID.randomUUID(), val tried: Boolean = false, val files: List<KeptFile> = emptyList(),
        /** As in the draft that it was, for the person can take it back. */ val pasted: List<String> = emptyList(), /** Of a new task alone. */ val project: String? = null,
        /** Null: the computer did not keep messages when it was sent. Else the same for every try. */ val keep: Keep? = null,
        /** When the person sent it, by the clock of the phone. The disk has it only together with [keep]. */ val sentMs: Long = 0,
        /** The pairing that it was given with. Null: without [keep]. */ val pairing: String? = null,
        /** As [sentMs], by the clock that nobody can set. It begins anew with the phone. */ val steadyMs: Long = 0,
        /** The talk that stood before the person when they sent it. Not on the disk either: what never left is a draft behind a restart, and goes by no way of its own. */ val talk: String? = null,
        /** In the place of the line of [keep] when it comes late: whether she has said something since is not known then. */ val late: String? = null,
        /** Which start of the phone [steadyMs] is counted from. Null: nobody can say it. */ val start: Int? = null,
    )

    /**
     * My message, and the last that the computer has said of it. The words stay here, for it gives none back. [back]: null while it waits.
     * [isKnown]: it stands in the list of the computer. False: the answer was lost, or it is not there any more.
     */
    data class AtTheComputer(
        val message: Outgoing, val untilMs: Long, val why: Refusal.Why = Refusal.Why.UNKNOWN, val back: Kept.Why? = null, val isKnown: Boolean = true,
        /** She has it. The talk shows it from now on, so no note keeps it. */ val isSent: Boolean = false,
        /** The app ended while it was on its way, and the phone still brings it there: only while her talk stands before the person. */ val isGoing: Boolean = false,
        /** The person wants it back, and the computer has not answered to that. It is never given again, and asked for until an answer comes. */ val isWanted: Boolean = false,
        /** What the computer called her, beside one that came back alone. It is shown, and nobody is looked for by it. */ val name: String? = null,
    ) {
        /** Something can still become of it. */
        fun isOpen(nowMs: Long): Boolean = !isSent && (back == null || back == Kept.Why.UNCERTAIN && nowMs < untilMs + TOLD_MS)

        /** The computer has said it. */
        fun after(what: Kept): AtTheComputer = copy(isGoing = false).heard(what)

        private fun heard(what: Kept): AtTheComputer = when (what) {
            is Kept.Waits -> copy(why = what.why, untilMs = what.untilMs, back = null, isKnown = true, name = null)
            is Kept.Back -> copy(back = what.why, isKnown = true, isWanted = false)
            Kept.Sent -> copy(isSent = true)
        }

        /** What the computer has answered to the wish. */
        fun behind(answer: DropResult): AtTheComputer = when (answer) {
            DropResult.DROPPED -> copy(back = Kept.Why.DROPPED, isKnown = true, isGoing = false, isWanted = false)
            DropResult.UNKNOWN -> copy(back = Kept.Why.UNCERTAIN, isKnown = false, isGoing = false, isWanted = false)
            // She has it or gets it this moment, or an older computer knows no wish. The list says the rest.
            DropResult.BEGUN, DropResult.NOT_THERE -> copy(isWanted = false)
            DropResult.NO_ANSWER -> this
        }

        /** The list has said for whom it was. It does so for a day, and the person may look a week later. */
        fun named(now: String?): AtTheComputer = if (now == null || back == null || isSent) this else copy(name = now)

        internal companion object {
            /** Nobody has said yet that the computer has it. */
            fun unknown(message: Outgoing) = AtTheComputer(message, message.sentMs + TalkRoom.KEPT_MS, back = Kept.Why.UNCERTAIN, isKnown = false)

            /** The app ended while it was on its way. A command means the moment in which it was written, and without the name of her talk it could come into the next one. */
            fun cutOff(message: Outgoing) = unknown(message).copy(isGoing = message.keep?.talk != null && !message.text.startsWith("/"))
        }
    }

    /**
     * It was given by an earlier pairing with the same computer. That may still type it, and this pairing is told nothing of it: its list does not
     * name it, a second try would be a new message there, and the promise that it is dropped would be one about nothing.
     */
    internal fun isOfAnother(message: Outgoing): Boolean = message.keep != null && message.pairing != pairing

    /** Also the one that was on its way there when the app ended. */
    private val Note.given: List<AtTheComputer> get() = kept + listOfNotNull(outgoing?.takeIf { it.tried && it.keep != null }?.let(AtTheComputer::cutOff))

    /** Mine that only the phone knows of: it waits here to be sent, or it went to a computer that keeps none and no answer came. */
    private val Note.inHand: Outgoing? get() = outgoing?.takeUnless { it.tried && it.keep != null }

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

    /** What belongs to no single agent, under a [name] that says nothing of anybody and with an ending of its own: it is no note. Null: there is none. */
    @Throws(Unreadable::class)
    internal fun loadBeside(name: String): String? = File(folder, "$name$BESIDE").let { file ->
        try { if (file.exists()) file.readText() else null } catch (e: IOException) { throw Unreadable(e) }
    }

    /** Whole or as it was, and never behind Unpair, as a note. Null takes it away. False: the disk does not have it. */
    internal fun saveBeside(name: String, text: String?): Boolean = synchronized(clears) {
        if (isOver) return false
        try {
            val file = File(folder, "$name$BESIDE")
            if (text == null) Files.deleteIfExists(file.toPath()) else {
                Files.createDirectories(folder.toPath())
                replace(file, text.toByteArray())
            }
            true
        } catch (_: IOException) { false }
    }

    /** Those of all agents, whoever they are: no note says of which run it is. A note that cannot be read now is left out, and stays as it is. */
    fun kept(): List<AtTheComputer> = notes().flatMap { it.second.given }

    /** Of all agents too, but for [living]: their rooms know better. The page of the new task tells of its own. */
    fun inHand(living: Collection<AgentId> = emptyList()): List<Outgoing> {
        val others = living.map { file(keyOf(it)) }.toSet() + file(NEW_TASK)
        return notes().filter { it.first !in others }.mapNotNull { it.second.inHand }
    }

    private fun notes(): List<Pair<File, Note>> = folder.listFiles { file -> file.extension == "json" }.orEmpty().sorted()
        .mapNotNull { file -> (try { read(file) } catch (_: Unreadable) { null })?.let { file to it.second } }

    /** What lies here of the messages to agents, for whoever takes all of it away. */
    data class Lying(/** Some stand on this phone alone. */ val isOnlyHere: Boolean = false, /** The computer has some, or may have them: it can type them without this phone. */ val mayStillGo: Boolean = false, /** False: something cannot be read now, and it may be either. */ val isWhole: Boolean = true) {
        operator fun plus(other: Lying) = Lying(isOnlyHere || other.isOnlyHere, mayStillGo || other.mayStillGo, isWhole && other.isWhole)
    }

    /** What is only being written is no message, and a new task is none. */
    fun lying(): Lying {
        val files = folder.listFiles { file -> file.extension == "json" } ?: return Lying(isWhole = !folder.exists())
        return files.fold(Lying()) { all, file ->
            val note = try { read(file)?.second } catch (_: Unreadable) { return@fold all + Lying(isWhole = false) }
            val given = note?.outgoing?.takeIf { it.project == null }
            val kept = note?.kept.orEmpty().filter { !it.isSent }
            val (doubts, back) = kept.partition { it.back == null || it.back == Kept.Why.UNCERTAIN }
            all + Lying(isOnlyHere = given?.tried == false || back.isNotEmpty(), mayStillGo = given?.tried == true || doubts.isNotEmpty())
        }
    }

    /** Whose those are, as far as they stand in the notes of [agents]. */
    fun whose(agents: Collection<AgentId>): Map<UUID, AgentId> = agents.flatMap { agent ->
        val note = try { load(keyOf(agent)) } catch (_: Unreadable) { Note() }
        (note.given.map { it.message.id } + listOfNotNull(note.inHand?.id)).map { it to agent }
    }.toMap()

    /** What stands in the note of its agent from now on. Null: nothing, and that alone is for one that is still in my hand. False: it is in no note, or could not be written. */
    fun change(id: UUID, to: AtTheComputer?): Boolean = rewrites(id, isForMine = to == null) { to }

    /** For whom it was. Of what stands there by now only the name changes: her talk may have written something newer since the caller has read it. */
    fun names(id: UUID, name: String): Boolean = rewrites(id) { it.named(name) }

    private fun rewrites(id: UUID, isForMine: Boolean = false, how: (AtTheComputer) -> AtTheComputer?): Boolean = synchronized(clears) {
        if (isOver) return false
        for (file in folder.listFiles { file -> file.extension == "json" }.orEmpty()) {
            val (savedMs, note) = (try { read(file) } catch (_: Unreadable) { null }) ?: continue
            val was = note.given.firstOrNull { it.message.id == id }
            val next = if (was != null) {
                val now = how(was)
                if (now == was) return true
                note.copy(outgoing = note.inHand, kept = note.given.mapNotNull { if (it.message.id == id) now else it })
            } else if (isForMine && note.inHand?.id == id) note.copy(outgoing = null) else continue
            return try {
                if (next == Note()) Files.deleteIfExists(file.toPath()) else replace(file, written(next, savedMs))
                true
            } catch (_: IOException) { false }
        }
        false
    }

    /** Everything, for Unpair. Whoever holds this memory from before cannot write to it any more. False when something is still there. */
    fun clear(): Boolean = synchronized(clears) {
        clears.merge(folder.path, 1, Int::plus)
        !folder.exists() || folder.deleteRecursively()
    }

    /** Agents end and never come back under the same key. Notes that nobody touched for [days] go, and so does what is being written to several. None goes with a message of which the person has not read what became of it. */
    fun prune(days: Int = 30, nowMs: Long = System.currentTimeMillis()) = synchronized(clears) {
        // The phone went dark in the middle of a writing. Nobody reads these, and words stand in them.
        for (file in folder.listFiles { file -> file.name.endsWith(NEXT) }.orEmpty()) file.delete()
        for (file in folder.listFiles().orEmpty()) {
            // What cannot be read stays, and is not judged.
            val (saved, note) = try { read(file) } catch (_: Unreadable) { null } ?: continue
            if (note.given.isEmpty() && (note.inHand == null || file == file(NEW_TASK)) && nowMs - saved > days * 86_400_000L) file.delete()
        }
        // No time stands in it, so the file says when it was written. Zero: there is none, or nobody can say it.
        val several = File(folder, "$TO_SEVERAL$BESIDE")
        if (several.lastModified() in 1..<nowMs - days * 86_400_000L) several.delete()
    }

    private fun file(agent: String) = File(folder, MessageDigest.getInstance("SHA-256").digest(agent.toByteArray()).joinToString("") { "%02x".format(it) } + ".json")

    /** The whole note or the old one, also when the phone goes dark in between: it holds the mark that a message was tried. */
    private fun replace(file: File, bytes: ByteArray) {
        val next = File(folder, file.name + NEXT)
        FileOutputStream(next).use { it.write(bytes); it.fd.sync() }
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** When it was saved, and the note. Null: none, or one that is damaged and holds nothing to keep. */
    private fun read(file: File): Pair<Long, Note>? {
        if (!file.exists()) return null
        val text = try { file.readText() } catch (e: IOException) { throw Unreadable(e) }
        return try {
            val note = JSONObject(text)
            note.getLong("saved") to Note(note.text("source"), note.text("lastRead"), note.getString("draft"), note.optJSONObject("outgoing")?.let(::outgoing), files(note), note.optInt("missing"), pasted(note), note.text("project"), note.optString("next"),
                note.optJSONArray("kept")?.objects().orEmpty().map(::kept), note.optBoolean("mayBeRead"))
        } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null } catch (_: NotTheContract) { null }
    }

    private fun outgoing(it: JSONObject) = Outgoing(
        it.getString("text"), UUID.fromString(it.getString("id")), it.getBoolean("tried"), files(it), pasted(it), it.text("project"),
        it.optJSONObject("keep")?.let { keep -> Keep(keep.getString("line"), keep.needNumber("seen"), keep.optBoolean("always"), keep.text("talk")) }, it.optLong("sent"), it.text("pairing"), it.optLong("steady"),
        late = it.text("late"), start = if (it.has("start")) it.getInt("start") else null,
    )
    private fun written(it: Outgoing): JSONObject = JSONObject().put("id", it.id.toString()).put("text", it.text).put("tried", it.tried).putFiles(it.files).putPasted(it.pasted)
        .apply { it.project?.let { project -> put("project", project) }; it.keep?.let { keep -> put("keep", JSONObject().put("line", keep.line).put("seen", keep.seenMs).apply { if (keep.always) put("always", true); keep.talk?.let { put("talk", it) } }).put("sent", it.sentMs).put("steady", it.steadyMs); it.late?.let { late -> put("late", late) }; it.start?.let { start -> put("start", start) } }; it.pairing?.let { pairing -> put("pairing", pairing) } }

    private fun kept(it: JSONObject) = AtTheComputer(outgoing(it.getJSONObject("message")), it.getLong("until"), word<Refusal.Why>(it.text("why")) ?: Refusal.Why.UNKNOWN, it.text("back")?.let { why -> word<Kept.Why>(why) ?: Kept.Why.UNCERTAIN }, it.getBoolean("known"), isGoing = it.optBoolean("going"), isWanted = it.optBoolean("wanted"), name = it.text("name"))
    private fun written(it: AtTheComputer): JSONObject = JSONObject().put("message", written(it.message)).put("until", it.untilMs).put("why", nameOf(it.why)).put("known", it.isKnown)
        .apply { it.back?.let { back -> put("back", nameOf(back)) }; if (it.isGoing) put("going", true); if (it.isWanted) put("wanted", true); it.name?.let { name -> put("name", name) } }
    private fun nameOf(word: Enum<*>) = word.name.lowercase(Locale.ROOT)

    private fun files(of: JSONObject): List<KeptFile> = of.optJSONArray("files")?.objects().orEmpty().map { KeptFile(UUID.fromString(it.getString("id")), it.getString("name"), FileKind.valueOf(it.getString("kind"))) }

    private fun JSONObject.putFiles(files: List<KeptFile>): JSONObject =
        if (files.isEmpty()) this else put("files", JSONArray(files.map { JSONObject().put("id", it.id.toString()).put("name", it.name).put("kind", it.kind.name) }))

    private fun pasted(of: JSONObject): List<String> = of.optJSONArray("pasted")?.let { all -> List(all.length(), all::getString) }.orEmpty()
    private fun JSONObject.putPasted(pasted: List<String>): JSONObject = if (pasted.isEmpty()) this else put("pasted", JSONArray(pasted))

    private fun written(note: Note, nowMs: Long): ByteArray = JSONObject().put("saved", nowMs).put("draft", note.draft)
        .apply { note.source?.let { put("source", it) }; note.lastRead?.let { put("lastRead", it) }; note.project?.let { put("project", it) } }
        .apply { note.outgoing?.let { put("outgoing", written(it)) }; if (note.kept.isNotEmpty()) put("kept", JSONArray(note.kept.map { written(it) })) }
        .putFiles(note.files).putPasted(note.pasted).apply { if (note.missing > 0) put("missing", note.missing); if (note.next.isNotEmpty()) put("next", note.next); if (note.mayBeRead) put("mayBeRead", true) }
        .toString().toByteArray()

    companion object {
        private val clears = ConcurrentHashMap<String, Int>()
        private const val BESIDE = ".beside"
        private const val NEXT = ".next"
        /** What is being written to several agents. */
        internal const val TO_SEVERAL = "several-draft"

        /** The place of a new task that is being written. It is no agent's. */
        internal const val NEW_TASK = "new-task"

        /** One run of one agent. */
        internal fun keyOf(agent: AgentId) = agent.pin + "\n" + agent.process

        /** So long the computer says what became of one. */
        internal const val TOLD_MS = 24 * 3_600_000L
    }
}
