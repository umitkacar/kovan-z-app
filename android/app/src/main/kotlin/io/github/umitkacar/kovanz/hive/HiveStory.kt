package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session

/**
 * What the hive shows, told from the readings of the computer: who is out, at home or waiting at the queen, who just moved, and
 * how the queen feels (HiveStory of the iPhone app). A worker is one agent. What a story tells never changes: [read] gives the next one.
 * The time comes in with the reading, in milliseconds of one clock.
 *
 * Movement is a claim about an agent, so a worker moves only when her agent's state really changed between two readings that
 * follow each other. Nobody moves on the first reading, or on the first one after a pause.
 */
class HiveStory private constructor(
    /** In the order of the sessions and panes. */
    val workers: List<Worker>,
    val tally: Tally,
    val beat: Beat?,
    val turn: Turn?,
    /** False while the computer does not answer. */
    val answers: Boolean,
    private var lastReadingMs: Long?,
    /** The last known state of every agent, also of one whose state cannot be read right now. */
    private val known: Map<String, Worker>,
    private val states: Map<String, Pane.State>,
    /** Agents whose state could not be read the last time. */
    private val doubtful: Set<String>,
    /** Agents without a bee, and whether that is because she is down. */
    private val beeless: Map<String, Boolean>,
) {
    constructor() : this(emptyList(), Tally(), null, null, true, null, emptyMap(), emptyMap(), emptySet(), emptyMap())

    /** The computer has answered at least once: what is told may be old, but it is known. */
    val hasReading: Boolean get() = lastReadingMs != null

    enum class Place { HOME, OUT, AT_QUEEN }

    enum class Mood {
        /** Nobody waits for the person. */
        CALM,
        /** At least one agent waits for the person. */
        CALLING,
        /** The computer does not answer; the rest is the last reading. */
        ASLEEP,
    }

    enum class Passage { LEAVES, COMES_HOME }

    data class Worker(
        val id: String, val session: String, val pane: String,
        /** Her own name, as the pane gave it at the last reading that could be read. It decides which bee she is. */
        val name: String,
        val place: Place,
        /** Her agent is done: she brings honey. */
        val hasHoney: Boolean,
        /** Where she was before the change read at [sinceMs]. Without one she is simply in place. */
        val from: Place? = null,
        val sinceMs: Long? = null,
    ) {
        /** Her last change led through the gate of the hive, and which way. */
        val passage: Passage? get() = when {
            from == null || from == place -> null
            from == Place.HOME -> Passage.LEAVES
            place == Place.HOME -> Passage.COMES_HOME
            else -> null
        }

        internal val settled get() = copy(from = null, sinceMs = null)
    }

    data class Tally(
        val working: Int = 0, val resting: Int = 0, val done: Int = 0, val waiting: Int = 0,
        /** Agents without a bee: her program is not running, or nobody knows what she does. The hive is not empty with them. */
        val down: Int = 0, val unclear: Int = 0,
        /** Sessions that could not be read: whether agents are in them nobody can say. */
        val unread: Int = 0,
    ) {
        enum class Part { WAITING, WORKING, RESTING, DONE, UNCLEAR, DOWN, UNREAD }

        /**
         * Who is there, in the order in which it is said. Empty: nobody, and every session could be read.
         * [outOfReach]: the headline speaks of the computer then, so whoever waits for the person is said here, and first.
         */
        fun parts(outOfReach: Boolean): List<Pair<Part, Int>> {
            val busy = listOf(Part.WAITING to if (outOfReach) waiting else 0, Part.WORKING to working, Part.RESTING to resting, Part.DONE to done).filter { it.second > 0 }
            return busy.ifEmpty { listOf(Part.UNCLEAR to unclear, Part.DOWN to down, Part.UNREAD to unread).filter { it.second > 0 } }
        }
    }

    /** Something the person may feel: at most one for each reading, the most important one. */
    data class Beat(
        val kind: Kind,
        /** Grows with every beat, so two equal beats in a row are still two. */
        val count: Int,
        /** The names of the agents that have finished, when that is what happened. */
        val who: List<String> = emptyList(),
        /** The pane of the first one, for her voice. */
        val pane: String? = null,
    ) { enum class Kind { NEEDS_YOU, HONEY } }

    /**
     * A change without news for the person: somebody began to work, came home to rest, or her program ended. One for a reading,
     * in this order: [state] is WORKING, IDLE or DOWN. [count] grows with every turn, as in [Beat].
     */
    data class Turn(val state: Pane.State, val pane: String, val count: Int)

    val mood: Mood get() = if (!answers) Mood.ASLEEP else if (tally.waiting > 0) Mood.CALLING else Mood.CALM

    /** The computer did not answer. Everybody stays where she was; nobody is still on her way. */
    fun lostTheComputer() = HiveStory(workers.map { it.settled }, tally, beat, turn, false, lastReadingMs, known.mapValues { it.value.settled }, states, doubtful, beeless)

    /**
     * The story after a reading at [nowMs] that brought nothing new, with the same [sessions] as before: this very one, so that nothing is
     * drawn anew. Only whoever was in doubt goes out of sight all the same, and a computer that was silent is there again.
     */
    fun again(sessions: List<Session>, nowMs: Long): HiveStory {
        val next = read(sessions, nowMs)
        if (next.told != told) return next
        lastReadingMs = nowMs
        return this
    }
    private val told get() = listOf(workers, tally, beat, turn, answers, known, states, doubtful, beeless)

    /** The story after a new reading of all sessions, read at [nowMs]. */
    fun read(sessions: List<Session>, nowMs: Long): HiveStory {
        val follows = lastReadingMs?.let { nowMs - it in 0..PAUSE_MS } == true
        val known = if (follows) this.known else emptyMap()
        val states = if (follows) this.states else emptyMap()
        val doubtful = if (follows) this.doubtful else emptySet()

        val nextWorkers = mutableListOf<Worker>()
        val nextKnown = linkedMapOf<String, Worker>()
        val nextStates = mutableMapOf<String, Pane.State>()
        val nextDoubtful = mutableSetOf<String>()
        var called: String? = null
        val brought = mutableListOf<Pair<String, String>>()
        val turned = mutableMapOf<Pane.State, String>()

        for (session in sessions) {
            if (session.isUnavailable) {
                // The session is there but could not be read: its workers stay as they were.
                nextWorkers += workers.filter { it.session == session.id && it.id in known }
                for ((id, worker) in known) if (worker.session == session.id) {
                    nextKnown[id] = worker
                    states[id]?.let { nextStates[id] = it }
                    if (id in doubtful) nextDoubtful += id
                }
                continue
            }
            for (pane in session.panes.filter { it.isAgent }) {
                val id = session.id + " " + pane.id
                if (id in nextKnown) continue
                val before = known[id]
                // Whose turn has failed waits at the queen like one who asks.
                val state = if (pane.waits) Pane.State.BLOCKED else pane.state
                val place = placeOf(state)
                if (place == null) {
                    if (state == Pane.State.DOWN && before != null) turned.putIfAbsent(Pane.State.DOWN, pane.id)
                    // Unknown is not a change. For one reading she stays as she was, then she is out of sight, and remembered. Down is gone.
                    if (state == Pane.State.UNKNOWN && before != null) {
                        // Words stand in her input box: she was read, and waits for nobody any more.
                        val hasGoneFromTheQueen = pane.holdsDraft && before.place == Place.AT_QUEEN
                        if (id !in doubtful && !hasGoneFromTheQueen) nextWorkers += before
                        nextDoubtful += id
                        nextKnown[id] = before
                        states[id]?.let { nextStates[id] = it }
                    }
                    continue
                }
                var worker = (before ?: Worker(id, session.id, pane.id, pane.ownName, place, hasHoney = false))
                if (before != null && before.place != place) {
                    worker = worker.copy(from = before.place, sinceMs = nowMs)
                    if (place == Place.OUT) turned.putIfAbsent(Pane.State.WORKING, pane.id)
                    if (place == Place.HOME && before.place == Place.OUT) turned.putIfAbsent(Pane.State.IDLE, pane.id)
                }
                worker = worker.copy(name = pane.ownName, place = place, hasHoney = state == Pane.State.DONE)
                if (follows && states[id] != state) {
                    if (state == Pane.State.BLOCKED && called == null) called = pane.id
                    if (state == Pane.State.DONE && before != null) brought += pane.ownName to pane.id
                }
                nextWorkers += worker
                nextKnown[id] = worker
                nextStates[id] = state
            }
        }

        val now = nextWorkers.groupingBy { nextStates[it.id] }.eachCount()
        val seen = nextWorkers.mapTo(mutableSetOf()) { it.id }
        val nextBeeless = mutableMapOf<String, Boolean>()
        for (session in sessions) {
            val prefix = session.id + " "
            if (session.isUnavailable) nextBeeless += beeless.filterKeys { it.startsWith(prefix) }
            else for (pane in session.panes) if (pane.isAgent && prefix + pane.id !in seen) nextBeeless[prefix + pane.id] = pane.state == Pane.State.DOWN
        }
        val down = nextBeeless.values.count { it }
        val tally = Tally(
            now[Pane.State.WORKING] ?: 0, now[Pane.State.IDLE] ?: 0, now[Pane.State.DONE] ?: 0, now[Pane.State.BLOCKED] ?: 0,
            down, nextBeeless.size - down, sessions.count { it.isUnavailable },
        )
        var beat = beat
        var turn = turn
        if (called != null) {
            beat = Beat(Beat.Kind.NEEDS_YOU, (beat?.count ?: 0) + 1, pane = called)
        } else if (brought.isNotEmpty()) {
            beat = Beat(Beat.Kind.HONEY, (beat?.count ?: 0) + 1, brought.map { it.first }, brought.first().second)
        } else {
            val state = listOf(Pane.State.WORKING, Pane.State.IDLE, Pane.State.DOWN).firstOrNull { it in turned }
            if (state != null) turn = Turn(state, turned.getValue(state), (turn?.count ?: 0) + 1)
        }
        return HiveStory(nextWorkers, tally, beat, turn, true, nowMs, nextKnown, nextStates, nextDoubtful, nextBeeless)
    }

    companion object {
        /** Longer than this between two readings, and the second one starts afresh: the app was away, or the computer was. */
        const val PAUSE_MS = 15_000L

        /** Null: no bee (down or unknown). */
        fun placeOf(state: Pane.State): Place? = when (state) {
            Pane.State.WORKING -> Place.OUT
            Pane.State.IDLE, Pane.State.DONE -> Place.HOME
            Pane.State.BLOCKED -> Place.AT_QUEEN
            Pane.State.DOWN, Pane.State.UNKNOWN -> null
        }
    }
}
