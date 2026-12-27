package io.github.umitkacar.kovanz.several

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.talk.TalkWay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** All that belongs to the message to several of the open computer. It outlives its pages and a turn of the phone, and goes with the computer. */
class SeveralPlace internal constructor(
    internal val room: SeveralRoom, private val memory: SeveralMemory, private val way: TalkWay, private val scope: CoroutineScope,
    /** An earlier message to her is not certain. */ private val isInDoubt: (AgentId) -> Boolean,
) {
    /** The computer is not the open one any more. What was not said yet is not said. */
    internal fun ends() { leavesTheFront(); choice = null; scope.cancel() }
    /** The calls need the app in front, and it may not come back. */
    internal fun leavesTheFront() { room.leave(); saving?.cancel(); if (saving != null) memory.saveDraft(draft) }

    /** What they have said to the message, as long as its page is open. */
    internal val answers = Answers(way)

    /** Null: nobody chooses now. */
    internal var choice by mutableStateOf<Choice?>(null)
        private set
    private var written by mutableStateOf(memory.loadDraft())
    private var saving: Job? = null
    /** What is being written to several. It is on the disk a moment later. */
    internal var draft: String
        get() = written
        set(new) {
            written = new
            if (new.isBlank()) room.fieldIsEmpty()
            saving?.cancel()
            saving = scope.launch { delay(SAVE_MS); memory.saveDraft(written) }
        }
    init {
        // The app ended between the message and the empty field. What went out must not look as if it had never gone.
        if (written.isNotEmpty() && written.trim() == room.message?.text) { written = ""; memory.saveDraft("") }
        brings()
    }
    /** The phone could not write it down, so nothing went out. */
    internal var isNotKept by mutableStateOf(false)
        private set

    /** [first]: as in [Choice]. */
    internal fun chooses(found: List<Pair<Session, List<Pane>>>, first: Set<AgentId>? = null) { choice = Choice(found, first, isInDoubt); isNotKept = false }
    /** What was written stays for the next time, as in a talk. */
    internal fun leaves() { choice = null }

    /** [line]: when it was written, in the language of the person. */
    internal fun send(line: String) {
        val to = choice?.ticked?.takeIf { it.isNotEmpty() } ?: return
        isNotKept = !room.begin(draft, line, to)
        if (isNotKept) return
        choice = null
        draft = ""
        memory.saveDraft("")
        go(line)
    }

    /** Also for the rest of one that was stopped. It goes on under every page, and stops when the app leaves the front. [line]: as in [send], of this press. */
    internal fun go(line: String) { scope.launch { room.go(line); brings() } }
    internal fun takeBack() { scope.launch { room.takeBack(); brings() } }
    /** Its page closes by itself when nothing is left to show. */
    internal fun putAway() { scope.launch { room.putAway(intoTheField { there, words -> TalkRoom.joined(there, words) }) } }

    /**
     * The words stand in the field again, and whoever did not get them is ticked. Whoever could still get the old ones cannot be: an
     * earlier call may be on its way, and she would read them twice.
     */
    internal fun changes(sessions: List<Session>) {
        scope.launch {
            if (room.message?.text != null) room.takeBack(all = true)
            // Something else may stand in the field by now. Neither takes the place of the other.
            room.handsOver(intoTheField { there, words -> TalkRoom.joined(there, words) })
            val ones = room.message?.ones?.associateBy { it.agent } ?: return@launch
            if (draft.isBlank() || !room.canReplace) return@launch
            val found = sessions.map { session -> session to session.panes.filter { pane -> pane.reach?.agent in ones } }.filter { (_, panes) -> panes.isNotEmpty() }
            // Those that are left have ended. The words are in the field, for others.
            if (found.isEmpty()) return@launch
            choice = Choice(found, ones.values.filter { it.isFree }.map { it.agent }.toSet()) { agent -> isInDoubt(agent) || ones[agent]?.let { !it.isFree && it.end != ToSeveral.End.Has } == true }
            isNotKept = false
        }
    }
    /** By itself only into an empty field. */
    private fun brings() { if (draft.isBlank()) room.handsOver(intoTheField { _, words -> words }) }
    /** Puts words there and on the disk, and with null takes them away again. False: the disk does not have them. */
    private fun intoTheField(with: (there: String, words: String) -> String): (String?) -> Boolean {
        var before = draft
        return { words ->
            // The computer may have been asked meanwhile, and the person has written on.
            if (words != null) before = draft
            val new = words?.let { with(before, it) } ?: before
            memory.saveDraft(new).also { if (it || words == null) { saving?.cancel(); written = new } }
        }
    }

    /** Her last words are read one after the other, and again when she stands otherwise than before. Ends with the page. */
    internal suspend fun reads() {
        choice?.readsTheLostAnew()
        while (true) {
            val next = choice?.people?.firstOrNull { it.gets.canBe && it.readAt != it.stands }
            val agent = next?.agent
            if (agent == null) { delay(PACE_MS); continue }
            val words = way.latest(agent)
            choice?.read(agent, words, next.stands)
        }
    }

    /** What became of those that are open, as long as somebody looks at the hive. */
    internal suspend fun looks() { while (true) { room.look(); brings(); delay(LOOK_MS) } }

    private companion object {
        const val PACE_MS = 500L
        const val LOOK_MS = 5_000L
        const val SAVE_MS = 500L
    }
}
