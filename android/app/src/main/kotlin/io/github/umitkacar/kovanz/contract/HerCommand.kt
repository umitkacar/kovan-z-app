package io.github.umitkacar.kovanz.contract

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import org.json.JSONArray
import org.json.JSONObject

/** One command that the person can write to her with a "/" in front (HerCommand of the iPhone app). [about] is its author's sentence: a claim, not a promise. */
data class HerCommand(
    val name: String,
    val about: String,
    /** What may stand behind the name, as "[version]". */ val hint: String?,
    val origin: Origin,
) {
    /** In the order in which they are shown. */
    enum class Origin {
        /** It came with the folder in which she works. Whoever wrote the project wrote it. */
        PROJECT,
        OWNER,
        /** With a plugin or with Claude Code. Also whatever a computer of tomorrow names. */
        OTHER,
    }

    companion object {
        internal const val MOST = 300
        private const val LONGEST_NAME = 100

        /** The answer to `GET /v2/commands`. One that this app cannot read hides none of the others. */
        fun all(reply: Reply): List<HerCommand> {
            val all = reply.data.opt("commands") as? JSONArray ?: throw NotTheContract("commands")
            return (0 until all.length()).mapNotNull { one(all.opt(it) as? JSONObject) }.distinctBy { it.name }.take(MOST)
        }

        private fun one(one: JSONObject?): HerCommand? {
            val name = one?.text("name") ?: return null
            // It goes into the field as it is, so it is looked at here as well.
            if (!isName(name)) return null
            return HerCommand(name, words(one, "about", 200), words(one, "hint", 80).ifEmpty { null }, word<Origin>(one.text("of")) ?: Origin.OTHER)
        }

        private fun words(one: JSONObject, name: String, most: Int) = TalkText.seen(one.text(name)).let { if (it.codePointCount(0, it.length) <= most) it else it.substring(0, it.offsetByCodePoints(0, most)) }

        internal fun isName(text: String) = text.codePointCount(0, text.length) in 1..LONGEST_NAME && text.codePoints().allMatch { isOfAName(it) }

        private fun isOfAName(sign: Int) = !TalkText.isUnsafe(sign) &&
            (UCharacter.hasBinaryProperty(sign, UProperty.ALPHABETIC) || UCharacter.getIntPropertyValue(sign, UProperty.NUMERIC_TYPE) != UCharacter.NumericType.NONE || (sign < 128 && sign.toChar() in "-_:."))
    }
}
