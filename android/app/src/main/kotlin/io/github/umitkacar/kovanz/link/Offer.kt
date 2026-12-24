package io.github.umitkacar.kovanz.link

import java.io.ByteArrayOutputStream
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** The link that `kovan-app pair` shows as a QR code: `kovan://pair?v=1&host=H&port=P&fp=F&code=C&name=N`. */
class Offer private constructor(val address: Address, val fingerprint: String, val code: String, val name: String?) {
    /** Without the code: it is a secret until it is used. */
    override fun toString() = "$address"

    enum class Fault { NOT_A_LINK, VERSION, HOST, PORT, FINGERPRINT, CODE }
    class Invalid(val fault: Fault) : Exception(fault.name)

    companion object {
        private val LINK = Regex("kovan:(?://)?pair/?\\?([^#]*)(?:#.*)?", RegexOption.IGNORE_CASE)
        private val FINGERPRINT = Regex("[0-9a-f]{64}")
        private val CODE = Regex("[A-Za-z0-9_-]{43}")
        private val HOST = Regex("[A-Za-z0-9.:-]{1,253}")
        private val PORT = Regex("[0-9]{1,5}")

        /** Nothing in a link is believed that fails a check. */
        fun read(text: String): Offer {
            val query = LINK.matchEntire(text.trim())?.groupValues?.get(1) ?: throw Invalid(Fault.NOT_A_LINK)
            val said = HashMap<String, String>()
            for (item in query.split('&')) {
                val name = decoded(item.substringBefore('='))
                // The same name twice has two meanings: none of them counts.
                if (said.put(name, decoded(item.substringAfter('=', ""))) != null) throw Invalid(Fault.NOT_A_LINK)
            }
            if (said["v"] != "1") throw Invalid(Fault.VERSION)
            val host = said["host"]?.takeIf(::isHost) ?: throw Invalid(Fault.HOST)
            val port = said["port"]?.takeIf(PORT::matches)?.toInt()?.takeIf { it in 1..65535 } ?: throw Invalid(Fault.PORT)
            val fingerprint = said["fp"]?.takeIf(FINGERPRINT::matches) ?: throw Invalid(Fault.FINGERPRINT)
            val code = said["code"]?.takeIf(CODE::matches) ?: throw Invalid(Fault.CODE)
            // The last word has the parser that is asked when the phone calls there.
            val address = Address(host, port).also { if (it.url() == null) throw Invalid(Fault.HOST) }
            return Offer(address, fingerprint, code, said["name"]?.atMost(64)?.ifEmpty { null })
        }

        /** The same five fields from a computer that introduces another one, read as strictly. Null: no offer. An address outside the home and the tailnet is none: nobody has seen it on a screen. */
        fun introduced(body: JSONObject): Offer? {
            val address = Address(body.opt("host") as? String ?: return null, body.opt("port") as? Int ?: return null)
            val (fingerprint, code) = (body.opt("fingerprint") as? String ?: return null) to (body.opt("code") as? String ?: return null)
            if (address.kind == Address.Kind.OTHER || address.port !in 1..65535 || !FINGERPRINT.matches(fingerprint) || !CODE.matches(code)) return null
            return Offer(address, fingerprint, code, (body.opt("name") as? String)?.atMost(64)?.ifEmpty { null })
        }

        /** A name, an IPv4 or an IPv6 address: no port, no path, no user. */
        private fun isHost(host: String) = HOST.matches(host) &&
            if (':' in host) host.count { it == ':' } >= 2 else host.first() !in "-." && ".." !in host

        /** A letter outside the first plane stays whole. */
        internal fun String.atMost(letters: Int) = if (codePointCount(0, length) <= letters) this else substring(0, offsetByCodePoints(0, letters))

        private fun decoded(text: String): String {
            val bytes = ByteArrayOutputStream()
            var at = 0
            while (at < text.length) {
                if (text[at] == '%') {
                    val digits = text.drop(at + 1).take(2)
                    if (digits.length < 2 || digits.any { Character.digit(it, 16) < 0 || it > 'f' }) throw Invalid(Fault.NOT_A_LINK)
                    bytes.write(digits.toInt(16))
                    at += 3
                } else {
                    val sign = text.codePointAt(at)
                    bytes.write(String(Character.toChars(sign)).toByteArray())
                    at += Character.charCount(sign)
                }
            }
            return try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString() }
            catch (_: CharacterCodingException) { throw Invalid(Fault.NOT_A_LINK) }
        }
    }
}
