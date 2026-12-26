package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.TooLate
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.Answering
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

/** What becomes of a yes that did not go at once, and who goes first. Against real lines, and doors that behave as host.py says. */
@RunWith(RobolectricTestRunner::class)
class OldTapTest {
    @get:Rule val computer = TestHost()
    private val her = AgentId("p", "1")
    /** The clock that goes on while the phone sleeps. */
    @Volatile private var nowMs = 0L
    /** The path of each call that was signed, in their order. */
    private val signed = CopyOnWriteArrayList<String>()
    private var onSign: () -> Unit = {}
    private val key = SoftKeys().let { it.open(it.make()) }.let { own ->
        object : PhoneKey by own { override fun sign(text: ByteArray): ByteArray { signed += String(text).lines()[3]; return own.sign(text).also { onSign() } } }
    }

    private fun door(what: String) = Offer.read(computer.ask("pair").getString("link").replace(Regex("port=[0-9]+"), "port=" + computer.ask("odd $what").getInt("odd")))
    private fun line(what: String) = door(what).let { SignedLine(PinnedLine(it.address, it.fingerprint), it.fingerprint, "0123456789abcdef", key, ticks = { nowMs }) }
    private fun heard() = computer.ask("heard").getJSONArray("heard").let { all -> (0 until all.length()).map(all::getString) }
    private fun id() = UUID.randomUUID().toString()
    private fun allow() = Call.answer(her, id(), "5d41402abc4b2a76", 1, Tap(0))
    private fun no() = Call.answer(her, id(), "5d41402abc4b2a76", 2, null)
    private suspend fun until(isTrue: () -> Boolean) = withTimeout(8.seconds) { while (!isTrue()) delay(20) }
    /** So many readings that nobody answers. */
    private suspend fun CoroutineScope.hanging(line: SignedLine, count: Int): Job = launch(Dispatchers.IO) { repeat(count) { launch { runCatching { line.send(Call.agents()) } } } }

    /** A stop would wait behind them for ten seconds, and she would work on. */
    @Test fun aStopAndANoGoBeforeReadingsThatNobodyAnswers() = runBlocking {
        val line = line("mute")
        val readings = hanging(line, 40)
        until { signed.size >= 20 }
        val yes = launch(Dispatchers.IO) { runCatching { line.send(allow()) } }
        delay(300)
        assertEquals("who has no line is not signed", 20, signed.size)
        val stop = launch(Dispatchers.IO) { runCatching { line.send(Call.stop(her, id(), "1")) } }
        val no = launch(Dispatchers.IO) { runCatching { line.send(no()) } }
        until { signed.size == 22 }
        assertEquals("only what holds her back", setOf("/v2/stop", "/v2/answer"), signed.drop(20).toSet())
        until { heard().size == 22 }
        listOf(yes, stop, no, readings).forEach { it.cancelAndJoin() }
    }

    @Test fun aYesThatWaitsForALineIsNotSignedAfterHalfAMinute() = runBlocking {
        val line = line("mute")
        val readings = hanging(line, 20)
        until { signed.size == 20 }
        val yes = async(Dispatchers.IO) { runCatching { line.send(allow()) } }
        val message = launch(Dispatchers.IO) { runCatching { line.send(Call.say(her, id(), "x")) } }
        delay(300)
        nowMs = 30_000
        readings.cancelAndJoin()
        assertTrue(yes.await().exceptionOrNull() is TooLate)
        until { signed.size == 21 }
        assertEquals("a message is made to wait", "/v2/say", signed.last())
        assertTrue("/v2/answer" !in heard())
        message.cancelAndJoin()
    }

    /** The clock is mended, or the computer has seen the word before: each time it is signed anew. */
    @Test fun aSecondSignatureIsNotGivenForAnOldTap() = runBlocking {
        for ((door, isKnown) in listOf("clock" to true, "repeated" to false)) {
            nowMs = 0
            signed.clear()
            val line = line(door)
            onSign = { nowMs = 30_000 }
            val end = runCatching { line.send(allow()) }.exceptionOrNull()
            onSign = {}
            assertEquals(door, 1 to 1, signed.size to heard().size)
            if (isKnown) assertTrue("$door: the first one did nothing", end is TooLate)
            else assertEquals("$door: the first one may have been carried out", NoAnswer.Why.LINE, (end as? NoAnswer)?.why)
        }
    }

