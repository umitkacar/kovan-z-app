package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.RequestSigner
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.terminal.TerminalEnd
import java.io.File
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Against the server of the iPhone's tests: real TLS, a real WebSocket, and each signature checked with openssl. The pin says what it does. */
@RunWith(RobolectricTestRunner::class)
class TerminalLineTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: Process
    private lateinit var address: Address
    private var fingerprint = ""
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val key = object : PhoneKey {
        override val publicKey = ByteArray(65)
        override fun sign(text: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(text); sign() }
    }
    private val device = "0123456789abcdef"
    private val wide = LineEvent.Word(TerminalWord.Open(120, 40, fits = false)).toString()

    private fun file(name: String) = File(folder.root, name)
    private fun run(vararg words: String) = assertEquals(words[1], 0, ProcessBuilder(*words).redirectErrorStream(true).redirectOutput(file("openssl.log")).start().waitFor())

    @Before fun start() {
        run("openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt", "ec_param_enc:named_curve", "-nodes", "-days", "1",
            "-subj", "/CN=kovan-test", "-keyout", file("key.pem").path, "-out", file("cert.pem").path)
        val certificate = file("cert.pem").inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
        file("phone.pem").writeText("-----BEGIN PUBLIC KEY-----\n${Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.public.encoded)}\n-----END PUBLIC KEY-----\n")
        val script = File(System.getProperty("kovanz.contract")!!).resolve("../../../ios/KovanKit/Tests/KovanKitTests/Fixtures/terminal_server.py").canonicalFile
        server = ProcessBuilder("python3", "-I", script.path, file("cert.pem").path, file("key.pem").path, file("port").path, file("phone.pem").path, fingerprint, device)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!file("port").exists() && System.nanoTime() < end) Thread.sleep(20)
        address = Address("127.0.0.1", file("port").readText().trim().toInt())
    }

    @After fun stop() {
        if (::server.isInitialized) server.destroy()
    }

    private fun millis() = System.nanoTime() / 1_000_000

    private fun line(what: String, listed: Boolean? = false, lifeMs: Long = 7_000, fingerprint: String = this.fingerprint, asShell: Boolean = false,
        over: PinnedLine = PinnedLine(address, fingerprint, lifeMs = lifeMs)): TerminalLine {
        val call = Call.terminal(AgentId(what, "7.1"), asShell)
        val began = millis()
        val headers = RequestSigner(device, fingerprint, key).headers(call)
        return TerminalLine(headers.getValue("Kovan-Time").toLong() - began, ::millis, { listed }) { over.open(call, headers, it) }
    }

    private fun text(event: LineEvent) = if (event is LineEvent.Bytes) String(event.bytes) else event.toString()
    /** All that comes until the line ends; [on] hears how many there are. */
    private suspend fun all(line: TerminalLine, on: suspend (Int) -> Unit = {}): List<String> = withTimeout(20.seconds) {
        buildList { for (event in line.events) { add(text(event)); on(size) } }
    }
    private fun over(end: TerminalEnd) = LineEvent.Over(end).toString()

    @Test fun wordsAndBytesComeInTheirOrder() = runBlocking {
        assertEquals("half a size, a size of nothing, no JSON and a word of tomorrow are left out",
            listOf(wide, LineEvent.Word(TerminalWord.Pane(200, 50)).toString(), "wide", LineEvent.Word(TerminalWord.Pane(90, 20)).toString(), over(TerminalEnd.AgentEnded)), all(line("sizes")))
    }

    @Test fun whatIsSaidAndTypedArrives() = runBlocking {
        val line = line("echo", asShell = true)
        val seen = all(line) { count ->
            if (count == 2) {
                assertTrue(line.type(byteArrayOf(0x1B, 0x5B, 0x41, 0x00, -1), millis()))
                assertTrue(line.type(ByteArray(0), millis()))
                assertTrue(line.say(PhoneWord.seen(false)))
                assertTrue(line.say(PhoneWord.drawn(123_456)))
            }
            if (count == 5) line.close()
        }
        assertEquals("""{"pin": "echo", "process": "7.1", "shell": "1"}""", seen[1])
        assertTrue(seen[2], seen[2].startsWith("keys 5 "))
        assertTrue(seen[3], seen[3].startsWith("text {") && "\"seen\":false" in seen[3])
        assertTrue(seen[4], "123456" in seen[4])
        assertEquals("a line that the phone closes needs no last word", 5, seen.size)
    }

    @Test fun aLongPasteGoesInPiecesAndNothingComesBetween() = runBlocking {
        val line = line("echo")
        val seen = all(line) { count ->
            if (count == 2) {
                val paste = async { line.type(ByteArray(2 * (PhoneWord.LARGEST - 8) + 1) { 'a'.code.toByte() }, millis()) }
                delay(1.milliseconds)
                line.type("b".toByteArray(), millis())
                assertTrue(paste.await())
            }
            if (count == 6) line.close()
        }
        val start = "a".repeat(64)
        assertEquals(listOf("keys 65528 $start", "keys 65528 $start", "keys 1 a", "keys 1 b"), seen.drop(2))
    }

    @Test fun aKeyIsAsOldAsItsPress() = runBlocking {
        val line = line("echo")
        val seen = all(line) { count ->
            if (count == 2) {
                line.type("a".toByteArray(), millis() - 1_000)
                line.type("b".toByteArray(), millis() - 3_000)
                line.type("c".toByteArray(), millis() + 60_000)
            }
            if (count == 5) line.close()
        }
        assertEquals(listOf("keys 1 a", "late 1 b", "keys 1 c"), seen.drop(2))
    }

    @Test fun eachEndKeepsItsReason() = runBlocking {
        assertEquals(listOf(wide, "last line", over(TerminalEnd.AgentEnded)), all(line("ended")))
        assertEquals(listOf(over(TerminalEnd.Refused(Refusal.Why.SPLIT))), all(line("refused")))
        assertEquals("a computer without a terminal", listOf(over(TerminalEnd.Refused(Refusal.Why.OLD_CORE))), all(line("old")))
        // The last bytes before a broken line may be lost with it.
        assertEquals(listOf(wide, over(TerminalEnd.Lost)), all(line("drop")) - "half")
    }

    @Test fun onlyTheComputerSaysThatAPhoneIsOffItsList() = runBlocking {
        for ((listed, end) in listOf(false to TerminalEnd.TakenOff, true to TerminalEnd.Lost, null to TerminalEnd.Lost))
            assertEquals("$listed", listOf(over(end)), all(line("stranger", listed)))
    }

    /** After a no the computer hangs up. The next line has to be a new one, and not the one that was left over. */
    @Test fun aRefusedLineIsNotUsedAgain() = runBlocking {
        val pinned = PinnedLine(address, fingerprint)
        repeat(5) {
            assertEquals(listOf(over(TerminalEnd.Lost)), all(line("hangs-up", listed = true, over = pinned)))
            val next = line("echo", over = pinned)
            assertEquals(wide, withTimeout(20.seconds) { text(next.events.receive()) })
            next.close()
        }
    }

    @Test fun anotherComputerIsToldNothing() = runBlocking {
        assertEquals(listOf(over(TerminalEnd.Lost)), all(line("echo", fingerprint = "0".repeat(64))))
    }

    @Test fun aLineThatDiesQuietlyIsNoticed() = runBlocking {
        val began = millis()
        assertEquals(listOf(over(TerminalEnd.Lost)), all(line("silent", lifeMs = 300)))
        // The server holds the line open for two minutes: only the rule can end it this early.
        assertTrue(millis() - began < 10_000)
    }

    @Test fun aQuietTerminalStaysWhileTheComputerAnswers() = runBlocking {
        val line = line("echo", lifeMs = 300)
        val seen = all(line) { count ->
            if (count == 2) { delay(3.seconds); assertTrue(line.type("x".toByteArray(), millis())) }
            if (count == 3) line.close()
        }
        assertEquals("keys 1 x", seen.last())
    }

    /** What waits is not handed over, and when the line closes it is lost: no key arrives behind the person's back. */
    @Test fun whatCannotLeaveIsNotHandedOver() = runBlocking {
        val line = line("stall")
        assertEquals(wide, text(line.events.receive()))
        val large = async { line.type(ByteArray(32 * 1024 * 1024), millis()) }
        delay(500.milliseconds)
        val key = async { line.type("y".toByteArray(), millis()) }
        delay(1.seconds)
        assertTrue("both wait", large.isActive && key.isActive)
        line.close()
        assertFalse(withTimeout(2.seconds) { large.await() })
        assertFalse(withTimeout(2.seconds) { key.await() })
        assertFalse("and nothing goes afterwards", line.say(PhoneWord.seen(true)))
    }
}

