package io.github.umitkacar.kovanz.link

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.happened.SeenMark
import io.github.umitkacar.kovanz.hive.SeenEnds
import io.github.umitkacar.kovanz.link.Computers.Arrival
import io.github.umitkacar.kovanz.link.Computers.Folder
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the phone keeps of each computer, and that nothing of one ever touches another (ComputersTests of the iPhone app). */
@RunWith(RobolectricTestRunner::class)
class ComputersTest {
    @get:Rule val place = TemporaryFolder()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val kept = app.getSharedPreferences("computers", Context.MODE_PRIVATE)
    private val tasks = app.getSharedPreferences("tasks", Context.MODE_PRIVATE)
    private val computers by lazy { Computers(place.root, kept) }
    private val old by lazy { PairedStore(File(place.root, "computer.json")) }

    @Before fun nothingIsKept() { kept.edit { clear() }; tasks.edit { clear() } }

    private fun id(n: Int) = "%064x".format(n)
    private fun one(n: Int, name: String = "computer $n", host: String = "192.168.0.$n", key: String = "key-$n") = PairedComputer(listOf(Address(host, 8765)), id(n), "0123456789abcdef", name, key)
    private fun draft(memory: TalkMemory) = memory.load("her").draft
    private fun writes(memory: TalkMemory, words: String) = assertTrue(memory.save(TalkMemory.Note(draft = words), "her"))

    // ---- from the time of one computer

    @Test fun theOneOfBeforeMovesWithAllThatWasWritten() {
        old.write(one(1))
        writes(TalkMemory(File(place.root, "talk")), "half a sentence")
        tasks.edit { putString("project", "garden"); putString("agent", "letters") }
        assertEquals("it counts before it has moved", listOf(one(1)), computers.all())
        computers.moveOld(tasks)
        assertEquals(listOf(one(1)) to one(1), computers.all() to computers.open())
        assertEquals("half a sentence", draft(computers.memory(id(1))))
        assertEquals("garden" to "letters", computers.last(Folder.TASK, id(1)) to computers.last(Folder.AGENT, id(1)))
        assertFalse("nothing is left in the old place", old.isThere || File(place.root, "talk").exists() || tasks.all.isNotEmpty())
        computers.write(one(2))
        computers.moveOld(tasks)
        assertTrue(computers.sweep())
        assertEquals("once is enough", listOf(1, 2).map(::one) to "half a sentence", computers.all() to draft(computers.memory(id(1))))
    }

    /** The phone goes dark, or a file is in the way: the pairing is there all the same, once, and the next start goes on. */
    @Test fun whatCannotMoveCountsWhereItIs() {
        old.write(one(1))
        writes(TalkMemory(File(place.root, "talk")), "half a sentence")
        val inTheWay = File(place.root, "computers/${id(1)}/talk").apply { parentFile!!.mkdirs(); writeText("x") }
        computers.moveOld(tasks)
        assertEquals(listOf(one(1)), computers.all())
        assertTrue(old.isThere)
        assertEquals("nothing that was written is lost", "half a sentence", draft(TalkMemory(File(place.root, "talk"))))
        assertTrue(computers.sweep())
        assertEquals("and nobody sweeps it away", "half a sentence", draft(TalkMemory(File(place.root, "talk"))))
        inTheWay.delete()
        computers.moveOld(tasks)
        assertEquals(false to "half a sentence", old.isThere to draft(computers.memory(id(1))))
    }

