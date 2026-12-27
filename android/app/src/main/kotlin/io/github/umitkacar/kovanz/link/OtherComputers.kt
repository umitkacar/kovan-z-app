package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.Round
import io.github.umitkacar.kovanz.talk.CameBack
import io.github.umitkacar.kovanz.talk.TalkRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the phone knows of a computer that is not open: this, and in which projects its agents work ([ProjectWord]). No name of an agent, no question, no folder. Only for a message of
 * mine that came back the name of its agent is known as well, and stands beside the message until that goes ([CameBack]). */
sealed interface Glance {
    /** How many agents wait for the person there. */
    data class Answers(val waiting: Int, /** False: there may be more, for something there could not be read. */ val isWhole: Boolean = true, /** So many of them stand still because their last turn failed. */ val failed: Int = 0,
        /** False: something may wait there that is on the page of nobody who waits, a handoff for example. */ val isOnPages: Boolean = true) : Glance
    data object Silent : Glance
    /** It answers, and not with a reading: that it does not know this phone, for example. Whoever opens it reads what is the matter. */
    data object Unclear : Glance
}

/** Who waits on a computer that is not open, as far as the round may say it. What is too old says nothing: after a pocket a number can be of an hour ago. */
sealed interface There {
    /** The agents are not known, only how many, and how many of them have [failed]. With [isWhole] false it is at least so many. */
    data class Some(val many: Int, val isWhole: Boolean, val failed: Int = 0) : There
    /** It has said so itself, everything there was read, and its Inbox has nothing either. */
    data object Nobody : There
    /** No agent was found, and something could not be read or waits in the Inbox alone. */
    data object Perhaps : There
    data object Silent : There
    /** It has something to tell first: that it does not know this phone, for example. */
    data object Unclear : There
    /** Not asked yet, or too long ago. */
    data object Unknown : There

    companion object {
        fun of(glance: Glance?): There = when (glance) {
            is Glance.Answers -> if (glance.waiting > 0) Some(glance.waiting, glance.isWhole, glance.failed) else if (glance.isWhole && glance.isOnPages) Nobody else Perhaps
            Glance.Silent -> Silent
            Glance.Unclear -> Unclear
            null -> Unknown
        }
    }
}

/**
 * Looks at the computers that are not open, now and then (OtherComputers of the iPhone app). Of each reading only the count is kept here, and
 * the words of the projects; in memory alone. The line has the last lists with their names, to hear in one word that nothing is new, until the
 * app leaves the front ([forgets]). For the main thread only.
 */
class OtherComputers(/** A clock that only goes on, also while the phone sleeps. */ private val now: () -> Long = SystemClock::elapsedRealtime, private val connect: (PairedComputer) -> Line) {
    interface Line {
        suspend fun look(): Computer.Look
        /** My messages that waited there. Null: none are looked for. */
        val back: CameBack? get() = null
        /** Whoever was wanted back there of a message to several is asked for. */
        suspend fun asksForTheWanted() {}
        /** For the page of what they said, and for nothing else. */
        suspend fun talk(agent: AgentId): TalkRead = TalkRead.Lost
        /** The last lists that came over it. */
        fun forgets() {}
        fun close()
    }

    private class Known(val key: String, val line: Line) { val isAsked = MutableStateFlow(false) }
    private val known = mutableMapOf<String, Known>()

    /** By computer. One that is not in it has not answered yet, or was not asked. */
    var glances by mutableStateOf(emptyMap<String, Glance>()); private set
    /** By computer, when its glance was asked for. What it says is of that moment, and not of the one in which it came. */
    private var askedAt by mutableStateOf(emptyMap<String, Long>())
    /** What came back from each, by computer. */
    var messages by mutableStateOf(emptyMap<String, CameBack>()); private set
    val somebodyWaits: Boolean get() = glances.values.any { it is Glance.Answers && it.waiting > 0 }

    /** Who waits there. [sinceMs]: an answer that was asked for before that moment is none. */
    fun there(id: String, sinceMs: Long = now() - FRESH_MS): There = There.of(glances[id]?.takeIf { (askedAt[id] ?: Long.MIN_VALUE) >= sinceMs })

    /** For the outside: each reading by the pairing it came from. It keeps the count alone. Null: no reading came. */
    var counted: (pairing: String, List<Session>?) -> Unit = { _, _ -> }

    /** For the page of what they said, while it stands: each answer, and when it was asked for. Nothing of it is kept here. */
    var told: (pairing: String, Glance, List<Session>?, beganMs: Long) -> Unit = { _, _, _, _ -> }
    /** Her talk, from her own computer. Null: that pairing is not among the others now. */
    suspend fun talk(pairing: String, agent: AgentId): TalkRead? = known.values.firstOrNull { it.key == pairing }?.line?.talk(agent)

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
        askedAt = askedAt.filterKeys { it in known }
        // What is too old goes from the page with the next look, also when nobody answers.
        projects = projects.filter { (id, one) -> id in known && isFresh(one) }
        for (one in others) known.getOrPut(one.id) { Known(one.key, connect(one)) }
        val lines = known.mapNotNull { (id, one) -> one.line.back?.let { id to it } }.toMap()
        if (lines != messages) messages = lines
    }

    /** Asks all of them at the same time, or the one of this pairing [only], and nobody twice: whoever comes while one is asked waits for the same answer. */
    suspend fun look(others: List<PairedComputer>, only: String? = null): Unit = coroutineScope {
        are(others)
        for ((id, one) in known.toMap()) if (only == null || one.key == only) launch { ask(id, one) }
    }

    /** The app has left the front: no name of theirs stays in memory. The next look asks each for the whole list. */
    fun forgets() { for (one in known.values) one.line.forgets() }

    private suspend fun ask(id: String, one: Known) {
        if (one.isAsked.value) { one.isAsked.first { !it }; return }
        one.isAsked.value = true
        val beganMs = now()
        try {
            var sessions: List<Session>? = null
            val glance = glance { one.line.look().also { sessions = it.sessions } } ?: return
            // The same pairing still stands there, and nobody has opened it meanwhile.
            if (known[id] !== one) return
            glances = glances + (id to glance)
            askedAt = askedAt + (id to beganMs)
            counted(one.key, sessions)
            told(one.key, glance, sessions, beganMs)
            val words = sessions?.flatMap { it.panes }?.mapNotNull { it.reach?.project }?.toSet()
            if (words != null) projects = projects + (id to Projects(words, now()))
            // It does not know this phone any more, for example.
            else if (glance == Glance.Unclear) projects = projects - id
            // The last: it asks once more, and somebody may open that computer meanwhile.
            if (sessions != null) { one.line.back?.look(); one.line.asksForTheWanted() } else one.line.back?.endsTheOld()
        } finally { one.isAsked.value = false }
    }

    private suspend fun glance(look: suspend () -> Computer.Look): Glance? = try {
        val look = look()
        look.sessions.let { Glance.Answers(HiveCall.count(it), HiveCall.isWhole(it), HiveCall.waiting(it).count { (_, pane) -> pane.hasFailed }, Round.isOnPages(HiveReading().read(it, 0, inbox = look.inbox))) }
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
