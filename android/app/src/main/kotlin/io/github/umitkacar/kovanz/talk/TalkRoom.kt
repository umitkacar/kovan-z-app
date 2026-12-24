package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.share.Pasted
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
    /** The same, also in the middle of her work: she breaks off what she says and reads it. Only where [Reach.takesNow] says so. */
    suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = say(text, agent, id, files)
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
    fileWay: FileWay? = null, press: PhotoPress = PhotoPress { null }, pauseMs: Long = 700,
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

    /** The photos and files that go with my next words. */
    internal val basket = FileBasket(fileWay, press, pauseMs) { keep() }
    val files: List<FileBasket.Attachment> get() = basket.files
    /** Null: this computer takes none, or it has not said yet. */
    val limits: FileLimits? get() = basket.limits

    var reading by mutableStateOf(TalkReading())
        private set
    /** The files that she has given here, as the computer has them now. */
    var given by mutableStateOf<List<GivenFile>>(emptyList())
        private set
    /** A reading that was on its way when the person took one out still knows it. */
    private val takenOut = mutableSetOf<String>()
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
        set(value) { if (value != text) { text = value; isUnsaved = true; if (value.isBlank()) pasted = emptyList() } }
    /** The commands in the draft that came from outside. The person did not type them, so they leave as none. */
    private var pasted = emptyList<String>()
    fun hasPasted(commands: List<String>) { if (commands.isNotEmpty()) { pasted = pasted + commands; isUnsaved = true } }
    private var isWorking by mutableStateOf(false)
    private var takesNow by mutableStateOf(false)
    /** The person has said so of the message that waits. It holds for one try: a second one can be much later, and she at other work. */
    private var goesNow by mutableStateOf(false)
    /** So many files had not arrived when Android ended the app. The person is told once. */
    var notArrived by mutableStateOf(0)

    private val key = agent.pin + "\n" + agent.process
    /** The note was read, so it may be written. Before that nothing is sent: an older message may stand in it. */
    private var isRemembered by mutableStateOf(false)
    private var isUnsaved = false
    /** What the note on the disk says of files that are not at the computer. */
    private var missing = 0
    private var isBusy = false
    private var retries = 0

    init { remember() }

    /** What to show as going on now. Null when nothing goes on, and also when it is not certain. */
    val activity: TalkReading.Activity? get() = reading.activity(isWorking, asks = gate == Gate.Question || gate == Gate.Ended)

    /** What the app knows about her. [reach] is null when she is gone. */
    fun update(reach: Reach?, state: Pane.State?) {
        isWorking = state == Pane.State.WORKING
        takesNow = reach?.takesNow == true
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
        busily {
            val page = (way.older(agent, first.id) as? TalkRead.Page)?.page
            if (page != null && page.source == reading.source) { reading = reading.older(page); show(page.given) }
        }
    }

    /** The person has this item on the screen. */
    fun seen(id: String) {
        val now = reading.seen(id)
        if (now != reading) { reading = now; isUnsaved = true }
    }

    private suspend fun read() {
        val cursor = reading.cursor
        if (cursor != null) when (val answer = way.newer(agent, cursor)) {
            is TalkRead.Page -> reading.newer(answer.page, nowMs())?.let { show(answer.page.given); return settle(it) }
            TalkRead.Changed -> Unit
            TalkRead.NoTalk -> { reading = reading.withoutTalk(); return }
            TalkRead.Lost -> { reading = reading.lost(); return }
        }
        // The first look, or the talk is another one now: two talks are never joined.
        when (val answer = way.latest(agent)) {
            is TalkRead.Page -> { show(answer.page.given); settle(reading.latest(answer.page, nowMs())) }
            // Also when another one stands in her pane now: the computer has said so, and is not silent.
            TalkRead.NoTalk, TalkRead.Changed -> reading = reading.withoutTalk()
            TalkRead.Lost -> reading = reading.lost()
        }
    }

    private fun settle(now: TalkReading) {
        if (now.source != reading.source || now.lastRead != reading.lastRead) isUnsaved = true
        reading = now
        if (isInTheTalk(outgoing?.id)) finish()
    }

    private fun isInTheTalk(id: UUID?) = id != null && reading.items.any { it.said == id }

    // What she gave

    private fun show(files: List<GivenFile>?) { given = files.orEmpty().filter { it.id !in takenOut } }

    /** Takes her file out of the talk, on the computer too. False: the computer did not do it, and the file stays. */
    suspend fun takeOut(file: GivenFile, way: GivenWay): Boolean {
        if (!way.forgetGiven(file.id)) return false
        takenOut += file.id
        show(given)
        return true
    }

    // Files

    private suspend fun askForLimits() {
        if (basket.hasSaid || gate != Gate.Open || reading.phase != TalkReading.Phase.READY) return
        basket.ask()
    }

    /** So many go with one message. */
    val mostFiles: Int get() = limits?.withWords ?: 0
    /** How many more go with the next words. */
    val placesLeft: Int get() = if (gate == Gate.Open && outgoing == null) maxOf(0, mostFiles - files.size) else 0
    /** She can be written to, no message is on its way, and the computer has said whether it takes files. */
    val knowsPlaces: Boolean get() = gate == Gate.Open && outgoing == null && basket.hasSaid

    suspend fun retry(id: UUID) = basket.retry(id)
    fun canRetry(id: UUID): Boolean = basket.canRetry(id)
    suspend fun detach(id: UUID) = basket.detach(id)

    // Writing

    /** Never without a file that the person still sees there, and a file never without words. */
    val canSend: Boolean get() = gate == Gate.Open && isRemembered && outgoing == null && draft.isNotBlank() && basket.isWhole

    /** Takes the draft as my message. It leaves with this call, or waits until she is ready. */
    suspend fun send() {
        if (!canSend) return
        outgoing = TalkMemory.Outgoing(Pasted.leaving(draft.trim(), pasted), files = basket.take(), pasted = pasted)
        fate = Fate.Waiting(if (isWorking) Refusal.Why.WORKING else Refusal.Why.UNKNOWN)
        draft = ""
        retries = 0
        isUnsaved = true
        save()
        if (isWorking) return
        while (isBusy) delay(20)
        busily { deliver() }
    }

    /** My message waits for the end of her work, and need not. A command, as "/clear", is no message: it always waits. */
    val canSendNow: Boolean get() = fate == Fate.Waiting(Refusal.Why.WORKING) && isWorking && takesNow && !goesNow && gate == Gate.Open && isRemembered && outgoing?.text?.startsWith("/") == false

    /** She stops where she is and reads it. A question that comes up meanwhile is never answered by it. */
    suspend fun sendNow() {
        if (!canSendNow) return
        goesNow = true
        try {
            // That look may have taken it along already.
            while (isBusy) delay(20)
            busily { deliver() }
        } finally {
            // A question came up, or the page went away before it left: the word was for that moment.
            goesNow = false
        }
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
        hasPasted(message.pasted)
        // Of a message whose files are gone only the words come back.
        if (fate != Fate.Failed(Failure.NO_FILE)) basket.bring(message.files)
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
                Gate.Open -> if (isWorking && !goesNow) { fate = Fate.Waiting(Refusal.Why.WORKING); return }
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
        val now = goesNow
        goesNow = false
        if (fate != Fate.Unsure) fate = Fate.Sending
        val files = message.files.map { it.id }
        val result = try { if (now) way.sayNow(message.text, agent, message.id, files) else way.say(message.text, agent, message.id, files) } catch (e: CancellationException) {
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
        goesNow = false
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
        pasted = note.pasted + pasted
        basket.bring(note.files)
        missing = note.missing
        notArrived = missing
        val old = note.outgoing ?: return
        if (outgoing != null) return
        if (old.tried) {
            // It may have arrived. Sending it now, much later, would surprise everybody: the person decides.
            outgoing = old
            fate = Fate.Uncertain
        } else {
            // It never left. A message of yesterday does not go by itself today.
            draft = joined(old.text, draft)
            hasPasted(old.pasted)
            basket.bring(old.files)
            isUnsaved = true
        }
    }

    /** Words that another app handed over stand behind those that are there. The person sends them, or does not. */
    fun add(words: String) {
        if (words.isEmpty()) return
        draft = joined(draft, words)
        hasPasted(Pasted.commandsIn(words))
        save()
    }

    /** The message as it is now, and at once on the disk. False: it is not there. */
    private fun note(message: TalkMemory.Outgoing): Boolean {
        outgoing = message
        isUnsaved = true
        save()
        return !isUnsaved
    }

    private fun keep() { isUnsaved = true; save() }

    /** Also when the page goes away and when the app leaves the front. */
    fun save() {
        val missing = basket.missing
        if (!isUnsaved && missing == this.missing) return
        // Loaded when the note could not be read, saved after it can: first bring back what is there, or its message would be lost.
        if (!isRemembered) remember()
        if (!isRemembered) return
        val kept = outgoing.takeIf { fate != Fate.Sent }
        val isDone = memory.save(TalkMemory.Note(reading.source, reading.lastRead, draft, kept, basket.arrived, missing, pasted), key)
        if (isDone) this.missing = missing
        isUnsaved = !isDone
        isNotSaved = !isDone
    }

    private suspend fun busily(work: suspend () -> Unit) {
        isBusy = true
        try { work() } finally { isBusy = false; save() }
    }

    companion object {
        /** Two texts in one field: neither takes the place of the other. */
        internal fun joined(one: String, other: String) = listOf(one, other).filter { it.isNotEmpty() }.joinToString("\n")

        /** How often a lost answer is asked for again before the person has to look. */
        internal const val PATIENCE = 20
    }
}
