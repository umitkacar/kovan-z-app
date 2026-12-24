package io.github.umitkacar.kovanz.tasks

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Task
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What became of a new task. */
sealed interface GiveResult {
    data class Given(val task: Task) : GiveResult
    /** Nothing was started. */
    data object NoProject : GiveResult
    data object BadText : GiveResult
    data object TooMany : GiveResult
    /** Nobody could begin it, and nothing was kept: the computer has found no Claude Code. */
    data object NoClaude : GiveResult
    data object NotAllowed : GiveResult
    data object Clock : GiveResult
    /** The line broke before the word came. The same id may be sent again: it makes one task only. */
    data object NoAnswer : GiveResult

    companion object {
        fun of(reply: Reply): GiveResult = when (reply.refusal?.kind) {
            null -> try { Given(Task.given(reply)) } catch (_: NotTheContract) { NoAnswer }
            Refusal.Kind.NO_PROJECT -> NoProject
            Refusal.Kind.BAD_TEXT, Refusal.Kind.BAD_REQUEST -> BadText
            Refusal.Kind.TOO_MANY -> TooMany
            Refusal.Kind.NO_CLAUDE -> NoClaude
            Refusal.Kind.CLOCK -> Clock
            Refusal.Kind.REFUSED, Refusal.Kind.PAIRING_REFUSED, Refusal.Kind.UNAUTHORIZED, Refusal.Kind.NOT_FOUND -> NotAllowed
            else -> NoAnswer
        }
    }
}

/** What became of taking a task back, or of deleting it. */
enum class RemoveResult {
    REMOVED,
    /** Too late to take it back, or too early to delete it. */
    UNDERWAY, NOT_ALLOWED, NO_ANSWER;

    companion object {
        fun of(reply: Reply): RemoveResult = when (reply.refusal?.kind) {
            null -> try { if (reply.isRemoved) REMOVED else NO_ANSWER } catch (_: NotTheContract) { NO_ANSWER }
            Refusal.Kind.BEGUN, Refusal.Kind.OPEN -> UNDERWAY
            Refusal.Kind.REFUSED, Refusal.Kind.PAIRING_REFUSED, Refusal.Kind.UNAUTHORIZED, Refusal.Kind.NOT_FOUND -> NOT_ALLOWED
            else -> NO_ANSWER
        }
    }
}

/** What a reading of the page brought. The tasks and their projects are read together. */
sealed interface TasksRead {
    data class Page(val tasks: List<Task>, val projects: List<Project>) : TasksRead
    /** The program on the computer is older than tasks. */
    data object OldHost : TasksRead
    data object Lost : TasksRead
}

/** The tasks of one computer. Nothing here throws but the end of the page (cancellation), and nothing is tried again by itself. */
interface TaskWay {
    suspend fun read(): TasksRead
    /** The same [id] makes one task only. */
    suspend fun give(text: String, project: String, id: UUID): GiveResult
    suspend fun drop(task: String): RemoveResult
    suspend fun forget(task: String): RemoveResult
}

/**
 * The page of the tasks, without a picture and without words: what is there, and the one new task that is being given
 * (TaskRoom of the iPhone app at 38a59a30). For the main thread only.
 */
class TaskRoom(private val way: TaskWay, private val pauseMs: Long = 1_000) {
    enum class Phase {
        STARTING, LIVE,
        /** The program on the computer knows no tasks yet. */
        OLD_HOST,
        /** The computer does not answer. What is shown is the last reading. */
        OLD,
    }

    sealed interface Giving {
        data object Ready : Giving
        data object Sending : Giving
        /** Nothing was started, and why. */
        data class Failed(val why: GiveResult) : Giving
        /** Nobody knows whether it arrived. The same task may be sent again: it is made only once. */
        data object Unsure : Giving
    }

    var phase by mutableStateOf(Phase.STARTING)
        private set
    var tasks by mutableStateOf<List<Task>>(emptyList())
        private set
    var projects by mutableStateOf<List<Project>>(emptyList())
        private set
    var giving by mutableStateOf<Giving>(Giving.Ready)
        private set
    /** The project that the person sees marked for a new task. It never moves by itself, whatever the list does. */
    var chosen by mutableStateOf<String?>(null)
        private set
    /** Tasks whose end is on its way, so that nobody touches them twice. */
    var leaving by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Readings can overlap. An older one never replaces what a newer one has brought. */
    private var issued = 0
    private var applied = 0

    private class Draft(val text: String, val project: String) {
        val id: UUID = UUID.randomUUID()
        /** A try of it got no answer, so it may have been made. */
        var isDoubtful = false
    }
    /** The task that is being given keeps its id until the computer has spoken, also when the person asks again. */
    private var draft: Draft? = null

