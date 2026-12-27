package io.github.umitkacar.kovanz.several

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.several.ToSeveral.End
import io.github.umitkacar.kovanz.several.ToSeveral.One
import io.github.umitkacar.kovanz.several.ToSeveral.Why
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.KeptRead
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.talk.TalkWay
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one message to several agents of a computer: its calls, one after the other, and what became of each. Nobody gets it twice: the
 * whole list with its ids is on the disk before the first call, and after a new start no id is said again that was said before.
 * It draws nothing and knows no words of a language. For the main thread only.
 */
internal class SeveralRoom(private val way: TalkWay, private val memory: SeveralMemory, /** A clock that nobody can set. */ private val steadyMs: () -> Long = SystemClock::elapsedRealtime, /** Which start of the phone this is. Below zero: it does not say it. */ private val start: () -> Int = { -1 }, private val nowMs: () -> Long = System::currentTimeMillis) {
    /** Why the calls stopped before the last one. */
    enum class Stop {
        /** The app left the front, or was ended. */ LEFT,
        /** The call did not leave the phone, or no answer comes any more. */ NO_LINE,
        CLOCK, TAKEN_OFF,
        /** The disk does not take the mark that comes before a call. */ NOT_KEPT,
    }

    var message by mutableStateOf<ToSeveral?>(null)
        private set
    var isSending by mutableStateOf(false)
        private set
    var stopped by mutableStateOf<Stop?>(null)
        private set
    /** There is a file and it cannot be read now. It may name a message that somebody has, so no other begins. */
    var isUnreadable = false
        private set

    var isTakingBack by mutableStateOf(false)
        private set
    /** How the last taking back or putting away ended, when it did not end well. */
    enum class Back { /** The computer has not answered for each. */ NOT_ALL, /** They have it, or may have it. */ NOTHING, /** It still stands here: the computer has not answered. */ NOT_AWAY, /** Or the disk does not take the words that can still come back. */ NOT_KEPT, /** Or it does not let go of the page. */ NOT_DELETED }
    var back by mutableStateOf<Back?>(null)
        private set
    /** The disk has an older word of it than the one that stands here. */
    private var isNotWritten by mutableStateOf(false)
    /** And a wish has no answer yet. Did the disk refuse that one, the next run of the app knows nothing of it, and she gets the message. */
    val isWishNotWritten: Boolean get() = isNotWritten && asksOn
    /** How often the calls, or the taking back, have ended. */
    var ends by mutableIntStateOf(0)
        private set

    /** One of them at a time asks the computer. A press waits for a look that is on its way, or it would do nothing without a word. */
    private val turn = Mutex()
    private var hasLeft = false
    /** Handed over since this app began, and no answer has come. Only these may be said once more, for a while after their own first call: a later press is for the rest. */
    private val fresh = mutableMapOf<UUID, Long>()

    init { load() }

    fun load() {
        if (isSending || message != null) return
        val read = try { memory.load() } catch (_: TalkMemory.Unreadable) { isUnreadable = true; return }
        isUnreadable = false
        val now = read?.after(memory.pairing)
        message = now
        isNotWritten = !memory.writesDown()
        if (now == null || goAway()) return
        if (now != read) keeps(now)
        endsTheLate()
        if (left > 0) stopped = Stop.LEFT
        letGoOfTheWords()
    }

    /** Nobody gets the words from here any more. Whoever is in doubt may have them. */
    val isSettled: Boolean get() = !isUnreadable && !isSending && !isTakingBack && message?.ones?.none { it.canGo || it.end is End.Waits } != false

    /** Another can take the place of the one before: its words are not in it any more. Whoever is in doubt cannot be chosen for that. */
    val canReplace: Boolean get() = isSettled && message?.text == null

    /** The one before is over, or was put away. */
    val canBegin: Boolean get() = canReplace && message?.ones?.none { it.isOpen } != false

    /** One of them at least was handed over. */
    val hasBegun: Boolean get() = message?.ones?.any { it.tried } == true

