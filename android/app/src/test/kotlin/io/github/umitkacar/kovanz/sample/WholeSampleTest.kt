package io.github.umitkacar.kovanz.sample

import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.filesThatHold
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.waitsForTheSample
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** The whole app on the sample: it says on every page that it is one, reaches nobody, and leaves nothing behind. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1600dp")
class WholeSampleTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val model get() = ViewModelProvider(phone.activity)[AppModel::class.java]

    /** Java asks it before every connection, whoever opens one. */
    private val called = mutableListOf<URI>()
    private val before: ProxySelector? = ProxySelector.getDefault()
    @Before fun listens() = ProxySelector.setDefault(object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> { synchronized(called) { called += uri }; return listOf(Proxy.NO_PROXY) }
        override fun connectFailed(uri: URI, address: SocketAddress, e: IOException) {}
    })
    /** After every test here: whatever page was open, and from the tap that led into the sample on. */
    @After fun nobodyWasCalled() = try { assertEquals(emptyList<URI>(), synchronized(called) { called.toList() }) } finally { ProxySelector.setDefault(before) }

    private fun looksAround() {
        phone.waitUntil(20_000) { phone.waitForIdle(); model.isKnown }
        synchronized(called) { called.clear() }
        phone.waitsForTheSample()
    }

    private fun pass(seconds: Long) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds))
        phone.mainClock.advanceTimeBy(3_000)
        phone.waitForIdle()
    }
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }
    private fun waitsFor(tag: String) = phone.waitUntil(20_000) { phone.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    private fun isSaid(where: String) {
        assertEquals(where, 1, phone.onAllNodesWithTag("sample").fetchSemanticsNodes().size)
        phone.onNodeWithText("This is a sample: nobody here is real, and no tap reaches a computer.").assertIsDisplayed()
    }
    private fun open(name: String) {
        if (phone.onAllNodesWithTag("agent").fetchSemanticsNodes().isEmpty()) phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText(name, useUnmergedTree = true).performClick()
        waitsFor("title")
        isSaid("her terminal")
        phone.onNodeWithTag("terminal").assertIsDisplayed()
        phone.onNodeWithText("Talk").performClick()
    }
    private fun write(words: String) = phone.onNodeWithTag("field").performTextInput(words)

    @Test fun theBarStandsOverEveryPage() {
        looksAround()
        isSaid("the hive")
        phone.onNodeWithText("Inbox").performClick()
        isSaid("the Inbox")
        phone.onNodeWithText("Settings").performClick()
        phone.onNodeWithText("Language").assertExists()
        isSaid("the settings")
        assertEquals("nothing here belongs to a computer", 0, listOf("Connection details", "Alerts", "Ask who it is when Hive-Z opens").sumOf { phone.onAllNodesWithText(it).fetchSemanticsNodes().size })
        phone.onNodeWithText("Help").performScrollTo().performClick()
        isSaid("the help")
        back(); back(); back()
        open("docs-writer")
        isSaid("her page")
        phone.onNodeWithTag("given").performClick()
        waitsFor("given-page")
        isSaid("her file")
        back(); back()
        open("ios-builder")
        phone.onNodeWithTag("more").performClick()
        phone.onNodeWithText("Changes in this folder").performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("title").assertDoesNotExist()
        isSaid("what she has changed")
    }

    /** Whoever writes to her gets the prepared answer, and her page goes on as that of a real one. */
    @Test fun whatIsWrittenIsAnswered() {
        looksAround()
        open("help-desk")
        write("Good morning")
        phone.onNodeWithTag("send").performClick()
        pass(4)
        phone.onNodeWithText("Good morning").assertIsDisplayed()
        phone.onNodeWithText("Got it. Starting now.").assertIsDisplayed()
        phone.activityRule.scenario.recreate()
        phone.onNodeWithText("Got it. Starting now.").assertIsDisplayed()
    }

    /** The hive is prepared, and the sentences are the person's. Whoever has no computer any more takes them off in Settings. */
    @Test fun theSentencesOfThePersonAreNoPartOfIt() {
        looksAround()
        phone.runOnUiThread { model.sentences.keep("How far are you?") }
        open("help-desk")
        write("Good morning")
        phone.onNodeWithTag("send").performClick()
        pass(4)
        phone.onNodeWithTag("field").assertIsDisplayed()
        val offered = phone.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes().flatMap { it.config[SemanticsActions.CustomActions] }.map { it.label }
        assertEquals("$offered", emptyList<String>(), offered.filter { "entence" in it })
        back()
        if (phone.onAllNodesWithText("Settings").fetchSemanticsNodes().isEmpty()) back()
        phone.onNodeWithText("Settings").performClick()
        phone.onNodeWithText("Your sentences").performScrollTo().assertIsDisplayed()
    }

    @Test fun aTaskIsGivenAndDone() {
        looksAround()
        phone.onNodeWithText("Tasks").performClick()
        waitsFor("tasks")
        isSaid("the tasks")
        phone.onNodeWithText("New task").performClick()
        isSaid("a new task")
        phone.onNodeWithTag("text").performTextInput("Water the beds")
        phone.onNodeWithText("Give the task").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithTag("task").fetchSemanticsNodes().size == 1 }
        pass(4)
        phone.onNodeWithText("Finished").assertExists()
        back()
        pass(1)
        assertTrue("who did it stands in the hive", model.sample!!.reading.sessions.single().panes.any { it.name == "garden" })
    }

    @Test fun anAgentIsStartedAndClosed() {
        looksAround()
        phone.onNodeWithTag("begins").performClick()
        phone.waitUntil(20_000) { phone.onAllNodesWithText("Start").fetchSemanticsNodes().isNotEmpty() }
        isSaid("a new agent")
        phone.onNodeWithText("Start").performClick()
        phone.waitUntil(20_000) { pass(1); phone.onAllNodesWithTag("title").fetchSemanticsNodes().isNotEmpty() }
        isSaid("her page")
        assertEquals(8, model.sample!!.reading.sessions.single().panes.size)
        phone.onNodeWithTag("more").performClick()
        phone.onNodeWithText("Close this agent").performClick()
        // A finger counts only when the card has stood there for a moment.
        pass(1)
        phone.onNodeWithTag("close").performClick()
        phone.waitUntil(20_000) { pass(1); model.sample!!.reading.sessions.single().panes.size == 7 }
    }

    @Test fun whatHappenedIsTold() {
        looksAround()
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("What happened").performClick()
        waitsFor("did")
        isSaid("what happened")
        assertEquals("those who have finished or ask, and only of Claude Code", 3, phone.onAllNodesWithTag("did").fetchSemanticsNodes().size)
    }

    /** Here too the news can be put away, and the next visit has them again: nothing of it is kept. */
    @Test fun whatIsSeenIsNoNewsUntilTheNextVisit() {
        fun news() = model.sample!!.reading.news.map { it.name }
        looksAround()
        phone.onNodeWithText("Inbox").performClick()
        val before = news()
        assertTrue("somebody is done", before.isNotEmpty())
        phone.onNodeWithText("All seen").performClick()
        phone.waitForIdle()
        assertEquals(emptyList<String>(), news())
        phone.mainClock.advanceTimeBy(5_000)
        phone.onNodeWithText("Undo").performClick()
        phone.waitForIdle()
        assertEquals(before, news())
        phone.onNodeWithText("All seen").performClick()
        phone.waitForIdle()
        assertEquals(emptyList<String>(), news())
        phone.onNodeWithText("All seen").assertDoesNotExist()
        pass(1)
        assertEquals("the next reading brings none of them back", emptyList<String>(), news().filter { it in before })
        back(); back()
        assertNull(model.sample)
        looksAround()
        assertEquals(before, news())
    }

    /** All that this app keeps, by its path and its bytes. What the person chooses for the app itself is not a part of the visit. */
    private fun kept(): Map<String, Int> = app.dataDir.walk().filter { it.isFile && it.name !in setOf("look.xml", "settings.xml") }.associate { it.path to it.readBytes().contentHashCode() }

    @Test fun aVisitLeavesNothingBehind() {
        phone.waitUntil(20_000) { phone.waitForIdle(); model.isKnown }
        val before = kept()
        looksAround()
        open("help-desk")
        write("a word that nobody shall find")
        back()
        val drafts = SampleVisit.place(app).walk().filter { it.isFile }.toList()
        assertEquals("her draft is kept while the visit lasts", 1, drafts.size)
        assertEquals("and nowhere else", before, kept().filterKeys { it != drafts.single().path })
        open("help-desk")
        phone.onNodeWithText("a word that nobody shall find").assertExists()
        phone.onNodeWithTag("send").performClick()
        pass(4)
        assertEquals("there are news, and nobody is called from outside the app", 0, shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.size)
        val visit = model.sample!!
        back(); back()
        assertNull(model.sample)
        assertEquals(before, kept())
        phone.runOnUiThread { visit.room(SampleComputer.agent("docs-writer")).talk.run { draft = "too late"; save() } }
        assertEquals("a page that is still open writes nothing any more", before, kept())
        looksAround()
        assertNotEquals("another visit", visit, model.sample)
        assertEquals("", model.sample!!.room(SampleComputer.agent("help-desk")).talk.draft)
    }

    /** A name can say for whom somebody works. One has a draft here, one a message that waits, and of one a file is open. */
    @Test fun aNameOfAnAgentStandsInNoFile() {
        looksAround()
        val names = model.sample!!.reading.sessions.single().panes.map { it.name }
        assertTrue("$names", names.size == 7 && "ios-builder" in names)
        open("help-desk")
        write("half a sentence")
        back()
        open("ios-builder")
        write("Count the bees")
        phone.onNodeWithTag("send").performClick()
        pass(1)
        back()
        open("docs-writer")
        phone.onNodeWithTag("given").performClick()
        waitsFor("given-page")
        back(); back()
        phone.onNodeWithText("Inbox").performClick()
        phone.onNodeWithText("What happened").performClick()
        waitsFor("did")
        for (words in listOf("half a sentence", "Count the bees")) assertEquals("what is kept is found: $words", 1, app.filesThatHold(words).size)
        assertEquals(emptyMap<String, List<String>>(), names.associateWith(app::filesThatHold).filterValues { it.isNotEmpty() })
    }

    @Test fun whatASuddenEndHasLeftGoesWithTheNextStart() {
        phone.waitUntil(20_000) { phone.waitForIdle(); model.isKnown }
        val left = File(SampleVisit.place(app), "of-before/note.json").apply { parentFile!!.mkdirs(); writeText("{}") }
        var next: AppModel? = null
        phone.runOnUiThread { next = AppModel(app).endsWithItsTest() }
        phone.waitUntil(20_000) { phone.waitForIdle(); next!!.isKnown }
        assertFalse(left.exists())
    }

    @Test fun nobodyIsCalled() {
        looksAround()
        open("docs-writer")
        phone.onNodeWithTag("given").performClick()
        waitsFor("given-page")
        pass(30)
        assertEquals(emptyList<URI>(), synchronized(called) { called.toList() })
        runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", 9), 200) } }
        assertTrue("whoever called would be heard here", synchronized(called) { called.isNotEmpty().also { called.clear() } })
    }

    /** The phone is in another language now: the agents speak it too, and nothing of the visit before stays. */
    @Test @Config(qualifiers = "tr-rTR-w400dp-h1600dp") fun inAnotherLanguageTheVisitBeginsAnew() {
        looksAround()
        val first = model.sample!!
        phone.runOnUiThread { model.startSample("en") }
        phone.waitUntil(20_000) { phone.waitForIdle(); model.sample!!.language == "tr" }
        assertNotEquals(first, model.sample)
        phone.onNodeWithText("Testler geçti. PR'ı açayım mı?").assertExists()
    }
}
