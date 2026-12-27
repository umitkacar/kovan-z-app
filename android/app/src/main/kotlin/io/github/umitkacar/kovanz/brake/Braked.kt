package io.github.umitkacar.kovanz.brake

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.objects
import io.github.umitkacar.kovanz.contract.text
import io.github.umitkacar.kovanz.contract.word
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One hold of the brake: whom it met, what it took back, and what became of each. */
internal data class Braked(
    /** By the clock of the phone. */ val heldMs: Long,
    val ones: List<One> = emptyList(),
    /** Those of every phone: the computer does not say whose they are. */ val tasks: List<Held> = emptyList(),
    /** My messages that waited at the computer. */ val messages: Messages = Messages(),
    val misses: Set<Miss> = emptySet(),
    /** All has been asked for. Before that nobody is said to be not known. */ val isOver: Boolean = false,
    /** A look that came behind the stop has said how they stand. Without it nobody is said to rest, and nobody to work no longer. */ val isSeen: Boolean = false,
    /** Of messages to several whose page the person had hidden. */ val words: List<Words> = emptyList(),
) {
    data class One(val agent: AgentId?, /** Where she stands, by the ids of the computer. */ val session: String, val pane: String, val name: String, /** Null: nobody knows it. */ val end: End? = null,
        /** She was stopped, and goes on with so many messages that waited in her terminal. The computer has said it. */ val queued: Int? = null)

    enum class End {
        /** She was in a turn, and the computer has seen its end. */ STOPPED,
        /** She was in none, or is in none any more. */ RESTS,
        /** She has a question. The key would answer it, and she stands still anyway. */ ASKS,
        /** She works, and nothing that was tried has ended that. */ NOT_STOPPED,
        /** She rested after the hold and works again, or began behind it. */ WORKS,
        /** Another program is in her place, or none. */ ENDED,
    }

    /** A task that nobody had begun. Its files are gone with it. */
    data class Held(val id: String, val text: String, val project: String, /** As a person calls it. Null: the computer did not say it. */ val place: String?, val files: Int, val madeMs: Long, /** Null: nobody knows it. */ val end: Back? = null, /** Its words still stand in the field of a new task: it was on its way from this phone. */ val isInField: Boolean = false)

    enum class Back { /** Nobody gets it, and only this phone has its words. */ TAKEN, /** Somebody has it already. */ BEGUN, /** It stands at the computer still. */ WAITS }

    data class Messages(/** Their words are in their talks. */ val taken: Int = 0, /** She has it, or may have it. */ val gone: Int = 0, /** The computer gave no word about it. */ val unknown: Int = 0, /** Taken back from so many of those who got one message together. Its words are with that one. */ val several: Int = 0, /** Taken back, and its words are nowhere on this phone: the person had put them away. */ val wordless: Int = 0)

    /** [from]: it was taken back from so many agents. [open]: the calls of which nobody knows whether they came back. */
    data class Words(val text: String, val from: Int = 0, val open: Set<UUID> = emptySet())

    enum class Miss {
        /** The phone could not write the words down, so nothing was taken back but messages whose words are in a talk. */ NOT_WRITTEN,
        /** Nobody knows whether tasks, or messages of mine, wait there. */ TASKS, MESSAGES,
        /** The computer did not say how they stand now. */ HIVE,
        /** It could not read one of its sessions, and nobody knows who works there. */ SESSION,
    }

    /** The last look did not come. Who was at rest before may work now; whom the computer has stopped it has stopped. */
    fun unseen() = copy(ones = ones.map { if (it.end == End.RESTS) it.copy(end = null) else it }, isSeen = false)
    /** Also when it was broken off: by the end of the app, or since another computer was opened. */
    fun ended() = (if (isSeen) this else unseen().copy(misses = misses + Miss.HIVE)).copy(isOver = true)
    /** The words of these stand nowhere else. */
    val isOnlyHere: Boolean get() = words.isNotEmpty() || tasks.any { !it.isInField && (it.end == Back.TAKEN || it.end == null) }
    /** The words of these calls stand in the report before the computer is asked for them. The same words stand in it once. */
    fun asksFor(hidden: Map<UUID, String>) = copy(words = hidden.entries.fold(words) { all, (id, text) ->
        if (all.any { it.text == text }) all.map { if (it.text == text) it.copy(open = it.open + id) else it } else all + Words(text, open = setOf(id))
    })
    /** So many messages count as not known until their word comes. */
    fun asksAbout(number: Int) = copy(messages = messages.copy(unknown = messages.unknown + number))
    /** The computer has said what became of [id]. Words that nobody gave back go: they are with the agents. */
    fun knows(id: UUID, isBack: Boolean) = copy(words = words.map { if (id in it.open) it.copy(from = if (isBack) it.from + 1 else it.from, open = it.open - id) else it }.filter { it.from > 0 || it.open.isNotEmpty() })
    val wordsBack: List<Words> get() = words.filter { it.from > 0 }
    /** Of what came back from one of them the words stand there already. */
    val wordsNotKnown: List<Words> get() = words.filter { it.from == 0 }
    /** The words of a task that somebody has, or that waits at the computer still, stand there. Here nobody reads them again. */
    fun forgets() = copy(tasks = tasks.map { if (it.end == Back.BEGUN || it.end == Back.WAITS) it.copy(text = "") else it })
    /** Whoever may be at work. */
    val open: Int get() = ones.count { it.end == null || it.end == End.NOT_STOPPED || it.end == End.WORKS }
    /** These can be given again, for nobody has them. One that stands in the field of a new task is given from there. */
    val free: List<Held> get() = tasks.filter { it.end == Back.TAKEN && !it.isInField }
    /** Somebody may have these. Their words can be read here, and nowhere else. */
    val notKnown: List<Held> get() = tasks.filter { it.end == null && !it.isInField }
}

