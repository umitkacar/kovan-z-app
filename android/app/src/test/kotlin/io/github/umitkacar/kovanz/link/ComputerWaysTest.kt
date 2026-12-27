package io.github.umitkacar.kovanz.link

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.agents.BeginResult
import io.github.umitkacar.kovanz.agents.CloseResult
import io.github.umitkacar.kovanz.agents.FoldersRead
import io.github.umitkacar.kovanz.board.ListRead
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Happened
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.TooLate
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.happened.HappenedRead
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.search.LinesRead
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.GivenResult
import io.github.umitkacar.kovanz.talk.KeptRead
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
import org.json.JSONObject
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
        listOf(ways.latest(her), ways.limits(), ways.say("x", her, id, emptyList()), ways.put(ByteArray(1), "x", id), ways.stop("1", her, id), ways.read(), ways.give("x", "p", id, emptyList(), Tap(0)), ways.drop("t"), ways.forget("t"), ways.lines(her), ways.happened(null), ways.board(), ways.feed()).also { ways.forget(id) }
    }

    private fun others(tasks: TasksRead, happened: HappenedRead, list: ListRead<Nothing>) = listOf(tasks, GiveResult.NoAnswer, RemoveResult.NO_ANSWER, RemoveResult.NO_ANSWER, LinesRead.Lost, happened, list, list)
    private fun notSent(tasks: TasksRead = TasksRead.Lost(), happened: HappenedRead = HappenedRead.Lost(), list: ListRead<Nothing> = ListRead.Lost()) = listOf(TalkRead.Lost, LimitsRead.Lost, SayResult.NotSent, PutResult.NoAnswer, StopResult.NOT_SENT) + others(tasks, happened, list)
    private fun open(fault: Notice? = null) = listOf(TalkRead.Lost, LimitsRead.Lost, SayResult.NoAnswer, PutResult.NoAnswer, StopResult.NO_ANSWER) + others(TasksRead.Lost(fault), HappenedRead.Lost(fault), ListRead.Lost(fault))
    /** Without a signature nothing was sent, and the page says what is wrong with the phone. While nobody looks, no list changes. */
    private fun unsigned(why: NoSignature.Why) = (if (why == NoSignature.Why.AWAY) notSent(TasksRead.Unasked, HappenedRead.Unasked, ListRead.Unasked) else Notice(when (why) {
        NoSignature.Why.NO_SCREEN_LOCK -> R.string.needs_screen_lock
        NoSignature.Why.NOT_RELEASED -> R.string.unlock_once
        NoSignature.Why.LOST -> R.string.key_lost
        else -> R.string.could_not_sign
    }).let { notSent(TasksRead.Lost(it), HappenedRead.Lost(it), ListRead.Lost(it)) })
        .map { if (it == GiveResult.NoAnswer) GiveResult.Unsigned else if (it == RemoveResult.NO_ANSWER) RemoveResult.UNSIGNED else it }

    @Test fun onlyTheWordOfThePersonSaysNow() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        val ways = ComputerWays { call -> bodies += JSONObject(String(call.body)); Reply.read(200, """{"version":2,"result":"sent"}""".toByteArray()) }
        val file = UUID.randomUUID()
        assertEquals(listOf(SayResult.Sent, SayResult.Sent), listOf(ways.say("x", her, id, listOf(file)), ways.sayNow("x", her, id, listOf(file), Tap(0))))
        assertEquals(listOf(false, true), bodies.map { it.optBoolean("now") })
        assertEquals("the same message, with the same file", listOf(file.toString(), file.toString()), bodies.map { it.getJSONArray("files").getString(0) })
        assertEquals(listOf(id.toString(), id.toString()), bodies.map { it.getString("id") })
    }

    /** A list that cannot be read is none, and only a computer that does not know the call is an older one. */
    @Test fun whatTheListOfThoseThatWaitMeans() = runBlocking {
        assertEquals(KeptRead.Rows(emptyList()), saying(200, """"kept":[]""").kept())
        for ((status, body) in listOf(200 to """"kept":[{"id":"x"}]""", 200 to """"rows":[]""", 503 to """"error":"busy"""", 401 to """"error":"unauthorized"""")) assertEquals(body, KeptRead.Lost, saying(status, body).kept())
        assertEquals(KeptRead.NotThere, saying(404, """"error":"not_found"""").kept())
        for (why in NoAnswer.Why.entries) assertEquals(KeptRead.Lost to DropResult.NO_ANSWER, failing(NoAnswer(why)).run { kept() to dropSaid(id) })
        assertEquals(listOf(DropResult.DROPPED, DropResult.UNKNOWN, DropResult.UNKNOWN, DropResult.NO_ANSWER, DropResult.BEGUN, DropResult.NOT_THERE, DropResult.NO_ANSWER),
            listOf(200 to """"result":"dropped"""", 200 to """"result":"unknown"""", 200 to """"result":"a word of tomorrow"""", 200 to """"result":7""", 409 to """"error":"begun"""", 404 to """"error":"not_found"""", 502 to """"error":"kovan_failed"""").map { (status, body) -> saying(status, body).dropSaid(id) })
    }

    /** The reason belongs to the last call alone: whoever is reached again, or has no line, does not read of a key. */
    @Test fun whyThePhoneDidNotSignIsKnownUntilTheNextCall() = runBlocking {
        var trouble: Exception? = null
        val ways = ComputerWays { trouble?.let { throw it }; Reply.read(404, """{"version":2,"error":"not_found"}""".toByteArray()) }
        assertEquals(null, ways.noSignature)
        for (why in NoSignature.Why.entries) for (next in listOf(null, NoAnswer(NoAnswer.Why.LINE), NoAnswer(NoAnswer.Why.NOT_SENT), NotTheContract("x"))) {
            trouble = NoSignature(why)
            ways.latest(her)
            assertEquals(why, ways.noSignature)
            trouble = next
            ways.stop("1", her, id)
            assertEquals("$why, then $next", null, ways.noSignature)
        }
    }

    @Test fun onlyWhatNeverLeftThePhoneIsCalledNotSent() {
        for (why in NoSignature.Why.entries) assertEquals(why.name, unsigned(why), words(failing(NoSignature(why))))
        for (why in NoAnswer.Why.entries) assertEquals(why.name, if (why == NoAnswer.Why.LINE) open() else notSent(), words(failing(NoAnswer(why))))
        // Something answered, and nobody understands it.
        assertEquals(open(Notice(R.string.unexpected_reply, "x")), words(failing(NotTheContract("x"))))
        assertEquals(open(), words(failing(IllegalStateException())))
    }

    /** Whether she started, or was closed, is uncertain only when the computer may have heard it. */
    @Test fun aBeginningAndAnEndThatNobodyHeardAreNoDoubt() {
        fun ends(why: Exception) = runBlocking { failing(why).run { listOf(folders(), begin("p", id, Tap(0)), close(her, "1", id, Tap(0))) } }
        for (why in NoSignature.Why.entries) assertEquals(why.name, listOf(FoldersRead.Unsigned, BeginResult.Unsigned, CloseResult.UNSIGNED), ends(NoSignature(why)))
        for (why in NoAnswer.Why.entries - NoAnswer.Why.LINE) assertEquals(why.name, listOf(FoldersRead.Lost, BeginResult.NotReached, CloseResult.NOT_REACHED), ends(NoAnswer(why)))
        for (why in listOf(NoAnswer(NoAnswer.Why.LINE), IllegalStateException())) assertEquals(listOf(FoldersRead.Lost, BeginResult.NoAnswer, CloseResult.NO_ANSWER), ends(why))
    }

    /** The words go all the same, under the same id. They only do not break off her work any more. */
    @Test fun ofATapThatIsTooOldTheMessageGoesAndItsNowDoesNot() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        val ways = ComputerWays { call -> if (call.tap != null) throw TooLate(); bodies += JSONObject(String(call.body)); Reply.read(200, """{"version":2,"result":"sent"}""".toByteArray()) }
        val keep = Keep("[x]", 5, talk = "s-1")
        assertEquals(listOf(SayResult.Sent, SayResult.Sent), listOf(ways.sayNow("x", her, id, emptyList(), Tap(0)), ways.sayKept("x", her, id, emptyList(), keep, Tap(0))))
        assertEquals(List(2) { id.toString() to false }, bodies.map { it.getString("id") to it.has("now") })
        assertEquals("it can still be kept for her", listOf(false, true), bodies.map { it.has("keep") })
        assertEquals("nothing was started, ended or allowed", listOf(BeginResult.Late, GiveResult.Late, CloseResult.LATE, AnswerResult.LATE), listOf(ways.begin("p", id, Tap(0)), ways.give("x", "p", id, emptyList(), Tap(0)), ways.close(her, "1", id, Tap(0)), ways.answer(1, "a", her, id, Tap(0))))
        assertEquals("a no is said", AnswerResult.SENT, ways.answer(2, "a", her, id, null))
    }

    @Test fun theEndOfThePageIsTheOnlyThingThrown() {
        val ways = failing(CancellationException())
        for (call in listOf<suspend () -> Any?>({ ways.latest(her) }, { ways.limits() }, { ways.say("x", her, id, emptyList()) }, { ways.put(ByteArray(1), "x", id) }, { ways.forget(id) }, { ways.stop("1", her, id) }, { ways.read() }, { ways.give("x", "p", id, emptyList(), Tap(0)) }, { ways.drop("t") }, { ways.forget("t") }, { ways.lines(her) }, { ways.commands(her) }, { ways.answer(1, "a", her, id, Tap(0)) }))
            assertThrows(CancellationException::class.java) { runBlocking { call() } }
        // An answer without a signature gives the choice back to the person.
        assertThrows(NoSignature::class.java) { runBlocking { failing(NoSignature(NoSignature.Why.AWAY)).answer(1, "a", her, id, Tap(0)) } }
        for (why in listOf(NoAnswer(NoAnswer.Why.LINE), NotTheContract("x"), IllegalStateException())) assertEquals(AnswerResult.NO_ANSWER, runBlocking { failing(why).answer(1, "a", her, id, Tap(0)) })
    }

    @Test fun everyWordAboutAnAnswerKeepsItsMeaning() {
        fun read(status: Int, body: String) = runBlocking { saying(status, body).answer(1, "a", her, id, Tap(0)) }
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

    /** Whoever answers is not out of reach, on no page. */
    private val faults = listOf(
        Triple(502, "kovan_failed", Notice(R.string.check_kovan_off)), Triple(401, "clock", Notice(R.string.check_clock)), Triple(401, "unauthorized", Notice(R.string.phone_not_known_now)),
        Triple(400, "bad_request", Notice(R.string.server_error, "400: bad request")), Triple(503, "busy", Notice(R.string.computer_is_busy)), Triple(500, "a_word_of_tomorrow", Notice(R.string.server_error, "500")),
    )

    @Test fun anOlderComputerDoesNotTellWhatHappened() {
        fun read(status: Int, body: String) = runBlocking { saying(status, body).happened("a-1") }
        assertEquals(HappenedRead.OldHost, read(404, """"error":"not_found""""))
        for ((status, error, fault) in faults) assertEquals(error, HappenedRead.Lost(fault), read(status, """"error":"$error""""))
        assertEquals("an answer that nobody can read is not \"nothing happened\"", R.string.unexpected_reply, (read(200, """"captured_ms":1,"data":{}""") as HappenedRead.Lost).fault?.words)
        val page = read(200, """"captured_ms":9,"data":{"agents":[],"complete":true,"cursor":"a-1","more":false,"since_ms":7}""")
        assertEquals(HappenedRead.Page(Happened(emptyList(), "a-1", 7, true, false, 9)), page)
    }

    /** There is no word for any of these: whoever knows a command writes it as ever. */
    @Test fun withoutAListNothingIsKnownOfHerCommands() {
        fun read(status: Int, body: String) = runBlocking { saying(status, body).commands(her) }
        for ((status, error) in listOf(404 to "not_found", 409 to "agent_ended", 409 to "changed", 502 to "kovan_failed", 503 to "busy", 401 to "unauthorized", 500 to "x")) assertNull(error, read(status, "\"error\":\"$error\""))
        for (why in listOf(NoAnswer(NoAnswer.Why.LINE), NoSignature(NoSignature.Why.AWAY), NotTheContract("x"), IllegalStateException())) assertNull("$why", runBlocking { failing(why).commands(her) })
        assertNull("an answer that nobody can read", read(200, "\"data\":{}"))
        assertEquals("she is not Claude Code", emptyList<HerCommand>(), read(200, "\"data\":{\"commands\":[]}"))
    }

    /** Two real files on the real computer, one of its owner and one that came with the project. */
    @Test fun herCommandsComeFromTheRealComputer() = runBlocking {
        val keys = SoftKeys()
        val store = PairedStore(File(folder.root, "computer.json"))
        val paired = Pairer(keys, store, every = 100.milliseconds).pair(Offer.read(computer.ask("pair").getString("link")), "p") { computer.ask("y") }
        computer.ask("agent")
        computer.ask("works git@example.org:bees/garden.git")
        computer.ask("knows")
        val line = Computer(paired, keys, store)
        var agent: AgentId? = null
        // The computer looks at its panes now and then.
        for (n in 1..50) { agent = Session.all(line.ask(Call.agents())).flatMap { it.panes }.firstNotNullOfOrNull { it.reach?.agent } ?: agent; if (agent != null) break; Thread.sleep(200) }
        assertEquals(listOf(
            HerCommand("release", "Builds the app.", "[version]", HerCommand.Origin.PROJECT), HerCommand("review", "Reads the changes.", null, HerCommand.Origin.OWNER),
        ), ComputerWays(line::ask).commands(agent!!))
    }

    /** Each no of the two lists says something else, and only before a message a place can be gone. */
    @Test fun whyThereIsNoList() {
        fun reads(status: Int, body: String) = runBlocking { saying(status, body).run { listOf(board(), feed(), feed(after = "1-2"), feed(before = "m")) } }
        fun read(status: Int, body: String) = reads(status, body).distinct().single()
        for ((status, error, no) in listOf(Triple(404, "not_found", ListRead.No.NONE), Triple(409, "no_board", ListRead.No.UNREADABLE), Triple(503, "busy", ListRead.No.BUSY),
            Triple(409, "no_talk", ListRead.Lost(Notice(R.string.server_error, "409: no talk"))), Triple(404, "x", ListRead.Lost(Notice(R.string.server_error, "404")))) + faults.filter { it.first != 400 && it.first != 503 }.map { (status, error, fault) -> Triple(status, error, ListRead.Lost(fault)) })
            assertEquals(error, no, read(status, """"error":"$error""""))
        assertEquals(List(3) { ListRead.Lost(Notice(R.string.server_error, "400: bad request")) } + ListRead.No.NO_PLACE, reads(400, """"error":"bad_request""""))
        assertEquals("an answer that nobody can read is no empty list", List(4) { R.string.unexpected_reply }, reads(200, """"captured_ms":1,"data":{}""").map { (it as ListRead.Lost).fault?.words })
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
        assertEquals("it may have heard everything", open(), words(gone))
        assertEquals(AnswerResult.NO_ANSWER, gone.answer(1, "a", her, id, Tap(0)))
        assertEquals("nobody listens there", notSent(), words(ways(1)))
        computer.ask("odd gone")
        for (why in NoSignature.Why.entries - NoSignature.Why.LOST) {
            keys.refusal = why
            assertEquals(why.name, unsigned(why), words(gone))
        }
        assertEquals("nothing went out unsigned", 0, computer.ask("heard").getJSONArray("heard").length())
    }

    @Test fun anOlderComputerKnowsNoTasks() {
        fun read(status: Int, error: String) = runBlocking { saying(status, """"error":"$error"""").read() }
        assertEquals(TasksRead.OldHost, read(404, "not_found"))
        for ((status, error, fault) in faults) assertEquals(error, TasksRead.Lost(fault), read(status, error))
    }

    @Test fun theTasksOfTheRealComputerAreRead() = runBlocking {
        val keys = SoftKeys()
        val store = PairedStore(File(folder.root, "computer.json"))
        val paired = Pairer(keys, store, every = 100.milliseconds).pair(Offer.read(computer.ask("pair").getString("link")), "p") { computer.ask("y") }
        val ways = ComputerWays(Computer(paired, keys, store)::ask)
        val read = ways.read()
        assertEquals("$read", emptyList<Any>(), (read as TasksRead.Page).tasks)
        assertEquals(GiveResult.NoProject, ways.give("x", "3f2a9c1e5b7d4860", id, emptyList(), Tap(SystemClock.elapsedRealtime())))
        assertEquals("an empty text is none", GiveResult.BadText, ways.give("", "3f2a9c1e5b7d4860", UUID.randomUUID(), emptyList(), Tap(SystemClock.elapsedRealtime())))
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
        val model = AppModel(app, slow).endsWithItsTest()
        waitsUntil { model.isKnown }
        assertNull(model.reading.beganMs)
        val readings = MainScope().launch { model.follow(model.computer!!) }
        waitsUntil { model.reading.link == HiveReading.Link.LIVE }
        readings.cancel()
        assertTrue("asked for at ${model.reading.beganMs}, signed at $signedMs", model.reading.beganMs!! <= signedMs!!)
    }
}