/** Against the real kovan-app of this checkout. */
@RunWith(RobolectricTestRunner::class)
class TerminalOfARealComputerTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val host = TestHost()
    private val keys = SoftKeys()
    private val store by lazy { PairedStore(File(folder.root, "computer.json")) }

    private fun pair() = runBlocking { Pairer(keys, store).pair(Offer.read(host.ask("pair").getString("link")), "Test phone") { host.ask("y") } }
    private suspend fun first(line: TerminalLink) = withTimeout(20.seconds) { line.events.receive() }
    private suspend fun last(line: TerminalLink): LineEvent = withTimeout(20.seconds) { var event = first(line); while (event !is LineEvent.Over) event = line.events.receive(); event }

    @Test fun aShellIsOpenedAndTypedInto() = runBlocking {
        val computer = Computer(pair(), keys, store)
        val agent = computer.agents().single().panes.first().reach!!.agent!!
        val line = computer.terminal(Call.terminal(agent))
        val open = (first(line) as LineEvent.Word).word as TerminalWord.Open
        assertTrue("${open.columns} x ${open.rows}", open.columns > 0 && open.rows > 0)
        val seen = StringBuilder()
        withTimeout(20.seconds) {
            var isTyped = false
            while ("49" !in seen) {
                (line.events.receive() as? LineEvent.Bytes)?.let { seen.append(String(it.bytes)) }
                if (!isTyped && seen.isNotEmpty()) { isTyped = true; assertTrue(line.type("echo $((7*7))\r".toByteArray(), android.os.SystemClock.elapsedRealtime())) }
            }
        }
        line.close()
    }

    @Test fun aPhoneThatIsTakenOffHearsIt() = runBlocking {
        val computer = Computer(pair(), keys, store)
        val agent = computer.agents().single().panes.first().reach!!.agent!!
        host.ask("revoke")
        assertEquals(LineEvent.Over(TerminalEnd.TakenOff), last(computer.terminal(Call.terminal(agent))))
    }

    /** The first line ends as a broken one, and the question whether the phone is listed has set the clock right. */
    @Test fun aWrongClockCostsOneTry() = runBlocking {
        val paired = pair()
        val agent = Computer(paired, keys, store).agents().single().panes.first().reach!!.agent!!
        val computer = Computer(paired, keys, store, clock = { System.currentTimeMillis() + 3_600_000 })
        assertEquals(LineEvent.Over(TerminalEnd.Lost), last(computer.terminal(Call.terminal(agent))))
        val second = computer.terminal(Call.terminal(agent))
        val word = first(second)
        assertTrue("$word", word is LineEvent.Word)
        second.close()
    }
}
