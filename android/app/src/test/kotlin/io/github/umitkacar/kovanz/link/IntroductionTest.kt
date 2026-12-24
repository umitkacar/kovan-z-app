package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Refusal.Why
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.link.IntroductionRoom.Failure
import io.github.umitkacar.kovanz.link.IntroductionRoom.Owner
import io.github.umitkacar.kovanz.link.IntroductionRoom.Phase
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** One computer brings the phone to another one (IntroductionTests of the iPhone app). */
@RunWith(RobolectricTestRunner::class)
class IntroductionTest {
    private val from = "cd".repeat(32)
    private val good = mapOf("host" to "100.64.0.9", "port" to 8765, "fingerprint" to "ab".repeat(32), "code" to "A".repeat(43), "name" to "studio-mac")
    private fun introduced(vararg other: Pair<String, Any?>) = JSONObject((good + other).filterValues { it != null })
    private fun reply(status: Int, vararg body: Pair<String, Any?>) = Reply.read(status, JSONObject(mapOf("version" to 2) + body).toString().toByteArray())
    private fun yes(vararg other: Pair<String, Any?>) = reply(200, "introduced" to introduced(*other))

    private val calls = mutableListOf<Call>()
    private val done = mutableListOf<String>()
    private var answer: suspend (Int) -> Reply = { yes() }
    private var owner: suspend () -> Owner = { Owner.IS_THERE }
    private var arrival = Computers.Arrival.NEW
    private val new = PairedComputer(listOf(Address("100.64.0.9", 8765)), "ab".repeat(32), "0123456789abcdef", "studio-mac", "key")
    private var pair: suspend () -> PairedComputer = { new }
    private val room = IntroductionRoom(from, object : IntroductionRoom.Hands {
        override suspend fun owner(): Owner { done += "owner after ${calls.size}"; return this@IntroductionTest.owner() }
        override fun arrival(offer: Offer): Computers.Arrival { done += "arrival"; return arrival }
        override suspend fun pair(offer: Offer): PairedComputer { done += "pair ${offer.address}"; return this@IntroductionTest.pair() }
    }, { call -> calls += call; answer(calls.size) })

    private fun failed() = (room.phase as Phase.Failed).failure

    @Test fun theOwnerIsAskedBeforeAnybodyIsCalled() = runTest {
        room.begin("studio")
        assertEquals(listOf("owner after 0", "arrival", "pair 100.64.0.9:8765"), done)
        assertEquals(Phase.Done(new), room.phase)
        val call = calls.single()
        assertEquals("POST" to "/v2/machines/introduce", call.method to call.path)
        assertEquals("studio", JSONObject(String(call.body)).getString("name"))
    }

    @Test fun withoutTheOwnerNobodyHearsOfIt() = runTest {
        for ((said, why) in listOf(Owner.IS_NOT to Failure.NotYou, Owner.HAS_NO_LOCK to Failure.NoLock)) {
            owner = { said }
            room.begin("studio")
            assertEquals(why, failed())
        }
        assertEquals(emptyList<Call>(), calls)
    }

    /** One wish, one id: the computer gives the same answer again, and never a second code. */
    @Test fun aLostAnswerIsAskedForAgainWithTheSameId() = runTest {
        answer = { if (it == 1) throw NoAnswer(NoAnswer.Why.LINE) else if (it == 2) reply(503, "error" to "busy") else yes() }
        room.begin("studio")
        assertEquals(Phase.Done(new), room.phase)
        assertEquals(3 to 1, calls.size to calls.map { JSONObject(String(it.body)).getString("id") }.toSet().size)
        calls.clear()
        answer = { throw NoAnswer(NoAnswer.Why.LINE) }
        room.begin("studio")
        assertEquals("three times and no more", 3 to Failure.NoAnswer, calls.size to failed())
    }

    @Test fun eachNoHasItsReason() = runTest {
        suspend fun says(reply: Reply): Failure { calls.clear(); answer = { reply }; room.begin("studio"); return failed() }
        for (why in listOf(Why.NO_NAME, Why.NO_WAY, Why.NO_HOST, Why.OFF, Why.ITSELF)) assertEquals(Failure.Not(why), says(reply(409, "error" to "not_introduced", "why" to why.name.lowercase())))
        assertEquals("a word of a later version", Failure.Not(Why.NO_HOST), says(reply(409, "error" to "not_introduced", "why" to "on_holiday")))
        assertEquals("one of another call", Failure.Not(Why.NO_HOST), says(reply(409, "error" to "not_introduced", "why" to "working")))
        assertEquals(Failure.Busy, says(reply(503, "error" to "busy")))
        for ((status, error) in listOf(400 to "bad_request", 401 to "unauthorized", 404 to "not_found")) assertEquals(error, Failure.NotAllowed, says(reply(status, "error" to error)))
        assertTrue("none of them has used a code", done.none { it.startsWith("pair") })
        answer = { throw NoSignature(NoSignature.Why.AWAY) }
        room.begin("studio")
        assertEquals(Failure.NoAnswer, failed())
    }

