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
    enum class Back { /** The computer has not answered for each. */ NOT_ALL, /** They have it, or may have it. */ NOTHING, /** It still stands here: the computer has not answered. */ NOT_AWAY }
    var back by mutableStateOf<Back?>(null)
        private set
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
        if (now == null || goAway()) return
        if (now != read) memory.save(now)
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
        if (!memory.save(new)) return false
        fresh.clear()
        message = new
        stopped = null
        back = null
        return true
    }

    /** The calls to all who have not got it. The app has to be in front meanwhile, for the key that signs them. */
    suspend fun go() {
        if (isSending || isTakingBack || left == 0) return
        isSending = true
        stopped = null
        back = null
        hasLeft = false
        var lost = 0
        try { turn.withLock {
            // On the disk with the mark of the first call.
            message = message?.copy(calledMs = nowMs())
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
        all.copy(ones = all.ones.map { if (isLate(it)) it.copy(end = End.Not(Why.LATE)) else it }).let { message = it; memory.save(it) }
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
    private fun inDoubt() = message?.ones.orEmpty().filter { it.tried && it.end == null && it.id in fresh }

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
        val result = way.sayKept(text, one.agent, id, emptyList(), Keep(all.line, seenMs = 0, always = true, talk = one.talk), now = null)
        fun ends(end: End) { fresh -= id; put(id) { it.copy(end = end) } }
        /** A no speaks of this call alone. Was an answer lost before, that try can still be under way, and the doubt stays. */
        fun not(why: Why) { if (!one.tried) { fresh -= id; put(id) { it.copy(tried = false, end = End.Not(why)) } } }
        /** This speaks of one call alone, and of all that would follow it. One before it may have arrived. */
        fun stops(why: Stop) { put(id) { it.copy(tried = one.tried) }; stopped = why }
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
        if (!isSending && !isTakingBack && endsTheLate()) ends += 1
        if (goAway() || !isWorthAsking() || !turn.tryLock()) return
        try { if (askTheList()) paysWhatIsOwed(); letGoOfTheWords() } finally { turn.unlock() }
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
                row != null -> { fresh -= one.id; put(one.id) { it.copy(end = endOf(row)) } }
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
        fun those() = message?.ones.orEmpty().filter { if (all) it.canBeTakenBack else it.end is End.Waits }
        if (isSending || isTakingBack) return false
        back = null
        // Nobody is asked, so there is nothing to say of it either.
        if (those().isEmpty()) return true
        isTakingBack = true
        try { turn.withLock {
            var isAnswered = true
            var isOneBack = false
            for (one in those()) when (way.dropSaid(one.id)) {
                DropResult.DROPPED -> { isOneBack = true; fresh -= one.id; put(one.id) { it.copy(end = End.TakenBack) } }
                DropResult.BEGUN, DropResult.NOT_THERE -> Unit
                // It is out of the computer's list now, and she may have it all the same.
                DropResult.UNKNOWN -> { fresh -= one.id; put(one.id) { it.copy(end = End.Back(Kept.Why.UNCERTAIN)) } }
                DropResult.NO_ANSWER -> isAnswered = false
            }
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

    /**
     * The person has read it. What waits at the computer goes to her all the same. A doubt holds back there all else that this phone
     * writes to her, and only its id can end that. So the computer lets go of each before the ids go from here. False: it stays.
     */
    suspend fun putAway(): Boolean {
        if (isSending || isTakingBack) return false
        back = null
        if (doubtsThere().isNotEmpty()) {
            isTakingBack = true
            try {
                if (!turn.withLock { askTheList() && letsGoOfDoubts() }) { back = Back.NOT_AWAY; return false }
            } finally {
                isTakingBack = false
                ends += 1
            }
        }
        return forget()
    }

    /** Behind that time the computer has forgotten them too. */
    private fun doubtsThere(): List<UUID> = message?.takeIf { nowMs() - it.calledMs < NAMED_MS }?.run { owed + ones.filter { it.isInDoubt }.map { it.id } }.orEmpty()

    /** False: no answer for one of them. */
    private suspend fun letsGoOfDoubts(): Boolean = doubtsThere().all { way.dropSaid(it) != DropResult.NO_ANSWER }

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
        if (owed != all.owed) all.copy(owed = owed).let { message = it; memory.save(it) }
    }

    private fun forget(): Boolean {
        if (!memory.save(null)) return false
        message = null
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
        val rest = all.copy(text = null)
        if (!memory.save(rest)) { writes(null); return false }
        message = rest
        return true
    }

    /** Nobody needs them any more. As long as one has not got them for certain they are in no other place. */
    private fun letGoOfTheWords() {
        val all = message ?: return
        if (all.text != null && all.allHaveIt) all.copy(text = null).let { message = it; memory.save(it) }
    }

    /** False: the disk does not have it. */
    private fun put(id: UUID, change: (One) -> One): Boolean {
        val now = message?.with(id, change) ?: return false
        message = now
        return memory.save(now)
    }

    companion object {
        private const val LOST_AT_MOST = 3
        /** So long after its first call an id whose answer was lost is said once more. */
        const val AGAIN_MS = 10 * 60_000L
        private const val DAY_MS = 24 * 3_600_000L
        private const val NAMED_MS = DAY_MS + 2 * 3_600_000L
    }
}
