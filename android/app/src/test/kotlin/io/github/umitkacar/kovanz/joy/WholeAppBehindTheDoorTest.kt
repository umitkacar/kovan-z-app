package io.github.umitkacar.kovanz.joy

import android.app.Application
import android.content.pm.ShortcutManager
import android.os.Build
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Window
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.settings.AppLanguage
import io.github.umitkacar.kovanz.settings.Appearance
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.LanguageStore
import io.github.umitkacar.kovanz.settings.SettingsStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real activity and all its pages. The computer is one that never answers: here only the door counts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class WholeAppBehindTheDoorTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val soft = SoftKeys()
    /** How often the app reached for its key: before each call to the computer. */
    @Volatile private var reached = 0
    private val keys = object : Keys by soft { override fun open(name: String) = soft.open(name).also { reached++ } }
    private val asked = mutableListOf<(Boolean) -> Unit>()
    private lateinit var shown: ActivityScenario<MainActivity>

    @Before fun aPersonWhoWantsTheDoor() {
        SettingsStore(app).chosen = Chosen(hasDoor = true)
        MainActivity.models = viewModelFactory { initializer { AppModel(app, keys).endsWithItsTest() } }
        MainActivity.owner = { object : Owner {
            override val asksOnAPageOfItsOwn = false
            override fun ask(answer: (Boolean) -> Unit) { asked += answer }
        } }
    }
    @After fun close() { shown.close(); MainActivity.models = null; MainActivity.owner = ::PhoneOwner }

    private fun paired() = Computers(app).write(PairedComputer(listOf(Address("127.0.0.1", 1)), "ab".repeat(32), "0123456789abcdef", "home", soft.make()))
    private fun open() { shown = ActivityScenario.launch(MainActivity::class.java) }
    private fun waitsFor(text: String) = screen.waitUntil(20_000) { screen.waitForIdle(); screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun answer(isOwner: Boolean) { shown.onActivity { asked.last()(isOwner) }; screen.waitForIdle() }

    @Test fun nothingIsShownAndNobodyIsAskedBeforeTheOwnerIsThere() {
        paired()
        open()
        waitsFor("The hive is closed")
        screen.onNodeWithText("home").assertDoesNotExist()
        answer(false)
        screen.onNodeWithText("home").assertDoesNotExist()
        assertEquals("no call to the computer from behind the door", 0, reached)
        screen.onNodeWithText("Open the hive").performClick()
        answer(true)
        waitsFor("home")
        screen.waitUntil(20_000) { screen.waitForIdle(); reached > 0 }
    }

    @Test fun aTurnKeepsItOpenAndLeavingClosesIt() {
        paired()
        open()
        waitsFor("The hive is closed")
        answer(true)
        waitsFor("home")
        shown.recreate()
        waitsFor("home")
        assertEquals("a turn of the phone asks nobody", 1, asked.size)
        shown.moveToState(Lifecycle.State.CREATED)
        shown.moveToState(Lifecycle.State.RESUMED)
        waitsFor("The hive is closed")
        screen.onNodeWithText("home").assertDoesNotExist()
        assertEquals(2, asked.size)
    }

    /** What is chosen in Settings holds at once and stays; and the door goes only with its owner, in the whole app too. */
    @Test fun theSettingsOfTheWholeApp() {
        paired()
        open()
        waitsFor("The hive is closed")
        answer(true)
        waitsFor("home")
        screen.onNodeWithText("Settings").performClick()
        waitsFor("Connection details")
        screen.onNodeWithText("Night").performScrollTo().performClick()
        assertEquals(Appearance.NIGHT, SettingsStore(app).chosen.appearance)
        screen.waitForIdle()
        shown.onActivity { assertFalse("light signs on the dark ground", WindowCompat.getInsetsController(it.window, it.window.decorView).isAppearanceLightStatusBars) }
        screen.onNodeWithText("Ask who it is when Hive-Z opens").performScrollTo().performClick()
        answer(false)
        assertTrue(SettingsStore(app).chosen.hasDoor)
        screen.onNodeWithText("Ask who it is when Hive-Z opens").performScrollTo().performClick()
        answer(true)
        assertFalse(SettingsStore(app).chosen.hasDoor)
        shown.moveToState(Lifecycle.State.CREATED)
        shown.moveToState(Lifecycle.State.RESUMED)
        waitsFor("Settings")
        screen.onNodeWithText("The hive is closed").assertDoesNotExist()
    }

    /** From the button in the Inbox to what is kept for this computer, also for the next run of the app. */
    @Test fun whatWasSeenInTheInboxIsKept() {
        SettingsStore(app).chosen = Chosen()
        paired()
        open()
        waitsFor("home")
        val her = Pane("%0", "garden", "claude", Pane.State.DONE, null, true, Reach(AgentId("4242.1", "7.1"), false, null, false, null, emptyList(), doneMs = 100))
        val done = Inbox(listOf(Inbox.Item("pane", "done", "demo", "%0", null, null, null, false, null, null)), emptyList(), true)
        fun hears() = shown.onActivity { ViewModelProvider(it)[AppModel::class.java].hears(listOf(Session("1", "demo", listOf(her))), 1_000, inbox = done) }
        fun isNews(): Boolean {
            var isIt = false
            shown.onActivity { page ->
                val reading = ViewModelProvider(page)[AppModel::class.java].reading
                assertEquals("she stands in the Inbox", 1, reading.inbox?.items?.size)
                isIt = reading.news.isNotEmpty()
            }
            return isIt
        }
        hears()
        assertTrue(isNews())
        screen.onNodeWithText("Inbox").performClick()
        // It stands below the edge of this small glass, and a list draws only what is on it.
        screen.onNodeWithTag("inbox").performScrollToNode(hasText("All seen"))
        assertFalse(Computers(app).ends("ab".repeat(32)).holds(her))
        screen.onNodeWithText("All seen").performClick()
        screen.waitForIdle()
        // The head stays for the way back, and has nobody under it.
        screen.onNodeWithText("All seen").assertDoesNotExist()
        screen.onNodeWithText("Undo").assertExists()
        assertTrue(Computers(app).ends("ab".repeat(32)).holds(her))
        shown.close()
        open()
        waitsFor("home")
        hears()
        assertFalse("the app has begun anew", isNews())
        screen.onNodeWithText("Inbox").performClick()
        screen.waitForIdle()
        screen.onNodeWithText("News").assertDoesNotExist()
    }

    /** Before Android 13 the app lays its own language over the page, and the person stays where the choice was made. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun anotherLanguageHoldsAtOnceOnAnOlderPhone() {
        SettingsStore(app).chosen = Chosen()
        paired()
        open()
        waitsFor("home")
        screen.onNodeWithText("Settings").performClick()
        waitsFor("Connection details")
        screen.onNodeWithText("Türkçe").performScrollTo().performClick()
        waitsFor("Bağlantı ayrıntıları")
        val icon = app.getSystemService(ShortcutManager::class.java)
        screen.waitUntil(20_000) { screen.waitForIdle(); icon.dynamicShortcuts.sortedBy { it.rank }.map { it.shortLabel } == listOf("Yeni iş", "Kim bekliyor", "Ajan ara", "Hepsini durdur") }
        shown.recreate()
        waitsFor("Bağlantı ayrıntıları")
        screen.onNodeWithText("Connection details").assertDoesNotExist()
        assertEquals(AppLanguage.TURKISH, LanguageStore(app).language)
    }

    /** On a quick phone the stores answer while the model is still being made. */
    @Test fun theStoresMayAnswerAtOnce() {
        paired()
        open()
        waitsFor("The hive is closed")
        repeat(200) { shown.onActivity { AppModel(app, keys).endsWithItsTest() } }
        screen.waitForIdle()
        screen.onNodeWithText("The hive is closed").assertExists()
    }

    /** The opening lies over everything, once: what is under it can be neither read nor touched, and a turn does not bring it back. */
    @Test fun theOpeningIsSeenOnceAndHidesWhatIsUnderIt() {
        Joy.opening = { OpeningRun.Kind.STILL }
        screen.mainClock.autoAdvance = false
        open()
        screen.waitUntil(20_000) { screen.mainClock.advanceTimeByFrame(); screen.onAllNodesWithContentDescription("Hive-Z").fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Pair with your computer").assertDoesNotExist()
        screen.mainClock.autoAdvance = true
        waitsFor("Pair with your computer")
        screen.onNodeWithContentDescription("Hive-Z").assertDoesNotExist()
        shown.recreate()
        waitsFor("Pair with your computer")
        screen.onNodeWithContentDescription("Hive-Z").assertDoesNotExist()
    }

    private fun model(): AppModel { var model: AppModel? = null; shown.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }; return model!! }
    private fun key(code: Int, meta: Int = 0) { var window: Window? = null; shown.onActivity { window = it.window }; screen.key(window!!, code, meta) }
    private fun ctrl(code: Int) = key(code, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
    /** What Android's list of keys (Meta and /) says of the app. */
    private fun keys(): List<String> {
        val groups = mutableListOf<KeyboardShortcutGroup>()
        shown.onActivity { it.onProvideKeyboardShortcuts(groups, null, 1) }
        return groups.single().items.map { it.label.toString() }
    }
    private val always = listOf("Send", "New line", "Back")

    /** At a real keyboard: behind the closed door there is no page, so no key leads to one, and the list does not name any. */
    @Test fun noKeyLeadsBehindTheClosedDoor() {
        fun tries() {
            assertEquals("the list", always, keys())
            for (code in listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_F)) ctrl(code)
            key(KeyEvent.KEYCODE_ESCAPE)
            screen.onNodeWithText("The hive is closed").assertExists()
        }
        paired()
        open()
        waitsFor("The hive is closed")
        tries()
        answer(true)
        waitsFor("home")
        assertEquals(always + listOf("Hive", "Hive", "Inbox", "Inbox", "Settings", "Settings", "New task"), keys())
        shown.moveToState(Lifecycle.State.CREATED)
        shown.moveToState(Lifecycle.State.RESUMED)
        waitsFor("The hive is closed")
        tries()
        assertFalse("nobody has wanted a task", model().tasks!!.wantsNew)
        answer(true)
        waitsFor("home")
        screen.onNode(hasText("Hive") and isSelected()).assertExists()
    }

    /** What lies under the opening is not seen, so nobody walks there: neither with a key nor back. */
    @Test fun noKeyWalksUnderTheOpening() {
        SettingsStore(app).chosen = Chosen()
        paired()
        Joy.opening = { OpeningRun.Kind.STILL }
        screen.mainClock.autoAdvance = false
        open()
        screen.waitUntil(20_000) { screen.mainClock.advanceTimeByFrame(); screen.onAllNodesWithContentDescription("Hive-Z").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("the list", always, keys())
        ctrl(KeyEvent.KEYCODE_N)
        assertFalse("nobody has wanted a task", model().tasks!!.wantsNew)
        shown.onActivity { ViewModelProvider(it)[AppModel::class.java].open("a code") }
        repeat(5) { screen.mainClock.advanceTimeByFrame(); screen.waitForIdle() }
        fun goesBack(): Boolean { var ways = false; shown.onActivity { ways = it.onBackPressedDispatcher.hasEnabledCallbacks() }; return ways }
        assertFalse("Android's own way back finds no page", goesBack())
        assertFalse("the opening is still there", model().joy.hasOpened)
        key(KeyEvent.KEYCODE_ESCAPE)
        assertEquals("a code", model().opened)
        screen.mainClock.autoAdvance = true
        screen.waitUntil(20_000) { screen.waitForIdle(); model().joy.hasOpened }
        screen.waitUntil(20_000) { screen.waitForIdle(); goesBack() }
        key(KeyEvent.KEYCODE_ESCAPE)
        assertEquals("now it is seen", null, model().opened)
    }

    /** Away by a key from a page that waits for something: it is left as by its own way back. The computer here is silent. */
    @Test fun aKeyLeavesThePagesAsTheirOwnWayBackDoes() {
        SettingsStore(app).chosen = Chosen()
        paired()
        open()
        waitsFor("home")
        ctrl(KeyEvent.KEYCODE_N)
        waitsFor("Tasks")
        assertTrue("it opens as soon as the computer answers", model().tasks!!.wantsNew)
        ctrl(KeyEvent.KEYCODE_2)
        assertFalse("nobody waits for it any more", model().tasks!!.wantsNew)
        // The Inbox leads there as soon as it has been read once.
        shown.onActivity { ViewModelProvider(it)[AppModel::class.java].hears(emptyList(), 1_000, inbox = Inbox(emptyList(), emptyList(), true)) }
        screen.waitForIdle()
        screen.onNodeWithTag("inbox").performScrollToNode(hasText("What happened"))
        screen.onNodeWithText("What happened").performClick()
        screen.onNodeWithTag("happened").assertExists()
        var look: Any? = null
        shown.onActivity { look = ViewModelProvider(it)[AppModel::class.java].visit() }
        ctrl(KeyEvent.KEYCODE_1)
        shown.onActivity { assertNotSame("the next look begins behind it", look, ViewModelProvider(it)[AppModel::class.java].visit()) }
    }

    @Test fun aPhoneWithoutAComputerHasNoDoor() {
        open()
        waitsFor("Pair with your computer")
        screen.onNodeWithText("The hive is closed").assertDoesNotExist()
        assertTrue("nobody is asked", asked.isEmpty())
    }
}