    /** Read as strictly as a QR code, and more: an address of the wide world was seen on no screen. */
    @Test fun anOfferThatIsNoneLeadsNowhere() = runTest {
        for (wrong in listOf("host" to "93.184.216.34", "host" to "example.org", "host" to null, "port" to 0, "port" to 65_536, "port" to "8765", "fingerprint" to "AB".repeat(32), "fingerprint" to "ab", "code" to "A".repeat(42), "code" to null)) {
            answer = { yes(wrong) }
            room.begin("studio")
            assertEquals("$wrong", Failure.Not(Why.NO_HOST), failed())
        }
        assertTrue(done.none { it.startsWith("pair") })
        assertNull(Offer.introduced(introduced("name" to "")!!)!!.name)
        assertEquals(64, Offer.introduced(introduced("name" to "n".repeat(99)))!!.name!!.length)
    }

    @Test fun whoIsHereAlreadyIsNotPairedAgain() = runTest {
        for ((said, why) in listOf(Computers.Arrival.KNOWN to Failure.Known, Computers.Arrival.NO_ROOM to Failure.NoRoom)) {
            arrival = said
            room.begin("studio")
            assertEquals(why, failed())
        }
        arrival = Computers.Arrival.NEW
        answer = { yes("fingerprint" to from) }
        room.begin("studio")
        assertEquals("the one that brings", Failure.Not(Why.ITSELF), failed())
        assertTrue(done.none { it.startsWith("pair") })
    }

    /** A borrowed name, or a computer that was set up again: the person decides. */
    @Test fun aKnownNameWaitsForThePerson() = runTest {
        arrival = Computers.Arrival.NEW_OF_KNOWN_NAME
        room.begin("studio")
        assertTrue(room.phase is Phase.SameName)
        assertTrue(done.none { it.startsWith("pair") })
        room.goOn()
        assertEquals(Phase.Done(new), room.phase)
        room.goOn()
        assertEquals("once", 1, done.count { it.startsWith("pair") })
    }

    @Test fun whatThePairingBringsIsSaid() = runTest {
        for ((thrown, why) in listOf(
            NoAnswer(NoAnswer.Why.NOT_SENT) to Failure.OutOfReach(mayBeListed = false), NoAnswer(NoAnswer.Why.WRONG_COMPUTER) to Failure.OutOfReach(mayBeListed = false), NoAnswer(NoAnswer.Why.LINE) to Failure.OutOfReach(mayBeListed = true),
            NotPaired(NotPaired.Why.REFUSED) to Failure.Refused, IOException() to Failure.NotSaved, NoSignature(NoSignature.Why.FAILED) to Failure.NoKey(NoSignature.Why.FAILED),
        )) {
            pair = { throw thrown }
            room.begin("studio")
            assertEquals(why, failed())
        }
    }

    /** Before a code was used the wish can be taken back; after that it goes to its end. */
    @Test fun whoClosesThePageTakesTheWishBack() = runTest {
        val slow = CompletableDeferred<Unit>()
        answer = { slow.await(); yes() }
        val first = launch { room.begin("studio") }
        runCurrent()
        assertEquals(Phase.Calls, room.phase)
        room.begin("studio")
        assertEquals("never two at a time", 1, calls.size)
        room.close()
        slow.complete(Unit)
        first.join()
        assertEquals(Phase.Idle, room.phase)
        assertTrue("the code that came is not used", done.none { it.startsWith("pair") })
        val pairs = CompletableDeferred<Unit>()
        pair = { pairs.await(); new }
        val second = launch { room.begin("studio") }
        runCurrent()
        assertEquals(Phase.Pairs, room.phase)
        room.close()
        assertEquals("a code that is being used is used to its end", Phase.Pairs, room.phase)
        pairs.complete(Unit)
        second.join()
        assertEquals(Phase.Done(new), room.phase)
    }
}
