package io.github.umitkacar.kovanz.brake

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.brake.Braked.Back
import io.github.umitkacar.kovanz.brake.Braked.End
import io.github.umitkacar.kovanz.brake.Braked.Held
import io.github.umitkacar.kovanz.brake.Braked.Miss
import io.github.umitkacar.kovanz.brake.Braked.One
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.isAgent
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.GoesOnWith
import io.github.umitkacar.kovanz.talk.KeptRead
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.StopWay
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.talk.untilAWordComes
import io.github.umitkacar.kovanz.tasks.RemoveResult
import io.github.umitkacar.kovanz.tasks.TaskOnItsWay
import io.github.umitkacar.kovanz.tasks.TaskWay
import io.github.umitkacar.kovanz.tasks.TasksRead
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val Pane.works get() = state == Pane.State.WORKING || reach?.turn != null
/** The brake is for her. Whoever has a question stands still already. */
internal val Pane.isAtWork: Boolean get() = isAgent && works && state != Pane.State.BLOCKED && state != Pane.State.DOWN && reach?.asks != true

/**
 * Stops all agents of a computer that work now. What waits there is taken back first, or whoever rests would get it a moment later and
 * work on. Then all are stopped at once, and some seconds later it looks once more. Nobody counts as stopped without a word of the
 * computer. It draws nothing and knows no words of a language. For the main thread only.
 */
