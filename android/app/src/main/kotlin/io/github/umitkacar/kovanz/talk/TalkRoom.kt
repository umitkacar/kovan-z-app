package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkPage
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What became of a message. */
sealed interface SayResult {
    data object Sent : SayResult
    /** The computer itself does not know. The person looks at the terminal. */
    data object Uncertain : SayResult
    /** Nothing was typed. */
    data object AgentEnded : SayResult
    data object Changed : SayResult
    data object BadText : SayResult
    /** This try typed nothing: the clocks of the phone and the computer are too far apart. */
    data object Clock : SayResult
    /** A file that belongs to it is not on the computer any more. */
    data object NoFile : SayResult
    /** This try typed nothing: the computer does not know this phone (any more). */
    data object TakenOff : SayResult
    /** Nothing was typed, and she can take it later. */
    data class NotReady(val why: Refusal.Why) : SayResult
    /** The call never left the phone: no network, or a phone that is locked and signs nothing. */
    data object NotSent : SayResult
    /** No word came, or none that can be read. The same id may be asked for again: it is typed only once. */
    data object NoAnswer : SayResult

    companion object {
        fun of(reply: Reply): SayResult = when (reply.refusal?.kind) {
            null -> try { if (reply.isSent) Sent else Uncertain } catch (_: NotTheContract) { NoAnswer }
            Refusal.Kind.AGENT_ENDED -> AgentEnded
            Refusal.Kind.CHANGED -> Changed
            Refusal.Kind.NOT_READY -> NotReady(reply.refusal.why ?: Refusal.Why.UNKNOWN)
            Refusal.Kind.REFUSED -> NotReady(Refusal.Why.UNKNOWN)
            Refusal.Kind.UNAUTHORIZED -> TakenOff // the next reading says so
            Refusal.Kind.BAD_TEXT -> BadText
            Refusal.Kind.CLOCK -> Clock
            Refusal.Kind.NO_FILE -> NoFile
            else -> NoAnswer
        }
    }
}

/** What a reading of a talk brought. */
sealed interface TalkRead {
    data class Page(val page: TalkPage) : TalkRead
    /** The talk is another one now. */
    data object Changed : TalkRead
    /** There is no record of the talk that is hers for certain. */
    data object NoTalk : TalkRead
    data object Lost : TalkRead
}

/** The talk with an agent, as a computer or the sample hive gives it. Nothing here throws but the end of the page (cancellation). */
interface TalkWay {
    suspend fun latest(agent: AgentId): TalkRead
    suspend fun newer(agent: AgentId, cursor: String): TalkRead
    suspend fun older(agent: AgentId, item: String): TalkRead
    /** One try. The same [id] is typed once, however often it is asked for. [files] are on the computer already. */
    suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult
}

/**
 * The talk with one agent as a page needs it: what was said, what I have not read, the text I am writing, and my message until
 * the computer has answered for it (TalkRoom of the iPhone app at 38a59a30). It draws nothing and knows no
 * words of a language. For the main thread only.
 */
