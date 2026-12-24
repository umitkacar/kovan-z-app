package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.terminal.TerminalEnd
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** What comes over the line of a terminal. */
sealed interface LineEvent {
    /** What the program painted, cut anywhere. */
    class Bytes(val bytes: ByteArray) : LineEvent
    /** Every word but the last one, which comes as [Over]. */
    data class Word(val word: TerminalWord) : LineEvent
    /** Nothing comes after it. */
    data class Over(val end: TerminalEnd) : LineEvent
}

/** The line of one terminal, opened once. For a new one make a new line: nothing goes over from the old one. */
interface TerminalLink {
    /** In the order in which the computer sent it. When the phone closes the line, it ends without [LineEvent.Over]. */
    val events: ReceiveChannel<LineEvent>

    /**
     * Hands [bytes] over and returns when they have left the phone. Only then may the next ones come: what waits in the session
     * can still be dropped, what waits here cannot. [pressedAt] is a moment of SystemClock.elapsedRealtime; the computer does not
     * type what is older than two seconds. False: the line is over, and what did not leave is lost.
     */
    suspend fun type(bytes: ByteArray, pressedAt: Long): Boolean

    /** A word of [PhoneWord], behind everything that was handed over before. */
    suspend fun say(word: String): Boolean

    /** At once. What has not left the phone never does. */
    fun close()

    /** Ends as a broken line when [gone] returns: a net that has gone reports no error, the line is only silent. */
    fun endsWith(gone: suspend () -> Unit) = Unit
}

/**
 * [open] makes the one signed WebSocket on the pinned line. [start] is the computer's time when [ticks] stood at 0, by the time in
 * the signature: from it the computer knows the difference of the two clocks. [isListed] asks the computer whether this phone is
 * still on its list; null when it does not say.
 */
internal class TerminalLine(
    private val start: Long, private val ticks: () -> Long, private val isListed: suspend () -> Boolean?, open: (WebSocketListener) -> WebSocket,
) : TerminalLink {
    // The computer waits when 256 KB are not drawn yet, so this never holds more.
    private val out = Channel<LineEvent>(Channel.UNLIMITED)
    override val events: ReceiveChannel<LineEvent> get() = out
    private val isOver = AtomicBoolean()
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writer = Mutex()
    private val socket = open(Ears())

    private inner class Ears : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            // A word this app does not know is no reason to stop.
            when (val word = TerminalWord.read(text)) {
                null -> Unit
                is TerminalWord.End -> end(webSocket, word.end)
                else -> out.trySend(LineEvent.Word(word))
            }
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (bytes.size > 0) out.trySend(LineEvent.Bytes(bytes.toByteArray())) }
        // A computer that goes without its last word has only broken the line.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = end(webSocket, TerminalEnd.Lost)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            // This computer knows no terminal, and another try would not change it.
            if (response?.code == 404) return end(webSocket, TerminalEnd.Refused(Refusal.Why.OLD_CORE))
            if (response?.code != 401) return end(webSocket, TerminalEnd.Lost)
            // It can also be a clock, or a computer that has just started. Only the computer says that a phone is off its list.
            work.launch { end(webSocket, if (isListed() == false) TerminalEnd.TakenOff else TerminalEnd.Lost) }
        }
    }

    override suspend fun type(bytes: ByteArray, pressedAt: Long) = writer.withLock {
        PhoneWord.keys(bytes, start + minOf(pressedAt, ticks())).all { message -> leaves { it.send(message.toByteString()) } }
    }

    override suspend fun say(word: String) = writer.withLock { leaves { it.send(word) } }

    /** OkHttp takes a message at once and sends it later. */
    private suspend fun leaves(send: (WebSocket) -> Boolean): Boolean {
        if (isOver.get() || !send(socket)) return false
        var pause = SOON_MS
        while (!isOver.get() && socket.queueSize() > 0) { delay(pause); pause = minOf(2 * pause, LATE_MS) }
        return !isOver.get()
    }

    override fun close() { if (isOver.compareAndSet(false, true)) { out.close(); shut(socket) } }

    override fun endsWith(gone: suspend () -> Unit) { work.launch(start = CoroutineStart.UNDISPATCHED) { gone(); end(socket, TerminalEnd.Lost) } }

    private fun end(socket: WebSocket, end: TerminalEnd) {
        if (!isOver.compareAndSet(false, true)) return
        out.trySend(LineEvent.Over(end))
        out.close()
        shut(socket)
    }

    /** A polite goodbye goes behind what still waits, so it is only for a line on which nothing waits. */
    private fun shut(socket: WebSocket) {
        if (socket.queueSize() > 0 || !socket.close(NORMAL, null)) socket.cancel()
        work.cancel()
    }

    private companion object {
        const val NORMAL = 1000
        const val SOON_MS = 3L
        const val LATE_MS = 50L
    }
}

private val TerminalWord.End.end: TerminalEnd get() = when (why) {
    TerminalWord.EndWhy.AGENT_ENDED -> TerminalEnd.AgentEnded
    TerminalWord.EndWhy.CHANGED -> TerminalEnd.Changed
    TerminalWord.EndWhy.REVOKED -> TerminalEnd.TakenOff
    TerminalWord.EndWhy.REFUSED -> TerminalEnd.Refused(refusal ?: Refusal.Why.UNKNOWN)
    TerminalWord.EndWhy.LATE -> TerminalEnd.Late
    TerminalWord.EndWhy.UNKNOWN -> TerminalEnd.Closed
}
