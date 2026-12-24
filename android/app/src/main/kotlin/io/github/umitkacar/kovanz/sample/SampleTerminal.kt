package io.github.umitkacar.kovanz.sample

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.link.TerminalLink
import io.github.umitkacar.kovanz.terminal.TerminalEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** What stands in a terminal of the sample at one moment. */
data class SampleFrame(
    /** For good. */ val printed: String = "",
    /** The line that still changes. It clears itself first, so it can be sent again and again. */ val moving: String = "",
) {
    /** What a terminal that shows [old] still needs in order to show this. */
    fun after(old: SampleFrame): String {
        if (this == old) return ""
        // A moving line that is gone leaves nothing behind.
        val cleared = if (moving.isEmpty() && old.moving.isNotEmpty()) CLEAR_LINE else ""
        return cleared + printed.drop(old.printed.length) + moving
    }

    companion object { const val CLEAR_LINE = "\r\u001b[2K" }
}

/** What she prints by herself (SampleTerminal of the iPhone app), told from how long somebody has been looking. */
class SampleTerminal(private val beats: List<SampleScript.Beat>, private val language: String, private val spins: String, private val counts: String) {
    fun at(elapsedMs: Long): SampleFrame {
        var left = elapsedMs.coerceIn(0, LONGEST_MS)
        var printed = ""
        for (beat in beats) when (beat) {
            is SampleScript.Beat.Print -> {
                if (left < beat.afterMs) return SampleFrame(printed)
                left -= beat.afterMs
                printed += beat.pieces.joinToString("") { it[language] }
            }
            // She goes on thinking: the wheel turns, and the seconds begin again after each round.
            is SampleScript.Beat.Spin -> return SampleFrame(printed, "${SampleFrame.CLEAR_LINE}\u001b[33m${WHEEL[(left / SPIN_MS % WHEEL.length).toInt()]} $spins\u001b[0m ${left / 1000 % beat.seconds + 1} s")
            is SampleScript.Beat.Count -> {
                val done = minOf(beat.to, left / COUNT_MS)
                val line = "${SampleFrame.CLEAR_LINE}$done/${beat.to} $counts"
                if (done < beat.to) return SampleFrame(printed, line)
                left -= beat.to * COUNT_MS
                printed += line + "\r\n"
            }
        }
        return SampleFrame(printed)
    }

    private companion object {
        const val SPIN_MS = 100L
        const val COUNT_MS = 40L
        const val LONGEST_MS = 86_400_000L
        const val WHEEL = "✶✸✹✺✹✷"
    }
}

/** One open terminal of the sample, in the place of the line to a computer. It sends what has changed, and says "present" for each look as a computer does. */
internal class SampleLink(private val computer: SampleComputer, private val agent: AgentId, scope: CoroutineScope) : TerminalLink {
    override val events = Channel<LineEvent>(Channel.UNLIMITED)
    private var shown = SampleFrame()
    private var sent = 0L
    private var isSeen = true
    private var isOver = false

    private val clock = scope.launch {
        tell(TerminalWord.Open(COLUMNS, ROWS, fits = false))
        send("\u001b[H\u001b[2J")
        while (paint()) delay(if (isSeen) EVERY_MS else UNSEEN_MS)
    }

    private fun tell(word: TerminalWord) { events.trySend(LineEvent.Word(word)) }
    private fun send(text: String) {
        val bytes = text.toByteArray()
        sent += bytes.size
        events.trySend(LineEvent.Bytes(bytes))
    }

    /** False: she is gone, and nothing comes any more. */
    private fun paint(): Boolean {
        if (isOver) return false
        val next = computer.frame(agent)
        if (next == null) {
            isOver = true
            events.trySend(LineEvent.Over(TerminalEnd.AgentEnded))
            events.close()
            return false
        }
        next.after(shown).let { if (it.isNotEmpty()) send(it) }
        shown = next
        return true
    }

    override suspend fun type(bytes: ByteArray, pressedAt: Long): Boolean {
        if (!isOver) computer.type(agent, bytes)
        return paint()
    }

    override suspend fun say(word: String): Boolean {
        val said = JSONObject(word)
        if (said.optString("t") == "seen") {
            isSeen = said.getBoolean("seen")
            if (isSeen && paint()) tell(TerminalWord.Present(sent))
        }
        return !isOver
    }

    override fun close() {
        isOver = true
        clock.cancel()
        events.close()
    }

    private companion object {
        /** All of it can be read on a phone without a move to the side. */
        const val COLUMNS = 48
        const val ROWS = 24
        const val EVERY_MS = 100L
        const val UNSEEN_MS = 2_000L
    }
}