    /** Every place where the phone can go dark while the old entry moves, as it leaves the files. The next start brings all of it over, once. */
    @Test fun aMoveThatWasBrokenOffGoesOnWhereItStopped() {
        val new = File(place.root, "computers/${id(1)}")
        val steps = listOf<Pair<String, () -> Unit>>(
            "the folder alone" to { new.mkdirs() },
            "the pairing stands in both places" to { computers.store(id(1)).write(one(1)) },
            "half of the words" to { File(new, "talk").mkdirs(); val note = File(place.root, "talk").listFiles()!!.minBy { it.name }; assertTrue(note.renameTo(File(new, "talk/${note.name}"))) },
            "all of the words" to { for (note in File(place.root, "talk").listFiles()!!) assertTrue(note.renameTo(File(new, "talk/${note.name}"))) },
            "the old folder is gone too" to { assertTrue(File(place.root, "talk").delete()) },
        )
        for (last in steps.indices) {
            place.root.listFiles()!!.forEach { it.deleteRecursively() }
            kept.edit { clear() }
            tasks.edit { putString("project", "garden") }
            old.write(one(1))
            TalkMemory(File(place.root, "talk")).run { for (her in listOf("her", "another", "a third")) assertTrue(save(TalkMemory.Note(draft = "to $her"), her)) }
            for ((_, step) in steps.take(last + 1)) step()
            val where = steps[last].first
            assertEquals("$where: paired all the same", listOf(one(1)), computers.all())
            assertEquals("$where: and no key may go", setOf("key-1"), computers.keys())
            computers.moveOld(tasks)
            assertTrue(where, computers.sweep())
            val memory = computers.memory(id(1))
            assertEquals(where, listOf("to her", "to another", "to a third"), listOf("her", "another", "a third").map { memory.load(it).draft })
            assertEquals(where, listOf(one(1)) to "garden", computers.all() to computers.last(Folder.TASK, id(1)))
            assertFalse(where, old.isThere || File(place.root, "talk").exists())
        }
    }

    /** The words could not move, and the person wrote to her once more. The newer words stay, and hers do not hold up those of the others. */
    @Test fun newerWordsStayAndHoldUpNobody() {
        old.write(one(1))
        TalkMemory(File(place.root, "talk")).run { for (her in listOf("her", "another")) assertTrue(save(TalkMemory.Note(draft = "to $her"), her)) }
        writes(computers.memory(id(1)), "newer words")
        computers.moveOld(tasks)
        val memory = computers.memory(id(1))
        assertEquals(listOf("newer words", "to another"), listOf("her", "another").map { memory.load(it).draft })
        assertFalse("and the move is over", old.isThere || File(place.root, "talk").exists())
    }

    /** Its old entry waits for the next start, and the person has paired it anew meanwhile. */
    @Test fun anOldEntryNeverStandsOverANewerOne() {
        old.write(one(1))
        writes(TalkMemory(File(place.root, "talk")), "half a sentence")
        val inTheWay = File(place.root, "computers/${id(1)}/talk").apply { parentFile!!.mkdirs(); writeText("x") }
        computers.write(one(1, key = "anew"))
        inTheWay.delete()
        computers.moveOld(tasks)
        assertEquals(listOf("anew") to "half a sentence", computers.all().map { it.key } to draft(computers.memory(id(1))))
        assertFalse(old.isThere)
        // And without anything in the way it moves with the new pairing itself.
        old.write(one(2))
        writes(TalkMemory(File(place.root, "talk")), "to the second one")
        computers.write(one(2, key = "anew-2"))
        assertEquals(false to "to the second one", old.isThere to draft(computers.memory(id(2))))
    }

    @Test fun whoIsTakenOffDoesNotComeBackFromTheOldPlace() {
        old.write(one(1))
        computers.store(id(1)).write(one(1, key = "anew"))
        assertTrue(computers.forget(one(1, key = "anew")) && computers.clear(id(1)))
        assertEquals(emptyList<PairedComputer>(), computers.all())
    }

    // ---- who is there

    @Test fun aNewOneStandsBesideTheOthersAndAKnownOneInItsOwnPlace() {
        computers.write(one(1, "Zoo"))
        computers.write(one(2, "attic"))
        assertEquals("by name", listOf("attic", "Zoo"), computers.all().map { it.name })
        assertEquals("the last one is open", id(2), computers.open()!!.id)
        computers.write(one(1, "Zoo", key = "anew"))
        assertEquals(listOf("key-2", "anew"), computers.all().map { it.key })
        assertEquals(setOf("key-2", "anew"), computers.keys())
        computers.choose(id(2))
        assertEquals(id(2), Computers(place.root, kept).open()!!.id)
        computers.choose(id(9))
        assertEquals("one that is gone opens nothing", "attic", computers.open()!!.name)
    }

    @Test fun eightAreTheMost() {
        for (n in 1..Computers.MOST) computers.write(one(n))
        assertThrows(IOException::class.java) { computers.write(one(9)) }
        assertEquals(Computers.MOST to id(8), computers.all().size to computers.open()!!.id)
        computers.write(one(3, key = "anew"))
        assertEquals("a known one takes no new place", Computers.MOST, computers.all().size)
    }

