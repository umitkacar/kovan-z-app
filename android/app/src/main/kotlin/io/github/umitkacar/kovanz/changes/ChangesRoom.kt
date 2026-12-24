package io.github.umitkacar.kovanz.changes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Change
import io.github.umitkacar.kovanz.contract.ChangedFile
import io.github.umitkacar.kovanz.contract.Changes
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.link.fault
import kotlinx.coroutines.delay

/** Why there is nothing to read. Each has its own sentence. */
enum class ChangesNo {
    /** The program on the computer is older than this. */ OLD_HOST,
    /** No git there that this computer reads. */ NO_REPOSITORY,
    /** This file is in the list no more: committed, or as it was. */ NO_CHANGE,
    TOO_SLOW,
    /** She has ended, or another program stands in her place. */ GONE,
    /** Another reading is under way. */ BUSY,
}

/** What the asking brought. */
sealed interface ChangesRead<out T> {
    data object Reading : ChangesRead<Nothing>
    data class There<T>(val value: T) : ChangesRead<T>
    data class Failed(val why: ChangesNo) : ChangesRead<Nothing>
    /** [fault]: what came in the place of a reading. Null: the computer did not answer. */
    data class Broken(val fault: Notice? = null) : ChangesRead<Nothing>

    companion object {
        /** [read] may find that the answer is not one of the contract: the asking side catches that. */
        fun <T> of(reply: Reply, read: (Reply) -> T): ChangesRead<T> = when (reply.refusal?.kind) {
            null -> There(read(reply))
            Refusal.Kind.NOT_FOUND -> Failed(ChangesNo.OLD_HOST)
            Refusal.Kind.NO_REPOSITORY -> Failed(ChangesNo.NO_REPOSITORY)
            Refusal.Kind.NO_CHANGE -> Failed(ChangesNo.NO_CHANGE)
            Refusal.Kind.TOO_SLOW -> Failed(ChangesNo.TOO_SLOW)
            Refusal.Kind.AGENT_ENDED, Refusal.Kind.CHANGED, Refusal.Kind.REFUSED -> Failed(ChangesNo.GONE)
            Refusal.Kind.BUSY -> Failed(ChangesNo.BUSY)
            else -> Broken(fault(reply))
        }
    }
}

/** It throws nothing but the end of the page (cancellation). */
interface ChangesWay {
    suspend fun changes(agent: AgentId): ChangesRead<Changes>
    suspend fun change(agent: AgentId, file: String): ChangesRead<Change>
}

/**
 * The page of the changes: the list, and the one file that is open (ChangesRoom of the iPhone app). Nothing of it is kept when
 * the page closes. For the main thread only.
 */
class ChangesRoom(private val agent: AgentId, private val way: ChangesWay, private val pauseMs: Long = 1_000) {
    var list by mutableStateOf<ChangesRead<Changes>>(ChangesRead.Reading); private set
    /** The file that is open, as the list named it. */
    var opened by mutableStateOf<ChangedFile?>(null); private set
    var file by mutableStateOf<ChangesRead<Change>>(ChangesRead.Reading); private set
    /** The file has changed since the list was read. What is shown is how it is now. */
    var isNewer by mutableStateOf(false); private set
    /** Counts the askings: an older answer never takes the place of a newer one, nor stands under another file. */
    private var lists = 0
    private var files = 0

    suspend fun read() {
        val turn = ++lists
        val now = asked { way.changes(agent) }
        if (turn == lists) list = now
    }

    /**
     * Reads one file of the list. One without lines is not asked for. True: the list is old, for it named a file that is not in it
     * any more, or its numbers are those of before.
     */
    suspend fun open(one: ChangedFile): Boolean {
        if (!one.hasLines) return false
        val turn = ++files
        opened = one
        file = ChangesRead.Reading
        isNewer = false
        val now = asked { way.change(agent, one.id) }
        if (turn != files) return false
        isNewer = (now as? ChangesRead.There)?.value?.let { it.file.stamp != one.stamp } == true
        file = now
        return isNewer || now == ChangesRead.Failed(ChangesNo.NO_CHANGE)
    }

    /** The open one as the list names it now. */
    val current: ChangedFile? get() = opened?.let { one -> (list as? ChangesRead.There)?.value?.files?.firstOrNull { it.id == one.id && it.hasLines } ?: one }

    fun close() {
        files += 1
        opened = null
        file = ChangesRead.Reading
        isNewer = false
    }

    private suspend fun <T> asked(ask: suspend () -> ChangesRead<T>): ChangesRead<T> {
        repeat(TRIES - 1) {
            val read = ask()
            if (read != ChangesRead.Failed(ChangesNo.BUSY)) return read
            delay(pauseMs)
        }
        return ask()
    }

    internal companion object { const val TRIES = 3 }
}
