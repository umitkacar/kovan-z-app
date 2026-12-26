package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.talk.CameBack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the phone knows of a computer that is not open: this, and in which projects its agents work ([ProjectWord]). No name of an agent, no question, no folder. Only for a message of
 * mine that came back the name of its agent is known as well, and stands beside the message until that goes ([CameBack]). */
sealed interface Glance {
    /** How many agents wait for the person there. */
    data class Answers(val waiting: Int, /** False: there may be more, for something there could not be read. */ val isWhole: Boolean = true) : Glance
    data object Silent : Glance
    /** It answers, and not with a reading: that it does not know this phone, for example. Whoever opens it reads what is the matter. */
    data object Unclear : Glance
}

/**
 * Looks at the computers that are not open, now and then (OtherComputers of the iPhone app). Of each reading only the count is kept, and
 * the words of the projects; in memory alone. For the main thread only.
 */
class OtherComputers(/** A clock that only goes on, also while the phone sleeps. */ private val now: () -> Long = SystemClock::elapsedRealtime, private val connect: (PairedComputer) -> Line) {
    interface Line {
        suspend fun agents(): List<Session>
        /** My messages that waited there. Null: none are looked for. */
        val back: CameBack? get() = null
        fun close()
    }

    private class Known(val key: String, val line: Line) { val isAsked = MutableStateFlow(false) }
    private val known = mutableMapOf<String, Known>()

    /** By computer. One that is not in it has not answered yet, or was not asked. */
    var glances by mutableStateOf(emptyMap<String, Glance>()); private set
    /** What came back from each, by computer. */
    var messages by mutableStateOf(emptyMap<String, CameBack>()); private set
    val somebodyWaits: Boolean get() = glances.values.any { it is Glance.Answers && it.waiting > 0 }

    /** For the outside: each reading by the pairing it came from. It keeps the count alone. Null: no reading came. */
    var counted: (pairing: String, List<Session>?) -> Unit = { _, _ -> }

    private class Projects(val words: Set<ProjectWord>, val atMs: Long)
    private var projects by mutableStateOf(emptyMap<String, Projects>())

    /** Where else this project is open. A computer that is silent for a moment keeps its word until it is too old. */
    fun same(mine: ProjectWord?): List<SameProject> = if (mine == null) emptyList() else SameProject.found(mine, projects.filterValues(::isFresh).mapValues { it.value.words })
    private fun isFresh(one: Projects) = now() - one.atMs <= FRESH_MS

    /** Whoever is not among [others] any more, because it was opened, taken off or paired anew, is forgotten at once. */
    fun are(others: List<PairedComputer>) {
        val wanted = others.associate { it.id to it.key }
        for ((id, one) in known.toMap()) if (wanted[id] != one.key) { one.line.close(); known -= id }
        glances = glances.filterKeys { it in known }
        // What is too old goes from the page with the next look, also when nobody answers.
        projects = projects.filter { (id, one) -> id in known && isFresh(one) }
        for (one in others) known.getOrPut(one.id) { Known(one.key, connect(one)) }
        val lines = known.mapNotNull { (id, one) -> one.line.back?.let { id to it } }.toMap()
        if (lines != messages) messages = lines
    }

    /** Asks all of them at the same time, and nobody twice: whoever comes while one is asked waits for the same answer. */
    suspend fun look(others: List<PairedComputer>): Unit = coroutineScope {
        are(others)
        for ((id, one) in known.toMap()) launch { ask(id, one) }
    }

    private suspend fun ask(id: String, one: Known) {
        if (one.isAsked.value) { one.isAsked.first { !it }; return }
        one.isAsked.value = true
        try {
            var sessions: List<Session>? = null
            val glance = glance { one.line.agents().also { sessions = it } } ?: return
            // The same pairing still stands there, and nobody has opened it meanwhile.
            if (known[id] !== one) return
            glances = glances + (id to glance)
            counted(one.key, sessions)
            val words = sessions?.flatMap { it.panes }?.mapNotNull { it.reach?.project }?.toSet()
            if (words != null) projects = projects + (id to Projects(words, now()))
            // It does not know this phone any more, for example.
            else if (glance == Glance.Unclear) projects = projects - id
            // The last: it asks once more, and somebody may open that computer meanwhile.
            if (sessions != null) one.line.back?.look() else one.line.back?.endsTheOld()
        } finally { one.isAsked.value = false }
    }

    private suspend fun glance(agents: suspend () -> List<Session>): Glance? = try {
        agents().let { Glance.Answers(HiveCall.count(it), HiveCall.isWhole(it)) }
    } catch (e: CancellationException) { throw e } catch (e: NoAnswer) { if (e.why == NoAnswer.Why.WRONG_COMPUTER) Glance.Unclear else Glance.Silent } catch (e: NoSignature) {
        // Nobody looks, so nothing was asked.
        if (e.why == NoSignature.Why.AWAY) null else Glance.Unclear
    } catch (_: Exception) { Glance.Unclear }

    companion object {
        const val PAUSE_MS = 30_000L
        /** A word that is older says nothing any more. */
        const val FRESH_MS = 90_000L
    }
}
