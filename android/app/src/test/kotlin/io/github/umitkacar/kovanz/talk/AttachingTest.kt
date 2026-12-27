package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.snapshots.Snapshot
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal.Why
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.FileBasket.About
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment.State.Coming
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment.State.Failed
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment.State.Going
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment.State.There
import io.github.umitkacar.kovanz.talk.TalkRoom.Failure
import io.github.umitkacar.kovanz.talk.TalkRoom.Fate
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
        /** So many files arrive, and the answer does not. */
        var lost = 0

        override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage("r", "c", emptyList(), false, null))
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult {
            if (files.any { it !in kept }) return SayResult.NoFile
            went += files
            return SayResult.Sent
        }
        override suspend fun sayKept(text: String, agent: AgentId, id: UUID, files: List<UUID>, keep: Keep, now: Tap?) = SayResult.Taken(Kept.Waits(Why.WORKING, Long.MAX_VALUE))
        override suspend fun dropSaid(id: UUID) = DropResult.DROPPED
        override suspend fun limits(): LimitsRead { askedForLimits += 1; return limits }
        override suspend fun put(bytes: ByteArray, name: String, id: UUID): PutResult {
            arriving += id
            hold?.await()
            puts.removeFirstOrNull()?.let { return it }
            kept[id] = bytes
            return if (lost-- > 0) PutResult.NoAnswer else PutResult.There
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

    /** The field is free while a message waits at the computer, so there may be others when it comes back. */
    @Test fun filesThatComeBackToOthersMayBeTooMany() = runBlocking {
        val room = room(State.WORKING).also { it.update(reach.copy(keeps = true), State.WORKING); it.look() }
        room.attach("a")
        room.attach("b")
        room.draft = "one"
        room.send("[Written]")
        room.attach("c")
        room.draft = "two"
        assertTrue(room.canSend)
        room.takeBack(room.newest!!)
        assertEquals("no file is lost", listOf("a.txt", "b.txt", "c.txt"), room.files.map { it.name })
        assertEquals("the computer takes two", 1 to false, room.tooMany to room.canSend)
        room.detach(room.files[0].id)
        assertEquals(0 to true, room.tooMany to room.canSend)
    }

    /** Else two buttons say "Remove Photo 1.jpg", and nobody knows which of them takes away which. */
    @Test fun aPhotoThatComesBackIsCalledUnlikeTheOneThatIsThere() = runBlocking {
        computer.limits = LimitsRead.Takes(FileLimits(mapOf(FileKind.JPEG to 1_000L, FileKind.TEXT to 1_000L), 9))
        val room = room(State.WORKING).also { it.update(reach.copy(keeps = true), State.WORKING); it.look() }
        suspend fun photo() = room.attach(jpeg, "Photo.jpg", isPhoto = true)
        repeat(2) { photo() }
        room.attach("notes")
        room.draft = "one"
        room.send("[Written]")
        photo()
        room.attach("notes")
        val (stands, document) = room.files
        assertEquals("the numbers begin anew with each message, or this shows nothing", "Photo 1.jpg", stands.name)
        room.takeBack(room.newest!!)
        assertEquals("what stood there keeps its name, and so does a document", listOf("Photo 3.jpg", "Photo 2.jpg", "notes.txt", "Photo 1.jpg", "notes.txt"), room.files.map { it.name })
        assertEquals(listOf(stands, document), room.files.takeLast(2))
        photo()
        assertEquals("Photo 4.jpg", room.files.last().name)
    }

    @Test fun theWordsWaitForWhatWasChosenAndIsNotReadYet() = runBlocking {
        val room = ready()
        room.draft = "Read it"
        val ids = room.basket.expect(listOf("a.txt", "b.txt", "c.txt").map { About(it, isPhoto = false) })
        assertEquals("no more than the computer takes with one message", 1, room.basket.settle(ids, room.mostFiles))
        assertEquals(listOf("a.txt" to Coming, "b.txt" to Coming), room.files.map { it.name to it.state })
        assertEquals(0, room.placesLeft)
        assertFalse("the words would go without them, and nobody would say so", room.canSend)
        room.send()
        assertNull(room.outgoing)
        room.basket.attach("b".toByteArray(), ids[1], isPhoto = false)
        assertEquals(listOf(Coming, There), room.files.map { it.state })
        assertFalse("one of the two is still being read", room.canSend)
        room.basket.attach("a".toByteArray(), ids[0], isPhoto = false)
        assertTrue(room.canSend)
        room.send()
        assertEquals("both, in the order of the choice", listOf(ids.take(2)), computer.went)
    }

    @Test fun whatCannotBeReadOrWasTakenAwayGivesItsPlaceBack() = runBlocking {
        val room = ready()
        room.draft = "Read it"
        val ids = room.basket.expect(listOf("a.txt", "b.txt").map { About(it, isPhoto = false) })
        room.basket.attach(null, ids[0], isPhoto = false)
        assertEquals(listOf(ids[1]), room.files.map { it.id })
        room.detach(ids[1])
        room.basket.attach("b".toByteArray(), ids[1], isPhoto = false)
        assertTrue("the person took it away before it was read", room.files.isEmpty())
        assertTrue(room.canSend)
        assertEquals("and it never left the phone", emptyList<UUID>(), computer.arriving)
    }

    /** Only Android: it ends the app while the person writes to somebody else. What had not arrived is gone, and the person has to hear of it. */
    @Test fun whatHadNotArrivedIsSaidOnceWhenTheAppComesBack() = runBlocking {
        val room = ready()
        room.attach("notes")
        val (_, lost, large) = room.basket.expect(listOf("a.txt", "b.txt", "large.txt").map { About(it, isPhoto = false) })
        room.basket.attach("x".repeat(2_000).toByteArray(), large, isPhoto = false)
        assertEquals("one is too large for ever", listOf(There, Coming, Coming, Failed(PutResult.TooLong)), room.files.map { it.state })
        room.save()
        val next = room()
        assertEquals(listOf("notes.txt") to 2, next.files.map { it.name } to next.notArrived)
        next.save()
        assertEquals("once", 0, room().notArrived)
        // It arrived or the person took it away: nothing is missing, although nobody wrote a word meanwhile.
        room.detach(lost)
        room.basket.attach("a".toByteArray(), room.files[1].id, isPhoto = false)
        assertEquals(listOf("notes.txt", "a.txt") to 0, room().let { it.files.map { file -> file.name } to it.notArrived })
    }

    /** Another computer is opened: one was on its way, and nobody had read the other two. The page writes its note behind that. */
    @Test fun whoeverIsBrokenOffAmongThreeFilesHearsOfAllThree() = runBlocking {
        computer.limits = LimitsRead.Takes(FileLimits(mapOf(FileKind.TEXT to 1_000L), 3))
        val room = ready()
        val her = HerRoom(room, ComputerWays { error("nobody asks") }, this)
        her.isShown = true
        computer.hold = CompletableDeferred()
        val way = launch { her.bring(listOf("a.txt", "b.txt", "c.txt").map { Picked(it) }) }
        while (computer.arriving.isEmpty()) yield()
        assertEquals(listOf(Going, Coming, Coming), room.files.map { it.state })
        way.cancelAndJoin()
        room.save()
        val next = room()
        assertEquals(3, next.notArrived)
        next.save()
        assertEquals("once", 0, room().notArrived)
    }

    /** The computer says it while the phone still reads: then no kind is right, and the file does not leave without a word. */
    @Test fun aComputerThatTakesNoneAnyMoreIsSaidBesideTheFile() = runBlocking {
        val room = ready()
        val id = room.basket.expect(listOf(About("a.txt", isPhoto = false))).single()
        computer.limits = LimitsRead.TakesNone
        room.basket.ask()
        room.basket.attach("a".toByteArray(), id, isPhoto = false)
        assertEquals(listOf(Failed(PutResult.WrongKind)) to emptyList<UUID>(), room.files.map { it.state } to computer.arriving)
    }

    /** Only Android: the page of the system can bring something back while my last message still waits. */
    @Test fun whatIsChosenWhileAMessageWaitsIsForTheNextOne() = runBlocking {
        val room = ready(State.WORKING)
        val her = HerRoom(room, ComputerWays { error("nobody asks") }, this)
        her.isShown = true
        room.draft = "First"
        room.send()
        val way = launch { her.bring(listOf(Picked("a.txt"))) }
        repeat(20) { yield() }
        assertEquals(listOf("a.txt" to Coming) to emptyList<UUID>(), room.files.map { it.name to it.state } to computer.arriving)
        room.takeBack()
        Snapshot.sendApplyNotifications()
        way.join()
        assertEquals(listOf(There) to null, room.files.map { it.state } to her.leftOut)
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

    /** It lies at the computer, and nobody here has heard of it. */
    @Test fun aFileWhoseAnswerWasLostIsTakenAwayThereToo() = runBlocking {
        val room = ready()
        computer.lost = FileBasket.TRIES
        room.attach("a")
        val id = room.files.single().id
        assertEquals(Failed(PutResult.NoAnswer) to setOf(id), room.files.single().state to computer.kept.keys.toSet())
        room.detach(id)
        assertEquals(listOf(id) to emptySet<UUID>(), computer.forgotten to computer.kept.keys.toSet())
    }

    /** A later no speaks of its own try alone. */
    @Test fun norDoesALaterNoKeepItThere() = runBlocking {
        val room = ready()
        computer.puts += List(FileBasket.TRIES) { PutResult.NoAnswer } + PutResult.NoRoom
        room.attach("a")
        val id = room.files.single().id
        room.retry(id)
        assertEquals(Failed(PutResult.NoRoom), room.files.single().state)
        room.detach(id)
        assertEquals(listOf(id), computer.forgotten)
    }

    @Test fun whoeverTakesItAwayBeforeItsNextTryTakesItAwayThereToo() = runBlocking {
        val room = ready()
        computer.lost = FileBasket.TRIES
        room.attach("a")
        val id = room.files.single().id
        val gate = CompletableDeferred<Unit>()
        computer.hold = gate
        val other = launch { room.attach("b") }
        while (computer.arriving.last() == id) yield()
        val again = launch { room.retry(id) }
        while (room.files.first().state != Going) yield()
        room.detach(id)
        gate.complete(Unit)
        other.join()
        again.join()
        assertEquals(listOf(id), computer.forgotten)
        assertEquals(listOf("b.txt" to There), room.files.map { it.name to it.state })
    }

    @Test fun whatTheComputerDidNotTakeIsAskedForNoMore() = runBlocking {
        val room = ready()
        computer.puts += PutResult.NoRoom
        room.attach("a")
        room.detach(room.files.single().id)
        assertEquals("nothing of it is there", emptyList<UUID>(), computer.forgotten)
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
        assertEquals("the words alone, also after a restart", "Read it" to emptyList<UUID>(), room().run { look(); draft to files.map { it.id } })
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

    /** The way to add a file does not go with a short break of the line. */
    @Test fun whatIsKnownOfTheFilesOutlivesABrokenLine() = runBlocking {
        val room = ready()
        val known = room.limits
        assertEquals(2, known?.withWords)
        computer.limits = LimitsRead.Lost
        assertFalse(room.basket.ask())
        assertEquals(known to true, room.limits to room.basket.hasSaid)
        assertEquals(2, room.placesLeft)
    }

    /** The computer takes one file at a time. The same file goes again by itself, some times, and then the person has the word. */
    @Test fun aBusyComputerIsAskedAgainForTheSameFile() = runBlocking {
        val room = ready()
        computer.puts += listOf(PutResult.Busy, PutResult.Busy)
        room.attach("a")
        assertEquals(listOf(There), room.files.map { it.state })
        assertEquals(List(3) { room.files[0].id }, computer.arriving)
        computer.arriving.clear()
        computer.puts += List(FileBasket.TRIES) { PutResult.Busy }
        room.attach("b")
        assertEquals(Failed(PutResult.Busy), room.files[1].state)
        assertEquals(FileBasket.TRIES, computer.arriving.size)
        assertTrue(room.canRetry(room.files[1].id))
    }

    @Test fun theBytesSayWhatAFileIs() {
        assertEquals(FileKind.JPEG, kindOf(jpeg))
        assertEquals(FileKind.PDF, kindOf("%PDF-1.7".toByteArray()))
        assertEquals(FileKind.TEXT, kindOf("Şğü 🐝".toByteArray()))
        assertNull(kindOf(byteArrayOf(0xC3.toByte(), 0x28)))
        assertNull(kindOf(ByteArray(0)))
    }

    /** It is read in pieces, and a sign can stand across the end of one. */
    @Test fun aLongTextIsReadToItsEnd() {
        for (before in 8_180..8_200) {
            val text = "a".repeat(before) + "🐝ğ" + "b".repeat(20_000)
            assertEquals(FileKind.TEXT, kindOf(text.toByteArray()))
            assertNull("the last sign is broken off", kindOf(text.toByteArray() + 0xC4.toByte()))
            assertNull("one in the middle is", kindOf(text.toByteArray().also { it[before] = 'a'.code.toByte() }))
        }
    }

    /** The page would stand still while the phone looks at a text of many millions of letters. */
    @Test fun aLongTextDoesNotHoldThePageUp() = runBlocking {
        val room = ready()
        val id = room.basket.expect(listOf(About("long.txt", isPhoto = false))).single()
        val way = launch(start = CoroutineStart.UNDISPATCHED) { room.basket.attach(ByteArray(5_000_000) { 'a'.code.toByte() }, id, isPhoto = false) }
        assertEquals("the page goes on meanwhile", listOf(Coming), room.files.map { it.state })
        way.join()
        assertEquals(listOf(Failed(PutResult.TooLong)), room.files.map { it.state })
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
