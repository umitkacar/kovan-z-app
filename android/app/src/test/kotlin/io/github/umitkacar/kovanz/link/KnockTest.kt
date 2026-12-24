package io.github.umitkacar.kovanz.link

import java.io.File
import java.net.ServerSocket
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Knocking at a real TLS server with a certificate that nobody vouches for, as that of the computer. */
class KnockTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: SSLServerSocket
    private lateinit var fingerprint: String
    /** Every byte that a visitor said after the line was built. */
    private val heard = CopyOnWriteArrayList<Int>()

    @Before fun begin() {
        val store = File(folder.root, "keys.p12")
        val tool = File(System.getProperty("java.home"), "bin/keytool").path
        assertEquals(0, ProcessBuilder(tool, "-genkeypair", "-alias", "computer", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=computer", "-storetype", "PKCS12", "-keystore", store.path, "-storepass", "test-only")
            .redirectErrorStream(true).redirectOutput(File(folder.root, "log")).start().waitFor())
        val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, "test-only".toCharArray()) } }
        fingerprint = MessageDigest.getInstance("SHA-256").digest(keys.getCertificate("computer").encoded).joinToString("") { "%02x".format(it) }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, "test-only".toCharArray()) }.keyManagers
        server = SSLContext.getInstance("TLS").apply { init(managers, null, null) }.serverSocketFactory.createServerSocket(0) as SSLServerSocket
        thread(isDaemon = true) {
            while (!server.isClosed) try { (server.accept() as SSLSocket).use { line -> while (true) { val byte = line.inputStream.read(); if (byte < 0) break; heard += byte } } } catch (_: Exception) {}
        }
    }
    @After fun end() = server.close()

    private fun knock(port: Int, pin: String = fingerprint, patienceMs: Long = 3_000) = runBlocking { Knock(pin).isThere(Address("127.0.0.1", port), patienceMs) }

    @Test fun thePairedComputerIsKnownAndNothingIsSaidToIt() {
        assertTrue(knock(server.localPort))
        Thread.sleep(100)
        assertEquals(emptyList<Int>(), heard.toList())
    }

    /** At another place the same address belongs to somebody else. */
    @Test fun aStrangerWithAnotherCertificateIsNot() = assertFalse(knock(server.localPort, pin = "ab".repeat(32)))

    @Test fun whereNobodyListensNobodyIs() {
        val free = ServerSocket(0).use { it.localPort }
        assertFalse(knock(free))
    }

    /** Somebody who takes the call and says nothing must not hold the phone longer than its patience. */
    @Test fun silenceEndsWithThePatience() = ServerSocket(0).use { silent ->
        val begin = System.nanoTime()
        assertFalse(knock(silent.localPort, patienceMs = 400))
        val ms = (System.nanoTime() - begin) / 1_000_000
        assertTrue("$ms", ms in 300..1_500)
    }
}