    /** A key without its pairing is of no use. A pairing whose key was thrown away is lost. */
    @Test fun noKeyIsCalledUnusedWhileOnePairingCannotBeRead() {
        computers.write(one(1))
        computers.write(one(2))
        assertEquals(setOf("key-1", "key-2"), computers.keys())
        File(place.root, "computers/${id(1)}/computer.json").writeText("{")
        assertNull(computers.keys())
        assertEquals(listOf(one(2)), computers.all())
    }

    /** A folder in its place stands for a file that cannot be read now. */
    @Test fun whatCannotBeReadNowIsNotMissingAndIsNeverThrownAway() {
        computers.write(one(1))
        writes(computers.memory(id(1)), "words")
        val file = File(place.root, "computers/${id(1)}/computer.json")
        val aside = File(place.root, "aside")
        assertTrue(file.renameTo(aside) && file.mkdir())
        assertEquals(emptyList<PairedComputer>() to false, computers.look().run { all to isWhole })
        old.write(one(1, "before", key = "older"))
        computers.moveOld(tasks)
        assertEquals("the older one waits, it may not take that place", "older", old.read()?.key)
        old.forget("older")
        assertTrue(computers.sweep() && computers.clear(id(1)))
        assertNull("no key is called unused", computers.keys())
        assertTrue(file.delete() && aside.renameTo(file))
        assertEquals(listOf(one(1)) to true, computers.look().run { all to isWhole })
        assertEquals("words", draft(computers.memory(id(1))))
        file.writeText("{")
        assertTrue("a damaged one is read, and no later try reads it better", computers.look().isWhole)
    }

    /** While the app runs. The list does not lose it, and it does not say of itself that it was taken off. */
    @Test fun whoWasReadOnceStaysKnown() {
        computers.write(one(1))
        computers.write(one(2))
        assertEquals(listOf(one(1), one(2)), computers.all())
        val file = File(place.root, "computers/${id(2)}/computer.json")
        val aside = File(place.root, "aside")
        assertTrue(file.renameTo(aside) && file.mkdir())
        assertEquals(listOf(one(1), one(2)) to true, computers.look().run { all to isWhole })
        assertTrue(computers.forget(one(1)))
        assertEquals("the other one goes alone", listOf(one(2)), computers.all())
        assertFalse("it stands there still, and that is said", computers.forget(one(2)))
        assertTrue(file.delete() && aside.renameTo(file))
        assertTrue(computers.forget(one(2)))
        assertEquals(emptyList<PairedComputer>() to true, computers.look().run { all to isWhole })
        assertTrue(file.mkdir())
        assertEquals("who was taken off is not remembered", emptyList<PairedComputer>() to false, computers.look().run { all to isWhole })
    }

    /** Its folder went by another way. What was read of it once must not answer for a new pairing that cannot be read yet. */
    @Test fun whatWasClearedIsForgottenToo() {
        computers.write(one(1))
        assertEquals(listOf(one(1)), computers.all())
        val home = File(place.root, "computers/${id(1)}")
        assertTrue(home.deleteRecursively() && computers.clear(id(1)))
        assertTrue(File(home, "computer.json").mkdirs())
        assertEquals(emptyList<PairedComputer>() to false, computers.look().run { all to isWhole })
    }

    /** Android 10 puts the old file aside while it writes. An app that ends then leaves only that one. */
    @Test fun aWritingThatWasBrokenOffLeavesAPairing() {
        computers.write(one(1))
        val file = File(place.root, "computers/${id(1)}/computer.json")
        assertTrue(file.renameTo(File(file.path + ".bak")))
        assertTrue(computers.sweep())
        assertEquals(listOf(one(1)), computers.all())
    }

    /**
     * An answer names an address, and the line that brought it writes it down with a store of its own. [other] comes just between its reading and
     * its writing, where the named addresses are walked through. True: [other] had to wait.
     */
    private fun whileAnAddressIsLearned(other: () -> Unit): Boolean {
        val isBetween = CountDownLatch(1)
        val goesOn = CountDownLatch(1)
        val named = object : AbstractList<Address>() {
            override val size = 1
            override fun get(index: Int): Address { isBetween.countDown(); goesOn.await(20, TimeUnit.SECONDS); return Address("192.168.0.77", 8765) }
        }
        val learner = thread(isDaemon = true) { computers.store(id(1)).learn("key-1", named) }
        assertTrue("the addresses are looked at", isBetween.await(20, TimeUnit.SECONDS))
        val late = thread(isDaemon = true) { other() }
        fun waits() = late.state == Thread.State.BLOCKED && late.stackTrace.any { it.className == PairedStore::class.java.name }
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (late.isAlive && !waits()) { assertTrue("it ends or it waits", System.nanoTime() < end); Thread.yield() }
        val waited = late.isAlive
        goesOn.countDown()
        for (one in listOf(learner, late)) one.join(20_000)
        assertFalse("both came to their end", learner.isAlive || late.isAlive)
        return waited
    }

