package io.github.umitkacar.kovanz.link

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.answers.nameOf
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.PhoneKey
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.RoundOverAll
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.share.Shared
import io.github.umitkacar.kovanz.share.Wish
import io.github.umitkacar.kovanz.talk.Giving
import io.github.umitkacar.kovanz.talk.Picked
import io.github.umitkacar.kovanz.talk.WordsOfAnother
import io.github.umitkacar.kovanz.talk.headsOfTheWords
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

/** The whole app with two real computers, and one way through everybody who waits on both. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class RoundOverComputersTest {
    @get:Rule(order = 0) val first = TestHost()
    @get:Rule(order = 1) val second = TestHost()
    @get:Rule(order = 2) val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    /** Nothing leaves the phone before it is open. */
    @Volatile private var gate = CountDownLatch(0)
    /** Nor an answer before this one is. */
    @Volatile private var answers = CountDownLatch(0)
    /** For which certificate an answer was signed. */
    private val answeredAt = CopyOnWriteArrayList<String>()
    /** Every path that was signed. */
    private val calls = CopyOnWriteArrayList<String>()
    private val phoneKeys = object : Keys by keys {
        override fun open(name: String): PhoneKey = keys.open(name).let { key -> object : PhoneKey by key { override fun sign(text: ByteArray): ByteArray {
            val lines = String(text).lines()
            gate.await(40, TimeUnit.SECONDS)
            if (lines[3] == "/v2/answer") { answers.await(40, TimeUnit.SECONDS); answeredAt += lines[1] }
            return key.sign(text).also { calls += lines[3] }
        } } }
    }
    private var looks: Job? = null
    init { Joy.opening = { OpeningRun.Kind.NONE }; SettingsStore(app).wasOffered = true }
    private var shown: ActivityScenario<MainActivity>? = null
    @After fun close() { gate.countDown(); answers.countDown(); looks?.cancel(); shown?.close(); MainActivity.models = null; MainActivity.owner = ::PhoneOwner }

    private val TestHost.id get() = fingerprint.lowercase()
    private fun model(): AppModel { var model: AppModel? = null; shown!!.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }; return model!! }
    private fun waitsUntil(isTrue: () -> Boolean) {
        try { screen.waitUntil(30_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); screen.waitForIdle(); isTrue() } }
        catch (late: ComposeTimeoutException) { throw AssertionError("not within 30 seconds. On the glass: ${onTheGlass()}", late) }
    }
    /** Each node by its mark, its words and its name for the ear. */
    private fun onTheGlass() = screen.onAllNodes(SemanticsMatcher("anything") { true }).fetchSemanticsNodes().mapNotNull { one ->
        one.config.run { listOfNotNull(getOrNull(SemanticsProperties.TestTag), getOrNull(SemanticsProperties.Text)?.joinToString { it.text }, getOrNull(SemanticsProperties.ContentDescription)?.joinToString(), "off".takeIf { contains(SemanticsProperties.Disabled) }) }.takeIf { it.isNotEmpty() }?.joinToString(" / ")
    }.joinToString(" | ")
    private fun aWhile() = repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(5) }
    private fun count(tag: String) = screen.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun isOpen(host: TestHost) = model().computer?.id == host.id && model().reading.link == HiveReading.Link.LIVE
    private fun press(text: String) {
        waitsUntil { screen.onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
        if (screen.onAllNodes(hasText(text) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) screen.onNodeWithText(text).performScrollTo()
        screen.onNodeWithText(text).performClick()
    }
    /** As soon as it counts. */
    private fun goes(tag: String) {
        waitsUntil { screen.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
        screen.onNodeWithTag(tag).performClick()
    }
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
    /** So many ask on each, and the second one is open. The other is asked more often than each half a minute. [word]: "asks" when the phone is to answer, else they only wait. */
    private fun both(here: Int = 2, there: Int = 2, word: String = "wait") {
        if (there > 0) first.ask("$word $there")
        if (here > 0) second.ask("$word $here")
        pair(first)
        pair(second)
        val model = model()
        looks = MainScope().launch { while (true) { model.lookAtOthers(); delay(500) } }
    }
    private fun begins(words: String) { waitsUntil { screen.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty() }; screen.onNodeWithTag("go-through").performScrollTo().performClick() }
    private fun says(words: String) = waitsUntil { screen.onAllNodes(hasTestTag("between-says") and hasText(words)).fetchSemanticsNodes().isNotEmpty() }
    private fun title() = screen.onNodeWithTag("title").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
    /** Her page stands there, and she is the one of the round. */
    private fun standsAtHer(host: TestHost) {
        waitsUntil { isOpen(host) && model().round.here != null && count("title") == 1 && count("between") == 0 }
        val name = model().run { reading.sessions.nameOf(round.here!!.agent) }
        assertTrue("$name on ${title()}", name.isNotEmpty() && name in title())
    }

    /** From the last one here to the first one there, and back to whoever was put off here. Nothing is answered on the way. */
    @Test fun oneWayLeadsThroughBothComputers() {
        both()
        begins("Go through 4 on 2 computers")
        standsAtHer(second)
        goes("round-goes")
        waitsUntil { screen.onAllNodes(hasText("Next computer: ${model().names.getValue(first.id)}") and hasAnyAncestor(hasTestTag("round"))).fetchSemanticsNodes().isNotEmpty() }
        waitsUntil { screen.onNodeWithTag("round-goes").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled).not() }
        val before = screen.onNodeWithTag("round-goes").fetchSemanticsNode().boundsInWindow
        goes("round-goes")
        waitsUntil { count("between") == 1 }
        says("2 agents need you")
        // Not before: until the computer has answered there would be nobody in a hive either.
        assertEquals("no card and no hive is there", 0, count("title") + count("allow") + count("cell"))
        assertEquals(first.id, model().computer!!.id)
        val now = screen.onNodeWithTag("between-goes").fetchSemanticsNode().boundsInWindow
        assertEquals("the thumb stays: $before, $now", before.right to before.center.y, now.right to now.center.y)
        goes("between-goes")
        standsAtHer(first)
        goes("round-goes")
        standsAtHer(first)
        goes("round-goes")
        says("2 agents need you")
        assertEquals("both were put off there", second.id, model().computer!!.id)
        assertEquals("nothing was answered or said", emptyList<String>(), calls.filter { it == "/v2/answer" || it == "/v2/say" })
    }

    /** On a wide glass the hive stands beside her page. Between two computers neither of them is there. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land") fun onAWideGlassThePageBetweenHasAllOfIt() {
        both(here = 1, there = 1)
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        assertEquals("both stand there, or this shows nothing", 2, count("left") + count("right"))
        goes("round-goes")
        says("1 agent needs you")
        assertEquals(0, count("left") + count("right") + count("title") + count("card"))
        val page = screen.onNodeWithTag("between").fetchSemanticsNode().boundsInWindow
        assertTrue("$page", page.width >= 990 * app.resources.displayMetrics.density)
    }

    /** Both ask the very same, "swift test". Each answer goes to the computer on which it was read. */
    @Test fun anAnswerGoesToTheComputerWhoseQuestionWasRead() {
        both(here = 1, there = 1, word = "asks")
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        goes("deny")
        waitsUntil { answeredAt.isNotEmpty() }
        assertEquals(listOf(second.id), answeredAt.distinct())
        goes("round-goes")
        goes("between-goes")
        standsAtHer(first)
        assertEquals("the way itself answers nothing", listOf(second.id), answeredAt.distinct())
        answeredAt.clear()
        goes("deny")
        waitsUntil { answeredAt.isNotEmpty() }
        assertEquals(listOf(first.id), answeredAt.distinct())
    }

    /** It is still in the phone when another computer is opened by hand. Whatever becomes of it, the other one never gets it. */
    @Test fun anAnswerOnItsWayNeverReachesAnotherComputer() {
        both(here = 1, there = 1, word = "asks")
        val model = model()
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        answers = CountDownLatch(1)
        goes("deny")
        waitsUntil { model.onItsWay().map { it.held } == listOf(RoundOverAll.Held.ANSWER) }
        waitsUntil { screen.onAllNodes(hasText("Your answer is on its way") and hasAnyAncestor(hasTestTag("round"))).fetchSemanticsNodes().isNotEmpty() }
        shown!!.onActivity { model.goTo(first.id) }
        waitsUntil { isOpen(first) }
        answers.countDown()
        aWhile()
        assertEquals("the other one got none", emptyList<String>(), answeredAt.filter { it != second.id })
    }

    /** The pages of each computer are kept. Whoever had somebody's page open there does not come back to her. */
    @Test fun whatWasOpenThereDoesNotComeBack() {
        first.ask("agent")
        both(here = 1, there = 1)
        val model = model()
        fun byHand(host: TestHost) { shown!!.onActivity { model.goTo(host.id) }; waitsUntil { isOpen(host) } }
        byHand(first)
        // The one who works there, and needs nobody. A cell has the name of her window.
        val her = hasTestTag("cell") and hasContentDescription("work", substring = true)
        waitsUntil { screen.onAllNodes(her).fetchSemanticsNodes().size == 1 }
        screen.onNode(her).performScrollTo().performClick()
        waitsUntil { count("title") == 1 }
        val open = title()
        byHand(second)
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        goes("round-goes")
        goes("between-goes")
        standsAtHer(first)
        assertTrue("$open is not whom the round leads to", title() != open)
        shown!!.onActivity { model.goTo(second.id) }
        waitsUntil { isOpen(second) }
        assertNull("by hand it has ended", model.roundOverAll.place)
    }

    /** With the line of the computer goes whatever is on its way there. */
    @Test fun aFileOnItsWayHoldsTheComputer() {
        both(here = 1, there = 1)
        val model = model()
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        val file = Picked("notes.txt", held = CompletableDeferred())
        val room = model.room(model.round.here!!.agent)
        shown!!.onActivity { room.scope.launch { room.bring(listOf(file)) } }
        waitsUntil { model.onItsWay().map { it.held } == listOf(RoundOverAll.Held.FILES) }
        waitsUntil { screen.onAllNodes(hasText("Your files are on their way") and hasAnyAncestor(hasTestTag("round"))).fetchSemanticsNodes().isNotEmpty() }
        // The button is pale. A tap from before it was asks once more in the step of the change.
        shown!!.onActivity { model.goesRound(first.id) }
        aWhile()
        assertEquals("nobody has left", second.id to RoundOverAll.Place.On(second.id), model.computer!!.id to model.roundOverAll.place)
        shown!!.onActivity { room.scope.launch { for (one in room.talk.files) room.basket.detach(one.id) } }
        waitsUntil { model.onItsWay().isEmpty() }
        goes("round-goes")
        says("1 agent needs you")
    }

    /** The words of another agent over an empty field are something to lose as well. Without a room on the disk the change of the computer has to say so. */
    @Test fun aCardThatIsNotSavedHoldsTheComputerToo() {
        both(here = 1, there = 0)
        val model = model()
        waitsUntil { model.reading.sessions.any { session -> session.panes.any { it.reach?.agent != null } } }
        val her = model.reading.sessions.flatMap { it.panes }.firstNotNullOf { it.reach?.agent }
        File(app.noBackupFilesDir, "computers/${second.id}/talk").run { deleteRecursively(); writeText("no folder") }
        val kept = mutableListOf<Boolean>()
        shown!!.onActivity {
            val talk = model.room(her).talk
            kept += model.keepsWhatIsWritten()
            talk.lays(WordsOfAnother.of(app.headsOfTheWords().first(), "ada", "25 December, 14:38", "All tests pass.")!!)
            kept += model.keepsWhatIsWritten()
            talk.takesOut()
            kept += model.keepsWhatIsWritten()
        }
        assertEquals(listOf(true, false, true), kept)
    }

    /** Words that were to be given to somebody here are not offered on another computer, and not on the way back either. */
    @Test fun wordsToBeGivenStayOnTheirComputer() {
        both(here = 1, there = 1)
        val model = model()
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        val her = model.round.here!!.agent
        shown!!.onActivity { model.room(her).gives = Giving("All tests pass.", 1797801019282, false, her, "ada", "", "garden", null) }
        waitsUntil { count("give") == 1 }
        shown!!.onActivity { model.goTo(first.id) }
        waitsUntil { isOpen(first) }
        assertEquals(0, count("give"))
        shown!!.onActivity { model.goTo(second.id) }
        waitsUntil { isOpen(second) }
        assertEquals(0 to null, count("give") to model.room(her).gives)
    }

    /** Behind an alert or a touch on the home screen the app asks one computer after the other for a while, and leads there. Whoever goes somewhere by their own hand is not carried away again. */
    @Test fun aStepOfOnesOwnEndsTheWalkOfAnAlert() {
        both(here = 0, there = 0)
        looks?.cancel()
        val model = model()
        for ((way, step) in listOf<Pair<String, () -> Unit>>("by the list" to { model.goTo(second.id) }, "by the round" to { model.goesRound(first.id) })) {
            gate = CountDownLatch(1)
            shown!!.onActivity { Touch.of(shadowOf(Touch.on(Touch.From.HOME_SCREEN, app)).savedIntent)!!.let { model.touches(it); model.follow(it) } }
            assertTrue("it asks, or this shows nothing", model.isUnderWay)
            shown!!.onActivity { step() }
            assertFalse("$way: nobody walks on behind their back", model.isUnderWay)
            gate.countDown()
            aWhile()
            assertEquals("$way: they are where they went", second.id, model.computer!!.id)
        }
    }

    /** Only the hive has a place for it, and it does not stand there. Whoever touches "Stop all" at the icon would find a page that says "Continue". */
    @Test fun aWishOfTheIconIsNotLostOnThePageBetween() = comesFromOutside("brake-page") { it.wants(Wish.STOP_ALL) }
    @Test fun whatIsSharedIsNotLostOnThePageBetween() = comesFromOutside("share") { it.hands(Shared("the words of another app")) }

    private fun comesFromOutside(page: String, comes: (AppModel) -> Unit) {
        both(here = 1, there = 1)
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        goes("round-goes")
        says("1 agent needs you")
        shown!!.onActivity { comes(model()) }
        assertNull("the page between gives way", model().roundOverAll.place)
        waitsUntil { count(page) == 1 && count("between") == 0 }
        assertEquals("the person stays at this computer", first.id, model().computer!!.id)
    }

    /** What was read before the pocket says nothing of now. */
    @Test fun whoComesBackToThePageBetweenFindsItBegunAnew() {
        both(here = 1, there = 1)
        begins("Go through 2 on 2 computers")
        standsAtHer(second)
        goes("round-goes")
        says("1 agent needs you")
        val before = (model().roundOverAll.place as RoundOverAll.Place.Before).sinceMs
        shown!!.moveToState(Lifecycle.State.CREATED)
        aWhile()
        shown!!.moveToState(Lifecycle.State.RESUMED)
        waitsUntil { (model().roundOverAll.place as? RoundOverAll.Place.Before)?.let { it.sinceMs > before } == true }
        says("1 agent needs you")
        assertFalse("nobody was led on", count("title") > 0)
    }
}
