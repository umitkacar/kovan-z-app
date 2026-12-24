package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.Reply
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Where a computer can be reached. It says nothing about who answers there: that is the certificate's part. */
data class Address(val host: String, val port: Int) {
    enum class Kind { WIFI, TAILSCALE, OTHER }

    /** In a text always as plain digits, whatever language the phone speaks. */
    override fun toString() = (if (':' in host) "[$host]" else host) + ":" + port

    /** What [PinnedLine] calls. Null: no address at all, for example `1:2:3`. */
    internal fun url(target: String = "/") = "https://$this$target".toHttpUrlOrNull()

    val kind: Kind get() {
        val n = host.split('.').map { part -> part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return Kind.OTHER }
        return when {
            n.size != 4 -> Kind.OTHER
            n[0] == 100 && n[1] in 64..127 -> Kind.TAILSCALE
            n[0] == 10 || n[0] == 172 && n[1] in 16..31 || n[0] == 192 && n[1] == 168 -> Kind.WIFI
            else -> Kind.OTHER
        }
    }

    companion object {
        const val MOST = 4

        /** The addresses that the computer names for itself in a reading. */
        fun named(reply: Reply): List<Address> = all(reply.body.opt("addresses") as? JSONArray)

        internal fun all(list: JSONArray?): List<Address> = (0 until (list?.length() ?: 0)).mapNotNull { at ->
            (list!!.opt(at) as? JSONObject)?.let { Address(it.opt("host") as? String ?: return@let null, it.opt("port") as? Int ?: return@let null) }
        }
    }
}