    @Test fun whoIsTakenOffWhileItLearnsStaysOff() {
        computers.write(one(1))
        writes(computers.memory(id(1)), "words")
        var isOff = false
        whileAnAddressIsLearned { isOff = computers.forget(one(1)) && computers.clear(id(1)) }
        assertEquals("nobody comes back without a key", emptyList<PairedComputer>(), computers.all())
        assertFalse("nor its folder", File(place.root, "computers/${id(1)}").exists())
        assertTrue(isOff)
    }

    @Test fun aNewPairingWhileTheOlderOneLearnsStands() {
        computers.write(one(1))
        whileAnAddressIsLearned { computers.write(one(1, key = "anew")) }
        assertEquals("the newer key", listOf("anew"), computers.all().map { it.key })
    }

    /** Android 10 puts the old file back when somebody reads while the new one is written. */
    @Test fun nobodyReadsWhileItIsWritten() {
        computers.write(one(1))
        var seen = emptyList<PairedComputer>()
        assertTrue("the reading waits", whileAnAddressIsLearned { seen = computers.all() })
        assertEquals(listOf(listOf("192.168.0.1", "192.168.0.77")), seen.map { one -> one.addresses.map { it.host } })
    }

    /** It is in no list, so nobody can take it off: its words would stay for ever, and with them every key that is of no use. */
    @Test fun aDamagedOneIsSweptWithAllThatWasWritten() {
        for (n in 1..2) { computers.write(one(n)); writes(computers.memory(id(n)), "words $n"); computers.last(Folder.TASK, id(n), "folder $n") }
        File(place.root, "computers/${id(1)}/computer.json").writeText("{")
        assertNull("until then no key may go", computers.keys())
        assertTrue(computers.sweep())
        assertFalse("nothing of the damaged one stays", File(place.root, "computers/${id(1)}").exists())
        assertEquals("" to null, draft(computers.memory(id(1))) to computers.last(Folder.TASK, id(1)))
        assertEquals("the keys can be told apart again", setOf("key-2"), computers.keys())
        assertEquals("the other one keeps everything", Triple(listOf(one(2)), "words 2", "folder 2"), Triple(computers.all(), draft(computers.memory(id(2))), computers.last(Folder.TASK, id(2))))
    }

    @Test fun aDamagedOneInTheOldPlaceIsSweptToo() {
        computers.write(one(2))
        val file = File(place.root, "computer.json")
        val words = TalkMemory(File(place.root, "talk"))
        writes(words, "half a sentence")
        tasks.edit { putString("project", "garden") }
        fun starts() { computers.moveOld(tasks); assertTrue(computers.sweep()) }
        assertTrue(file.mkdir())
        starts()
        assertEquals("one that cannot be read now keeps everything", Triple("half a sentence", 1, null), Triple(draft(words), tasks.all.size, computers.keys()))
        assertTrue(file.delete())
        file.writeText("{")
        starts()
        assertFalse("nothing of the damaged one stays", File(place.root, "talk").exists() || file.exists())
        assertTrue("nor the folders that were used last", tasks.all.isEmpty())
        assertEquals("the keys can be told apart again", setOf("key-2"), computers.keys())
    }

