package io.github.umitkacar.kovanz.link

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.happened.HappenedRead
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.search.LinesRead
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.GivenResult
import io.github.umitkacar.kovanz.talk.LimitsRead
import io.github.umitkacar.kovanz.talk.PutResult
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.tasks.GiveResult
import io.github.umitkacar.kovanz.tasks.RemoveResult
import io.github.umitkacar.kovanz.tasks.TasksRead
import java.io.File
import java.time.Duration
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What an answer of the computer, or none, means for the page of an agent. */
@RunWith(RobolectricTestRunner::class)
class ComputerWaysTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val computer = TestHost()
    private val her = AgentId("1.2.3", "70.99")
    private val id = UUID.randomUUID()

    private fun saying(status: Int, body: String) = ComputerWays { Reply.read(status, """{"version":2,$body}""".toByteArray()) }
    private fun failing(why: Exception) = ComputerWays { throw why }

    /** The word for each way when no answer came: talk, limits, say, put, stop, those of the tasks, and the lines. */
    private fun words(ways: ComputerWays) = runBlocking {
        listOf(ways.latest(her), ways.limits(), ways.say("x", her, id, emptyList()), ways.put(ByteArray(1), "x", id), ways.stop("1", her, id), ways.read(), ways.give("x", "p", id, emptyList()), ways.drop("t"), ways.forget("t"), ways.lines(her), ways.happened(null)).also { ways.forget(id) }
    }

    private val others = listOf(TasksRead.Lost, GiveResult.NoAnswer, RemoveResult.NO_ANSWER, RemoveResult.NO_ANSWER, LinesRead.Lost, HappenedRead.Lost)
    private val notSent = listOf(TalkRead.Lost, LimitsRead.Lost, SayResult.NotSent, PutResult.NoAnswer, StopResult.NOT_SENT) + others
    private val open = listOf(TalkRead.Lost, LimitsRead.Lost, SayResult.NoAnswer, PutResult.NoAnswer, StopResult.NO_ANSWER) + others

    @Test fun onlyWhatNeverLeftThePhoneIsCalledNotSent() {
        for (why in NoSignature.Why.entries) assertEquals(why.name, notSent, words(failing(NoSignature(why))))
        for (why in NoAnswer.Why.entries) assertEquals(why.name, if (why == NoAnswer.Why.LINE) open else notSent, words(failing(NoAnswer(why))))
        // Something answered, and nobody understands it.
        assertEquals(open, words(failing(NotTheContract("x"))))
        assertEquals(open, words(failing(IllegalStateException())))
    }

    @Test fun theEndOfThePageIsTheOnlyThingThrown() {
        val ways = failing(CancellationException())
        for (call in listOf<suspend () -> Any?>({ ways.latest(her) }, { ways.limits() }, { ways.say("x", her, id, emptyList()) }, { ways.put(ByteArray(1), "x", id) }, { ways.forget(id) }, { ways.stop("1", her, id) }, { ways.read() }, { ways.give("x", "p", id, emptyList()) }, { ways.drop("t") }, { ways.forget("t") }, { ways.lines(her) }, { ways.answer(1, "a", her, id) }))
            assertThrows(CancellationException::class.java) { runBlocking { call() } }
        // An answer without a signature gives the choice back to the person.
        assertThrows(NoSignature::class.java) { runBlocking { failing(NoSignature(NoSignature.Why.AWAY)).answer(1, "a", her, id) } }
        for (why in listOf(NoAnswer(NoAnswer.Why.LINE), NotTheContract("x"), IllegalStateException())) assertEquals(AnswerResult.NO_ANSWER, runBlocking { failing(why).answer(1, "a", her, id) })
    }

    @Test fun everyWordAboutAnAnswerKeepsItsMeaning() {
        fun read(status: Int, body: String) = runBlocking { saying(status, body).answer(1, "a", her, id) }
        assertEquals(AnswerResult.SENT, read(200, """"result":"sent""""))
        assertEquals(AnswerResult.UNCERTAIN, read(200, """"result":"unknown""""))
        assertEquals("a word of tomorrow is no yes", AnswerResult.UNCERTAIN, read(200, """"result":"a_new_word""""))
        assertEquals(AnswerResult.ANSWERED_THERE, read(409, """"error":"question_changed","by":"desk""""))
        for (by in listOf("", ""","by":"phone"""", ""","by":"a_new_word"""")) assertEquals(by, AnswerResult.QUESTION_CHANGED, read(409, """"error":"question_changed"$by"""))
        val rest = mapOf(
            Refusal.Kind.AGENT_ENDED to AnswerResult.AGENT_ENDED, Refusal.Kind.CHANGED to AnswerResult.CHANGED, Refusal.Kind.CLOCK to AnswerResult.CLOCK,
            Refusal.Kind.REFUSED to AnswerResult.NOT_POSSIBLE, Refusal.Kind.NOT_READY to AnswerResult.NOT_POSSIBLE, Refusal.Kind.BAD_REQUEST to AnswerResult.NOT_POSSIBLE, Refusal.Kind.NOT_FOUND to AnswerResult.NOT_POSSIBLE, Refusal.Kind.UNAUTHORIZED to AnswerResult.NOT_POSSIBLE,
        )
        // Every other no leaves it open whether the answer has arrived.
        for (kind in Refusal.Kind.entries - Refusal.Kind.UNKNOWN - Refusal.Kind.QUESTION_CHANGED) assertEquals(kind.name, rest[kind] ?: AnswerResult.NO_ANSWER, read(kind.status, """"error":"${kind.name.lowercase()}""""))
        assertEquals(AnswerResult.LATE, read(409, """"error":"not_ready","why":"late""""))
        assertEquals("a reason of tomorrow: nothing was sent", AnswerResult.NOT_POSSIBLE, read(409, """"error":"not_ready","why":"a_new_word""""))
        assertEquals(AnswerResult.NO_ANSWER, read(500, """"error":"question_changed""""))
        assertEquals(AnswerResult.NO_ANSWER, read(200, """"data":{}"""))
    }

    @Test fun aTalkThatIsAnotherOneNowIsNotOneThatIsMissing() {
        fun read(status: Int, error: String) = runBlocking { saying(status, """"error":"$error"""").newer(her, "c") }
        assertEquals(TalkRead.Changed, read(409, "changed"))
        for ((status, error) in listOf(409 to "no_talk", 409 to "agent_ended", 404 to "not_found")) assertEquals(error, TalkRead.NoTalk, read(status, error))
        for ((status, error) in listOf(502 to "kovan_failed", 401 to "unauthorized", 500 to "x")) assertEquals(error, TalkRead.Lost, read(status, error))
    }

    @Test fun anOlderComputerDoesNotTellWhatHappened() {
        fun read(status: Int, body: String) = runBlocking { saying(status, body).happened("a-1") }
        assertEquals(HappenedRead.OldHost, read(404, """"error":"not_found""""))
        for ((status, error) in listOf(502 to "kovan_failed", 400 to "bad_request", 503 to "busy", 401 to "unauthorized")) assertEquals(error, HappenedRead.Lost, read(status, """"error":"$error""""))
        assertEquals("an answer that nobody can read is not \"nothing happened\"", HappenedRead.Lost, read(200, """"captured_ms":1,"data":{}"""))
        val page = read(200, """"captured_ms":9,"data":{"agents":[],"complete":true,"cursor":"a-1","more":false,"since_ms":7}""")
        assertEquals(HappenedRead.Page(Happened(emptyList(), "a-1", 7, true, false, 9)), page)
    }

    /** Whole and the very copy that the computer has named, or not at all. */
    @Test fun aFileOfHersIsShownOnlyWhenItIsTheRightOne() {
        val bytes = "Ders 2".toByteArray()
        val file = GivenFile("9d3c1f0a7b5e4d2c8a6f1e0b3c5d7f92", "Ders 2.txt", FileKind.TEXT, bytes.size.toLong(), ComputerWays.digest(bytes), 0)
        val asked = mutableListOf<Call>()
        fun read(status: Int, body: ByteArray) = runBlocking { ComputerWays({ asked += it; Answer(status, body) }, { error("no words") }).given(file) }
        assertArrayEquals(bytes, (read(200, bytes) as GivenResult.Here).bytes)
        assertEquals("/v2/given" to "id=${file.id}", asked.single().path to asked.single().query)
        assertEquals("other bytes", GivenResult.Broken, read(200, "Ders 3".toByteArray()))
        assertEquals("cut off", GivenResult.Broken, read(200, bytes.copyOf(3)))
        assertEquals(GivenResult.Gone, read(404, ByteArray(0)))
        assertEquals(GivenResult.Busy, read(503, ByteArray(0)))
        for (status in listOf(401, 409, 500, 502)) assertEquals("$status", GivenResult.NoAnswer, read(status, bytes))
        fun of(kind: FileKind, what: ByteArray, size: Int = what.size) = runBlocking { ComputerWays({ Answer(200, what) }, { error("no words") }).given(GivenFile(file.id, "x", kind, size.toLong(), ComputerWays.digest(what), 0)) }
        assertEquals("another size than the card says", GivenResult.Broken, of(FileKind.TEXT, bytes, bytes.size + 1))
        val starts = mapOf(FileKind.PDF to "%PDF-1.7".toByteArray(), FileKind.PNG to byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0), FileKind.JPEG to byteArrayOf(-1, -40, -1, -32))
        for ((kind, _) in starts) for ((other, what) in starts + (FileKind.TEXT to bytes) + (FileKind.OTHER to ByteArray(0)))
            assertEquals("$kind named, $other come", if (kind == other) "Here" else "Broken", of(kind, what).javaClass.simpleName)
        assertEquals("no text", GivenResult.Broken, of(FileKind.TEXT, byteArrayOf(-1, -40, -1)))
        assertTrue("an empty text is one", of(FileKind.TEXT, ByteArray(0)) is GivenResult.Here)
        for (why in listOf(NoAnswer(NoAnswer.Why.LINE), NoSignature(NoSignature.Why.AWAY), IllegalStateException())) assertEquals(GivenResult.NoAnswer, runBlocking { ComputerWays({ throw why }, { throw why }).given(file) })
        assertThrows(CancellationException::class.java) { runBlocking { ComputerWays({ throw CancellationException() }, { error("no words") }).given(file) } }
        assertEquals("it stays unless the computer says that it is gone", listOf(true, false, false), runBlocking { listOf(saying(200, """"result":"forgotten""""), saying(502, """"error":"kovan_failed""""), failing(NoAnswer(NoAnswer.Why.LINE))).map { it.forgetGiven(file.id) } })
    }

    @Test fun anOlderComputerTakesNoFilesAndIsNotAskedAgain() {
        fun read(status: Int, body: String) = runBlocking { saying(status, body).limits() }
        assertEquals(LimitsRead.TakesNone, read(404, """"error":"not_found""""))
        assertEquals(LimitsRead.Lost, read(503, """"error":"busy""""))
        assertEquals("limits that nobody can read", LimitsRead.TakesNone, read(200, """"limits":1"""))
    }

    /** The real line under the ways: a key that refuses, and a computer that hangs up after it has read the call. Neither may end the app. */
    @Test fun aLockedPhoneAndABrokenLineEndNothing() = runBlocking {
        val keys = SoftKeys()
        val offer = Offer.read(computer.ask("pair").getString("link"))
        fun ways(port: Int) = ComputerWays(Computer(PairedComputer(listOf(Address("127.0.0.1", port)), offer.fingerprint, "0123456789abcdef", "n", keys.make()), keys, PairedStore(File(folder.root, "$port.json")))::ask)
        val gone = ways(computer.ask("odd gone").getInt("odd"))
        assertEquals("it may have heard everything", open, words(gone))
        assertEquals(AnswerResult.NO_ANSWER, gone.answer(1, "a", her, id))
        assertEquals("nobody listens there", notSent, words(ways(1)))
        computer.ask("odd gone")
        for (why in NoSignature.Why.entries - NoSignature.Why.LOST) {
            keys.refusal = why
            assertEquals(why.name, notSent, words(gone))
        }
        assertEquals("nothing went out unsigned", 0, computer.ask("heard").getJSONArray("heard").length())
    }

    @Test fun anOlderComputerKnowsNoTasks() {
        fun read(status: Int, error: String) = runBlocking { saying(status, """"error":"$error"""").read() }
        assertEquals(TasksRead.OldHost, read(404, "not_found"))
        assertEquals(TasksRead.Lost, read(502, "kovan_failed"))
    }

    @Test fun theTasksOfTheRealComputerAreRead() = runBlocking {
        val keys = SoftKeys()
        val store = PairedStore(File(folder.root, "computer.json"))
        val paired = Pairer(keys, store, every = 100.milliseconds).pair(Offer.read(computer.ask("pair").getString("link")), "p") { computer.ask("y") }
        val ways = ComputerWays(Computer(paired, keys, store)::ask)
        val read = ways.read()
        assertEquals("$read", emptyList<Any>(), (read as TasksRead.Page).tasks)
        assertEquals(GiveResult.NoProject, ways.give("x", "3f2a9c1e5b7d4860", id, emptyList()))
        assertEquals("an empty text is none", GiveResult.BadText, ways.give("", "3f2a9c1e5b7d4860", UUID.randomUUID(), emptyList()))
    }

    /** The real computer takes the bytes that were signed, once, and forgets them when it is told so. */
    @Test fun aFileReachesTheRealComputer() = runBlocking {
        val keys = SoftKeys()
        val store = PairedStore(File(folder.root, "computer.json"))
        val paired = Pairer(keys, store, every = 100.milliseconds).pair(Offer.read(computer.ask("pair").getString("link")), "p") { computer.ask("y") }
        val ways = ComputerWays(Computer(paired, keys, store)::ask)
        val takes = ways.limits() as LimitsRead.Takes
        assertTrue("$takes", takes.limits.withWords > 0 && takes.limits.largest.isNotEmpty())
        val words = "Good morning, a/b".toByteArray()
        assertEquals(PutResult.There, ways.put(words, "Günaydın & co.txt", id))
        assertEquals("the same one again is the same file", PutResult.There, ways.put(words, "Günaydın & co.txt", id))
        assertEquals("other bytes under its id are not", PutResult.NotAllowed, ways.put("else".toByteArray(), "x.txt", id))
        assertEquals("the computer looks at the bytes", PutResult.WrongKind, ways.put(byteArrayOf(0, 1, 2, 0), "x.txt", UUID.randomUUID()))
        ways.forget(id)
        assertEquals("forgotten, and the same one may come again", PutResult.There, ways.put(words, "x.txt", id))
        val nobody = AgentId("4242.1797800000.0.0.0.4250", "4260.1797800100000000")
        val word = ways.say("x", nobody, UUID.randomUUID(), emptyList())
        assertTrue("nobody is there: $word", word in listOf(SayResult.AgentEnded, SayResult.Changed))
        computer.ask("revoke")
        assertEquals(SayResult.TakenOff, ways.say("x", nobody, UUID.randomUUID(), emptyList()))
    }

    private fun waitsUntil(isTrue: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isTrue() && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(5) }
        assertTrue(isTrue())
    }

    /** What she does can change while the call is on its way: the reading is as old as the question. */
    @Test fun aReadingKnowsWhenItWasAskedFor() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val keys = SoftKeys()
        var signedMs: Long? = null
        val slow = object : Keys by keys {
            override fun open(name: String): PhoneKey {
                val key = keys.open(name)
                return object : PhoneKey by key {
                    override fun sign(text: ByteArray): ByteArray { signedMs = SystemClock.elapsedRealtime(); SystemClock.sleep(700); return key.sign(text) }
                }
            }
        }
        val offer = Offer.read(computer.ask("pair").getString("link"))
        val store = Computers(app)
        val pairing = MainScope().launch { Pairer(keys, store, every = 100.milliseconds).pair(offer, "p") { computer.ask("y") } }
        waitsUntil { pairing.isCompleted }
        SettingsStore(app).chosen = Chosen(hasDoor = false)
        val model = AppModel(app, slow)
        waitsUntil { model.isKnown }
        assertNull(model.reading.beganMs)
        val readings = MainScope().launch { model.follow(model.computer!!) }
        waitsUntil { model.reading.link == HiveReading.Link.LIVE }
        readings.cancel()
        assertTrue("asked for at ${model.reading.beganMs}, signed at $signedMs", model.reading.beganMs!! <= signedMs!!)
    }
}
