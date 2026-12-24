package io.github.umitkacar.kovanz.contract

import org.json.JSONException
import org.json.JSONObject

/** All that a phone hears that listens: whether [somebody] waits, and the name of that state. [turn] is compared and nothing else. */
data class Waits(val turn: String, val somebody: Boolean) {
    companion object {
        private val TURN = Regex("[A-Za-z0-9_-]{22}")

        /** The one answer of the contract without a version in it: it is as long in one state as in the other. */
        fun of(bytes: ByteArray): Waits {
            val body = try { JSONObject(String(bytes)) } catch (_: JSONException) { throw NotTheContract("JSON") }
            val turn = body.needText("turn").also { if (!TURN.matches(it)) throw NotTheContract("turn") }
            return Waits(turn, when (body.needNumber("waits")) { 0L -> false; 1L -> true; else -> throw NotTheContract("waits") })
        }
    }
}
