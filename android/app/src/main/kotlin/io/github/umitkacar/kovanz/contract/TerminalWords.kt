package io.github.umitkacar.kovanz.contract

import java.nio.ByteBuffer
import org.json.JSONException
import org.json.JSONObject

/** What the computer says beside the bytes of a terminal. */
sealed interface TerminalWord {
    /** The first word, with the size of her pane. [fits]: the computer can give her window the size of the phone here.
     *  [isShell]: a plain shell, in which programs come and go. Only the computer ends such a terminal. */
    data class Open(val columns: Int, val rows: Int, val fits: Boolean, val isShell: Boolean = false) : TerminalWord
    /** Her pane has another size now. */
    data class Pane(val columns: Int, val rows: Int) : TerminalWord
    /** The picture of now is complete after so many bytes, counted from the start. */
    data class Present(val bytes: Long) : TerminalWord
    /** Whether her window has the size of the phone now. [why] stands there only when it has not. */
    data class Fitted(val on: Boolean, val why: FitWhy?) : TerminalWord
    /** The last word. */
    data class End(val why: EndWhy, val refusal: Refusal.Why? = null) : TerminalWord

    enum class FitWhy { CHANGED, SPLIT, UNSEEN, REFUSED, UNKNOWN }
    enum class EndWhy { AGENT_ENDED, CHANGED, REVOKED, REFUSED, LATE, UNKNOWN }

    companion object {
        /** Null: a word this app does not know, or one it cannot read. That is no reason to stop. */
        fun read(text: String): TerminalWord? {
            val word = try { JSONObject(text) } catch (e: JSONException) { return null }
            fun size(name: String) = word.number(name)?.takeIf { it in 1..1000 }?.toInt()
            return when (word.text("t")) {
                "open" -> Open(size("columns") ?: return null, size("rows") ?: return null, word.isTrue("fits"), word.isTrue("shell"))
                "pane" -> Pane(size("columns") ?: return null, size("rows") ?: return null)
                "present" -> Present(word.number("bytes")?.takeIf { it >= 0 } ?: return null)
                "fitted" -> when (word.opt("on")) {
                    true -> Fitted(true, null)
                    false -> Fitted(false, word<FitWhy>(word.text("why")) ?: FitWhy.UNKNOWN)
                    else -> null
                }
                "end" -> {
                    val why = word<EndWhy>(word.text("why")) ?: EndWhy.UNKNOWN
                    End(why, if (why == EndWhy.REFUSED) word<Refusal.Why>(word.text("refusal")) ?: Refusal.Why.UNKNOWN else null)
                }
                else -> null
            }
        }
    }
}

/** What the phone says beside the keys. */
object PhoneWord {
    fun size(columns: Int, rows: Int) = JSONObject().put("t", "size").put("columns", columns.coerceIn(20, 500)).put("rows", rows.coerceIn(5, 300)).toString()

    /** Whether somebody looks at the terminal. */
    fun seen(isSeen: Boolean) = JSONObject().put("t", "seen").put("seen", isSeen).toString()

    /** All bytes drawn since the start. */
    fun drawn(bytes: Long) = JSONObject().put("t", "drawn").put("bytes", bytes).toString()

    /** Gives her window on the computer this size, for everybody who looks at it. Only when the person asks for it. */
    fun fit(columns: Int, rows: Int) = JSONObject().put("t", "fit").put("columns", columns.coerceIn(40, 300)).put("rows", rows.coerceIn(10, 200)).toString()

    /** Gives the window its old size back. */
    fun fitNoMore() = JSONObject().put("t", "fit").toString()

    const val LARGEST = 65_536

    /** Keys, each message with the time when they were pressed: the computer does not type what comes too late. */
    fun keys(bytes: ByteArray, atMs: Long): List<ByteArray> = (bytes.indices step LARGEST - 8).map { from ->
        val part = bytes.copyOfRange(from, minOf(from + LARGEST - 8, bytes.size))
        ByteBuffer.allocate(8 + part.size).putLong(atMs).put(part).array()
    }
}