    /** So many have not got it for certain, and can. */
    val left: Int get() = message?.ones?.count { it.canGo } ?: 0

    /**
     * Writes down all of it. False: nothing has gone out and nothing will, so the words stay where they are. Of [to] those come
     * first for whom the computer keeps it, for there it is only written down.
     */
    fun begin(text: String, line: String, to: List<Choice.Person>): Boolean {
        if (!canReplace || line.isEmpty() || NotForSeveral.of(text) != null || to.isEmpty() || to.size > Choice.MOST) return false
        val ones = to.sortedBy { it.gets != Gets.WHEN_FREE }.map { One(it.agent ?: return false, talk = it.talk) }
        val new = ToSeveral(text.trim(), line, nowMs(), ones, memory.pairing, owed = doubtsThere(), steadyMs = steadyMs(), start = start())
        if (!becomes(new)) return false
        fresh.clear()
        stopped = null
        back = null
        return true
    }

    /** The calls to all who have not got it. The app has to be in front meanwhile, for the key that signs them. [line]: when the person pressed. Null: as [begin] was told. */
    suspend fun go(line: String? = null) {
        if (isSending || isTakingBack || left == 0) return
        isSending = true
        stopped = null
        back = null
        hasLeft = false
        var lost = 0
        try { turn.withLock {
            // On the disk with the mark of the first call.
            message = message?.let { it.copy(calledMs = nowMs(), line = line ?: it.line) }
            pressedMs = steadyMs()
            if (message?.owed?.isNotEmpty() == true && askTheList()) paysWhatIsOwed()
            for (one in message?.ones.orEmpty().filter { it.canGo }) {
                if (hasLeft) stopped = Stop.LEFT
                if (stopped != null) break
                if (isLate(one)) { put(one.id) { it.copy(end = End.Not(Why.LATE)) }; continue }
                lost = if (say(one.id)) 0 else lost + 1
                // Each lost answer costs ten seconds and makes a doubt. So the computer is asked whether it is there at all.
                if (lost == LOST_AT_MOST) { lost = 0; if (!askTheList()) stopped = Stop.NO_LINE }
            }
            if (stopped == null) settle()
            if (left == 0) stopped = null
            letGoOfTheWords()
        } } finally {
            isSending = false
            ends += 1
        }
    }

    /**
     * Her words could not be read, so the message names no talk, and the computer would type it into any. That is for the moment in which
     * the person ticked her, and not for a rest that goes hours later. All others are held by the name of their talk.
     */
    private fun isLate(one: One): Boolean = one.canGo && one.talk == null && message?.let { maxOf(abs(nowMs() - it.sentMs), passed(it)) > TalkRoom.KEPT_MS } == true

    /** So much has passed for certain, whatever the clock on the wall was set to. The steady one begins anew with the phone, and then all of its time lies behind the press. */
    private fun passed(of: ToSeveral): Long {
        val since = of.steadyMs ?: return 0
        val now = steadyMs()
        val isAnother = of.start >= 0 && start().let { it >= 0 && it != of.start }
        return if (isAnother || now < since) now else now - since
    }

    /** True: somebody gets it no more. The person can write to them anew. */
    private fun endsTheLate(): Boolean {
        val all = message ?: return false
        if (all.ones.none(::isLate)) return false
        keeps(all.copy(ones = all.ones.map { if (isLate(it)) it.copy(end = End.Not(Why.LATE)) else it }))
        if (left == 0) stopped = null
        return true
    }

    /** The app is not in front any more. The call that is on its way has its signature and may end. */
    fun leave() { if (isSending) hasLeft = true }

    /** Whoever is in doubt: the list first, and whom it does not name gets the same id once more. The computer then says what it knows of it.
     * Without her talk nobody could say into which conversation it comes by then, and it stays a doubt. */
    private suspend fun settle() {
        if (inDoubt().isEmpty() || !askTheList()) return
        for (one in inDoubt().filter { it.talk != null }) {
            if (stopped != null || hasLeft) return
            if (nowMs() - (fresh[one.id] ?: continue) <= AGAIN_MS) say(one.id)
        }
    }
    private fun inDoubt() = message?.ones.orEmpty().filter { it.tried && it.end == null && !it.isWanted && it.id in fresh }

