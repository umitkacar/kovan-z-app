package io.github.umitkacar.kovanz.agents

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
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
    /** The line broke before the word came. The same id may be sent again: it starts one agent only. */
    data object NoAnswer : BeginResult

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
            else -> NoAnswer
        }
    }
}

/** The folders in which an agent can start. */
sealed interface FoldersRead {
    data class Page(val projects: List<Project>) : FoldersRead
    /** The program on the computer knows no folders. */
    data object OldHost : FoldersRead
    data object Lost : FoldersRead
}

/** The beginning and the end of an agent. Nothing here throws but the end of the page (cancellation), and nothing is tried again by itself. */
interface AgentWay {
    suspend fun folders(): FoldersRead
    /** The same [id] starts one agent only. */
    suspend fun begin(project: String, id: UUID): BeginResult
    /** [seen] is how she stood when the person decided. The same [id] counts only once. */
    suspend fun close(agent: AgentId, seen: String, id: UUID): CloseResult
}

/**
 * The page for a new agent, without a picture and without words: a folder, whether she will ask there, and one start (Beginning of the
 * iPhone app). It outlives the page: a start that is on its way goes on when the phone is turned. For the main thread only.
 */
class Beginning(private val way: AgentWay, private val pauseMs: Long = 1_000) {
    sealed interface Phase {
        data object Looking : Phase
        data object Ready : Phase
        data object OldHost : Phase
        /** The folders could not be read. */
        data object Silent : Phase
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

    private class Draft(val project: String) {
        val id: UUID = UUID.randomUUID()
        /** A try of it got no answer, so she may have been started. */
        var isDoubtful = false
    }
    /** The start keeps its id until the computer has spoken, also when the person asks again. */
    private var draft: Draft? = null
    /** Nobody looks at the page any more, so nobody is led to whoever begins. */
    private var isLeft = false

    /** Null when nothing is chosen, or the folder has left the list. */
    val target: Project? get() = projects.firstOrNull { it.id == chosen }
    val isBusy: Boolean get() = phase == Phase.Looking || phase == Phase.Sending
    private val isOver: Boolean get() = phase is Phase.Began

    /** The page opens, or is there again after a turn of the phone. What the person chose there, and a start on its way, stay. */
    suspend fun enter(last: String?) {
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
                Phase.Ready
            }
            FoldersRead.OldHost -> Phase.OldHost
            FoldersRead.Lost -> Phase.Silent
        }
    }

    /** The person leaves the page. What is on its way goes on, and the next one begins anew, but for a start that nobody is certain of. */
    fun leave() { isLeft = true; if (phase != Phase.Sending && phase != Phase.Unsure) phase = Phase.Looking }

    fun choose(project: String) {
        if (isBusy || isOver) return
        chosen = project
        phase = Phase.Ready
    }

    /**
     * One tap. The folder is read anew right before: what stood on the glass may be old. Where she would not ask, the first tap only
     * says so, and the second one counts for that word alone.
     */
    suspend fun start() {
        val seen = target
        if (isBusy || isOver || seen == null) return
        val hasSaidYes = phase == Phase.Warns || phase == Phase.Unsure
        phase = Phase.Sending
        try {
            val end = started(seen, hasSaidYes)
            phase = if (isLeft && end is Phase.Began) Phase.Looking else end
        } catch (e: CancellationException) {
            draft?.isDoubtful = true
            phase = Phase.Unsure
            throw e
        }
    }

    private suspend fun started(seen: Project, hasSaidYes: Boolean): Phase {
        val now = way.folders() as? FoldersRead.Page ?: return if (draft?.isDoubtful == true) Phase.Unsure else Phase.Failed(BeginResult.NoAnswer)
        projects = now.projects
        val project = target ?: return Phase.Failed(BeginResult.NoProject)
        if (project.asks != true && !(hasSaidYes && project.asks == seen.asks)) return Phase.Warns
        val start = draft?.takeIf { it.project == project.id } ?: Draft(project.id).also { draft = it }
        var result: BeginResult = BeginResult.NoAnswer
        var runs = false
        for (attempt in 1..TRIES) {
            result = way.begin(project.id, start.id)
            // These are about this try alone. About a try whose answer was lost they say nothing.
            if (start.isDoubtful && (result == BeginResult.Clock || result == BeginResult.Late || result == BeginResult.NotAllowed)) result = BeginResult.NoAnswer
            if (result == BeginResult.NoAnswer) start.isDoubtful = true
            // She runs, and the computer could not name her yet. The same id names her.
            if (result == UNNAMED) runs = true
            if (result != BeginResult.NoAnswer && result != UNNAMED || attempt == TRIES) break
            delay(pauseMs)
        }
        if (runs && result == BeginResult.NoAnswer) result = UNNAMED
        return when (result) {
            is BeginResult.Began -> { draft = null; Phase.Began(result.agent) }
            BeginResult.NoAnswer -> Phase.Unsure
            else -> Phase.Failed(result)
        }
    }

    internal companion object {
        const val TRIES = 3
        private val UNNAMED = BeginResult.Began(null)
    }
}
