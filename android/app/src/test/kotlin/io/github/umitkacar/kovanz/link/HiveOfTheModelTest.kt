package io.github.umitkacar.kovanz.link

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.agents.Beginnings
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.alerts.ListeningService
import io.github.umitkacar.kovanz.answers.MyAnswer
import io.github.umitkacar.kovanz.answers.MyAnswers
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.SeenEnds
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.several.SeveralMemory
import io.github.umitkacar.kovanz.several.ToSeveral
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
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
        val model = AppModel(app, keys).endsWithItsTest()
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
        val model = AppModel(app, keys).endsWithItsTest()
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
        val model = AppModel(app, keys).endsWithItsTest()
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

    /** Through the app itself: the room of an agent writes into the list of the computer that is open, and unpairing takes that list and no other. */
    @Test fun whatIsAnsweredBelongsToTheOpenComputer() {
        fun one(n: Int) = PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also { Computers(app).write(it) }
        val (first, second) = one(1) to one(2)
        val model = AppModel(app, keys).endsWithItsTest()
        waitsUntil { model.isKnown }
        model.hears(all, 1_000)
        val pane = all.flatMap { it.panes }.single { it.id == "%1" }
        val question = pane.reach!!.question!!
        val answering = model.room(pane.reach!!.agent!!).answering
        answering.show(question, pane.reach!!.agent!!)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        val scope = MainScope()
        val gives = scope.launch { answering.answer(1, question.hash) { _, _, _, _, _ -> AnswerResult.SENT } }
        waitsUntil { gives.isCompleted }
        scope.cancel()
        assertEquals(second.id, model.computer!!.id)
        assertEquals(listOf(Triple("work %1", "Bash", MyAnswer.Fate.ARRIVED)), model.answers!!.all.map { Triple(it.name, it.tool, it.fate) })
        model.goTo(first.id)
        waitsUntil { model.computer?.id == first.id }
        assertEquals("not at the other one", emptyList<MyAnswer>(), model.answers!!.all)
        model.goTo(second.id)
        waitsUntil { model.computer?.id == second.id }
        assertEquals("there it is again", 1, model.answers!!.all.size)
        model.unpair()
        waitsUntil { model.computer?.id == first.id }
        assertEquals("gone with its pairing", emptyList<MyAnswer>(), MyAnswers(Computers(app).memory(second.id)).all)
    }

    /** A computer that nobody opens has its list looked through too. */
    @Test fun whoComesBackAfterAWeekFindsNoOldAnswerAtAnyComputer() {
        fun one(n: Int) = PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also { Computers(app).write(it) }
        val all = listOf(one(1), one(2))
        val question = this.all.flatMap { it.panes }.single { it.id == "%1" }.reach!!.question!!
        val old = System.currentTimeMillis() - 7 * 86_400_000L + 5_000
        for (one in all) MyAnswers(Computers(app).memory(one.id)) { old }.of(AgentId("1", "2")) { "work" }.begins(question, question.choices.first())
        fun left() = all.sumOf { one -> File(app.noBackupFilesDir, "computers/${one.id}/talk").listFiles().orEmpty().size }
        val model = AppModel(app, keys).endsWithItsTest()
        waitsUntil { model.isKnown }
        assertEquals("not a moment too early", 2, left())
        Thread.sleep((old + 7 * 86_400_000L - System.currentTimeMillis()).coerceAtLeast(0) + 50)
        model.comesBack()
        waitsUntil { left() == 0 }
        assertEquals(emptyList<MyAnswer>(), model.answers!!.all)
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

    /**
     * The settings of the phone had restricted the app, and Android has ended the listening. The person sets it right there and comes back to
     * the open app: nobody makes the model anew then, and the switch has said "On" all the time.
     */
    @Test fun whoComesBackToTheOpenAppIsListenedForAgain() {
        val before = Listening.makeKeys
        Listening.makeKeys = { keys }
        try {
            val model = model()
            val pairing = model.computer!!.key
            fun begins(): Boolean {
                repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(5) }
                return generateSequence { shadowOf(app).nextStartedService }.toList().any { it.component?.className == ListeningService::class.java.name }
            }
            model.isInFront(true)
            assertEquals("without alerts nothing begins", false, begins())
            Listening(app).run { prepare(pairing); assertTrue(begin(pairing)) }
            model.isInFront(false)
            assertEquals("whoever leaves begins nothing", false, begins())
            model.isInFront(true)
            assertEquals(true, begins())
        } finally { Listening.makeKeys = before; Listening.isAppInFront = false }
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

    private val yes = Question("a", "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, listOf(Question.Choice(1, "Yes", Question.Role.ALLOW), Question.Choice(2, "No", Question.Role.DENY)))
    /** She waits. [isNamed]: the computer names a question, also one that this app cannot read. */
    private fun asks(question: Question?, isNamed: Boolean = question != null) = she(Pane.State.BLOCKED).map { s ->
        s.copy(panes = s.panes.map { it.copy(reach = it.reach!!.copy(asks = isNamed, question = question, screen = listOf("Do you want to proceed?"))) })
    }
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    /** Her question stands in the hive, and the person has answered it. */
    private fun answered(result: AnswerResult = AnswerResult.SENT): AppModel {
        val model = model()
        model.hears(asks(yes), 1_000)
        val answering = model.room(model.call!!.agent!!).answering
        answering.show(yes, model.call!!.agent)
        pass(700)
        assertTrue(runBlocking { answering.answer(1, "a") { _, _, _, _, _ -> result } })
        return model
    }
    private fun AppModel.shows() = call?.let { it.question?.hash ?: it.asks }

    /** The computer lets go of a question with its answer, and her screen shows it for a moment more. */
    @Test fun anAnswerGivesNoSecondCard() {
        val model = answered()
        model.hears(asks(null), 2_000)
        assertEquals("the card of the answer stays", "a", model.shows())
        pass(3_900)
        model.hearsNothingNew(5_900)
        assertEquals("a", model.shows())
        pass(200)
        assertEquals("she does wait for something, and that shows without another reading", "Do you want to proceed?", model.shows())
    }

    @Test fun whoGoesOnBehindAnAnswerTakesItsCardAlong() {
        val model = answered()
        model.hears(asks(null), 2_000)
        model.hears(she(Pane.State.WORKING), 3_000)
        assertNull(model.call)
        model.hears(asks(null), 4_000)
        assertNull("the old one is on her screen still, and there is no card that could stay", model.call)
        pass(4_100)
        assertEquals("Do you want to proceed?", model.shows())
    }

    /** On a slow line it says that she waits before the computer has said its word. That word takes nothing off the glass. */
    @Test fun aLateWordOfTheComputerTakesNoCardAway() {
        val model = model()
        model.hears(asks(yes), 1_000)
        val answering = model.room(model.call!!.agent!!).answering
        answering.show(yes, model.call!!.agent)
        pass(700)
        assertTrue(runBlocking { answering.answer(1, "a") { _, _, _, _, _ ->
            model.hears(asks(null), 2_000)
            assertEquals("a", model.shows())
            pass(4_100)
            assertEquals("Do you want to proceed?", model.shows())
            AnswerResult.SENT
        } })
        model.hears(asks(null), 7_000)
        assertEquals("it stays as it is", "Do you want to proceed?", model.shows())
        pass(4_100)
        assertEquals("Do you want to proceed?", model.shows())
    }

    /** Only a wait without a question is held back. */
    @Test fun aQuestionBehindAnAnswerIsThereAtOnce() {
        val model = answered()
        model.hears(asks(yes.copy(hash = "b", command = "rm -r build")), 2_000)
        assertEquals("b", model.shows())
        val unread = answered()
        unread.hears(asks(null, isNamed = true), 2_000)
        assertEquals("the computer names one, and this app cannot read it", "Do you want to proceed?", unread.shows())
        val failed = answered()
        failed.hears(she(Pane.State.UNKNOWN).map { s -> s.copy(panes = s.panes.map { it.copy(detail = "last_turn_failed") }) }, 2_000)
        assertTrue("her turn has failed", failed.call!!.hasFailed)
    }

    @Test fun whoeverElseAsksIsThereAtOnceToo() {
        val model = answered()
        val other = AgentId("other", "1.1")
        model.hears(asks(null).map { s -> s.copy(panes = s.panes.flatMap { listOf(it, it.copy(id = "%99", name = "bee", reach = it.reach!!.copy(agent = other, asks = true, question = yes.copy(hash = "c")))) }) }, 2_000)
        assertEquals(other to "c", model.call!!.agent to model.shows())
    }

    @Test fun anAnswerThatDidNotGoHidesNothing() {
        for (result in listOf(AnswerResult.UNCERTAIN, AnswerResult.LATE, AnswerResult.NOT_POSSIBLE, AnswerResult.QUESTION_CHANGED)) {
            val model = answered(result)
            model.hears(asks(null), 2_000)
            assertEquals("$result", "Do you want to proceed?", model.shows())
        }
    }

    /** Nothing is drawn anew, and yet the next news follows on a reading of now: a pause would let nobody move. */
    @Test fun whileNothingIsNewTheStoryStaysTheSameAndIsOfNow() {
        val model = model()
        model.joy.opened()
        model.hears(she(Pane.State.WORKING), 1_000, 1)
        val (reading, story) = model.reading to model.story
        for (n in 1..5) model.hearsNothingNew(1_000 + 10_000L * n, 10L * n)
        assertSame(reading, model.reading)
        assertSame(story, model.story)
        assertEquals(51_000L to 50L, model.reading.readAtMs to model.reading.beganMs)
        model.hears(she(Pane.State.DONE), 54_000)
        assertEquals(1, model.joy.dance.show!!.who.size)
    }

    /** One reading that does not know how she is changes nothing. The second one takes her out of sight, also when it says no more than that. */
    @Test fun whoIsInDoubtGoesThoughNothingIsNew() {
        val model = model()
        model.hears(she(Pane.State.WORKING), 1_000)
        model.hears(she(Pane.State.UNKNOWN), 4_000)
        assertEquals(1, model.story.workers.size)
        model.hearsNothingNew(7_000)
        assertEquals(0 to 1, model.story.workers.size to model.story.tally.unclear)
        val gone = model.story
        model.hearsNothingNew(10_000)
        assertSame(gone, model.story)
    }

    @Test fun theInboxOfAReadingStaysUntilTheNextOne() {
        val model = model()
        val inbox = Inbox(emptyList(), emptyList(), true)
        model.hears(she(Pane.State.WORKING), 1_000, inbox = inbox)
        assertEquals(inbox, model.reading.inbox)
        assertEquals("an old one is shown as old", inbox, model.reading.lost().inbox)
        model.hears(all, 4_000)
        assertNull("one that could not be read is no empty one", model.reading.inbox)
    }

    private fun ended(atMs: Long) = she(Pane.State.DONE).map { s -> s.copy(panes = s.panes.map { it.copy(reach = it.reach!!.copy(doneMs = atMs)) }) }
    private fun AppModel.isSeen(atMs: Long) = reading.seen.holds(ended(atMs).single().panes.single())

    /** What was seen is kept for its computer, goes with Unpair, and is there at the next start. */
    @Test fun anEndThatWasSeenIsKeptUntilUnpair() {
        val model = model()
        model.joy.opened()
        model.hears(ended(100), 1_000)
        val here = model.computer!!
        model.hasSeen(model.reading.sessions.single().panes, here)
        assertTrue(model.isSeen(100))
        model.hears(ended(200), 4_000)
        assertEquals("the next end is news", listOf(true, false), listOf(model.isSeen(100), model.isSeen(200)))
        val next = AppModel(app, keys).endsWithItsTest().also { next -> waitsUntil { next.isKnown } }
        assertTrue(next.isSeen(100))
        model.unpair()
        waitsUntil { model.computer == null }
        assertEquals(SeenEnds() to SeenEnds(), model.reading.seen to Computers(app).ends(here.id))
        model.hasSeen(ended(200).single().panes, here)
        assertEquals("a page that closes late leaves nothing behind", SeenEnds() to SeenEnds(), model.reading.seen to Computers(app).ends(here.id))
    }

    @Test fun whatWasTakenBackIsNewsAtTheNextStartToo() {
        val model = model()
        model.joy.opened()
        model.hears(ended(100), 1_000)
        val here = model.computer!!
        model.hasSeen(ended(100).single().panes, here)
        model.hasNotSeen(ended(100).single().panes, here.copy(fingerprint = "cd".repeat(32), key = "of another one"))
        assertTrue("another computer", model.isSeen(100))
        model.hasNotSeen(ended(100).single().panes, here)
        assertEquals(SeenEnds() to SeenEnds(), model.reading.seen to Computers(app).ends(here.id))
    }

    /** Behind the door, during the opening and on the page of another computer nobody has seen anything. */
    @Test fun whatNobodyCouldSeeStaysNews() {
        val closed = model(hasDoor = true)
        closed.joy.opened()
        closed.hears(ended(100), 1_000)
        closed.hasSeen(ended(100).single().panes, closed.computer!!)
        assertEquals("the door", SeenEnds(), closed.reading.seen)
        val early = model()
        early.hears(ended(100), 1_000)
        early.hasSeen(ended(100).single().panes, early.computer!!)
        assertEquals("the opening", SeenEnds(), early.reading.seen)
        early.joy.opened()
        early.hasSeen(ended(100).single().panes, early.computer!!.copy(fingerprint = "cd".repeat(32), key = "of another one"))
        assertEquals("another computer", SeenEnds(), early.reading.seen)
        early.hasSeen(ended(100).single().panes, early.computer!!)
        assertTrue(early.isSeen(100))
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

    /** The computer is out of reach: the pairing goes all the same, and the person hears what may be left there. */
    @Test fun whatTheComputerDidNotHearIsSaid() {
        val ears = SoftKeys()
        Listening.makeKeys = { ears }
        try {
            fun one(n: Int) = PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also {
                Computers(app).write(it)
                Listening(app).run { prepare(it.key); assertTrue(begin(it.key)) }
            }
            val (first, second) = one(1) to one(2)
            val model = AppModel(app, keys).endsWithItsTest()
            waitsUntil { model.isKnown && model.paired.size == 2 }
            assertEquals(2, ears.pairs.size)
            val name = model.names.getValue(second.id)
            model.unpair(second)
            model.unpair(second)
            waitsUntil { model.failure != null }
            assertEquals("beside another one it is named", Notice(R.string.computer_may_list_it, about = name, endsThere = true), model.failure)
            assertEquals(listOf(first.id) to setOf(first.key), model.paired.map { it.id } to keys.pairs.keys.toSet())
            assertEquals("the other one is still listened to", 1, ears.pairs.size)
            model.dismiss()
            model.unpair()
            waitsUntil { model.computer == null && model.notice != null }
            assertEquals(Notice(R.string.computer_may_list_it, endsThere = true) to null, model.notice to model.failure)
            assertTrue(ears.pairs.isEmpty() && keys.pairs.isEmpty())
        } finally { Listening.makeKeys = { PhoneKeys.listening() } }
    }

    /** A new task that is being written is there at the next start, and goes with the computer. */
    @Test fun aTaskThatIsBeingWrittenLivesLikeAMessage() {
        val model = model()
        val tasks = model.tasks!!
        tasks.text = "Ten lines"
        tasks.save()
        assertEquals("Ten lines", AppModel(app, keys).endsWithItsTest().also { next -> waitsUntil { next.isKnown } }.tasks!!.text)
        val talk = File(app.noBackupFilesDir, "computers/${model.computer!!.id}/talk")
        assertTrue(talk.exists())
        model.unpair()
        waitsUntil { model.computer == null }
        tasks.text = "a page that closes late"
        tasks.save()
        assertEquals(false, talk.exists())
    }

    /** Through the app itself: nobody answers there, and what this phone knows by itself is held back all the same. */
    @Test fun whoStopsAllHoldsBackWhatThisPhoneHasGiven() {
        val model = model()
        val memory = Computers(app).memory(model.computer!!)
        val waits = TalkMemory.AtTheComputer(TalkMemory.Outgoing("Ten lines", tried = true, keep = Keep("[x]", 0), sentMs = System.currentTimeMillis(), pairing = memory.pairing), Long.MAX_VALUE)
        assertTrue(memory.save(TalkMemory.Note(kept = listOf(waits)), "somebody"))
        val her = AgentId("1.2.3", "70.99")
        val talk = model.room(her).talk
        talk.update(Reach(her, true, null, false, null, emptyList()), Pane.State.WORKING)
        talk.draft = "for her"
        val scope = MainScope()
        val sends = scope.launch { talk.send() }
        waitsUntil { sends.isCompleted }
        assertTrue("or this shows nothing", talk.fate is TalkRoom.Fate.Waiting)
        val brake = model.brake!!
        brake.hold(emptyList())
        waitsUntil { brake.room.braked?.isOver == true }
        assertEquals("it does not go by itself any more", null, talk.outgoing)
        // No page of hers is there, and in the field of somebody who ends nobody would find them.
        val hers = memory.kept().filter { it.message.id != waits.message.id }
        assertEquals("her words wait for the Inbox, and not in her field", "" to listOf("for her" to Kept.Why.DROPPED), talk.draft to hers.map { it.message.text to it.back })
        assertEquals("the next look asks for it", listOf(true), (memory.kept() - hers.toSet()).map { it.isWanted })
        val page = scope.launch { talk.looks(50) }
        waitsUntil { talk.draft.isNotEmpty() }
        page.cancel()
        scope.cancel()
        assertEquals("with her page they stand in the field, and nowhere else", Triple("for her", null, emptyList<Any>()), Triple(talk.draft, talk.outgoing, talk.kept))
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

    /** Whoever never opens a computer again leaves no words behind there. */
    @Test fun theStartClearsTheHiddenWordsOfEachComputer() {
        val id = UUID.randomUUID()
        val other = PairedComputer(listOf(Address("127.0.0.1", 1)), "cd".repeat(32), "0123456789abcdef", "away", keys.make())
        Computers(app).write(other)
        val memory = SeveralMemory(Computers(app).memory(other))
        val nowMs = System.currentTimeMillis()
        fun hides(untilMs: Long) = assertTrue(memory.changesHidden(0) { listOf(SeveralMemory.Hidden("Good morning", mapOf(id to untilMs))) })
        hides(nowMs + TalkRoom.KEPT_MS)
        assertTrue("the other one is open", model().computer!!.id != other.id)
        assertEquals("it can still come back", 1, memory.hidden().size)
        hides(nowMs - TalkRoom.KEPT_MS)
        model()
        assertEquals(emptyList<SeveralMemory.Hidden>(), memory.hidden())
    }

    /** They go with the pairing, and nobody may find that out later. What was only being written is no message. */
    @Test fun aLostKeySaysWhatBecameOfTheMessages() {
        val asked = TalkMemory.Outgoing("Good morning", tried = true)
        fun kept(back: Kept.Why?) = TalkMemory.Note(kept = listOf(TalkMemory.AtTheComputer(asked, 1, back = back)))
        fun several(tried: Boolean, end: ToSeveral.End?) = ToSeveral("Good morning", "[x]", 1, listOf(ToSeveral.One(AgentId("1.2.3", "70.99"), tried = tried, end = end)))
        val (nothing, gone) = Notice(R.string.key_lost) to Notice(R.string.key_lost_with_messages)
        for ((name, said, leaves) in listOf<Triple<String, Notice, (TalkMemory) -> Unit>>(
            Triple("nothing", nothing) {},
            Triple("a draft and a task", nothing) { it.save(TalkMemory.Note(draft = "Good"), "her"); it.save(TalkMemory.Note(outgoing = asked.copy(project = "p")), "new-task") },
            Triple("it never left the phone", gone) { it.save(TalkMemory.Note(outgoing = asked.copy(tried = false)), "her") },
            Triple("it came back", gone) { it.save(kept(Kept.Why.LATE), "her") },
            Triple("no answer has come", nothing.copy(mayStillGo = true)) { it.save(TalkMemory.Note(outgoing = asked), "her") },
            Triple("it waits at the computer", nothing.copy(mayStillGo = true)) { it.save(kept(null), "her") },
            Triple("a doubt", nothing.copy(mayStillGo = true)) { it.save(kept(Kept.Why.UNCERTAIN), "her") },
            Triple("one here and one there", gone.copy(mayStillGo = true)) { it.save(kept(Kept.Why.LATE), "her"); it.save(kept(null), "another") },
            Triple("to several, here", gone) { SeveralMemory(it).save(several(tried = false, end = null)) },
            Triple("to several, there", nothing.copy(mayStillGo = true)) { SeveralMemory(it).save(several(tried = true, end = ToSeveral.End.Waits(Refusal.Why.WORKING, 1))) },
        )) {
            val model = model()
            val home = model.computer!!
            leaves(Computers(app).memory(home))
            loses(model, home)
            assertEquals(name, said to null, model.notice to model.failure)
            assertEquals("$name: and nothing is left", TalkMemory.Lying(), Computers(app).memory(home).lying())
        }
    }

    /** The page asks for the yes before anybody has looked. Behind it the notes are gone, and only the computer can end what it has. */
    @Test fun whoeverUnpairsHearsWhatTheComputerCanStillPassOn() {
        val asked = TalkMemory.Outgoing("Good morning", tried = true)
        val plain = Notice(R.string.cut_off_there_too)
        val more = plain.copy(mayStillGo = true, isStoppedThere = true)
        for ((name, said, leaves) in listOf<Triple<String, Notice, (TalkMemory) -> Unit>>(
            Triple("nothing", plain) {},
            Triple("a draft", plain) { it.save(TalkMemory.Note(draft = "Good"), "her") },
            Triple("it never left the phone", plain) { it.save(TalkMemory.Note(outgoing = asked.copy(tried = false)), "her") },
            Triple("it waits at the computer", more) { it.save(TalkMemory.Note(kept = listOf(TalkMemory.AtTheComputer(asked, 1))), "her") },
            Triple("no answer has come", more) { it.save(TalkMemory.Note(outgoing = asked), "her") },
        )) {
            val model = model()
            leaves(Computers(app).memory(model.computer!!))
            model.unpair()
            waitsUntil { model.computer == null && model.notice != null }
            assertEquals(name, said to null, model.notice to model.failure)
        }
    }

    /** Then nothing is promised, neither that there was nothing nor that it is over. */
    @Test fun whatCannotBeReadIsNoNothing() {
        val said = Notice(R.string.key_lost_perhaps_with_messages, mayStillGo = true)
        for (isFolder in listOf(false, true)) {
            val model = model()
            val home = model.computer!!
            Computers(app).memory(home).save(TalkMemory.Note(draft = "Good"), "her")
            val talk = File(app.noBackupFilesDir, "computers/${home.id}/talk")
            if (isFolder) { assertTrue(talk.deleteRecursively()); talk.writeText("no folder") }
            else talk.listFiles()!!.single { it.extension == "json" }.let { note -> assertTrue(note.delete() && note.mkdirs()) }
            loses(model, home)
            assertEquals("the whole folder: $isFolder", said, model.notice)
        }
    }

    /** The disk does not let go of them: so they are not called gone, beside another computer neither. */
    @Test fun messagesThatStayAreNotCalledGone() {
        for (isAlone in listOf(true, false)) {
            val others = if (isAlone) emptyList() else listOf(one(1))
            val home = one(2)
            Computers(app).memory(home).save(TalkMemory.Note(outgoing = TalkMemory.Outgoing("Good morning")), "her")
            var lost = ""
            val model = AppModel(app, signsAllBut { lost }).endsWithItsTest()
            waitsUntil { model.isKnown && model.paired.size == others.size + 1 }
            val name = model.names[home.id].takeUnless { isAlone }
            val talk = File(app.noBackupFilesDir, "computers/${home.id}/talk")
            assertTrue(talk.setWritable(false))
            try {
                assumeFalse("for root every folder can be written", File(talk, "probe").run { try { createNewFile() } catch (_: IOException) { false } })
                lost = home.key
                follows(model, home) { model.computer?.key != home.key }
                assertEquals("alone: $isAlone", Notice(R.string.key_lost, about = name, messagesStay = true), if (isAlone) model.notice else model.failure)
                assertEquals("alone: $isAlone, said once", null, if (isAlone) model.failure else model.notice)
            } finally { talk.setWritable(true) }
        }
    }

    /** Another one is open right behind it, so the sentence names the one that it is about. */
    @Test fun aLostKeyBesideAnotherComputerNamesIt() {
        val (first, second) = one(1) to one(2)
        Computers(app).memory(second).save(TalkMemory.Note(outgoing = TalkMemory.Outgoing("Good morning")), "her")
        val model = AppModel(app, signsAllBut { second.key }).endsWithItsTest()
        waitsUntil { model.isKnown && model.paired.size == 2 }
        assertEquals("or this shows nothing", second.id, model.computer!!.id)
        val name = model.names.getValue(second.id)
        follows(model, second) { model.failure != null }
        assertEquals(Notice(R.string.key_lost_with_messages, about = name) to null, model.failure to model.notice)
        assertEquals(listOf(first.id), model.paired.map { it.id })
    }

    /** The app goes to the background in that moment. At the return the messages are gone, and nothing but this could still say so. */
    @Test fun whoLeavesWhileTheKeyIsLostHearsOfTheMessages() {
        val scope = MainScope()
        val some = object : Keys by keys { override fun forget(name: String) { keys.forget(name); if (Thread.currentThread().stackTrace.any { it.className.startsWith(AppModel::class.java.name) }) scope.cancel() } }
        val model = model(keys = some)
        val home = model.computer!!
        Computers(app).memory(home).save(TalkMemory.Note(outgoing = TalkMemory.Outgoing("Good morning")), "her")
        keys.refusal = NoSignature.Why.LOST
        scope.launch { model.follow(home) }
        waitsUntil { !scope.isActive }
        waitsUntil { model.computer == null }
        assertEquals(Notice(R.string.key_lost_with_messages), model.notice)
    }

    private fun one(n: Int) = PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also { Computers(app).write(it) }
    private fun signsAllBut(lost: () -> String) = object : Keys by keys { override fun open(name: String) = if (name == lost()) throw NoSignature(NoSignature.Why.LOST) else keys.open(name) }
    private fun loses(model: AppModel, home: PairedComputer) {
        keys.refusal = NoSignature.Why.LOST
        follows(model, home) { model.computer == null }
        keys.refusal = null
    }
    private fun follows(model: AppModel, home: PairedComputer, isOver: () -> Boolean) {
        val scope = MainScope()
        scope.launch { model.follow(home) }
        waitsUntil(isOver)
        scope.cancel()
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
        assertEquals("and it is there at the next start of the app", "3f2a9c1e5b7d4860", AppModel(app, keys).endsWithItsTest().also { next -> waitsUntil { next.isKnown } }.beganIn)
        assertTrue(page === model.beginning)
        model.unpair()
        waitsUntil { model.computer == null }
        assertEquals(listOf(null, null), listOf(model.beginning, model.beganIn))
    }

    /** Android can end the app before the computer has said whether she started. */
    @Test fun aStartInDoubtIsThereAtTheNextStartOfTheApp() {
        val model = model()
        val doubt = Beginnings.Draft(asks = true, isDoubtful = true)
        model.beginning!!.drafts["garden"] = doubt
        val next = AppModel(app, keys).endsWithItsTest()
        waitsUntil { next.isKnown }
        next.beginning!!.drafts.pageOpens()
        assertEquals(doubt, next.beginning!!.drafts["garden"])
        model.unpair()
        waitsUntil { model.computer == null }
        assertNull("and it goes with the computer", Computers(app).starts("ab".repeat(32)).written)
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
            waitsUntil { model.reading.link == HiveReading.Link.FAILING }
            assertEquals("it says what to type at the computer", Notice(R.string.check_kovan_off), model.notice)
            assertEquals("the card over the pages says it, once", Notice(R.string.check_kovan_off) to true, model.reading.fault to model.reading.isNamed)
            assertNotNull("and the phone stays paired", model.computer)
            file("answer").writeText("agents")
            waitsUntil { model.reading.link == HiveReading.Link.LIVE }
            assertEquals("the next reading takes the words away", listOf(null, null), listOf(model.notice, model.reading.fault))
            file("answer").writeText("clock")
            waitsUntil { model.reading.link == HiveReading.Link.FAILING }
            assertEquals(Notice(R.string.check_clock), model.notice)
            // Whoever answers is not out of reach, whatever the answer is.
            for ((answer, fault) in listOf("bad-request" to Notice(R.string.server_error, "400: bad request"), "busy" to Notice(R.string.computer_is_busy), "not-found" to Notice(R.string.server_does_not_offer), "check" to Notice(R.string.unexpected_reply, "sessions"))) {
                file("answer").writeText(answer)
                waitsUntil { model.reading.fault == fault }
                assertEquals(answer, listOf(HiveReading.Link.FAILING, false, null), listOf(model.reading.link, model.reading.isNamed, model.notice))
                assertTrue("the last reading stays", model.reading.sessions.isNotEmpty())
            }
            server.destroy()
            waitsUntil { model.reading.link == HiveReading.Link.UNREACHABLE }
            assertNull("and now it is silent", model.reading.fault)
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
