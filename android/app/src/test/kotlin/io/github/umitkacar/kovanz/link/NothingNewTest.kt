package io.github.umitkacar.kovanz.link

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import java.io.File
import java.time.Duration
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A computer that says in one line that nothing is new: what the phone sends for it, and what it makes of the answer. */
@RunWith(RobolectricTestRunner::class)
class NothingNewTest {
    @get:Rule val folder = TemporaryFolder()
    @get:Rule val host = TestHost()
    private val keys = SoftKeys()
    private val store by lazy { PairedStore(File(folder.root, "computer.json")) }
    private val paired by lazy { runBlocking { Pairer(keys, store).pair(Offer.read(host.ask("pair").getString("link")), "Test phone") { host.ask("y") } } }

    /** A door that answers with these signs, see host.py. */
    private fun door(signs: String): PairedComputer = paired.copy(addresses = listOf(Address("127.0.0.1", host.ask("odd states-$signs").getInt("odd"))))
    private fun computer(signs: String) = Computer(door(signs), keys, store)
    /** The word that went along with each call for the agents. Empty: none. */
    private fun words() = host.ask("heard").getJSONArray("heard").let { all -> (0 until all.length()).map(all::getString) }
        .filter { it.startsWith("/v2/agents") }.map { it.substringAfter("state=", "") }
    private fun Computer.name() = runBlocking { look() }.sessions.single().name
    private val a = "a".repeat(22)
    private val b = "b".repeat(22)

    @Test fun theLineStandsForTheListOfBefore() {
        val computer = computer("as")
        val first = runBlocking { computer.look() }
        repeat(2) {
            val next = runBlocking { computer.look() }
            assertSame(first.sessions, next.sessions)
            assertSame(first.inbox, next.inbox)
        }
        assertEquals(listOf("", a, a), words())
    }

    /** The computer has made the lists some time ago, and says each time what its clock shows now. */
    @Test fun theListsGrowOldByTheClockOfTheComputer() {
        val computer = computer("assbse")
        assertEquals("the clock was set back at the end, and nobody is younger than in the list", listOf(0L, 3_000L, 6_000L, 0L, 3_000L, 0L), List(6) { runBlocking { computer.look() }.agedMs })
    }

    @Test fun whatIsNewComesWholeAndHasAWordOfItsOwn() {
        val computer = computer("asbs")
        assertEquals(listOf("demo", "demo", "other", "other"), List(4) { computer.name() })
        assertEquals(listOf("", a, a, b), words())
    }

    @Test fun anOlderComputerHearsWhatItHasAlwaysHeard() {
        val computer = computer("nan")
        repeat(4) { assertEquals("demo", computer.name()) }
        assertEquals("a word goes with the list that it came with", listOf("", "", a, ""), words())
    }

    /** What the line stands for is not here. */
    @Test fun aLineThatFitsToNothingIsAskedAboutOnceMore() {
        val first = computer("za")
        assertEquals("demo", first.name())
        assertEquals(listOf("", ""), words())
        val second = computer("azb")
        assertEquals(listOf("demo", "other"), List(2) { second.name() })
        assertEquals("another word than the one that was sent", listOf("", a, ""), words())
        val third = computer("z")
        assertTrue(runCatching { third.name() }.exceptionOrNull() is NotTheContract)
        assertEquals("and not for ever", listOf("", ""), words())
    }

    @Test fun aWordThatTheComputerDoesNotTakeIsForgotten() {
        val computer = computer("a4b")
        assertEquals(listOf("demo", "other"), List(2) { computer.name() })
        assertEquals(listOf("", a, ""), words())
    }

    @Test fun whoeverIsOffTheListKeepsNothing() {
        val computer = computer("aub")
        assertEquals("demo", computer.name())
        assertEquals(Refusal.Kind.UNAUTHORIZED, (runCatching { computer.name() }.exceptionOrNull() as Refused).refusal.kind)
        assertEquals("other", computer.name())
        assertEquals(listOf("", a, ""), words())
    }

    /** The app has left the front: names of a computer that is not open do not lie in the pocket. */
    @Test fun whatIsForgottenIsAskedForWhole() {
        val computer = computer("a")
        repeat(2) { assertEquals("demo", computer.name()) }
        computer.forgets()
        repeat(2) { assertEquals("demo", computer.name()) }
        assertEquals(listOf("", a, "", a), words())
    }

    /** The answer was on its way when the app left the front. */
    @Test fun whatComesAfterwardsIsNotKeptEither() {
        var during = {}
        val held = object : Keys by keys {
            override fun open(name: String) = keys.open(name).let { key -> object : PhoneKey by key { override fun sign(text: ByteArray) = key.sign(text).also { during() } } }
        }
        val computer = Computer(door("a"), held, store)
        during = { computer.forgets() }
        assertEquals("demo", computer.name())
        during = {}
        assertEquals("demo", computer.name())
        assertEquals(listOf("", ""), words())
    }

    @Test fun eachLineHasItsOwnMemory() {
        val door = door("aas")
        val (one, other) = List(2) { Computer(door, keys, store) }
        assertEquals(listOf("demo", "demo", "demo"), listOf(one, other, one).map { it.name() })
        assertEquals(listOf("", "", a), words())
    }

    private fun waitsUntil(isTrue: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isTrue() && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(5) }
        assertTrue(isTrue())
    }

    /** The phone was in the pocket, and nothing is new: the pages begin anew with the lists of before, and those are older now. */
    @Test fun whoComesBackSeesTheAgesOfNow() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        SettingsStore(app).chosen = Chosen(hasDoor = false)
        Computers(app).write(door("as"))
        val model = AppModel(app, keys).endsWithItsTest()
        waitsUntil { model.isKnown }
        // Somebody asks there too, and nobody says since when.
        fun age() = model.reading.run { age(inbox!!.items.single { it.kind == "handoff" }) }
        fun looks(until: () -> Boolean) { val readings = MainScope().launch { model.follow(model.computer!!) }; waitsUntil(until); readings.cancel() }
        looks { model.reading.link == HiveReading.Link.LIVE }
        val first = model.reading
        assertEquals("as the computer said it", 300_000L, age())
        looks { model.reading !== first }
        assertEquals("nothing new was said", a, words()[1])
        assertEquals(300_000L + 3_000 * (words().size - 1), age())
    }

    /** The page is drawn from the reading: while nothing is new it is the very same one, and yet of now. */
    @Test fun theOpenAppKeepsItsReadingAndTheReadingStaysYoung() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        SettingsStore(app).chosen = Chosen(hasDoor = false)
        Computers(app).write(door("asssb"))
        val model = AppModel(app, keys).endsWithItsTest()
        waitsUntil { model.isKnown }
        val readings = MainScope().launch { model.follow(model.computer!!) }
        waitsUntil { model.reading.link == HiveReading.Link.LIVE }
        val (first, story) = model.reading to model.story
        val (readAtMs, beganMs) = first.readAtMs!! to first.beganMs!!
        waitsUntil { words().size == 4 }
        assertEquals("nothing is new", listOf("", a, a, a), words())
        assertSame(first, model.reading)
        assertSame(story, model.story)
        assertTrue(model.reading.beganMs!! > beganMs && model.reading.readAtMs!! >= readAtMs)
        waitsUntil { model.reading !== first }
        assertEquals("other", model.reading.sessions.single().name)
        readings.cancel()
    }
}
