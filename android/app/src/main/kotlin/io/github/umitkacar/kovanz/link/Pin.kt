package io.github.umitkacar.kovanz.link

import android.annotation.SuppressLint
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.X509TrustManager

/**
 * One certificate, known by the SHA-256 of all its bytes. It is asked twice: while the line is built, and again on the line
 * itself, for the case that a session goes on without its certificate being shown. What an authority says about it, and
 * which name or address stands in it, is not asked.
 */
@SuppressLint("CustomX509TrustManager")
internal class Pin(private val fingerprint: String) : X509TrustManager, HostnameVerifier {
    class WrongComputer : CertificateException()

    /** Only the first one counts: with it the computer has signed. Whatever else it sends along proves nothing. */
    override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) { if (!isIt(chain?.firstOrNull())) throw WrongComputer() }
    override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = throw CertificateException()
    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()

    override fun verify(host: String?, session: SSLSession): Boolean = try { isIt(session.peerCertificates.firstOrNull()) } catch (_: SSLPeerUnverifiedException) { false }

    private fun isIt(certificate: Certificate?) = certificate != null &&
        MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(certificate.encoded), fingerprint.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
}