class TalkRoom(
    val agent: AgentId, private val way: TalkWay, private val memory: TalkMemory,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Null: a talk without files, such as that of the sample hive. */
    private val fileWay: FileWay? = null, private val press: PhotoPress = PhotoPress { null }, private val pauseMs: Long = 700,
) {
    /** Whether a message can be written now, and why not. */
    sealed interface Gate {
        data object Open : Gate
        /** A question stands on her screen: a message would answer it. */
        data object Question : Gate
        /** She has ended, or another one is in her place. */
        data object Ended : Gate
        /** Nobody can type to her from here. */
        data class ReadOnly(val why: Refusal.Why) : Gate
    }

    /** My message on its way. Only the computer can say that it was sent. */
    sealed interface Fate {
        /** Not sent yet: she works, or cannot take it now. It goes by itself while the talk is open. */
        data class Waiting(val why: Refusal.Why) : Fate
        data object Sending : Fate
        /** The line broke after sending. The same id is asked for again; it cannot be typed twice. */
        data object Unsure : Fate
        /** It was typed. It stays here until it shows up in the talk. */
        data object Sent : Fate
        /** Nobody knows whether it was typed. The person looks at the terminal; the app never tries again. */
        data object Uncertain : Fate
        /** Nothing was typed, and nothing will be. */
        data class Failed(val why: Failure) : Fate
    }

    enum class Failure {
        ENDED, CHANGED, BAD_TEXT, CLOCK, NO_FILE,
        /** The phone could not note that it was about to send. Without that note a restart would forget it. */
        NOT_KEPT,
    }

    /** A photo or a file that goes with my next words. It leaves the phone when it is chosen; the words go when all are there. */
    data class Attachment(val id: UUID, val name: String, val kind: FileKind, val state: State) {
        sealed interface State {
            data object Going : State
            data object There : State
            data class Failed(val why: PutResult) : State
        }
    }

    var files by mutableStateOf<List<Attachment>>(emptyList())
        private set
    /** Null: this computer takes none, or it has not said yet. */
    var limits by mutableStateOf<FileLimits?>(null)
        private set
    private var knowsLimits = false
    /** The bytes of those that are not there yet. */
    private val bytes = mutableMapOf<UUID, ByteArray>()
    /** One file after the other: the computer takes one at a time from a phone, and calls the next one busy. */
    private var isCarrying = false

    var reading by mutableStateOf(TalkReading())
        private set
    /** Closed until [update] has said how she is. */
    var gate by mutableStateOf<Gate>(Gate.ReadOnly(Refusal.Why.UNKNOWN))
        private set
    var outgoing by mutableStateOf<TalkMemory.Outgoing?>(null)
        private set
    var fate by mutableStateOf<Fate?>(null)
        private set
    /** The last look could not save the draft: the text on the screen is the only copy. */
    var isNotSaved by mutableStateOf(false)
        private set
    private var text by mutableStateOf("")
    var draft: String
        get() = text
        set(value) { if (value != text) { text = value; isUnsaved = true } }
    private var isWorking by mutableStateOf(false)

    private val key = agent.pin + "\n" + agent.process
    /** The note was read, so it may be written. Before that nothing is sent: an older message may stand in it. */
    private var isRemembered by mutableStateOf(false)
    private var isUnsaved = false
    private var isBusy = false
    private var retries = 0

    init { remember() }

    /** What to show as going on now. Null when nothing goes on, and also when it is not certain. */
    val activity: TalkReading.Activity? get() = reading.activity(isWorking, asks = gate == Gate.Question || gate == Gate.Ended)

    /** What the app knows about her. [reach] is null when she is gone. */
    fun update(reach: Reach?, state: Pane.State?) {
        isWorking = state == Pane.State.WORKING
        gate = when {
            reach == null -> Gate.Ended
            reach.asks || state == Pane.State.BLOCKED -> Gate.Question
            reach.canType -> Gate.Open
            else -> Gate.ReadOnly(reach.refusal ?: Refusal.Why.NO_PROCESS)
        }
    }

    // Reading

    /** One look: what is new in the talk, and my waiting message if she can take it. The page calls it again and again; two looks never run at once. */
    suspend fun look() {
        if (isBusy) return
        busily {
            if (!isRemembered) remember()
            read()
            askForLimits()
            deliver()
        }
    }

    /** What was said before the first item. The place of the reader does not move. */
    suspend fun readOlder() {
        val first = reading.items.firstOrNull() ?: return
        if (!reading.hasMore || isBusy) return
        busily { (way.older(agent, first.id) as? TalkRead.Page)?.let { reading = reading.older(it.page) } }
    }

    /** The person has this item on the screen. */
    fun seen(id: String) {
        val now = reading.seen(id)
        if (now != reading) { reading = now; isUnsaved = true }
    }

    private suspend fun read() {
        val cursor = reading.cursor
        if (cursor != null) when (val answer = way.newer(agent, cursor)) {
            is TalkRead.Page -> reading.newer(answer.page, nowMs())?.let { return settle(it) }
            TalkRead.Changed -> Unit
            TalkRead.NoTalk -> { reading = reading.withoutTalk(); return }
            TalkRead.Lost -> { reading = reading.lost(); return }
        }
        // The first look, or the talk is another one now: two talks are never joined.
        when (val answer = way.latest(agent)) {
            is TalkRead.Page -> settle(reading.latest(answer.page, nowMs()))
            TalkRead.NoTalk -> reading = reading.withoutTalk()
            TalkRead.Changed, TalkRead.Lost -> reading = reading.lost()
        }
    }

    private fun settle(now: TalkReading) {
        if (now.source != reading.source || now.lastRead != reading.lastRead) isUnsaved = true
        reading = now
        if (isInTheTalk(outgoing?.id)) finish()
    }

    private fun isInTheTalk(id: UUID?) = id != null && reading.items.any { it.said == id }

    // Files

    private suspend fun askForLimits() {
        if (knowsLimits || gate != Gate.Open || reading.phase != TalkReading.Phase.READY) return
        when (val answer = fileWay?.limits() ?: LimitsRead.TakesNone) {
            is LimitsRead.Takes -> { limits = answer.limits; knowsLimits = true }
            LimitsRead.TakesNone -> knowsLimits = true
            LimitsRead.Lost -> Unit // a broken line has said nothing
        }
    }

    /** How many more go with the next words. */
    val placesLeft: Int get() = if (gate == Gate.Open && outgoing == null) maxOf(0, (limits?.withWords ?: 0) - files.size) else 0

    suspend fun attach(chosen: ByteArray, name: String, isPhoto: Boolean) {
        if (placesLeft == 0) return
        val ready = press.ready(chosen, isPhoto)
        val largest = limits?.largest ?: return
        if (placesLeft == 0) return // others came while the picture was drawn
        // Looked at here: the computer would only cut the line in the middle of a file that is too large.
        val no = when {
            ready == null || ready.kind !in largest -> PutResult.WrongKind
            ready.bytes.size > largest.getValue(ready.kind) -> PutResult.TooLong
            else -> null
        }
        val one = Attachment(UUID.randomUUID(), name, ready?.kind ?: FileKind.OTHER, no?.let(Attachment.State::Failed) ?: Attachment.State.Going)
        files = files + one
        if (ready == null || no != null) return
        bytes[one.id] = ready.bytes
        carry(one.id)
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
        val way = fileWay ?: return
        var result: PutResult = PutResult.NoAnswer
        var isMine = false
        try {
            while (isCarrying) delay(20)
            val name = files.firstOrNull { it.id == id }?.name ?: return // taken away before it left
            isCarrying = true
            isMine = true
            for (attempt in 1..FILE_TRIES) {
                val data = bytes[id] ?: break // taken away meanwhile; it may have arrived all the same
                result = way.put(data, name, id)
                if (result != PutResult.NoAnswer && result != PutResult.Busy || attempt == FILE_TRIES) break
                delay(pauseMs * attempt)
            }
        } catch (e: CancellationException) {
            // The page went away, also while this file still waited for its turn. The person can send it again: the same id
            // with the same bytes is the same file.
            mark(id, Attachment.State.Failed(PutResult.NoAnswer))
            throw e
        } finally { if (isMine) isCarrying = false }
        if (files.none { it.id == id }) return way.forget(id) // the person changed their mind while it was on its way
        if (result == PutResult.There) {
            bytes.remove(id)
            mark(id, Attachment.State.There)
            isUnsaved = true
            save()
        } else {
            if (!result.mayPassLater) bytes.remove(id)
            mark(id, Attachment.State.Failed(result))
        }
    }

    suspend fun detach(id: UUID) {
        val was = files.firstOrNull { it.id == id } ?: return
        files = files - was
        bytes.remove(id)
        isUnsaved = true
        save()
        if (was.state == Attachment.State.There) fileWay?.forget(id)
    }

    private fun there() = files.filter { it.state == Attachment.State.There }.map { TalkMemory.KeptFile(it.id, it.name, it.kind) }
    private fun bring(back: List<TalkMemory.KeptFile>) { files = back.map { Attachment(it.id, it.name, it.kind, Attachment.State.There) } + files }

    // Writing

    /** Never without a file that the person still sees there, and a file never without words. */
    val canSend: Boolean get() = gate == Gate.Open && isRemembered && outgoing == null && draft.isNotBlank() && files.all { it.state == Attachment.State.There }

    /** Takes the draft as my message. It leaves with this call, or waits until she is ready. */
    suspend fun send() {
        if (!canSend) return
        outgoing = TalkMemory.Outgoing(draft.trim(), files = there())
        files = emptyList()
        fate = Fate.Waiting(if (isWorking) Refusal.Why.WORKING else Refusal.Why.UNKNOWN)
        draft = ""
        retries = 0
        isUnsaved = true
        save()
        if (isWorking) return
        while (isBusy) delay(20)
        busily { deliver() }
    }

    /** Possible while nothing was sent, and after a failure. The text comes back into the field. */
    val canTakeBack: Boolean get() = when (fate) {
        is Fate.Waiting, is Fate.Failed, Fate.Uncertain -> true
        Fate.Sending, Fate.Unsure, Fate.Sent, null -> false
    }

    fun takeBack() {
        val message = outgoing ?: return
        if (!canTakeBack) return
        draft = joined(message.text, draft)
        // Of a message whose files are gone only the words come back.
        if (fate != Fate.Failed(Failure.NO_FILE)) bring(message.files)
        finish()
        save()
    }

    private suspend fun deliver() {
        var message = outgoing ?: return
        when (fate) {
            is Fate.Waiting -> when (gate) {
                Gate.Ended -> { fate = Fate.Failed(Failure.ENDED); return }
                Gate.Question -> { fate = Fate.Waiting(Refusal.Why.QUESTION); return }
                is Gate.ReadOnly -> { fate = Fate.Waiting(Refusal.Why.UNKNOWN); return }
                Gate.Open -> if (isWorking) { fate = Fate.Waiting(Refusal.Why.WORKING); return }
            }
            Fate.Unsure -> if (++retries > PATIENCE) { fate = Fate.Uncertain; return }
            Fate.Sending, Fate.Sent, Fate.Uncertain, is Fate.Failed, null -> return
        }
        val wasTried = message.tried
        // The mark goes to the disk before the first key: after a sudden end the app must not send it again.
        if (!wasTried) {
            message = message.copy(tried = true)
            if (!note(message)) {
                note(message.copy(tried = false))
                fate = Fate.Failed(Failure.NOT_KEPT)
                return
            }
        }
        if (fate != Fate.Unsure) fate = Fate.Sending
        val result = try { way.say(message.text, agent, message.id, message.files.map { it.id }) } catch (e: CancellationException) {
            // The page went away while the word was on its way. It may have arrived.
            if (outgoing?.id == message.id && fate == Fate.Sending) fate = Fate.Unsure
            throw e
        }
        if (outgoing?.id != message.id || fate == Fate.Sent) return
        fun failed(why: Failure) { fate = Fate.Failed(why) }
        /** Nothing has gone out, so it may wait like a new one, and come back as a draft. */
        fun waits(why: Refusal.Why) { fate = Fate.Waiting(why); note(message.copy(tried = false)) }
        when (result) {
            SayResult.Sent -> if (isInTheTalk(message.id)) finish() else fate = Fate.Sent
            SayResult.AgentEnded -> failed(Failure.ENDED)
            SayResult.Changed -> failed(Failure.CHANGED)
            SayResult.BadText -> failed(Failure.BAD_TEXT)
            SayResult.NoFile -> failed(Failure.NO_FILE)
            // The computer says these two before it looks the message up. About an earlier try they say nothing: that one may
            // have been typed, and only its answer was lost.
            SayResult.Clock -> if (wasTried) fate = Fate.Unsure else failed(Failure.CLOCK)
            SayResult.TakenOff -> if (wasTried) fate = Fate.Unsure else waits(Refusal.Why.UNKNOWN)
            SayResult.Uncertain -> fate = Fate.Uncertain
            SayResult.NoAnswer -> fate = Fate.Unsure
            is SayResult.NotReady -> waits(result.why)
            // Only this try stayed on the phone. One before it may have arrived, and it does not count against the patience.
            SayResult.NotSent -> if (wasTried) { retries -= 1; fate = Fate.Unsure } else waits(Refusal.Why.UNKNOWN)
        }
    }

    private fun finish() {
        outgoing = null
        fate = null
        isUnsaved = true
    }

    // Remembering

    private fun remember() {
        val note = try { memory.load(key) } catch (_: TalkMemory.Unreadable) { return }
        isRemembered = true
        if (reading.source == null || reading.source == note.source) reading = reading.copy(source = note.source, lastRead = note.lastRead)
        val written = draft // before the note could be read
        text = joined(note.draft, written)
        bring(note.files)
        val old = note.outgoing ?: return
        if (outgoing != null) return
        if (old.tried) {
            // It may have arrived. Sending it now, much later, would surprise everybody: the person decides.
            outgoing = old
            fate = Fate.Uncertain
        } else {
            // It never left. A message of yesterday does not go by itself today.
            draft = joined(old.text, draft)
            bring(old.files)
            isUnsaved = true
        }
    }

    private fun joined(one: String, other: String) = listOf(one, other).filter { it.isNotEmpty() }.joinToString("\n")

    /** The message as it is now, and at once on the disk. False: it is not there. */
    private fun note(message: TalkMemory.Outgoing): Boolean {
        outgoing = message
        isUnsaved = true
        save()
        return !isUnsaved
    }

    /** Also when the page goes away and when the app leaves the front. */
    fun save() {
        if (!isUnsaved) return
        // Loaded when the note could not be read, saved after it can: first bring back what is there, or its message would be lost.
        if (!isRemembered) remember()
        if (!isRemembered) return
        val kept = outgoing.takeIf { fate != Fate.Sent }
        val isDone = memory.save(TalkMemory.Note(reading.source, reading.lastRead, draft, kept, there()), key)
        isUnsaved = !isDone
        isNotSaved = !isDone
    }

    private suspend fun busily(work: suspend () -> Unit) {
        isBusy = true
        try { work() } finally { isBusy = false; save() }
    }

    companion object {
        /** How often a lost answer is asked for again before the person has to look. */
        internal const val PATIENCE = 20
        internal const val FILE_TRIES = 4
    }
}
