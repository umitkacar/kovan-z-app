package io.github.umitkacar.kovanz.contract

import org.json.JSONArray
import org.json.JSONObject

/** One computer whose alerts the open one sends on (PassedOn of the iPhone app). Every paired phone may read the list and end a row of it. */
data class PassedOn(val id: String, /** The computer whose alerts they are. */ val name: String, /** The phone that they wake. */ val phone: String, val isMine: Boolean, /** The certificate of that computer. Empty: it was not said. */ val fingerprint: String = "") {
    /** What it is called beside [all]: where another computer has the same name, the beginning of its certificate stands behind it, as in the list of the computers. */
    fun nameBeside(all: List<PassedOn>): String =
        if (fingerprint.isNotEmpty() && all.any { it.name.equals(name, ignoreCase = true) && it.fingerprint != fingerprint }) "$name · ${fingerprint.take(8)}" else name

    companion object {
        private val ROW = Regex("[0-9a-f]{16}")
        private val CERTIFICATE = Regex("[0-9a-f]{64}")

        /** The answer to `GET /v2/pass`. One that this app cannot read hides none of the others. */
        fun all(reply: Reply): List<PassedOn> {
            val all = reply.good().opt("passes_for") as? JSONArray ?: throw NotTheContract("passes_for")
            return (0 until all.length()).mapNotNull { one(all.opt(it) as? JSONObject) }.distinctBy { it.id }
        }

        private fun one(one: JSONObject?): PassedOn? {
            val id = one?.text("id")?.takeIf(ROW::matches) ?: return null
            // Without the word whose it is, nobody could say what an end of it takes away.
            val isMine = one.opt("mine") as? Boolean ?: return null
            return PassedOn(id, TalkText.seen(one.text("name")), TalkText.seen(one.text("phone")), isMine, one.text("for")?.takeIf(CERTIFICATE::matches).orEmpty())
        }
    }
}