    @Test fun whoIsTakenOffTakesNothingOfAnotherAlong() {
        for (n in 1..2) { computers.write(one(n)); writes(computers.memory(id(n)), "words $n"); computers.last(Folder.TASK, id(n), "folder"); computers.rename(id(n), "mine $n") }
        assertTrue(computers.forget(one(2)) && computers.clear(id(2)))
        assertEquals(listOf(one(1)) to id(1), computers.all() to computers.open()!!.id)
        assertEquals(listOf("words 1", "folder", "mine 1"), listOf(draft(computers.memory(id(1))), computers.last(Folder.TASK, id(1)), computers.names(listOf(one(1)))[id(1)]))
        assertEquals(listOf("", null, "computer 2"), listOf(draft(computers.memory(id(2))), computers.last(Folder.TASK, id(2)), computers.names(listOf(one(2)))[id(2)]))
        assertFalse(File(place.root, "computers/${id(2)}").exists())
        computers.write(one(1, key = "anew"))
        assertTrue("an older pairing of it is gone already", computers.forget(one(1)) && computers.clear(id(1)))
        assertEquals("and the newer one keeps everything", "anew" to "words 1", computers.all().single().key to draft(computers.memory(id(1))))
    }

    /** How far the person has seen what happened: one mark for each computer, and none for one that is not there. */
    @Test fun eachComputerHasItsOwnMark() {
        fun mark(n: Int) = SeenMark("5b0c9e2f7a1d4c38-$n", 1797801049282L + n)
        for (n in 1..2) { computers.write(one(n)); assertNull(computers.mark(id(n))); computers.mark(id(n), mark(n)) }
        assertEquals(listOf(mark(1), mark(2)), (1..2).map { Computers(place.root, kept).mark(id(it)) })
        assertTrue(computers.forget(one(2)) && computers.clear(id(2)))
        assertEquals(listOf(mark(1), null), (1..2).map { computers.mark(id(it)) })
        computers.mark(id(2), mark(2))
        assertNull("its page closes after it was taken off", computers.mark(id(2)))
        assertEquals("nothing of it stays", emptyList<String>(), kept.all.keys.filter { id(2) in it })
    }

    /** Who was done there and was seen: the same agent on another computer is somebody else, and nothing outlives the pairing. */
    @Test fun eachComputerHasItsOwnEnds() {
        fun seen(n: Int) = SeenEnds(mapOf(AgentId("the same pin", "7.1") to 100L + n))
        for (n in 1..2) { computers.write(one(n)); assertEquals(SeenEnds(), computers.ends(id(n))) }
        computers.ends(id(1), seen(1))
        assertEquals("nobody has seen it on the other one", SeenEnds(), computers.ends(id(2)))
        computers.ends(id(2), seen(2))
        assertEquals("and at the next start", listOf(seen(1), seen(2)), (1..2).map { Computers(place.root, kept).ends(id(it)) })
        assertTrue(computers.forget(one(2)) && computers.clear(id(2)))
        assertEquals(listOf(seen(1), SeenEnds()), (1..2).map { computers.ends(id(it)) })
        computers.ends(id(2), seen(2))
        assertEquals("her page closes after its computer was taken off", emptyList<String>(), kept.all.keys.filter { id(2) in it })
        computers.write(one(2))
        assertEquals("whoever pairs anew begins anew", SeenEnds(), computers.ends(id(2)))
    }

    /** Two computers can have the same folder, and a start can end after its computer was taken off. */
    @Test fun eachComputerHasItsOwnStarts() {
        for (n in 1..2) { computers.write(one(n)); assertNull(computers.starts(id(n)).written) }
        val late = computers.starts(id(2))
        computers.starts(id(1)).written = "first"
        assertNull("nothing was started on the other one", late.written)
        late.written = "second"
        assertEquals("and at the next start", listOf("first", "second"), (1..2).map { Computers(place.root, kept).starts(id(it)).written })
        assertTrue(computers.forget(one(2)) && computers.clear(id(2)))
        assertEquals(listOf("first", null), (1..2).map { computers.starts(id(it)).written })
        late.written = "second"
        assertEquals("its word comes after the computer was taken off", emptyList<String>(), kept.all.keys.filter { id(2) in it })
        computers.starts(id(1)).written = null
        assertNull(computers.starts(id(1)).written)
    }

    /** A start is asked for only when this says yes. */
    @Test fun aStartThatIsNotOnTheDiskIsNotKept() = runBlocking {
        computers.write(one(1))
        val starts = computers.starts(id(1))
        starts.written = "first"
        assertTrue(starts.isKept())
        // Nothing can take their place, as on a full disk.
        val inTheWay = listOf("computers.xml", "computers.xml.bak").map { File(app.dataDir, "shared_prefs/$it") }
        assertTrue("or this shows nothing", inTheWay.first().isFile)
        for (file in inTheWay) { file.delete(); assertTrue(File(file, "x").mkdirs()) }
        starts.written = "second"
        assertFalse(starts.isKept())
        assertFalse("nor when it is asked once more", starts.isKept())
        for (file in inTheWay) assertTrue(file.deleteRecursively())
        assertTrue("there is room again", starts.isKept())
        assertTrue(computers.forget(one(1)))
        starts.written = "third"
        assertFalse("its computer was taken off, so nothing was written", starts.isKept())
    }

