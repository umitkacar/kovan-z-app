package io.github.umitkacar.kovanz.link

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What the hive does with the readings of a computer, and when it keeps still. */
@RunWith(RobolectricTestRunner::class)
class HiveOfTheModelTest {
    init { Joy.opening = { OpeningRun.Kind.MOVES } }
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("agents.json").readText()).getJSONObject("reply")
    private val all = Session.all(Reply.read(200, reply.getJSONObject("body").toString().toByteArray()))

    /** Her alone, in [state]. */
    private fun she(state: Pane.State) = all.map { s -> s.copy(panes = s.panes.filter { it.id == "%0" }.map { it.copy(state = state) }) }

    private fun model(hasDoor: Boolean = false, keys: Keys = this.keys, at: Address = Address("127.0.0.1", 1), fingerprint: String = "ab".repeat(32)): AppModel {
        SettingsStore(app).chosen = Chosen(hasDoor = hasDoor)
        Computers(app).write(PairedComputer(listOf(at), fingerprint, "0123456789abcdef", "home", this.keys.make()))
        val model = AppModel(app, keys)
        waitsUntil { model.isKnown }
        return model
    }
    private fun waitsUntil(isTrue: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isTrue() && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(5) }
        assertTrue(isTrue())
    }
    /** It stands there and cannot be read. Renaming [aside] to [file] brings it back in one step: between two of them a reading would find no pairing at all. */
    private fun cannotBeRead(file: File, aside: File) {
        assertTrue(file.renameTo(aside))
        Files.createSymbolicLink(file.toPath(), app.noBackupFilesDir.toPath())
    }

    /** A phone whose pairing cannot be read yet must not look like one that has none. */
    @Test fun aPairingThatCannotBeReadYetIsWaitedFor() {
        val one = PairedComputer(listOf(Address("127.0.0.1", 1)), "ab".repeat(32), "0123456789abcdef", "home", keys.make())
        Computers(app).write(one)
        val file = File(app.noBackupFilesDir, "computers/${one.id}/computer.json")
        val aside = File(app.noBackupFilesDir, "aside")
        cannotBeRead(file, aside)
        val model = AppModel(app, keys)
        repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(10) }
        assertEquals("nothing is said yet", false to null, model.isKnown to model.computer)
        assertTrue(aside.renameTo(file))
        waitsUntil { model.isKnown }
        assertEquals(one.key, model.computer!!.key)
        assertEquals("and its key is there", setOf(one.key), keys.pairs.keys)
    }

    /** With another one that can be read the phone does not stand still for it. */
    @Test fun besideAnotherOneItIsNotWaitedForLong() {
        fun one(n: Int) = PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also { Computers(app).write(it) }
        val (first, second) = one(1) to one(2)
        val file = File(app.noBackupFilesDir, "computers/${second.id}/computer.json")
        val aside = File(app.noBackupFilesDir, "aside")
        cannotBeRead(file, aside)
        val model = AppModel(app, keys)
        waitsUntil { model.isKnown }
        assertEquals(first.id to listOf(first.id), model.computer!!.id to model.paired.map { it.id })
        assertTrue("it stands there still", Computers(app).store(second.id).isThere)
        assertEquals(setOf(first.key, second.key), keys.pairs.keys)
        val line = model.tasks
        assertTrue(aside.renameTo(file))
        waitsUntil { model.paired.size == 2 }
        assertEquals("nobody has to pair it anew", listOf(first.id, second.id), model.paired.map { it.id })
        assertEquals("it was open last, but the page does not change under the hand", first.id, model.computer!!.id)
        assertTrue("and what is open is not opened anew", line === model.tasks)
    }

    private fun AppModel.sheFinishes() { hears(she(Pane.State.WORKING), 1_000); hears(she(Pane.State.DONE), 4_000) }

    @Test fun finishedWorkIsDancedFor() {
        val model = model()
        model.joy.opened()
        model.hears(she(Pane.State.DONE), 1_000)
        assertNull("what was finished before is no news", model.joy.dance.show)
        model.sheFinishes()
        assertEquals(1, model.joy.dance.show!!.who.size)
        assertEquals(1, model.story.tally.done)
    }

    /** What the page asks above the comb comes from each reading, and goes with the one who asked. */
    @Test fun whoWaitsCallsUntilSheIsAnswered() {
        val model = model()
        assertNull(model.call)
        model.hears(she(Pane.State.BLOCKED), 1_000)
        assertEquals("%0", model.call!!.pane)
        assertEquals("nobody else waits", 0, model.call!!.others)
        model.hears(all.map { s -> s.copy(panes = s.panes.reversed().map { if (it.id == "%0") it.copy(state = Pane.State.BLOCKED) else it }) }, 4_000)
        assertEquals("she keeps her place though another one waits too", "%0" to 1, model.call!!.let { it.pane to it.others })
        model.hears(she(Pane.State.WORKING), 7_000)
        assertNull(model.call)
    }

    @Test fun theInboxOfAReadingStaysUntilTheNextOne() {
        val model = model()
        val inbox = Inbox(emptyList(), emptyList(), true)
        model.hears(all, 1_000, inbox = inbox)
        assertEquals(inbox, model.reading.inbox)
        assertEquals("an old one is shown as old", inbox, model.reading.lost().inbox)
        model.hears(all, 4_000)
        assertNull("one that could not be read is no empty one", model.reading.inbox)
    }

    /** Her page over it, or a turn of the phone, is the same visit. Behind the closed door it asks nobody. */
    @Test fun oneVisitLastsUntilThePageIsLeft() {
        val model = model(hasDoor = true)
        val visit = model.visit()
        assertSame(visit, model.visit())
        val scope = MainScope()
        var ended = 0
        scope.launch { visit.refresh(); ended += 1 }
        waitsUntil { ended == 1 }
        assertEquals("nothing is read behind the door", HappenedRoom.Phase.STARTING, visit.phase)
        model.gate.remove()
        scope.launch { visit.refresh(); ended += 1 }
        waitsUntil { ended == 2 }
        assertEquals("the door is open, and nobody answers at this address", HappenedRoom.Phase.OLD, visit.phase)
        model.looked(visit)
        assertSame(visit, model.visit())
        model.leaves(visit)
        assertNotSame("the next one begins behind it", visit, model.visit())
        scope.cancel()
    }

    @Test fun nobodyDancesBehindTheClosedDoorOrDuringTheOpening() {
        val closed = model(hasDoor = true)
        closed.joy.opened()
        closed.sheFinishes()
        assertNull(closed.joy.dance.show)
        assertNotNull("the reading itself is known", closed.story.beat)
        val early = model()
        early.sheFinishes()
        assertNull(early.joy.dance.show)
    }

    /** The readings go on while the pairing is taken off, and one of them finds the key gone first. The person asked for it: nothing was lost. */
    @Test fun whoUnpairsIsNotToldThatTheKeyIsLost() {
        val overtaken = CountDownLatch(1)
        val isFirst = AtomicBoolean(true)
        val slow = object : Keys by keys {
            // As in the key store of a phone: a key that was opened before signs no more when it is gone.
            override fun open(name: String): PhoneKey {
                val key = keys.open(name)
                return object : PhoneKey by key { override fun sign(text: ByteArray) = if (name in keys.pairs) key.sign(text) else throw NoSignature(NoSignature.Why.LOST) }
            }
            override fun forget(name: String) {
                val waits = isFirst.getAndSet(false)
                keys.forget(name)
                if (waits) overtaken.await(60, TimeUnit.SECONDS)
            }
        }
        val model = model(keys = slow)
        val scope = MainScope()
        val readings = scope.launch { model.follow(model.computer!!) }
        waitsUntil { model.reading.link == HiveReading.Link.UNREACHABLE }
        model.unpair()
        waitsUntil { model.computer == null }
        waitsUntil { readings.isCompleted }
        assertEquals("this reading came first", R.string.key_lost, model.notice!!.words)
        overtaken.countDown()
        waitsUntil { model.notice!!.words == R.string.cut_off_there_too }
        assertNull(model.computer)
        scope.cancel()
    }

    /** Between two readings lie three seconds. Whoever pulls the hive down does not wait for them. */
    @Test fun aPullReadsNow() {
        val model = model()
        val scope = MainScope()
        scope.launch { model.follow(model.computer!!) }
        waitsUntil { model.reading.link == HiveReading.Link.UNREACHABLE }
        val before = SystemClock.elapsedRealtime()
        val pulls = scope.launch { repeat(4) { model.refresh() } }
        val end = System.nanoTime() + 20_000_000_000
        while (!pulls.isCompleted && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertTrue(pulls.isCompleted)
        val took = SystemClock.elapsedRealtime() - before
        assertTrue("four readings in $took ms", took < 6_000)
        scope.cancel()
    }

    /** The page about the connection asks for it. It belongs to the pairing and goes with it. */
    @Test fun theWayIsThatOfThePairing() {
        val model = model()
        assertEquals(Address("127.0.0.1", 1), model.way!!.value)
        model.unpair()
        waitsUntil { model.computer == null }
        assertNull(model.way)
    }

    /** The page that says why something does not work asks this computer, and goes with it. Nothing asks before the person does. */
    @Test fun theCheckIsThatOfThePairing() {
        val model = model()
        val check = model.check!!
        assertEquals(listOf(null, false), listOf(check.report, check.looks))
        check.open()
        waitsUntil { check.report != null }
        assertEquals("nobody is at that address", listOf(ConnectionReport.Trouble.Silent), check.report!!.troubles)
        assertEquals(listOf(ConnectionReport.Way(Address("127.0.0.1", 1), answers = false, isUsed = false)), check.report!!.ways)
        waitsUntil { !check.looks }
        keys.refusal = NoSignature.Why.LOST
        check.open()
        waitsUntil { !check.looks }
        assertNull("without a key there is nothing to say about the connection", check.report)
        assertEquals(R.string.key_lost, model.notice!!.words)
        model.unpair()
        waitsUntil { model.computer == null }
        assertNull(model.check)
    }

    /** A key that is there and never signs ends no pairing by itself. The person can end it, and pair anew. */
    @Test fun whoCanNeverSignIsTakenOffByHand() {
        val model = model()
        keys.refusal = NoSignature.Why.FAILED
        val check = model.check!!
        check.open()
        waitsUntil { !check.looks && model.notice != null }
        assertEquals(R.string.could_not_sign to 1, model.notice!!.words to Computers(app).all().size)
        model.unpair()
        waitsUntil { model.computer == null }
        assertEquals(emptyList<PairedComputer>() to emptySet<String>(), Computers(app).all() to keys.pairs.keys.toSet())
        assertNull(model.failure)
        assertEquals("the way to a new pairing is open", Computers.Arrival.FIRST, Computers.arrival(Offer.read("kovan://pair?v=1&host=127.0.0.1&port=1&fp=${"ab".repeat(32)}&code=${"c".repeat(43)}"), model.paired, model.names))
    }

    /** The page for a new agent stands above the pages, and what it knows is about this computer alone. */
    @Test fun theFolderOfTheLastStartGoesWithTheComputer() {
        val model = model()
        val page = model.beginning!!
        model.beganIn("3f2a9c1e5b7d4860")
        assertEquals("a task has a folder of its own", listOf("3f2a9c1e5b7d4860", null), listOf(model.beganIn, model.project))
        assertEquals("and it is there at the next start of the app", "3f2a9c1e5b7d4860", AppModel(app, keys).also { next -> waitsUntil { next.isKnown } }.beganIn)
        assertTrue(page === model.beginning)
        model.unpair()
        waitsUntil { model.computer == null }
        assertEquals(listOf(null, null), listOf(model.beginning, model.beganIn))
    }

    /** The pairing is whole when a computer gives no reading: nothing says that it failed, and where a person can do something, that is said. */
    @Test fun aComputerWithoutAReadingIsNoFailedPairing() {
        val folder = File(app.cacheDir, "says").apply { mkdirs() }
        fun file(name: String) = File(folder, name)
        fun run(vararg words: String) = assertEquals(words[1], 0, ProcessBuilder(*words).redirectErrorStream(true).redirectOutput(file("openssl.log")).start().waitFor())
        run("openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-pkeyopt", "ec_param_enc:named_curve", "-nodes", "-days", "1",
            "-subj", "/CN=kovan-test", "-keyout", file("key.pem").path, "-out", file("cert.pem").path)
        val certificate = file("cert.pem").inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
        file("answer").writeText("kovan-failed")
        val script = File(System.getProperty("kovanz.host")!!).resolveSibling("says.py")
        val server = ProcessBuilder("python3", script.path, file("cert.pem").path, file("key.pem").path, file("port").path, file("answer").path).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val scope = MainScope()
        try {
            waitsUntil { file("port").exists() }
            val model = model(at = Address("127.0.0.1", file("port").readText().toInt()), fingerprint = fingerprint)
            scope.launch { model.follow(model.computer!!) }
            waitsUntil { model.reading.link == HiveReading.Link.UNREACHABLE }
            assertEquals("it says what to type at the computer", Notice(R.string.check_kovan_off), model.notice)
            assertNotNull("and the phone stays paired", model.computer)
            file("answer").writeText("agents")
            waitsUntil { model.reading.link == HiveReading.Link.LIVE }
            assertNull("the next reading takes the words away", model.notice)
            file("answer").writeText("clock")
            waitsUntil { model.reading.link == HiveReading.Link.UNREACHABLE }
            assertEquals(Notice(R.string.check_clock), model.notice)
            file("answer").writeText("bad-request")
            waitsUntil { model.notice == null }
            assertEquals("the page says already that it is out of reach", HiveReading.Link.UNREACHABLE, model.reading.link)
        } finally { scope.cancel(); server.destroy() }
    }

    @Test fun whoWantsNoDanceSeesNone() {
        val model = model()
        model.joy.opened()
        model.choices.dance(false) {}
        model.sheFinishes()
        assertNull(model.joy.dance.show)
    }
}
