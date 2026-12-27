package io.github.umitkacar.kovanz.agents

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What became of the wish for a new agent. */
sealed interface BeginResult {
    /** She runs. Null: the computer cannot name her yet, and the next reading has her. */
    data class Began(val agent: Task.Agent?) : BeginResult
    /** Nothing was started. */
    data object NoProject : BeginResult
    data object TooMany : BeginResult
    /** Nothing was started: the computer has found no Claude Code. */
    data object NoClaude : BeginResult
    data object NotAllowed : BeginResult
    data object Clock : BeginResult
    /** Nothing was started: the tap was too old when it arrived. */
    data object Late : BeginResult
    /** Nothing was started: the program on the computer is older than this. */
    data object OldHost : BeginResult
    /** Nothing was sent: the phone could not sign. */
    data object Unsigned : BeginResult
    /** Nothing was sent: the computer was not there. */
    data object NotReached : BeginResult
    /** Nothing was sent: the phone could not save the number of the start. */
    data object NotKept : BeginResult
    /** The line broke before the word came. The same id may be sent again: it starts one agent only. */
    data object NoAnswer : BeginResult
    /** The computer has answered, and KOVAN there has not. As good as no answer, and the person has somewhere to look. */
    data object KovanFailed : BeginResult

    companion object {
        /** Whatever this app does not understand is [NoAnswer]: nobody knows then whether she was started. */
        fun of(reply: Reply): BeginResult = when (reply.refusal?.kind) {
            null -> try { Began(Task.Agent.begun(reply)) } catch (_: NotTheContract) { NoAnswer }
            // An older computer says "over" for the same thing: here there is nothing that could be over.
            Refusal.Kind.NOT_READY -> if (reply.refusal.why == Refusal.Why.LATE || reply.refusal.why == Refusal.Why.OVER) Late else NotAllowed
            Refusal.Kind.NO_PROJECT -> NoProject
            Refusal.Kind.TOO_MANY -> TooMany
            Refusal.Kind.NO_CLAUDE -> NoClaude
            Refusal.Kind.NOT_FOUND -> OldHost
            Refusal.Kind.REFUSED, Refusal.Kind.BAD_REQUEST, Refusal.Kind.PAIRING_REFUSED, Refusal.Kind.UNAUTHORIZED -> NotAllowed
            Refusal.Kind.CLOCK -> Clock
            Refusal.Kind.KOVAN_FAILED -> KovanFailed
            else -> NoAnswer
        }
    }
}

/** The folders in which an agent can start. */
sealed interface FoldersRead {
    data class Page(val projects: List<Project>) : FoldersRead
    /** The program on the computer knows no folders. */
    data object OldHost : FoldersRead
    /** Nobody was asked: the phone could not sign. */
    data object Unsigned : FoldersRead
    data object Lost : FoldersRead
}

/** The beginning and the end of an agent. Nothing here throws but the end of the page (cancellation), and nothing is tried again by itself. */
interface AgentWay {
    suspend fun folders(): FoldersRead
    /** The same [id] starts one agent only. [tap]: when the person asked for her. */
    suspend fun begin(project: String, id: UUID, tap: Tap): BeginResult
    /** [seen] is how she stood when the person decided. The same [id] counts only once. [tap]: when they did. */
    suspend fun close(agent: AgentId, seen: String, id: UUID, tap: Tap): CloseResult
}

/**
 * The page for a new agent, without a picture and without words: a folder, whether she will ask there, and one start (Beginning of the
 * iPhone app). It outlives the page: a start that is on its way goes on when the phone is turned. For the main thread only.
 */
