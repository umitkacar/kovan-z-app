package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.isAgent
import io.github.umitkacar.kovanz.talk.TalkMemory.Removal
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * My messages to the agents of one computer that nobody else tells me of: those that came back or are in doubt, and those that only this
 * phone has while nobody looks into the talk. Whoever has ended has no talk any more in which it could be said. The words are those of the
 * phone. For whom they were the computer says for a day, and from then on the name stands beside them until they go. Which run of an agent
 * it was is never written down here. For the main thread only.
 */
class CameBack(
    private val way: TalkWay, private val memory: TalkMemory, /** Those that live now. They know better than their notes. */ private val rooms: () -> Collection<TalkRoom> = { emptyList() },
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** What the hive calls her now. Null: she is not in it. */ private val calls: (AgentId) -> String? = { null },
    /** All that run there, by the last reading. Null: nobody can say it now. */ private val agents: () -> Set<AgentId>? = { null },
) {
    /** [agent], [name]: null while nobody has said it. The computer has no name for one that still goes, so there it is that of the hive. */
    data class One(
        val message: TalkMemory.Outgoing, /** Null: it has not left this phone. */ val why: Kept.Why?, val agent: AgentId? = null, val name: String? = null,
        /** She does not run any more. False: she does, or nobody knows it. */ val hasEnded: Boolean = false,
        /** What stands in her talk about it, while it is in the hand of that talk. Null: a note tells of it, or the computer. */ val going: TalkRoom.Fate? = null,
        /** The computer has answered, and [going] waits for something else than the line. */ val isReached: Boolean = false,
        /** Nothing brings it there while her talk is closed. */ val isHeld: Boolean = false,
        /** With her talk open it goes as soon as she is ready, if she has not got it already. */ val goesWhenOpened: Boolean = false,
        /** The computer can be asked to let go of it. */ val canBeAsked: Boolean = false,
        /** The person has removed it, and this came of that. Null: they have not. */ val removal: Removal? = null,
    )

    private var found by mutableStateOf<List<One>>(emptyList())
    /** As the last look found them. One that was taken back in her talk since then is gone at once, and one that was left there stands here at once. */
    val all: List<One> get() {
        val mine = live().mapNotNull(::inHand) + live().mapNotNull(::neverLeft)
        return (found.filter { one -> mine.none { it.message.id == one.message.id } && live().none { room -> room.agent == one.agent && room.kept.none { it.message.id == one.message.id } } } + mine).sortedBy { it.message.sentMs }
    }

    /** The app ended before it left, and her talk lives without her page: it says the same as the note of somebody whose talk does not live. */
    private fun neverLeft(room: TalkRoom): One? = room.neverLeft?.takeIf { !room.isWatched && it.id !in gone }?.let { one(it, null, room.agent, agents()) }

    /** Of a talk that lives and is not on the glass: there the person sees what becomes of it. */
    private fun inHand(room: TalkRoom): One? {
        val message = room.outgoing?.takeIf { !room.isWatched && it.id !in gone } ?: return null
        val fate = when (val now = room.fate) {
            TalkRoom.Fate.Sent, is TalkRoom.Fate.AtTheComputer, null -> return null
            // Whoever had not heard of it need not hear of the moment in which it goes.
            TalkRoom.Fate.Sending -> if (room.going == null) return null else now
            is TalkRoom.Fate.Waiting -> if (room.isLate) TalkRoom.Fate.Failed(TalkRoom.Failure.LATE) else now
            TalkRoom.Fate.Unsure, TalkRoom.Fate.Uncertain, is TalkRoom.Fate.Failed -> now
        }
        val isHeld = !room.goesAlone
        val isDoubt = message.isThere || fate == TalkRoom.Fate.Unsure || fate == TalkRoom.Fate.Uncertain
        // It may be about to go.
        if (isHeld && !isDoubt && fate is TalkRoom.Fate.Waiting && message.id !in settled) return null
        val isReached = fate is TalkRoom.Fate.Waiting && !room.hasNoLine && !isSilent
        val running = agents()
        // Nobody promises it while the line is down, of a command, or when she asked something or the message is of an earlier pairing.
        val goes = isHeld && !isDoubt && isReached && running != null && room.agent in running && room.gate == TalkRoom.Gate.Open && !message.text.startsWith("/") && !memory.isOfAnother(message)
        return one(message, if (isDoubt) Kept.Why.UNCERTAIN else null, room.agent, running).copy(going = fate, isReached = isReached, isHeld = isHeld, goesWhenOpened = goes)
    }

    // Whoever runs has a note that names it. So one that stands in none of theirs was for somebody who has ended.
    private fun one(message: TalkMemory.Outgoing, why: Kept.Why?, agent: AgentId?, running: Set<AgentId>?, noted: String? = null) =
        One(message, why, agent, rows[message.id]?.name ?: noted ?: agent?.let(calls), hasEnded = running != null && agent !in running, canBeAsked = canBeAsked(message))

    /** The computer may have it. */
    private val TalkMemory.Outgoing.isThere: Boolean get() = tried && keep != null
    /** For the pairing of now it would call one of an earlier one dropped all the same, and one that keeps none knows no wish. Behind its last day she does not get it any more, whatever became of it. */
    private fun canBeAsked(message: TalkMemory.Outgoing, untilMs: Long = message.sentMs + TalkRoom.KEPT_MS) = message.isThere && !memory.isOfAnother(message) && nowMs() < untilMs + TalkMemory.TOLD_MS
    /** Whose words stand in a talk of this phone, whatever became of them. Not those that the person removed: they come into no field. Null: a note cannot be read now, so nobody can say what is not here. */
    suspend fun inTalks(): Set<UUID>? {
        val (noted, inHand) = withContext(Dispatchers.IO) { if (memory.lying().isWhole) memory.kept() to memory.inHand().map { it.id } else null } ?: return null
        val kept = noted + live().flatMap { it.kept }
        return (kept.map { it.message.id } + inHand + live().mapNotNull { it.outgoing?.id }).toSet() - kept.filter { it.isRemoved }.map { it.message.id }.toSet()
    }

    /** As far as the notes can be read. What a room has in its hands alone would be gone with the app. */
    suspend fun onTheDisk(): Set<UUID> = withContext(Dispatchers.IO) { (memory.kept().map { it.message.id } + memory.inHand().map { it.id }).toSet() }

    /** Why the words of the last one do not go to another agent. */
    enum class No {
        /** The computer did not answer, so nobody knows whether they are free. */ NOT_FREED,
        /** She has it, or may have it. */ BEGUN,
    }

    /** Of which one, until its page is opened anew. */
    var no by mutableStateOf<Pair<UUID, No>?>(null)
        private set
    /** The computer is asked whether this one may go. */
    var asks by mutableStateOf<UUID?>(null)
        private set
    /** The computer has let go of these for me: none of their tries is ever typed. */
    private var freed = emptySet<UUID>()
    /** The words of these stand in another field by now, so nobody has to read any more what became of them. */
    private var given = emptySet<UUID>()
    /** Removed here. A look that had already read the notes does not bring them back. */
    private var gone = emptySet<UUID>()
    /** One more with each word of the person about one of them: a look that has read the notes before that reads them again. */
    private var turns = 0
    /** Some of these stand on the disk still, for it could not be written. When the app ends now they are here again. */
    var isNotWritten by mutableStateOf(false)
        private set
    /** One was to be removed that she had by then, or that nobody can be asked for. Its row may be gone, so the list says it, until the person has read it. */
    var hadGone by mutableStateOf(false)
        private set
    fun hasReadThatItHadGone() { hadGone = false }
    private var rows by mutableStateOf(emptyMap<UUID, Kept.Row>())
    /** For these it was asked whose they are. What it does not know then it never will. */
    private var asked = emptySet<UUID>()
    /** Its list does not name these. Her own talk can still ask for them, so their notes stay as they are. */
    private var unnamed = emptySet<UUID>()
    /** The list does not say it, but her note does. */
    private var hers = emptyMap<UUID, AgentId>()
    private var isBusy = false
    /** In the hand of a talk for a minute, as of the last look. */
    private var settled by mutableStateOf(emptySet<UUID>())
    /** No list came when the last look asked for it. */
    private var isSilent by mutableStateOf(false)

    private fun isOpen(one: TalkMemory.AtTheComputer) = !memory.isOfAnother(one.message) && one.isOpen(nowMs())

    /** Asks nobody while nothing is open. */
    suspend fun look() {
        if (isBusy) return
        isBusy = true
        try {
            writesDown()
            for (room in live()) room.endsTheOld()
            val known = notes() + live().flatMap { it.kept }
            if (live().any { it.goes || it.isLost && !it.isWatched } || known.any { isOpen(it) || it.back != null && !it.isSent && it.message.id !in asked && !memory.isOfAnother(it.message) }) {
                val said = when (val answer = way.kept()) {
                    is KeptRead.Rows -> answer.rows.associateBy { it.id }
                    KeptRead.NotThere -> emptyMap()
                    KeptRead.Lost -> null
                }
                isSilent = said == null
                if (said != null) {
                    rows = rows + said
                    asked = asked + known.map { it.message.id }
                    for (room in live()) if (room.kept.any(::isOpen) || room.goes || room.isLost) room.asksForKept()
                    // A room may have come meanwhile, and has read its note.
                    for (one in notes()) if (isOpen(one) && one.message.id != asks) {
                        val id = one.message.id
                        val row = said[id]
                        unnamed = if (row == null) unnamed + id else unnamed - id
                        // Behind its last day the computer never names it again, so nobody has to ask any more.
                        val isAskedFor = one.isAskedFor(row?.kept)
                        val back = if (isAskedFor) one.behind(way.dropSaid(id)) else one
                        val next = if (isAskedFor && one.isRemoved || back.back == Kept.Why.DROPPED) back else row?.let { back.after(it.kept).named(it.name) } ?: back.takeIf { it != one } ?: if (nowMs() > one.untilMs + TalkMemory.TOLD_MS) one.copy(back = Kept.Why.UNCERTAIN, isKnown = false) else continue
                        if (next == one) continue
                        withContext(Dispatchers.IO) { memory.change(id, one, next.takeIf { !it.isSent }) }
                    }
                }
            }
            for (room in live()) room.hearsNames { rows[it]?.name }
            do {
                val then = turns
                val notes = notes().map { one ->
                    val name = rows[one.message.id]?.name?.takeIf { one.message.id !in gone }
                    one.named(name).also { if (name != null && it != one) withContext(Dispatchers.IO) { memory.names(one.message.id, name) } }
                }
                val waiting = waiting()
                val running = agents()
                hers = if (running == null || waiting.isEmpty() && notes.all { rows[it.message.id] != null }) emptyMap() else withContext(Dispatchers.IO) { memory.whose(running) }
                settled = live().filterNot { it.isFresh }.mapNotNull { it.outgoing?.id }.toSet()
                if (then == turns) show(notes, waiting, running)
            } while (then != turns)
        } finally { isBusy = false }
    }

    /** What the person removed leaves the disk, or stands there as removed. It was full, perhaps, so each look tries it again, also while the computer is silent. */
    private suspend fun writesDown() {
        val (those, then) = gone to turns
        val isWritten = withContext(Dispatchers.IO) {
            // A talk that opened in that moment can have written the old note once more.
            for (id in memory.kept().map { it.message.id } + memory.inHand().map { it.id }) if (id in those) memory.change(id, null)
            memory.writesDown()
        }
        // One more was removed meanwhile, and that removal looks for itself.
        if (those == gone && then == turns) isNotWritten = !isWritten
    }

    /** The computer is silent. What was on its way there for too long is so no more, and what the notes know stands there all the same, also in an app that has just begun. */
    suspend fun endsTheOld() {
        if (isBusy) return
        isSilent = true
        writesDown()
        for (room in live()) room.endsTheOld()
        do {
            val then = turns
            val (notes, waiting) = notes() to waiting()
            if (then == turns) show(notes, waiting, agents())
        } while (then != turns)
    }

    /** Those that only the phone knows of, of agents whose room does not live. */
    private suspend fun waiting(): List<TalkMemory.Outgoing> = live().map { it.agent }.let { living -> withContext(Dispatchers.IO) { memory.inHand(living) } }

    /** As [TalkRoom.wantsBack], for whomever they are. It asks nobody: each look does, until the computer has answered. */
    suspend fun wantsBack(those: Collection<UUID>) {
        for (room in rooms()) room.wantsBack(those)
        // On the disk one that is in the hands of a room looks like one that the app left behind.
        val inHands = live().mapNotNull { it.outgoing?.id }
        withContext(Dispatchers.IO) { for (one in memory.kept()) if (isOpen(one) && (one.back == null || one.isGoing && one.message.id !in inHands || one.message.id in those)) memory.wants(one.message.id) }
    }

    /** A room that could not read its note yet knows nothing of them. */
    private fun live() = rooms().filter { it.isRemembered }

    /** Those of agents whose room does not live. */
    private suspend fun notes(): List<TalkMemory.AtTheComputer> {
        val all = withContext(Dispatchers.IO) { memory.kept() }
        val live = live().map { it.agent }.toSet()
        val here = live().flatMap { room -> room.kept.map { it.message.id } + listOfNotNull(room.outgoing?.id) }.toSet()
        return all.filter { it.message.id !in here && rows[it.message.id]?.agent !in live }
    }

    private fun show(notes: List<TalkMemory.AtTheComputer>, waiting: List<TalkMemory.Outgoing>, running: Set<AgentId>?) {
        fun one(it: TalkMemory.AtTheComputer, known: AgentId?): One? {
            // Behind its time nothing waits any more, also when the computer is silent.
            val isOver = memory.isOfAnother(it.message) || it.message.id in unnamed || nowMs() > it.untilMs + CLOCKS_MS
            val why = if (it.message.id in freed) Kept.Why.DROPPED else it.back ?: if (isOver || it.isRemoved) Kept.Why.UNCERTAIN else return null
            return one(it.message, why, known ?: rows[it.message.id]?.agent ?: hers[it.message.id], running, it.name)
                .copy(goesWhenOpened = it.isGoing && !memory.isOfAnother(it.message) && nowMs() - it.message.sentMs in 0 until TalkRoom.KEPT_MS, canBeAsked = canBeAsked(it.message, it.untilMs), removal = memory.removalOf(it, nowMs()))
        }
        // Without a word of the computer nobody knows more of one that was tried than the person.
        val mine = waiting.map { one(it, if (it.tried) Kept.Why.UNCERTAIN else null, hers[it.id], running) }
        // Her talk may have opened since the notes were read. It knows better.
        found = (live().flatMap { room -> room.kept.filter { (it.back != null || it.isRemoved) && !it.isSent }.mapNotNull { one(it, room.agent) } } + mine + notes.mapNotNull { one(it, null) })
            .distinctBy { it.message.id }.filter { it.message.id !in gone }.sortedBy { it.message.sentMs }
    }

    /**
     * The person needs it no longer. [isHeld]: they read that it had not left yet. It goes from here without a word when she does not get it.
     * When she has it or may have it, or the computer has not answered, its row stays and says so: until an answer comes, or until they put it away.
     */
    suspend fun remove(id: UUID, isHeld: Boolean = false) {
        hadGone = false
        if (id in gone) return
        no = null
        removes(id, isHeld)
    }

    /** Behind another one it begins here once more, and takes no word away that the person has not read yet. */
    private suspend fun removes(id: UUID, isHeld: Boolean) {
        if (id in gone) return
        // The computer has taken it a moment ago, perhaps, and then no row says anything of it.
        val one = all.firstOrNull { it.message.id == id } ?: live().firstNotNullOfOrNull { room -> room.kept.firstOrNull { it.message.id == id }?.let { one(it.message, Kept.Why.UNCERTAIN, room.agent, agents(), it.name) } }
        // They have read that she may have it. That was the last word.
        if (one?.removal == Removal.TOO_LATE || id in given) return goes(id)
        val hasLeft = live().any { it.mayHaveLeft(id) }
        // Nobody knows it any more, so it has gone. Or it stands in a talk that is on the glass now, and there they see what becomes of it.
        if (one == null) { hadGone = hasLeft || live().none { it.outgoing?.id == id }; return }
        if (live().any { it.hasArrived(id) } || isHeld && hasLeft && !one.canBeAsked) { hadGone = true; return }
        // Nobody knows what became of it, or it left while the question stood there: she may still get it, and a doubt holds back others there.
        if (one.canBeAsked && (hasLeft || one.why == Kept.Why.UNCERTAIN)) {
            // The computer is asked already, and what comes of it is said behind that.
            if (asks == id && one.removal != null) return
            // One at a time, and by then more is known of this one.
            if (asks != null) { while (asks != null) delay(20); return removes(id, isHeld) }
            asks = id
            says(one, Removal.ASKED)
            // A look can have heard that she does not get it, and the row did not say so yet.
            val hasComeBack = try { stands(id)?.hasComeBack == true } finally { asks = null }
            if (hasComeBack) return goes(id)
            val answer = letsGo(one, isRemoved = true)
            val now = stands(id)
            // Its words were wanted all the same, in her talk. That was the last word.
            if (now != null && !now.isRemoved) return if (now.hasComeBack && now.back != Kept.Why.DROPPED) goes(id) else says(one, null)
            if (answer == DropResult.DROPPED) return goes(id)
            // They stand in her field by now. Or no note names it any more, for a look had just heard that she has it.
            if (now == null) { turns += 1; found = found.filterNot { it.message.id == id }; hadGone = !hasLeft || live().any { it.hasArrived(id) }; return }
            if (answer != DropResult.NO_ANSWER) hears(id, answer)
            says(one, stands(id)?.let { memory.removalOf(it, nowMs()) })
            return writesDown()
        }
        // Of the rest the phone alone decides, and nobody waits for a silent computer. Her talk may be in the middle of a look, and would hand it over behind that.
        if (one.why == null) for (room in live()) room.leaves(id)
        goes(id)
        if (one.message.isThere) way.dropSaid(id)
    }

    fun isGivenOn(id: UUID) { given = given + id }

    /** Its words leave this phone. */
    private suspend fun goes(id: UUID) {
        gone = gone + id
        found = found.filterNot { it.message.id == id }
        forgets(id)
        if (live().any { it.isTakenBack(id) }) { gone = gone - id; return writesDown() }
        withContext(Dispatchers.IO) { memory.change(id, null) }
        // A talk that opened meanwhile has read the old note.
        forgets(id)
        writesDown()
    }

    /** Its row stays, and says what came of the removal. */
    private fun says(one: One, removal: Removal?) {
        turns += 1
        found = found.filterNot { it.message.id == one.message.id } + one.copy(why = if (removal == null) one.why else Kept.Why.UNCERTAIN, going = null, isReached = false, isHeld = false, goesWhenOpened = false, removal = removal)
    }

    /** The computer has answered to the wish: she has it, or may have it. */
    private suspend fun hears(id: UUID, answer: DropResult) {
        for (room in live()) room.hears(id, answer)
        withContext(Dispatchers.IO) { memory.hears(id, answer) }
    }

    /** What is known of it now. */
    private suspend fun stands(id: UUID): TalkMemory.AtTheComputer? =
        live().firstNotNullOfOrNull { room -> room.kept.firstOrNull { it.message.id == id } } ?: withContext(Dispatchers.IO) { memory.kept() }.firstOrNull { it.message.id == id }

    private suspend fun forgets(id: UUID) { for (room in rooms()) if (room.outgoing?.id == id || room.neverLeft?.id == id || room.kept.any { it.message.id == id }) room.forgets(id) }

    /** Whether its words may stand in another field: whatever came back is free, and a doubt only when the computer has let go of it. */
    suspend fun frees(id: UUID): Boolean {
        val one = all.firstOrNull { it.message.id == id } ?: return false
        // Nobody has it yet, and from now on her talk does not send it.
        if (one.why == null) return true.also { for (room in live()) room.leaves(id) }
        if (one.why != Kept.Why.UNCERTAIN) return true
        // For the pairing of now the computer would call it dropped all the same. The person has read that it is a doubt, and it stays one.
        // And one that keeps none cannot be asked.
        if (!one.message.isThere || memory.isOfAnother(one.message)) return true.also { for (room in live()) room.leaves(id) }
        if (asks != null) return false
        no = null
        val answer = letsGo(one, isRemoved = false)
        if (answer != DropResult.NO_ANSWER) {
            for (room in live()) room.halts(id, hasAnswered = true)
            withContext(Dispatchers.IO) { memory.wantsNoMore(id) }
        }
        when (answer) {
            DropResult.NO_ANSWER -> { no = id to No.NOT_FREED; return false }
            DropResult.BEGUN -> { no = id to No.BEGUN; return false }
            // Its page has said that she may have read it, and says so still: the person decides.
            DropResult.UNKNOWN, DropResult.NOT_THERE -> Unit
            DropResult.DROPPED -> {
                freed = freed + id
                found = found.map { if (it.message.id == id) it.copy(why = Kept.Why.DROPPED) else it }
            }
        }
        // Her own room would bring the words into her field.
        for (room in live()) room.leaves(id)
        return true
    }

    /** The wish stands on the disk before the computer is asked: without an answer each look asks again, also in the next run. One that failed and still says why in her room is asked for only then. */
    private suspend fun letsGo(one: One, isRemoved: Boolean): DropResult {
        val id = one.message.id
        asks = id
        for (room in rooms()) room.askedInTheInbox = id
        try {
            halts(one, isRemoved)
            return way.dropSaid(id)
        } finally {
            asks = null
            for (room in rooms()) room.askedInTheInbox = null
        }
    }

    /** The person has decided about it, so it does not go by itself any more, also when the computer is silent now. */
    private suspend fun halts(one: One, isRemoved: Boolean) {
        val id = one.message.id
        val those = live()
        for (room in those) room.halts(id, isRemoved = isRemoved)
        // No look has found it yet, perhaps.
        says(one, if (isRemoved) Removal.ASKED else null)
        withContext(Dispatchers.IO) { memory.wants(id, isRemoved, one.message) }
        // A talk that opened meanwhile has read the old note.
        for (room in live()) if (room !in those) room.halts(id, isRemoved = isRemoved)
    }

    fun isOpened() { no = null }

    companion object {
        /** So far two clocks can be apart. */
        private const val CLOCKS_MS = 60_000L

        /** Null: one of them may be there and is not certain, so nobody is said to have ended. */
        fun running(sessions: List<Session>): Set<AgentId>? {
            val agents = sessions.flatMap { it.panes }.filter { it.isAgent }.map { it.reach?.agent }
            return if (sessions.any { it.isUnavailable } || null in agents) null else agents.filterNotNull().toSet()
        }
    }
}
