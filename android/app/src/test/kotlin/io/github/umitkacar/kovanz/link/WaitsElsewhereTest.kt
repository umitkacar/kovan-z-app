package io.github.umitkacar.kovanz.link

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.filesThatHold
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.talk.CameBack
import io.github.umitkacar.kovanz.talk.OneBack
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import java.io.File
import java.time.Duration
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A message waits for the line, and the person opens another computer. Nobody is at either address: [SeveralComputersTest] has two that answer. */
@RunWith(RobolectricTestRunner::class)
class WaitsElsewhereTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val her = AgentId("1.2.3", "70.99")
    private val reach = Reach(her, true, null, false, null, emptyList(), keeps = true, takesNow = true)
    private fun one(n: Int) = PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also { Computers(app).write(it) }
    private val first = one(1)
    private val second = one(2)
    private val model = AppModel(app, keys).endsWithItsTest().also { model -> waitsUntil { model.isKnown }; assertEquals(second.id, model.computer!!.id) }

    private fun waitsUntil(isTrue: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isTrue() && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(5) }
        assertTrue(isTrue())
    }
    private fun does(work: suspend () -> Unit) { val job = model.works.launch { work() }; waitsUntil { job.isCompleted }; assertTrue("each step was gone", !job.isCancelled) }
    private fun goes(to: PairedComputer) { model.goTo(to.id); waitsUntil { model.computer?.id == to.id } }

    /** Written in her talk at the second one, and it cannot leave. [talk]: the name of her talk, which the phone knows from the last time. */
    private fun waits(words: String, talk: String? = "r"): TalkRoom {
        assertTrue(Computers(app).memory(second).save(TalkMemory.Note(source = talk), TalkMemory.keyOf(her)))
        val room = model.room(her).talk
        room.update(reach, Pane.State.WORKING)
        room.draft = words
        does { room.send("[x]") }
        assertNotNull(room.outgoing)
        return room
    }

    /** A second room over the same note would send the same words once more. */
    @Test fun whoComesBackFindsTheSameTalk() {
        val room = waits("one")
        val id = room.outgoing!!.id
        goes(first)
        assertNotSame("the same agent at another computer is another one", room, model.room(her).talk)
        repeat(2) { does { model.lookAtOthers() } }
        goes(second)
        assertSame(room, model.room(her).talk)
        assertEquals(id to id, room.outgoing?.id to Computers(app).memory(second).load(TalkMemory.keyOf(her)).outgoing?.id)
        assertEquals("the Inbox names it once, and beside no computer", listOf(id to null), model.allBack.map { it.one.message.id to it.computer })
    }

    /** Whoever leaves sees at once where it is, and not only behind the next look at the others. */
    @Test fun theInboxNamesItWithItsComputerFromTheFirstMoment() {
        val room = waits("one")
        goes(first)
        assertEquals(listOf(Triple("one", model.names[second.id], room.going?.second)), model.allBack.map { Triple(it.one.message.text, it.computer, it.one.going) })
        assertNotNull(room.going)
    }

    /** It never left this phone, so there is nobody to ask and nothing to doubt. */
    @Test fun thePersonStopsItFromThere() {
        val room = waits("one")
        val id = room.outgoing!!.id
        goes(first)
        val back = model.allBack.single()
        does { back.of.remove(id) }
        assertEquals("it is gone at once", emptyList<Any>() to null, model.allBack to back.of.no)
        repeat(2) { does { model.lookAtOthers() } }
        goes(second)
        assertEquals("and her talk brings it nowhere", null to emptyList<Any>(), model.room(her).talk.run { outgoing to kept })
        assertEquals(emptyList<String>(), app.filesThatHold(id.toString()))
    }

    /** The disk refuses while another computer is open. The Inbox says it all the same, and a later look writes it. */
    @Test fun aRemovalThatIsNotWrittenIsSaidOfThatComputerToo() {
        val id = waits("one").outgoing!!.id
        goes(first)
        assertFalse(model.isRemovalNotWritten)
        // A folder in the place of the file that is written first.
        val inTheWay = app.filesThatHold(id.toString()).map { File(app.dataDir, "$it.next") }.onEach { assertTrue(it.mkdir()) }
        assertEquals(1, inTheWay.size)
        val back = model.allBack.single()
        does { back.of.remove(id) }
        assertEquals(emptyList<Any>() to true, model.allBack to model.isRemovalNotWritten)
        inTheWay.forEach { it.delete() }
        does { model.lookAtOthers() }
        assertEquals(false to emptyList<String>(), model.isRemovalNotWritten to app.filesThatHold(id.toString()))
    }

    /** It left while the person was asked, for a computer that keeps none and so knows no wish. Only who had read that it was not sent yet is told so: whoever had read of a doubt knows it. */
    @Test fun whatThePersonHadReadGoesAlongWithTheirYes() {
        val memory = Computers(app).memory(second)
        val message = TalkMemory.Outgoing("one", tried = true)
        assertTrue(memory.save(TalkMemory.Note(source = "r", outgoing = message), TalkMemory.keyOf(her)))
        val ways = ComputerWays { throw NoAnswer(NoAnswer.Why.NOT_SENT) }
        val room = TalkRoom(her, ways, memory).also { it.update(reach, Pane.State.WORKING) }
        does { room.look() }
        assertEquals("nobody knows what became of it, or this shows nothing", message.id to TalkRoom.Fate.Uncertain, room.outgoing?.id to room.fate)
        val back = CameBack(ways, memory, { listOf(room) })
        fun saysYesTo(why: Kept.Why?) { model.removes(OneBack(CameBack.One(message, why, her), null, back)); does { yield() } }
        saysYesTo(null)
        assertTrue(back.hadGone)
        assertEquals("her talk still has it, with the way back", message.id, room.outgoing?.id)
        saysYesTo(Kept.Why.UNCERTAIN)
        assertFalse(back.hadGone)
        assertEquals(null, room.outgoing)
    }

    /** Nobody is there all the time, and the person stays with the other one. */
    @Test fun theTwoHoursCountThereToo() {
        val room = waits("one")
        goes(first)
        does { model.lookAtOthers() }
        assertEquals(1, model.allBack.count { it.one.going != null })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TalkRoom.KEPT_MS))
        does { model.lookAtOthers() }
        val late = TalkRoom.Fate.Failed(TalkRoom.Failure.LATE)
        assertEquals("her talk itself has given it up", late, room.fate)
        assertEquals(listOf<Triple<String, String?, TalkRoom.Fate?>>(Triple("one", model.names[second.id], late)), model.allBack.map { Triple(it.one.message.text, it.computer, it.one.going) })
    }

    /** These stay with their talk, as before: a draft or a doubt. */
    @Test fun aCommandAndOneWithoutANameStayWithTheirTalk() {
        for ((words, talk) in listOf("/compact" to "r", "one" to null)) {
            val room = waits(words, talk)
            goes(first)
            does { model.lookAtOthers() }
            assertEquals(words, emptyList<TalkRoom.Fate>(), model.allBack.mapNotNull { it.one.going })
            goes(second)
            val next = model.room(her).talk
            assertNotSame(words, room, next)
            next.takeBack()
            next.kept.forEach { one -> does { next.takeBack(one.message.id) } }
            assertTrue(Computers(app).memory(second).run { save(TalkMemory.Note(), TalkMemory.keyOf(her)) })
            goes(first)
            goes(second)
        }
    }

    /** Taken off this phone while another one is open: its words go with it, and no talk that stayed writes them down again. */
    @Test fun itGoesWithItsComputer() {
        val room = waits("only for her")
        goes(first)
        assertEquals(1, app.filesThatHold("only for her").size)
        model.unpair(second)
        waitsUntil { model.paired.map { it.id } == listOf(first.id) }
        assertEquals(emptyList<Any>(), model.allBack)
        does { model.lookAtOthers(); model.works.launch { room.asksForKept() }.join(); room.save() }
        assertEquals(emptyList<String>(), app.filesThatHold("only for her"))
    }

    /** And the same while it is the open one. */
    @Test fun whoTakesOffTheOpenOneLeavesNothingThatGoes() {
        waits("only for her")
        model.unpair()
        waitsUntil { model.computer?.id == first.id }
        assertEquals(emptyList<Any>() to emptyList<String>(), model.allBack to app.filesThatHold("only for her"))
    }
}