    @Test fun aStopAndANoAreNeverTooLate() = runBlocking {
        nowMs = 300_000
        val line = line("503")
        for (call in listOf(Call.stop(her, id(), "1"), no())) assertEquals(call.path, 503, line.send(call).status)
        for (call in listOf(allow(), Call.begin(id(), "p", Tap(0)), Call.close(her, id(), "m", Tap(0)), Call.say(her, id(), "x", now = Tap(0)))) assertTrue(call.path, runCatching { line.send(call) }.exceptionOrNull() is TooLate)
        assertEquals(listOf("/v2/stop", "/v2/answer"), heard())
        nowMs = -1
        assertTrue("two clocks", runCatching { line.send(allow()) }.exceptionOrNull() is TooLate)
        nowMs = 29_999
        assertEquals("half a minute is not over", 503, line.send(allow()).status)
    }

    /** The key is asked only when a call has its line. Without one a person would read for ever that the computer is silent, and never that the key is gone. */
    @Test fun aKeyThatDoesNotSignIsSaidAlsoWhenNobodyIsThere() = runBlocking {
        val nobody = PinnedLine(Address("127.0.0.1", 1), "ab".repeat(32), timeoutMs = 2_000)
        val calls = listOf(Call.agents(), Call.stop(her, id(), "1"), allow())
        for (why in NoSignature.Why.entries) {
            val refuses = object : PhoneKey by key { override fun sign(text: ByteArray): ByteArray = throw NoSignature(why) }
            for (call in calls) assertEquals("$why ${call.path}", why, (runCatching { SignedLine(nobody, "ab".repeat(32), "0123456789abcdef", refuses, ticks = { nowMs }).send(call) }.exceptionOrNull() as? NoSignature)?.why)
        }
        val line = SignedLine(nobody, "ab".repeat(32), "0123456789abcdef", key, ticks = { nowMs })
        for (call in calls) assertEquals(call.path, NoAnswer.Why.NOT_SENT, (runCatching { line.send(call) }.exceptionOrNull() as? NoAnswer)?.why)
        assertEquals("a yes that has no line is not signed", listOf("/v2/agents", "/v2/stop", "/v2/agents"), signed)
    }

    /** Two clocks of Android go on, and one of them stands still while the phone sleeps. */
    @Test fun aNightInAPocketMakesATapOld() = runBlocking {
        val taps = mutableListOf<Tap>()
        val answering = Answering(pauseMs = 0).also { it.show(Question("a", "?", null, null, false, false, true, listOf(Question.Choice(1, "Yes", Question.Role.ALLOW))), her) }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        answering.answer(1, "a") { _, _, _, _, tap -> taps += tap!!; AnswerResult.SENT }
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(31))
        val door = door("503")
        val line = SignedLine(PinnedLine(door.address, door.fingerprint), door.fingerprint, "0123456789abcdef", key)
        val yes = Call.answer(her, id(), "5d41402abc4b2a76", 1, taps.single())
        assertTrue(runCatching { line.send(yes) }.exceptionOrNull() is TooLate)
        assertEquals(emptyList<String>(), heard())
    }

    /** Whoever leaves the line gives no place back that they never had, and a place that is free is given on. */
    @Test fun noPlaceIsLostOrGivenTwice() = runBlocking {
        val places = Places(all = 3, kept = 1)
        val inside = CopyOnWriteArrayList<String>()
        fun CoroutineScope.goes(name: String, isUrgent: Boolean = false) = launch(Dispatchers.Default) { places.hold(isUrgent) { inside += name; try { delay(60.seconds) } finally { inside -= name } } }
        val first = goes("a").also { until { inside.size == 1 } }
        val second = goes("b").also { until { inside.size == 2 } }
        val third = goes("c")
        delay(100)
        assertEquals("the last place is kept", listOf("a", "b"), inside.toList())
        val urgent = goes("stop", isUrgent = true).also { until { inside.size == 3 } }
        third.cancelAndJoin()
        val fourth = goes("d")
        val next = goes("no", isUrgent = true)
        delay(100)
        assertEquals("full", listOf("a", "b", "stop"), inside.toList())
        first.cancelAndJoin()
        until { inside.size == 3 }
        assertEquals("what holds back goes first", setOf("b", "stop", "no"), inside.toSet())
        urgent.cancelAndJoin(); next.cancelAndJoin()
        until { inside.toSet() == setOf("b", "d") }
        second.cancelAndJoin(); fourth.cancelAndJoin()
    }

    /** One that came later goes before those that wait already. */
    @Test fun aPlaceThatGetsFreeGoesToWhatHoldsBack() = runBlocking {
        val places = Places(all = 1, kept = 0)
        val order = CopyOnWriteArrayList<String>()
        val gate = CompletableDeferred<Unit>()
        val first = launch { places.hold(false) { gate.await() } }
        yield()
        val others = listOf("reading" to false, "message" to false, "stop" to true).map { (name, isUrgent) -> launch { places.hold(isUrgent) { order += name } }.also { yield() } }
        gate.complete(Unit)
        (others + first).forEach { it.join() }
        assertEquals(listOf("stop", "reading", "message"), order.toList())
    }
}
