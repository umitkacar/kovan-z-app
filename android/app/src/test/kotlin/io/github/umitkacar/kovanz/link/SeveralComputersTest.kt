package io.github.umitkacar.kovanz.link

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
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
import io.github.umitkacar.kovanz.answers.nameOf
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.Keep
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Phone
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.filesThatHold
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment
import io.github.umitkacar.kovanz.talk.GivenFolder
import io.github.umitkacar.kovanz.talk.OwnSentences
import io.github.umitkacar.kovanz.talk.Picked
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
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
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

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
        override fun forget(name: String) {
            keys.forget(name)
            if (Thread.currentThread().stackTrace.any { it.className.startsWith(AppModel::class.java.name) }) onGone.getAndSet(null)?.invoke()
        }
        override fun open(name: String): PhoneKey {
            val key = keys.open(name)
            return object : PhoneKey by key { override fun sign(text: ByteArray) = if (String(text).lines()[3] == unsigned) throw NoSignature(NoSignature.Why.NOT_RELEASED) else if (String(text).lines()[3] == held && holds.get()?.await(20, TimeUnit.SECONDS) != null) throw NoSignature(NoSignature.Why.FAILED) else if (name in keys.pairs) key.sign(text).also { calls += String(text).lines().let { it[1] to it[3] } } else throw NoSignature(NoSignature.Why.LOST) }
        }
    }
    /** The phone signs no call to this path. */
    @Volatile private var unsigned: String? = null
    /**
     * Runs once, when the app takes the next key away and nobody has heard of it yet. A line that finds its key lost takes it away first and by
     * itself: that one does not count, for the app hears of it only then.
     */
    private val onGone = AtomicReference<(() -> Unit)?>()
    /** While it is there, whoever calls [held] waits for it, and is not signed then. */
    private val holds = AtomicReference<CountDownLatch?>()
    @Volatile private var held = "/v2/projects"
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
    private fun counts(text: String) = waitsUntil { screen.onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
    private fun press(text: String) { counts(text); screen.onNodeWithText(text).performScrollTo().performClick() }
    /** The yes of a question comes a moment later, and nothing around it scrolls. The same with a card over the hive. */
    private fun answers(text: String) { counts(text); screen.onNodeWithText(text).performClick() }
    private fun name(host: TestHost) = model().names.getValue(host.id)
    private fun isOpen(host: TestHost) = model().computer?.id == host.id && model().reading.link == HiveReading.Link.LIVE

    private fun pair(host: TestHost, words: String?) { pairs(host, words); waitsUntil { isOpen(host) } }
    /** Until the computer has said yes and the phone has it. */
    private fun pairs(host: TestHost, words: String?) { isAllowed(host, words); waitsUntil { model().pairing == null && model().computer?.id == host.id } }
    /** Until the person at the computer has said yes. */
    private fun isAllowed(host: TestHost, words: String?) {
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
        model().sentences.keep("Yes, go on")
        toTheList()
        val leaving = name(second)
        screen.onNodeWithContentDescription("$leaving · More").performClick()
        screen.onNodeWithText("Unpair").performClick()
        waitsUntil { has("Unpair from $leaving?") }
        answers("Unpair")
        waitsUntil { isOpen(first) }
        assertEquals(setOf(stays), keys.pairs.keys)
        assertEquals(listOf(first.id) to "half a sentence", Computers(app).all().map { it.id } to Computers(app).memory(first.id).load("her").draft)
        assertEquals("a sentence belongs to the person", listOf("Yes, go on"), OwnSentences(File(app.noBackupFilesDir, "sentences.json")).apply { read() }.all)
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

    /** The keys that listen, and in which order each was made and went. */
    private class Ears(private val soft: SoftKeys = SoftKeys()) : Keys by soft {
        val now: Set<String> get() = soft.pairs.keys.toSet()
        val course = CopyOnWriteArrayList<String>()
        override fun make() = soft.make().also { course += "made $it" }
        override fun forget(name: String) { soft.forget(name); course += "gone $name" }
    }
    private fun withEars(test: (Ears) -> Unit) = Ears().let { ears ->
        Listening.makeKeys = { ears }
        try { test(ears) } finally { Listening.makeKeys = { PhoneKeys.listening() } }
    }
    private fun switches() { shown!!.onActivity { model().alerts!!.turn(true) }; waitsUntil { model().alerts!!.run { isOn && !isBusy } } }
    private fun TestHost.listens() = ask("devices").getJSONArray("devices").let { all -> List(all.length()) { all.getJSONObject(it).has("listens") } }
    /** Whatever was about to begin has begun. */
    private fun aMomentPasses() = repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(5) }

    /** The half on this phone goes with its pairing. The computer hears of it from whoever unpairs: else its list would say that this phone listens. */
    @Test fun theKeyThatListensGoesWithItsPairing() = withEars { ears ->
        pair(first, null)
        switches()
        assertEquals(1, ears.now.size)
        assertEquals(listOf(true), first.listens())
        val before = calls.size
        shown!!.onActivity { model().unpair() }
        waitsUntil { model().computer == null }
        waitsUntil { ears.now.isEmpty() }
        assertEquals("the computer hears it once, from the key that goes", listOf("/v2/listen/off"), calls.drop(before).map { it.second }.filter { "listen" in it })
        assertEquals(listOf(false), first.listens())
        assertEquals("the pairing begins with the usual word", R.string.cut_off_there_too, model().notice!!.words)
    }

    /** Nobody has switched them off, and whoever relies on them would hear nothing any more. */
    @Test fun theAlertsStayOnWhenTheSameComputerIsPairedAnew() = withEars { ears ->
        pair(first, null)
        switches()
        val old = ears.now.single()
        pair(first, KNOWN)
        waitsUntil { model().alerts!!.run { isOn && !isBusy } }
        val new = ears.now.single()
        assertEquals("the old one goes before the new one is made: nobody hears twice", listOf("made $old", "gone $old", "made $new"), ears.course.toList())
        assertTrue("the new entry at the computer listens", first.listens().last())
        assertTrue("and it is written down", Listening(app).run { state(model().computer!!.key) == Listening.State.ON && isAny })
    }

    /** What the person has switched off, or never on, does not begin by itself. */
    @Test fun whoeverHadNoAlertsHasNoneAfterAnewPairing() = withEars { ears ->
        pair(first, null)
        pair(first, KNOWN)
        aMomentPasses()
        assertEquals(false to emptySet<String>(), model().alerts!!.isOn to ears.now)
        assertEquals(listOf(false, false), first.listens())
    }

    /** Whoever unpairs has ended them. */
    @Test fun whoeverIsUnpairedAndPairedAgainHasNoAlerts() = withEars { ears ->
        pair(first, null)
        switches()
        shown!!.onActivity { model().unpair() }
        waitsUntil { model().computer == null }
        pair(first, null)
        aMomentPasses()
        assertEquals(false to emptySet<String>(), model().alerts!!.isOn to ears.now)
        assertEquals(listOf(false, false), first.listens())
    }

    /** It carries the name of the first one and is another computer. */
    @Test fun aComputerOfTheSameNameGetsNoAlertsAndLeavesThoseOfTheOther() = withEars { ears ->
        pair(first, null)
        switches()
        val ofTheFirst = ears.now
        pair(second, SAME_NAME)
        aMomentPasses()
        assertEquals("only the first one is listened to", false to ofTheFirst, model().alerts!!.isOn to ears.now)
        switches()
        val ofTheSecond = ears.now - ofTheFirst
        pair(second, KNOWN)
        waitsUntil { model().alerts!!.run { isOn && !isBusy } }
        assertTrue("the second one has a new key", (ears.now intersect ofTheSecond).isEmpty() && ears.now.size == 2)
        assertTrue("and that of the first one was not touched", ears.now.containsAll(ofTheFirst) && ears.course.none { it == "gone ${ofTheFirst.single()}" })
    }

    /** The new pairing stands, and the switch did not go on. The person hears of it before they look for it. */
    @Test fun alertsThatCouldNotGoOnAreSaidOverTheHive() = withEars { ears ->
        pair(first, null)
        switches()
        unsigned = "/v2/listen/on"
        pair(first, KNOWN)
        val said = app.getString(R.string.alerts_not_switched)
        waitsUntil { has(said) }
        assertEquals("their page has the reason", listOf(false, R.string.could_not_sign, emptySet<String>()), listOf(model().alerts!!.isOn, model().alerts!!.word, ears.now))
        aMomentPasses()
        assertTrue("no reading wipes it away", has(said))
        answers("Dismiss")
        waitsUntil { !has(said) }
    }

    /** The word stands over the hive, and the person does on the page of the alerts what it asks for. */
    @Test fun whoeverSwitchesThemOnByHandHasHeardIt() = withEars { ears ->
        pair(first, null)
        switches()
        unsigned = "/v2/listen/on"
        pair(first, KNOWN)
        val said = app.getString(R.string.alerts_not_switched)
        waitsUntil { has(said) }
        unsigned = null
        switches()
        waitsUntil { !has(said) }
        assertEquals("and the next start has nothing to say", false to 1, Listening(app).isLost(model().computer!!.key) to ears.now.size)
        shown!!.onActivity { model().alerts!!.turn(false) }
        waitsUntil { model().alerts!!.run { !isOn && !isBusy } }
        aMomentPasses()
        assertFalse("nor has the hive, when they switch them off", has(said))
    }

    /** Whoever stops it when the new pairing is written down already is paired anew all the same. */
    @Test fun whoeverStopsInTheLastMomentKeepsTheAlerts() = withEars { ears ->
        pair(first, null)
        switches()
        val old = model().computer!!.key
        val (isWritten, goesOn) = List(2) { CountDownLatch(1) }
        keys.onWritten = { isWritten.countDown(); goesOn.await(20, TimeUnit.SECONDS) }
        isAllowed(first, KNOWN)
        waitsUntil { isWritten.count == 0L }
        shown!!.onActivity { model().cancel() }
        keys.onWritten = {}
        goesOn.countDown()
        waitsUntil { model().computer!!.key != old && model().alerts!!.run { isOn && !isBusy } }
        assertEquals(1 to true, ears.now.size to first.listens().last())
    }

    /** Android ends the app when the new pairing is written down and before the switch goes on. Nothing goes by itself at the next start, and it is said until the person has read it. */
    @Test fun anAppThatWasEndedInBetweenSaysThatTheAlertsAreOff() = withEars { ears ->
        fun starts() { shown = ActivityScenario.launch(MainActivity::class.java); waitsUntil { isOpen(first) } }
        val said = app.getString(R.string.alerts_not_switched)
        pair(first, null)
        switches()
        shown!!.close()
        val offer = Offer.read(first.ask("pair").getString("link"))
        val code = CompletableFuture<String>()
        val pairing = thread { runBlocking { Pairer(phoneKeys, Computers(app)).pair(offer, "phone") { code.complete(it) } } }
        assertEquals(code.get(20, TimeUnit.SECONDS), first.ask("ask")["confirm"])
        first.ask("y")
        pairing.join(20_000)
        repeat(2) {
            starts()
            waitsUntil { has(said) }
            aMomentPasses()
            assertEquals("start ${it + 1}: nobody listens", listOf(false, emptySet<String>(), listOf(true, false)), listOf(model().alerts!!.isOn, ears.now, first.listens()))
            shown!!.close()
        }
        starts()
        answers("Dismiss")
        waitsUntil { !has(said) && !Listening(app).isLost(model().computer!!.key) }
        shown!!.close()
        starts()
        aMomentPasses()
        assertFalse("the person has read it", has(said))
    }

    /** An alert that nobody can see is none: it is not switched on, and the page of the alerts says why. */
    @Test fun withoutTheRightToShowThemNothingIsSwitchedOn() = withEars { ears ->
        pair(first, null)
        switches()
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        pair(first, KNOWN)
        waitsUntil { model().alerts!!.word != null }
        assertEquals(listOf(false, R.string.alerts_not_allowed, emptySet<String>()), listOf(model().alerts!!.isOn, model().alerts!!.word, ears.now))
        assertEquals(listOf(true, false), first.listens())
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

    /** A name can say for whom somebody works. The phone shows it, of both computers, and writes it nowhere. */
    @Test fun aNameOfAnAgentStandsInNoFile() {
        for (host in listOf(first, second)) { host.ask("agent"); host.ask("wait 2") }
        pair(first, null)
        pair(second, SAME_NAME)
        val model = model()
        fun panes() = model.reading.sessions.flatMap { it.panes }
        waitsUntil { model.reading.sessions.size == 3 && panes().any { it.reach?.agent != null } }
        val agents = panes().mapNotNull { it.reach?.agent }
        val names = model.reading.sessions.flatMap { session -> listOf(session.name) + session.panes.map { it.name } }.filter { name -> name.any(Char::isLetter) }.toSet()
        assertTrue("$names", names.containsAll(listOf("demo", "asks1", "asks2")))
        val visits = model.works.launch {
            for (agent in agents) model.room(agent).talk.run { look(); draft = "half a sentence"; save() }
            model.visit().run { refresh(); model.leaves(this) }
            model.hasSeen(panes(), model.computer!!)
            model.lookAtOthers()
            model.looksForWhatCameBack()
        }
        waitsUntil { visits.isCompleted }
        assertFalse("each step was gone", visits.isCancelled)
        shown!!.moveToState(Lifecycle.State.CREATED)
        assertEquals("what is kept is found: a note for each of them", agents.size, app.filesThatHold("half a sentence").size)
        assertTrue("the settings of the app are looked through too", app.filesThatHold(second.id).any { it.startsWith("shared_prefs") })
        assertEquals(emptyMap<String, List<String>>(), names.associateWith(app::filesThatHold).filterValues { it.isNotEmpty() })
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

    /** For the computer a phone that is paired anew is another one: it says nothing about what the one before has given, and may still type it. */
    @Test fun whatWaitsForAnEarlierPairingIsADoubt() {
        pair(first, null)
        val old = Computers(app).open()!!
        val nowMs = System.currentTimeMillis()
        val (ada, eve) = listOf("1.2.3", "1.2.4").map { AgentId(it, "70.99") }
        for (her in listOf(ada, eve)) {
            val message = TalkMemory.Outgoing("to ${her.pin}", tried = true, keep = Keep("[x]", 0), sentMs = nowMs, pairing = old.device)
            assertTrue(Computers(app).memory(old).save(TalkMemory.Note(kept = listOf(TalkMemory.AtTheComputer(message, nowMs + TalkRoom.KEPT_MS))), TalkMemory.keyOf(her)))
        }
        fun toAda(): Kept.Why? { var why: Kept.Why? = null; shown!!.onActivity { why = model().room(ada).talk.kept.single().back }; return why }
        assertNull("it waits", toAda())
        pair(first, KNOWN)
        assertTrue(old.device != Computers(app).open()!!.device)
        assertEquals(Kept.Why.UNCERTAIN, toAda())
        waitsUntil { model().allBack.map { it.one.message.text to it.one.why }.toSet() == listOf("to 1.2.3", "to 1.2.4").map { it to Kept.Why.UNCERTAIN }.toSet() }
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

    private fun does(work: suspend () -> Unit) { var isDone = false; shown!!.onActivity { model().works.launch { work(); isDone = true } }; waitsUntil { isDone } }
    private fun goes(host: TestHost) { shown!!.onActivity { model().goTo(host.id) }; waitsUntil { isOpen(host) } }
    /** What the hive called her before the second one was opened. */
    private var called = ""
    /** Written to the agent of the first one, whose call cannot leave until the latch is open, and then the second one is opened. */
    private fun waitsWhileTheSecondIsOpen(hold: CountDownLatch): Pair<AgentId, TalkRoom> {
        first.ask("agent")
        first.ask("tells Good morning")
        pair(second, null)
        pair(first, SAME_NAME)
        fun pane() = model().reading.sessions.flatMap { it.panes }.singleOrNull { it.reach?.keeps == true && it.reach!!.canType }
        waitsUntil { pane() != null }
        val (pane, her) = pane()!!.let { it to it.reach!!.agent!! }
        val room = model().room(her)
        does { room.talk.update(pane.reach, pane.state); room.talk.look() }
        held = "/v2/say"
        holds.set(hold)
        shown!!.onActivity { room.talk.draft = "one"; room.scope.launch { room.talk.send("[Written at 14:38]") } }
        waitsUntil { room.talk.fate == TalkRoom.Fate.Sending }
        called = model().reading.sessions.nameOf(her)
        goes(second)
        return her to room.talk
    }
    private fun said() = calls.filter { it.second == "/v2/say" }.map { it.first }

    /** By its own line, and once. The words were for an agent of one computer, and the other one never sees them. */
    @Test fun whatWaitsGoesToItsOwnComputerWhileAnotherIsOpen() {
        val hold = CountDownLatch(1)
        val (her, talk) = waitsWhileTheSecondIsOpen(hold)
        val id = talk.outgoing!!.id
        assertTrue("or this shows nothing", called.isNotEmpty())
        assertEquals("from the first moment", listOf(Triple(id, name(first), called)), model().allBack.map { Triple(it.one.message.id, it.computer, it.one.name) })
        hold.countDown()
        waitsUntil { talk.fate == TalkRoom.Fate.Unsure }
        holds.set(null)
        waitsUntil { does { model().lookAtOthers() }; assertEquals("no other computer hears them", emptyList<String>(), said() - first.id); talk.outgoing == null }
        assertEquals(listOf(first.id), said())
        assertEquals("the computer has it", listOf(id to null), talk.kept.map { it.message.id to it.back })
        assertEquals(emptyList<Any>(), model().allBack)
        goes(first)
        assertTrue("one talk, so nothing is said twice", model().room(her).talk === talk)
        does { model().looksForWhatCameBack() }
        assertEquals(listOf(first.id), said())
    }

    /** For the computer this phone is another one now. */
    @Test fun whatWaitsElsewhereDoesNotGoWithANewPairing() {
        val hold = CountDownLatch(1)
        val (her, talk) = waitsWhileTheSecondIsOpen(hold)
        val id = talk.outgoing!!.id
        hold.countDown()
        waitsUntil { talk.fate == TalkRoom.Fate.Unsure }
        pair(first, KNOWN)
        holds.set(null)
        does { model().looksForWhatCameBack(); model().works.launch { talk.asksForKept() }.join(); model().lookAtOthers() }
        assertTrue(model().room(her).talk !== talk)
        assertEquals(listOf(id to Kept.Why.UNCERTAIN), model().room(her).talk.kept.map { it.message.id to it.back })
        assertEquals(emptyList<String>(), said())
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
            room.ways.answer(1, "ab".repeat(32), her, UUID.randomUUID(), Tap(SystemClock.elapsedRealtime()))
            room.ways.stop("1797801012345", her, UUID.randomUUID())
            room.ways.begin("3f2a9c1e5b7d4860", UUID.randomUUID(), Tap(SystemClock.elapsedRealtime()))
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
    @Test fun oneThatIsTakenOffBringsNobodyAnywhere() = bringsNobodyOnceItsKeyIsGone { model().unpair() }

    /** Nobody asked for it here: the phone itself finds that the key of the open one is lost, and takes the pairing off. */
    @Test fun oneWhoseKeyIsLostBringsNobodyAnywhere() = bringsNobodyOnceItsKeyIsGone { keys.pairs.remove(model().computer!!.key) }

    /** [goes]: what ends the pairing of the open one. */
    private fun bringsNobodyOnceItsKeyIsGone(goes: () -> Unit) {
        pair(first, null)
        pair(second, SAME_NAME)
        val answer = CompletableDeferred<Reply>()
        val room = asksTheOpenOne(answer)
        val before = made.size
        val goesOn = CountDownLatch(1)
        // It answers while it is being taken off: its key is gone, and the app shows it still.
        onGone.set { answer.complete(bringsToAThirdOne()); goesOn.await(20, TimeUnit.SECONDS) }
        shown!!.onActivity { goes() }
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
