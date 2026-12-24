package io.github.umitkacar.kovanz.changes

import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Change
import io.github.umitkacar.kovanz.contract.Changes
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.Notice
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** An answer of the contract, changed in its data. */
internal fun exampleOf(name: String, change: (JSONObject) -> Unit = {}): Reply {
    val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
    return Reply.read(reply.getInt("status"), reply.getJSONObject("body").apply { optJSONObject("data")?.let(change) }.toString().toByteArray())
}

/** The list and the one open file, over the way that the app itself uses. */
@RunWith(RobolectricTestRunner::class)
class ChangesRoomTest {
    private val agent = AgentId("1.2.3", "70.99")
    private val asked = mutableListOf<Call>()
    private val lists = mutableListOf(exampleOf("changes"))
    private val files = mutableMapOf<String, Reply>()
    /** Runs before the next file is answered. */
    private var meanwhile: (suspend () -> Unit)? = null
    private val room = ChangesRoom(agent, ComputerWays { call ->
        asked += call
        if (call.path == "/v2/changes") { if (lists.size > 1) lists.removeAt(0) else lists[0] }
        else { meanwhile.also { meanwhile = null }?.invoke(); files[call.query.substringAfter("&id=")] ?: exampleOf("no-change") }
    }, pauseMs = 1)
    private val list = Changes.of(exampleOf("changes"))
    private val one = list.files[0]

    @Test fun theListThenOneFile() = runBlocking {
        files[one.id] = exampleOf("change")
        assertEquals(ChangesRead.Reading, room.list)
        room.read()
        assertEquals(ChangesRead.There(list), room.list)
        assertFalse("the list is as it was", room.open(one))
        assertEquals(ChangesRead.There(Change.of(exampleOf("change"))), room.file)
        assertFalse(room.isNewer)
        room.close()
        assertEquals("nothing of it is kept", ChangesRead.Reading to null, room.file to room.opened)
        assertEquals(listOf("/v2/changes", "/v2/change"), asked.map { it.path })
    }

    @Test fun aFileWithoutLinesIsNotAskedFor() = runBlocking {
        for (file in list.files.filter { !it.hasLines }) room.open(file)
        assertEquals("a picture and a secret", 2, list.files.count { !it.hasLines })
        assertEquals(emptyList<Call>(), asked)
        assertNull(room.opened)
    }

    @Test fun aFileThatChangedMeanwhileSaysSo() = runBlocking {
        files[one.id] = exampleOf("change") { it.getJSONObject("file").put("stamp", "ffffffffffffffff") }
        room.read()
        assertTrue("the list is read anew", room.open(one))
        assertTrue(room.isNewer)
        assertEquals("it shows how it is now", "ffffffffffffffff", (room.file as ChangesRead.There).value.file.stamp)
        lists[0] = exampleOf("changes") { it.getJSONArray("files").getJSONObject(0).put("stamp", "ffffffffffffffff") }
        room.read()
        assertFalse("looked at again it is no news", room.open(room.current!!))
        assertFalse(room.isNewer)
    }

    @Test fun aFileThatWasCommittedMeanwhile() = runBlocking {
        assertTrue("the list is read anew", room.open(one))
        assertEquals(ChangesRead.Failed(ChangesNo.NO_CHANGE), room.file)
        assertEquals("the open one keeps its name", one, room.current)
    }

    @Test fun theAnswerAboutOneNeverStandsUnderAnother() = runBlocking {
        files[one.id] = exampleOf("change")
        files[list.files[1].id] = exampleOf("too-slow")
        // While the first is on its way the person goes back and opens the second.
        meanwhile = { room.open(list.files[1]) }
        assertFalse(room.open(one))
        assertEquals(list.files[1] to ChangesRead.Failed(ChangesNo.TOO_SLOW), room.opened to room.file)
        meanwhile = { room.close() }
        assertFalse(room.open(one))
        assertEquals("the page is closed", null to ChangesRead.Reading, room.opened to room.file)
    }

    @Test fun anOlderListNeverTakesThePlaceOfANewerOne() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var count = 0
        val room = ChangesRoom(agent, ComputerWays {
            if (count++ == 0) { gate.await(); exampleOf("changes") } else exampleOf("changes") { it.put("branch", "newer") }
        }, pauseMs = 1)
        val slow = launch { room.read() }
        yield()
        room.read()
        gate.complete(Unit)
        slow.join()
        assertEquals("newer", (room.list as ChangesRead.There).value.branch)
    }

    @Test fun busyIsAskedAgainAndTheRestIsNot() = runBlocking {
        lists.addAll(0, listOf(exampleOf("busy"), exampleOf("busy")))
        room.read()
        assertEquals(ChangesRead.There(list), room.list)
        lists[0] = exampleOf("busy")
        asked.clear()
        room.read()
        assertEquals(ChangesRead.Failed(ChangesNo.BUSY) to ChangesRoom.TRIES, room.list to asked.size)
        for ((name, why) in mapOf("too-slow" to ChangesNo.TOO_SLOW, "no-repository" to ChangesNo.NO_REPOSITORY, "not-found" to ChangesNo.OLD_HOST, "agent-ended" to ChangesNo.GONE, "changed" to ChangesNo.GONE, "refused" to ChangesNo.GONE)) {
            lists[0] = exampleOf(name)
            asked.clear()
            room.read()
            assertEquals(name, ChangesRead.Failed(why) to 1, room.list to asked.size)
        }
        lists[0] = exampleOf("kovan-failed")
        room.read()
        assertEquals(ChangesRead.Broken(Notice(R.string.check_kovan_off)), room.list)
    }

    /** No answer, no signature, or one that nobody can read: never an empty list, which would say that all is committed. */
    @Test fun whatCannotBeReadIsNoEmptyList() = runBlocking {
        val ways = listOf<suspend (Call) -> Reply>({ throw IOException("x") }, { throw NoSignature(NoSignature.Why.FAILED) }, { exampleOf("changes") { it.put("files", "none") } }, { exampleOf("changes") { data -> data.put("files", JSONArray(listOf(1))) } })
        for ((index, way) in ways.withIndex()) {
            val room = ChangesRoom(agent, ComputerWays(way), pauseMs = 1)
            room.read()
            val fault = (room.list as ChangesRead.Broken).fault?.words
            assertEquals("$index", listOf(null, R.string.could_not_sign, R.string.unexpected_reply, R.string.unexpected_reply)[index], fault)
        }
    }
}
