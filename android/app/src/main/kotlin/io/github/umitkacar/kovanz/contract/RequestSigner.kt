package io.github.umitkacar.kovanz.contract

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The key of this phone. It cannot be copied, only asked to sign. */
interface PhoneKey {
    /** Uncompressed point of P-256: 65 bytes. This half goes to the computer when the phone is paired. */
    val publicKey: ByteArray

    /** ECDSA with SHA-256 over [text], in DER. Throws [NoSignature], and then nothing is sent. */
    fun sign(text: ByteArray): ByteArray
}

/** The keys of this phone, by name. Each of these throws [NoSignature] when the phone cannot do it. */
interface Keys {
    fun make(): String
    fun open(name: String): PhoneKey
    fun forget(name: String)
    fun forgetAllBut(names: Set<String>)
}

/**
 * Signs every call of contract version 2 (docs/contract-v2.md). The signature covers which computer, what, when and with
 * which body, so a copied call works neither elsewhere nor later nor twice.
 *
 * [device] is null only for the claim: the phone is not on the computer's list yet.
 */
class RequestSigner(
    private val device: String?,
    private val fingerprint: String,
    private val key: PhoneKey,
    private val now: () -> Long = System::currentTimeMillis,
    private val word: () -> ByteArray = { ByteArray(16).also(SecureRandom()::nextBytes) },
) {
    init { check(device, fingerprint) }

    /** The headers for this very call. Each call needs its own: the computer takes a random word only once. */
    fun headers(call: Call): Map<String, String> {
        val time = now().toString()
        val word = base64url(word().also { check(it.size == 16) { "a random word has 16 bytes" } })
        val signature = key.sign(text(fingerprint, call, time, word).toByteArray())
        return buildMap {
            device?.let { put("Kovan-Device", it) }
            put("Kovan-Time", time)
            put("Kovan-Nonce", word)
            put("Kovan-Signature", base64url(signature))
            if (call.isFile) put("Kovan-Body", sha256(call.body))
        }
    }

    companion object {
        private val FINGERPRINT = Regex("[0-9a-f]{64}")

        /** Both stand in every signed call. */
        fun check(device: String?, fingerprint: String) {
            require(FINGERPRINT.matches(fingerprint)) { "not a fingerprint" }
            require(device == null || Reply.DEVICE.matches(device)) { "device" }
        }

        /** Eight lines, a line end between two and none at the end. Path and query stand as they go over the wire. */
        fun text(fingerprint: String, call: Call, time: String, word: String): String =
            listOf("kovan-app-v2", fingerprint, call.method, call.path, call.query, time, word, sha256(call.body)).joinToString("\n")

        private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
    }
}

internal fun base64url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