    /** [ToSeveral.calledMs] by the clock that nobody can set. All calls belong to one press: who gets the rest hours later has two hours from there. */
    private var pressedMs = 0L

    /** One call. False: no answer came. */
    private suspend fun say(id: UUID): Boolean {
        val all = message ?: return true
        val one = all.ones.firstOrNull { it.id == id } ?: return true
        val text = all.text ?: return true
        // The mark goes to the disk before the call: after a sudden end the app must not send it again.
        if (!one.tried && !put(id) { it.copy(tried = true, end = null) }) {
            put(id) { one }
            stopped = Stop.NOT_KEPT
            return true
        }
        fresh.getOrPut(id) { nowMs() }
        // The line goes before the words in any case: a question can stand there without a mark, and nobody looks at twenty as closely as at one.
        val result = way.sayKept(text, one.agent, id, emptyList(), Keep(all.line, seenMs = 0, always = true, talk = one.talk, oldMs = steadyMs() - pressedMs), now = null)
        // Taken back while the call was out: its answer is the older word.
        fun ends(end: End) { fresh -= id; put(id) { if (it.end == End.TakenBack) it else it.copy(end = end, isWanted = it.isWanted && end is End.Waits) } }
        /** A no speaks of this call alone. Was an answer lost before, that try can still be under way, and the doubt stays. With nothing there a wish is over: it must not take back what the person sends later. */
        fun not(why: Why) { if (!one.tried) { fresh -= id; put(id) { it.copy(tried = false, end = End.Not(why), isWanted = false) } } }
        /** This speaks of one call alone, and of all that would follow it. One before it may have arrived. */
        fun stops(why: Stop) { put(id) { it.copy(tried = one.tried, isWanted = it.isWanted && one.tried) }; stopped = why }
        when (result) {
            SayResult.Sent -> ends(End.Has)
            is SayResult.Taken -> ends(endOf(result.kept))
            SayResult.Uncertain -> ends(End.Back(Kept.Why.UNCERTAIN))
            SayResult.AgentEnded -> not(Why.ENDED)
            SayResult.Changed -> not(Why.CHANGED)
            // No file goes along, so a word about one is a word about this message.
            SayResult.BadText, SayResult.NoFile -> not(Why.BAD_TEXT)
            is SayResult.NotReady -> not(Why.NOT_READY)
            SayResult.Clock -> stops(Stop.CLOCK)
            SayResult.TakenOff -> stops(Stop.TAKEN_OFF)
            SayResult.NotSent -> stops(Stop.NO_LINE)
            SayResult.NoAnswer -> return false
        }
        return true
    }

    private fun endOf(kept: Kept): End = when (kept) {
        Kept.Sent -> End.Has
        is Kept.Waits -> End.Waits(kept.why, kept.untilMs)
        is Kept.Back -> if (kept.why == Kept.Why.DROPPED) End.TakenBack else End.Back(kept.why)
    }

    /** What became of those that wait or are in doubt. To be asked for as long as one is open. */
    suspend fun look() {
        isNotWritten = !memory.writesDown()
        if (!isSending && !isTakingBack && endsTheLate()) ends += 1
        letsGoOfTheHiddenOnes()
        if (goAway() || !isWorthAsking() || !turn.tryLock()) return
        try { if (askTheList()) { paysWhatIsOwed(); letsGoOfTheWanted() }; letGoOfTheWords() } finally { turn.unlock() }
    }

    /** The list names each for a day after its end, and that is two hours after the press at the latest. Behind that a doubt stays one, and nobody is asked. */
    private fun isWorthAsking() = message?.let { all -> all.waiting.isNotEmpty() || (all.inDoubt > 0 || all.owed.isNotEmpty()) && nowMs() - all.calledMs < NAMED_MS } == true

