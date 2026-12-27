package io.github.umitkacar.kovanz.brake

import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.tasks.TaskRoom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The brake of the open computer. It outlives its page and a turn of the phone, and goes with the computer. */
class BrakePlace internal constructor(internal val room: BrakeRoom, private val tasks: TaskRoom?, private val scope: CoroutineScope, /** Null: there is only one computer. */ private val name: () -> String? = { null }) {
    /** Whose agents are stopped, where more than one computer is paired. */
    internal val computer: String? get() = name()

    internal fun hold(sessions: List<Session>) { scope.launch { if (room.hold(sessions)) room.looksLater() } }

    /** Until the stops have gone out and have their words, for whoever wants to go to another computer. A silent one holds nobody longer than [LONGEST_MS]. */
    internal suspend fun letsGo() { withTimeoutOrNull(LONGEST_MS) { room.hasAsked() } }

    /** The field of a new task is empty. The words of two tasks never stand in it as one. */
    internal val canGiveBack: Boolean get() = tasks?.isFree == true
    /** Into that field, and nothing is given by it. False: the words are still in the report. */
    internal fun givesBack(task: String): Boolean = room.gives(task) { tasks?.getsBack(it.text, it.project) == true }

    internal fun ends() { scope.cancel() }

    internal companion object {
        /** The head start of what is taken back, and one whole try to reach the computer behind it. */
        const val LONGEST_MS = 12_000L
    }
}