internal class BrakeRoom(
    private val talk: TalkWay, private val tasks: TaskWay, private val stops: StopWay,
    /** How all stand now. Null: no answer. */ private val look: suspend () -> List<Session>?,
    private val memory: BrakeMemory,
    /** What would still go out from this phone by itself. Its answer: the task that is out right now. */ private val holdsBack: () -> TaskOnItsWay? = { null },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val pauseMs: Long = 1_000, private val headStartMs: Long = HEAD_START_MS, private val afterMs: Long = AFTER_MS, private val lateMs: Long = LATE_MS,
    /** The message to several hears which of its own came back. False: it was none of them. */ private val tellsSeveral: (UUID) -> Boolean = { false },
    /** The words of a message to several whose page is hidden. */ private val hiddenWords: (UUID) -> String? = { null }, /** The report has them on the disk now. */ private val hasHidden: (UUID) -> Unit = {},
    /** All of these with their words, for a computer that does not say what waits there. */ private val allHidden: () -> Map<UUID, String> = { emptyMap() },
    /** The messages whose words stand in a talk of this phone. Null: nobody can say it. */ private val inTalks: suspend () -> Set<UUID>? = { null },
    /** Those of them whose words this phone has on its disk, as far as it can be read. */ private val onTheDisk: suspend () -> Set<UUID> = { emptySet() },
    /** As [wantsBack], for the message to several. */ private val wantsSeveral: (List<UUID>) -> Unit = {},
    /** The computer may be silent when it is asked to let go of my messages. These are asked for until it answers. */ private val wantsBack: suspend (List<UUID>) -> Unit = {},
) {
    /** The last hold, until the person closes its page. */
    var braked by mutableStateOf<Braked?>(null)
        private set
    var isHolding by mutableStateOf(false)
        private set
    /** Their answer is still to come. */
    var asked by mutableStateOf<Set<AgentId>>(emptySet())
        private set
    /** How many holds there were. */
    private var holds = 0
    /** It ends when each stop has its word, and each wish to have something back. What comes behind that only looks. */
    private var asks = Job().apply { complete() }
    /** The stops are not all out yet, or a word about one is still to come. */
    val isAsking: Boolean get() = asks.isActive
    suspend fun hasAsked() = asks.join()
    /** My own task whose call is still out. What the list says of it now is not the last word. */
    private var out: String? = null
    /** These stood in the list of the hold that runs, or were on their way there. If they are not in it any more a moment later, nobody has them. */
    private var waited: Set<String> = emptySet()
    /** There is a file and it cannot be read now. Words may stand in it, so nothing takes its place. */
    private var isUnreadable = false

    init {
        // The app ended in the middle of it: of whoever has no word nobody knows anything.
        try {
            val was = memory.load()
            braked = was?.ended()?.forgets()
            // What nobody reads again goes from the disk, too.
            if (braked != was) memory.save(braked)
        } catch (_: TalkMemory.Unreadable) { isUnreadable = true }
    }

    /** [before]: the last reading. It counts for whoever is not in the next one, and for all of them when no other comes. False: another hold runs. */
    suspend fun hold(before: List<Session>): Boolean {
        if (isHolding) return false
        isHolding = true
        asks = Job()
        holds += 1
        try {
            val mine = holdsBack()
            out = mine?.id
            waited = setOfNotNull(mine?.id)
            // The words of an earlier hold stay until the person has them back, and those of which nobody knows whether they are free.
            val old = braked?.tasks.orEmpty().filter { (it.end == Back.TAKEN || it.end == null) && it.id != mine?.id }
            // All are in it from the first writing on: whoever ends the app now finds them again, and none of them stopped. Nor does anybody know yet what waits there.
            val isWritten = put(Braked(nowMs(), met(before, before), old + listOfNotNull(mine?.let { Held(it.id, it.text, it.project, null, it.files, nowMs(), isInField = true) }), misses = setOf(Miss.TASKS, Miss.MESSAGES), words = braked?.words.orEmpty()))
            // Then hardly anything is asked for, and that is said instead.
            if (!isWritten) put(braked?.copy(misses = setOf(Miss.NOT_WRITTEN)))
            coroutineScope {
                val first = async { look() }
                val back = launch { takesBack(isWritten) }
                // A computer that is slow with this does not hold up the stop.
                val now = withTimeoutOrNull(headStartMs) {
                    back.join()
                    // Somebody has begun one of them in this moment, and is not in the first look.
                    (if (braked?.tasks?.any { it.end == Back.BEGUN } == true) look() else null) ?: first.await()
                } ?: if (first.isCompleted) first.await() else null
                if (now == null) misses(Miss.HIVE)
                put(braked?.let { it.copy(ones = met(before, now ?: before), misses = it.misses + unread(now.orEmpty())) })
                val all = launch { stops(before + now.orEmpty()) }
                val last = launch { mine?.let { takesBack(it, isWritten) } }
                launch { joinAll(all, back, last); asks.complete() }
                withTimeoutOrNull(headStartMs) { all.join() }
                again()
                if (!all.isCompleted || !back.isCompleted || !last.isCompleted) { all.join(); back.join(); last.join(); again() }
            }
        } finally {
            asks.complete()
            asked = emptySet()
            out = null
            waited = emptySet()
            put(braked?.ended())
            isHolding = false
        }
        return true
    }

    /** Everybody whom the computer shows, and whoever worked before and is not shown any more. */
    private fun met(before: List<Session>, now: List<Session>): List<One> {
        fun One.isAt(other: One) = session == other.session && pane == other.pane
        val here = now.agents().map { (session, pane) -> one(session, pane, standing(pane)) }
        // A program that is held still at the computer can lose its name in the list, and works on as soon as it is let go.
        val lost = before.agents().filter { (_, pane) -> pane.works }.map { (session, pane) -> one(session, pane, null) }.filter { one -> here.none { if (one.agent == null) it.isAt(one) else it.agent == one.agent } }
        return here.map { one -> if (one.agent == null) lost.firstOrNull { it.isAt(one) } ?: one else one } +
            lost.filter { one -> here.none { it.isAt(one) } }.map { it.copy(end = after(it, now)) }
    }
    private fun unread(now: List<Session>) = if (now.any { it.isUnavailable }) setOf(Miss.SESSION) else emptySet()
    private fun List<Session>.agents() = flatMap { session -> session.panes.filter { it.isAgent && it.state != Pane.State.DOWN }.map { session to it } }
    private fun one(session: Session, pane: Pane, end: End?) = One(pane.reach?.agent, session.id, pane.id, session.labels.getValue(pane.id), end)

    /** Before anybody is stopped. Null: she is stopped now, or nobody knows how she stands. */
    private fun standing(pane: Pane): End? = when {
        pane.reach?.asks == true || pane.state == Pane.State.BLOCKED -> End.ASKS
        pane.reach?.agent != null && pane.reach.turn != null -> null
        // It cannot be done from here: not Claude Code, or the computer is not certain who runs there.
        pane.works -> End.NOT_STOPPED
        pane.rests -> End.RESTS
        else -> null
    }
    private val Pane.rests get() = state == Pane.State.IDLE || state == Pane.State.DONE || hasFailed || holdsDraft

    /** All at once: whoever does not answer holds up nobody. Each is shown as it comes. [seen]: the readings, the last one behind. */
    private suspend fun stops(seen: List<Session>) = coroutineScope {
        val turns = seen.agents().mapNotNull { (_, pane) -> pane.reach?.let { reach -> reach.agent?.let { her -> reach.turn?.let { her to it } } } }.toMap()
        val those = braked?.ones.orEmpty().filter { it.end == null }.mapNotNull { one -> one.agent?.let { her -> turns[her]?.let { her to it } } }
        asked = those.map { it.first }.toSet()
        for ((her, turn) in those) launch {
            val answer = stops.untilAWordComes(turn, her, pauseMs)
            val end = when (answer) {
                StopResult.STOPPED -> End.STOPPED
                // She has messages in the queue of her own terminal, and goes on with them at once.
                is GoesOnWith -> End.WORKS
                // That turn is over. Whether she is in the next one says the look behind it.
                StopResult.OVER -> End.RESTS
                StopResult.QUESTION -> End.ASKS
                // Perhaps the key went out. Nobody has seen the end.
                StopResult.NO_ANSWER, StopResult.UNCERTAIN -> null
                StopResult.CLOCK, StopResult.LATE, StopResult.NOT_POSSIBLE, StopResult.NOT_SENT -> End.NOT_STOPPED
            }
            asked = asked - her
            put(braked?.let { all -> all.copy(ones = all.ones.map { if (it.agent == her) it.copy(end = end, queued = (answer as? GoesOnWith)?.count) else it }) })
        }
    }

    /** One more look, some seconds later. Whoever is still being asked is left alone. */
    private suspend fun again() {
        delay(afterMs)
        val now = look()
        if (now == null) put(braked?.unseen()?.let { it.copy(misses = it.misses + Miss.HIVE) }) else stand(now)
        settles()
    }
    /**
     * Whoever has messages in the queue of her own terminal goes on with them by herself. Mostly that is there at once, and on a computer
     * under load it can come behind the look of the hold. A silent computer says nothing new.
     */
    suspend fun looksLater() {
        val mine = holds
        delay(lateMs)
        val now = if (mine == holds) look() else null
        // The person may have closed the report meanwhile, or held once more.
        if (now != null && mine == holds) stand(now, isLater = true)
    }
    private fun stand(now: List<Session>, isLater: Boolean = false) {
        val all = braked ?: return
        val ones = all.ones.map { if (it.agent in asked) it else after(it, now, isLater).let { end -> it.copy(end = end, queued = it.queued.takeIf { end == End.WORKS }) } }
        // She began meanwhile: with a task that came through, or by somebody else.
        val new = now.agents().filter { (session, pane) -> pane.works && standing(pane) != End.ASKS && all.ones.none { it.session == session.id && it.pane == pane.id && (it.agent == null || pane.reach?.agent == null || it.agent == pane.reach.agent) } }
        val replaced = ones.filterNot { one -> one.end == End.ENDED && new.any { (session, pane) -> session.id == one.session && pane.id == one.pane } }
        put(all.copy(ones = replaced + new.map { (session, pane) -> one(session, pane, End.WORKS) }, misses = all.misses - Miss.HIVE - Miss.SESSION + unread(now), isSeen = true))
    }

    /** What a later look says of her. [isLater]: whoever goes on with what waited has begun by then. */
    private fun after(one: One, now: List<Session>, isLater: Boolean = false): End? {
        val session = now.firstOrNull { it.id == one.session } ?: return End.ENDED
        // Of a session that cannot be read nobody says anything new.
        if (session.isUnavailable) return one.end.takeIf { it != End.RESTS }
        val pane = session.panes.firstOrNull { it.id == one.pane } ?: return End.ENDED
        val agent = pane.reach?.agent
        return when {
            pane.state == Pane.State.DOWN || !pane.isAgent || agent != null && one.agent != null && agent != one.agent -> End.ENDED
            standing(pane) == End.ASKS -> End.ASKS
            // Between her two turns she looks like one who rests.
            one.queued != null && !isLater -> End.WORKS
            pane.works -> if (one.end == End.STOPPED || one.end == End.RESTS || one.end == End.WORKS) End.WORKS else End.NOT_STOPPED
            agent == null && one.agent != null -> if (one.end == End.STOPPED || one.end == End.RESTS) one.end else End.NOT_STOPPED
            pane.rests -> if (one.end == End.STOPPED) End.STOPPED else End.RESTS
            else -> one.end
        }
    }

    // What waits at the computer

    /** [isWritten]: the report is on the disk. Else what waits there stays, but for my messages whose words are safe on this phone without it. */
    private suspend fun takesBack(isWritten: Boolean) = coroutineScope {
        val messages = async { talk.kept() }
        val waiting = if (!isWritten) emptyList() else when (val read = tasks.read()) {
            is TasksRead.Page -> read.tasks.filter { it.canBeDropped }.map { task -> Held(task.id, task.text, task.project, read.projects.firstOrNull { it.id == task.project }?.name, task.files.size, task.madeMs, isInField = braked?.tasks?.any { it.id == task.id && it.isInField } == true) }
            TasksRead.OldHost -> emptyList()
            is TasksRead.Lost, TasksRead.Unasked -> null
        }?.also { hasSaid(Miss.TASKS) }.orEmpty()
        val named = when (val read = messages.await()) {
            is KeptRead.Rows -> read.rows.filter { it.kept is Kept.Waits }.map { it.id }
            KeptRead.NotThere -> emptyList()
            KeptRead.Lost -> null
        }.also { if (it != null) hasSaid(Miss.MESSAGES) }
        val mine = named.orEmpty()
        // The computer forgets the words of a task with it. So they are on this disk before the first call, or nothing is taken back.
        val old = braked ?: return@coroutineScope
        if (!isWritten || waiting.isNotEmpty() && !put(old.copy(tasks = old.tasks.filter { held -> waiting.none { it.id == held.id } } + waiting))) {
            braked = old.copy(misses = old.misses + Miss.NOT_WRITTEN)
            val safe = if (mine.isEmpty()) emptySet() else onTheDisk()
            val those = mine.filter { it in safe }
            // Not even a wish without one of them: the page says that all else stays there.
            if (those.isNotEmpty()) { put(braked?.asksAbout(those.size)); wantsBack(those); letsGoOf(those, safe) }
            return@coroutineScope
        }
        waited = waited + waiting.map { it.id }
        // As with the tasks: whoever ends the app between an answer and the report finds the words in it.
        val hidden = mine.mapNotNull { id -> hiddenWords(id)?.let { id to it } }.toMap()
        // Each counts as not known until its word comes. When the disk refuses here the computer is asked all the same, or a message would reach somebody who was stopped.
        if (mine.isNotEmpty()) put(braked?.asksFor(hidden)?.asksAbout(mine.size))
        // It has named none, and may be asked for them later. The words stand here by then, or they are not wanted back.
        val unnamed = if (named == null) allHidden() else emptyMap()
        val areWritten = unnamed.isNotEmpty() && put(braked?.asksFor(unnamed))
        val here = if (mine.isEmpty()) null else inTalks()
        // Their words are in the notes of the talks already. The wish stands there before the first call, and only when the report says what goes on.
        wantsSeveral(if (areWritten) unnamed.keys.toList() else mine)
        wantsBack(mine)
        // One without a named agent would begin a new one, so these go first.
        for (task in waiting) launch { ends(task.id, whatOf(tasks.drop(task.id))) }
        letsGoOf(mine, here)
    }

    /** [here]: as [inTalks]. Each of [those] counts as not known already. */
    private suspend fun letsGoOf(those: List<UUID>, here: Set<UUID>?) = coroutineScope {
        for (id in those) launch {
            val result = talk.dropSaid(id)
            // Its page may have gone since the list was read.
            val all = braked?.let { now -> if (now.words.any { id in it.open }) now else hiddenWords(id)?.let { now.asksFor(mapOf(id to it)) } ?: now } ?: return@launch
            val isBack = result == DropResult.DROPPED
            val isHidden = all.words.any { id in it.open }
            // Whoever may have read it may need the words, too.
            val known = if (isBack || result == DropResult.BEGUN || result == DropResult.NOT_THERE) all.knows(id, isBack) else all
            val isWritten = put(known.copy(messages = all.messages.run { if (result == DropResult.NO_ANSWER) this else copy(unknown = unknown - 1) }.run { when (result) {
                DropResult.DROPPED -> if (isHidden) this else if (tellsSeveral(id)) copy(several = several + 1) else if (here?.contains(id) == false) copy(wordless = wordless + 1) else copy(taken = taken + 1)
                DropResult.UNKNOWN, DropResult.BEGUN, DropResult.NOT_THERE -> copy(gone = gone + 1)
                DropResult.NO_ANSWER -> this
            } }))
            if (isBack && isWritten) hasHidden(id)
        }
    }

    /**
     * [mine] was on its way when all were held. Its call can arrive behind the list that was read, and one without a named agent begins a new
     * one. So when no call of it is out any more the list is read again. Nothing is claimed before that.
     */
    private suspend fun takesBack(mine: TaskOnItsWay, isWritten: Boolean) {
        val has = mine.ends()
        out = null
        fun its() = braked?.tasks?.firstOrNull { it.id == mine.id }
        // The computer has said that it has it, so the field is empty, and the words stand here alone.
        if (has) isInField(mine.id, false)
        if (!isWritten) return
        val page = tasks.read() as? TasksRead.Page ?: return
        val there = page.tasks.firstOrNull { it.id == mine.id }
        if (there?.canBeDropped == true) ends(mine.id, whatOf(tasks.drop(mine.id)))
        else if (there != null) ends(mine.id, Back.BEGUN)
        else if (its()?.end == null) isNotThere(mine.id)
        // One copy of its words is enough, and that is the one with the others. The field lets go of them when that one is on the disk.
        if (its()?.let { it.isInField && it.end == Back.TAKEN } != true) return
        if (isInField(mine.id, false)) mine.isTaken() else isInField(mine.id, true)
    }
    private fun isInField(task: String, isThere: Boolean) = put(braked?.let { all -> all.copy(tasks = all.tasks.map { if (it.id == task) it.copy(isInField = isThere) else it }) })
    /** The list does not name it. What still stands in the field of a new task is no news here. */
    private fun isNotThere(task: String) { put(braked?.let { all -> all.copy(tasks = all.tasks.mapNotNull { if (it.id != task) it else if (it.isInField) null else it.copy(end = Back.TAKEN) }) }) }
    private fun whatOf(result: RemoveResult): Back? = when (result) {
        RemoveResult.REMOVED -> Back.TAKEN
        RemoveResult.UNDERWAY -> Back.BEGUN
        RemoveResult.NOT_ALLOWED, RemoveResult.UNSIGNED -> Back.WAITS
        RemoveResult.NO_ANSWER -> null
    }

    private fun ends(task: String, end: Back?) { put(braked?.let { all -> all.copy(tasks = all.tasks.map { if (it.id == task) it.copy(end = end) else it }) }) }

    /**
     * Of whichever task no word came, the list of the computer says it. One that it does not name can have begun, ended and been deleted
     * since an earlier hold, or lie behind the last ones: of that one nobody knows anything. False: no list came.
     */
    private suspend fun settles(): Boolean {
        if (braked?.tasks?.any { it.end == null && it.id != out } != true) return true
        // A list from before a hold says nothing about that hold.
        val those = waited
        val there = (tasks.read() as? TasksRead.Page)?.tasks?.associateBy { it.id } ?: return false
        for (task in braked?.tasks.orEmpty().filter { it.end == null && it.id != out }) when (there[task.id]?.canBeDropped) { null -> if (task.id in those) isNotThere(task.id); true -> ends(task.id, Back.WAITS); false -> ends(task.id, Back.BEGUN) }
        return true
    }

    // The page

    /** For as long as the person looks at it, until the computer has given its list once. */
    suspend fun looks() { while (!isHolding && !settles()) delay(LOOK_MS) }

    /** Its words go from here into the field of a new task. [writes]: false when the disk does not have them there, and they stay. */
    fun gives(task: String, writes: (Held) -> Boolean): Boolean {
        val all = braked ?: return false
        val one = all.free.firstOrNull { it.id == task } ?: return false
        if (isHolding || !writes(one)) return false
        return put(all.copy(tasks = all.tasks - one))
    }

    /** The person has read it. The words that are still here go with it. False: it stays. */
    fun close(): Boolean {
        if (isHolding || !isUnreadable && !memory.save(null)) return false
        braked = null
        return true
    }

    private fun misses(miss: Miss) { put(braked?.let { it.copy(misses = it.misses + miss) }) }
    private fun hasSaid(miss: Miss) { put(braked?.let { it.copy(misses = it.misses - miss) }) }

    /** It stands on the page in any case. False: the disk does not have it. */
    private fun put(next: Braked?): Boolean {
        if (next == null) return false
        // While it runs, one that waited can still come back at the second try, and then its words are needed.
        val kept = if (next.isOver) next.forgets() else next
        braked = kept
        return !isUnreadable && memory.save(kept)
    }

    companion object {
        /** So long the stop waits for what is taken back, and the next look for the answers. */
        const val HEAD_START_MS = 2_000L
        const val AFTER_MS = 2_000L
        /** Behind the hold. The longest that was measured until she went on was 5.2 seconds behind the stop. */
        const val LATE_MS = 6_000L
        private const val LOOK_MS = 5_000L
    }
}
