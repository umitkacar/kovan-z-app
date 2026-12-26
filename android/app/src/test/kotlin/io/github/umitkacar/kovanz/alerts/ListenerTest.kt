package io.github.umitkacar.kovanz.alerts

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.PassedOn
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computer
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.Listener
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.Offer
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.PairedStore
import io.github.umitkacar.kovanz.link.Pairer
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.link.TestHost
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The open call of a phone that listens, at the real kovan-app and at a door with its certificate that behaves badly. */
@RunWith(RobolectricTestRunner::class)
class ListenerTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val host = TestHost()
    private val keys = SoftKeys()
    private val ears = SoftKeys()
    private val store by lazy { PairedStore(File(folder.root, "computer.json")) }
    private val paired by lazy { runBlocking { Pairer(keys, store).pair(Offer.read(host.ask("pair").getString("link")), "Test phone") { host.ask("y") } } }
    private val signed = CopyOnWriteArrayList<String>()
    private fun writesDown(key: PhoneKey) = object : PhoneKey by key { override fun sign(text: ByteArray) = key.sign(text).also { signed += String(text) } }
    private val ear by lazy { writesDown(ears.open(ears.make())) }
    private val quick = Listener.Pauses(leastMs = 5, firstMs = 20, longestMs = 80, tooOftenMs = 1_500)
    private val heard = CopyOnWriteArrayList<Boolean>()
    private val network = MutableStateFlow<Long?>(1)

    private fun door(what: String): PairedComputer = paired.copy(addresses = listOf(Address("127.0.0.1", host.ask("odd $what").getInt("odd"))))
    private fun calls() = host.ask("heard").getJSONArray("heard").let { all -> (0 until all.length()).map(all::getString) }
    private suspend fun hears(to: PairedComputer) = withTimeout(20_000) { Listener(to, { ear }, pauses = quick).listen(network) { heard += it } }
    private fun listens(to: PairedComputer) = runBlocking { hears(to) }
    private suspend fun until(isTrue: () -> Boolean) = withTimeout(20_000) { while (!isTrue()) delay(20) }

    @Test fun theRealComputerLetsItListenUntilItIsTakenAway() = runBlocking {
        val computer = Computer(paired, keys, store)
        fun entry() = host.ask("devices").getJSONArray("devices").getJSONObject(0)
        assertTrue(computer.load(Call.listenOn(ear.publicKey)).reply.listens)
        val listening = async(Dispatchers.IO) { hears(paired) }
        until { heard.isNotEmpty() }
        assertEquals("nobody waits", listOf(false), heard)
        assertTrue(entry().getJSONObject("listens").getLong("heard_ms") > 0)
        until { signed.size == 2 }
        network.value = 2
        // The first call there is answered at once, and the one behind it stays open.
        until { signed.size == 4 }
        assertEquals("the same state over another network is nothing new", listOf(false), heard)
        assertFalse(listening.isCompleted)
        host.ask("unlisten")
        listening.await()
        assertFalse(entry().has("listens"))
        assertEquals("the pairing stays", listOf("demo"), computer.agents().map { it.name })
        assertTrue(computer.load(Call.listenOn(ear.publicKey)).reply.listens)
        assertFalse(computer.load(Call.listenOff()).reply.listens)
        hears(paired)
        assertEquals("and who was never let in hears nothing", listOf(false), heard)
        computer.close()
    }

    /** The computer has taken the key, and its answer is lost on the way. */
    @Test fun aLostYesLeavesNobodyOnTheListOfTheRealComputer() = runBlocking {
        val computer = Computer(paired, keys, store)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val listening = Listening(app.getSharedPreferences("listens", Context.MODE_PRIVATE), ears, Computers(app))
        val lists = mutableListOf<Boolean>()
        val switch = AlertSwitch(paired.key, listening, this, { call ->
            computer.load(call).also {
                lists += host.ask("devices").getJSONArray("devices").getJSONObject(0).has("listens")
                if (lists.size == 1) throw NoAnswer(NoAnswer.Why.LINE)
            }
        }) {}
        switch.turn(true)
        until { !switch.isBusy }
        assertEquals("it had taken the key, and took it off again", listOf(true, false), lists)
        assertEquals(false to R.string.alerts_not_switched, switch.isOn to switch.word)
        assertTrue(ears.pairs.isEmpty())
        computer.close()
    }

    /** Two phones let this computer bring them the alerts of another one. Each of them sees both rows, and can end both. */
    @Test fun whatTheRealComputerSendsOnCanBeEndedFromEachPhone() = runBlocking {
        val computer = Computer(paired, keys, store)
        val passed = PassedAlerts(this, computer::load)
        assertEquals("nobody yet", emptyList<PassedOn>(), PassedOn.all(computer.load(Call.passes()).reply))
        Pairer(SoftKeys(), PairedStore(File(folder.root, "other.json"))).pair(Offer.read(host.ask("pair").getString("link")), "Other phone") { host.ask("y") }
        host.ask("passes")
        passed.read()
        until { passed.all.size == 2 }
        assertEquals(setOf(Triple("garden-pc", "Test phone", true), Triple("garden-pc", "Other phone", false)), passed.all.map { Triple(it.name, it.phone, it.isMine) }.toSet())
        passed.end(passed.all.first { !it.isMine })
        until { !passed.isBusy }
        assertEquals(listOf("Test phone") to null, passed.all.map { it.phone } to passed.word)
        assertEquals("the computer says the same", passed.all, PassedOn.all(computer.load(Call.passes()).reply))
        computer.close()
    }

    @Test fun eachNewStateIsHeardOnceAndTheEndOfALineIsNoState() {
        listens(door("hears-01x1u"))
        assertEquals(listOf(false, true, true), heard)
        val turns = calls().map { it.substringAfter("turn=", "") }
        assertEquals("the word of the last state goes along; after a break it asks for the state of now", listOf("", "%022d".format(1), "%022d".format(2), "", "%022d".format(4)), turns)
    }

    /** The digit stays and its name is another one: somebody new waits. */
    @Test fun somebodyNewIsHeardThoughTheDigitStays() {
        listens(door("hears-0111u"))
        assertEquals(listOf(false, true, true, true), heard)
    }

    /** When a computer was last heard is asked by the page and by the home screen, and most answers say nothing new. */
    @Test fun eachAnswerIsAnAnswerAlsoWhenItSaysNothingNew() = runBlocking {
        val computer = Computer(paired, keys, store)
        assertTrue(computer.load(Call.listenOn(ear.publicKey)).reply.listens)
        val answers = CopyOnWriteArrayList<Boolean>()
        val listening = async(Dispatchers.IO) { withTimeout(20_000) { Listener(paired, { ear }, pauses = quick, heard = { answers += it }).listen(network) { heard += it } } }
        until { answers.size == 1 }
        network.value = 2
        until { answers.size == 2 }
        assertEquals("the same state twice", listOf(false, false) to listOf(false), answers.toList() to heard.toList())
        host.ask("unlisten")
        listening.await()
        computer.close()
    }

    @Test fun eachAnswerSaysWhetherSomebodyWaits() = runBlocking {
        val answers = CopyOnWriteArrayList<Boolean>()
        withTimeout(20_000) { Listener(door("hears-01x1u"), { ear }, pauses = quick, heard = { answers += it }).listen(network) {} }
        assertEquals("a break and a refusal are no answers", listOf(false, true, true), answers.toList())
    }

    /** What the computer says about the time here is for this line alone. */
    @Test fun itsClockIsItsOwn() {
        val acts = CopyOnWriteArrayList<String>()
        val theirs = object : Keys by keys {
            override fun open(name: String) = keys.open(name).let { key -> object : PhoneKey by key { override fun sign(text: ByteArray) = key.sign(text).also { acts += String(text) } } }
        }
        val computer = Computer(paired, theirs, store)
        listens(door("hears-c0cc1u"))
        fun ahead(text: String) = text.lines()[5].toLong() - System.currentTimeMillis()
        val far = 1797800000000 - System.currentTimeMillis()
        assertEquals("a second wrong clock in a row is an end of the line and no end of the listening", listOf(false, true), heard)
        assertTrue("asked once more with the time of the computer", kotlin.math.abs(ahead(signed[1]) - far) < 60_000)
        runBlocking { computer.agents() }
        assertTrue("the key that acts knows nothing of it", kotlin.math.abs(ahead(acts.single())) < 60_000)
        computer.close()
    }

    @Test fun whoCalledTooOftenWaitsLonger() {
        val began = System.nanoTime()
        listens(door("hears-ou"))
        assertTrue((System.nanoTime() - began) / 1_000_000 >= 1_500)
        assertEquals(2, calls().size)
    }

    /** The call that waits on the old network would never be answered. */
    @Test fun anotherNetworkBringsANewCallAndNoneBringsNone() = runBlocking {
        val to = door("hears-01")
        val listening = async(Dispatchers.IO) { hears(to) }
        until { heard.size == 2 && calls().size == 3 }
        network.value = null
        delay(400)
        assertEquals(3, calls().size)
        network.value = 2
        until { calls().size == 4 }
        assertEquals("nothing new was said", listOf(false, true), heard)
        listening.cancel()
    }

    private suspend fun reaches(to: PairedComputer, silentMs: Long, reached: MutableList<Boolean>) =
        Listener(to, { ear }, pauses = Listener.Pauses(leastMs = 5, firstMs = 20, longestMs = 80, tooOftenMs = 1_500, silentMs = silentMs)).listen(network, { reached += it }) { heard += it }

    @Test fun aLineThatIsGoneIsSaidAndTheFirstAnswerTakesItBack() = runBlocking {
        val to = door("hears-0")
        val reached = CopyOnWriteArrayList<Boolean>()
        network.value = null
        val began = System.nanoTime()
        val listening = async(Dispatchers.IO) { reaches(to, 500, reached) }
        until { reached.isNotEmpty() }
        assertTrue("not at once", (System.nanoTime() - began) / 1_000_000 >= 500)
        assertEquals(listOf(false) to 0, reached to calls().size)
        network.value = 1
        until { reached.size == 2 }
        assertEquals(listOf(false, true), reached)
        until { heard.size == 1 }
        assertEquals(listOf(false), heard)
        listening.cancel()
    }

    /** Eight phones listen there already, or its KOVAN is silent: the computer is there, and nobody listens. */
    @Test fun aComputerThatRefusesIsNoLine() = runBlocking {
        val to = door("hears-" + "b".repeat(15) + "0")
        val reached = CopyOnWriteArrayList<Boolean>()
        val listening = async(Dispatchers.IO) { reaches(to, 500, reached) }
        until { reached.size == 2 }
        assertEquals("said while it refuses, and taken back by the first line that holds", listOf(false, true) to 16, reached to calls().take(16).size)
        until { heard.size == 1 }
        assertEquals(listOf(false), heard)
        listening.cancel()
    }

    @Test fun aShortBreakIsNotSaid() = runBlocking {
        val to = door("hears-0x0")
        val reached = CopyOnWriteArrayList<Boolean>()
        val listening = async(Dispatchers.IO) { reaches(to, 3_000, reached) }
        until { calls().size == 4 }
        // The fourth call is open and stays so: that is a line.
        delay(3_500)
        assertEquals(emptyList<Boolean>(), reached)
        listening.cancel()
    }

    /** Stands at a second address of the computer, takes every line and says nothing. [work] gets how many have come. */
    private suspend fun besideASilentAddress(port: Int, work: suspend (Address, () -> Int) -> Unit) {
        val lines = CopyOnWriteArrayList<AutoCloseable>()
        val there = Address("127.0.0.9", port)
        ServerSocket(port, 50, InetAddress.getByName(there.host)).use { silent ->
            thread(isDaemon = true) { try { while (true) lines += silent.accept() } catch (_: java.io.IOException) {} }
            try { work(there) { lines.size } } finally { lines.forEach { it.close() } }
        }
    }

    private suspend fun hearsOnAll(to: PairedComputer) = Listener(to, { ear }, pauses = quick, accepts = { true }).listen(network) { heard += it }

    /** The computer holds a call for minutes when all is well. A look at every address in each round would wake the phone for nothing. */
    @Test fun quietRoundsLookForNoOtherWay() = runBlocking {
        val to = door("hears-0qqqq")
        besideASilentAddress(to.addresses.single().port) { silent, knocks ->
            val listening = async(Dispatchers.IO) { hearsOnAll(to.copy(addresses = to.addresses + silent)) }
            // A slow first call may have looked around, and its search is over by then.
            until { calls().size == 3 }
            val before = knocks()
            until { calls().size == 6 }
            assertEquals("three rounds, and nothing new in them", listOf(false) to before, heard.toList() to knocks())
            listening.cancel()
        }
    }

    /** Else each quiet round would end in a look at every address again. */
    @Test fun itsPatienceIsLongerThanThatOfTheComputer() {
        val host = File(System.getProperty("kovanz.main")!!).resolve("../../../../server/kovan_app/listening.py").readText()
        val holdsMs = Regex("""^HOLD_S = ([\d.]+)""", RegexOption.MULTILINE).find(host)!!.groupValues[1].toDouble() * 1_000
        assertTrue("$holdsMs", Listener.Pauses().heldMs >= holdsMs + 5_000)
    }

    /** The first call is answered at once, so silence is a doubt there. */
    @Test fun theFirstCallStillFindsTheOtherWaySoon() = runBlocking {
        val to = door("hears-0")
        besideASilentAddress(to.addresses.single().port) { silent, _ ->
            val listening = async(Dispatchers.IO) { hearsOnAll(to.copy(addresses = listOf(silent) + to.addresses)) }
            withTimeout(8_000) { while (heard.isEmpty()) delay(20) }
            listening.cancel()
        }
    }

    @Test fun aKeyThatIsGoneEndsIt() {
        val none = ears.make().also(ears::forget)
        runBlocking { withTimeout(20_000) { Listener(paired, { ears.open(none) }, pauses = quick).listen(network) { heard += it } } }
        assertTrue(heard.isEmpty())
    }
}
