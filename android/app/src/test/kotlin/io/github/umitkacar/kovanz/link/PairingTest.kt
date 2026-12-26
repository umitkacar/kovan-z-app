package io.github.umitkacar.kovanz.link

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.talk.SayResult
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Against the real kovan-app of this checkout, started for each test by src/test/host.py. Only the key store is another one here. */
@RunWith(RobolectricTestRunner::class)
class PairingTest {
    @get:Rule val folder = TemporaryFolder()

    @get:Rule val computer = TestHost()
    private val fingerprint get() = computer.fingerprint
    private val keys = SoftKeys()
    private val store by lazy { PairedStore(File(folder.root, "computer.json")) }
    private fun host(word: String) = computer.ask(word)

    private val tap get() = Tap(SystemClock.elapsedRealtime())
    private fun offer() = Offer.read(host("pair").getString("link"))
    private fun pairer(clock: () -> Long = System::currentTimeMillis) = Pairer(keys, store, every = 100.milliseconds, patience = 20.seconds, network = 500.milliseconds, clock = clock)

    /** Pairs; the person at the computer compares the six digits and says [word]. */
    private fun pair(word: String = "y", offer: Offer = offer(), clock: () -> Long = System::currentTimeMillis) = runBlocking {
        pairer(clock).pair(offer, "Test phone") { code ->
            val asked = host("ask")
            assertEquals(listOf("Test phone", code, true), listOf(asked["name"], asked["confirm"], asked["types"]))
            assertNull("nothing is kept before the answer", store.read()?.takeIf { it.key == keys.pairs.keys.last() })
            assertTrue(host(word).getBoolean("answered"))
        }
    }

    private inline fun <reified T : Throwable> failing(work: () -> Unit): T {
        try { work() } catch (e: Throwable) { if (e is T) return e; throw e }
        fail("nothing was refused")
        throw IllegalStateException()
    }

    @Test fun aPhoneIsPairedAndReadsTheAgents() {
        val paired = pair()
        assertEquals(paired, store.read())
        assertEquals(listOf("test-host", fingerprint, setOf(paired.key)), listOf(paired.name, paired.fingerprint, keys.pairs.keys))
        val devices = host("devices").getJSONArray("devices")
        assertEquals(listOf(1, paired.device, "Test phone"), listOf(devices.length(), devices.getJSONObject(0)["id"], devices.getJSONObject(0)["name"]))
        val sessions = runBlocking { Computer(paired, keys, store).agents() }
        assertEquals(listOf("demo"), sessions.map { it.name })
        assertTrue("her pane is there", sessions.single().panes.isNotEmpty())
        assertEquals("a loopback address is nothing to learn", paired, store.read())
    }

    @Test fun aNewPairingEndsTheOldOne() {
        val old = pair()
        val new = pair()
        assertEquals(new, store.read())
        assertEquals("the old key is gone", setOf(new.key), keys.pairs.keys)
        assertTrue(old.key != new.key && old.device != new.device)
    }

    @Test fun thePersonSaysNo() {
        val old = pair()
        assertEquals(NotPaired.Why.REFUSED, failing<NotPaired> { pair("n") }.why)
        assertEquals("the old pairing stays, and only its key", old to setOf(old.key), store.read() to keys.pairs.keys)
        assertNotNull(runBlocking { Computer(old, keys, store).agents() })
    }

    @Test fun aCodeCountsOnce() {
        val offer = offer()
        pair(offer = offer)
        assertEquals(NotPaired.Why.REFUSED, failing<NotPaired> { pair(offer = offer) }.why)
    }

    @Test fun anotherCertificateHearsNothing() {
        val offer = host("pair").getString("link")
        val other = offer.replace(fingerprint, "ab".repeat(32))
        assertEquals(NoAnswer.Why.WRONG_COMPUTER, failing<NoAnswer> { pair(offer = Offer.read(other)) }.why)
        assertEquals(null to emptySet<String>(), store.read() to keys.pairs.keys)
        assertNotNull("so the code is still good", pair(offer = Offer.read(offer)))
    }

