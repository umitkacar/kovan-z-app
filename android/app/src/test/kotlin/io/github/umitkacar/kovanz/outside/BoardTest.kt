package io.github.umitkacar.kovanz.outside

import android.app.Application
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.alerts.Notices
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import java.io.File
import java.time.Duration
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the app and its listening service tell the bee outside, and where a touch of it leads. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class BoardTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val words = Words(app)
    private val manager = AppWidgetManager.getInstance(app)
    private var writings = 0
    private val later = Board.later
    init {
        Joy.opening = { OpeningRun.Kind.NONE }
        SettingsStore(app).wasOffered = true
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7)
        Board.later = { context, write -> writings++; write(); HomeBee.show(context) }
    }
    private var shown: ActivityScenario<MainActivity>? = null
    @After fun close() { shown?.close(); Board.later = later; MainActivity.models = null; MainActivity.owner = ::PhoneOwner }

    private fun place() = shadowOf(manager).bindAppWidgetId(1, ComponentName(app, HomeBee::class.java))
    private fun texts(view: View): List<String> = when {
        view.visibility != View.VISIBLE -> emptyList()
        view is TextView -> listOf(view.text.toString())
        view is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun onTheHomeScreen() = texts(shadowOf(manager).getViewFor(1))
    private fun passes(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun paired(n: Int = 1) = PairedComputer(listOf(Address("127.0.0.1", n)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also(Computers(app)::write)
    private fun tally(waiting: Int, working: Int) = HiveStory.Tally(working = working, waiting = waiting)

    // ---- the numbers

    @Test fun theSameNumberIsNoNewsUntilThePersonLeaves() {
        place()
        val board = Board(app)
        repeat(20) { board.read("a", tally(2, 5)); passes(3_000) }
        assertEquals(1, writings)
        val last = SystemClock.elapsedRealtime() - 3_000
        board.leaves()
        assertEquals("as old as the last reading", last, words.all().getValue("a").at.ticksMs)
        board.leaves()
        assertEquals(2, writings)
        board.read("a", tally(3, 4))
        assertEquals(3 to 3, writings to words.all().getValue("a").waiting)
    }

    @Test fun aComputerThatIsSilentKeepsTheTimeOfItsLastWord() {
        place()
        val board = Board(app)
        board.read("a", tally(2, 5))
        val read = words.all().getValue("a")
        passes(60_000)
        repeat(3) { board.silent("a") }
        assertEquals(read.copy(state = Word.State.SILENT), words.all()["a"])
        assertEquals("said once", 2, writings)
        board.read("a", tally(2, 5))
        assertEquals("the same numbers, and it answers again", Word.State.ANSWERS, words.all().getValue("a").state)
        board.off("a")
        assertNull("nothing of its hive stays", words.all().getValue("a").waiting)
        board.read("a", tally(1, 5), failed = 1)
        board.off("a")
        assertEquals("nor who had failed there", null to 0, words.all().getValue("a").run { waiting to failed })
    }

    @Test fun withoutABeeNothingIsWritten() {
        val board = Board(app)
        board.read("a", tally(2, 5))
        board.leaves()
        Board.heard(app, "a", somebodyWaits = true, isAppInFront = false)
        assertEquals(0, writings)
        assertTrue(words.all().isEmpty())
    }

    @Test fun whoListensSpeaksOnlyWhileTheAppIsAway() {
        place()
        Board(app).read("a", tally(2, 5))
        Board.heard(app, "a", somebodyWaits = true, isAppInFront = true)
        assertEquals("the app knows more", 2, words.all().getValue("a").waiting)
        Board(app).read("a", tally(0, 5))
        Board.heard(app, "a", somebodyWaits = false, isAppInFront = true)
        assertEquals("and that nobody waits it knows itself", 5, words.all().getValue("a").working)
        passes(60_000)
        Board.heard(app, "a", somebodyWaits = false, isAppInFront = false)
        assertEquals("a newer digit, and no number beside it", 0 to null, words.all().getValue("a").run { waiting to working })
        Board.unheard(app, "a", isAppInFront = false)
        assertEquals(Word.State.SILENT, words.all().getValue("a").state)
    }

    // ---- nobody is said to wait only when that is known of everybody

    /** Two waited there when it was last read. The other computer knows nothing of them. */
    @Test fun whoWaitedAtASilentComputerIsNotForgotten() {
        place()
        val (one, other) = paired(1) to paired(2)
        val board = Board(app)
        board.read(one.key, tally(2, 5))
        board.read(other.key, tally(0, 3))
        assertEquals("2 agents need you", onTheHomeScreen().first())
        board.silent(one.key)
        assertNotEquals("Nobody needs you", onTheHomeScreen().first())
    }

    /** Whether somebody waits in a session that could not be read nobody can say. */
    @Test fun aSessionThatCouldNotBeReadIsNoComfort() {
        place()
        val one = paired()
        Board(app).read(one.key, listOf(Session("s", "s", emptyList(), isUnavailable = true)))
        assertNotEquals("Nobody needs you", onTheHomeScreen().first())
    }

    /** The phone has heard it between the last reading and the moment in which the person leaves. The next answer can take four minutes. */
    @Test fun whoWasHeardWhileTheAppWasOpenIsNotLost() {
        place()
        val one = paired()
        val board = Board(app)
        board.read(one.key, tally(0, 3))
        passes(1_000)
        Board.heard(app, one.key, somebodyWaits = true, isAppInFront = true)
        board.leaves()
        assertNotEquals("Nobody needs you", onTheHomeScreen().first())
    }

    /** Behind the door the hive says nothing, so nobody has seen who waits. */
    @Test fun anAlertStaysAsLongAsTheDoorIsClosed() {
        SettingsStore(app).chosen = Chosen(hasDoor = true)
        paired()
        val model = model()
        assertFalse(model.gate.isOpen)
        Notices(app).alert()
        model.isInFront(true)
        model.isInFront(false)
        assertNotNull(shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Notices.ALERT))
    }

    /** With a door no reading is written down, so nothing else could take the word back. */
    @Test fun behindADoorAlsoNobodyIsHeardInFront() {
        place()
        val board = Board(app)
        board.door(true)
        Board.heard(app, "a", somebodyWaits = true, isAppInFront = false)
        passes(1_000)
        Board.heard(app, "a", somebodyWaits = false, isAppInFront = true)
        assertEquals(0, words.all().getValue("a").waiting)
    }

    // ---- the whole app

    private val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("agents.json").readText()).getJSONObject("reply")
    private val all = Session.all(Reply.read(200, reply.getJSONObject("body").toString().toByteArray()))
    /** She alone, and she waits. */
    private val sheWaits = all.map { s -> s.copy(panes = s.panes.filter { it.id == "%0" }.map { it.copy(state = Pane.State.BLOCKED) }) }
    private fun until(isTrue: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isTrue() && System.nanoTime() < end) { passes(50); Thread.sleep(5) }
        assertTrue(isTrue())
    }
    private fun model() = AppModel(app, keys).endsWithItsTest().also { until { it.isKnown } }
    private val yes = object : Owner { override val asksOnAPageOfItsOwn = false; override fun ask(answer: (Boolean) -> Unit) = answer(true) }

    /** The bee stands there with a number when the person puts the door there. In the moment in which the door is written down no number is left. */
    @Test fun aDoorTakesTheNumbersOffTheHomeScreen() {
        place()
        paired()
        val model = model()
        model.hears(sheWaits, System.currentTimeMillis())
        assertEquals("1 agent needs you", onTheHomeScreen().first())
        val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val left = mutableListOf<Set<String>>()
        val looks = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "door") left += words.all().keys }
        settings.registerOnSharedPreferenceChangeListener(looks)
        model.choices.door(true, yes)
        settings.unregisterOnSharedPreferenceChangeListener(looks)
        assertEquals("the numbers went first", listOf(emptySet<String>()), left)
        assertEquals(listOf("The hive is closed"), onTheHomeScreen())
        model.hears(sheWaits, System.currentTimeMillis())
        model.isInFront(false)
        assertTrue("and none comes after it", words.all().isEmpty())
        model.choices.door(false, yes)
        model.hears(sheWaits, System.currentTimeMillis())
        assertEquals("1 agent needs you", onTheHomeScreen().first())
    }

    @Test fun aProgramBehindHerIsNoWorkOnTheHomeScreen() {
        place()
        val one = paired()
        val model = model()
        fun hears(mode: String?) {
            val body = JSONObject(reply.getJSONObject("body").toString())
            body.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(0).put("work_mode", mode)
            model.hears(Session.all(Reply.read(200, body.toString().toByteArray())), System.currentTimeMillis())
        }
        hears(null)
        assertEquals(1 to 1, words.all().getValue(one.key).run { waiting to working })
        hears("background")
        assertEquals("the other one still waits", 1 to 0, words.all().getValue(one.key).run { waiting to working })
    }

    /** As the computer says it: her state is "unknown", and the reason beside it says which of the two it is. */
    @Test fun whatStandsBehindUnknownIsSaidOnTheHomeScreen() {
        place()
        val one = paired()
        val model = model()
        fun hears(detail: String) {
            val body = JSONObject(reply.getJSONObject("body").toString())
            val panes = body.getJSONObject("data").getJSONArray("sessions").getJSONObject(0).getJSONArray("panes")
            panes.remove(1)
            panes.getJSONObject(0).put("state", "unknown").put("detail", detail)
            model.hears(Session.all(Reply.read(200, body.toString().toByteArray())), System.currentTimeMillis())
        }
        hears("last_turn_failed")
        assertEquals("1 agent needs you", onTheHomeScreen().first())
        model.isInFront(false)
        passes(240_000)
        Board.heard(app, one.key, somebodyWaits = false, isAppInFront = false)
        assertEquals("the line speaks of questions alone", "1 agent needs you", onTheHomeScreen().first())
        hears("composer_has_text")
        assertEquals("Nobody needs you", onTheHomeScreen().first())
        passes(1_000)
        Board.heard(app, one.key, somebodyWaits = false, isAppInFront = false)
        assertEquals("Nobody needs you", onTheHomeScreen().first())
        hears("no_match")
        assertEquals("Not all could be read", onTheHomeScreen().first())
    }

    /** The app was ended after the numbers went and before the door was there, or the other way round. */
    @Test fun theNextStartBringsBothTogetherAgain() {
        place()
        val one = paired()
        words.door(true)
        model().hears(sheWaits, System.currentTimeMillis())
        assertEquals("there is no door", 1, words.all().getValue(one.key).waiting)
        SettingsStore(app).chosen = Chosen(hasDoor = true)
        model()
        assertTrue(words.isClosed && words.all().isEmpty())
    }

    @Test fun theNumbersGoWithTheirPairing() {
        place()
        paired()
        val model = model()
        model.hears(sheWaits, System.currentTimeMillis())
        model.unpair()
        until { model.computer == null && words.all().isEmpty() }
        assertEquals(listOf("Pair with your computer"), onTheHomeScreen())
    }

    // ---- the touch

    private val asked = mutableListOf<(Boolean) -> Unit>()
    private fun touched() {
        MainActivity.models = viewModelFactory { initializer { AppModel(app, keys).endsWithItsTest() } }
        MainActivity.owner = { object : Owner { override val asksOnAPageOfItsOwn = false; override fun ask(answer: (Boolean) -> Unit) { asked += answer } } }
        shown = ActivityScenario.launch(MainActivity::class.java)
        shown!!.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, shadowOf(HomeBee.touch(app)).savedIntent) }
    }
    private fun opened(): AppModel { var model: AppModel? = null; shown!!.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }; return model!! }
    private fun has(text: String) = screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun waitsFor(text: String) = screen.waitUntil(20_000) { screen.waitForIdle(); has(text) }

    @Test fun theTouchEndsAtTheDoor() {
        SettingsStore(app).chosen = Chosen(hasDoor = true)
        paired()
        touched()
        waitsFor("The hive is closed")
        assertFalse(opened().gate.isOpen)
        assertNotNull("nobody has followed it", opened().touch)
        shown!!.onActivity { asked.last()(false) }
        screen.waitForIdle()
        assertTrue("not its owner", has("The hive is closed") && !has("home 1") && opened().touch != null)
        shown!!.onActivity { asked.last()(true) }
        assertFalse("an answer counts once", opened().gate.isOpen)
        screen.onNodeWithText("Open the hive").performClick()
        shown!!.onActivity { asked.last()(true) }
        waitsFor("home 1")
    }
}
