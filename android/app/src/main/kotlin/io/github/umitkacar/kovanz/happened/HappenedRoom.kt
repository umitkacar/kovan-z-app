package io.github.umitkacar.kovanz.happened

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.link.Notice
import kotlin.math.abs

/** How far the person has seen, on one computer. The mark is the phone's: no other phone moves it. */
data class SeenMark(val cursor: String, /** When the computer gave this place, by its own clock. */ val atMs: Long) {
    /** As it is kept. */
    val written: String get() = "$atMs $cursor"

    companion object {
        /** Null: none that can be read. */
        fun read(written: String): SeenMark? = written.substringBefore(' ').toLongOrNull()?.let { SeenMark(written.substringAfter(' ', ""), it) }?.takeIf { it.cursor.isNotEmpty() }
    }
}

/** What a reading of the page brought. */
sealed interface HappenedRead {
    data class Page(val happened: Happened) : HappenedRead
    /** The program on the computer does not tell it yet. */
    data object OldHost : HappenedRead
    /** [fault]: what came in its place. Null: nobody has answered. */
    data class Lost(val fault: Notice? = null) : HappenedRead
    /** Nobody was asked, and nobody looks. What stands there stays. */
    data object Unasked : HappenedRead
}

/** It throws nothing but the end of the page (cancellation). */
interface HappenedWay {
    /** [after]: the place that the person has seen. Null: the last 24 hours. */
    suspend fun happened(after: String?): HappenedRead
}

/**
 * The page of what happened, without a picture and without words (HappenedRoom of the iPhone app). From its opening to its closing it
 * asks from the same place, so nothing that the person has not read goes away while the page stands there. For the main thread only.
 *
 * [isInSight] is false while the door of the app is closed: then nobody sees the page, so it neither reads nor moves the mark.
 */
class HappenedRoom(private val way: HappenedWay, private val mark: SeenMark?, private val keep: (SeenMark) -> Unit, private val isInSight: () -> Boolean = { true }) {
    enum class Phase {
        STARTING, LIVE,
        /** The program on the computer does not tell it yet. */
        OLD_HOST,
        /** There is no newer reading. What is shown is the last one. */
        OLD,
    }

    /** From when on the page tells. */
    sealed interface Span {
        /** Since the person looked last, and when that was. */
        data class SinceLook(val atMs: Long) : Span
        /** Nobody has looked yet, or the computer does not know the place any more. */
        data object LastDay : Span
        /** Less than a day, or more: the computer's book begins there. */
        data class From(val atMs: Long) : Span
    }

    var phase by mutableStateOf(Phase.STARTING)
        private set
    var told by mutableStateOf<Happened?>(null)
        private set
    /** What came in the place of the last reading. Null: nobody has answered. */
    var fault by mutableStateOf<Notice?>(null)
        private set
    /** When what is shown was read. */
    var readAtMs by mutableStateOf<Long?>(null)
        private set

    /** Readings can overlap. An older one never replaces what a newer one has brought. */
    private var issued = 0
    private var applied = 0

    suspend fun refresh() {
        if (!isInSight()) return
        val ticket = ++issued
        val read = way.happened(mark?.cursor)
        if (ticket <= applied) return
        applied = ticket
        when (read) {
            is HappenedRead.Page -> { told = read.happened; readAtMs = System.currentTimeMillis(); phase = Phase.LIVE }
            HappenedRead.OldHost -> { told = null; phase = Phase.OLD_HOST }
            is HappenedRead.Lost -> if (phase != Phase.OLD_HOST) { fault = read.fault; phase = Phase.OLD }
            HappenedRead.Unasked -> Unit
        }
    }

    val span: Span? get() {
        val told = told ?: return null
        // A place that the computer knows lies at or before the look that gave it. A later beginning is another one.
        if (mark != null && told.sinceMs <= mark.atMs) return Span.SinceLook(mark.atMs)
        return if (abs(told.atMs - told.sinceMs - DAY_MS) < 60_000) Span.LastDay else Span.From(told.sinceMs)
    }

    /** The person has had the page before them and leaves it. The next one begins behind what stood here. */
    fun hasBeenSeen() {
        val told = told ?: return
        if (isInSight()) keep(SeenMark(told.cursor, told.atMs))
    }

    private companion object { const val DAY_MS = 86_400_000L }
}