    /**
     * One call for all of them. The list names for a day whoever has it, waits or came back. Who is missing there is in doubt, and no id
     * is said again for that: did the call never arrive, she would get it now, hours later.
     */
    private suspend fun askTheList(): Boolean {
        val rows = when (val answer = way.kept()) {
            is KeptRead.Rows -> answer.rows.associate { it.id to it.kept }
            KeptRead.NotThere -> emptyMap()
            KeptRead.Lost -> return false
        }
        for (one in message?.ones.orEmpty().filter { it.isOpen }) {
            val row = rows[one.id]
            when {
                row != null -> { fresh -= one.id; put(one.id) { it.copy(end = endOf(row), isWanted = it.isWanted && row is Kept.Waits) } }
                one.end is End.Waits -> put(one.id) { it.copy(end = null) }
            }
        }
        // One that only waits goes all the same, and nobody lets go of it.
        owes { id -> rows[id].let { it == null || it == Kept.Back(Kept.Why.UNCERTAIN) } }
        return true
    }

    /**
     * Whoever still waits does not get it. Whoever has it by now keeps it. [all]: also whoever was not reached, and whoever is in doubt.
     * An earlier call can still be on its way, so the computer is asked for each. True: it has answered for each.
     */
    suspend fun takeBack(all: Boolean = false): Boolean {
        fun those() = message?.ones.orEmpty().filter { if (all) it.canBeTakenBack else it.end is End.Waits }.map { it.id }
        // Whoever was not called has nothing to give back.
        fun wants(ids: List<UUID>) { message?.let { now -> now.copy(ones = now.ones.map { if (it.id in ids && it.tried) it.copy(isWanted = true) else it }) }?.let { if (it != message) keeps(it) } }
        if (isSending || isTakingBack) return false
        back = null
        // Nobody is asked, so there is nothing to say of it either.
        val pressed = those()
        if (pressed.isEmpty()) return true
        isTakingBack = true
        // The wish for all of them stands on the disk before anybody waits for anything: the app may end, or another computer may be opened, while a look has the turn.
        wants(pressed)
        try { turn.withLock {
            var isAnswered = true
            val ids = those()
            wants(ids)
            for (id in ids) if (letsGoOf(id) == DropResult.NO_ANSWER) isAnswered = false
            // The look before may have asked for some of them already.
            val isOneBack = message?.ones?.any { it.end == End.TakenBack && (it.id in pressed || it.id in ids) } == true
            // The list knows what became of the others.
            if (message?.ones?.any { it.isOpen } == true) askTheList()
            letGoOfTheWords()
            if (left == 0) stopped = null
            back = if (!isAnswered) Back.NOT_ALL else if (!isOneBack) Back.NOTHING else null
            return isAnswered
        } } finally {
            isTakingBack = false
            ends += 1
        }
    }

    /** One of them, and what the computer has said to it. */
    private suspend fun letsGoOf(id: UUID): DropResult = way.dropSaid(id).also { answer ->
        if (answer == DropResult.DROPPED || answer == DropResult.UNKNOWN) fresh -= id
        if (answer != DropResult.NO_ANSWER) put(id) { it.behind(answer) }
    }

    /** Those that were taken back without an answer, also in the run before. False: again none came for one of them, and the next look asks. */
    private suspend fun letsGoOfTheWanted(): Boolean {
        val wanted = wantedThere()
        val isAnswered = wanted.all { letsGoOf(it.id) != DropResult.NO_ANSWER }
        if (isAnswered && wanted.isNotEmpty() && back == Back.NOT_ALL) back = null
        return isAnswered
    }

    /**
     * All agents are stopped, and somebody else asks the computer for what waits there. Whoever gives no answer to that is asked with the next
     * look, also in the next run. A call whose answer is still out counts as one that waits. [those]: what the computer has named; ids of other messages are none of these.
     */
    fun wantsBack(those: Collection<UUID>) {
        wantsHiddenBack(those)
        val now = message ?: return
        val next = now.copy(ones = now.ones.map { if (it.tried && (it.end is End.Waits || it.end == null || it.isOpen && it.id in those)) it.copy(isWanted = true) else it })
        if (next != now) { stops += 1; keeps(next) }
    }

