package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.talk.TalkRoom.Attachment.State.Failed
import io.github.umitkacar.kovanz.talk.TalkRoom.Attachment.State.There
import io.github.umitkacar.kovanz.talk.TalkRoom.Failure
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A photo or a file beside my words, case by case as in TalkRoomTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class AttachingTest {
    /** A computer that takes files, and an agent who takes only messages whose files are there. */
    private class Computer : TalkWay, FileWay {
        val kept = mutableMapOf<UUID, ByteArray>()
        val forgotten = mutableListOf<UUID>()
        val arriving = mutableListOf<UUID>()
        val went = mutableListOf<List<UUID>>()
        val puts = mutableListOf<PutResult>()
        var limits: LimitsRead = LimitsRead.Takes(FileLimits(mapOf(FileKind.JPEG to 10_000_000L, FileKind.PDF to 10_000_000L, FileKind.TEXT to 1_000L), 2))
        var askedForLimits = 0
        var hold: CompletableDeferred<Unit>? = null

        override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage("r", "c", emptyList(), false, null))
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult {
            if (files.any { it !in kept }) return SayResult.NoFile
            went += files
            return SayResult.Sent
        }
        override suspend fun limits(): LimitsRead { askedForLimits += 1; return limits }
        override suspend fun put(bytes: ByteArray, name: String, id: UUID): PutResult {
            arriving += id
            hold?.await()
            puts.removeFirstOrNull()?.let { return it }
            kept[id] = bytes
            return PutResult.There
        }
        override suspend fun forget(id: UUID) { forgotten += id; kept.remove(id) }
    }

    @get:Rule val place = TemporaryFolder()
    private val computer = Computer()
    private val agent = AgentId("1.2.3", "70.99")
    private val reach = Reach(agent, true, null, false, null, emptyList())
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1)
    /** Stands for the real one: it knows two forms of a picture and gives back a clean JPEG. */
    private val press = PhotoPress { if (kindOf(it) == FileKind.JPEG || String(it).startsWith("HEIC")) jpeg else null }
    private fun room(state: State = State.IDLE) =
        TalkRoom(agent, computer, TalkMemory(File(place.root, "talk")), { 5_000L }, computer, press, pauseMs = 1).also { it.update(reach, state) }
    private suspend fun ready(state: State = State.IDLE) = room(state).also { it.look() }
    private suspend fun TalkRoom.attach(text: String, name: String = "$text.txt") = attach(text.toByteArray(), name, isPhoto = false)

    @Test fun aFileGoesWithTheWordsAndNeverAlone() = runBlocking {
        val room = room()
        assertEquals("nobody has said yet that files are taken", 0, room.placesLeft)
        room.look()
        room.attach("notes")
        assertEquals(listOf(There), room.files.map { it.state })
        assertFalse("a file without words", room.canSend)
        room.draft = "Read it"
        assertTrue(room.canSend)
        val id = room.files[0].id
        room.send()
        assertEquals(listOf(listOf(id)), computer.went)
        assertTrue(room.files.isEmpty())
        assertEquals(listOf("notes.txt"), room.outgoing!!.files.map { it.name })
    }

    @Test fun whatNoComputerTakesNeverLeavesThePhone() = runBlocking {
        val room = ready()
        room.attach(ByteArray(1_001) { 65 }, "long.txt", false)
        room.attach(byteArrayOf(0, 1, 2), "x.bin", false)
        assertEquals(listOf(Failed(PutResult.TooLong), Failed(PutResult.WrongKind)), room.files.map { it.state })
        assertTrue(computer.arriving.isEmpty())
        assertFalse(room.canRetry(room.files[0].id))
        room.draft = "Read it"
        assertFalse("words never go without a file that the person still sees there", room.canSend)
        room.attach("a")
        assertEquals("no more than the computer takes with one message", 2, room.files.size)
    }

    /** It could carry its place. A computer takes a PNG, so only the phone stands between. */
    @Test fun aPictureThatCannotBeDrawnAnewDoesNotGoAsItIs() = runBlocking {
        computer.limits = LimitsRead.Takes(FileLimits(FileKind.entries.associateWith { 10_000_000L }, 4))
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2)
        assertEquals("the computer would know it", FileKind.PNG, kindOf(png))
        val room = ready()
        room.attach(png, "map.png", isPhoto = false)
        room.attach(png, "Photo.jpg", isPhoto = true)
        assertEquals(listOf(Failed(PutResult.WrongKind), Failed(PutResult.WrongKind)), room.files.map { it.state })
        assertEquals("nothing of it leaves the phone", emptyList<UUID>(), computer.arriving)
    }

    @Test fun aBrokenLineSendsTheSameFileAgain() = runBlocking {
        val room = ready()
        computer.puts += PutResult.NoAnswer
        room.attach("a")
        assertEquals(listOf(There), room.files.map { it.state })
        assertEquals("the same id", 1, computer.arriving.distinct().size)
        computer.puts += PutResult.NoRoom
        room.attach("b")
        assertEquals(Failed(PutResult.NoRoom), room.files[1].state)
        assertTrue("the person can make room at the computer", room.canRetry(room.files[1].id))
        room.retry(room.files[1].id)
        assertEquals(listOf(There, There), room.files.map { it.state })
        val first = room.files[0].id
        room.detach(first)
        assertEquals("the computer throws it away at once", listOf(first), computer.forgotten)
    }

    @Test fun everyPictureIsDrawnAnewWhereverItWasChosen() = runBlocking {
        val room = ready()
        room.attach(jpeg + 9, "a.jpg", isPhoto = false)
        room.attach("HEIC".toByteArray(), "b.heic", isPhoto = true)
        assertEquals(listOf(FileKind.JPEG, FileKind.JPEG), room.files.map { it.kind })
        assertTrue("only what the press has made leaves the phone", computer.kept.values.all { it.contentEquals(jpeg) })
    }

    @Test fun aFileTakenAwayUnderWayIsTakenAwayThereToo() = runBlocking {
        val room = ready()
        val gate = CompletableDeferred<Unit>()
        computer.hold = gate
        val first = launch { room.attach("a") }
        while (computer.arriving.isEmpty()) yield()
        val second = launch { room.attach("b") }
        while (room.files.size < 2) yield()
        repeat(20) { yield() }
        val (one, two) = room.files.map { it.id }
        assertEquals("one after the other", listOf(one), computer.arriving)
        room.detach(two) // it has not left the phone
        room.detach(one)
        gate.complete(Unit)
        first.join()
        second.join()
        assertEquals(listOf(one), computer.forgotten)
        assertEquals(listOf(one), computer.arriving)
        assertTrue(room.files.isEmpty())
    }

    @Test fun aPageThatGoesWhileAFileIsUnderWayLeavesItToTryAgain() = runBlocking {
        val room = ready()
        computer.hold = CompletableDeferred()
        val page = launch { room.attach("a") }
        while (computer.arriving.isEmpty()) yield()
        page.cancelAndJoin()
        assertEquals("no wheel that turns for ever", listOf(Failed(PutResult.NoAnswer)), room.files.map { it.state })
        computer.hold = null
        room.retry(room.files[0].id)
        assertEquals(listOf(There), room.files.map { it.state })
        assertEquals("the same file", 1, computer.arriving.distinct().size)
    }

    /** The second one was waiting for its turn and stayed on its way for ever. */
    @Test fun aFileThatStillWaitsForItsTurnCanBeSentAgainToo() = runBlocking {
        val room = ready()
        computer.hold = CompletableDeferred()
        val page = launch { launch { room.attach("a") }; launch { room.attach("b") } }
        while (computer.arriving.isEmpty() || room.files.size < 2) yield()
        page.cancelAndJoin()
        assertEquals(listOf(Failed(PutResult.NoAnswer), Failed(PutResult.NoAnswer)), room.files.map { it.state })
        assertEquals(1, computer.arriving.size)
        computer.hold = null
        for (file in room.files) room.retry(file.id)
        assertEquals(listOf(There, There), room.files.map { it.state })
        room.draft = "Read them"
        assertTrue(room.canSend)
    }

    /** One that waits and goes must not open the way for a third one while the first is still under way. */
    @Test fun whoLeavesTheQueueDoesNotLetTwoGoAtOnce() = runBlocking {
        val room = ready()
        val gate = CompletableDeferred<Unit>()
        computer.hold = gate
        val first = launch { room.attach("a") }
        while (computer.arriving.isEmpty()) yield()
        val second = launch { room.attach("b") }
        while (room.files.size < 2) yield()
        second.cancelAndJoin()
        val again = launch { room.retry(room.files[1].id) }
        repeat(20) { yield() }
        assertEquals("one after the other", 1, computer.arriving.size)
        gate.complete(Unit)
        first.join()
        again.join()
        assertEquals(listOf(There, There), room.files.map { it.state })
    }

    @Test fun filesStayWithTheDraftAndComeBackWithTheWords() = runBlocking {
        val one = ready(State.WORKING)
        one.attach("a")
        val id = one.files[0].id
        val two = room(State.WORKING) // the app was ended in between
        assertEquals(listOf(id), two.files.map { it.id })
        two.look()
        two.draft = "Read it"
        two.send()
        assertTrue("they wait with the words", two.files.isEmpty())
        two.takeBack()
        assertEquals(listOf(id), two.files.map { it.id })
        assertEquals("Read it", two.draft)
        computer.kept.clear()
        two.update(reach, State.IDLE)
        two.send()
        assertEquals(Fate.Failed(Failure.NO_FILE), two.fate)
        two.takeBack()
        assertTrue(two.files.isEmpty())
        assertEquals("Read it", two.draft)
    }

    @Test fun anOlderComputerIsAskedOnceAndABrokenLineAgain() = runBlocking {
        computer.limits = LimitsRead.Lost
        val room = ready()
        room.look()
        assertEquals(2, computer.askedForLimits)
        computer.limits = LimitsRead.TakesNone
        room.look()
        room.look()
        assertEquals(3, computer.askedForLimits)
        assertNull(room.limits)
        assertEquals(0, room.placesLeft)
    }

    @Test fun theBytesSayWhatAFileIs() {
        assertEquals(FileKind.JPEG, kindOf(jpeg))
        assertEquals(FileKind.PDF, kindOf("%PDF-1.7".toByteArray()))
        assertEquals(FileKind.TEXT, kindOf("Şğü 🐝".toByteArray()))
        assertNull(kindOf(byteArrayOf(0xC3.toByte(), 0x28)))
        assertNull(kindOf(ByteArray(0)))
    }

    @Test fun everyAnswerToAFileHasItsMeaning() {
        val id = UUID.fromString("0B2E9C54-6D1A-4F0E-9A57-3C1D2E4F5A6B")
        fun result(name: String, why: String? = null, of: UUID = id): PutResult {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
            return PutResult.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").also { if (why != null) it.put("why", why) }.toString().toByteArray()), of)
        }
        assertEquals(PutResult.There, result("file"))
        assertEquals("the answer to another file", PutResult.NotAllowed, result("file", of = UUID.randomUUID()))
        assertEquals(PutResult.HasPlace, result("bad-file", "place"))
        assertEquals(PutResult.WrongKind, result("bad-file", "kind"))
        assertEquals("the same bytes once more", PutResult.NoAnswer, result("bad-file", "broken"))
        assertEquals(PutResult.TooLong, result("too-long"))
        assertEquals(PutResult.NoRoom, result("no-room"))
        assertEquals(PutResult.Busy, result("busy"))
        assertEquals(PutResult.Clock, result("clock"))
        assertEquals(PutResult.NotAllowed, result("bad-request"))
    }
}
