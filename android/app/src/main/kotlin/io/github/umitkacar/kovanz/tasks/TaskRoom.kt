package io.github.umitkacar.kovanz.tasks

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.share.Pasted
import io.github.umitkacar.kovanz.talk.ChosenFile
import io.github.umitkacar.kovanz.talk.FileBasket
import io.github.umitkacar.kovanz.talk.FilePlace
import io.github.umitkacar.kovanz.talk.FileWay
import io.github.umitkacar.kovanz.talk.PhotoPress
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkMemory.KeptFile
import io.github.umitkacar.kovanz.talk.TalkRoom.Companion.joined
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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
    /** Nothing was sent: the phone could not sign. */
    data object Unsigned : GiveResult
    /** Nobody was started: the tap was too old, by the clock of the phone or by the word of the computer. */
    data object Late : GiveResult
    /** Nothing was sent: the phone could not write its number down first. */
    data object NotKept : GiveResult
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
            Refusal.Kind.NOT_READY -> if (reply.refusal.why == Refusal.Why.LATE) Late else NoAnswer
            Refusal.Kind.REFUSED, Refusal.Kind.PAIRING_REFUSED, Refusal.Kind.UNAUTHORIZED, Refusal.Kind.NOT_FOUND -> NotAllowed
            else -> NoAnswer
        }
    }
}

/** What became of taking a task back, or of deleting it. */
enum class RemoveResult {
    REMOVED,
    /** Too late to take it back, or too early to delete it. */
    UNDERWAY, NOT_ALLOWED,
    /** Nothing was sent: the phone could not sign. */
    UNSIGNED, NO_ANSWER;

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
    /** [fault]: what came in its place. Null: nobody has answered. */
    data class Lost(val fault: Notice? = null) : TasksRead
    /** Nobody was asked, and nobody looks. What stands there stays. */
    data object Unasked : TasksRead
}

/** The tasks of one computer. Nothing here throws but the end of the page (cancellation), and nothing is tried again by itself. */
interface TaskWay {
    suspend fun read(): TasksRead
    /** The same [id] makes one task only. [files] are on the computer already. [tap]: when the person gave it. */
    suspend fun give(text: String, project: String, id: UUID, files: List<UUID>, tap: Tap): GiveResult
    suspend fun drop(task: String): RemoveResult
    suspend fun forget(task: String): RemoveResult
}

