package io.github.umitkacar.kovanz.several

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.objects
import io.github.umitkacar.kovanz.contract.text
import io.github.umitkacar.kovanz.contract.word
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One message to several agents, and what became of it for each. No name of an agent is in it. */
internal data class ToSeveral(
    /** Null: all have them, or they stand in the field again. */ val text: String?,
    /** As [Keep.line], the same for all and for every try. */ val line: String,
    /** By the clock of the phone. */ val sentMs: Long,
    /** In the order in which they are called. */ val ones: List<One>,
    /** As [TalkMemory.pairing], when it was given. */ val pairing: String? = null,
    /** Doubts of the message before this one, which the computer has not let go of yet. As long as it has one, nothing else goes to her. */ val owed: List<UUID> = emptyList(),
    /** The last press that sent it, or the rest of it. The computer counts from there. */ val calledMs: Long = sentMs,
    /** As [sentMs], by the clock that nobody can set. Null: an earlier version wrote it. */ val steadyMs: Long? = null,
    /** Which start of the phone that was. Below zero: it does not say it. */ val start: Int = -1,
) {
    data class One(
        val agent: AgentId, val id: UUID = UUID.randomUUID(),
        /** It was handed over at least once, so she may have it. */ val tried: Boolean = false,
        /** Null: nothing is certain. Together with [tried] it is a doubt, without it nothing has gone out. */ val end: End? = null,
        /** The talk that the person had before them: in another one the computer does not type it. Null: it could not be read. */ val talk: String? = null,
    ) {
        /** She does not have it for certain, and it can go with the same id. */
        val canGo: Boolean get() = !tried && (end == null || end == End.Not(Why.NOT_READY))
        /** The computer can still let go of it for her. */
        val canBeTakenBack: Boolean get() = canGo || end is End.Waits || tried && end == null
        val isInDoubt: Boolean get() = tried && end == null || end == End.Back(Kept.Why.UNCERTAIN)
        /** Nothing was typed for certain, and nothing with this id ever will be. Only then may she get the words under a new one. */
        val isFree: Boolean get() = when (end) {
            End.TakenBack -> true
            is End.Back -> end.why != Kept.Why.UNCERTAIN
            is End.Not -> end.why != Why.NOT_READY
            End.Has, is End.Waits, null -> false
        }
        /** The computer can still say something else. */
        val isOpen: Boolean get() = isInDoubt || end is End.Waits
    }

    sealed interface End {
        /** It was typed. That is not: she has done it. */
        data object Has : End
        data class Waits(val why: Refusal.Why, val untilMs: Long) : End
        data class Back(val why: Kept.Why) : End
        /** Nothing was typed, and the computer has not taken it. */
        data class Not(val why: Why) : End
        /** The person has taken it back in time. */
        data object TakenBack : End
    }

    enum class Why { ENDED, CHANGED, BAD_TEXT, NOT_READY, /** Nobody knows into which conversation it would come by now. */ LATE }

    /** How many of each, for one line about all of them. */
    val has: Int get() = ones.count { it.end == End.Has }
    val waiting: List<End.Waits> get() = ones.mapNotNull { it.end as? End.Waits }
    val inDoubt: Int get() = ones.count { it.isInDoubt }
    /** The words can come into the field again. With a doubt that nothing ends they cannot. */
    val canChange: Boolean get() = text != null && ones.any { it.isFree || it.canBeTakenBack }
    /** Whoever has it can have answered. */
    val askable: List<Answers.Mine> get() = ones.filter { it.end == End.Has }.map { Answers.Mine(it.id, it.agent, it.talk) }
    val allHaveIt: Boolean get() = ones.all { it.end == End.Has }
    val takenBack: Int get() = ones.count { it.end == End.TakenBack }
    /** For certain, whatever the reason. */
    val hasNot: Int get() = ones.size - has - waiting.size - inDoubt - takenBack
    /** Handed over, or never to be. */
    val gone: Int get() = ones.count { !it.canGo }

    /**
     * An earlier pairing gave it, and that one may still type it. This one is told nothing of it: so whoever waits or is in doubt stays a doubt
     * that no answer of the computer ends. The others belong to [now] from here on.
     */
    fun after(now: String?) = if (pairing == now) this else copy(ones = ones.map { if (it.end is End.Waits || it.tried && it.end == null) it.copy(end = End.Back(Kept.Why.UNCERTAIN)) else it }, pairing = now)

    fun with(id: UUID, change: (One) -> One) = copy(ones = ones.map { if (it.id == id) change(it) else it })
}

