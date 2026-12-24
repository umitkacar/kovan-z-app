package io.github.umitkacar.kovanz.contract

import org.json.JSONArray
import org.json.JSONObject

/** A word that reads as something else than it is: with two letters of another alphabet, or a sign that only looks like a slash. */
data class LookAlike(
    /** As it is really written. */ val written: String,
    /** Those of its letters that are not what they seem. */ val letters: String,
    val script: Script,
    /** What a person reads there. */ val reads: String,
) {
    enum class Script { CYRILLIC, GREEK, ARMENIAN, CHEROKEE, OTHER }
}

/** All of one text. A warning is never lost: one that this app cannot read hides neither the others nor the text, and still says that there is something. */
data class LookAlikes(val known: List<LookAlike>, val hasUnreadable: Boolean) {
    val isEmpty: Boolean get() = known.isEmpty() && !hasUnreadable

    companion object {
        val NONE = LookAlikes(emptyList(), false)

        /** A computer of before does not send it: then there is nothing to say. */
        fun of(data: JSONObject): LookAlikes {
            val all = (data.present("look_alikes") ?: return NONE) as? JSONArray ?: return LookAlikes(emptyList(), true)
            val read = List(all.length()) { one(all.opt(it) as? JSONObject) }
            return LookAlikes(read.filterNotNull(), null in read)
        }

        private fun one(one: JSONObject?): LookAlike? {
            fun word(name: String) = one?.text(name)?.let(TalkText::cleanLine)
            return LookAlike(
                word("word") ?: return null, word("letters") ?: return null,
                (word("script") ?: return null).let { script -> LookAlike.Script.entries.firstOrNull { it.name.equals(script, ignoreCase = true) } ?: LookAlike.Script.OTHER },
                word("reads") ?: return null,
            )
        }
    }
}
