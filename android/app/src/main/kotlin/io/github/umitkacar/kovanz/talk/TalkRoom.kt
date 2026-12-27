package io.github.umitkacar.kovanz.talk

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.SignedWay
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.outside.Moment
import io.github.umitkacar.kovanz.share.Pasted
import io.github.umitkacar.kovanz.share.Shared
import java.util.UUID
import kotlin.math.abs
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
    /** The computer has it now, and says what becomes of it. */
    data class Taken(val kept: Kept) : SayResult
    /** Nothing was typed, and she can take it later. */
    data class NotReady(val why: Refusal.Why) : SayResult
    /** The call never left the phone: no network, or a phone that is locked and signs nothing. */
    data object NotSent : SayResult
    /** No word came, or none that can be read. The same id may be asked for again: it is typed only once. */
    data object NoAnswer : SayResult

    companion object {
        fun of(reply: Reply): SayResult = when (reply.refusal?.kind) {
            null -> try { when (val kept = Kept.of(reply.good())) { null -> Uncertain; Kept.Sent -> Sent; else -> Taken(kept) } } catch (_: NotTheContract) { NoAnswer }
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

/** Which messages of this phone wait at the computer or came back. */
sealed interface KeptRead {
    data class Rows(val rows: List<Kept.Row>) : KeptRead
    /** The computer does not know the call: it is an older one now. */
    data object NotThere : KeptRead
    data object Lost : KeptRead
}

/** What became of the wish to have a message back. */
enum class DropResult {
    /** She does not get it, and the computer has forgotten it. */
    DROPPED,
    /** It is off the list and never typed again, but she may have read it: only a person who knows that gives the words anew. */
    UNKNOWN,
    /** She has it, or may have it. */
    BEGUN, NOT_THERE, NO_ANSWER,
}

/** The talk with an agent, as a computer or the sample hive gives it. Nothing here throws but the end of the page (cancellation). */
interface TalkWay : SignedWay {
    suspend fun latest(agent: AgentId): TalkRead
    suspend fun newer(agent: AgentId, cursor: String): TalkRead
    suspend fun older(agent: AgentId, item: String): TalkRead
    /** One try. The same [id] is typed once, however often it is asked for. [files] are on the computer already. */
    suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult
    /** The same, also in the middle of her work: she breaks off what she says and reads it. Only where [Reach.takesNow] says so. A [tap] that is too old is no word for that any more, and the message goes as in [say]. */
    suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>, tap: Tap): SayResult = say(text, agent, id, files)
    /** The same, and the computer may keep it for her. Only where [Reach.keeps] says so. [now]: the tap of [sayNow], or null. */
    suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?): SayResult = SayResult.NoAnswer
    suspend fun kept(): KeptRead = KeptRead.Lost
    suspend fun dropSaid(id: UUID): DropResult = DropResult.NO_ANSWER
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
    /** A clock that only goes on. */ private val steadyMs: () -> Long = SystemClock::elapsedRealtime,
    /** How often the phone was started: [steadyMs] begins anew with each. Null: nobody can say it. */ private val start: () -> Int? = { null },
    /** What the app says before the words of another agent, in each of its languages. */ private val heads: Collection<String> = emptyList(),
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

    /** [isNow]: whether it goes in the middle of her work. False: whether it comes back. */
    data class Asked(val id: UUID, val isNow: Boolean)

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
        /** The computer keeps it for her, and the phone is not needed for it. [isBehind]: nobody knows what became of the one before it. */
        data class AtTheComputer(val why: Refusal.Why, val untilMs: Long, val isBehind: Boolean) : Fate
        /** Nothing was typed, and nothing will be. */
        data class Failed(val why: Failure) : Fate
    }

    enum class Failure {
        ENDED, CHANGED, BAD_TEXT, CLOCK, NO_FILE,
        /** The phone could not note that it was about to send. Without that note a restart would forget it. */
        NOT_KEPT,
        /** The person was about to give its words to another agent. It does not go to this one by itself any more. */
        GIVEN_ON,
        /** It came back from the computer. */
        LATE, CLEARED, SPOKEN, REFUSED,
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
    /** Those that the computer has taken, in the order in which they were given. */
    var kept by mutableStateOf<List<TalkMemory.AtTheComputer>>(emptyList())
        private set
    /** The newest message of mine, also when it is over. */
    var newest by mutableStateOf<UUID?>(null)
        private set
    /** What the computer is asked now about one that it has. One at a time. */
    var asked by mutableStateOf<Asked?>(null)
        private set
    /** And what it was asked last and did not answer. */
    var missed by mutableStateOf<Asked?>(null)
        private set
    /** The computer was not reached the last time. */
    var hasNoLine by mutableStateOf(false)
        private set
    /** It was not asked at all: the phone could not sign, and the line is not what is missing. */
    var noSignature by mutableStateOf<NoSignature.Why?>(null)
        private set
    /** The one that was to go now and waits all the same: other words stand before it in her queue, or the tap was too long on its way. Until the next tap, or until she rests. */
    var didNotGo by mutableStateOf<UUID?>(null)
        private set
    /** The last look could not save the draft: the text on the screen is the only copy. */
    var isNotSaved by mutableStateOf(false)
        private set
    private var text by mutableStateOf("")
    var draft: String
        get() = text
        set(value) { if (value != text) { text = value; isUnsaved = true; if (value.isBlank()) { pasted = emptyList(); endsTheDoubt() } } }
    /** Words stand in the draft again, or in a card over it, of which nobody knows whether she has read them. Until they are sent, or nothing is left. */
    var mayBeRead by mutableStateOf(false)
        private set
    private fun endsTheDoubt() { if (text.isBlank() && card == null) mayBeRead = false }
    /** The commands in the draft that came from outside. The person did not type them, so they leave as none. */
    private var pasted = emptyList<String>()
    fun hasPasted(commands: List<String>) { if (commands.isNotEmpty()) { pasted = pasted + commands; isUnsaved = true } }
    /** What another agent wrote. It lies over the field and goes with my next words, never without them. */
    internal var card by mutableStateOf<WordsOfAnother?>(null)
        private set
    /** She works in the same project and another session: the sentence that says so. It is for the choice of now, and no note has it. */
    var cardFrom by mutableStateOf<String?>(null)
        private set
    /** Behind the head of a card a command would be none. The name of a file does its work there too. */
    val hasCommandBesideCard: Boolean get() = card != null && own.let { Shared.isCommand(it) && !Shared.namesAFile(it) }
    /** So many letters of mine have no room beside the card. */
    val lettersTooMany: Int get() = card?.tooMany(own) ?: 0
    private val own: String get() = Pasted.leaving(draft.trim(), pasted)
    /** What would go now. Null: it cannot go so. */
    private val ready: String? get() = own.let { mine -> card.let { hers -> if (hers == null) mine else if (hasCommandBesideCard || hers.over(mine) > 0) null else hers.message(mine) } }

    /** Whose words have the place over the field: those that lie there, or those that her page would bring back into it. Null: it is free. */
    internal val whoLiesThere: String? get() = (card ?: (listOfNotNull(neverLeft) + dropped.map { it.message }).firstNotNullOfOrNull { asACard(it)?.words })?.who

    /** In the place of the one that lies there: the person was asked. False: only the memory has it. */
    internal fun lays(words: WordsOfAnother, from: String? = null): Boolean {
        // Else the old one would come behind this one, as letters.
        bringsTheDropped()
        // Nothing is left of the old one.
        if (text.isBlank()) mayBeRead = false
        card = words
        cardFrom = from
        keep()
        return isWritten
    }
    /** Something of the person lies here that is not sent, in the field or until her page brings it there. */
    internal val hasWords: Boolean get() = draft.isNotEmpty() || card != null || files.isNotEmpty() || neverLeft != null || kept.any { it.back == Kept.Why.DROPPED }
    /** My own line stays. */
    fun takesOut() { card = null; cardFrom = null; endsTheDoubt(); keep() }

    private var isWorking by mutableStateOf(false)
    /** She rests, and a program that she has started runs on. */
    private var isBackground = false
    /** From the first to the last time that the computer called this her work. A long pause between two begins anew. */
    private var held by mutableStateOf<LongRange?>(null)
    /** A newer computer says so too, for some seconds, while such a program begins. One that goes on with it does not know the difference. */
    val isHeldByHerProgram: Boolean get() = (fate == Fate.Waiting(Refusal.Why.WORKING) || fate == Fate.Sending) && held?.let { it.last - it.first >= HELD_MS } == true
    private var takesNow by mutableStateOf(false)
    private var notNow by mutableStateOf<Reach.NotNow?>(null)
    /** The person has said so of the message that waits. It holds for one try: a second one can be much later, and she at other work. */
    private var goesNow by mutableStateOf<Tap?>(null)
    /** Which message the last press was for, under the id that it bears by now. */
    private var pressed: UUID? = null
    private var keeps = false
    /** So many files had not arrived when Android ended the app, or when another computer was opened. The person is told once. */
    var notArrived by mutableStateOf(0)

    private val key = TalkMemory.keyOf(agent)
    /** The note was read, so it may be written. Before that nothing is sent: an older message may stand in it. */
    /** Its note was read, so what it says of my messages is true. */
    internal var isRemembered by mutableStateOf(false)
        private set
    private var isUnsaved = false
    /** What the note on the disk says of files that are not at the computer. */
    private var missing = 0
    private var isBusy = false
    private var retries = 0
    /** From an earlier run of the app, and it has not stood on the page yet: nothing goes that the person has not seen there. */
    private var unseen = emptySet<UUID>()

    /** It never left in the run before. It lies in the note alone until her page opens, and nowhere else: in the field of somebody who ends nobody would look for it. */
    internal var neverLeft by mutableStateOf<TalkMemory.Outgoing?>(null)
        private set
    /** The words of one that failed and still says here why are wanted for another agent. In the next run only its note knows of it. */
    private var failedIsWanted: UUID? = null

    // What the note is read into stands above, or it would not be there yet.
    init { remember() }

    /** What to show as going on now. Null when nothing goes on, and also when it is not certain. */
    val activity: TalkReading.Activity? get() = reading.activity(isWorking, asks = gate == Gate.Question || gate == Gate.Ended)

    /** What the app knows about her. [reach] is null when she is gone. */
    fun update(reach: Reach?, state: Pane.State?, isBackground: Boolean = false) {
        isWorking = state == Pane.State.WORKING
        if (!isWorking) didNotGo = null
        this.isBackground = isBackground
        if (!isBackground) held = null
        takesNow = reach?.takesNow == true
        keeps = reach?.keeps == true
        notNow = reach?.notNow
        gate = when {
            reach == null -> Gate.Ended
            reach.asks || state == Pane.State.BLOCKED -> Gate.Question
            reach.canType -> Gate.Open
            else -> Gate.ReadOnly(reach.refusal ?: Refusal.Why.NO_PROCESS)
        }
    }

    // Reading

    /** Right behind a call of this room, for the page may make others in between. */
    private fun reached(isIt: Boolean) { hasNoLine = !isIt; noSignature = if (isIt) null else way.noSignature }

    /**
     * One look: what is new in the talk, and my waiting message if she can take it. The page calls it again and again; two looks never run at once.
     * [isInSight]: the talk lies under nothing. What is left from an earlier run waits for that, and all else goes under her terminal too.
     */
    suspend fun look(isInSight: () -> Boolean = { true }) {
        if (isBusy) return
        busily {
            if (!isRemembered) remember()
            letGoOfTheOld()
            bringsTheDropped()
            read()
            reached(reading.phase != TalkReading.Phase.LOST)
            askForLimits()
            val wasInSight = isInSight()
            val hasList = askForKept(isInSight)
            bringsTheDropped()
            deliver(hasList)
            if (wasInSight && isInSight()) unseen = emptySet()
        }
    }

    /** How many pages of this talk stand on the glass. While Android makes one anew there can be two. */
    private var pages by mutableIntStateOf(0)
    /** The page is there and looks, so a message that waits on the phone goes by itself, and the person sees what becomes of it. */
    internal val isWatched: Boolean get() = pages > 0

    /** Looks again and again, for as long as the page is there. */
    internal suspend fun looks(pauseMs: Long, isInSight: () -> Boolean = { true }) {
        pages += 1
        // Not only with the first look: another one may be under way, and until its end the page would call these uncertain.
        if (isRemembered) { bringsTheDropped(); save() }
        try { while (true) { look(isInSight); delay(pauseMs) } } finally { pages -= 1 }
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
        // She has it since the look before this one, so the talk has it as well, on this page or further up. Whoever had removed it reads that first.
        change(kept.mapNotNull { if (!it.isSent && !isInTheTalk(it.message.id)) it else if (it.isRemoved) it.tooLate() else null })
    }

    /** The talk that the person has before them, or had last. Null: none that is hers for certain. */
    internal val source: String? get() = reading.source.takeIf { reading.phase != TalkReading.Phase.NO_TALK }

    /**
     * The talk that a message is written for: the one whose words the person had last, also while it is not certain that she is in it still. Null when
     * nothing was said in it: an empty one gets another name from the computer with its first word, and nobody can write with regard to nothing.
     */
    private val talkWithWords: String? get() = reading.source?.takeIf { reading.items.isNotEmpty() || reading.hasMore || reading.lastRead != null }

    /** Whether [newest] stands in her talk. One that the person has back does not. */
    internal val isNewestThere: Boolean get() = isInTheTalk(newest)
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

    /** So many more than one message takes stand in the tray: words that come back bring theirs along, and others may have been added since. */
    val tooMany: Int get() = if (mostFiles > 0) maxOf(0, files.size - mostFiles) else 0

    /** Never without a file that the person still sees there, and a file never without words. */
    val canSend: Boolean get() = gate == Gate.Open && isRemembered && outgoing == null && neverLeft == null && draft.isNotBlank() && ready != null && basket.isWhole && tooMany == 0

    /**
     * Takes the draft as my message. It leaves with this call, or waits until she is ready: at the computer, if that keeps messages for
     * her. [line] says to her then when it was written, and [late] says it where the phone alone decides that she has to read it.
     */
    suspend fun send(line: String = "", late: String = line) {
        if (!canSend) return
        sends(if (keeps && line.isNotEmpty()) Keep(line, seenMs(), talk = source ?: talkWithWords) else null, late, nowMs())
    }

    private suspend fun sends(keep: Keep?, late: String, writtenMs: Long) {
        val message = TalkMemory.Outgoing(ready ?: return, files = basket.take(), pasted = pasted, keep = keep, sentMs = nowMs(), pairing = keep?.let { memory.pairing }, steadyMs = steadyMs(), talk = talkWithWords, late = late, start = start(), writtenMs = writtenMs)
        outgoing = message
        newest = message.id
        fate = Fate.Waiting(if (isWorking) Refusal.Why.WORKING else Refusal.Why.UNKNOWN)
        draft = ""
        // In the same writing as the message: the words are never in two places and never in none.
        card = null
        cardFrom = null
        endsTheDoubt()
        retries = 0
        isUnsaved = true
        save()
        if (isWorking && keep == null) return
        while (isBusy) delay(20)
        busily { deliver() }
    }

    /**
     * The person has read it in the Inbox and sends it from there. It is as old as it is: [line] and [late] say when it was written, and she
     * hears of all that she has said since the words that stood before the person then. False: something is not as it was when they wrote it,
     * or it could not go without her page. Then nothing was sent, and the person has to see her talk first, which brings it into the field.
     */
    internal suspend fun sendWhatNeverLeft(id: UUID, line: String, late: String = line): Boolean {
        val old = neverLeft?.takeIf { it.id == id && it.isWhole } ?: return false
        val was = old.keep ?: return false
        if (draft.isNotBlank() || card != null || files.isNotEmpty() || was.talk != source || !keeps || gate != Gate.Open || outgoing != null || old.text.startsWith("/")) return false
        // Nobody else comes between this and the writing of the note in [sends].
        draft = ""
        bringsTheNeverLeft()
        if (!canSend || ready != old.text.trim()) { save(); return false }
        val isLate = nowMs() - old.writtenMs !in 0..LATE_MS
        sends(was.copy(line = if (isLate) late else line, always = was.always || isLate), late, old.writtenMs)
        return true
    }

    /** Her last words that I had on the screen, and not those that were only loaded: she may ask something there. */
    private fun seenMs(): Long = reading.items.take(reading.items.indexOfFirst { it.id == reading.lastRead } + 1).filter { it.who == TalkItem.Who.AGENT && it.text != null }.maxOfOrNull { it.atMs } ?: 0

    /** My message waits for the end of her work, and need not. A command, as "/clear", is no message: it always waits. */
    val canSendNow: Boolean get() = couldGoNow && takesNow
    /** Why it cannot, when only her version of Claude Code stands in the way. */
    val whyNotNow: Reach.NotNow? get() = notNow.takeIf { couldGoNow && !takesNow }
    private val couldGoNow: Boolean get() = fate == Fate.Waiting(Refusal.Why.WORKING) && isWorking && goesNow == null && gate == Gate.Open && isRemembered && outgoing?.text?.startsWith("/") == false
        // What came back stands before nothing.
        && kept.none(::isOpen)

    /** She stops where she is and reads it. A question that comes up meanwhile is never answered by it. */
    suspend fun sendNow() {
        if (!canSendNow) return
        pressed = outgoing?.id
        didNotGo = null
        goesNow = Tap(steadyMs())
        try {
            // That look may have taken it along already.
            while (isBusy) delay(20)
            busily { deliver() }
        } finally {
            // A question came up, or the page went away before it left: the word was for that moment.
            goesNow = null
        }
        pressed?.let(::saysThatItWaits)
    }

    /** Possible while nothing was sent, and after a failure. The text comes back into the field. */
    val canTakeBack: Boolean get() = when (fate) {
        is Fate.Waiting, is Fate.Failed, Fate.Uncertain -> true
        // From the computer: the other [takeBack].
        Fate.Unsure -> outgoing?.keep != null
        is Fate.AtTheComputer, Fate.Sending, Fate.Sent, null -> false
    }

    /**
     * The same words get another id only when the computer has let go of this one: a try can still be on its way, and no answer to a later
     * one knows of it. An older computer cannot be asked for that.
     */
    private val TalkMemory.Outgoing.mayBeOnItsWay: Boolean get() = tried && keep != null

    /** Of one that never left, or that went to a computer without [Keep]. All others: [takeBack] with the id. */
    fun takeBack() {
        val message = outgoing ?: return
        if (!canTakeBack || message.mayBeOnItsWay) return
        if (fate == Fate.Uncertain) mayBeRead = true
        bringBack(message, isWhole = fate != Fate.Failed(Failure.NO_FILE))
        finish()
        save()
    }

    /** Of a message whose files are gone only the words come back. */
    private fun bringBack(message: TalkMemory.Outgoing, isWhole: Boolean) {
        comesBack(message)
        if (isWhole) basket.bring(message.files)
    }

    /** [hasList]: the computer has said in this look which ones it has, and [outgoing] was not among them. [isOutside]: her page is not there, and nobody has looked into her talk. */
    private suspend fun deliver(hasList: Boolean = false, isOutside: Boolean = false) {
        var message = outgoing ?: return
        // The phone may have lain there over night with this talk open, and nobody remembers the words of yesterday.
        if (fate is Fate.Waiting && isOld(message)) { fate = Fate.Failed(Failure.LATE); isUnsaved = true; return }
        if (message.id == lastTry && message.keep == null && (fate is Fate.Waiting || fate == Fate.Unsure)) {
            lastTry = null
            if (fate is Fate.Waiting) takeBack() else fate = Fate.Uncertain
            return
        }
        when (fate) {
            // From outside [gate] is what stood there when her page was closed. A computer that keeps messages knows her, and never types into a question.
            is Fate.Waiting -> when (if (isOutside && keeps) Gate.Open else gate) {
                Gate.Ended -> { fate = Fate.Failed(Failure.ENDED); return }
                Gate.Question -> { fate = Fate.Waiting(Refusal.Why.QUESTION); return }
                is Gate.ReadOnly -> { fate = Fate.Waiting(Refusal.Why.UNKNOWN); return }
                Gate.Open -> {
                    // She reads them in the order in which they were written.
                    if (kept.any { it.isGoing }) { fate = Fate.Waiting(Refusal.Why.UNKNOWN); return }
                    // The phone alone could compare her talk with the one that it was written for, and it has a reading of long ago.
                    if (isOutside && !keeps) return
                    if (!keeps && message.mayBeOnItsWay) message = withoutKeep(message)?.also { if (pressed == message.id) pressed = it.id } ?: return
                    // As behind a lost answer: no error of the computer says that the words are nowhere.
                    if (message.mayBeOnItsWay && message.keep?.talk == null) return lay(unknown(message))
                    if (!keeps || message.keep == null) message = inItsTalk(message) ?: return
                    if (isWorking && goesNow == null && !(keeps && message.keep != null)) { fate = Fate.Waiting(Refusal.Why.WORKING); return }
                }
            }
            Fate.Unsure -> when {
                message.keep == null -> {
                    if (isOld(message) || ++retries > PATIENCE) { fate = Fate.Uncertain; return }
                    message = inItsTalk(message) ?: return
                }
                isOld(message) -> return lay(unknown(message))
                // The list of the computer comes first.
                !hasList -> return
                // Without the name of her talk it could come into the next one, and the person would not be asked.
                message.keep.talk == null || ++retries > PATIENCE -> return lay(unknown(message))
                !keeps -> return
            }
            Fate.Sending, Fate.Sent, Fate.Uncertain, is Fate.AtTheComputer, is Fate.Failed, null -> return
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
        goesNow = null
        if (fate != Fate.Unsure) fate = Fate.Sending
        val files = message.files.map { it.id }
        val keep = keepOf(message).takeIf { keeps }
        val result = try {
            when {
                keep != null -> way.sayKept(message.text, agent, message.id, files, keep, now)
                now != null -> way.sayNow(message.text, agent, message.id, files, now)
                else -> way.say(message.text, agent, message.id, files)
            }
        } catch (e: CancellationException) {
            // The page went away while the word was on its way. It may have arrived.
            if (outgoing?.id == message.id && fate == Fate.Sending) fate = Fate.Unsure
            throw e
        }
        if (outgoing?.id != message.id || fate == Fate.Sent) return
        reached(result != SayResult.NotSent)
        val atMs = steadyMs()
        // One that keeps messages types to whoever rests. It says this word when it has no room for one more.
        held = if (keep != null || result != SayResult.NotReady(Refusal.Why.WORKING) || !isBackground) null else (held?.takeIf { atMs - it.last <= GAP_MS }?.first ?: atMs)..atMs
        /** The person reads now that nothing was sent. So it is after a restart too: its words are only words again. One that may lie at the computer is asked for there. */
        fun failed(why: Failure) {
            if (!wasTried && message.keep == null) outgoing = message.copy(tried = false)
            fate = Fate.Failed(why)
            isUnsaved = true
        }
        /** It waits like a new one. [isNew]: nothing of it can be on its way, so it is a draft behind a restart, and nobody is asked before it comes back. */
        fun waits(why: Refusal.Why, isNew: Boolean) { fate = Fate.Waiting(why); note(message.copy(tried = !isNew)) }
        when (result) {
            SayResult.Sent -> if (isInTheTalk(message.id)) finish() else { fate = Fate.Sent; isUnsaved = true }
            SayResult.AgentEnded -> failed(Failure.ENDED)
            SayResult.Changed -> failed(Failure.CHANGED)
            SayResult.BadText -> failed(Failure.BAD_TEXT)
            SayResult.NoFile -> failed(Failure.NO_FILE)
            // The computer says these two before it looks the message up. About an earlier try they say nothing: that one may
            // have been typed, and only its answer was lost.
            SayResult.Clock -> if (wasTried) fate = Fate.Unsure else { note(message.copy(tried = false)); failed(Failure.CLOCK) }
            SayResult.TakenOff -> if (wasTried) fate = Fate.Unsure else waits(Refusal.Why.UNKNOWN, isNew = true)
            SayResult.Uncertain -> if (keep != null) lay(unknown(message).copy(isKnown = true)) else fate = Fate.Uncertain
            SayResult.NoAnswer -> fate = Fate.Unsure
            // No computer can say a no for a try that is still on its way.
            is SayResult.NotReady -> waits(result.why, isNew = message.keep == null)
            is SayResult.Taken -> lay(unknown(message).after(result.kept))
            // Only this try stayed on the phone. One before it may have arrived, and it does not count against the patience.
            SayResult.NotSent -> if (wasTried) { retries -= 1; fate = Fate.Unsure } else waits(Refusal.Why.UNKNOWN, isNew = true)
        }
    }

    /** She is not one of those any more for whom the computer keeps messages. Null: the words are not free, or nobody knows. */
    private suspend fun withoutKeep(message: TalkMemory.Outgoing): TalkMemory.Outgoing? {
        val answer = way.dropSaid(message.id)
        if (outgoing?.id != message.id) return null
        when (answer) {
            DropResult.DROPPED -> Unit
            DropResult.NO_ANSWER -> return null // the next look asks again
            DropResult.UNKNOWN, DropResult.BEGUN, DropResult.NOT_THERE -> { lay(unknown(message)); return null }
        }
        val next = message.copy(id = UUID.randomUUID(), tried = false, keep = null, pairing = null)
        newest = next.id
        note(next)
        return next
    }

    /**
     * A computer that does not keep it types into whatever talk she has. So the phone compares before each call: it goes only into the one that
     * stood before the person. Null: not now, and [fate] says whether it waits.
     */
    private fun inItsTalk(message: TalkMemory.Outgoing): TalkMemory.Outgoing? {
        fun waits(): TalkMemory.Outgoing? { if (fate != Fate.Unsure) fate = Fate.Waiting(if (isWorking) Refusal.Why.WORKING else Refusal.Why.UNKNOWN); return null }
        // What was read before the line broke says nothing about now. One that is on its way already is asked for all the same: else nobody could tell a tunnel from a computer that is off.
        if (fate != Fate.Unsure && reading.phase == TalkReading.Phase.LOST) return waits()
        // None had stood there. The first one that does is the one that it was written for.
        if (message.talk == null) return talkWithWords?.takeIf { source != null }?.let { talk -> message.copy(talk = talk).also { outgoing = it } } ?: message
        if (message.talk == source) return message
        // Her talk has no name for a moment while her note is written, and that is no other one.
        if (source == null) return waits()
        fate = if (fate == Fate.Unsure) Fate.Uncertain else Fate.Failed(Failure.CLEARED)
        return null
    }

    // At the computer

    /** It was written as long ago as a computer keeps one. */
    private fun isOld(message: TalkMemory.Outgoing) = steadyMs() - message.steadyMs >= KEPT_MS

    /**
     * The same of one from an earlier run. Two clocks have to say that it is not old: the one of the phone can be set, and the other
     * begins anew with it. When they do not agree nobody knows it.
     */
    private fun isInTime(message: TalkMemory.Outgoing): Boolean {
        val byTheClock = nowMs() - message.sentMs
        return message.start != null && message.start == start() && byTheClock in 0 until KEPT_MS && !isOld(message) && abs(byTheClock - (steadyMs() - message.steadyMs)) <= APART_MS
    }

    /** After two hours the person decides. */
    private fun letGoOfTheOld() = change(kept.map { if (it.isGoing && !isInTime(it.message)) it.copy(isGoing = false) else it })

    /** As it goes out now. The two hours of the computer count from the writing, however long the message was on this phone. */
    private fun aged(message: TalkMemory.Outgoing): Keep? =
        message.keep?.copy(oldMs = Moment(message.sentMs, message.steadyMs, message.start ?: -1).ageMs(Moment(nowMs(), steadyMs(), start() ?: -1)))

    /** One that comes late says so to her in any case. Whether she has said something since the phone does not know. A command can bear no line. */
    private fun keepOf(message: TalkMemory.Outgoing): Keep? = aged(message)?.let { if (steadyMs() - message.steadyMs > LATE_MS && !message.text.startsWith("/")) it.copy(line = message.late ?: it.line, always = true) else it }

    /**
     * The one that the phone still brings to the computer by itself, also while the page is closed. Never one from an earlier run of the app.
     * Whoever was told so hears its end as well: until she has it, or the person, it stays here, also as one that failed or as a doubt.
     */
    internal val going: Pair<TalkMemory.Outgoing, Fate>? get() =
        outgoing?.takeIf { it.keep?.talk != null }?.let { mine -> fate?.takeIf { it == Fate.Unsure || it is Fate.Waiting || (mine.id == promised || isLeft) && it != Fate.Sent }?.let { mine to it } }
    /** It was [going] at the end of a call. */
    private var promised: UUID? = null

    /** Whether anything is left to do for it. A command goes only with her page open, for it means the moment in which it was written. */
    internal val goes: Boolean get() = going.let { it != null && !it.first.isCommand && it.second !is Fate.Failed && it.second != Fate.Uncertain }
    private val TalkMemory.Outgoing.isCommand: Boolean get() = text.startsWith("/")

    /** The person opens her page anew, and does not mean a command of the last visit any more: none goes by itself now. */
    internal fun isVisitedAnew() {
        val mine = outgoing?.takeIf { it.isCommand } ?: return
        when {
            fate is Fate.Waiting && !mine.mayBeOnItsWay -> takeBack()
            // The computer had no room for it. The words come when it has let go of the id.
            fate is Fate.Waiting -> { lay(unknown(mine)); wants(mine.id, true) }
            // Only its answer was lost. A computer that keeps messages says what became of it.
            fate == Fate.Unsure -> { if (mine.keep != null) lay(unknown(mine)) else fate = Fate.Uncertain; save() }
        }
    }

    /** The phone brings it there also while her page is closed. A computer that keeps none any more waits for the page, and so does one from an earlier run, with all behind it. */
    internal val goesAlone: Boolean get() = when (fate) {
        is Fate.Waiting -> goes && keeps && kept.none { it.isGoing }
        Fate.Unsure -> goes
        else -> going != null
    }

    /** Another computer is open. */
    private var isLeft by mutableStateOf(false)

    /** Its computer is not the open one any more. Whether something goes on from here all the same: no command, for that means the moment in which it was written. */
    internal fun staysBehind(): Boolean {
        isLeft = outgoing?.text?.startsWith("/") == false
        return isLeft && going != null
    }
    internal fun isOpenedAgain() { isLeft = false }

    /** The computer is silent, so nobody asks it. After two hours the person decides all the same. */
    internal fun endsTheOld() {
        val mine = outgoing?.takeIf { going != null && !isBusy && isOld(it) } ?: return
        when (fate) {
            is Fate.Waiting -> { fate = Fate.Failed(Failure.LATE); isUnsaved = true }
            Fate.Unsure -> lay(unknown(mine))
            else -> return
        }
        save()
    }

    /**
     * The person wants something else with it, so it does not go by itself any more, whatever the computer answers to that. One that failed
     * goes no more as it is, and it keeps its reason until the computer [hasAnswered]. Whoever removed it does not need the reason.
     */
    internal fun halts(id: UUID, hasAnswered: Boolean = false, isRemoved: Boolean = false) {
        // The Inbox says it to every room, also of a message that is not hers.
        if (outgoing?.id == id) failedIsWanted = id.takeIf { !hasAnswered }
        // Its words may have been meant for another agent before. From now on each look asks for it.
        if (!hasAnswered) left -= id
        outgoing?.takeIf { it.id == id && it.keep != null && (hasAnswered || isRemoved || fate !is Fate.Failed) }?.let { lay(unknown(it)) }
        change(kept.map { if (it.message.id == id) it.copy(isGoing = false, isWanted = !hasAnswered && isOpen(it), isRemoved = !hasAnswered && isRemoved) else it })
        isUnsaved = true
        save()
    }
    /** What the computer has answered to the wish of the Inbox. */
    internal fun hears(id: UUID, answer: DropResult) {
        change(kept.map { if (it.message.id == id) it.behind(answer) else it })
        save()
    }
    /** The Inbox asks the computer for this one now, and says itself what came of it. */
    internal var askedInTheInbox: UUID? = null

    /** As [takeBack] with an id, for whoever does not wait for the answer. The wish stands in the note, and the next look asks for it. [those]: what the computer has named, beside all that wait there as far as this phone knows. */
    internal fun wantsBack(those: Collection<UUID>) {
        // One that failed can bear a wish already, and one that was removed stays so.
        outgoing?.takeIf { it.id in those && it.mayBeOnItsWay }?.let { lay(noted(it)) }
        for (one in kept) if (!one.isSent && !one.isWanted && !one.isRemoved && (one.back == null || one.isGoing || one.message.id in those)) wants(one.message.id, true)
    }

    /** The words of another agent become a card again, and mine the draft. Where one lies already they come as the letters that they are, and stay words from outside. */
    private fun comesBack(message: TalkMemory.Outgoing) {
        val lay = asACard(message)
        if (lay != null && card == null) {
            card = lay.words
            cardFrom = null
            draft = joined(lay.own, draft)
        } else {
            draft = joined(message.text, draft)
            val read = WordsOfAnother.read(message.text, heads)
            if (read != null) hasPasted(Pasted.commandsIn(read.words.plain))
        }
        hasPasted(message.pasted)
    }

    /** Null: it comes back as letters, or without such words. */
    private fun asACard(message: TalkMemory.Outgoing): WordsOfAnother.Read? = WordsOfAnother.read(message.text, heads)?.takeIf { it.isAllThere }

    /** This one was out when all were held. A computer that does not keep it cannot be asked to let go of it, so no other try follows. */
    private var lastTry: UUID? = null

    /**
     * Nothing goes from here by itself any more. What never left lies in the field again, or without her page where [bringsTheDropped] finds it.
     * The rest may be there by now, so the computer has to let go of it.
     */
    internal fun holdsBack() {
        if (fate is Fate.Waiting && isWatched) takeBack()
        outgoing?.takeIf { fate is Fate.Waiting && !it.mayBeOnItsWay }?.let { lay(unknown(it).behind(DropResult.DROPPED)); save() }
        outgoing?.takeIf { fate is Fate.Waiting || fate == Fate.Unsure || fate == Fate.Sending }?.let { lastTry = it.id; wantsBack(listOf(it.id)) }
        // Those of the run before would go as soon as her talk stands there.
        for (one in kept) if (one.isGoing) wants(one.message.id, true)
    }

    /** It stands on the disk before the computer is asked: in the next run nobody else knows of it. */
    private fun wants(id: UUID, isBack: Boolean) {
        didNotGo = null
        if (isBack) left -= id
        change(kept.map { if (it.message.id == id) it.copy(isGoing = false, isWanted = isBack && isOpen(it), isRemoved = false) else it })
        save()
    }

    /** The person wants it back, and the phone asks for that until the computer has answered. */
    fun isWantedBack(one: TalkMemory.AtTheComputer) = one.isWanted && isOpen(one)
    /** And of one that they have removed: what came of that. Null: they did not. */
    fun removalOf(one: TalkMemory.AtTheComputer): TalkMemory.Removal? = memory.removalOf(one, nowMs())
    /** The person has read that she may have it. */
    fun putsAway(id: UUID) { change(kept.filterNot { it.message.id == id && removalOf(it) == TalkMemory.Removal.TOO_LATE }); save() }

    private fun unknown(message: TalkMemory.Outgoing) = TalkMemory.AtTheComputer.unknown(message)
    private fun noted(failed: TalkMemory.Outgoing) = unknown(failed).copy(isWanted = failedIsWanted == failed.id)

    /** Out of the hands of the phone, and the field is free for the next words. */
    private fun lay(one: TalkMemory.AtTheComputer) {
        change(kept + one)
        finish()
    }

    private fun change(all: List<TalkMemory.AtTheComputer>) {
        // The list can have said that she has it while the person removed it.
        val now = all.map { if (it.isRemoved && (it.isSent || !it.isWanted && it.back == null)) it.tooLate() else it }.filterNot { it.isOver }
        if (now == kept) return
        kept = now
        // What was asked about one that is gone is over.
        if (now.none { it.message.id == missed?.id }) missed = null
        isUnsaved = true
    }

    /**
     * The person wanted these back, and only now it is certain. With her page before them the words come into the field. Without it they stay in
     * the note, where the Inbox finds them: in the field of somebody who ends nobody would.
     */
    private fun bringsTheDropped() {
        bringsTheNeverLeft()
        val all = dropped
        for (one in all) bringBack(one.message, isWhole = true)
        change(kept - all.toSet())
    }
    /** The last one first, for each comes to stand before what is there. */
    private val dropped: List<TalkMemory.AtTheComputer> get() = kept.filter { it.back == Kept.Why.DROPPED }.asReversed()

    /** From its place in the note into the field. The next [save] writes both in one piece, so the note has it once whenever the app ends. */
    private fun bringsTheNeverLeft() {
        val old = neverLeft ?: return
        neverLeft = null
        isUnsaved = true
        bringBack(old, isWhole = true)
    }

    private fun isOpen(one: TalkMemory.AtTheComputer) = !memory.isOfAnother(one.message) && one.isOpen(nowMs())

    /**
     * What became of them, and of one whose answer was lost. The list of the computer is asked first. One that it has spoken of and does not
     * name is asked for with its id ([missing]). False: nobody was asked, or no list came. [isBeforeThem]: her talk stands before the person.
     */
    private suspend fun askForKept(isBeforeThem: () -> Boolean = { false }): Boolean {
        val lost = outgoing?.takeIf { isLost }
        if (lost == null && kept.none(::isOpen)) { beside = emptyList(); return false }
        when (val answer = way.kept()) {
            is KeptRead.Rows -> {
                // It says itself whether one still waits that was to go now.
                if (missed?.isNow == true) missed = null
                val rows = answer.rows.associateBy { it.id }
                val mine = kept.map { it.message.id } + listOfNotNull(outgoing?.id)
                beside = answer.rows.filter { it.agent == agent && it.id !in mine }.map { it.kept }
                // Each as it stands here right before its own call: while the one before it was asked for, the person may have wanted it back.
                val heard = mutableMapOf<UUID, Pair<TalkMemory.AtTheComputer, TalkMemory.AtTheComputer>>()
                for (id in kept.map { it.message.id }) kept.firstOrNull { it.message.id == id }?.let { heard[id] = it to lookedUp(it, rows[id]?.kept, isBeforeThem).named(rows[id]?.name) }
                // And behind it as well.
                change(kept.map { one ->
                    val (then, said) = heard[one.message.id] ?: return@map one
                    if (one == then) said else said.copy(isGoing = false, isWanted = one.isWanted, isRemoved = one.isRemoved)
                })
                missed = missed?.takeIf { wish -> kept.any { it.message.id == wish.id && it.isWanted } }
                if (lost != null && outgoing?.id == lost.id) rows[lost.id]?.let { lay(unknown(lost).after(it.kept).named(it.name)) }
            }
            KeptRead.NotThere -> { beside = emptyList(); change(kept.map { if (isOpen(it)) it.copy(back = Kept.Why.UNCERTAIN, isKnown = false, isGoing = false, isWanted = false) else it }) }
            KeptRead.Lost -> { reached(false); return false }
        }
        return true
    }

    /** What else this phone has given for her, to several agents for example, as the last list said. The computer keeps the order of all of them. */
    private var beside by mutableStateOf(emptyList<Kept>())
    /** It types nothing for her behind a doubt. So whatever waits was given later. */
    private val isBehindAnother get() = Kept.Back(Kept.Why.UNCERTAIN) in beside

    /** One that the person wants back is asked for back once more: the list may still name it as one that waits, and she would get it. */
    private suspend fun lookedUp(one: TalkMemory.AtTheComputer, row: Kept?, isBeforeThem: () -> Boolean): TalkMemory.AtTheComputer {
        if (!isOpen(one) || one.message.id in left || one.message.id == askedInTheInbox) return one
        if (!one.isAskedFor(row)) return row?.let(one::after) ?: missing(one, isBeforeThem)
        // The tap waits for this look, and says it itself right behind it.
        if (asked?.id == one.message.id) return row?.let(one::after) ?: one
        val said = one.behind(way.dropSaid(one.message.id))
        if (one.isRemoved) return said
        if (said.back == Kept.Why.DROPPED) return said
        return row?.let(said::after) ?: if (said.isWanted) said else missing(said, isBeforeThem)
    }

    /** The list says nothing about it. Its id is never new again there, so the same call once more asks and sends nothing. */
    private suspend fun missing(one: TalkMemory.AtTheComputer, isBeforeThem: () -> Boolean): TalkMemory.AtTheComputer {
        // This one the call would send.
        if (one.isGoing && (!isBeforeThem() || one.message.id in unseen)) return one
        val uncertain = one.copy(back = Kept.Why.UNCERTAIN, isKnown = false, isGoing = false)
        // The list may have been a long time on its way.
        if (one.isGoing && !isInTime(one.message)) return uncertain
        val keep = if (one.isGoing) keepOf(one.message) else aged(one.message)
        // One that the computer never spoke of may be new to it, and ids of long ago are forgotten: there it would send. Without the name of her talk that could be into the next one.
        if (!one.isKnown && !one.isGoing || keep?.talk == null || nowMs() - one.message.sentMs > KEPT_MS + TalkMemory.TOLD_MS) return uncertain
        return when (val answer = way.sayKept(one.message.text, agent, one.message.id, one.message.files.map { it.id }, keep, now = null)) {
            SayResult.Sent -> one.copy(isSent = true)
            is SayResult.Taken -> one.after(answer.kept)
            // The next look asks again.
            SayResult.NoAnswer, SayResult.NotSent, SayResult.Clock, SayResult.TakenOff, is SayResult.NotReady -> one
            else -> uncertain
        }
    }

    /** The person has sent it within the last minute. */
    internal val isFresh: Boolean get() = outgoing?.let { steadyMs() - it.steadyMs < FRESH_MS } == true

    /** It waited longer than anybody remembers, and the next look gives it up. */
    internal val isLate: Boolean get() = fate is Fate.Waiting && outgoing?.let(::isOld) == true

    /** The answer to my last one was lost, and the computer can be asked for it. */
    internal val isLost: Boolean get() = outgoing?.keep != null && fate == Fate.Unsure

    /** For whoever looks after the messages of all agents, while the page of this one is not there. */
    internal suspend fun asksForKept() {
        if (isBusy || !isRemembered) return
        busily {
            // Without the name of her talk nothing goes from outside of it.
            val wasGoing = goes
            val hasList = askForKept()
            if (isWatched) bringsTheDropped()
            if (wasGoing) deliver(hasList, isOutside = true)
        }
    }

    /** The Inbox has heard for whom those were that came back. While something is on its way the next look says it. */
    internal fun hearsNames(of: (UUID) -> String?) {
        if (isBusy || !isRemembered) return
        val now = kept.map { it.named(of(it.message.id)) }
        if (now == kept) return
        change(now)
        save()
    }

    /** The person gives its words to another agent now, so its computer is not asked for it any more. */
    internal fun leaves(id: UUID) {
        left += id
        // Nor does it go from here when her page opens again, for the first time or once more.
        val mine = outgoing?.takeIf { it.id == id && fate !is Fate.Failed } ?: return
        fate = if (mine.tried) Fate.Uncertain else Fate.Failed(Failure.GIVEN_ON)
    }
    private val left = mutableSetOf<UUID>()

    /** She has it, or may get it still: it went from here, and has not come back. */
    internal fun mayHaveLeft(id: UUID): Boolean = outgoing?.takeIf { it.id == id }?.let { it.tried && fate !is Fate.Failed }
        ?: (kept.any { it.message.id == id && (it.back == null || it.isSent || it.back == Kept.Why.UNCERTAIN) } || isInTheTalk(id))
    /** She has it for certain, so nobody has to be asked. */
    internal fun hasArrived(id: UUID): Boolean = outgoing?.id == id && fate == Fate.Sent || kept.any { it.message.id == id && it.isSent } || isInTheTalk(id)

    /** The person needs it no longer. */
    internal suspend fun forgets(id: UUID) {
        // Before anything else can bring it into the field.
        if (neverLeft?.id == id) { neverLeft = null; return keep() }
        while (isBusy) delay(20)
        if (isTakenBack(id)) return
        busily { if (outgoing?.id == id) finish() else change(kept.filterNot { it.message.id == id }) }
    }
    /** Its words are wanted here since they removed it in the Inbox. That was the last word. */
    internal fun isTakenBack(id: UUID): Boolean = kept.any { it.message.id == id && !it.isRemoved && (isWantedBack(it) || asked == Asked(id, isNow = false)) }

    fun fateOf(one: TalkMemory.AtTheComputer): Fate = when {
        one.isSent -> Fate.Sent
        one.isGoing -> Fate.Unsure
        one.back == null -> Fate.AtTheComputer(one.why, one.untilMs, isBehind = isBehindAnother || kept.takeWhile { it != one }.any { it.isKnown && it.back == Kept.Why.UNCERTAIN })
        else -> fateOf(one.back)
    }

    /** What became of [newest]. Null: it stands in the talk, or the person has it back. */
    val newestFate: Fate? get() = if (outgoing != null) fate else kept.firstOrNull { it.message.id == newest }?.let(::fateOf)

    /** Only the first: none goes before one that was given earlier. And only one that waits for her work: a draft in her field stands in the way of this too. */
    fun canGoNow(one: TalkMemory.AtTheComputer) = couldGoNow(one) && takesNow
    /** As [whyNotNow]. That the computer keeps it is true all the same: it goes when she is ready, and the phone is not needed for that. */
    fun whyNotNow(one: TalkMemory.AtTheComputer): Reach.NotNow? = notNow.takeIf { couldGoNow(one) && !takesNow }
    private fun couldGoNow(one: TalkMemory.AtTheComputer) =
        isWorking && one.why == Refusal.Why.WORKING && gate == Gate.Open && one == kept.firstOrNull(::isOpen) && one.back == null && !one.isRemoved && nowMs() < one.untilMs && !one.message.text.startsWith("/")
            // All wait equally long, so whoever ends first was given first.
            && !isBehindAnother && beside.none { it is Kept.Waits && it.untilMs <= one.untilMs }

    /** The button stands there again as if nobody had pressed it. */
    private fun saysThatItWaits(id: UUID) { if (outgoing?.id == id && canSendNow || kept.any { it.message.id == id && canGoNow(it) }) didNotGo = id }

    /** As [sendNow] of a message that is still here. While the computer keeps it the same id is the same message. */
    suspend fun sendNow(id: UUID) {
        if (asked != null || kept.none { it.message.id == id && canGoNow(it) }) return
        asked = Asked(id, isNow = true)
        val tap = Tap(steadyMs())
        missed = null
        // The last word of the person counts.
        wants(id, false)
        try {
            while (isBusy) delay(20)
            busily {
                val one = kept.firstOrNull { it.message.id == id && canGoNow(it) } ?: return@busily
                val keep = aged(one.message) ?: return@busily
                val result = way.sayKept(one.message.text, agent, id, one.message.files.map { it.id }, keep, now = tap)
                if (result == SayResult.NoAnswer || result == SayResult.NotSent) missed = asked
                change(kept.map {
                    when {
                        it.message.id != id -> it
                        result == SayResult.Sent -> it.copy(isSent = true)
                        result == SayResult.Uncertain -> it.copy(back = Kept.Why.UNCERTAIN)
                        result is SayResult.Taken -> it.after(result.kept)
                        else -> it // the next look asks
                    }
                })
                if (missed == null) saysThatItWaits(id)
            }
        } finally { asked = null }
    }

    /** The words come into the field only when the computer has let go of them: else she could get them twice. */
    suspend fun takeBack(id: UUID) {
        // The page has said that she may have read it, so the person decides.
        val isDoubt = kept.any { it.message.id == id && it.back == Kept.Why.UNCERTAIN && !it.isGoing }
        // To the first wish the computer has answered already.
        val isTooLate = kept.any { it.message.id == id && removalOf(it) == TalkMemory.Removal.TOO_LATE }
        val mine = outgoing?.takeIf { it.id == id }
        if (mine != null) {
            if (asked != null || !canTakeBack) return
            if (!mine.mayBeOnItsWay) return takeBack()
            // It stands among those at the computer until that has let go of it. Files that are gone there do not come back.
            lay(unknown(if (fate == Fate.Failed(Failure.NO_FILE)) mine.copy(files = emptyList()) else mine))
        }
        if (asked != null || kept.none { it.message.id == id && !it.isSent }) return
        wants(id, true)
        asked = Asked(id, isNow = false)
        missed = null
        val wasWatched = isWatched
        try {
            while (isBusy) delay(20)
            busily {
                val one = kept.firstOrNull { it.message.id == id && !it.isSent } ?: return@busily
                fun here(isFree: Boolean = false) {
                    if (!isFree && one.back == Kept.Why.UNCERTAIN) mayBeRead = true
                    bringBack(one.message, isWhole = one.back != Kept.Why.NO_FILE)
                    change(kept.filterNot { it.message.id == id })
                    save()
                }
                val isUncertain = one.back == Kept.Why.UNCERTAIN
                if (one.back != null && !isUncertain) { here(); way.dropSaid(id); return@busily }
                // This computer has no word about it for the pairing of now, and would call it dropped all the same.
                if (isTooLate || memory.isOfAnother(one.message)) return@busily here()
                val answer = way.dropSaid(id)
                val rest = one.copy(isWanted = one.isWanted && answer == DropResult.NO_ANSWER)
                change(kept.map { if (it.message.id == id) rest else it })
                when (answer) {
                    // Whoever has left her page meanwhile finds it in the Inbox.
                    DropResult.DROPPED -> if (wasWatched && !isWatched) change(kept.map { if (it.message.id == id) rest.behind(answer) else it }) else here(isFree = true)
                    // Nobody holds it there any more. That she may have it is said now, and the next tap is for a person who knows it.
                    DropResult.UNKNOWN -> if (isDoubt) here() else change(kept.map { if (it.message.id == id) it.copy(back = Kept.Why.UNCERTAIN, isKnown = false) else it })
                    DropResult.NOT_THERE -> if (isDoubt) here()
                    // She has it, most likely, and the list says so for a day. Only behind that nobody knows more than the person.
                    DropResult.BEGUN -> if ((!isOpen(one) || !one.isKnown && askForKept() && rest in kept) && isDoubt) here()
                    DropResult.NO_ANSWER -> missed = asked
                }
            }
        } finally { asked = null }
    }

    private fun finish() {
        outgoing = null
        goesNow = null
        held = null
        fate = null
        isUnsaved = true
    }

    // Remembering

    private fun remember() {
        val note = try { memory.load(key) } catch (_: TalkMemory.Unreadable) { return }
        isRemembered = true
        if (reading.source == null || reading.source == note.source) reading = reading.copy(source = note.source, lastRead = note.lastRead)
        val written = draft // before the note could be read
        val lay = WordsOfAnother.read(note.draft, heads, isDraft = true)?.takeIf { it.isAllThere }
        val isFree = card == null
        if (lay != null && isFree) card = lay.words
        text = joined(if (lay != null && isFree) lay.own else note.draft, written)
        mayBeRead = mayBeRead || note.mayBeRead
        pasted = note.pasted + pasted + (if (lay != null && !isFree) Pasted.commandsIn(lay.words.plain) else emptyList())
        basket.bring(note.files)
        missing = note.missing
        notArrived = missing
        // An earlier pairing gave these, so nobody tells this one what becomes of them.
        fun ofNow(one: TalkMemory.AtTheComputer) = if (memory.isOfAnother(one.message) && (one.back == null || one.back == Kept.Why.UNCERTAIN)) one.copy(back = Kept.Why.UNCERTAIN, isKnown = false, isGoing = false, isWanted = false) else one
        val (over, known) = (note.kept.map(::ofNow) + kept).partition { it.isOver }
        // What the Inbox got back is among them until her page is there: this talk can live for a question of hers alone.
        kept = known
        if (over.isNotEmpty()) isUnsaved = true
        unseen = unseen + kept.map { it.message.id } + listOfNotNull(note.outgoing?.id)
        val old = note.outgoing ?: return
        if (outgoing != null) return
        if (old.tried && old.keep != null) {
            // The computer may have it, and can be asked.
            newest = old.id
            change(kept + ofNow(TalkMemory.AtTheComputer.cutOff(old)))
        } else if (old.tried) {
            // It may have arrived. Sending it now, much later, would surprise everybody: the person decides.
            outgoing = old
            newest = old.id
            fate = Fate.Uncertain
        } else {
            // It never left. A message of yesterday does not go by itself today, and this talk can live without her page: until that is there the Inbox names it.
            neverLeft = old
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
    /** All that the person wrote here outlives the app. */
    internal val isWritten: Boolean get() = isRemembered && !isUnsaved

    /** Also when the page goes away and when the app leaves the front. */
    fun save() {
        val missing = basket.missing
        if (!isUnsaved && missing == this.missing) return
        // Loaded when the note could not be read, saved after it can: first bring back what is there, or its message would be lost.
        if (!isRemembered) remember()
        // It is never written over, so the words stand on the screen alone.
        if (!isRemembered) { isNotSaved = true; return }
        // The person has read that it did not go, so the next run of the app does not bring it there.
        val failed = outgoing?.takeIf { fate is Fate.Failed && it.mayBeOnItsWay }
        // Of a message whose files are gone only the words come back, as in [takeBack].
        val leaving = outgoing.takeIf { fate != Fate.Sent && failed == null }?.let { if (fate == Fate.Failed(Failure.NO_FILE) && !it.tried) it.copy(files = emptyList()) else it } ?: neverLeft
        val isDone = memory.save(TalkMemory.Note(reading.source, reading.lastRead, card?.noted(draft) ?: draft, leaving, basket.arrived, missing, pasted, kept = kept.filterNot { it.isSent } + listOfNotNull(failed?.let(::noted)), mayBeRead = mayBeRead), key)
        if (isDone) this.missing = missing
        isUnsaved = !isDone
        isNotSaved = !isDone
    }

    private suspend fun busily(work: suspend () -> Unit) {
        isBusy = true
        try { work() } finally { isBusy = false; going?.let { promised = it.first.id }; save() }
    }

    companion object {
        /** Whether it is not certain what became of a message to her. What cannot be read may hold one. */
        internal fun isInDoubt(agent: AgentId, memory: TalkMemory, nowMs: Long = System.currentTimeMillis()): Boolean = try {
            // One that was removed too late holds back nothing there: the computer has answered.
            memory.load(TalkMemory.keyOf(agent)).run { outgoing?.tried == true || kept.any { !it.isSent && memory.removalOf(it, nowMs) != TalkMemory.Removal.TOO_LATE && (it.back == Kept.Why.UNCERTAIN || it.back == null && memory.isOfAnother(it.message)) } }
        } catch (_: TalkMemory.Unreadable) { true }

        internal fun fateOf(back: Kept.Why): Fate = when (back) {
            // Those that were dropped do not stand anywhere.
            Kept.Why.UNCERTAIN, Kept.Why.DROPPED -> Fate.Uncertain
            Kept.Why.LATE -> Fate.Failed(Failure.LATE)
            Kept.Why.ENDED -> Fate.Failed(Failure.ENDED)
            Kept.Why.CLEARED -> Fate.Failed(Failure.CLEARED)
            Kept.Why.SPOKEN -> Fate.Failed(Failure.SPOKEN)
            Kept.Why.REFUSED -> Fate.Failed(Failure.REFUSED)
            Kept.Why.NO_FILE -> Fate.Failed(Failure.NO_FILE)
        }

        /** Two texts in one field: neither takes the place of the other. */
        internal fun joined(one: String, other: String) = listOf(one, other).filter { it.isNotEmpty() }.joinToString("\n")

        /** How often a lost answer is asked for again before the person has to look. */
        internal const val PATIENCE = 20

        /** So long a computer has to call her rest work, with no longer pause between two times than that: three times at least. */
        internal const val HELD_MS = 60_000L
        private const val GAP_MS = HELD_MS / 2

        /** So long nobody says of a message that it was not sent. */
        private const val FRESH_MS = 60_000L

        /** Behind that a message is late, and she is told when it was written. */
        internal const val LATE_MS = 2 * 60_000L

        /** So far the two clocks of the phone may be apart. */
        private const val APART_MS = 60_000L

        /** So long the computer keeps one. */
        internal const val KEPT_MS = 2 * 3_600_000L
    }
}