    /** In the order in which a person needs them; empty groups are left out. What nobody knows stands with what is over. */
    val groups: List<Pair<Task.State, List<Task>>> get() {
        val shown = tasks.groupBy { if (it.state == Task.State.UNKNOWN || it.state == Task.State.OTHER) Task.State.DONE else it.state }
        return listOf(Task.State.NEEDS_YOU, Task.State.WORKING, Task.State.WAITING, Task.State.DONE).mapNotNull { state ->
            shown[state]?.let { some -> state to some.sortedWith(compareByDescending<Task> { it.sinceMs }.thenByDescending { it.id }) }
        }
    }

    fun projectOf(task: Task): Project? = projects.firstOrNull { it.id == task.project }

    /** Null when nothing is chosen, or the folder has left the list: then nothing can be given until the person chooses. */
    val target: Project? get() = projects.firstOrNull { it.id == chosen }

    fun choose(project: String) {
        chosen = project
        forgetRefusal()
    }

    /** The page for a new task opens: the project of the [last] time, or the one used last. From here on it stands still. */
    fun begin(last: String?) {
        chosen = (projects.firstOrNull { it.id == last } ?: projects.firstOrNull())?.id
        forgetRefusal()
    }

    suspend fun refresh() {
        val ticket = ++issued
        val read = way.read()
        if (ticket <= applied) return
        applied = ticket
        when (read) {
            // A list falls when one key stands in it twice.
            is TasksRead.Page -> { tasks = read.tasks.distinctBy { it.id.lowercase(Locale.ROOT) }; projects = read.projects; phase = Phase.LIVE }
            TasksRead.OldHost -> { tasks = emptyList(); projects = emptyList(); phase = Phase.OLD_HOST }
            TasksRead.Lost -> if (phase != Phase.OLD_HOST) phase = Phase.OLD
        }
    }

    /**
     * True when the task is at the computer. The same text for the same project keeps its id until then, so a second try after
     * a broken line never makes a second task.
     */
    suspend fun give(text: String, project: String): Boolean {
        if (giving == Giving.Sending || !canGive(text)) return false
        val task = draft?.takeIf { it.text == text && it.project == project } ?: Draft(text, project).also { draft = it }
        giving = Giving.Sending
        var result: GiveResult = GiveResult.NoAnswer
        try {
            for (attempt in 1..TRIES) {
                result = way.give(text, project, task.id)
                // Both are said before the computer looks the task up. About a try whose answer was lost they say nothing.
                if (task.isDoubtful && (result == GiveResult.Clock || result == GiveResult.NotAllowed)) result = GiveResult.NoAnswer
                if (result == GiveResult.NoAnswer) task.isDoubtful = true
                if (result != GiveResult.NoAnswer || attempt == TRIES) break
                delay(pauseMs)
            }
            when (result) {
                is GiveResult.Given -> {
                    isGiven()
                    if (tasks.none { it.id.equals(result.task.id, ignoreCase = true) }) tasks = listOf(result.task) + tasks
                    refresh()
                    return true
                }
                GiveResult.NoAnswer -> {
                    // Perhaps only the word was lost. If the task is on the list, it is given.
                    refresh()
                    if (tasks.any { it.id.equals(task.id.toString(), ignoreCase = true) }) { isGiven(); return true }
                    giving = Giving.Unsure
                }
                else -> giving = Giving.Failed(result)
            }
        } catch (e: CancellationException) {
            // The page went away while the word was on its way. The draft keeps its id, so sending it again makes no second one.
            if (giving == Giving.Sending) { task.isDoubtful = true; giving = Giving.Unsure }
            throw e
        }
        return false
    }

    private fun isGiven() { draft = null; giving = Giving.Ready }

    /** The person changes the text or leaves: an old refusal is not about the new one. */
    fun forgetRefusal() { if (giving != Giving.Sending) giving = Giving.Ready }

    /** Takes a waiting task back, or deletes one that is over. Returns what the person has to know, or null. */
    suspend fun remove(task: Task): RemoveResult? {
        if (!task.canBeDropped && !task.canBeForgotten || task.id in leaving) return null
        leaving = leaving + task.id
        try {
            val result = if (task.canBeDropped) way.drop(task.id) else way.forget(task.id)
            if (result == RemoveResult.REMOVED) tasks = tasks.filter { it.id != task.id }
            refresh()
            return result.takeIf { it != RemoveResult.REMOVED }
        } finally { leaving = leaving - task.id }
    }

    companion object {
        internal const val TRIES = 3
        /** At most this many letters; the same limit as for a message. */
        const val LONGEST = 4_000

        /** A text that can be given: something is in it, and it is not too long. */
        fun canGive(text: String): Boolean = text.isNotBlank() && text.codePointCount(0, text.length) <= LONGEST
    }
}
