package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What is known of the computers that are not open, and when it is forgotten. */
@RunWith(RobolectricTestRunner::class)
class OtherComputersTest {
    private val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("agents.json").readText()).getJSONObject("reply")
    private val all = Session.all(Reply.read(200, reply.getJSONObject("body").toString().toByteArray()))
    private fun hive(state: Pane.State) = all.map { s -> s.copy(panes = s.panes.filter { it.id == "%0" }.map { it.copy(state = state) }) }
    private fun one(n: Int, key: String = "key-$n") = PairedComputer(listOf(Address("192.168.0.$n", 8765)), "%064x".format(n), "0123456789abcdef", "computer $n", key)

    private inner class Line(val key: String) : OtherComputers.Line {
        var asked = 0
        var isClosed = false
        override suspend fun agents(): List<Session> { asked++; return answers.getValue(key)() }
        override fun close() { isClosed = true }
    }
    private val lines = mutableListOf<Line>()
    private val answers = mutableMapOf<String, suspend () -> List<Session>>()
    private val others = OtherComputers { one -> Line(one.key).also { lines += it } }

    @Test fun eachSaysWhetherSomebodyWaitsAndNoMore() = runTest {
        answers["key-1"] = { hive(Pane.State.BLOCKED) }
        answers["key-2"] = { hive(Pane.State.WORKING) }
        answers["key-3"] = { throw NoAnswer(NoAnswer.Why.LINE) }
        answers["key-4"] = { throw NoAnswer(NoAnswer.Why.WRONG_COMPUTER) }
        answers["key-5"] = { throw NoSignature(NoSignature.Why.LOST) }
        answers["key-6"] = { throw NoSignature(NoSignature.Why.AWAY) }
        others.look((1..6).map(::one))
        assertEquals(mapOf(1 to Glance.Answers(1), 2 to Glance.Answers(0), 3 to Glance.Silent, 4 to Glance.Unclear, 5 to Glance.Unclear).mapKeys { one(it.key).id }, others.glances)
        assertTrue(others.somebodyWaits)
        answers["key-1"] = { hive(Pane.State.WORKING) }
        others.look((1..6).map(::one))
        assertFalse(others.somebodyWaits)
        assertEquals("one line for each, and it stays", 6, lines.size)
    }

    /** One that takes its time holds nobody up, and is not asked a second time meanwhile. */
    @Test fun theSlowOneIsAskedOnce() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers["key-1"] = { slow.await(); hive(Pane.State.BLOCKED) }
        answers["key-2"] = { hive(Pane.State.WORKING) }
        val both = listOf(one(1), one(2))
        launch { others.look(both) }
        launch { others.look(both) }
        runCurrent()
        assertEquals(setOf(one(2).id), others.glances.keys)
        assertEquals(1, lines.single { it.key == "key-1" }.asked)
        slow.complete(Unit)
        runCurrent()
        assertTrue(others.somebodyWaits)
    }

    @Test fun whoIsOpenedOrPairedAnewIsForgottenAtOnce() = runTest {
        val slow = CompletableDeferred<Unit>()
        answers["key-1"] = { hive(Pane.State.BLOCKED) }
        answers["key-2"] = { slow.await(); hive(Pane.State.BLOCKED) }
        launch { others.look(listOf(one(1), one(2))) }
        runCurrent()
        assertTrue(others.somebodyWaits)
        others.are(listOf(one(2, "anew")))
        assertEquals(emptyMap<String, Glance>(), others.glances)
        assertEquals(listOf(true, true, false), lines.map { it.isClosed })
        slow.complete(Unit)
        runCurrent()
        assertEquals("an answer to the old pairing says nothing about the new one", emptyMap<String, Glance>(), others.glances)
    }
}
