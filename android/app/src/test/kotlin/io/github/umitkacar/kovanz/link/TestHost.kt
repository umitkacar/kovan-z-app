package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.uncompressed
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.rules.ExternalResource

/** The real kovan-app of this checkout, started for each test by src/test/host.py, and the person at that computer. */
class TestHost : ExternalResource() {
    private lateinit var process: Process
    private val lines = LinkedBlockingQueue<String>()
    var fingerprint = ""; private set

    override fun before() {
        val kovan = System.getProperty("kovanz.kovan")
        assumeTrue("needs KOVAN_BIN, the path of a real kovan", kovan != null)
        process = ProcessBuilder("python3", System.getProperty("kovanz.host"), kovan).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        thread(isDaemon = true) { process.inputStream.bufferedReader().forEachLine { if (it.startsWith("@")) lines.add(it.drop(1)) } }
        fingerprint = heard().getString("fingerprint")
    }

    override fun after() {
        if (!::process.isInitialized) return
        process.outputStream.close()
        assertTrue("the host cleans up and ends", process.waitFor(30, TimeUnit.SECONDS))
    }

    private fun heard() = JSONObject(lines.poll(40, TimeUnit.SECONDS) ?: throw AssertionError("the host says nothing"))

    /** One of the words of host.py, and what it answers. */
    fun ask(word: String): JSONObject { process.outputStream.run { write("$word\n".toByteArray()); flush() }; return heard() }
}

/** Keys as the phone's, but in the memory of the test: a computer has no key store of Android. */
class SoftKeys : Keys {
    val pairs = LinkedHashMap<String, KeyPair>()
    var refusal: NoSignature.Why? = null
    /** So many of the next signatures are good ones, but of something else. The computer says "unauthorized" to them. */
    @Volatile var wrong = 0
    /** How many calls were signed. */
    @Volatile var signed = 0
    /** Runs when the new pairing is written down and the keys of the old ones are about to go. */
    var onWritten: () -> Unit = {}
    override fun make() = UUID.randomUUID().toString().also { name ->
        pairs[name] = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }
    override fun open(name: String) = (pairs[name] ?: throw NoSignature(NoSignature.Why.LOST)).let { pair ->
        object : PhoneKey {
            override val publicKey = uncompressed((pair.public as ECPublicKey).w)
            override fun sign(text: ByteArray): ByteArray = refusal?.let { throw NoSignature(it) } ?: Signature.getInstance("SHA256withECDSA").run { signed++; initSign(pair.private); update(if (wrong > 0) { wrong--; text + 0 } else text); sign() }
        }
    }
    override fun forget(name: String) { pairs.remove(name) }
    override fun forgetAllBut(names: Set<String>) { onWritten(); pairs.keys.retainAll(names) }
}
