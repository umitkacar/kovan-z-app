package io.github.umitkacar.kovanz.board

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Board
import io.github.umitkacar.kovanz.contract.Feed
import io.github.umitkacar.kovanz.link.Notice
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a reading of one of the two lists brought. */
sealed interface ListRead<out T> {
    data class Page<T>(val page: T) : ListRead<T>
    /** [fault]: what came in its place. Null: nobody has answered. */
    data class Lost(val fault: Notice? = null) : ListRead<Nothing>
    /** The phone is locked, or the app is not in front: nobody looks, and nothing changes. */
    data object Unasked : ListRead<Nothing>
    enum class No : ListRead<Nothing> {
        /** The owner has named no such list for this phone, or the computer is older. It says one and the same for both. */
        NONE,
        /** There is a list and it cannot be read. Why, the computer tells its owner. */
        UNREADABLE,
        /** It is being written. */
        BUSY,
        /** The message is not in the list any more. */
        NO_PLACE,
    }
}

/** It throws nothing but the end of the page (cancellation). */
interface BoardWay {
    suspend fun board(): ListRead<Board>
    /** The newest page, what came behind the place [after], or the page before the message [before]. */
    suspend fun feed(after: String? = null, before: String? = null): ListRead<Feed>
}

/**
 * The page of the two lists that the owner of the computer names for this phone, without a picture and without words (BoardRoom of the
 * iPhone app). It only reads, and nothing of it is kept on the phone. For the main thread only.
 *
 * [isInSight] is false while the door of the app is closed: then nobody sees the page, and nothing is asked.
 */
class BoardRoom(private val way: BoardWay, private val isInSight: () -> Boolean = { true }) {
    enum class Phase {
        STARTING, LIVE, NONE, UNREADABLE,
        /** There is no newer reading. What is shown is the last one. */
        OLD,
    }

    var boardPhase by mutableStateOf(Phase.STARTING)
        private set
    var board by mutableStateOf<Board?>(null)
        private set
    /** What came in the place of the last reading. Null: nobody has answered. */
    var boardFault by mutableStateOf<Notice?>(null)
        private set
    /** When the list that is shown was read. */
    var boardReadAtMs by mutableStateOf<Long?>(null)
        private set
    var feedPhase by mutableStateOf(Phase.STARTING)
        private set
    var feedFault by mutableStateOf<Notice?>(null)
        private set
    var feedReadAtMs by mutableStateOf<Long?>(null)
        private set
    /** The oldest first. */
    var messages by mutableStateOf<List<Feed.Message>>(emptyList())
        private set
    var hasEarlier by mutableStateOf(false)
        private set
    /** The list was begun anew while the page stood here, so between what was read and what is shown something may be missing. */
    var hasGap by mutableStateOf(false)
        private set
    /** How many were left out of each answer, by the oldest message that came with it: when that one goes, so does its number. */
    private var left by mutableStateOf<Map<String, Int>>(emptyMap())
    /** Between the messages that are shown: those that the computer could not read, or keeps to itself. */
    val leftOut: Int get() = left.values.sum()

    private var hasNamedBoard by mutableStateOf(false)
    private var hasNamedFeed by mutableStateOf(false)
    /** The computer has said that there is one of the two for this phone. No answer says nothing, neither yes nor no. */
    val isThere: Boolean get() = hasNamedBoard || hasNamedFeed

    /** Readings can overlap. An older one never replaces what a newer one has brought. */
    private var issued = 0
    private var applied = 0
    /** The messages are put together out of pages, so one reading waits for the other. */
    private val reading = Mutex()
    private var cursor: String? = null

    /** Both have said what they are. Until then somebody has to ask again: the door was closed, or the line was broken. */
    private val isKnown: Boolean get() = listOf(boardPhase, feedPhase).none { it == Phase.STARTING || it == Phase.OLD }

    /** Asks whether there is a list for this phone, for as long as nobody knows. */
    suspend fun seek(everyMs: Long = EVERY_MS) {
        while (true) {
            refresh()
            if (isKnown) return
            delay(everyMs)
        }
    }

    suspend fun refresh() {
        if (!isInSight()) return
        coroutineScope { launch { readBoard() }; launch { readFeed() } }
    }