    /** Each half of the check alone, with the certificate and the session of the real computer at its right address. */
    @Test fun bothHalvesAskForTheCertificate() {
        val offer = offer()
        val seen = mutableListOf<X509Certificate>()
        val sees = object : X509TrustManager {
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String?) { seen += chain }
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(sees), null) }
        val session = (tls.socketFactory.createSocket(offer.address.host, offer.address.port) as SSLSocket).use { it.startHandshake(); it.session }
        val right = Pin(offer.fingerprint)
        val own = seen.first()
        val stranger = CertificateFactory.getInstance("X.509").generateCertificate(STRANGER.byteInputStream()) as X509Certificate
        // One sign more or less at the end is another computer too.
        val nearly = Pin(offer.fingerprint.dropLast(1) + if (offer.fingerprint.last() == '0') '1' else '0')

        right.checkServerTrusted(arrayOf(own), "EC")
        assertTrue(right.verify(offer.address.host, session))

        for (chain in listOf(null, emptyArray(), arrayOf(stranger), arrayOf(stranger, own))) failing<Pin.WrongComputer> { right.checkServerTrusted(chain, "EC") }
        failing<Pin.WrongComputer> { nearly.checkServerTrusted(arrayOf(own), "EC") }
        assertFalse("the right address with another certificate", nearly.verify(offer.address.host, session))
        assertFalse("a session that shows none", right.verify(offer.address.host, tls.createSSLEngine().session))
    }

    @Test fun aWrongClockIsPutRight() {
        val late = { System.currentTimeMillis() - 600_000 }
        val paired = pair(clock = late)
        assertEquals(listOf("demo"), runBlocking { Computer(paired, keys, store, late).agents() }.map { it.name })
    }

    private fun lastSeen(device: String) = host("devices").getJSONArray("devices").let { all -> (0 until all.length()).map(all::getJSONObject) }
        .single { it.getString("id") == device }.let { if (it.isNull("last_seen_ms")) null else it.getLong("last_seen_ms") }

    /** Android 12 to 14 delete the keys when the screen lock is taken off. */
    @Test fun aPhoneThatLostItsKeyPairsAgainAsANewOne() {
        val old = pair()
        val computer = Computer(old, keys, store)
        val seen = lastSeen(old.device)
        keys.pairs.clear()
        repeat(2) { assertEquals(NoSignature.Why.LOST, failing<NoSignature> { runBlocking { computer.agents() } }.why) }
        assertNull("no pairing is left", store.read())
        assertEquals("and nothing went out with the old name", seen, lastSeen(old.device))
        val new = pair()
        assertTrue(old.device != new.device && old.key != new.key)
        assertEquals(listOf("demo"), runBlocking { Computer(new, keys, store).agents() }.map { it.name })
        assertEquals("nobody took the old one off the list", 2, host("devices").getJSONArray("devices").length())
        failing<NoSignature> { runBlocking { computer.agents() } }
        assertEquals("a late call of the old one leaves the new pairing alone", new to setOf(new.key), store.read() to keys.pairs.keys)
    }

    @Test fun aKeyThatIsOnlyNotReleasedKeepsThePairing() {
        val paired = pair()
        for (why in NoSignature.Why.entries - NoSignature.Why.LOST) {
            keys.refusal = why
            assertEquals(why, failing<NoSignature> { runBlocking { Computer(paired, keys, store).agents() } }.why)
            assertEquals(why.name, paired to setOf(paired.key), store.read() to keys.pairs.keys)
        }
        keys.refusal = null
        assertEquals(listOf("demo"), runBlocking { Computer(paired, keys, store).agents() }.map { it.name })
    }

    @Test fun aPhoneTakenOffTheListReadsNothing() {
        val paired = pair()
        host("revoke")
        assertEquals(Refusal.Kind.UNAUTHORIZED, failing<Refused> { runBlocking { Computer(paired, keys, store).agents() } }.refusal.kind)
        assertEquals("the pairing is not thrown away by itself", paired, store.read())
    }

    @Test fun theClaimWaitsForANetworkAndSaysSoOnce() {
        val closed = java.net.ServerSocket(0).use { it.localPort }
        var told = 0
        val offer = Offer.read("kovan://pair?v=1&host=127.0.0.1&port=$closed&fp=$fingerprint&code=${"a".repeat(43)}")
        assertEquals(NoAnswer.Why.NOT_SENT, failing<NoAnswer> { runBlocking { pairer().pair(offer, "p", { told++ }) { } } }.why)
        assertEquals(1 to emptySet<String>(), told to keys.pairs.keys)
    }

    @Test fun whoeverLeavesThePageKeepsNothing() = runBlocking {
        val offer = offer()
        val asked = CompletableDeferred<Unit>()
        val pairing = async(Dispatchers.IO) { pairer().pair(offer, "p") { asked.complete(Unit) } }
        asked.await()
        pairing.cancelAndJoin()
        assertEquals(null to emptySet<String>(), store.read() to keys.pairs.keys)
    }

    /** A file from elsewhere, or a damaged one: the way back to the code, never a crash. */
    @Test fun whatNoCallCanBeSignedWithIsNoPairing() {
        pair("y")
        val file = File(folder.root, "computer.json")
        val good = file.readText()
        assertNotNull(store.read())
        for ((name, value) in listOf("device" to "0123456789ABCDEF", "device" to "", "fingerprint" to "ab", "addresses" to JSONArray())) {
            file.writeText(JSONObject(good).put(name, value).toString())
            assertNull("$name $value", store.read())
        }
        // It has a size and can be opened, and only the reading fails: this way in the store has a guard of its own.
        val broken = File("/sys/class/net/lo/speed")
        assertTrue("the file of this test fails while it is read", failing<IOException> { broken.readBytes() } !is FileNotFoundException && broken.length() > 0)
        assertNull("a file that cannot be read", PairedStore(broken).read())
        file.writeText(good.dropLast(1))
        assertNull("cut", store.read())
    }

    @Test fun whoeverLeavesWhileItIsWrittenDownIsPaired() = runBlocking {
        val offer = offer()
        val asked = CompletableDeferred<Unit>()
        // Not on the threads for files, as in the app: only then the leaving is noticed on the way back from the writing.
        var ending: Throwable? = null
        val pairing = async(Dispatchers.Default) { try { pairer().pair(offer, "p") { asked.complete(Unit) } } catch (e: Throwable) { ending = e; throw e } }
        asked.await()
        fun isWriting() = Thread.getAllStackTraces().any { (thread, stack) -> thread.state == Thread.State.BLOCKED && stack.any { it.className == PairedStore::class.java.name && it.methodName == "write" } }
        synchronized(store.lock) {
            host("y")
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (!isWriting()) { assertTrue("it comes to the writing", System.nanoTime() < end); Thread.sleep(5) }
            // A thread that has written and waits at its next step can look the same for a moment; the file cannot.
            assertFalse("nothing is written while another one has the place", store.isThere)
            pairing.cancel()
        }
        pairing.join()
        assertTrue("the leaving came after the writing: $ending", ending is CancellationException)
        assertEquals("the pairing and its key stay together", setOf(store.read()?.key), keys.pairs.keys)
    }

    private fun odd(what: String) = Offer.read(host("pair").getString("link").replace(Regex("port=[0-9]+"), "port=" + host("odd $what").getInt("odd")))
    private fun calls() = host("heard").getJSONArray("heard").let { all -> (0 until all.length()).map(all::getString) }

    @Test fun anOlderKovanIsNamed() {
        assertEquals(NotPaired.Why.OLD_COMPUTER, failing<NotPaired> { pair(offer = odd("older")) }.why)
        assertEquals(listOf("/v2/pair"), calls())
    }

    @Test fun nobodySendsThePhoneElsewhere() {
        failing<io.github.umitkacar.kovanz.contract.NotTheContract> { pair(offer = odd("moved")) }
        assertEquals("the address it named was never called", listOf("/v2/pair"), calls())
    }

    @Test fun aCallThatMayHaveArrivedIsNotSentAgain() {
        assertEquals(NoAnswer.Why.LINE, failing<NoAnswer> { pair(offer = odd("gone")) }.why)
        assertEquals("exactly one claim", listOf("/v2/pair"), calls())
        assertEquals("the new key is forgotten", emptySet<String>(), keys.pairs.keys)
    }

    private fun waits(says: String) = odd("says-$says").let { runBlocking { pairer().pair(it, "Test phone") { code -> assertEquals("482913", code) } } }

    @Test fun aBrokenLineIsTriedThreeTimesMore() {
        assertEquals("the third one in a row still goes on", "0123456789abcdef", waits("xxxy").device)
        assertEquals("the claim and four questions", 5, calls().size)
        store.forget(store.read()!!.key)
        keys.pairs.clear()
        assertEquals("the fourth one ends it", NoAnswer.Why.LINE, failing<NoAnswer> { waits("xxxxy") }.why)
        assertEquals("the claim and four questions", 5, calls().size)
        assertEquals(emptySet<String>() to null, keys.pairs.keys to store.read())
    }

    @Test fun anAnswerInBetweenStartsTheCountAnew() {
        assertEquals("0123456789abcdef", waits("xxxwxxxy").device)
        assertEquals(9, calls().size)
    }

    /** The computer says "paired" once. When that is lost, the next question hears a no that nobody said. */
    @Test fun aNoAfterALostYesEndsIt() {
        assertEquals(NotPaired.Why.REFUSED, failing<NotPaired> { waits("xn") }.why)
        assertEquals("the claim and two questions", 3, calls().size)
        assertEquals(emptySet<String>() to null, keys.pairs.keys to store.read())
    }

    /** Nobody heard the calls that never left the phone, so nothing was said that could be lost. */
    @Test fun aGapInTheNetworkDoesNotEndTheWaiting() {
        val offer = odd("nap")
        var asked = 0L
        val paired = runBlocking { pairer().pair(offer, "Test phone") { asked = System.nanoTime() } }
        assertTrue("the computer was away", System.nanoTime() - asked >= TimeUnit.SECONDS.toNanos(1))
        assertEquals("0123456789abcdef" to "n".repeat(64), paired.device to paired.name)
        assertEquals(paired, store.read())
        assertEquals("the claim, and the one question that arrived", listOf("/v2/pair", "/v2/pair"), calls())
    }

    @Test fun anotherCertificateInTheMiddleEndsItAtOnce() {
        val offer = odd("stranger")
        assertEquals(NoAnswer.Why.WRONG_COMPUTER, failing<NoAnswer> { runBlocking { pairer().pair(offer, "Test phone") {} } }.why)
        assertEquals("the stranger was asked nothing", listOf("/v2/pair"), calls())
        assertEquals(emptySet<String>() to null, keys.pairs.keys to store.read())
    }

    @Test fun aRepeatedWordIsSignedAnewOnce() {
        val offer = odd("repeated")
        val answer = runBlocking { SignedLine(PinnedLine(offer.address, offer.fingerprint), offer.fingerprint, "0123456789abcdef", keys.open(keys.make())).send(Call.agents()) }
        assertEquals(Refusal.Kind.REPEATED, answer.reply.refusal!!.kind)
        assertEquals("two calls with two random words", 2 to 2, calls().size to calls().toSet().size)
    }

    /** The first one may have been carried out. "Nothing was sent" would invite the person to send it again. */
    @Test fun afterRepeatedNobodySaysThatNothingWasSent() {
        fun says(what: String, signs: Int): SayResult {
            val offer = odd(what)
            val own = keys.open(keys.make())
            var signed = 0
            val key = object : PhoneKey { override val publicKey = own.publicKey; override fun sign(text: ByteArray) = if (signed++ < signs) own.sign(text) else throw NoSignature(NoSignature.Why.FAILED) }
            val line = SignedLine(PinnedLine(offer.address, offer.fingerprint), offer.fingerprint, "0123456789abcdef", key)
            return runBlocking { ComputerWays { line.send(it).reply }.say("x", AgentId("p", "1"), UUID.randomUUID(), emptyList()) }.also { assertEquals("$what: one call arrived", 1, calls().size) }
        }
        assertEquals("the second one could not be signed", SayResult.NoAnswer, says("repeated", signs = 1))
        assertEquals("the second one found nobody", SayResult.NoAnswer, says("repeated-gone", signs = 2))
        assertEquals("a wrong time: the first one did nothing, and the second one did not go out", SayResult.NotSent, says("clock", signs = 1))
    }

    /** A second answer could reach the next question. */
    @Test fun whatWritesGoesOutOnce() {
        val agent = AgentId("p", "1")
        val id = "00000000-0000-4000-8000-000000000001"
        val writing = listOf(
            Call.claim("a".repeat(43), "x", ByteArray(65)), Call.say(agent, id, "x"), Call.answer(agent, id, "5d41402abc4b2a76", 1, tap), Call.stop(agent, id, "1"),
            Call.file(id, "x.txt", ByteArray(1)), Call.forgetFile(id), Call.give(id, "3f2a9c1e5b7d4860", "x", tap = tap), Call.drop(id), Call.forget(id),
            Call.begin(id, "3f2a9c1e5b7d4860", tap), Call.close(agent, id, "9f86d081884c7d65", tap), Call.passes(), Call.endPassing("cf0931e168b49e98"),
        )
        for (door in listOf("gone", "408", "503")) for (call in writing + Call.agents()) {
            val offer = odd(door)
            val line = PinnedLine(offer.address, offer.fingerprint)
            if (door == "gone") assertEquals(NoAnswer.Why.LINE, failing<NoAnswer> { runBlocking { line.send(call) } }.why)
            else assertEquals(door.toInt(), runBlocking { line.send(call) }.status)
            assertEquals("$door ${call.method}", listOf(call.target), calls())
        }
    }

    /** What no page of this version needs ends before a key is asked, on both lines. */
    @Test fun whatThisVersionMayNotDoIsNeitherSignedNorSent() {
        val agent = AgentId("p", "1")
        val id = "00000000-0000-4000-8000-000000000001"
        val offer = odd("older")
        var signed = 0
        val own = keys.open(keys.make())
        val key = object : PhoneKey {
            override val publicKey = own.publicKey
            override fun sign(text: ByteArray): ByteArray { signed++; return own.sign(text) }
        }
        val pinned = PinnedLine(offer.address, offer.fingerprint)
        val line = SignedLine(pinned, offer.fingerprint, "0123456789abcdef", key)
        // Every call that the app can make has its page by now, so this one is made by hand.
        val other = Call::class.java.getDeclaredConstructor(String::class.java, String::class.java, String::class.java, ByteArray::class.java, Tap::class.java).apply { isAccessible = true }
        val others = listOf("GET" to "/v2/tomorrow", "POST" to "/v2/agents", "GET" to "/v2/say", "POST" to "/v2/terminal").map { (method, path) -> other.newInstance(method, path, "", ByteArray(0), null) }
        for (call in others) {
            val name = "${call.method} ${call.path}"
            assertEquals(name, failing<NotInThisVersion> { runBlocking { line.send(call) } }.message)
            assertEquals(name, failing<NotInThisVersion> { runBlocking { pinned.send(call) } }.message)
        }
        for (call in others) {
            val name = "${call.method} ${call.path}"
            assertEquals(name, failing<NotInThisVersion> { runBlocking { line.terminal(call) } }.message)
            assertEquals(name, failing<NotInThisVersion> { pinned.open(call, emptyMap(), object : WebSocketListener() {}) }.message)
        }
        assertEquals("nothing was signed and nothing went out", 0 to emptyList<String>(), signed to calls())
        val may = listOf(
            Call.agents(), Call.talk(agent), Call.lines(agent), Call.say(agent, id, "x"), Call.say(agent, id, "x", listOf(id)), Call.answer(agent, id, "5d41402abc4b2a76", 1, tap), Call.stop(agent, id, "1"),
            Call.fileLimits(), Call.file(id, "x.txt", ByteArray(1)), Call.forgetFile(id),
            Call.check(), Call.commands(agent), Call.changes(agent), Call.change(agent, "5b1c0a9d3e7f2468"), Call.happened(), Call.happened("5b0c9e2f7a1d4c38-1c2"), Call.board(), Call.feed(), Call.projects(), Call.tasks(), Call.give(id, "3f2a9c1e5b7d4860", "x", tap = tap), Call.drop(id), Call.forget(id),
            Call.begin(id, "3f2a9c1e5b7d4860", tap), Call.close(agent, id, "9f86d081884c7d65", tap), Call.passes(), Call.endPassing("cf0931e168b49e98"),
        )
        for (call in may) runBlocking { line.send(call) }
        assertEquals("and the same line does carry what may go", may.size to may.map { it.target }, signed to calls())
    }

    @Test fun aSilentComputerDoesNotHoldThePhone() {
        val offer = odd("mute")
        val began = System.nanoTime()
        val line = PinnedLine(offer.address, offer.fingerprint, timeoutMs = 700L)
        assertEquals(NoAnswer.Why.LINE, failing<NoAnswer> { runBlocking { line.send(Call.agents()) } }.why)
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - began) < 5)
    }

    /** OkHttp alone would let five go. */
    @Test fun noCallWaitsBehindOthersThatGetNoAnswer() {
        val offer = odd("mute")
        val line = PinnedLine(offer.address, offer.fingerprint)
        val heard = runBlocking {
            val going = List(10) { launch(Dispatchers.IO) { runCatching { line.send(Call.agents()) } } }
            val began = System.nanoTime()
            while (calls().size < going.size && TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - began) < 6) delay(100.milliseconds)
            calls().size.also { going.forEach { it.cancel() } }
        }
        assertEquals("before the first of them has given up", 10, heard)
    }

    /** Through the whole of a pairing: two are here already, and the file of one cannot be read just then. Its key stays, and so does the pairing. */
    @Test fun aNewPairingTakesNoKeyOfOneThatCannotBeRead() {
        val computers = Computers(File(folder.root, "several"), ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("computers", Context.MODE_PRIVATE))
        fun one(n: Int) = PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also(computers::write)
        val (first, second) = one(1) to one(2)
        val unused = keys.make()
        val again = Computers(File(folder.root, "several"), ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("computers", Context.MODE_PRIVATE))
        val file = File(folder.root, "several/computers/${second.id}/computer.json")
        val aside = File(folder.root, "aside")
        fun pairs(offer: Offer) = runBlocking { Pairer(keys, again, every = 100.milliseconds, patience = 20.seconds).pair(offer, "Test phone") { host("ask"); host("y") } }
        val offer = offer()
        assertTrue(file.renameTo(aside) && file.mkdir())
        val third = pairs(offer)
        assertEquals("nobody can say now whose key is unused", setOf(first.key, second.key, third.key, unused), keys.pairs.keys.toSet())
        assertTrue(file.delete() && aside.renameTo(file))
        assertEquals(setOf(first, second, third), again.all().toSet())
        val anew = pairs(offer())
        assertEquals("and now somebody can", setOf(first.key, second.key, anew.key), keys.pairs.keys.toSet())
    }

    @Test fun aDamagedFileIsNoPairing() {
        val file = File(folder.root, "computer.json")
        for (text in listOf("", "{", "{}", """{"addresses":[]}""")) { file.writeText(text); assertNull(text, store.read()) }
    }

    private companion object {
        /** Made for this test; nobody has its key. */
        val STRANGER = """
            -----BEGIN CERTIFICATE-----
            MIIBiDCCAS2gAwIBAgIUcj3cLZr3BDc5PCh6POxhLaOcT00wCgYIKoZIzj0EAwIw
            GDEWMBQGA1UEAwwNc29tZWJvZHkgZWxzZTAgFw0yNjEyMjMxNDQzNTNaGA8yMTI2
            MTEyOTE0NDM1M1owGDEWMBQGA1UEAwwNc29tZWJvZHkgZWxzZTBZMBMGByqGSM49
            AgEGCCqGSM49AwEHA0IABE4MN5fglBKujIwWUU7KNtmEMPQxZJ+qXENxSWVFYDcT
            uFJ5kl394lz2/l+r3JgO5Vr41XfzhT3vS+mAGB7KFCGjUzBRMB0GA1UdDgQWBBS+
            TDbJJVCfrQAmbbg53XTm3hr0qzAfBgNVHSMEGDAWgBS+TDbJJVCfrQAmbbg53XTm
            3hr0qzAPBgNVHRMBAf8EBTADAQH/MAoGCCqGSM49BAMCA0kAMEYCIQDRbTZmOXWk
            g9eirk2i44ek+DIel5SAy0pSg64K1f7WMwIhAKSa/FPuhCAQzE3EdqFGd1ILR3cH
            MIbQt0MfI6jVMXJU
            -----END CERTIFICATE-----
        """.trimIndent()
    }
}
