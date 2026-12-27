package io.github.umitkacar.kovanz.share

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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
import androidx.test.platform.app.InstrumentationRegistry
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.link.TestHost
import io.github.umitkacar.kovanz.settings.Chosen
import io.github.umitkacar.kovanz.settings.SettingsStore
import java.io.ByteArrayInputStream
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Another app calls the real activity with a real intent, and the door is closed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class ShareIntoTheAppTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule(order = 0) val computer = TestHost()
    @get:Rule(order = 1) val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val soft = SoftKeys()
    /** Every call that left the phone, by its method and its path. */
    private val calls = CopyOnWriteArrayList<String>()
    private val keys = object : Keys by soft {
        override fun open(name: String): PhoneKey { val key = soft.open(name); return object : PhoneKey by key { override fun sign(text: ByteArray) = key.sign(text).also { calls += String(text).lines().let { "${it[2]} ${it[3]}" } } } }
    }
    private val asked = mutableListOf<(Boolean) -> Unit>()
    private var shown: ActivityScenario<MainActivity>? = null
    private val file = Uri.parse("content://com.example.documents/bees.txt")
    private var opened = 0

    @Before fun aPersonWhoWantsTheDoor() {
        SettingsStore(app).run { chosen = Chosen(hasDoor = true); wasOffered = true }
        MainActivity.models = viewModelFactory { initializer { AppModel(app, keys).endsWithItsTest() } }
        MainActivity.owner = { object : Owner { override val asksOnAPageOfItsOwn = false; override fun ask(answer: (Boolean) -> Unit) { asked += answer } } }
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { opened++; ByteArrayInputStream("one bee".toByteArray()) }
    }
    @After fun close() { shown?.close(); MainActivity.models = null; MainActivity.owner = ::PhoneOwner }

    private fun send() = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Count the bees").putExtra(Intent.EXTRA_STREAM, file)
    private val icon = app.getSystemService(ShortcutManager::class.java)
    /** What the icon gives to Android. */
    private fun wish(wish: Wish) = Intent(icon.dynamicShortcuts.single { it.id == wish.name }.intent!!)
    /** A computer that never answers. */
    private fun paired() = Computers(app).write(PairedComputer(listOf(Address("127.0.0.1", 1)), "ab".repeat(32), "0123456789abcdef", "home", soft.make()))
    private fun open(intent: Intent) { shown = ActivityScenario.launch(intent) }
    /** The app is there already, behind the other one. */
    private fun comes(intent: Intent) {
        shown!!.moveToState(Lifecycle.State.CREATED)
        shown!!.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, intent) }
        shown!!.moveToState(Lifecycle.State.RESUMED)
    }
    private fun model(): AppModel { var model: AppModel? = null; shown!!.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }; return model!! }
    private fun goesOn(times: Int = 1) = repeat(times) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); screen.waitForIdle(); if (times > 1) Thread.sleep(5) }
    private fun until(isTrue: () -> Boolean) = screen.waitUntil(20_000) { goesOn(); isTrue() }
    private fun has(text: String) = screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun count(tag: String) = screen.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun answers(isOwner: Boolean) { shown!!.onActivity { asked.last()(isOwner) }; screen.waitForIdle() }
    private fun press(text: String) {
        until { screen.onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
        screen.onNodeWithText(text).performScrollTo().performClick()
    }
    private fun pairs() {
        open(Intent(app, MainActivity::class.java).apply { action = Intent.ACTION_VIEW; data = Uri.parse(computer.ask("pair").getString("link")) })
        until { has("Pair with test-host?") }
        press("Pair")
        until { model().pairing?.code != null }
        computer.ask("ask")
        computer.ask("y")
        until { model().reading.link == HiveReading.Link.LIVE }
    }

    /** The whole way, to a real computer: behind the door nothing is seen and read, before the choice nothing leaves, and the words stay for the person. */
    @Test fun fromAnotherAppToHerField() {
        computer.ask("agent")
        computer.ask("tells Good morning from the computer")
        pairs()
        until { model().reading.sessions.any { session -> session.panes.any { it.canBeGiven } } }
        comes(send())
        until { has("The hive is closed") }
        val before = calls.size
        goesOn(50)
        assertFalse("nothing of it is seen", has("Count the bees") || count("share") > 0)
        assertEquals("nothing is read, and the computer hears nothing", 0 to before, opened to calls.size)
        answers(false)
        goesOn(20)
        assertEquals("not the owner", Triple(0, 0, before), Triple(count("share"), opened, calls.size))
        screen.onNodeWithText("Open the hive").performClick()
        answers(true)
        until { count("share") == 1 && has("Count the bees") && count("agent") == 1 }
        goesOn(50)
        assertEquals("nothing leaves before the person has chosen", 0 to 0, opened to calls.count { it == "POST /v2/file" })
        screen.onNodeWithTag("agent").performClick()
        until { count("field") == 1 }
        until { calls.any { it == "POST /v2/file" } && count("file") == 1 }
        until { has("On the computer") }
        assertEquals("Count the bees", screen.onNodeWithTag("field").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        shown!!.recreate()
        goesOn(100)
        assertEquals("once, also when the phone is turned", Triple(1, 1, 0), Triple(opened, calls.count { it == "POST /v2/file" }, count("share")))
        assertEquals("Count the bees", screen.onNodeWithTag("field").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertTrue("the words are not sent by themselves", calls.none { "/v2/say" in it })
    }

    @Test fun itWaitsBehindTheDoorAlsoWhenTheAppBeginsWithIt() {
        paired()
        open(send())
        until { has("The hive is closed") }
        goesOn(20)
        assertFalse(has("Count the bees"))
        answers(true)
        until { has("Count the bees") }
        shown!!.recreate()
        until { has("Count the bees") }
        shown!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        until { count("share") == 0 }
        shown!!.recreate()
        goesOn(20)
        assertEquals("thrown away is thrown away", 0 to 0, count("share") to opened)
    }

    /** Android ends the app while it waits behind the other one, and keeps only what the page has written down. */
    @Test fun itIsThereAgainAfterTheAppWasEndedAndOnlyOnce() {
        paired()
        val kept = Bundle()
        val first = Robolectric.buildActivity(MainActivity::class.java, send()).setup()
        until { has("The hive is closed") }
        first.pause().stop().saveInstanceState(kept).destroy()
        val second = Robolectric.buildActivity(MainActivity::class.java, send()).setup(kept)
        val model = ViewModelProvider(second.get())[AppModel::class.java]
        until { model.isKnown }
        assertEquals(Shared("Count the bees", files = listOf(file)), model.shared)
        second.get().runOnUiThread { model.placed() }
        val after = Bundle()
        second.pause().stop().saveInstanceState(after).destroy()
        val third = Robolectric.buildActivity(MainActivity::class.java, send()).setup(after)
        val last = ViewModelProvider(third.get())[AppModel::class.java]
        until { last.isKnown }
        assertNull("it had its place", last.shared)
        third.pause().stop().destroy()
    }

    /** The list of the last apps opens the app with the same intent, days later. */
    @Test fun anOldOneDoesNotComeBackOutOfTheListOfTheLastApps() {
        paired()
        open(send().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        until { has("The hive is closed") }
        answers(true)
        until { has("home") }
        goesOn(20)
        assertEquals(0, count("share"))
        assertNull(model().shared)
    }

    @Test fun withoutAComputerThePersonIsToldAndNothingIsKept() {
        open(send())
        until { has("There is no computer yet to share with. Pair one first, then share again.") }
        assertNull(model().shared)
        assertEquals(0, opened)
    }

    /** The sample would lie over the page that says it. */
    @Test fun inTheSampleThePersonIsToldToo() {
        open(Intent(app, MainActivity::class.java))
        until { has("Look around without a computer") }
        screen.onNodeWithText("Look around without a computer").performClick()
        until { model().sample != null }
        comes(send())
        until { has("There is no computer yet to share with. Pair one first, then share again.") }
        assertNull(model().sample)
        assertNull(model().shared)
        assertEquals(0, opened)
    }

    /** A pairing link and something shared: the card of the one never covers the other, and neither is lost. */
    @Test fun aPairingAndSomethingSharedDoNotCoverEachOther() {
        paired()
        open(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(computer.ask("pair").getString("link"))))
        until { has("The hive is closed") }
        answers(true)
        until { has("Pair with test-host?") }
        comes(send())
        answers(true)
        goesOn(20)
        assertTrue("the card stands", has("Pair with test-host?"))
        assertEquals("and nothing lies over it", 0, count("share"))
        press("Cancel")
        until { has("Count the bees") }
        comes(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(computer.ask("pair").getString("link"))))
        answers(true)
        until { has("Pair with test-host?") && count("share") == 0 }
        press("Cancel")
        until { has("Count the bees") }
        assertEquals(0, opened)
    }

    /** The words of the icon stand outside the door: they name nobody, and are there beside a computer alone. */
    @Test fun theIconOffersItsPagesBesideAComputer() {
        open(Intent(app, MainActivity::class.java))
        until { has("Pair with your computer") }
        assertEquals(emptyList<Any>(), icon.dynamicShortcuts)
        shown!!.close()
        paired()
        open(Intent(app, MainActivity::class.java))
        until { has("The hive is closed") }
        assertEquals(listOf("New task", "Who waits", "Find an agent", "Stop all"), icon.dynamicShortcuts.sortedBy { it.rank }.map { it.shortLabel.toString() })
        // Another app can say the same words to the door that is open to all. It gets the app, and no page.
        comes(wish(Wish.WHO_WAITS).setComponent(ComponentName(app, MainActivity::class.java)))
        goesOn(5)
        assertNull(model().ofTheIcon)
        comes(wish(Wish.WHO_WAITS))
        assertEquals(Wish.WHO_WAITS, model().ofTheIcon)
        assertFalse(has("Inbox"))
        answers(true)
        until { model().ofTheIcon == null }
        val laidOnTheHomeScreen = wish(Wish.WHO_WAITS)
        shown!!.onActivity { model().unpair() }
        until { model().computer == null }
        assertEquals(emptyList<Any>(), icon.dynamicShortcuts)
        // Android leaves one there that a person has laid beside the app. It leads to the first page, and nothing waits for another day.
        comes(laidOnTheHomeScreen)
        until { has("Pair with your computer") }
        assertNull(model().ofTheIcon)
    }

    /**
     * Each goes to the place that no other app can call. None is fixed in the package: Android throws the open page away for those,
     * and they would stand there without a computer too.
     */
    @Test fun theIconLeadsByThePlaceThatIsOursAlone() {
        Wish.offer(app, isPaired = true)
        assertEquals(setOf("NEW_TASK", "WHO_WAITS", "FIND_AN_AGENT", "STOP_ALL"), icon.dynamicShortcuts.map { it.id }.toSet())
        icon.dynamicShortcuts.forEach {
            val intent = it.intent!!
            assertFalse(it.id, app.packageManager.getActivityInfo(intent.component!!, 0).exported)
            assertEquals(it.id, Wish.of(intent)?.name)
            assertTrue("nothing beside the word", intent.data == null && intent.extras?.isEmpty != false)
        }
        val parts = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA).activities!!
        assertEquals(emptyList<String>(), parts.filter { it.metaData?.containsKey("android.app.shortcuts") == true }.map { it.name })
    }
}