    /** The fingerprint of its certificate is what the phone knows a computer by. */
    @Test fun nothingNamesTheLastOneAfterItWasTakenOff() {
        for (n in 1..2) computers.write(one(n))
        computers.last(Folder.TASK, id(2), "folder")
        assertTrue(computers.forget(one(2)) && computers.clear(id(2)))
        assertEquals("the other one opens", id(1), computers.open()!!.id)
        computers.choose(id(1))
        assertTrue(computers.forget(one(1)) && computers.clear(id(1)))
        assertEquals(emptyMap<String, Any?>(), kept.all)
        assertNull(computers.open())
    }

    @Test fun whatNobodyIsPairedWithIsSwept() {
        computers.write(one(1))
        writes(computers.memory(id(1)), "words")
        writes(computers.memory(id(2)), "left behind")
        writes(TalkMemory(File(place.root, "talk")), "left behind")
        assertTrue(computers.sweep())
        assertEquals(listOf("words", "", ""), listOf(computers.memory(id(1)), computers.memory(id(2)), TalkMemory(File(place.root, "talk"))).map(::draft))
    }

    // ---- names

    @Test fun neverTwoOfTheSameName() {
        val all = listOf(one(1, "studio"), one(2, "Studio"), one(3, "attic"))
        assertEquals(listOf("studio · 192.168.0.1:8765", "Studio · 192.168.0.2:8765", "attic"), computers.names(all).let { names -> all.map { names[it.id] } })
        computers.rename(id(2), "  my\u202E   own ")
        assertEquals(listOf("studio", "my own", "attic"), computers.names(all).let { names -> all.map { names[it.id] } })
        computers.rename(id(2), " ")
        val moved = listOf(one(1, "studio", "192.168.0.5"), one(2, "studio", "192.168.0.5"))
        assertEquals(moved.map { "studio · 192.168.0.5:8765 · ${it.id.take(8)}" }.toSet().size, 1)
        val far = listOf(moved[0], moved[1].copy(fingerprint = "ab".repeat(32)))
        assertEquals(listOf("studio · 192.168.0.5:8765 · 00000000", "studio · 192.168.0.5:8765 · abababab"), computers.names(far).let { names -> far.map { names[it.id] } })
    }

    @Test fun whatACodeWouldDo() {
        fun offer(n: Int, name: String?) = Offer.read("kovan://pair?v=1&host=192.168.0.99&port=8765&fp=${id(n)}&code=${"c".repeat(43)}" + (name?.let { "&name=" + URLEncoder.encode(it, "UTF-8").replace("+", "%20") } ?: ""))
        fun would(offer: Offer, vararg all: PairedComputer) = Computers.arrival(offer, all.toList(), computers.names(all.toList()))
        assertEquals(Arrival.FIRST, would(offer(1, "studio")))
        assertEquals(Arrival.NEW, would(offer(2, "attic"), one(1, "studio")))
        assertEquals("the certificate says who it is", Arrival.KNOWN, would(offer(1, "attic"), one(1, "studio")))
        for (name in listOf("studio", "STUDIO", " stu dio", "stu\u200Bdio")) assertEquals(name, Arrival.NEW_OF_KNOWN_NAME, would(offer(2, name), one(1, "studio")))
        computers.rename(id(1), "at home")
        assertEquals("the person's own name can be borrowed too", Arrival.NEW_OF_KNOWN_NAME, would(offer(2, "At Home"), one(1, "studio")))
        for (name in listOf(null, "\u200B")) assertEquals("no name is nobody's", Arrival.NEW, would(offer(2, name), one(1, "studio")))
        val full = (1..Computers.MOST).map { one(it) }.toTypedArray()
        assertEquals(Arrival.NO_ROOM to Arrival.KNOWN, would(offer(9, "attic"), *full) to would(offer(3, "attic"), *full))
    }
}
