package io.github.umitkacar.kovanz.link

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether the paired computer stands at an address. It shows its certificate while the line is built, and then the phone hangs up: no
 * call, no signature and no word goes out, so whoever else stands there learns nothing but that somebody knocked.
 */
class Knock(fingerprint: String) {
    private val sockets = SSLContext.getInstance("TLS").apply { init(null, arrayOf(Pin(fingerprint)), null) }.socketFactory

    suspend fun isThere(address: Address, patienceMs: Long): Boolean = coroutineScope {
        val line = Socket()
        val asked = async(Dispatchers.IO) {
            try {
                line.connect(InetSocketAddress(address.host, address.port), patienceMs.toInt())
                line.soTimeout = patienceMs.toInt()
                (sockets.createSocket(line, address.host, address.port, true) as SSLSocket).use { it.startHandshake() }
                true
            } catch (_: IOException) { false }
        }
        // Closing it is what ends a thread that waits on the line.
        try { withTimeoutOrNull(patienceMs) { asked.await() } ?: false } finally { line.close() }
    }
}