/** The new task while its call is out and all agents are stopped. */
internal class TaskOnItsWay(
    /** As the computer writes it. */ val id: String, val text: String, val project: String, val files: Int,
    /** Returns when no call of it is out any more. True: the computer has said that it has it, and its words have left the field. */ val ends: suspend () -> Boolean,
    /** It was taken back, and its words stand elsewhere. */ val isTaken: () -> Unit,
)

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
    /** Where the task that is being written outlives the app, as a message does. Null: nowhere. */
    private val memory: TalkMemory? = null,
    /** A clock that also goes on while the phone sleeps. */ private val steadyMs: () -> Long = SystemClock::elapsedRealtime,
    /** Whether the door of the app is open. */
    private val isOpen: () -> Boolean = { true },
) : FilePlace() {
    enum class Phase {
        STARTING, LIVE,
        /** The program on the computer knows no tasks yet. */
        OLD_HOST,
        /** There is no newer reading. What is shown is the last one. */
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
    /** What came in the place of the last reading. Null: nobody has answered. */
    var fault by mutableStateOf<Notice?>(null)
        private set
    /** When what is shown was read. */
    var readAtMs by mutableStateOf<Long?>(null)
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

    private class Draft(val text: String, val project: String, val files: List<KeptFile>, val id: UUID = UUID.randomUUID()) {
        /** A try of it got no answer, so it may have been made. */
        var isDoubtful = false
    }
    /** The task that is being given keeps its id until the computer has spoken, also when the person asks again. */
    private var draft: Draft? = null
    /** Done when no call of the last one is out any more. */
    private var call = CompletableDeferred(Unit)
    /** The person has stopped all, so the call that is out is the last one. */
    private var isLastTry = false

    private var written by mutableStateOf("")
    /** The words of the new task. They stay when the person goes back to the list to look something up, and when the app ends. */
    var text: String
        get() = written
        set(value) { written = value; if (value.isBlank()) pasted = emptyList() }
    /** The commands in it that came from outside. The person did not type them, so they leave as none. */
    var pasted by mutableStateOf(emptyList<String>())
        private set
    fun hasPasted(commands: List<String>) { if (commands.isNotEmpty()) pasted = pasted + commands }

    /** Photos and files that go with the new task. They stay as long as its text does. */
    internal override val basket = FileBasket(fileWay, press, pauseMs) { save() }
    val files: List<FileBasket.Attachment> get() = basket.files
    val limits: FileLimits? get() = basket.limits
    /** Files of a try whose answer was lost. An agent may be reading them, so the computer is not told to throw them away. */
    private val perhapsGiven = mutableSetOf<UUID>()

    /** The page for a new task stands before the person. */
    var isShown by mutableStateOf(false)
    /** Android has ended the app while so many were on their way, and the person has not been told yet. */
    var notArrived by mutableStateOf(0)

    /** In the order in which a person needs them; empty groups are left out. What nobody knows is worth a look, so it stands above what is over. */
    val groups: List<Pair<Task.State, List<Task>>> get() {
        val shown = tasks.groupBy { if (it.state == Task.State.OTHER) Task.State.UNKNOWN else it.state }
        return listOf(Task.State.NEEDS_YOU, Task.State.WORKING, Task.State.WAITING, Task.State.UNKNOWN, Task.State.DONE).mapNotNull { state ->
            shown[state]?.let { some -> state to some.sortedWith(compareByDescending<Task> { it.sinceMs }.thenByDescending { it.id }) }
        }
    }

    /** Whether there is anything to tell apart: with one phone the word would stand beside each task and say nothing. */
    private val isOfSeveralPhones: Boolean get() = tasks.any { it.isMine == true } && tasks.any { it.isMine == false }

    fun saysMine(task: Task): Boolean = task.isMine == true && isOfSeveralPhones

    fun projectOf(task: Task): Project? = projects.firstOrNull { it.id == task.project }

    /** Null when nothing is chosen, or the folder has left the list: then nothing can be given until the person chooses. */
    val target: Project? get() = projects.firstOrNull { it.id == chosen }

    fun choose(project: String) {
        chosen = project
        forgetRefusal()
    }

    /** The page for a new task opens: the project of the [last] time, or the one used last. From here on it stands still. */
    fun begin(last: String?) {
        // What was written for a folder stays with it, and a doubt about it is still one.
        if (chosen != null && (text.isNotBlank() || files.isNotEmpty())) { if (giving is Giving.Failed) forgetRefusal(); return }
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

    /** The person wants the page for a new task: from the icon, or with something that another app handed over. */
    var wantsNew by mutableStateOf(false)
        private set
    /** The words that come with it. */
    private var brought by mutableStateOf("")

    /** So many files came with it and have no row yet: beside the task in doubt they would stop its second try. */
    private var waiting by mutableStateOf(0)

    fun wants() { wantsNew = true }

    /** What another app handed over, when the person has chosen a new task. */
    fun takes(words: String, files: List<ChosenFile>, more: Int) {
        brought = joined(brought, words)
        wants()
        waiting += files.size
        save()
        if (files.isNotEmpty()) checkNotNull(scope).launch(start = CoroutineStart.UNDISPATCHED) {
            if (!isSettled) settles()
            waiting -= files.size
            bring(files, more)
        }
    }

    /** False while nobody knows what became of the last one. What another app brings would take that from the glass, and it could be made twice. */
    private val isSettled: Boolean get() = giving != Giving.Sending && giving != Giving.Unsure
    /** Nothing is being written, nothing is in doubt, and nothing of another app waits. */
    val isFree: Boolean get() = isSettled && text.isBlank() && files.isEmpty() && brought.isEmpty() && waiting == 0
    /** The words of a task that was taken back, for the folder for which it was. Nothing is given by it. False: they do not stand here. */
    fun getsBack(words: String, project: String): Boolean {
        if (!isFree) return false
        text = words
        choose(project)
        save()
        if (!isWritten) { text = ""; save(); return false }
        wants()
        return true
    }
    /** Words or files from another app wait for that. */
    val holdsMore: Boolean get() = (brought.isNotEmpty() || waiting > 0) && !isSettled
    /** Until the task has arrived, or the person has turned to other words. */
    suspend fun settles() { snapshotFlow { isSettled }.first { it } }

    /** The page is there, and they stand in its field from now on. */
    fun begins() {
        if (brought.isNotEmpty()) { text = joined(text, brought); hasPasted(Pasted.commandsIn(brought)); forgetRefusal() }
        brought = ""
        wantsNew = false
    }
    /** The person left before it could open. What was shared is not forgotten for that. */
    fun leaves() { if (brought.isEmpty() && waiting == 0) wantsNew = false }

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

    // Remembering

    /** What the note on the disk says. Null: it could not be read, and it is not written over. */
    private var saved: TalkMemory.Note? = null
    /** What stands on the screen is the only copy. */
    var isNotSaved by mutableStateOf(false)
        private set
    /** No text stands there, and none from another app waits behind it. */
    val hasFilesAlone: Boolean get() = text.isBlank() && brought.isEmpty() && files.isNotEmpty()
    /** All that the person wrote here outlives the app. Without a place to write nothing does. */
    val isWritten: Boolean get() = memory != null && !isNotSaved

    init { remember() }

    /**
     * What a new room has to know: the words, the project that the person has marked, the files that the computer has, how many had not
     * arrived, and the task that may have been made. Without its id the same words would make a second one.
     */
    private val note: TalkMemory.Note get() {
        // So many the person has not been told of yet, and so many would be lost now.
        val missing = notArrived + basket.missing + waiting
        if (text.isBlank() && brought.isEmpty() && basket.arrived.isEmpty() && missing == 0) return TalkMemory.Note()
        val doubt = if (giving == Giving.Sending) draft else draft?.takeIf { it.isDoubtful }
        val outgoing = doubt?.let { TalkMemory.Outgoing(it.text, it.id, tried = true, files = it.files, project = it.project) }
        return TalkMemory.Note(draft = text, outgoing = outgoing, files = basket.arrived, missing = missing, pasted = pasted, project = chosen, next = brought)
    }

    private fun remember() {
        val old = try { memory?.load(NEW) ?: return } catch (_: TalkMemory.Unreadable) { return }
        saved = old
        text = joined(old.draft, text)
        pasted = old.pasted + pasted
        basket.bring(old.files)
        chosen = chosen ?: old.project
        notArrived += old.missing
        if (old.next.isNotEmpty()) { brought = joined(old.next, brought); wants() }
        val doubt = old.outgoing ?: return
        if (draft != null) return
        draft = Draft(doubt.text, doubt.project.orEmpty(), doubt.files, doubt.id).also(::doubt)
        // Other words are another task, and so is another folder and another file, as in [give].
        val isTheSame = doubt.text == Pasted.leaving(text, pasted) && (chosen == null || chosen == doubt.project) && doubt.files.map { it.id } == files.map { it.id }
        if (isTheSame) giving = Giving.Unsure
    }

    /** Also when the page goes away and when the app leaves the front. */
    fun save() {
        val memory = memory ?: return
        if (saved == null) remember()
        val note = note
        if (saved != null && note != saved && memory.save(note, NEW)) saved = note
        isNotSaved = note != (saved ?: TalkMemory.Note())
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
            is TasksRead.Page -> { tasks = read.tasks.distinctBy { it.id.lowercase(Locale.ROOT) }; projects = read.projects; readAtMs = System.currentTimeMillis(); phase = Phase.LIVE }
            TasksRead.OldHost -> { tasks = emptyList(); projects = emptyList(); phase = Phase.OLD_HOST }
            is TasksRead.Lost -> if (phase != Phase.OLD_HOST) { fault = read.fault; phase = Phase.OLD }
            TasksRead.Unasked -> Unit
        }
    }

    /** A list that was asked for before this moment knows nothing of what the computer has just answered to a tap. */
    private fun outlivesOlderLists() { applied = ++issued }

    /**
     * True when the task is at the computer. The same text for the same project with the same files keeps its id until then, so a
     * second try after a broken line never makes a second task.
     */
    suspend fun give(text: String, project: String): Boolean {
        if (!canGive(text)) return false
        val tap = Tap(steadyMs())
        val ids = files.map { it.id }
        val task = draft?.takeIf { it.text == text && it.project == project && it.files.map(KeptFile::id) == ids } ?: Draft(text, project, basket.arrived).also { draft = it }
        giving = Giving.Sending
        val out = CompletableDeferred<Unit>()
        call = out
        isLastTry = false
        // Before it leaves: whoever ends the app now must not make it twice. Without its number on the disk it does not leave.
        save()
        if (memory != null && isNotSaved && saved?.outgoing?.id != task.id) {
            giving = if (task.isDoubtful) Giving.Unsure else Giving.Failed(GiveResult.NotKept)
            out.complete(Unit)
            return false
        }
        var result: GiveResult = GiveResult.NoAnswer
        try {
            for (attempt in 1..TRIES) {
                result = way.give(text, project, task.id, ids, tap)
                // These are said before the computer looks the task up. About a try whose answer was lost they say nothing.
                if (task.isDoubtful && (result == GiveResult.Clock || result == GiveResult.NotAllowed || result == GiveResult.Unsigned || result == GiveResult.Late)) result = GiveResult.NoAnswer
                if (result == GiveResult.NoAnswer) doubt(task)
                if (result != GiveResult.NoAnswer || attempt == TRIES || isLastTry) break
                delay(pauseMs)
                if (isLastTry) break
            }
            when (result) {
                is GiveResult.Given -> {
                    isGiven()
                    outlivesOlderLists()
                    if (tasks.none { it.id.equals(result.task.id, ignoreCase = true) }) tasks = listOf(result.task) + tasks
                    return true // whoever shows the page reads the list then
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
        } finally { save(); out.complete(Unit) }
        return false
    }

    /** The person stops all agents: no further try goes out. Null: nothing is on its way. */
    internal fun holdsBack(): TaskOnItsWay? {
        val task = draft?.takeIf { giving == Giving.Sending } ?: return null
        val out = call
        isLastTry = true
        return TaskOnItsWay(task.id.toString().uppercase(Locale.ROOT), task.text, task.project, task.files.size, { out.await(); draft !== task }) {
            // Other words may stand there by now.
            if (draft === task) { if (giving == Giving.Unsure) isGiven() else draft = null; save() }
        }
    }

    /** It may have been made. */
    private fun doubt(task: Draft) {
        task.isDoubtful = true
        perhapsGiven += task.files.map { it.id }
    }

    private fun isGiven() {
        draft = null
        giving = Giving.Ready
        basket.take()
        text = ""
    }

    /** The person changes the text or leaves: an old refusal is not about the new one. */
    fun forgetRefusal() { if (giving != Giving.Sending) giving = Giving.Ready }

    /** Takes a waiting task back, or deletes one that is over. Returns what the person has to know, or null. */
    suspend fun remove(task: Task): RemoveResult? {
        if (!task.canBeDropped && !task.canBeForgotten || task.id in leaving) return null
        leaving = leaving + task.id
        try {
            val result = if (task.canBeDropped) way.drop(task.id) else way.forget(task.id)
            if (result == RemoveResult.REMOVED) { outlivesOlderLists(); tasks = tasks.filter { it.id != task.id } }
            refresh()
            return result.takeIf { it != RemoveResult.REMOVED }
        } finally { leaving = leaving - task.id }
    }

    companion object {
        internal const val TRIES = 3
        /** The name of its note. That of an agent has two lines. */
        private const val NEW = TalkMemory.NEW_TASK
        /** At most this many letters; the same limit as for a message. */
        const val LONGEST = 4_000

        /** Something is in the text, and it is not too long. */
        fun isGivable(text: String): Boolean = text.isNotBlank() && text.codePointCount(0, text.length) <= LONGEST
    }
}
