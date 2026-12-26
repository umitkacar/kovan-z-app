package io.github.umitkacar.kovanz.link

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/** The two ways to one computer: the first six case by case as WaysTests of the iPhone app, then what a call does on them. */
class WaysTest {
    /** Whoever waits for a word that never comes must turn red and not stand still. */
    @get:Rule val patience: Timeout = Timeout.seconds(20)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val home = Address("192.168.0.20", 8765)
    private val tail = Address("100.64.0.7", 8765)
    /** A net written down: how long the computer takes to answer at an address, or nothing at all. */
    @Volatile private var net = mapOf<Address, Long>()
    private val asked = CopyOnWriteArrayList<Address>()

    @After fun end() = scope.cancel()

    private suspend fun ask(address: Address, patienceMs: Long): Boolean {
        asked += address
        val wait = net[address]
        delay(minOf(wait ?: patienceMs, patienceMs))
        return wait != null && wait < patienceMs
    }
    private var clock = 0L
    private fun ways(first: Address = home, graceMs: Long = 150) = Ways(first, listOf(home, tail), scope, graceMs, nowMs = { clock }, answers = ::ask)
    private fun ms(work: suspend () -> Unit): Long { val begin = System.nanoTime(); runBlocking { work() }; return (System.nanoTime() - begin) / 1_000_000 }

    @Test fun outsideTheOtherWayIsTakenSoon() {
        net = mapOf(tail to 80)
        val ways = ways()
        val time = ms {
            val gone = scope.async { ways.deaths.first() }
            delay(20)
            assertEquals(tail, ways.find())
            assertEquals(tail, ways.current)
            assertEquals(home, gone.await())
        }
        assertTrue("what waits on the old way must know within three seconds: $time", time < 3_000)
    }

    @Test fun atHomeTheWiFiIsPreferredAndTheOldWayLivesOn() = runBlocking {
        // Whether Tailscale answers before the Wi-Fi or after it.
        for (now in listOf(mapOf(tail to 5L, home to 60L), mapOf(tail to 60L, home to 5L))) {
            net = now
            val ways = ways(first = tail)
            val gone = scope.async { withTimeoutOrNull(1_600) { ways.deaths.first() } }
            assertEquals(home, ways.find())
            assertNull("Tailscale still answers: an open terminal on it stays", gone.await())
        }
    }

    @Test fun theWiFiItselfWaitsForNobody() {
        net = mapOf(home to 5)
        val time = ms { assertEquals(home, ways(first = tail, graceMs = 1_500).find()) }
        assertTrue("$time", time < 700)
    }

    @Test fun aSlowWiFiDoesNotHoldUpTheOther() {
        net = mapOf(tail to 5, home to 900)
        val time = ms { assertEquals(tail, ways().find()) }
        assertTrue("$time", time < 700)
    }

    @Test fun aRoundLooksAtEveryWayAndChangesNone() = runBlocking {
        net = mapOf(tail to 10)
        val ways = ways()
        assertEquals(listOf(home to false, tail to true), ways.round())
        assertEquals("looking is not choosing", home, ways.current)
    }

    @Test fun nobodyThereChangesNothing() = runBlocking {
        val ways = Ways(home, listOf(tail), scope) { _, _ -> delay(50); false }
        assertNull(ways.find())
        assertEquals(home, ways.current)
    }

    @Test fun manyWhoLookMakeOneSearch() = runBlocking {
        net = mapOf(home to 100)
        val ways = ways()
        assertEquals(List(5) { home }, List(5) { async { ways.find() } }.awaitAll())
        assertEquals(2, asked.size)
    }