class Beginning(private val way: AgentWay, internal val drafts: Beginnings = Beginnings(), private val pauseMs: Long = 1_000, private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    sealed interface Phase {
        data object Looking : Phase
        data object Ready : Phase
        data object OldHost : Phase
        /** The folders could not be read. */
        data object Silent : Phase
        /** The folders could not be read: the phone could not sign. */
        data object Unsigned : Phase
        /** She would work without asking, or nobody can tell. That takes a tap of its own. */
        data object Warns : Phase
        data object Sending : Phase
        /** Nothing was started, and why. */
        data class Failed(val why: BeginResult) : Phase
        /** Nobody knows whether it arrived. Once more is safe: it is one agent only. */
        data object Unsure : Phase
        data class Began(val agent: Task.Agent?) : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.Looking)
        private set
    var projects by mutableStateOf<List<Project>>(emptyList())
        private set
    var chosen by mutableStateOf<String?>(null)
        private set
    /** The computer spoke the last time, and KOVAN there did not: the connection check knows more. */
    var kovanFailed by mutableStateOf(false)
        private set

    /** Nobody looks at the page any more, so nobody is led to whoever begins. */
    private var isLeft = false

    /** Null when nothing is chosen, or the folder has left the list. */
    val target: Project? get() = projects.firstOrNull { it.id == chosen }
    val isBusy: Boolean get() = phase == Phase.Looking || phase == Phase.Sending
    private val isOver: Boolean get() = phase is Phase.Began
    /** Nobody knows whether she started in the chosen folder. To read the folders anew does not answer that. */
    private val isInDoubt: Boolean get() = chosen?.let { drafts[it] }?.isDoubtful == true

    /** The page opens, or is there again after a turn of the phone. What the person chose there, and a start on its way, stay. */
    suspend fun enter(last: String?) {
        if ((isLeft || phase == Phase.Looking) && phase != Phase.Sending) {
            drafts.pageOpens()
            if (phase == Phase.Unsure && !isInDoubt) phase = Phase.Looking
        }
        isLeft = false
        if (phase == Phase.Looking) look(last)
    }

    /** Reads the folders. [last]: the folder of the last time. */
    suspend fun look(last: String?) {
        if (phase == Phase.Sending || isOver) return
        phase = Phase.Looking
        phase = when (val read = way.folders()) {
            is FoldersRead.Page -> {
                projects = read.projects
                chosen = (projects.firstOrNull { it.id == last } ?: projects.firstOrNull())?.id
                if (isInDoubt) Phase.Unsure else Phase.Ready
            }
            FoldersRead.OldHost -> Phase.OldHost
            FoldersRead.Unsigned -> if (isInDoubt) Phase.Unsure else Phase.Unsigned
            FoldersRead.Lost -> if (isInDoubt) Phase.Unsure else Phase.Silent
        }
    }

    /** The person leaves the page. What is on its way goes on, and the next one begins anew, but for a start that nobody is certain of. */
    fun leave() { isLeft = true; if (phase != Phase.Sending && phase != Phase.Unsure) phase = Phase.Looking }

    fun choose(project: String) {
        if (isBusy || isOver) return
        chosen = project
        phase = if (isInDoubt) Phase.Unsure else Phase.Ready
    }

    /**
     * One tap. The folder is read anew right before: what stood on the glass may be old. Where she would not ask, the first tap only
     * says so, and the second one counts for that word alone.
     */
    suspend fun start() {
        val seen = target
        if (isBusy || isOver || seen == null) return
        // Another page of this computer has heard the word meanwhile. A new id would be a second wish that nobody has made.
        if (phase == Phase.Unsure && !isInDoubt) return look(chosen)
        val hasSaidYes = phase == Phase.Warns || phase == Phase.Unsure
        // What was told of the folder when the person said yes: on the glass now, or when the start that is in doubt was made.
        val word = if (phase == Phase.Unsure) drafts[seen.id]?.asks else seen.asks
        phase = Phase.Sending
        // Before the folders are read: that can take as long as a call does.
        val tap = Tap(nowMs())
        kovanFailed = false
        try {
            val end = started(hasSaidYes, word, tap)
            phase = if (isLeft && end is Phase.Began) Phase.Looking else end
        } catch (e: CancellationException) {
            // Before the first try nothing has left the phone.
            phase = if (isInDoubt) Phase.Unsure else Phase.Ready
            throw e
        }
    }

    private suspend fun started(hasSaidYes: Boolean, word: Boolean?, tap: Tap): Phase {
        val now = way.folders()
        if (now !is FoldersRead.Page) return if (isInDoubt) Phase.Unsure else Phase.Failed(if (now == FoldersRead.Unsigned) BeginResult.Unsigned else BeginResult.NoAnswer)
        projects = now.projects
        val project = target ?: return Phase.Failed(BeginResult.NoProject)
        if (project.asks != true && !(hasSaidYes && project.asks == word)) return Phase.Warns
        // Another word about the same folder is still the same wish: a new id could start a second one beside the first.
        var start = (drafts[project.id] ?: Beginnings.Draft()).copy(asks = project.asks)
        /** Only over the same start: meanwhile another page may have begun anew there. */
        fun keep(end: Beginnings.Draft?) { if (drafts[project.id]?.id == start.id) drafts[project.id] = end }
        val before = drafts[project.id]
        // For whoever comes back before the word does, also after Android has ended the app. Without its number on the disk nobody is asked for: the next run would start a second one.
        drafts[project.id] = start.copy(isDoubtful = true)
        if (!drafts.areKept()) {
            keep(before)
            return if (start.isDoubtful) Phase.Unsure else Phase.Failed(BeginResult.NotKept)
        }
        var result: BeginResult = BeginResult.NoAnswer
        var runs = false
        for (attempt in 1..TRIES) {
            result = way.begin(project.id, start.id, tap)
            kovanFailed = result == BeginResult.KovanFailed
            // About a try whose answer was lost these say nothing.
            if (kovanFailed || start.isDoubtful && result in ABOUT_THIS_TRY) result = BeginResult.NoAnswer
            if (result == BeginResult.NoAnswer) start = start.copy(isDoubtful = true)
            // She runs, and the computer could not name her yet. The same id names her.
            if (result == UNNAMED) runs = true
            if (result != BeginResult.NoAnswer && result != BeginResult.NotReached && result != UNNAMED || attempt == TRIES) break
            delay(pauseMs)
        }
        // Whatever a later try has met, she runs.
        if (runs && result !is BeginResult.Began) { result = UNNAMED; kovanFailed = false }
        return when (result) {
            is BeginResult.Began -> { keep(null); Phase.Began(result.agent) }
            BeginResult.NoAnswer -> { keep(start); Phase.Unsure }
            // A no about the start itself comes only when this id has never started anybody: the doubt is over.
            else -> { keep(start.copy(isDoubtful = false)); Phase.Failed(result) }
        }
    }

    internal companion object {
        const val TRIES = 3
        private val UNNAMED = BeginResult.Began(null)
        private val ABOUT_THIS_TRY = setOf(BeginResult.Clock, BeginResult.Late, BeginResult.NotAllowed, BeginResult.Unsigned, BeginResult.NotReached)
    }
}