/** It lies beside the notes of the talks of one computer: no backup takes it along, and it goes with them: 30 days behind the hold, or when that one is unpaired. */
internal class BrakeMemory(private val notes: TalkMemory) {
    /** Null: there is none, or a damaged one. */
    @Throws(TalkMemory.Unreadable::class)
    fun load(): Braked? = notes.loadBeside(NAME)?.let { try { read(JSONObject(it)) } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null } }

    /** False: the disk does not have it. */
    fun save(braked: Braked?): Boolean = notes.saveBeside(NAME, braked?.let { written(it).toString() })

    private fun read(it: JSONObject) = Braked(
        it.getLong("held"),
        it.getJSONArray("ones").objects().map { one ->
            val pin = one.text("pin")
            val process = one.text("process")
            Braked.One(if (pin != null && process != null) AgentId(pin, process) else null, one.getString("session"), one.getString("pane"), one.getString("name"), word<Braked.End>(one.text("end")), if (one.has("queued")) one.getInt("queued") else null)
        },
        it.getJSONArray("tasks").objects().map { task ->
            Braked.Held(task.getString("id"), task.getString("text"), task.getString("project"), task.text("place"), task.getInt("files"), task.getLong("made"), word<Braked.Back>(task.text("end")), task.optBoolean("field"))
        },
        it.getJSONObject("messages").run { Braked.Messages(getInt("taken"), getInt("gone"), getInt("unknown"), optInt("several"), optInt("wordless")) },
        it.getJSONArray("misses").let { all -> (0 until all.length()).mapNotNull { word<Braked.Miss>(all.getString(it)) }.toSet() },
        it.getBoolean("over"), it.optBoolean("seen"),
        it.optJSONArray("words")?.objects()?.map { one -> Braked.Words(one.getString("text"), one.getInt("from"), one.getJSONArray("open").let { ids -> List(ids.length()) { at -> UUID.fromString(ids.getString(at)) } }.toSet()) }.orEmpty(),
    )

    private fun written(it: Braked): JSONObject = JSONObject().put("held", it.heldMs).put("over", it.isOver).put("seen", it.isSeen)
        .put("ones", JSONArray(it.ones.map { one ->
            JSONObject().put("session", one.session).put("pane", one.pane).put("name", one.name).putOpt("pin", one.agent?.pin).putOpt("process", one.agent?.process).putOpt("end", one.end?.let(::nameOf)).putOpt("queued", one.queued)
        }))
        .put("tasks", JSONArray(it.tasks.map { task ->
            JSONObject().put("id", task.id).put("text", task.text).put("project", task.project).putOpt("place", task.place).put("files", task.files).put("made", task.madeMs).putOpt("end", task.end?.let(::nameOf)).put("field", task.isInField)
        }))
        .put("messages", it.messages.run { JSONObject().put("taken", taken).put("gone", gone).put("unknown", unknown).put("several", several).put("wordless", wordless) })
        .put("misses", JSONArray(it.misses.map(::nameOf)))
        .put("words", JSONArray(it.words.map { one -> JSONObject().put("text", one.text).put("from", one.from).put("open", JSONArray(one.open.map(UUID::toString))) }))

    private fun nameOf(word: Enum<*>) = word.name.lowercase(Locale.ROOT)

    private companion object { const val NAME = TalkMemory.BRAKE }
}
