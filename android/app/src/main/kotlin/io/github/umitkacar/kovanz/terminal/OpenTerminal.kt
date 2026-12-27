package io.github.umitkacar.kovanz.terminal

import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TerminalWord

/**
 * What stands on the glass. A new object whenever something has changed; a row that was not painted again is the same object. [sight]: the
 * place that the person looks at, which stays on the glass while no finger has moved it.
 */
class Glass(val columns: Int, val rows: List<List<Cell>>, val cursor: Cursor?, val cursorShape: Int = 0, val sight: Cursor? = cursor)

/** The last row with words in it: there an agent asks who draws a mark of her own instead of the cursor. */
internal fun lastWords(rows: List<List<Cell>>): Cursor? = rows.indexOfLast { row -> row.any { it.text.isNotBlank() } }.takeIf { it >= 0 }?.let { Cursor(it, 0) }

/** Why a terminal is over. */
sealed interface TerminalEnd {
    /** The line broke. */
    data object Lost : TerminalEnd
    /** The program has ended, or the shell. */
    data object AgentEnded : TerminalEnd
    /** Something else stands in the pane, or the pane has changed. */
    data object Changed : TerminalEnd
    /** A key came too late. The computer did not type it. */
    data object Late : TerminalEnd
    /** The computer sent something that this app cannot read. What stands there may be wrong, and no key goes to it. [kind]: what it
     *  was, and nothing of what stands on the screen. No person is shown it. */
    data class NotCertain(val kind: String) : TerminalEnd
    /** Any other end by the computer. */
    data object Closed : TerminalEnd
    /** The computer has taken this phone off its list. */
    data object TakenOff : TerminalEnd
    data class Refused(val why: Refusal.Why) : TerminalEnd
}

/**
 * One terminal as its page needs it: opened by itself, opened again when the line breaks, and closed for good when she is gone.
 *
 * For the main thread. What can be read here is state of Compose, so the page is drawn again when it changes. The page draws and
 * takes the fingers; whether a key may go, in which order and in which form is decided behind this.
 */
interface OpenTerminal {
    sealed interface Phase {
        data object Opening : Phase
        data object Live : Phase
        /** The last picture stays, and nothing that is typed goes anywhere. */
        data class Ended(val end: TerminalEnd) : Phase
    }

    val phase: Phase
    /** Null until the first picture is there. An old one stays until the first bytes of the next. */
    val glass: Glass?
    /** When the computer last sent something of what stands on [glass], by the clock of the phone. For a picture whose line is over. Null: nobody knows it. */
    val readAtMs: Long? get() = null
    /** The terminal of a plain shell. Once true, always true. */
    val isShell: Boolean
    /** The line broke, and another try is on its way by itself. */
    val isTryingAgain: Boolean
    /** Every end that is no refusal, as long as nobody has closed it. */
    val canOpenAgain: Boolean
    /** Keys were thrown away, because the picture was old or the line slow. True until [forgetNotices]. */
    val droppedKeys: Boolean

    /** This computer can give her window the size of the phone. */
    val canFit: Boolean
    val isFitted: Boolean
    /** Why it has not, when that was not the person's wish. Until [forgetNotices]. */
    val fitRefusal: TerminalWord.FitWhy?

    /** False at the beginning, and whenever the person can look and not type. The engine's own answers still go. */
    var takesKeys: Boolean

    /** A key of the bar, in the form that the program asked for. */
    fun press(key: TerminalKey)
    /** What the keyboard gives. [control]: with the ctrl key held. */
    fun type(text: String, control: Boolean = false)
    /** From the clipboard, only when the person asks for it. */
    fun paste(text: String)
    /** The wheel, for older lines (positive) or newer ones. Counted from one. Never typed. */
    fun turn(steps: Int, column: Int, row: Int)

    /** What the glass has room for without the keyboard, in the letters that the person chose. It asks for nothing. */
    fun hasRoomFor(columns: Int, rows: Int)
    /** What stands there now, with the breaks of the edge taken out. Null: nobody can say it, or it is not the time to ask. */
    suspend fun wholeLines(): Lines? = null
    /** The person's wish, both ways. */
    fun fitToPhone(wanted: Boolean)

    /** Whether somebody looks at it. After a pause no key goes until the picture is the one of now. */
    fun show(isSeen: Boolean)
    /** The person asks for another try. */
    fun again()
    fun forgetNotices()
    /** She is gone, or the page is. */
    fun close(end: TerminalEnd = TerminalEnd.Lost)
}
