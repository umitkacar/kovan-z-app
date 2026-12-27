package io.github.umitkacar.kovanz.link

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.alerts.ListeningService
import io.github.umitkacar.kovanz.alerts.Notices
import io.github.umitkacar.kovanz.brake.BrakeMemory
import io.github.umitkacar.kovanz.brake.Braked
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole app with two real computers, and a finger on an alert or on the home screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class TouchTest {
    @get:Rule(order = 0) val first = TestHost()
    @get:Rule(order = 1) val second = TestHost()
    @get:Rule(order = 2) val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    /** A stop cannot leave the phone before it is open. */
    @Volatile private var gate = CountDownLatch(0)
    /** Nor anything else before this one is. */
    @Volatile private var door = CountDownLatch(0)
    /** For which certificate a stop was signed. */
    private val stops = CopyOnWriteArrayList<String>()
    private val phoneKeys = object : Keys by keys {
        override fun open(name: String): PhoneKey = keys.open(name).let { key -> object : PhoneKey by key {
            override fun sign(text: ByteArray): ByteArray {
                val lines = String(text).lines()
                door.await(40, TimeUnit.SECONDS)
                if (lines[3] == "/v2/stop") { gate.await(40, TimeUnit.SECONDS); stops += lines[1] }
                return key.sign(text)
            }
        } }
    }
    private var answer: ((Boolean) -> Unit)? = null
    init {
        Joy.opening = { OpeningRun.Kind.NONE }
        SettingsStore(app).wasOffered = true
        MainActivity.owner = { object : Owner {
            override val asksOnAPageOfItsOwn = false
            override fun ask(answer: (Boolean) -> Unit) { this@TouchTest.answer = answer }
        } }
    }
    private var shown: ActivityScenario<MainActivity>? = null
    @After fun close() { door.countDown(); shown?.close(); MainActivity.models = null; MainActivity.owner = ::PhoneOwner; Listening.waiting = emptyList(); Listening.makeKeys = { PhoneKeys.listening() }; ListeningService.listen = listen }
    private val listen = ListeningService.listen

    private val TestHost.id get() = fingerprint.lowercase()
    private fun model(): AppModel { var model: AppModel? = null; shown!!.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }; return model!! }
    private fun waitsUntil(isTrue: () -> Boolean) = screen.waitUntil(30_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); screen.waitForIdle(); isTrue() }
    private fun has(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun press(text: String) {
        waitsUntil { screen.onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
        // The bar and a notice do not scroll, and a page does.
        if (screen.onAllNodes(hasText(text) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) screen.onNodeWithText(text).performScrollTo()
        screen.onNodeWithText(text).performClick()
    }
    private fun isOpen(host: TestHost) = model().computer?.id == host.id && model().reading.link == HiveReading.Link.LIVE
    private fun pairing(host: TestHost) = Computers(app).all().single { it.id == host.id }.key
    private fun waitsAt(host: TestHost, count: Int) { host.ask("wait $count") }
    /** Their names as they stand on the glass: neither the id nor the name of a session. */
    private fun waiting() = HiveCall.waiting(model().reading.sessions).map { (session, pane) -> session.labels.getValue(pane.id) }

    private fun pair(host: TestHost) {
        val link = host.ask("pair").getString("link")
        if (shown == null) {
            MainActivity.models = viewModelFactory { initializer { AppModel(app, phoneKeys).endsWithItsTest() } }
            shown = ActivityScenario.launch(Intent(app, MainActivity::class.java).apply { action = Intent.ACTION_VIEW; data = Uri.parse(link) })
        } else shown!!.onActivity { model().open(link) }
        press("Pair")
        waitsUntil { model().pairing?.code != null }
        host.ask("ask")
        host.ask("y")
        waitsUntil { model().pairing == null && isOpen(host) }
    }
    private fun both() { pair(first); pair(second) }

    private fun comes(intent: Intent) = shown!!.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, intent) }
    /** What stands behind the alert, as the service posts it. */
    private fun alert(): Intent {
        Notices(app).alert()
        return shadowOf(shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Notices.ALERT).contentIntent).savedIntent
    }
    private fun homeScreen() = shadowOf(Touch.on(Touch.From.HOME_SCREEN, app)).savedIntent
    /** Nothing of the touch is on its way any more. */
    private fun isFollowed() = model().run { touch == null && led == null && !isUnderWay }
    private fun showsHer() = screen.onAllNodesWithTag("title").fetchSemanticsNodes().isNotEmpty()

    /** She waits at the one that is not open, while the settings of the other one stand there. */
    @Test fun anAlertLeadsToTheRightComputerAndToHer() {
        both()
        waitsAt(first, 1)
        Listening.waiting = listOf(pairing(first))
        press("Settings")
        comes(alert())
        waitsUntil { isOpen(first) && showsHer() && isFollowed() }
        assertEquals("she alone waits", 1, waiting().size)
        assertEquals("the page is hers", listOf(waiting().single(), "needs you"), screen.onNodeWithTag("title").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        assertFalse(model().isAlertOver)
        assertEquals("the next start begins there", first.id, Computers(app).open()!!.id)
    }

    /** The person turns away at the door: she was not seen, so the alert stays, and whoever begins to wait now rings. */
    @Test fun aClosedDoorHasSeenNobody() {
        SettingsStore(app).chosen = Chosen(hasDoor = true)
        pair(first)
        fun stands() = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Notices.ALERT) != null
        waitsUntil { Listening.isAppInFront }
        shown!!.moveToState(Lifecycle.State.CREATED)
        assertFalse(Listening.isAppInFront)
        Notices(app).alert()
        answer = null
        shown!!.moveToState(Lifecycle.State.RESUMED)
        waitsUntil { answer != null }
        assertFalse("the door is closed", model().gate.isOpen)
        assertTrue("nobody has seen her", stands())
        assertFalse(Listening.isAppInFront)
        shown!!.onActivity { answer!!(false) }
        shown!!.moveToState(Lifecycle.State.CREATED)
        assertTrue("nor after a no", stands())
        answer = null
        shown!!.moveToState(Lifecycle.State.RESUMED)
        waitsUntil { answer != null }
        shown!!.onActivity { answer!!(true) }
        waitsUntil { Listening.isAppInFront }
        assertFalse("the hive says it now", stands())
    }

    /** Android ends the app while the door is closed, and keeps only what the page has written down. */
    @Test fun aTouchThatWaitsBehindTheDoorOutlivesTheAppAndCountsOnce() {
        SettingsStore(app).chosen = Chosen(hasDoor = true)
        pair(first)
        waitsAt(first, 1)
        Listening.waiting = listOf(pairing(first))
        shown!!.close()
        shown = null
        val visit = alert()
        fun start(kept: Bundle?) = Robolectric.buildActivity(MainActivity::class.java, Intent(visit)).also { if (kept == null) it.setup() else it.setup(kept) }
        fun ActivityController<MainActivity>.model() = ViewModelProvider(get())[AppModel::class.java]
        fun ActivityController<MainActivity>.isEnded() = Bundle().also { pause().stop().saveInstanceState(it).destroy() }

        answer = null
        val before = start(null)
        waitsUntil { answer != null }
        assertEquals("it waits", Touch.From.ALERT, before.model().touch?.from)
        val kept = before.isEnded()

        answer = null
        val again = start(kept)
        waitsUntil { answer != null }
        assertEquals("it waits still, and nobody was looked for", Touch.From.ALERT to null, again.model().run { touch?.from to led })
        answer!!(true)
        waitsUntil { showsHer() }
        waitsUntil { again.model().run { touch == null && led == null && !isUnderWay } }
        val followed = again.isEnded()

        val last = start(followed)
        waitsUntil { last.model().isKnown }
        assertNull("two starts are not two touches", last.model().touch)
        last.isEnded()
    }

    /** That page lies over the hive and over every agent. */
    @Test fun whatHappenedDoesNotStayInFrontOfHer() {
        both()
        waitsAt(second, 1)
        waitsUntil { waiting().size == 1 }
        Listening.waiting = listOf(pairing(second))
        press("Inbox")
        press("What happened")
        waitsUntil { screen.onAllNodesWithTag("happened").fetchSemanticsNodes().isNotEmpty() }
        comes(alert())
        waitsUntil { isOpen(second) && showsHer() && isFollowed() }
        assertEquals(0, screen.onAllNodesWithTag("happened").fetchSemanticsNodes().size)
    }

    @Test fun withTwoOfThemTheHiveIsThePlace() {
        both()
        waitsAt(first, 2)
        Listening.waiting = listOf(pairing(first))
        comes(alert())
        waitsUntil { isOpen(first) && isFollowed() }
        assertEquals(2, waiting().size)
        assertFalse(showsHer())
    }

    /** Somebody waits at both. Nobody is taken away from the hive that stands there. */
    @Test fun theOpenOneComesFirst() {
        both()
        waitsAt(first, 1)
        waitsAt(second, 1)
        Listening.waiting = listOf(pairing(first), pairing(second))
        comes(alert())
        waitsUntil { showsHer() && isFollowed() }
        assertTrue(isOpen(second))
    }

    /** The open one has no alerts on, so the alert was not about it, though somebody waits there too. */
    @Test fun whoeverWasHeardComesBeforeTheOpenOne() {
        both()
        waitsAt(first, 1)
        waitsAt(second, 1)
        Listening.waiting = listOf(pairing(first))
        comes(alert())
        waitsUntil { isOpen(first) && showsHer() && isFollowed() }
    }

    /** The app was ended meanwhile, or the touch comes from the home screen: nobody has told it where. */
    @Test fun withoutAWordItLooksWhoWaits() {
        both()
        waitsAt(first, 1)
        comes(homeScreen())
        waitsUntil { isOpen(first) && waiting().size == 1 && isFollowed() }
        assertFalse("the home screen leads to the hive, though she alone waits", showsHer())
        comes(alert())
        waitsUntil { showsHer() && isFollowed() }
    }

    @Test fun whenNobodyWaitsAnyMoreItSaysSo() {
        both()
        press("Settings")
        comes(homeScreen())
        waitsUntil { isFollowed() }
        assertTrue("it has promised nothing", isOpen(second) && !has(OVER) && !has("Appearance"))
        comes(alert())
        waitsUntil { isFollowed() && has(OVER) }
        press("Dismiss")
        waitsUntil { !has(OVER) }
    }

    /** Her turn has ended in an error. The hive calls for her as for one who asks, so the home screen leads there and not to her. */
    @Test fun whoseTurnHasFailedIsFoundByEveryTouch() {
        both()
        first.ask("fails 1")
        comes(homeScreen())
        waitsUntil { isOpen(first) && has("1 agent needs you") && isFollowed() }
        assertTrue(has("She has stopped at an error"))
        assertFalse(showsHer())
        shown!!.onActivity { model().goTo(second.id) }
        waitsUntil { isOpen(second) }
        comes(alert())
        waitsUntil { isOpen(first) && showsHer() && isFollowed() }
        assertFalse(model().isAlertOver)
    }

    @Test fun nobodyWaitsIsTakenBackWhenATurnFails() {
        pair(first)
        comes(alert())
        waitsUntil { isFollowed() && has(OVER) }
        first.ask("fails 1")
        waitsUntil { waiting().size == 1 && !has(OVER) }
    }

    /** One that does not answer: nobody knows whether somebody waits there. */
    @Test fun ofASilentOneItClaimsNothing() {
        pair(first)
        Computers(app).write(PairedComputer(listOf(Address("127.0.0.1", 1)), "ab".repeat(32), "0123456789abcdef", "away", keys.make()))
        shown!!.onActivity { model().goTo(first.id) }
        shown!!.close()
        shown = ActivityScenario.launch(alert().setComponent(ComponentName(app, MainActivity::class.java)))
        waitsUntil { model().paired.size == 2 && model().computer != null }
        shown!!.onActivity { model().goTo(first.id) }
        waitsUntil { isOpen(first) }
        comes(alert())
        waitsUntil { isFollowed() }
        assertFalse(has(OVER))
        assertTrue(isOpen(first))
    }

    /** Behind the closed door it waits: no hive is opened and nobody is looked for. */
    @Test fun theDoorComesBeforeIt() {
        both()
        waitsAt(first, 1)
        Listening.waiting = listOf(pairing(first))
        shown!!.onActivity { model().choices.door(true, MainActivity.owner(it)) }
        // The page hears of the door with its next picture, and a person cannot leave sooner.
        screen.waitForIdle()
        shown!!.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        comes(alert())
        shown!!.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitsUntil { answer != null }
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(5) }
        assertTrue(!model().gate.isOpen && model().computer?.id == second.id)
        assertNotNull("it is not lost", model().touch)
        shown!!.onActivity { answer!!(true) }
        waitsUntil { isOpen(first) && showsHer() && isFollowed() }
    }

    /** The computer that is not open has ended the alerts. The quiet notice leads to its page, over whatever stood there. */
    @Test fun theQuietNoticeLeadsToTheAlertsThatHaveEnded() {
        both()
        Listening.makeKeys = { keys }
        ListeningService.listen = { _, _, _, _ -> awaitCancellation() }
        val listening = Listening(app)
        for (host in listOf(first, second)) { listening.prepare(pairing(host)); assertTrue(listening.begin(pairing(host))) }
        listening.end(pairing(first))
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        fun quiet() = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Notices.STANDING)
        waitsUntil { quiet()?.extras?.getCharSequence(Notification.EXTRA_TEXT) != null }
        val touch = shadowOf(quiet().contentIntent).savedIntent
        assertTrue("it names nobody", touch.extras?.isEmpty != false && touch.data == null)
        press("Settings")
        waitsUntil { has("Appearance") }
        comes(touch)
        waitsUntil { isOpen(first) && has("The computer has ended the alerts for this phone.") && has("Tell me when an agent needs me") && isFollowed() }
        // The way back is the usual one, and nobody is led there twice.
        screen.onNodeWithContentDescription("Back").performClick()
        waitsUntil { has("Appearance") }
        // Switched on again meanwhile: the old notice leads to the app and claims nothing.
        listening.prepare(pairing(first)); assertTrue(listening.begin(pairing(first)))
        comes(touch)
        waitsUntil { isFollowed() }
        assertTrue(isOpen(first) && !has(OVER) && !has("Tell me when an agent needs me"))
        service.destroy()
    }

    private fun works() = model().reading.sessions.any { session -> session.panes.any { it.reach?.turn != null } }
    private fun aWhile() = repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
    /** The first one is open, an agent works there, and all are being stopped: the stop has not left the phone yet. */
    private fun stopsAll() {
        shown!!.onActivity { model().goTo(first.id) }
        waitsUntil { isOpen(first) && works() && !model().brake!!.room.isHolding }
        stops.clear()
        gate = CountDownLatch(1)
        shown!!.onActivity { model().brake!!.hold(model().reading.sessions) }
        waitsUntil { model().brake!!.room.asked.size == 1 }
    }
    private fun report() = Computers(app).memory(first.id).let { BrakeMemory(it).load()!! }

    /** Whoever has stopped all gets the stops sent, whatever they touch next: by hand, by an alert, and by the notice that alerts have ended. */
    @Test fun nothingBreaksOffTheStopOfAll() {
        first.ask("agent")
        first.ask("busy")
        both()
        Listening.makeKeys = { keys }
        ListeningService.listen = { _, _, _, _ -> awaitCancellation() }
        val listening = Listening(app)
        for (host in listOf(first, second)) { listening.prepare(pairing(host)); assertTrue(listening.begin(pairing(host))) }
        waitsAt(second, 1)
        for ((way, touches) in listOf<Pair<String, () -> Unit>>(
            "by hand" to { shown!!.onActivity { model().goTo(second.id) } },
            "an alert" to { Listening.waiting = listOf(pairing(second)); comes(alert()) },
            "the alerts have ended" to { listening.end(pairing(second)); comes(shadowOf(Touch.on(Touch.From.ENDED, app)).savedIntent) },
        )) {
            stopsAll()
            touches()
            waitsUntil { has("Then ${model().names.getValue(second.id)} opens.") }
            aWhile()
            assertEquals("$way: it waits for the stop", first.id to emptyList<String>(), model().computer!!.id to stops.toList())
            gate.countDown()
            waitsUntil { isOpen(second) }
            assertEquals("$way: the stop has gone out, to the computer that it was meant for", listOf(first.id), stops.distinct())
            assertFalse("$way: and nothing waits any more", has("First all agents on this computer are being stopped."))
            waitsUntil { report().isOver }
            assertFalse("$way: what waited there was asked for", Braked.Miss.TASKS in report().misses)
            Listening.waiting = emptyList()
        }
    }

    /** The person thinks better of it while they wait. */
    @Test fun theLastTouchCountsWhileAllAreBeingStopped() {
        first.ask("agent")
        first.ask("busy")
        both()
        val byHand = { shown!!.onActivity { model().goTo(second.id) }; Unit }
        for ((way, leaves, touches) in listOf<Triple<String, () -> Unit, () -> Unit>>(
            Triple("by hand", byHand) { shown!!.onActivity { model().goTo(first.id) } },
            Triple("an alert", byHand) { Listening.waiting = listOf(pairing(first)); comes(alert()) },
            Triple("the button", byHand) { press("Stay here") },
            Triple("the button, behind an alert", { waitsAt(second, 1); Listening.waiting = listOf(pairing(second)); comes(alert()) }) { press("Stay here") },
        )) {
            stopsAll()
            leaves()
            waitsUntil { model().opensNext != null }
            touches()
            waitsUntil { model().opensNext == null }
            gate.countDown()
            waitsUntil { !model().brake!!.room.isAsking && isFollowed() }
            aWhile()
            assertEquals("$way: they have stayed", first.id, model().computer!!.id)
        }
    }

    /** At its end another computer is open. Who breaks it off while it waits has lost nothing. */
    @Test fun aPairingBeginsBehindTheStopOfAll() {
        first.ask("agent")
        first.ask("busy")
        pair(first)
        val link = second.ask("pair").getString("link")
        fun begins() {
            stopsAll()
            shown!!.onActivity { model().open(link) }
            press("Pair")
            waitsUntil { has("Then the pairing begins.") }
            aWhile()
            assertEquals("nothing has begun", Triple(first.id, null, emptyList<String>()), Triple(model().computer!!.id, model().pairing!!.code, stops.toList()))
        }
        begins()
        press("Cancel")
        waitsUntil { model().pairing == null }
        shown!!.onActivity { model().dismiss() }
        gate.countDown()
        waitsUntil { !model().brake!!.room.isAsking }
        assertEquals(listOf(first.id) to listOf(first.id), stops.distinct() to model().paired.map { it.id })
        begins()
        gate.countDown()
        waitsUntil { model().pairing?.code != null }
        assertEquals("the stop has gone out before", listOf(first.id), stops.distinct())
        second.ask("ask")
        second.ask("y")
        waitsUntil { model().pairing == null && isOpen(second) }
        waitsUntil { report().isOver }
    }

    /** Its key goes with the pairing, and without it nobody can be stopped there from here. */
    @Test fun theOpenComputerIsTakenOffBehindTheStopOfAll() {
        first.ask("agent")
        first.ask("busy")
        both()
        stopsAll()
        val yes = object : Owner { override val asksOnAPageOfItsOwn = false; override fun ask(answer: (Boolean) -> Unit) = answer(true) }
        shown!!.onActivity { model().introduce("studio", yes) }
        assertNotNull("or this shows nothing", model().introduction)
        shown!!.onActivity { model().unpair() }
        waitsUntil { has("Then this phone is unpaired. Keep the app open.") }
        shown!!.onActivity { model().introduce("studio", yes) }
        assertNull("whoever is taken off brings the phone nowhere any more", model().introduction)
        aWhile()
        assertEquals(first.id to emptyList<String>(), model().computer!!.id to stops.toList())
        gate.countDown()
        waitsUntil { isOpen(second) }
        assertEquals(listOf(first.id) to listOf(second.id), stops.distinct() to model().paired.map { it.id })
        assertFalse(has("Then this phone is unpaired."))
    }

    /** The card comes in where the thumb was about to send. What meets it in the first moment was meant for something else. */
    @Test fun aTouchInTheFirstMomentOfTheCardIsNone() {
        first.ask("agent")
        first.ask("busy")
        both()
        stopsAll()
        screen.mainClock.autoAdvance = false
        try {
            shown!!.onActivity { model().goTo(second.id) }
            var steps = 0
            while (screen.onAllNodesWithText("Stay here").fetchSemanticsNodes().isEmpty()) {
                assertTrue("the card comes", steps++ < 500)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
                screen.mainClock.advanceTimeByFrame()
            }
            screen.onNodeWithText("Stay here").assertIsNotEnabled().performTouchInput { click() }
            screen.mainClock.advanceTimeByFrame()
            assertTrue("they still go there", model().opensNext != null)
        } finally { screen.mainClock.autoAdvance = true }
        press("Stay here")
        waitsUntil { model().opensNext == null }
        gate.countDown()
        waitsUntil { !model().brake!!.room.isAsking && isFollowed() }
        aWhile()
        assertEquals(first.id, model().computer!!.id)
    }

    /** Behind a touch the app asks one computer after the other for a while, and leads there. Whoever opens one by hand meanwhile is not carried away again. */
    @Test fun whoeverOpensAComputerByHandIsNotCarriedAway() {
        both()
        waitsAt(first, 1)
        door = CountDownLatch(1)
        comes(homeScreen())
        waitsUntil { model().isUnderWay }
        shown!!.onActivity { model().goTo(second.id) }
        assertFalse("nobody walks on behind their back", model().isUnderWay)
        door.countDown()
        aWhile()
        assertEquals("the one that they opened", second.id, model().computer!!.id)
    }

    /** No word ever comes. The person is held for some seconds and not for good, and the report claims nothing. */
    @Test fun aSilentComputerHoldsNobodyForGood() {
        first.ask("agent")
        first.ask("busy")
        both()
        stopsAll()
        shown!!.onActivity { model().goTo(second.id) }
        waitsUntil { model().opensNext != null }
        try {
            repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); Thread.sleep(20) }
            waitsUntil { isOpen(second) }
        } finally { gate.countDown() }
        waitsUntil { report().isOver }
        // A look can have come before that. Of her stop nobody knows anything all the same.
        assertEquals(listOf(null), report().ones.map { it.end })
        assertEquals("without a look the report says so", !report().isSeen, Braked.Miss.HIVE in report().misses)
    }

    /** The place in the manifest is for this app alone, and what comes by another one is no touch, whatever it says. */
    @Test fun nobodyElseCanSendIt() {
        val about = app.packageManager.getActivityInfo(ComponentName(app, Touch.PLACE), 0)
        assertEquals(false to MainActivity::class.java.name, about.exported to about.targetActivity)
        val mine = alert()
        assertEquals(Touch.From.ALERT, Touch.of(mine)!!.from)
        assertEquals(Touch.From.HOME_SCREEN, Touch.of(homeScreen())!!.from)
        assertTrue("no name and no id is in it", mine.extras?.isEmpty != false && mine.data == null)
        assertNull(Touch.of(Intent(mine).setComponent(ComponentName(app, MainActivity::class.java))))
        assertNull("an old one, from the list of the last apps", Touch.of(Intent(mine).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertNull(Touch.of(Intent(mine).setAction("another")))
    }

    private companion object { const val OVER = "Nobody waits for you any more." }
}
