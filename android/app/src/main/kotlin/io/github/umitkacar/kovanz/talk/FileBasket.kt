package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Photos and files that go with the next words, in a talk or in a new task (FileBasket of the iPhone app). Each has its place from the
 * moment it is chosen, and leaves the phone when it has been read; the words go when all are there. It draws nothing and knows no words
 * of a language. For the main thread only.
 */
class FileBasket(
    /** Null: a talk without files, such as that of the sample hive. */
    private val way: FileWay?, private val press: PhotoPress, private val pauseMs: Long,
    /** A file has arrived, or the person took one away. */
    private val changed: () -> Unit = {},
) {
    data class Attachment(val id: UUID, val name: String, val kind: FileKind, val state: State) {
        sealed interface State {
            /** Chosen, and not read yet: a photo can be large, or come down from the cloud first. */
            data object Coming : State
            data object Going : State
            data object There : State
            data class Failed(val why: PutResult) : State
            /** It had arrived, and the computer says now that one of them is not there any more. */
            data object Lost : State
        }
        /** As far as the phone knows, the computer has it or had it. */
        internal val hasArrived: Boolean get() = state == State.There || state == State.Lost
        /** It goes along by itself. The others need the person first. */
        internal val isWell: Boolean get() = state !is State.Failed && state != State.Lost
    }

    var files by mutableStateOf<List<Attachment>>(emptyList())
        private set
    /** Null: this computer takes none, or it has not said yet. */
    var limits by mutableStateOf<FileLimits?>(null)
        private set
    /** The computer has said whether it takes any. */
    var hasSaid by mutableStateOf(false)
        private set
    /** The bytes of those that are not there yet. */
    private val bytes = mutableMapOf<UUID, ByteArray>()
    /** They have left the phone, and no answer came to one of the tries: the computer may have them. */
    private val perhapsThere = mutableSetOf<UUID>()
    /** One file after the other: the computer takes one at a time from a phone, and calls the next one busy. */
    private var isCarrying = false

    /** Words never go without a file that the person still sees here. */
    val isWhole: Boolean get() = files.all { it.state == Attachment.State.There }

    /** What the computer takes. False: a broken line has said nothing, and what was known stays. */
    suspend fun ask(): Boolean {
        limits = when (val answer = way?.limits() ?: LimitsRead.TakesNone) {
            is LimitsRead.Takes -> answer.limits
            LimitsRead.TakesNone -> null
            LimitsRead.Lost -> return false
        }
        hasSaid = true
        return true
    }

    /**
     * A place for each that the person has chosen, before any of them is read: until then the words would go without it, and nobody would
     * say so. Whether the computer takes it is asked later: Android may have ended the app since the person began to choose.
     */
    fun expect(chosen: List<About>): List<UUID> {
        return chosen.map { about ->
            val new = Attachment(UUID.randomUUID(), calledHere(about), if (about.isPhoto) FileKind.JPEG else FileKind.OTHER, Attachment.State.Coming)
            files = files + new
            new.id
        }
    }
    /** Nobody has read it yet, and the person has not taken it away. */
    fun isComing(id: UUID): Boolean = files.any { it.id == id && it.state == Attachment.State.Coming }
    /** What it is called. A document says that only when it is asked. */
    fun call(id: UUID, about: About) { val name = calledHere(about); files = files.map { if (it.id == id && it.state == Attachment.State.Coming) it.copy(name = name, kind = if (about.isPhoto) FileKind.JPEG else FileKind.OTHER) else it } }
    /**
     * Every photo has the same name, so that nobody is told its own one. Here each gets the next number, and the person takes away the right one. It
     * is for the person alone: the computer lays each file down under a name of its own making. One that went away before the last leaves a gap.
     */
    private fun calledHere(about: About): String {
        if (!about.isPhoto) return about.name
        return nextOf(about.name.substringBeforeLast('.'), about.name.substringAfterLast('.', ""))
    }
    private fun nextOf(stem: String, end: String): String {
        fun named(number: Int) = "$stem $number" + if (end.isEmpty()) "" else ".$end"
        val last = files.maxOfOrNull { file -> file.name.removePrefix("$stem ").substringBefore('.').toIntOrNull()?.takeIf { file.name == named(it) } ?: 0 } ?: 0
        return named(last + 1)
    }
    /** No more than [most] go at once: those of these [ids] that stand behind give their places back. The answer: how many. */
    fun settle(ids: List<UUID>, most: Int): Int {
        val gone = files.drop(most).map { it.id }.filter { it in ids && isComing(it) }
        leave(gone)
        return gone.size
    }
    /** Nobody reads these any more. What has been read stays. */
    fun leave(ids: List<UUID>) { files = files.filterNot { it.id in ids && it.state == Attachment.State.Coming } }
    /** The same, but nobody has taken them away: whoever read them was broken off, when another computer is opened for example. */
    fun breakOff(ids: List<UUID>) { unread += files.count { it.id in ids && it.state == Attachment.State.Coming }; leave(ids) }
    private var unread = 0

    /** What was chosen has been read, or, without [chosen], cannot be. A picture is drawn anew first, any other file goes as it is. */
    suspend fun attach(chosen: ByteArray?, id: UUID, isPhoto: Boolean) {
        if (!isComing(id)) return // taken away before it was read
        val ready = chosen?.let { press.ready(it, isPhoto) }
        if (!isComing(id)) return
        if (chosen == null) return leave(listOf(id))
        // A computer that takes none any more takes no kind: the file stays here and says so.
        val largest = limits?.largest.orEmpty()
        // Looked at here: the computer would only cut the line in the middle of a file that is too large.
        val no = when {
            ready == null || ready.kind !in largest -> PutResult.WrongKind
            ready.bytes.size > largest.getValue(ready.kind) -> PutResult.TooLong
            else -> null
        }
        files = files.map { if (it.id == id) it.copy(kind = ready?.kind ?: FileKind.OTHER, state = no?.let(Attachment.State::Failed) ?: Attachment.State.Going) else it }
        if (ready == null || no != null) return
        bytes[id] = ready.bytes
        carry(id)
    }

    /** Once more, after a line that broke or when there is room again. */
    suspend fun retry(id: UUID) {
        if (!canRetry(id) || files.none { it.id == id && it.state is Attachment.State.Failed }) return
        mark(id, Attachment.State.Going)
        carry(id)
    }
    fun canRetry(id: UUID): Boolean = id in bytes

    private fun mark(id: UUID, state: Attachment.State) { files = files.map { if (it.id == id) it.copy(state = state) else it } }

    private suspend fun carry(id: UUID) {
        val way = way ?: return
        var result: PutResult = PutResult.NoAnswer
        var isMine = false
        try {
            while (isCarrying) delay(20)
            val name = files.firstOrNull { it.id == id }?.name ?: return forgetsTheLost(id) // taken away before it left, or before it left once more
            isCarrying = true
            isMine = true
            for (attempt in 1..TRIES) {
                val data = bytes[id] ?: break // taken away meanwhile; it may have arrived all the same
                val isNew = perhapsThere.add(id)
                result = way.put(data, name, id)
                // A no speaks of this try alone.
                if (result == PutResult.There || isNew && result != PutResult.NoAnswer) perhapsThere -= id
                if (result != PutResult.NoAnswer && result != PutResult.Busy || attempt == TRIES) break
                delay(pauseMs * attempt)
            }
        } catch (e: CancellationException) {
            // The page went away, also while this file still waited for its turn. The person can send it again: the same id
            // with the same bytes is the same file.
            mark(id, Attachment.State.Failed(PutResult.NoAnswer))
            throw e
        } finally { if (isMine) isCarrying = false }
        if (files.none { it.id == id }) { perhapsThere -= id; return way.forget(id) } // the person changed their mind while it was on its way
        if (result == PutResult.There) {
            bytes.remove(id)
            mark(id, Attachment.State.There)
            changed()
        } else {
            if (!result.mayPassLater) bytes.remove(id)
            mark(id, Attachment.State.Failed(result))
        }
    }

    /** [forgets]: false while words that name it may be at the computer already. */
    suspend fun detach(id: UUID, forgets: Boolean = true) {
        val was = files.firstOrNull { it.id == id } ?: return
        files = files - was
        bytes.remove(id)
        changed()
        // One that is on its way is forgotten when its call has ended ([carry]).
        if (forgets && was.hasArrived) way?.forget(id) else if (forgets && was.state is Attachment.State.Failed) forgetsTheLost(id)
    }
    /** Asked for once. Does no answer come to that either, the computer throws the file away by itself after some days. */
    private suspend fun forgetsTheLost(id: UUID) { if (perhapsThere.remove(id)) way?.forget(id) }

    /** What is known of a file before it is read. */
    data class About(val name: String, val isPhoto: Boolean)

    /** Those that the computer has. */
    val arrived: List<TalkMemory.KeptFile> get() = files.filter { it.state == Attachment.State.There }.map { TalkMemory.KeptFile(it.id, it.name, it.kind) }

    /** So many are not at the computer and can still get there. They would be lost with the app, and choosing them again would help. */
    val missing: Int get() = unread + files.count { it.state == Attachment.State.Coming || it.state == Attachment.State.Lost || canRetry(it.id) }

    /** They go with the words now. One that was chosen meanwhile stays for the next ones. */
    fun take(): List<TalkMemory.KeptFile> = arrived.also { unread = 0; files = files.filter { it.state != Attachment.State.There } }

    /** They stand before those that were chosen meanwhile. A photo that is called like one of these gets the next number: what stands there keeps its name. */
    fun bring(back: List<TalkMemory.KeptFile>) {
        for (file in back.asReversed()) {
            val photo = if (file.kind == FileKind.JPEG && files.any { it.name == file.name }) NUMBERED.matchEntire(file.name) else null
            files = listOf(Attachment(file.id, photo?.destructured?.let { (stem, end) -> nextOf(stem, end) } ?: file.name, file.kind, Attachment.State.There)) + files
        }
    }

    /** The computer has not got them all. It does not say which, so the person chooses each again. */
    fun lose() { files = files.map { if (it.state == Attachment.State.There) it.copy(state = Attachment.State.Lost) else it } }

    internal companion object {
        const val TRIES = 4
        /** A photo as [calledHere] names it. */
        private val NUMBERED = Regex("""(.+) \d+\.([^.]+)""")
    }
}
