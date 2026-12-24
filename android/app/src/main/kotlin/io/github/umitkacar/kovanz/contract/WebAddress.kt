package io.github.umitkacar.kovanz.contract

/**
 * The address of a page that stands in the words of an agent or in her terminal (WebAddress of the iPhone app). It opens nothing by
 * itself: the person sees all of it first, as it would be opened. [shown]: exactly what would be opened, with nothing left out.
 * [host]: whose page it is.
 */
class WebAddress private constructor(val shown: String, val host: String) {
    /** Everybody on the way can read such a page and change it. */
    val isOpenToOthers: Boolean get() = shown.startsWith("http:")

    /** An agent names it so on the computer. Opened on the phone it would lead to the phone itself. */
    val isOnTheComputer: Boolean get() = host.removeSuffix(".").let {
        it in HERE || it.endsWith(".localhost") || it.startsWith("127.") && it.all { sign -> sign == '.' || sign in '0'..'9' }
    }

    override fun equals(other: Any?) = other is WebAddress && other.shown == shown
    override fun hashCode() = shown.hashCode()
    override fun toString() = shown

    class Found(val range: IntRange, val address: WebAddress)

    companion object {
        private const val LONGEST = 2_048
        private val HERE = setOf("localhost", "[::1]", "0.0.0.0")
        private val START = Regex("https?://", RegexOption.IGNORE_CASE)
        /** Whose page, and the port. No name before an @, no sign written as %, and no letter of another alphabet that looks like ours. */
        private val AUTHORITY = Regex("(\\[[0-9A-Fa-f:.]+]|[A-Za-z0-9._-]*[A-Za-z0-9][A-Za-z0-9._-]*)(?::([0-9]{0,5}))?")

        /** Null: no page, or an address that is made to be taken for another one. `https://bank.example@other.example` leads to the second. */
        fun of(text: String): WebAddress? {
            if (text.length > LONGEST || !text.codePoints().allMatch(::belongs)) return null
            val start = START.matchAt(text, 0) ?: return null
            val authority = AUTHORITY.matchEntire(text.drop(start.value.length).takeWhile { it !in "/?#" }) ?: return null
            if (authority.groupValues[2].ifEmpty { "0" }.toInt() > 65_535) return null
            // Android looks for a browser letter by letter: HTTPS is none to it.
            return WebAddress(start.value.lowercase() + written(text.drop(start.value.length)), authority.groupValues[1].lowercase())
        }

        /** All addresses that are written out in full, with where they stand. */
        fun all(text: String): List<Found> {
            val found = mutableListOf<Found>()
            var from = 0
            while (true) {
                val start = text.indexOf("http", from, ignoreCase = true).takeIf { it >= 0 } ?: return found
                from = start + 4
                // In the middle of a word it is a part of something else.
                if (start > 0 && Character.isLetterOrDigit(text.codePointBefore(start))) continue
                var end = start
                while (end < text.length) { val sign = text.codePointAt(end); if (!belongs(sign)) break; end += Character.charCount(sign) }
                while (end > start && isPunctuation(text, start, end)) end--
                val address = of(text.substring(start, end)) ?: continue
                found += Found(start..<end, address)
                from = maxOf(from, end)
            }
        }

        /** Letters and digits of every language, and the signs that an address is made of. No sign that nobody sees is among them. */
        private fun belongs(sign: Int): Boolean = if (sign < 0x80) sign in 0x21..0x7E && sign.toChar() !in "<>\"'`{}|\\^" else
            Character.isAlphabetic(sign) || Character.getType(sign).toByte().let { it == Character.DECIMAL_DIGIT_NUMBER || it == Character.LETTER_NUMBER || it == Character.OTHER_NUMBER }

        /** The point behind a sentence is no part of the address in it, and neither is the bracket that was opened before it. */
        private fun isPunctuation(text: String, start: Int, end: Int): Boolean {
            fun count(sign: Char) = (start until end).count { text[it] == sign }
            return when (text[end - 1]) {
                '.', ',', ';', ':', '!', '?', '*', '_', '~' -> true
                ')' -> count(')') > count('(')
                ']' -> count(']') > count('[')
                else -> false
            }
        }

        /** What is not of the plain alphabet goes to a browser as numbers. So the person sees it too: a letter that only looks like ours shows itself. */
        private fun written(text: String) = buildString {
            for (byte in text.toByteArray()) if (byte >= 0) append(byte.toInt().toChar()) else append("%%%02X".format(byte.toInt() and 0xFF))
        }
    }
}