    private suspend fun readBoard() {
        val ticket = ++issued
        val read = way.board()
        if (ticket <= applied) return
        applied = ticket
        when (read) {
            is ListRead.Page -> { board = read.page; boardReadAtMs = System.currentTimeMillis(); boardPhase = Phase.LIVE; hasNamedBoard = true }
            is ListRead.Lost -> if (boardPhase != Phase.NONE) { boardFault = read.fault; boardPhase = Phase.OLD }
            ListRead.Unasked -> Unit
            is ListRead.No -> {
                boardPhase = read.after(boardPhase)
                hasNamedBoard = read.names(hasNamedBoard)
                if (read.endsIt) { board = null; boardReadAtMs = null }
            }
        }
    }

    private suspend fun readFeed() {
        if (!reading.tryLock()) return
        try {
            // Whoever comes back after a while has more behind the place than one answer holds.
            repeat(PAGES) { if (!readNewer()) return }
        } finally { reading.unlock() }
    }

    /** Whether more may stand behind it. */
    private suspend fun readNewer(): Boolean {
        val place = cursor
        val new = when (val read = way.feed(after = place)) {
            is ListRead.Page -> read.page
            else -> { heard(read); return false }
        }
        cursor = new.cursor
        feedReadAtMs = System.currentTimeMillis()
        feedPhase = Phase.LIVE
        hasNamedFeed = true
        if (place == null || !new.isComplete) {
            messages = new.messages.distinctBy { it.id }
            hasEarlier = new.hasEarlier
            hasGap = place != null
            left = emptyMap()
            count(new)
            return false
        }
        count(new)
        if (new.messages.isNotEmpty()) {
            val all = (messages + new.messages).distinctBy { it.id }
            messages = all.takeLast(MOST)
            if (all.size > MOST) {
                hasEarlier = true
                left = left - all.dropLast(MOST).map { it.id }.toSet()
            }
        }
        return new.messages.size >= AT_ONCE
    }

    /** The page before the oldest message that is shown. */
    suspend fun readEarlier() = reading.withLock {
        val first = messages.firstOrNull()
        if (!isInSight() || !hasEarlier || first == null) return@withLock
        when (val read = way.feed(before = first.id)) {
            is ListRead.Page -> {
                count(read.page)
                messages = (read.page.messages + messages).distinctBy { it.id }
                hasEarlier = read.page.hasEarlier
            }
            ListRead.No.NO_PLACE -> hasEarlier = false // the computer reads only the end of a long list
            else -> heard(read)
        }
    }

    /** The message that this one answers, when it is shown. */
    fun answered(by: Feed.Message): Feed.Message? = by.answers?.let { id -> messages.firstOrNull { it.id == id } }

    private fun heard(read: ListRead<Feed>) {
        when (read) {
            is ListRead.Lost -> if (feedPhase != Phase.NONE) { feedFault = read.fault; feedPhase = Phase.OLD }
            is ListRead.No -> {
                feedPhase = read.after(feedPhase)
                hasNamedFeed = read.names(hasNamedFeed)
                if (!read.endsIt) return
                messages = emptyList()
                hasEarlier = false
                hasGap = false
                left = emptyMap()
                cursor = null
                feedReadAtMs = null
            }
            else -> Unit
        }
    }

    /** An answer that brought no message counts with the newest one that is shown. */
    private fun count(new: Feed) {
        if (new.leftOut == 0) return
        val with = (new.messages.firstOrNull() ?: messages.lastOrNull())?.id.orEmpty()
        left = left + (with to (left[with] ?: 0) + new.leftOut)
    }

    private val ListRead.No.endsIt get() = this == ListRead.No.NONE || this == ListRead.No.UNREADABLE
    private fun ListRead.No.names(before: Boolean) = when (this) { ListRead.No.NONE -> false; ListRead.No.UNREADABLE -> true; else -> before }
    private fun ListRead.No.after(phase: Phase) = when (this) {
        ListRead.No.NONE -> Phase.NONE
        ListRead.No.UNREADABLE -> Phase.UNREADABLE
        // It is being written, or only the place is gone: what is shown stays, and the next look comes soon.
        ListRead.No.BUSY, ListRead.No.NO_PLACE -> phase
    }

    internal companion object { const val MOST = 1_000; const val AT_ONCE = 200; const val EVERY_MS = 3_000L; private const val PAGES = 5 }
}