    @Test fun onlyPrivateAddressesOnThePairedPortAreLearned() {
        val ways = Ways(home, scope = scope) { _, _ -> false }
        val strange = listOf("8.8.8.8", "computer.example", "0.0.0.0", "127.0.0.1", "192.168.1", "192.168.01.5", "172.32.0.1", "100.128.0.1", "169.254.1.1", "::1", "")
        ways.learn(strange.map { Address(it, 8765) } + Address("10.0.0.7", 22))
        assertEquals("a list with nothing usable changes nothing", listOf(home), ways.addresses)
        ways.learn(listOf(tail, Address("8.8.8.8", 8765), Address("10.0.0.7", 22)))
        assertEquals(listOf(home, tail), ways.addresses)
        ways.learn(emptyList())
        assertEquals(listOf(home, tail), ways.addresses)
        ways.learn((1..9).map { Address("10.0.0.$it", 8765) })
        assertEquals(Address.MOST, ways.addresses.size)
        assertEquals("the address of the pairing always stays", home, ways.addresses[0])
    }

    /** Tailscale can be missing in one answer. The way that carries this very answer is not thrown away for it. */
    @Test fun theWayInUseStaysThoughNobodyNamesIt() = runBlocking {
        net = mapOf(tail to 5)
        val ways = ways()
        ways.find()
        ways.learn(listOf(home, Address("10.0.0.7", 8765)))
        assertEquals(listOf(home, Address("10.0.0.7", 8765), tail), ways.addresses)
    }

    /** Whoever asked may be gone, for example because the page was closed: the others still get their answer. */
    @Test fun theOneWhoAskedFirstMayLeave() = runBlocking {
        net = mapOf(tail to 150)
        val ways = ways()
        val one = launch { ways.find() }
        delay(30)
        val other = async { ways.find() }
        delay(30)
        one.cancel()
        assertEquals(tail, other.await())
        assertEquals("one search for both", 1, asked.count { it == tail })
    }

    /** The one who asks may live longer than the pairing, for example a message that is on its way when the person unpairs. */
    @Test fun aSearchAfterTheEndOfThePairingIsNobody() = runBlocking {
        net = mapOf(tail to 80)
        val over = ways()
        scope.cancel()
        assertNull("it had not begun", withTimeout(2_000) { over.find() })
        assertNull("and it does not stay in the way of the next one", withTimeout(2_000) { over.find() })
    }

    @Test fun aSearchThatIsBrokenOffIsNobody() = runBlocking {
        val ways = ways()
        val asker = async { ways.find() }
        while (asked.size < 2) delay(5)
        scope.cancel()
        assertNull(withTimeout(2_000) { asker.await() })
    }

    @Test fun theNetworkOfTheStartIsNoChange() = runBlocking {
        net = mapOf(tail to 5)
        val ways = ways()
        ways.networkChanged(isThere = true)
        assertEquals(0, asked.size)
        ways.networkChanged(isThere = false)
        assertEquals("without a network there is nobody to ask", 0, asked.size)
        ways.networkChanged(isThere = true)
        assertEquals(tail, ways.current)
    }

    /** A computer that is switched off is not asked for ever. */
    @Test fun afterAnEmptySearchThereIsAPauseThatGrows() = runBlocking {
        val ways = Ways(home, listOf(tail), scope, nowMs = { clock }) { one, _ -> asked += one; false }
        fun searches() = asked.count { it == tail }
        val at = mutableListOf<Long>()
        for (second in 0..200) { clock = second * 1_000L; val before = searches(); ways.find(); if (searches() > before) at += clock / 1_000 }
        assertEquals(listOf(0L, 3, 9, 21, 45, 93, 153), at)
        ways.again()
        assertEquals("the person opens the app: at once", 8, searches())
    }

    @Test fun whoIsFoundEndsThePause() = runBlocking {
        val ways = ways()
        val quiet = Ways(home, listOf(tail), scope, nowMs = { clock }) { one, _ -> one == tail && clock > 5_000 }
        assertNull(quiet.find())
        clock = 6_000
        assertEquals(tail, quiet.find())
        assertEquals(tail, quiet.way.value)
        assertEquals(home, ways.way.value)
    }

    @Test fun aReadingThatFailsGoesOnceMoreOverTheOtherWay() = runBlocking {
        for (why in NoAnswer.Why.entries) {
            net = mapOf(tail to 5)
            val tried = CopyOnWriteArrayList<Address>()
            val said = ways().reach(isReading = true) { tried += it; if (it == home) throw NoAnswer(why) else "here" }
            assertEquals("here", said)
            assertEquals("$why", listOf(home, tail), tried.toList())
        }
    }

