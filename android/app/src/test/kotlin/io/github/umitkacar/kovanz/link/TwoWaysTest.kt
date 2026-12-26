package io.github.umitkacar.kovanz.link

import android.os.SystemClock
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.ComputerCheck
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.TooLate
import io.github.umitkacar.kovanz.terminal.TerminalEnd
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

/** The real kovan-app of this checkout, and a phone that knows a second address of it. Here both are of this machine itself. */
@RunWith(RobolectricTestRunner::class)
class TwoWaysTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val host = TestHost()
    private val keys = SoftKeys()
    private val store by lazy { PairedStore(File(folder.root, "computer.json")) }
    private val paired by lazy { runBlocking { Pairer(keys, store).pair(Offer.read(host.ask("pair").getString("link")), "Test phone") { host.ask("y") } } }
    private val good get() = paired.addresses.first()
    private val other get() = Address("127.0.0.9", good.port)
    /** The phone was paired at [other], and [good] is what the computer has named since. */
    private val computer by lazy { Computer(paired.copy(addresses = listOf(other, good)), keys, store, accepts = { true }) }
    private val open = CopyOnWriteArrayList<AutoCloseable>()

    @After fun end() { computer.close(); open.forEach { runCatching { it.close() } } }

    /** Stands at [at] and passes everything on, until it falls silent: then it takes every line and says nothing, as a net that has gone. */
    private inner class Passage(at: Address = other, @Volatile var isSilent: Boolean = false) : AutoCloseable {
        private val door = ServerSocket(at.port, 50, InetAddress.getByName(at.host)).also { open += it }
        init {
            thread(isDaemon = true) {
                while (!door.isClosed) try {
                    val phone = door.accept().also { open += it }
                    if (isSilent) continue
                    val there = Socket(good.host, good.port).also { open += it }
                    pass(phone, there); pass(there, phone)
                } catch (_: java.io.IOException) {}
            }
        }
        private fun pass(from: Socket, to: Socket) = thread(isDaemon = true) {
            val bytes = ByteArray(8192)
            try {
                while (true) {
                    val n = from.getInputStream().read(bytes)
                    if (isSilent) continue
                    if (n < 0) { to.close(); break }
                    to.getOutputStream().run { write(bytes, 0, n); flush() }
                }
            } catch (_: java.io.IOException) {}
        }
        override fun close() = door.close()
    }

    private fun ms(work: suspend () -> Unit): Long { val begin = System.nanoTime(); runBlocking { work() }; return (System.nanoTime() - begin) / 1_000_000 }

    @Test fun whereNobodyIsAnyMoreTheHiveComesOverTheOtherAddress() = runBlocking {
        assertEquals("before the first call it is that of the pairing", other, computer.way.value)
        assertEquals(listOf("demo"), computer.agents().map { it.name })
        assertEquals(good, computer.way.value)
    }

    @Test fun whereNobodySaysAnythingTheHiveComesSoon() {
        Passage().isSilent = true
        val time = ms { assertEquals(listOf("demo"), computer.agents().map { it.name }) }
        assertEquals(good, computer.way.value)
        assertTrue("$time", time < 5_000)
    }

    /** What may do something is not said a second time by the line. The next call finds the other way ready. */
    @Test fun aMessageIsNotSaidAgainByTheLine() = runBlocking {
        Passage().isSilent = true
        val say = Call.say(AgentId("1.2.3", "70.99"), UUID.randomUUID().toString(), "Good morning")
        val end = runCatching { withTimeout(8.seconds) { computer.ask(say) } }.exceptionOrNull()
        assertEquals("$end", NoAnswer.Why.LINE, (end as? NoAnswer)?.why)
        assertEquals(good, computer.way.value)
        assertTrue("this one is heard", computer.ask(say).refusal != null)
    }

    /** The first address is dead, and the call has not left the phone: it would go once more, over the other one. */
    @Test fun anOldTapDoesNotGoOverTheOtherAddress() = runBlocking {
        lateinit var phone: Computer
        var found = 0L
        // The path of each call that was signed, in their order.
        val signed = CopyOnWriteArrayList<String>()
        val heard = object : Keys by keys {
            override fun open(name: String): PhoneKey = keys.open(name).let { own -> object : PhoneKey by own { override fun sign(text: ByteArray): ByteArray { signed += String(text).lines()[3]; return own.sign(text) } } }
        }
        phone = Computer(paired.copy(addresses = listOf(other, good)), heard, store, accepts = { true }, ticks = { if (phone.way.value == good) found else 0 })
        open += AutoCloseable { phone.close() }
        found = 30_000
        assertTrue(runCatching { phone.ask(Call.begin(UUID.randomUUID().toString(), "3f2a9c1e5b7d4860", Tap(0))) }.exceptionOrNull() is TooLate)
        assertEquals("the other way was found", good, phone.way.value)
        assertEquals("the dead one had the key asked whether it signs at all, and the start was never signed", listOf("/v2/agents"), signed)
        found -= 1
        assertTrue("a younger one goes", phone.ask(Call.begin(UUID.randomUUID().toString(), "3f2a9c1e5b7d4860", Tap(0))).refusal != null)
        assertTrue("or the look above shows nothing", "/v2/agents/new" in signed)
    }

    @Test fun aNightInAPocketMakesATapOldForTheWholeComputer() = runBlocking {
        computer.agents()
        val tap = Tap(SystemClock.elapsedRealtime())
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(31))
        assertTrue(runCatching { computer.ask(Call.begin(UUID.randomUUID().toString(), "3f2a9c1e5b7d4860", tap)) }.exceptionOrNull() is TooLate)
    }

    /** Both ends of the check: each address with its own answer, and what the real computer says about itself. */
    @Test fun aLookSaysWhichWayAnswers() = runBlocking {
        val alone = computer.check()
        assertEquals(listOf(Triple(other, false, false), Triple(good, true, true)), alone.ways.map { Triple(it.address, it.answers, it.isUsed) })
        assertEquals(ComputerCheck.State.OK, alone.stateOf(ComputerCheck.Subject.KOVAN))
        assertTrue("${alone.word}", (alone.word as ConnectionReport.Word.Checks).kovan!!.startsWith("kovan "))
        Passage()
        assertEquals("looking is not choosing", listOf(true, true) to good, computer.check().ways.map { it.answers } to computer.way.value)
    }

    /** A dead net tells nobody: the terminal would stand still until its signs of life are missed. */
    @Test fun anOpenTerminalHearsThatItsWayIsDead() = runBlocking {
        val passage = Passage()
        val agent = computer.agents().single().panes.first().reach!!.agent!!
        assertEquals(other, computer.way.value)
        val line = computer.terminal(Call.terminal(agent))
        withTimeout(20.seconds) { while (line.events.receive() !is LineEvent.Bytes) Unit }
        passage.isSilent = true
        computer.agents()
        assertEquals(good, computer.way.value)
        val over = withTimeout(4.seconds) { var event = line.events.receive(); while (event !is LineEvent.Over) event = line.events.receive(); event }
        assertEquals(LineEvent.Over(TerminalEnd.Lost), over)
        val next = computer.terminal(Call.terminal(agent))
        assertTrue("the next one opens over the other way", withTimeout(20.seconds) { next.events.receive() } is LineEvent.Word)
        next.close()
    }

    /** The app is closed, and the net goes without a word of the phone about it. The computer would have answered by then. */
    @Test fun aHeldCallLeavesAWayThatDiesInTheMiddleOfIt() = runBlocking {
        val first = Passage()
        // Silent until the first one dies: whoever looks around before that finds nothing better.
        val second = Address("127.0.0.10", good.port)
        val open = Passage(second, isSilent = true)
        val ears = SoftKeys()
        val ear = ears.open(ears.make())
        assertTrue(computer.load(Call.listenOn(ear.publicKey)).reply.listens)
        val signed = CopyOnWriteArrayList<String>()
        val key = object : PhoneKey by ear { override fun sign(text: ByteArray) = ear.sign(text).also { signed += String(text) } }
        val pauses = Listener.Pauses(leastMs = 5, firstMs = 20, longestMs = 80, heldMs = 2_000)
        val listening = async(Dispatchers.IO) { Listener(paired.copy(addresses = listOf(other, second)), { key }, pauses = pauses, accepts = { true }).listen(flowOf(1L)) {} }
        withTimeout(10.seconds) { while (signed.size < 2) kotlinx.coroutines.delay(20) }
        kotlinx.coroutines.delay(500)
        open.isSilent = false
        first.isSilent = true
        withTimeout(8.seconds) { while (signed.size < 3) kotlinx.coroutines.delay(20) }
        host.ask("unlisten")
        withTimeout(8.seconds) { listening.await() }
    }

    /** The app comes to the front away from home: the way is found before the first call has waited for the old one. */
    @Test fun whoeverComesToTheFrontLooksForTheWay() = runBlocking {
        Passage().isSilent = true
        computer.watch(flowOf(1L))
        withTimeout(6.seconds) { while (computer.way.value != good) kotlinx.coroutines.delay(20) }
    }

    @Test fun afterTheEndNobodyWaitsForEver() = runBlocking {
        computer.close()
        assertEquals(NoAnswer.Why.NOT_SENT, (runCatching { withTimeout(8.seconds) { computer.agents() } }.exceptionOrNull() as? NoAnswer)?.why)
    }
}