    /** The computer has let go of [id], for all agents were stopped. False: it is none of this message. */
    fun wasTakenBack(id: UUID): Boolean {
        if (message?.ones?.any { it.id == id } != true) return false
        stops += 1
        fresh -= id
        put(id) { it.copy(end = End.TakenBack, isWanted = false) }
        return true
    }

    /** How often a stop of all has changed something of this message. */
    private var stops = 0

    /**
     * The person has read it. What waits at the computer goes to her all the same. A doubt holds back there all else that this phone
     * writes to her, and only its id can end that. So the computer lets go of each before the ids go from here. As long as one waits the
     * words stay on the disk without a page, for the computer can still give them back. Did somebody not get them for certain, [writes] puts
     * them into the field as in [handsOver]: they stand nowhere else. False: it stays.
     */
    suspend fun putAway(writes: (String?) -> Boolean): Boolean {
        if (isSending || isTakingBack) return false
        back = null
        // Whoever still waits gets it all the same, but for those that were taken back.
        if (doubtsThere().isNotEmpty() || wantedThere().isNotEmpty()) {
            val before = stops
            isTakingBack = true
            try {
                if (!turn.withLock { askTheList() && letsGoOfTheWanted() && letsGoOfDoubts() }) { back = Back.NOT_AWAY; return false }
            } finally {
                isTakingBack = false
                ends += 1
            }
            // All were stopped meanwhile. The report counts on this page for the words, and the person has not seen yet what came back.
            if (stops != before) return false
        }
        val waits = message?.ones.orEmpty().mapNotNull { one -> (one.end as? End.Waits)?.let { one.id to it.untilMs } }.toMap()
        val words = message?.text
        val isMissed = words != null && message?.ones.orEmpty().any { it.canGo || it.isFree }
        if (isMissed && !writes(words)) { back = Back.NOT_KEPT; ends += 1; return false }
        if (words != null && waits.isNotEmpty() && !memory.changesHidden(nowMs()) { all -> all.filter { it.untilMs.keys.none(waits::containsKey) } + SeveralMemory.Hidden(words, waits) }) { if (isMissed) writes(null); back = Back.NOT_KEPT; ends += 1; return false }
        if (forget()) return true
        if (isMissed) writes(null)
        back = Back.NOT_DELETED
        ends += 1
        return false
    }

    /** The words of [id], when the person has hidden the page of its message. A page that could not go from the disk has them itself. */
    fun hiddenWords(id: UUID): String? = if (message?.ones?.any { it.id == id } == true) null else try { memory.hidden().firstOrNull { id in it.untilMs }?.text } catch (_: TalkMemory.Unreadable) { null }
    fun allHidden(): Map<UUID, String> = try { memory.hidden().filter { it.counts(nowMs()) }.flatMap { one -> one.untilMs.keys.map { it to one.text } }.toMap() } catch (_: TalkMemory.Unreadable) { emptyMap() }
    /** They stand elsewhere now, or nobody can give them back any more. */
    fun letsGoOfHidden(id: UUID) { memory.changesHidden(nowMs()) { all -> all.map { it.copy(untilMs = it.untilMs - id, wanted = it.wanted - id) }.filter { it.untilMs.isNotEmpty() } } }

    /** All agents were stopped. The wish stands on the disk before the computer is asked, for it may be silent, and the page of these is gone. */
    private fun wantsHiddenBack(those: Collection<UUID>) { mayWantHidden = true; memory.changesHidden(nowMs(), holds = true) { all -> all.map { it.copy(wanted = it.wanted + it.untilMs.keys.filter(those::contains)) } } }

    /** False: the disk was read, and nobody is wanted back. A look comes every few seconds, for whoever has never hidden a page too, and reads nothing then. */
    private var mayWantHidden = true