    /** A message must not stand twice in the talk because the line was clever. */
    @Test fun aMessageThatMayHaveBeenHeardIsNotSaidASecondTime() = runBlocking {
        net = mapOf(tail to 5)
        val ways = ways()
        val tried = CopyOnWriteArrayList<Address>()
        try { ways.reach(isReading = false) { tried += it; throw NoAnswer(NoAnswer.Why.LINE) }; fail() } catch (e: NoAnswer) { assertEquals(NoAnswer.Why.LINE, e.why) }
        assertEquals(listOf(home), tried.toList())
        assertEquals("the next one finds the good way", tail, ways.current)
    }

    @Test fun aMessageThatWasSentIntoSilenceIsADoubt() = runBlocking {
        net = mapOf(tail to 30)
        val tried = CopyOnWriteArrayList<Address>()
        try { ways().reach(isReading = false) { tried += it; awaitCancellation() }; fail() } catch (e: NoAnswer) { assertEquals(NoAnswer.Why.LINE, e.why) }
        assertEquals(listOf(home), tried.toList())
    }

    @Test fun aMessageThatNeverLeftThePhoneMayGo() = runBlocking {
        for (why in listOf(NoAnswer.Why.NOT_SENT, NoAnswer.Why.WRONG_COMPUTER)) {
            net = mapOf(tail to 5)
            assertEquals("$why", tail, ways().reach(isReading = false) { if (it == home) throw NoAnswer(why) else it })
        }
    }

    /** A dead address reports no error, it is only silent: eleven seconds, before somebody doubted it. */
    @Test fun aSilentAddressIsDoubtedSoon() {
        net = mapOf(tail to 30)
        val time = ms { assertEquals("here", ways().reach(isReading = true) { if (it == home) awaitCancellation() else "here" }) }
        assertTrue("$time", time in 1_000..3_200)
    }

    @Test fun aSlowAnswerOnAGoodWayIsWaitedFor() = runBlocking {
        net = mapOf(home to 20, tail to 20)
        assertEquals("late", ways().reach(isReading = false) { delay(1_600); "late" })
    }

    @Test fun aCallThatIsHeldIsNoDoubtBeforeItsTime() = runBlocking {
        net = mapOf(home to 20, tail to 20)
        assertEquals("news", ways().reach(isReading = true, doubtMs = 5_000) { delay(1_600); "news" })
        assertEquals(0, asked.size)
    }

    @Test fun aHeldCallOnASilentWayIsDoubtedAfterItsTime() {
        net = mapOf(tail to 30)
        val time = ms { assertEquals("here", ways().reach(isReading = true, doubtMs = 2_000) { if (it == home) awaitCancellation() else "here" }) }
        assertTrue("$time", time in 2_000..4_200)
    }

    @Test fun aHeldCallThatFailsGoesOnceMoreToo() = runBlocking {
        net = mapOf(tail to 5)
        assertEquals("here", ways().reach(isReading = true, doubtMs = 5_000) { if (it == home) throw NoAnswer(NoAnswer.Why.LINE) else "here" })
    }

    @Test fun whatTheComputerItselfSaysIsNoReasonToTryAgain() = runBlocking {
        net = mapOf(tail to 5)
        var tried = 0
        try { ways().reach(isReading = true) { tried++; throw IllegalStateException("no") }; fail() } catch (_: IllegalStateException) {}
        assertEquals(1, tried)
        assertEquals(0, asked.size)
    }

    @Test fun withoutAnotherWayTheFirstFaultIsTold() = runBlocking {
        var tried = 0
        try { Ways(home, scope = scope) { _, _ -> false }.reach(isReading = true) { tried++; throw NoAnswer(NoAnswer.Why.WRONG_COMPUTER) }; fail() } catch (e: NoAnswer) { assertEquals(NoAnswer.Why.WRONG_COMPUTER, e.why) }
        assertEquals(1, tried)
    }
}
