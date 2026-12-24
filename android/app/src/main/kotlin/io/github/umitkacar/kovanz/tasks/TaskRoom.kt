package io.github.umitkacar.kovanz.tasks

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.talk.FileBasket
import io.github.umitkacar.kovanz.talk.FilePlace
import io.github.umitkacar.kovanz.talk.FileWay
import io.github.umitkacar.kovanz.talk.PhotoPress
import io.github.umitkacar.kovanz.talk.TalkMemory.KeptFile
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** What became of a new task. */
sealed interface GiveResult {
    data class Given(val task: Task) : GiveResult
    /** Nothing was started. */
    data object NoProject : GiveResult
    /** One of its files is not on the computer any more. */
    data object NoFile : GiveResult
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
            Refusal.Kind.NO_FILE -> NoFile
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
    /** The same [id] makes one task only. [files] are on the computer already. */
    suspend fun give(text: String, project: String, id: UUID, files: List<UUID>): GiveResult
    suspend fun drop(task: String): RemoveResult
    suspend fun forget(task: String): RemoveResult
}

/**
 * The page of the tasks, without a picture and without words: what is there, and the one new task that is being given
 * (TaskRoom of the iPhone app at 38a59a30). For the main thread only.
 */
class TaskRoom(
    private val way: TaskWay,
    /** Null: tasks without files. */
    fileWay: FileWay? = null, press: PhotoPress = PhotoPress { null }, private val pauseMs: Long = 1_000,
    /** For what must not end with a page: a photo that is on its way. Null: nothing lives longer than the page. */
    val scope: CoroutineScope? = null,
    /** What tells this computer from every other one. */
    private val computer: String = "",
    /** Whether the door of the app is open. */
    private val isOpen: () -> Boolean = { true },
) : FilePlace() {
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

    private class Draft(val text: String, val project: String, val files: List<UUID>, val id: UUID = UUID.randomUUID()) {
        /** A try of it got no answer, so it may have been made. */
        var isDoubtful = false
    }
    /** The task that is being given keeps its id until the computer has spoken, also when the person asks again. */
    private var draft: Draft? = null

    /** Photos and files that go with the new task. They stay as long as its text does. */
    internal override val basket = FileBasket(fileWay, press, pauseMs)
    val files: List<FileBasket.Attachment> get() = basket.files
    val limits: FileLimits? get() = basket.limits
    /** Files of a try whose answer was lost. An agent may be reading them, so the computer is not told to throw them away. */
    private val perhapsGiven = mutableSetOf<UUID>()

    /** The page for a new task stands before the person. */
    var isShown by mutableStateOf(false)
    /** Android has ended the app while so many were on their way, and the person has not been told yet. */
    var notArrived by mutableStateOf(0)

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

    // Files of the new task

    /** Asked at each opening of the page: the program on the computer may be a newer one by now. False: it has not said anything. */
    suspend fun askForFiles(): Boolean = basket.ask()

    /** False: the computer would start the task without them, or takes none at all. */
    val takesFiles: Boolean get() = limits?.withTasks == true
    /** So many go with one task. */
    override val mostFiles: Int get() = if (takesFiles) limits?.withWords ?: 0 else 0
    /** How many more go with this task. */
    val placesLeft: Int get() = if (giving != Giving.Sending) maxOf(0, mostFiles - files.size) else 0

    override suspend fun opens() {
        snapshotFlow { isOpen() && isShown && basket.hasSaid && giving != Giving.Sending }.first { it }
        forgetRefusal()
    }
    suspend fun retry(id: UUID) = basket.retry(id)
    fun canRetry(id: UUID): Boolean = basket.canRetry(id)
    suspend fun detach(id: UUID) {
        if (giving == Giving.Sending) return
        forgetRefusal()
        basket.detach(id, forgets = id !in perhapsGiven)
    }

    /** Tells this room from one that comes after Android has ended the app. */
    private val life = UUID.randomUUID().toString()

    /**
     * What a page keeps while Android ends the app: the project that the person has marked, the files that the computer has, how many had
     * not arrived, and the task that may have been made. Without its id the same words would make a second one.
     */
    val kept: List<String> get() {
        val doubt = if (giving == Giving.Sending) draft else draft?.takeIf { it.isDoubtful }
        val there = basket.arrived
        val task = if (doubt == null) List(4) { "" } else listOf(doubt.id.toString(), doubt.project, doubt.text, doubt.files.joinToString(","))
        return listOf(computer, life, chosen.orEmpty(), basket.missing.toString()) + task + there.flatMap { listOf(it.id.toString(), it.name, it.kind.name) }
    }

    /** The text has come back into a new room, and this was beside it. What belongs to another computer is not at this one. */
    fun bringBack(kept: List<String>) {
        // What the person has just chosen can be here before it.
        if (kept.size < KEPT || kept[0] != computer || kept[1] == life || draft != null || files.any { it.state != FileBasket.Attachment.State.Coming }) return
        basket.bring(kept.drop(KEPT).chunked(3) { (id, name, kind) -> KeptFile(UUID.fromString(id), name, FileKind.entries.firstOrNull { it.name == kind } ?: FileKind.OTHER) })
        chosen = kept[2].ifEmpty { null }
        notArrived = kept[3].toInt()
        val (id, project, text, its) = kept.subList(4, KEPT)
        if (id.isEmpty()) return
        draft = Draft(text, project, its.split(",").filter { it.isNotEmpty() }.map(UUID::fromString), UUID.fromString(id)).also(::doubt)
        giving = Giving.Unsure
    }

    /** Everything for the new task is there: words that can be given, and all of its files. */
    fun canGive(text: String): Boolean = giving != Giving.Sending && isGivable(text) && basket.isWhole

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
     * True when the task is at the computer. The same text for the same project with the same files keeps its id until then, so a
     * second try after a broken line never makes a second task.
     */
    suspend fun give(text: String, project: String): Boolean {
        if (!canGive(text)) return false
        val ids = files.map { it.id }
        val task = draft?.takeIf { it.text == text && it.project == project && it.files == ids } ?: Draft(text, project, ids).also { draft = it }
        giving = Giving.Sending
        var result: GiveResult = GiveResult.NoAnswer
        try {
            for (attempt in 1..TRIES) {
                result = way.give(text, project, task.id, ids)
                // Both are said before the computer looks the task up. About a try whose answer was lost they say nothing.
                if (task.isDoubtful && (result == GiveResult.Clock || result == GiveResult.NotAllowed)) result = GiveResult.NoAnswer
                if (result == GiveResult.NoAnswer) doubt(task)
                if (result != GiveResult.NoAnswer || attempt == TRIES) break
                delay(pauseMs)
            }
            when (result) {
                is GiveResult.Given -> {
                    isGiven()
                    if (tasks.none { it.id.equals(result.task.id, ignoreCase = true) }) tasks = listOf(result.task) + tasks
                    return true // at once: whoever shows the page takes the text away before anything can end it, and reads the list then
                }
                GiveResult.NoAnswer -> {
                    // Perhaps only the word was lost. If the task is on the list, it is given.
                    refresh()
                    if (tasks.any { it.id.equals(task.id.toString(), ignoreCase = true) }) { isGiven(); return true }
                    giving = Giving.Unsure
                }
                else -> {
                    if (result == GiveResult.NoFile) basket.lose()
                    giving = Giving.Failed(result)
                }
            }
        } catch (e: CancellationException) {
            // The page went away while the word was on its way. The draft keeps its id, so sending it again makes no second one.
            if (giving == Giving.Sending) { doubt(task); giving = Giving.Unsure }
            throw e
        }
        return false
    }

    /** It may have been made. */
    private fun doubt(task: Draft) {
        task.isDoubtful = true
        perhapsGiven += task.files
    }

    private fun isGiven() {
        draft = null
        giving = Giving.Ready
        basket.take()
    }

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
        /** So many words stand before the files in [kept]. */
        private const val KEPT = 8
        /** At most this many letters; the same limit as for a message. */
        const val LONGEST = 4_000

        /** Something is in the text, and it is not too long. */
        fun isGivable(text: String): Boolean = text.isNotBlank() && text.codePointCount(0, text.length) <= LONGEST
    }
}