    /** Any answer ends the wish. */
    private suspend fun letsGoOfTheHiddenOnes() {
        if (!mayWantHidden) return
        val all = try { memory.hidden() } catch (_: TalkMemory.Unreadable) { return }
        mayWantHidden = all.any { it.wanted.isNotEmpty() && it.counts(nowMs()) }
        for (id in all.filter { it.counts(nowMs()) }.flatMap { it.wanted }) {
            if (way.dropSaid(id) == DropResult.NO_ANSWER) return
            memory.wantsNoMore(id, nowMs())
        }
    }

    /** The computer has not answered for one that was taken back, and each look asks again. */
    val asksOn: Boolean get() = wantedThere().any { it.isOpen }
    /** Behind that time the computer has forgotten them too. */
    private fun wantedThere() = message?.takeIf { nowMs() - it.calledMs < NAMED_MS }?.ones.orEmpty().filter { it.isWanted }
    private fun doubtsThere(): List<UUID> = message?.takeIf { nowMs() - it.calledMs < NAMED_MS }?.run { owed + ones.filter { it.isInDoubt }.map { it.id } }.orEmpty()

    /** False: no answer for one of them. What is said of one of this message counts: with that it can be certain that she has not got the words. */
    private suspend fun letsGoOfDoubts(): Boolean = doubtsThere().all { id -> (if (message?.ones?.any { it.id == id } == true) letsGoOf(id) else way.dropSaid(id)) != DropResult.NO_ANSWER }

    /** Behind the list. Whoever stands in doubt of the message before gets nothing of this phone until then. A computer that does not answer is asked with the next look. */
    private suspend fun paysWhatIsOwed() {
        for (id in message?.owed.orEmpty()) {
            if (way.dropSaid(id) == DropResult.NO_ANSWER) return
            owes { it != id }
        }
    }
    private fun owes(still: (UUID) -> Boolean) {
        val all = message ?: return
        val owed = all.owed.filter(still)
        if (owed != all.owed) keeps(all.copy(owed = owed))
    }

    private fun forget(): Boolean {
        if (!becomes(null)) return false
        back = null
        stopped = null
        return true
    }

    /** After a day, when all have it. Else the person would believe that they all have it: it stands there until they put it away. */
    private fun goAway(): Boolean = message?.let { it.allHaveIt && nowMs() - it.calledMs > DAY_MS } == true && forget()

    /**
     * The words go from here into the field: they are never in two places, and never in none. So [writes] puts them on the disk there
     * before they go from here, and with null takes them away again. False: they stay, for somebody can still get them, or nobody was
     * left without them for certain.
     */
    fun handsOver(writes: (String?) -> Boolean): Boolean {
        val all = message ?: return false
        val words = all.text ?: return false
        if (!isSettled || all.ones.none { it.isFree } || !writes(words)) return false
        if (!becomes(all.copy(text = null, isInTheField = true))) { writes(null); return false }
        return true
    }

    /** What is written there from now on are other words. */
    fun fieldIsEmpty() { message?.takeIf { it.isInTheField }?.copy(isInTheField = false)?.let(::keeps) }

    /** Nobody needs them any more. As long as one has not got them for certain they are in no other place. */
    private fun letGoOfTheWords() {
        val all = message ?: return
        if (all.text != null && all.allHaveIt) keeps(all.copy(text = null))
    }

    /** False: the disk does not have it. */
    private fun put(id: UUID, change: (One) -> One): Boolean {
        return keeps(message?.with(id, change) ?: return false)
    }

    /** It is so, whatever the disk says. False: the disk does not have it, and each look tries once more. */
    private fun keeps(now: ToSeveral): Boolean {
        message = now
        return memory.keeps(now).also { isNotWritten = !it }
    }
    /** It becomes so only with the disk. */
    private fun becomes(new: ToSeveral?): Boolean = memory.save(new).also { if (it) { message = new; isNotWritten = false } }

    companion object {
        private const val LOST_AT_MOST = 3
        /** So long after its first call an id whose answer was lost is said once more. */
        const val AGAIN_MS = 10 * 60_000L
        private const val DAY_MS = 24 * 3_600_000L
        const val NAMED_MS = DAY_MS + 2 * 3_600_000L
    }
}