/** It lies beside the notes of the talks of one computer: no backup takes it along, and it goes when that one is unpaired. */
internal class SeveralMemory(private val notes: TalkMemory) {
    val pairing: String? get() = notes.pairing

    /** Null: there is none, or one that is damaged and holds nothing to keep. */
    @Throws(TalkMemory.Unreadable::class)
    fun load(): ToSeveral? = notes.loadBeside(NAME)?.let { try { read(JSONObject(it)) } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null } catch (_: NotTheContract) { null } }

    /** False: the disk does not have it. */
    fun save(message: ToSeveral?): Boolean = notes.saveBeside(NAME, message?.let { written(it).toString() })

    /** As [TalkMemory.lying]. */
    fun lying(): TalkMemory.Lying = try {
        load()?.let { message -> TalkMemory.Lying(isOnlyHere = message.text != null && message.ones.any { it.canGo || it.isFree }, mayStillGo = message.ones.any { it.isOpen }) } ?: TalkMemory.Lying()
    } catch (_: TalkMemory.Unreadable) { TalkMemory.Lying(isWhole = false) }

    /** What is being written to several, as the draft of a talk. */
    fun loadDraft(): String = try { notes.loadBeside(TalkMemory.TO_SEVERAL).orEmpty() } catch (_: TalkMemory.Unreadable) { "" }
    fun saveDraft(text: String): Boolean = notes.saveBeside(TalkMemory.TO_SEVERAL, text.ifEmpty { null })

    private fun read(it: JSONObject) = ToSeveral(it.text("text"), it.getString("line"), it.getLong("sent"), it.getJSONArray("ones").objects().map(::one), it.text("pairing"),
        it.optJSONArray("owed")?.let { ids -> List(ids.length()) { UUID.fromString(ids.getString(it)) } }.orEmpty(), it.optLong("called", it.getLong("sent")), if (it.has("steady")) it.getLong("steady") else null, it.optInt("start", -1))
    private fun one(it: JSONObject) = ToSeveral.One(AgentId(it.getString("pin"), it.getString("process")), UUID.fromString(it.getString("id")), it.getBoolean("tried"), it.text("end")?.let { name -> endOf(name, it) }, it.text("talk"))
    private fun endOf(name: String, of: JSONObject): ToSeveral.End = when (name) {
        "has" -> ToSeveral.End.Has
        "waits" -> ToSeveral.End.Waits(word<Refusal.Why>(of.text("why")) ?: Refusal.Why.UNKNOWN, of.getLong("until"))
        "back" -> ToSeveral.End.Back(word<Kept.Why>(of.text("why")) ?: Kept.Why.UNCERTAIN)
        "not" -> ToSeveral.End.Not(word<ToSeveral.Why>(of.text("why")) ?: throw JSONException("why"))
        "taken_back" -> ToSeveral.End.TakenBack
        else -> throw JSONException("end")
    }

    private fun written(it: ToSeveral): JSONObject = JSONObject().put("line", it.line).put("sent", it.sentMs).put("called", it.calledMs).put("ones", JSONArray(it.ones.map(::written))).apply { it.text?.let { text -> put("text", text) }; it.pairing?.let { pairing -> put("pairing", pairing) }; it.steadyMs?.let { steady -> put("steady", steady) }; if (it.start >= 0) put("start", it.start); if (it.owed.isNotEmpty()) put("owed", JSONArray(it.owed.map(UUID::toString))) }
    private fun written(it: ToSeveral.One): JSONObject = JSONObject().put("id", it.id.toString()).put("pin", it.agent.pin).put("process", it.agent.process).put("tried", it.tried).apply {
        it.talk?.let { talk -> put("talk", talk) }
        when (val end = it.end) {
            null -> Unit
            ToSeveral.End.Has -> put("end", "has")
            is ToSeveral.End.Waits -> put("end", "waits").put("why", nameOf(end.why)).put("until", end.untilMs)
            is ToSeveral.End.Back -> put("end", "back").put("why", nameOf(end.why))
            is ToSeveral.End.Not -> put("end", "not").put("why", nameOf(end.why))
            ToSeveral.End.TakenBack -> put("end", "taken_back")
        }
    }
    private fun nameOf(word: Enum<*>) = word.name.lowercase(Locale.ROOT)

    private companion object {
        const val NAME = "several"
    }
}
