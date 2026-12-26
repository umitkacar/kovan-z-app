package io.github.umitkacar.kovanz.answers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.objects
import io.github.umitkacar.kovanz.contract.text
import io.github.umitkacar.kovanz.contract.word
import io.github.umitkacar.kovanz.happened.pageOf
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.talk.AnswerBook
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * One answer that the person gave from this phone. It says what was tapped and never what came of it. The command, the words of the question
 * and every path are left out on purpose: a command can hold a password, and they stand at the computer.
 */
data class MyAnswer(val id: UUID, val atMs: Long, /** What she was called then. */ val name: String, /** The way to her page, while this very program of hers runs. */ val agent: AgentId, /** Null: the computer did not say it. */ val tool: String?, val said: Said, val fate: Fate) {
    enum class Said {
        ALLOWED, FOR_GOOD, DENIED, OTHER;

        companion object {
            fun of(role: Question.Role) = when (role) {
                Question.Role.ALLOW -> ALLOWED
                Question.Role.ALWAYS -> FOR_GOOD
                Question.Role.DENY -> DENIED
                Question.Role.OTHER -> OTHER
            }
        }
    }

    enum class Fate {
        ARRIVED, NOT_ARRIVED, UNKNOWN;

        companion object {
            /** Null: nothing left the phone. */
            fun of(result: AnswerResult?) = when (result) {
                AnswerResult.SENT -> ARRIVED
                AnswerResult.NO_ANSWER, AnswerResult.UNCERTAIN -> UNKNOWN
                else -> NOT_ARRIVED
            }
        }
    }
}

/**
 * The answers to the agents of one computer, the latest first, for seven days. They lie beside the notes of its talks: no backup takes them
 * along, and they go when it is unpaired. Only Android has this list. For the main thread only.
 */
class MyAnswers(private val notes: TalkMemory, private val nowMs: () -> Long = System::currentTimeMillis) {
    var all by mutableStateOf<List<MyAnswer>>(emptyList()); private set
    /** False: what lies on the disk could not be read yet, and nothing is written over it. */
    private var isRead = false

    init { synchronized(lock) { read() } }

    /** For the one card of [agent]. */
    fun of(agent: AgentId, name: () -> String): AnswerBook = object : AnswerBook {
        override fun begins(question: Question, choice: Question.Choice): UUID {
            // Until a word comes nobody knows it, also when the app ends before.
            val one = MyAnswer(UUID.randomUUID(), nowMs(), name(), agent, question.tool, MyAnswer.Said.of(choice.role), MyAnswer.Fate.UNKNOWN)
            all = listOf(one) + all
            save()
            return one.id
        }

        override fun ends(id: UUID, result: AnswerResult?) {
            // The person may have had all of them forgotten meanwhile.
            if (all.none { it.id == id }) return
            all = all.map { if (it.id == id) it.copy(fate = MyAnswer.Fate.of(result)) else it }
            save()
        }
    }

    /** False: they lie on the disk still, and stand on the page. */
    fun forgetAll(): Boolean = synchronized(lock) {
        if (!notes.saveBeside(NAME, null)) return false
        isRead = true
        all = emptyList()
        true
    }

    fun dropOld() { if (all.young(nowMs()).size != all.size || !isRead) save() }

    private fun read() {
        if (isRead) return
        val old = try { notes.loadBeside(NAME) } catch (_: TalkMemory.Unreadable) { return }
        isRead = true
        all = (all + rows(old)).young(nowMs())
    }

    private fun save() = synchronized(lock) {
        read()
        all = all.young(nowMs())
        // What cannot be written now goes with the next answer.
        if (isRead) notes.saveBeside(NAME, written(all))
    }

    companion object {
        private const val NAME = "answers"
        private const val DAY_MS = 24 * 3_600_000L
        const val KEPT_MS = 7 * DAY_MS
        const val MOST = 500
        /** A computer that is not open is looked through beside the main thread. */
        private val lock = Any()

        /** Also where nobody opens that computer any more. What cannot be read as a list says no age, so it goes too. */
        fun dropOld(notes: TalkMemory, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
            val old = try { notes.loadBeside(NAME) } catch (_: TalkMemory.Unreadable) { null } ?: return
            val left = written(rows(old).young(nowMs))
            if (left != old) notes.saveBeside(NAME, left)
        }

        /** One from tomorrow was written by a clock that was wrong, and would stay for longer than it may. */
        private fun List<MyAnswer>.young(nowMs: Long) = filter { nowMs - it.atMs in -DAY_MS..<KEPT_MS }.take(MOST)

        private fun rows(text: String?): List<MyAnswer> = try { text?.let { JSONObject(it).getJSONArray("answers").objects().map(::row) }.orEmpty() }
        catch (_: JSONException) { emptyList() } catch (_: IllegalArgumentException) { emptyList() } catch (_: NotTheContract) { emptyList() }

        private fun row(it: JSONObject) = MyAnswer(
            UUID.fromString(it.getString("id")), it.getLong("at"), it.getString("name"), AgentId(it.getString("pin"), it.getString("process")), it.text("tool"),
            word<MyAnswer.Said>(it.getString("said")) ?: throw JSONException("said"), word<MyAnswer.Fate>(it.getString("fate")) ?: throw JSONException("fate"),
        )

        private fun written(all: List<MyAnswer>): String? = if (all.isEmpty()) null else JSONObject().put("answers", JSONArray(all.map { one ->
            JSONObject().put("id", one.id.toString()).put("at", one.atMs).put("name", one.name).put("pin", one.agent.pin).put("process", one.agent.process)
                .put("said", one.said.name.lowercase(Locale.ROOT)).put("fate", one.fate.name.lowercase(Locale.ROOT)).apply { one.tool?.let { put("tool", it) } }
        })).toString()
    }
}

/** What the hive calls her now. Empty: she is not in this reading. */
internal fun List<Session>.nameOf(agent: AgentId): String = pageOf(agent)?.let { (session, pane) -> session.labels[pane.id] }.orEmpty()
