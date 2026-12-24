package io.github.umitkacar.kovanz.link

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.agents.BeginResult
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Phone
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment
import io.github.umitkacar.kovanz.talk.GivenFolder
import io.github.umitkacar.kovanz.talk.Picked
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.tasks.TaskRoom
import java.io.File
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole app with two real computers of the same name: one at a time, and nothing of one touches the other. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class SeveralComputersTest {
    @get:Rule(order = 0) val first = TestHost()
    @get:Rule(order = 1) val second = TestHost()
    @get:Rule(order = 2) val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    /** As in the key store of a phone: a key that was opened before signs no more when it is gone. */
    private val phoneKeys = object : Keys by keys {
        override fun make() = keys.make().also { made += it }
        override fun forget(name: String) { keys.forget(name); onGone.getAndSet(null)?.invoke() }
        override fun open(name: String): PhoneKey {
            val key = keys.open(name)
            return object : PhoneKey by key { override fun sign(text: ByteArray) = if (String(text).lines()[3] == "/v2/projects" && holds.get()?.await(20, TimeUnit.SECONDS) != null) throw NoSignature(NoSignature.Why.FAILED) else if (name in keys.pairs) key.sign(text).also { calls += String(text).lines().let { it[1] to it[3] } } else throw NoSignature(NoSignature.Why.LOST) }
        }
    }
    /** Runs once, when the next key is gone and nobody has heard of it yet. */
    private val onGone = AtomicReference<(() -> Unit)?>()
    /** While it is there, whoever reads the folders waits for it, and is not signed then. */
    private val holds = AtomicReference<CountDownLatch?>()
    private val made = CopyOnWriteArrayList<String>()
    /** Every call that was signed: for which certificate, and its path. */
    private val calls = CopyOnWriteArrayList<Pair<String, String>>()
    init { Joy.opening = { OpeningRun.Kind.NONE }; SettingsStore(app).wasOffered = true }
    private var shown: ActivityScenario<MainActivity>? = null
    @After fun close() { shown?.close(); MainActivity.models = null; MainActivity.owner = ::PhoneOwner }

    private val TestHost.id get() = fingerprint.lowercase()
    private fun model(): AppModel { var model: AppModel? = null; shown!!.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }; return model!! }
    private fun waitsUntil(isTrue: () -> Boolean) = screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); screen.waitForIdle(); isTrue() }
    private fun has(text: String) = screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun press(text: String) {
        waitsUntil { screen.onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
        screen.onNodeWithText(text).performScrollTo().performClick()
    }
    private fun name(host: TestHost) = model().names.getValue(host.id)
    private fun isOpen(host: TestHost) = model().computer?.id == host.id && model().reading.link == HiveReading.Link.LIVE

    private fun pair(host: TestHost, words: String?) { pairs(host, words); waitsUntil { isOpen(host) } }
    /** Until the computer has said yes and the phone has it. */
    private fun pairs(host: TestHost, words: String?) {
        val link = host.ask("pair").getString("link")
        if (shown == null) {
            MainActivity.models = viewModelFactory { initializer { AppModel(app, phoneKeys) } }
            shown = ActivityScenario.launch(Intent(app, MainActivity::class.java).apply { action = Intent.ACTION_VIEW; data = Uri.parse(link) })
        } else shown!!.onActivity { model().open(link) }
        waitsUntil { has("Pair with test-host?") }
        for (one in listOf(NEW, KNOWN, SAME_NAME)) assertEquals(one, one == words, has(one))
        press("Pair")
        waitsUntil { model().pairing?.code != null }
        assertEquals(model().pairing!!.code, host.ask("ask")["confirm"])
        host.ask("y")
        waitsUntil { model().pairing == null && model().computer?.id == host.id }
    }
    private fun toTheList() { waitsUntil { screen.onAllNodesWithTag("computer").fetchSemanticsNodes().size == 1 }; screen.onNodeWithTag("computer").performClick(); waitsUntil { has("Pair another computer") } }

    @Test fun oneAtATimeAndEachKeepsItsOwn() {
        pair(first, null)
        assertTrue("one alone has no way to others over its hive", screen.onAllNodesWithTag("computer").fetchSemanticsNodes().isEmpty())
        val memory = Computers(app).memory(first.id)
        memory.save(TalkMemory.Note(draft = "half a sentence"), "her")
        shown!!.onActivity { model().choseProject("garden") }
        // It carries the name of the first one and another certificate: the person is told so.
        pair(second, SAME_NAME)
        assertEquals("both keys stay", 2, keys.pairs.size)
        assertNull("the folder of the other one is none here", model().project)
        assertTrue(name(first) != name(second) && name(first).startsWith("test-host · 127.0.0.1:"))
        toTheList()
        assertEquals(2, screen.onAllNodesWithTag("one").fetchSemanticsNodes().size)
        waitsUntil { screen.onAllNodesWithText("It answers · nobody waits").fetchSemanticsNodes().size == 2 }
        screen.onNodeWithText(name(first)).performClick()
        waitsUntil { isOpen(first) && screen.onAllNodesWithTag("computer").fetchSemanticsNodes().size == 1 }
        assertEquals(listOf("Computer: ${name(first)}"), screen.onNodeWithTag("computer").fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        assertEquals("garden" to "half a sentence", model().project to memory.load("her").draft)
        assertEquals("it is open at the next start too", first.id, Computers(app).open()!!.id)
    }

    @Test fun whoIsUnpairedLeavesTheOtherOneAlone() {
        pair(first, null)
        pair(second, SAME_NAME)
        Computers(app).memory(first.id).save(TalkMemory.Note(draft = "half a sentence"), "her")
        val stays = Computers(app).store(first.id).read()!!.key
        toTheList()
        val leaving = name(second)
        screen.onNodeWithContentDescription("$leaving · More").performClick()
        screen.onNodeWithText("Unpair").performClick()
        waitsUntil { has("Unpair from $leaving?") }
        screen.onNodeWithText("Unpair").performClick()
        waitsUntil { isOpen(first) }
        assertEquals(setOf(stays), keys.pairs.keys)
        assertEquals(listOf(first.id) to "half a sentence", Computers(app).all().map { it.id } to Computers(app).memory(first.id).load("her").draft)
        assertNull("it was asked for: nothing was lost", model().failure)
        assertTrue("alone again", screen.onAllNodesWithTag("computer").fetchSemanticsNodes().isEmpty())
    }

    /** What was handed to another app lies in our own folder for an hour at most, and never longer than its computer is the open one. */
    @Test fun aSharedFileGoesWithItsComputerAndWithTheTime() {
        val left = File(app.cacheDir, "given/a/left.pdf").apply { parentFile!!.mkdirs(); writeText("x") }
        pair(first, null)
        assertFalse("what a sudden end has left", left.exists())
        fun shares() = GivenFolder(app).keep(GivenFile("0", "x.txt", FileKind.TEXT, 1, "", 0), byteArrayOf(120))!!
        fun comesBack() { shown!!.moveToState(Lifecycle.State.CREATED); shown!!.moveToState(Lifecycle.State.RESUMED) }
        val now = shares()
        comesBack()
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertTrue("another app may still read it", now.exists())
        assertTrue(now.setLastModified(System.currentTimeMillis() - 3_700_000))
        comesBack()
        waitsUntil { !now.exists() }
        val ofTheFirst = shares()
        pair(second, SAME_NAME)
        assertFalse("another computer is open", ofTheFirst.exists())
        val ofTheSecond = shares()
        shown!!.onActivity { model().unpair() }
        waitsUntil { isOpen(first) }
        assertFalse("its computer was taken off", ofTheSecond.exists())
    }

    /** The half on this phone goes with its pairing. The computer hears of it from whoever unpairs: else its list would say that this phone listens. A new pairing is a new entry there. */
    @Test fun theKeyThatListensGoesWithItsPairing() {
        val ears = SoftKeys()
        Listening.makeKeys = { ears }
        try {
            pair(first, null)
            fun switches() { shown!!.onActivity { model().alerts!!.turn(true) }; waitsUntil { model().alerts!!.run { isOn && !isBusy } } }
            switches()
            assertEquals(1, ears.pairs.size)
            assertTrue(first.ask("devices").getJSONArray("devices").getJSONObject(0).has("listens"))
            pair(first, KNOWN)
            waitsUntil { ears.pairs.isEmpty() }
            waitsUntil { !model().alerts!!.isOn }
            switches()
            val before = calls.size
            shown!!.onActivity { model().unpair() }
            waitsUntil { model().computer == null }
            waitsUntil { ears.pairs.isEmpty() }
            assertEquals("the computer hears it once, from the key that goes", listOf("/v2/listen/off"), calls.drop(before).map { it.second }.filter { "listen" in it })
            assertFalse(first.ask("devices").getJSONArray("devices").run { getJSONObject(length() - 1) }.has("listens"))
            assertEquals("the pairing begins with the usual word", R.string.cut_off_there_too, model().notice!!.words)
        } finally { Listening.makeKeys = { PhoneKeys.listening() } }
    }

    /** The one whose key is gone is named. The other one opens and is not touched. */
    @Test fun aLostKeyTakesOneComputerAlone() {
        pair(first, null)
        pair(second, SAME_NAME)
        val lost = name(second)
        keys.pairs.remove(model().computer!!.key)
        waitsUntil { model().failure != null }
        assertTrue(has("Computer: $lost"))
        press("Dismiss")
        waitsUntil { isOpen(first) }
        assertEquals(1, Computers(app).all().size)
    }

    /** The person takes it off, and a reading finds the key gone before that is done. They know why. */
    @Test fun whoIsTakenOffByThePersonIsNoLostKey() {
        pair(first, null)
        pair(second, SAME_NAME)
        val goesOn = CountDownLatch(1)
        onGone.set { goesOn.await(20, TimeUnit.SECONDS) }
        shown!!.onActivity { model().unpair() }
        waitsUntil { model().computer?.id == first.id }
        assertEquals("the unpairing itself still waits, so it was the reading", 1L, goesOn.count)
        assertNull("they are not told of a lost key", model().failure)
        goesOn.countDown()
        repeat(50) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertNull(model().failure)
        assertEquals(listOf(first.id) to first.id, Computers(app).all().map { it.id } to model().computer!!.id)
    }

    /** A glance at one that is not open is no reason to throw anything away. */
    @Test fun aGlanceTakesNobodyOff() {
        pair(first, null)
        pair(second, SAME_NAME)
        keys.pairs.remove(Computers(app).store(first.id).read()!!.key)
        toTheList()
        waitsUntil { model().others.glances[first.id] == Glance.Unclear }
        assertEquals(2, Computers(app).all().size)
        assertFalse(model().failure != null)
    }

    /** Two real computers with an agent in one project, whose address each writes in its own way. The phone is the one place that sees both. */
    @Test fun theSameProjectOnBothIsSaidOnHerPage() {
        for ((host, address) in listOf(first to "git@example.org:Bees/Garden.git", second to "https://example.org/bees/garden")) { host.ask("agent"); host.ask("works $address") }
        pair(first, null)
        pair(second, SAME_NAME)
        waitsUntil { screen.onAllNodesWithTag("cell").fetchSemanticsNodes().size == 1 }
        screen.onNodeWithTag("cell").performScrollTo().performClick()
        // Each computer looks beside its readings, so its word comes with a later one. The phone would ask the other one again only in half a minute.
        val model = model()
        val looks = MainScope()
        looks.launch { while (true) { model.lookAtOthers(); delay(500) } }
        val words = "The same project and the same branch are open on ${name(first)}. Both have changes that are not committed."
        waitsUntil { has(words) }
        looks.cancel()
        shown!!.onActivity { model.unpair(model.paired.single { it.id == first.id }) }
        waitsUntil { !has(words) && isOpen(second) }
        assertEquals("the page itself stays", 1, screen.onAllNodesWithTag("title").fetchSemanticsNodes().size)
    }

    @Test fun aKnownOneIsPairedAnewInItsPlace() {
        pair(first, null)
        pair(second, SAME_NAME)
        Computers(app).memory(first.id).save(TalkMemory.Note(draft = "half a sentence"), "her")
        val before = Computers(app).all().associate { it.id to it.key }
        pair(first, KNOWN)
        val after = Computers(app).all().associate { it.id to it.key }
        assertEquals(before.keys to before[second.id], after.keys to after[second.id])
        assertTrue(before[first.id] != after[first.id])
        assertEquals("the old key alone went", after.values.toSet(), keys.pairs.keys)
        assertEquals("half a sentence", Computers(app).memory(first.id).load("her").draft)
    }

    /** One of them does not know this phone any more: its page has a way to the others. */
    @Test fun whoIsOffTheListOfOneGoesToAnother() {
        pair(first, null)
        pair(second, SAME_NAME)
        second.ask("revoke")
        waitsUntil { model().reading.link == HiveReading.Link.OFF && has("Computers") }
        press("Computers")
        waitsUntil { has("Pair another computer") }
        screen.onNodeWithText(name(first)).performClick()
        waitsUntil { isOpen(first) }
        assertEquals("nothing was thrown away", 2, Computers(app).all().size)
    }

    /** The word can come after the way there and back. Two pages for one start would make two wishes of it. */
    @Test fun aStartOnItsWayIsFoundAgain() {
        pair(second, null)
        pair(first, SAME_NAME)
        first.ask("agent")
        first.ask("folder")
        val beginning = model().beginning!!
        shown!!.onActivity { model().works.launch { while (beginning.projects.isEmpty()) { beginning.look(null); delay(200) } } }
        waitsUntil { beginning.projects.isNotEmpty() }
        fun goes(host: TestHost) { shown!!.onActivity { model().goTo(host.id) }; waitsUntil { isOpen(host) } }
        val hold = CountDownLatch(1)
        holds.set(hold)
        shown!!.onActivity { model().works.launch { beginning.start() } }
        waitsUntil { beginning.phase == Beginning.Phase.Sending }
        goes(second)
        assertTrue("another computer, another page", model().beginning !== beginning)
        goes(first)
        assertTrue("one start, one page", model().beginning === beginning)
        assertEquals(Beginning.Phase.Sending, beginning.phase)
        hold.countDown()
        waitsUntil { beginning.phase == Beginning.Phase.Failed(BeginResult.Unsigned) }
        holds.set(null)
        val before = calls.size
        shown!!.onActivity { model().works.launch { beginning.look(null) } }
        waitsUntil { beginning.phase == Beginning.Phase.Ready }
        assertTrue("and it asks its own computer, over the line of now", calls.drop(before).any { it == first.id to "/v2/projects" })
        goes(second)
        goes(first)
        assertTrue("nothing is on its way, so the page is a new one", model().beginning !== beginning)
    }

    /** The finger came down while the first one was open. Whatever it began goes there or nowhere, also when it takes until after the change. */
    @Test fun whatBeganOnOneNeverReachesTheOther() {
        pair(second, null)
        pair(first, SAME_NAME)
        val her = AgentId("4242.1797800000.7.7.9.4301", "4301.1797801050000000")
        val room = model().room(her)
        val tasks = model().tasks!!
        val beginning = model().beginning!!
        val scope = MainScope()
        val terminal = model().terminals.open(her, scope, false)
        suspend fun all() {
            room.ways.say("a message", her, UUID.randomUUID(), emptyList())
            room.ways.answer(1, "ab".repeat(32), her, UUID.randomUUID())
            room.ways.stop("1797801012345", her, UUID.randomUUID())
            room.ways.begin("3f2a9c1e5b7d4860", UUID.randomUUID())
            tasks.refresh()
            beginning.look(null)
        }
        val paths = setOf("/v2/say", "/v2/answer", "/v2/stop", "/v2/agents/new", "/v2/tasks", "/v2/projects", "/v2/terminal")
        fun to(host: TestHost) = calls.filter { it.first == host.id && it.second in paths }.map { it.second }.toSet()
        terminal.show(true)
        terminal.again()
        val before = scope.launch { all() }
        waitsUntil { before.isCompleted && to(first) == paths }
        assertEquals("each goes to the open one", emptySet<String>(), to(second))
        shown!!.onActivity { model().goTo(second.id) }
        waitsUntil { isOpen(second) }
        val after = scope.launch { all() }
        terminal.again()
        waitsUntil { after.isCompleted }
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); Thread.sleep(5) }
        assertEquals("nothing of it goes to the one that is open now", emptySet<String>(), to(second))
        assertEquals("and what still runs for her or for a task ends", false to false, room.scope.isActive to tasks.scope!!.isActive)
        assertTrue("her page is another one there", model().room(her) !== room && model().tasks !== tasks && model().beginning !== beginning)
        scope.cancel()
    }

    /** What was chosen for a task goes only past the open door of the app, and is at the computer that was open then. */
    @Test fun filesForATaskWaitForTheDoorAndBelongToTheirComputer() {
        MainActivity.owner = { object : Owner { override val asksOnAPageOfItsOwn = false; override fun ask(answer: (Boolean) -> Unit) = Unit } }
        pair(second, null)
        pair(first, SAME_NAME)
        val tasks = model().tasks!!
        val file = Picked("notes.txt")
        shown!!.onActivity { model().gate.leave(isNeeded = true); tasks.isShown = true }
        val way = tasks.scope!!.launch { while (!tasks.askForFiles()) delay(100); tasks.bring(listOf(file)) }
        waitsUntil { tasks.files.isNotEmpty() }
        aWhile()
        assertEquals("the computer has said what it takes, and nothing is read behind the door", true to 0, tasks.takesFiles to file.reads)
        shown!!.onActivity { model().gate.remove() }
        waitsUntil { way.isCompleted }
        fun at(room: TaskRoom) = room.files.map { it.name to it.state }
        assertEquals(listOf("notes.txt" to Attachment.State.There), at(tasks))
        shown!!.onActivity { tasks.text = "Look at them" }
        shown!!.onActivity { tasks.save() }
        for ((host, there) in listOf(second to ("" to emptyList()), first to ("Look at them" to at(tasks)))) {
            shown!!.onActivity { model().goTo(host.id) }
            waitsUntil { isOpen(host) }
            assertEquals(there, model().tasks!!.let { it.text to at(it) })
        }
    }

    /** The page of the pairing was opened from the list. When the new one is there it has done its work. */
    @Test fun afterOneMoreTheHiveStands() {
        pair(first, null)
        shown!!.onActivity { model().pairAnother() }
        waitsUntil { has("Pair with your computer") }
        pairs(second, SAME_NAME)
        screen.waitForIdle()
        assertFalse("the page has done its work", has("Pair with your computer"))
        waitsUntil { isOpen(second) }
    }

    /** The first one stands in for its real call to the second one: the code that it brings is a real one, confirmed from the start. */
    @Test fun theOpenOneBringsThePhoneToAnotherWithoutACode() {
        pair(first, null)
        val link = Offer.read(second.ask("introduced").getString("link"))
        val asked = mutableListOf<Int>()
        var says = false
        var isLockable = false
        shown!!.onActivity { model().phone = object : Phone { override val isInFront = true; override val isLocked = false; override val hasScreenLock get() = isLockable } }
        val owner = object : io.github.umitkacar.kovanz.joy.Owner {
            override val asksOnAPageOfItsOwn = false
            override fun ask(answer: (Boolean) -> Unit) = answer(true)
            override fun askFor(why: Int, answer: (Boolean) -> Unit) { asked += why; answer(says) }
        }
        var brought = 0
        val hands = model().handsFor(owner)
        val room = IntroductionRoom(first.id, object : IntroductionRoom.Hands by hands {
            // The real host stands at an address that no computer may name.
            override suspend fun pair(offer: Offer): PairedComputer { assertEquals(link.fingerprint to link.code, offer.fingerprint to offer.code); return hands.pair(link) }
        }, { brought++; Reply.read(200, JSONObject(mapOf("version" to 2, "introduced" to JSONObject(mapOf("host" to "100.64.0.9", "port" to link.address.port, "fingerprint" to link.fingerprint, "code" to link.code, "name" to "test-host")))).toString().toByteArray()) })
        val scope = MainScope()
        scope.launch { room.begin("studio") }
        waitsUntil { room.phase == IntroductionRoom.Phase.Failed(IntroductionRoom.Failure.NoLock) }
        assertEquals("without a lock there is no owner to ask", emptyList<Int>() to 0, asked to brought)
        isLockable = true
        scope.launch { room.begin("studio") }
        waitsUntil { room.phase == IntroductionRoom.Phase.Failed(IntroductionRoom.Failure.NotYou) }
        assertEquals("a no of the owner: nobody was called", 0, brought)
        says = true
        scope.launch { room.begin("studio") }
        waitsUntil { room.phase is IntroductionRoom.Phase.SameName }
        assertEquals("a known name waits, and nothing was paired", 1 to 1, brought to Computers(app).all().size)
        scope.launch { room.goOn() }
        waitsUntil { room.phase is IntroductionRoom.Phase.Done }
        assertEquals(listOf(R.string.to_add_a_computer, R.string.to_add_a_computer), asked)
        assertEquals("the open one stays open until the person goes", first.id to first.id, model().computer!!.id to Computers(app).open()!!.id)
        assertEquals(setOf(first.id, second.id), model().paired.map { it.id }.toSet())
        assertEquals("both keys stay", 2, keys.pairs.size)
        shown!!.onActivity { model().goTo(second.id) }
        waitsUntil { isOpen(second) }
        scope.cancel()
    }

    /** From the list to the page and back to the list; the real host is asked, and it knows nobody of that name. */
    @Test fun thePageOfTheIntroductionStandsInTheList() {
        pair(first, null)
        pair(second, SAME_NAME)
        toTheList()
        val owner = object : io.github.umitkacar.kovanz.joy.Owner { override val asksOnAPageOfItsOwn = false; override fun ask(answer: (Boolean) -> Unit) = answer(true) }
        shown!!.onActivity { model().phone = object : Phone { override val isInFront = true; override val isLocked = false; override val hasScreenLock = true }; model().introduce("studio", owner) }
        press("Add studio")
        waitsUntil { model().introduction!!.room.phase is IntroductionRoom.Phase.Failed }
        assertEquals(IntroductionRoom.Phase.Failed(IntroductionRoom.Failure.Not(Refusal.Why.NO_NAME)), model().introduction!!.room.phase)
        assertTrue(has("${name(second)} does not know studio any more."))
        assertFalse("the same wish would end the same way", has("Add studio"))
        press("Close")
        waitsUntil { has("Pair another computer") }
        assertNull(model().introduction)
    }

    private val yes = object : io.github.umitkacar.kovanz.joy.Owner {
        override val asksOnAPageOfItsOwn = false
        override fun ask(answer: (Boolean) -> Unit) = answer(true)
        override fun askFor(why: Int, answer: (Boolean) -> Unit) = answer(true)
    }

    /** The open one is asked to bring the phone to a third one, and its answer is on the way. */
    private fun asksTheOpenOne(answer: CompletableDeferred<Reply>): IntroductionRoom {
        shown!!.onActivity {
            model().phone = object : Phone { override val isInFront = true; override val isLocked = false; override val hasScreenLock = true }
            model().introduce("studio", yes) { answer.await() }
            model().works.launch { model().introduction!!.room.begin("studio") }
        }
        val room = model().introduction!!.room
        waitsUntil { room.phase == IntroductionRoom.Phase.Calls }
        return room
    }
    private fun bringsToAThirdOne() = Reply.read(200, JSONObject(mapOf("version" to 2, "introduced" to JSONObject(mapOf("host" to "100.64.0.9", "port" to 9, "fingerprint" to "ab".repeat(32), "code" to "A".repeat(43), "name" to "studio")))).toString().toByteArray())
    private fun aWhile() = repeat(50) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }

    /** Whoever takes a computer off does not trust it any more: what it says from then on brings the phone nowhere. */
    @Test fun oneThatIsTakenOffBringsNobodyAnywhere() {
        pair(first, null)
        pair(second, SAME_NAME)
        val answer = CompletableDeferred<Reply>()
        val room = asksTheOpenOne(answer)
        val before = made.size
        val goesOn = CountDownLatch(1)
        // It answers while it is being taken off: its key is gone, and the app shows it still.
        onGone.set { answer.complete(bringsToAThirdOne()); goesOn.await(20, TimeUnit.SECONDS) }
        shown!!.onActivity { model().unpair() }
        waitsUntil { answer.isCompleted }
        aWhile()
        assertEquals("the wish has ended", IntroductionRoom.Phase.Idle, room.phase)
        goesOn.countDown()
        waitsUntil { model().computer?.id == first.id }
        aWhile()
        assertEquals("no key was made for the third one", before, made.size)
        assertTrue("and it was not called", calls.none { it.first == "ab".repeat(32) })
        assertNull(model().introduction)
        assertEquals(listOf(first.id), Computers(app).all().map { it.id })
    }

    /** The page went with the change, so nobody would see what became of the wish. */
    @Test fun oneThatIsNotOpenAnyMoreBringsNobodyAnywhere() {
        pair(first, null)
        pair(second, SAME_NAME)
        val answer = CompletableDeferred<Reply>()
        val room = asksTheOpenOne(answer)
        val before = made.size
        shown!!.onActivity { model().goTo(first.id) }
        waitsUntil { model().computer?.id == first.id }
        answer.complete(bringsToAThirdOne())
        aWhile()
        assertEquals("the wish has ended", IntroductionRoom.Phase.Idle, room.phase)
        assertEquals("no key was made for the third one", before, made.size)
        assertTrue("and it was not called", calls.none { it.first == "ab".repeat(32) })
        assertNull(model().introduction)
    }

    /** A code that is being used is used to its end. The only computer was taken off meanwhile: the new one must not be on the phone unseen. */
    @Test fun whoComesWhenNobodyIsLeftOpens() {
        pair(first, null)
        val link = Offer.read(second.ask("introduced").getString("link"))
        val hands = model().handsFor(yes)
        shown!!.onActivity { model().unpair() }
        waitsUntil { model().computer == null && Computers(app).all().isEmpty() }
        val pairs = model().works.launch { hands.pair(link) }
        waitsUntil { pairs.isCompleted }
        assertFalse("it was paired", pairs.isCancelled)
        waitsUntil { isOpen(second) }
        assertEquals(listOf(second.id), model().paired.map { it.id })
    }

    @Test fun oneMoreFromTheListAndBack() {
        pair(first, null)
        pair(second, SAME_NAME)
        toTheList()
        press("Pair another computer")
        waitsUntil { has("Pair with your computer") }
        press("Cancel")
        waitsUntil { !has("Pair with your computer") && isOpen(second) }
    }

    private companion object {
        const val NEW = "This is a new computer. The others stay paired."
        const val KNOWN = "This computer is paired already. Its pairing is made anew, and what you have not sent stays."
        const val SAME_NAME = "A computer of this name shows another certificate. If you have set it up again, pair it anew; the old entry stays until you take it off."
    }
}
