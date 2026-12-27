package io.github.umitkacar.kovanz.link

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.joy.PhoneSpeaker
import io.github.umitkacar.kovanz.joy.WrittenDown
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.touch
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowTextToSpeech

/** The app as a person pairs it: the real activity and a real computer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// As high as a phone: under a notice the name of the session must still be on the glass.
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class PairScreenTest {
    @get:Rule(order = 0) val computer = TestHost()
    // The second version, as on a phone: the older one goes on drawing in the thread that brought the answer of the computer.
    @get:Rule(order = 1) val screen = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    init { Joy.opening = { OpeningRun.Kind.NONE }; SettingsStore(app).wasOffered = true }
    private var shown: ActivityScenario<MainActivity>? = null

    @After fun close() { shown?.close(); MainActivity.models = null; Joy.speaker = ::PhoneSpeaker }

    private fun open(link: String? = null) {
        MainActivity.models = viewModelFactory { initializer { AppModel(app, keys).endsWithItsTest() } }
        shown = ActivityScenario.launch(Intent(app, MainActivity::class.java).apply { link?.let { action = Intent.ACTION_VIEW; data = Uri.parse(it) } })
    }
    private fun model(): AppModel { var model: AppModel? = null; shown!!.onActivity { model = ViewModelProvider(it)[AppModel::class.java] }; return model!! }
    private fun link() = computer.ask("pair").getString("link")
    private fun talk() = Computers(app).memory(computer.fingerprint.lowercase())
    private fun waitsFor(text: String) = screen.waitUntil(20_000) { screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    /** For what does not stand on the screen: the main thread goes on only when somebody lets it. */
    private fun waitsUntil(isTrue: () -> Boolean) = screen.waitUntil(20_000) { screen.waitForIdle(); isTrue() }
    /** The yes to a new link counts only after a moment, so a person who presses waits for it. */
    private fun waitsToBeOn(text: String) = screen.waitUntil(20_000) { screen.onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
    private fun press(text: String) { waitsToBeOn(text); screen.onNodeWithText(text).performScrollTo().performClick() }
    /** The time of the phone, as fast as the real one: a pause of the readings ends only with it. */
    private fun goesOn() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
    /** Half a second at once, on both clocks: the readings pause on that of the page. For the long pauses. */
    private fun goesFar() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); screen.mainClock.advanceTimeBy(500); Thread.sleep(10) }
    private fun has(text: String) = screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun toTheConnection() { screen.onNodeWithText("Settings").performClick(); waitsFor("Connection details"); press("Connection details") }

    /** The six digits on the phone, when they are there; the person at the computer sees the same. */
    private fun compare(): String {
        waitsFor("Confirm on your computer")
        val code = model().pairing!!.code!!
        assertEquals(code, computer.ask("ask")["confirm"])
        screen.onNodeWithContentDescription("Confirmation code " + code.toList().joinToString(" ")).assertExists()
        return code
    }

    /** The last touch of the hand on the glass. -1: none yet. */
    private fun felt(): Int {
        var last = -1
        shown!!.onActivity { page -> last = shadowOf((page.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)).lastHapticFeedbackPerformed() }
        return last
    }

    @Test fun aScannedCodeLeadsToTheAgentsOfTheComputer() {
        val speaker = WrittenDown()
        Joy.speaker = { speaker }
        open(link())
        waitsFor("Pair with test-host?")
        val offer = Offer.read(model().opened!!)
        screen.onNodeWithText("${offer.address}").assertExists()
        val fours = offer.fingerprint.run { listOf(0, 4, 8, 12).joinToString(" ") { substring(it, it + 4) } }
        screen.onNodeWithText("certificate $fours …").assertExists()
        assertNull("nothing goes out before the person says so", computer.ask("ask").opt("confirm").takeUnless { it == org.json.JSONObject.NULL })
        assertEquals(-1, felt())
        press("Pair")
        assertEquals("the pages have the voice of the app", listOf("wings-tap"), speaker.heard())
        compare()
        screen.onNodeWithTag("welcome").assertExists()
        screen.onNodeWithTag("wheel", useUnmergedTree = true).assertExists()
        assertEquals("the hand feels that there is something to compare", HapticFeedbackConstants.CONFIRM, felt())
        computer.ask("y")
        waitsFor("test-host")
        waitsFor("demo")
        assertEquals(1, computer.ask("devices").getJSONArray("devices").length())
        shown!!.recreate()
        waitsFor("demo")
        assertNull("the link is not asked again when the phone is turned", model().opened)
    }

    /** The cover of the window hears of the pairing by itself, whatever page is open, and of its end. */
    @Test fun thePageIsCoveredFromThePairingToItsEnd() {
        fun isPaired(): Boolean? { var said: Boolean? = null; shown!!.onActivity { said = it.cover.isPaired }; return said }
        open(link())
        waitsFor("Pair with test-host?")
        assertEquals("the sample is free", false, isPaired())
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        assertEquals(true, isPaired())
        shown!!.recreate()
        waitsFor("demo")
        assertEquals(true, isPaired())
        screen.runOnIdle { model().unpair() }
        waitsUntil { isPaired() == false }
    }

    /** Any app can open a link of its own and lay a window over the words of whose computer it is. */
    @Test fun nobodyPairsUnderTheWindowOfAnotherApp() {
        open(link())
        waitsFor("Pair with test-host?")
        val covered = "Another app draws over this one. Close it, then allow."
        waitsToBeOn("Pair")
        for (flag in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) {
            screen.touch(screen.onNodeWithText("Pair").performScrollTo(), flag)
            assertNull("nothing goes to that computer", model().pairing)
            screen.onNodeWithText(covered).assertExists()
            screen.touch(screen.onNodeWithText("Pair with test-host?").performScrollTo(), 0)
            screen.onNodeWithText(covered).assertDoesNotExist()
        }
        screen.touch(screen.onNodeWithText("Cancel").performScrollTo(), MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        assertNull("the no stays free", model().opened)
        shown!!.onActivity { model().open(link()) }
        waitsFor("Pair with test-host?")
        waitsToBeOn("Pair")
        screen.touch(screen.onNodeWithText("Pair").performScrollTo(), 0)
        compare()
    }

    /** Any app can open a link at the very moment in which the thumb comes down. */
    @Test fun theYesToANewLinkWaitsAMoment() {
        open(link())
        waitsFor("Pair with test-host?")
        screen.onNodeWithText("Pair").assertIsNotEnabled()
        waitsToBeOn("Pair")
        shown!!.onActivity { model().open(link().replace(Regex("name=[^&]*"), "name=another")) }
        waitsFor("Pair with another?")
        screen.onNodeWithText("Pair").assertIsNotEnabled()
        screen.onNodeWithText("Pair").performScrollTo().performClick()
        assertNull(model().pairing)
        waitsToBeOn("Pair")
    }

    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun noOtherAppDrawsOverTheQuestionWhoseComputerItIs() {
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        fun hides(): Boolean { var flags = 0; shown!!.onActivity { flags = it.window.attributes.run { javaClass.getField("privateFlags").getInt(this) } }; return flags and 0x00080000 != 0 }
        open(link())
        waitsFor("Pair with test-host?")
        assertTrue(hides())
        press("Cancel")
        screen.waitForIdle()
        assertFalse(hides())
    }

    @Test fun herTalkIsReadFromTheComputerAndGoesOn() {
        computer.ask("agent")
        computer.ask("tells Good morning from the computer")
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsUntil { screen.onAllNodes(hasTestTag("cell")).fetchSemanticsNodes().size == 1 }
        screen.onNodeWithText("Sample hive").assertDoesNotExist()
        screen.onNodeWithTag("living-hive").assertExists()
        screen.onNodeWithText("The hive is empty").assertDoesNotExist()
        // What KOVAN itself has for the person, read by the real computer.
        screen.onNodeWithText("Inbox").performClick()
        waitsFor("Nothing needs you.")
        screen.onNodeWithText("Hive").performClick()
        screen.onNodeWithTag("cell").performScrollTo().performClick()
        // Her terminal comes first and is live: no key of the bar is free before the first picture is there.
        waitsUntil { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); screen.onAllNodesWithContentDescription("Enter").fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
        screen.onNodeWithText("Good morning from the computer").assertDoesNotExist()
        screen.onNodeWithTag("terminal").assertExists()
        screen.onNodeWithText("Talk").performClick()
        waitsFor("Good morning from the computer")
        screen.onNodeWithTag("terminal").assertDoesNotExist()
        computer.ask("tells And one word more")
        waitsFor("And one word more")
        screen.onNodeWithText("Good morning from the computer").assertExists()
        // The speech app of the phone says her newest words, and the hive is quiet until they are said.
        ShadowTextToSpeech.addVoice(Voice("en-here", Locale.US, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet()))
        screen.onNodeWithText("Read aloud").performScrollTo().performClick()
        waitsUntil { ShadowTextToSpeech.getLastTextToSpeechInstance() != null }
        val speech = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        val sounds = model().joy.sounds
        assertFalse(sounds.isReading)
        speech.onInitListener.onInit(TextToSpeech.SUCCESS)
        repeat(200) { if (!sounds.isReading) shadowOf(Looper.getMainLooper()).runOneTask() }
        assertTrue("the hive is quiet", sounds.isReading)
        assertEquals(listOf("And one word more"), speech.spokenTextList)
        waitsUntil { !sounds.isReading }
        shown!!.recreate()
        waitsFor("And one word more")
        // The person at the computer takes the phone off the list: nothing of her stays on the glass.
        computer.ask("revoke")
        waitsUntil { goesOn(); has(OFF) }
        /** Neither the page, nor the way back, nor the picture among the recent apps shows anything of her. */
        fun nothingOfHerIsLeft() {
            for (hers in listOf("And one word more", "work", "demo", "Talk")) assertFalse(hers, has(hers))
            shown!!.onActivity {
                assertFalse("back leaves the app and leads to no page of hers", it.onBackPressedDispatcher.hasEnabledCallbacks())
                assertEquals("and the cover still lies over it", true, it.cover.isPaired)
            }
        }
        nothingOfHerIsLeft()
        shown!!.recreate()
        waitsUntil { goesOn(); has(OFF) }
        nothingOfHerIsLeft()
    }

    /** From the pairing to her page and back: the real computer sees her begin, and the next visit starts behind this one. */
    @Test fun whatHappenedIsToldByTheRealComputer() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        val id = model().computer!!.id
        // The computer has looked once by now, so she is somebody new.
        computer.ask("agent")
        screen.onNodeWithText("Inbox").performClick()
        press("What happened")
        fun rows() = screen.onAllNodesWithTag("did").fetchSemanticsNodes()
        // It looks every five seconds, and once more after fifteen when KOVAN did not find her at first. Her row opens when the hive knows her too.
        screen.waitUntil(60_000) { goesOn(); screen.waitForIdle(); rows().singleOrNull()?.config?.contains(SemanticsActions.OnClick) == true }
        assertTrue(screen.onAllNodesWithText("Began: ", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("its book begins with this test", screen.onAllNodesWithText("From: ", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertNull("the page stands there still", Computers(app).mark(id))
        screen.onNodeWithTag("did").performClick()
        waitsUntil { goesOn(); screen.onAllNodesWithTag("title").fetchSemanticsNodes().size == 1 && rows().isEmpty() }
        assertNotNull(Computers(app).mark(id))
        screen.onNodeWithContentDescription("Back").performClick()
        repeat(500) { goesOn(); screen.mainClock.advanceTimeByFrame(); Thread.sleep(10) }
        assertEquals("one visit tells it all the time", 1, rows().size)
        screen.onNodeWithContentDescription("Back").performClick()
        press("What happened")
        waitsUntil { goesOn(); has("Since you last looked") || screen.onAllNodesWithText("Since you last looked", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("she is no news any more", 0, rows().size)
        assertTrue(screen.onAllNodesWithText("Nothing has happened since then.", substring = true).fetchSemanticsNodes().isNotEmpty())
        shown!!.onActivity { model().unpair() }
        waitsUntil { goesOn(); model().computer == null && Computers(app).mark(id) == null }
    }

    /** The person presses Cancel when the new pairing is written down already. The new computer then says nothing of its own. */
    @Test fun aComputerNeverStandsOverTheAgentsOfTheOneBefore() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        val good = Offer.read(link())
        val other = "kovan://pair?v=1&host=127.0.0.1&port=${computer.ask("odd says-wy").getInt("odd")}&fp=${good.fingerprint}&code=${"a".repeat(43)}"
        val written = CountDownLatch(1)
        val goesOn = CountDownLatch(1)
        keys.onWritten = { written.countDown(); goesOn.await(30, TimeUnit.SECONDS) }
        shown!!.onActivity { model().open(other) }
        press("Pair")
        waitsUntil { written.count == 0L }
        press("Cancel")
        goesOn.countDown()
        waitsUntil { model().computer?.name == "n" }
        assertEquals("nothing of the other one is known yet", emptyList<Any>(), model().reading.sessions)
        // It answers every question with "wait". That is no reading, and no silence either.
        waitsUntil { screen.onAllNodesWithText("Unexpected reply", substring = true).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Computer unreachable").assertDoesNotExist()
        screen.onNodeWithText("demo").assertDoesNotExist()
    }

    @Test fun everyPageOfTheSampleSaysThatItIsOne() {
        looksAround()
        val words = "This is a sample: nobody here is real, and no tap reaches a computer."
        waitsFor(words)
        screen.onNodeWithContentDescription("List").performClick()
        waitsFor("Sample hive")
        screen.onNodeWithText(words).assertExists()
        screen.onNodeWithText("release-notes").performClick()
        waitsFor("Talk")
        screen.onNodeWithText(words).assertExists()
        screen.onNodeWithText("Talk").performClick()
        waitsFor("Allow")
        screen.onNodeWithText(words).assertExists()
    }

    private fun looksAround() { open(); waitsFor(LOOK_AROUND); screen.onNodeWithText(LOOK_AROUND).performClick() }

    /** A link of another app comes before the sample, and a no to it leads back there. Only the pairing itself ends it, and nothing of it comes back. */
    @Test fun aPairingEndsTheSample() {
        looksAround()
        waitsFor("Sample hive")
        shown!!.onActivity { model().open(link()) }
        waitsFor("Pair with test-host?")
        assertFalse(has("Sample hive"))
        press("Cancel")
        waitsFor("Sample hive")
        shown!!.onActivity { model().open(link()) }
        waitsToBeOn("Pair")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        assertFalse(model().sample != null)
        assertEquals("no bar over a real computer", 0, screen.onAllNodesWithTag("sample").fetchSemanticsNodes().size)
        shown!!.onActivity { model().startSample("en") }
        screen.waitForIdle()
        assertFalse("nor any way to the sample", model().sample != null)
        shown!!.onActivity { model().pairAnother() }
        waitsFor("Your agents, one hive")
        assertFalse(has(LOOK_AROUND))
        shown!!.onActivity { model().dismiss(); model().unpair() }
        waitsFor("Your agents, one hive")
        assertFalse("the first page, and not the sample of before", model().sample != null)
    }

    @Test fun thePersonTakesThePairingOffThisPhone() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        toTheConnection()
        press("Unpair this phone")
        waitsFor("Forget the pairing on this phone?")
        press("Cancel")
        assertEquals("a no changes nothing", 1, keys.pairs.size)
        press("Unpair this phone")
        press("Unpair")
        waitsFor("Pair with your computer")
        screen.onNodeWithText("On the computer, kovan-app devices lists your phones, and kovan-app revoke with the ID cuts one off.").assertExists()
        assertNull(model().computer)
        assertEquals("the key goes with it", emptySet<String>(), keys.pairs.keys)
        assertEquals("the computer was not asked for it, so its list still has the phone", 1, computer.ask("devices").getJSONArray("devices").length())
        shown!!.close()
        open()
        waitsFor("Your agents, one hive")
    }

    private fun hasScreenLock(has: Boolean) = shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(has)

    /** It would open for everybody. An offer that was not made does not count as made. */
    @Test fun withoutAScreenLockNoDoorIsOffered() {
        SettingsStore(app).wasOffered = false
        hasScreenLock(false)
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        screen.onNodeWithText("Shall Hive-Z ask before it opens?").assertDoesNotExist()
        assertFalse(SettingsStore(app).wasOffered)
    }

    /** Once. The page stays open for whoever has just said yes, and the next pairing asks no more. */
    @Test fun theDoorIsOfferedAfterThePairing() {
        SettingsStore(app).wasOffered = false
        hasScreenLock(true)
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        screen.onNodeWithText("Shall Hive-Z ask before it opens?").assertDoesNotExist()
        computer.ask("y")
        waitsFor("Shall Hive-Z ask before it opens?")
        assertFalse("not before the person says so", SettingsStore(app).chosen.hasDoor)
        screen.onNodeWithText("Yes, ask each time").performClick()
        waitsUntil { SettingsStore(app).chosen.hasDoor }
        screen.onNodeWithText("Shall Hive-Z ask before it opens?").assertDoesNotExist()
        assertTrue(SettingsStore(app).wasOffered)
        waitsFor("demo")
        screen.onNodeWithText("The hive is closed").assertDoesNotExist()
    }

    @Test fun aPairingThatCannotBeTakenOffStaysWhole() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        val place = java.io.File(app.noBackupFilesDir, "computers/" + computer.fingerprint.lowercase())
        assertTrue(place.setWritable(false))
        try {
            toTheConnection()
            press("Unpair this phone")
            press("Unpair")
            waitsFor("The pairing could not be taken off this phone. Try again.")
            Thread.sleep(4_000) // longer than the time between two readings
            waitsFor("The pairing could not be taken off this phone. Try again.")
            assertFalse("the help for a new pairing says nothing about this", has("What can I do?"))
        } finally { place.setWritable(true) }
        assertEquals("its key is still there", setOf(model().computer!!.key), keys.pairs.keys)
        press("Dismiss")
        waitsFor("demo")
    }

    @Test fun aNoAtTheComputerIsSaidAndANewCodeCanBePasted() {
        open()
        waitsFor("Your agents, one hive")
        screen.onNodeWithText("Pair").performScrollTo().assertIsNotEnabled()
        screen.onNodeWithContentDescription("The code text").performTextInput("https://example.org")
        press("Pair")
        waitsFor("This is not a pairing code (not a link).")
        screen.onNodeWithContentDescription("The code text").performTextClearance()
        screen.onNodeWithContentDescription("The code text").performTextInput(link())
        press("Pair")
        waitsFor("Pair with test-host?")
        assertNull("a pasted code asks first too", model().pairing)
        press("Pair")
        compare()
        computer.ask("n")
        waitsFor("Not paired: the computer said no, the code expired, or another phone used it. Run the pair command again.")
        waitsFor(MAY_BE_LISTED)
        screen.onNodeWithText(STAYS_PAIRED).assertDoesNotExist()
        assertEquals("no key stays behind", emptySet<String>(), keys.pairs.keys)
        screen.onNodeWithContentDescription("The code text").assertExists()
    }

    @Test fun cancelLeavesNothingBehind() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        press("Cancel")
        waitsUntil { keys.pairs.isEmpty() }
        assertNull(model().computer)
        waitsFor("Your agents, one hive")
        assertNull("the code is used up", model().opened)
    }

    @Test fun aFailedPairingKeepsTheOldComputerAndItsWordStays() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        val before = model().computer
        val second = link()
        shown!!.onActivity { model().open(second) }
        waitsFor("This computer is paired already. Its pairing is made anew, and what you have not sent stays.")
        press("Pair")
        compare()
        computer.ask("n")
        waitsFor(MAY_BE_LISTED)
        screen.onNodeWithText(STAYS_PAIRED).assertExists()
        press("What can I do?")
        waitsFor("Keep the window with kovan-app serve open, and run kovan-app pair in a second one.")
        screen.onNodeWithContentDescription("Back").performClick()
        assertEquals(before, model().computer)
        assertEquals(before, Computers(app).open())
        press("Dismiss")
        waitsFor("demo")
    }

    @Test fun aLostKeyLeadsBackToTheCode() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        keys.refusal = NoSignature.Why.NOT_RELEASED
        waitsFor("Unlock the phone once with your PIN, pattern or password. Then try again.")
        waitsFor("demo")
        assertTrue(talk().save(TalkMemory.Note(outgoing = TalkMemory.Outgoing("Good morning", tried = true)), "her"))
        keys.refusal = NoSignature.Why.LOST
        waitsFor("This phone has lost its key and is no longer paired. Pair it again. On the computer, run kovan-app devices, then kovan-app revoke with the ID of this phone: that removes its old entry and what still waits there.")
        // The loss stands there at once, and what became of the messages when they have been looked for. The computer types them without this phone.
        waitsFor("Messages that your computer already has can still reach your agents, for two hours at most after you sent them.")
        waitsFor("Pair with your computer")
        assertNull(Computers(app).open())
    }

    /** Nothing was paired yet, so no pairing is over. */
    @Test fun aKeyThatIsLostWhilePairingEndsNoPairing() {
        open(link())
        waitsFor("Pair with test-host?")
        keys.refusal = NoSignature.Why.LOST
        press("Pair")
        waitsFor("Pairing failed: lost.")
        assertFalse(has("This phone has lost its key and is no longer paired. Pair it again. On the computer, run kovan-app devices, then kovan-app revoke with the ID of this phone: that removes its old entry and what still waits there."))
    }

    /** The person at the computer takes the phone off the list. The hive goes, and what the person wrote only by their own hand. */
    @Test fun whoIsOffTheListSeesNothingAndLosesNothing() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        val talk = talk()
        talk.save(TalkMemory.Note(draft = "half a sentence"), "her")
        computer.ask("revoke")
        waitsUntil { goesOn(); has(NOT_KNOWN) }
        val saidMs = screen.mainClock.currentTime // the clock on which the readings pause
        // A pull hurries no doubt: one more "no" at once would take the phone off the list.
        val model = model()
        shown!!.onActivity { it.lifecycleScope.launch { model.refresh() } }
        assertTrue("the last picture stays", has("demo"))
        assertEquals("nothing is thrown away for one word", listOf(true, 1, "half a sentence"), listOf(Computers(app).open() != null, keys.pairs.size, talk.load("her").draft))
        waitsUntil { goesOn(); has(OFF) }
        assertTrue("it had time to recover", screen.mainClock.currentTime - saidMs >= AppModel.DOUBT_MS - 100)
        assertFalse(has("demo") || has(NOT_KNOWN))
        assertTrue(has("What can I do?"))
        fun kept() = listOf(Computers(app).open() != null, keys.pairs.size, talk.load("her").draft)
        val before = keys.signed
        repeat(240) { goesFar() }
        assertTrue("asked again in two minutes, but seldom: ${keys.signed - before}", keys.signed - before in 2..5)
        assertEquals("and nothing goes by itself", listOf(true, 1, "half a sentence"), kept())
        press("Unpair this phone")
        assertTrue("the question names what goes", has("Your unsent messages to its agents are deleted as well."))
        assertTrue("and what does not", has("Messages that your computer already has can still reach your agents, for two hours at most after you sent them."))
        assertTrue("and what stops those", has("kovan-app revoke on the computer stops them."))
        assertEquals("a question is no yes", listOf(true, 1, "half a sentence"), kept())
        press("Unpair")
        waitsUntil { goesOn(); model().computer == null }
        assertEquals(emptySet<String>(), keys.pairs.keys)
        assertNull(Computers(app).open())
        assertEquals("", talk().load("her").draft)
    }

    @Test fun theListWasWrongAndAllIsBack() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        keys.wrong = Int.MAX_VALUE
        waitsUntil { goesOn(); has(OFF) }
        shown!!.recreate()
        waitsUntil { goesOn(); has(OFF) }
        keys.wrong = 0
        waitsUntil { goesFar(); has("demo") }
        assertFalse(has(OFF))
        assertEquals(1, keys.pairs.size)
    }

    /** The page says that what was written is kept, and to scan a new code. */
    @Test fun aNewCodeOfTheSameComputerKeepsWhatWasWritten() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        talk().save(TalkMemory.Note(draft = "half a sentence"), "her")
        computer.ask("revoke")
        waitsUntil { goesOn(); has(OFF) }
        val before = keys.pairs.keys.single()
        val again = link()
        shown!!.onActivity { model().open(again) }
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsUntil { goesOn(); has("demo") }
        assertTrue("a new key", keys.pairs.keys.single() != before)
        assertEquals("half a sentence", talk().load("her").draft)
    }

    /** What a computer said, up to kovan-app of today, when it was too busy to check the signature. */
    @Test fun oneNoIsNoProof() {
        open(link())
        waitsFor("Pair with test-host?")
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        val talk = talk()
        talk.save(TalkMemory.Note(draft = "half a sentence"), "her")
        repeat(2) {
            keys.wrong = 1
            waitsUntil { goesOn(); has(NOT_KNOWN) }
            assertTrue(has("demo"))
            waitsUntil { goesOn(); !has(NOT_KNOWN) }
            assertEquals("a good reading, and the count begins anew", HiveReading.Link.LIVE, model().reading.link)
        }
        assertEquals(listOf(true, 1, "half a sentence"), listOf(Computers(app).open() != null, keys.pairs.size, talk.load("her").draft))
    }

    /** The yes to the first one is on its way already, and arrives when the second one is on the screen. */
    @Test fun aNewerLinkEndsTheAttemptThatRuns() {
        open(link().replace(Regex("port=[0-9]+"), "port=" + computer.ask("odd says-l").getInt("odd")))
        waitsFor("Pair with test-host?")
        press("Pair")
        waitsFor("Confirm on your computer")
        waitsUntil { computer.ask("heard").getJSONArray("heard").length() == 2 }
        val second = link()
        shown!!.onActivity { model().open(second) }
        waitsFor("Pair with test-host?")
        computer.ask("now")
        waitsUntil { keys.pairs.isEmpty() }
        assertEquals("nothing is written", null to null, Computers(app).open() to model().computer)
        assertEquals("the second one waits for the person, and nothing is said about the first", listOf(second, null, null), listOf(model().opened, model().pairing, model().failure))
        press("Pair")
        compare()
        computer.ask("y")
        waitsFor("demo")
        assertEquals(1, keys.pairs.size)
    }

    /** The computer said yes, the answer was lost, and it says yes only once. */
    @Test fun aLostYesSaysWhereToLook() {
        open(link().replace(Regex("port=[0-9]+"), "port=" + computer.ask("odd says-xn").getInt("odd")))
        waitsFor("Pair with test-host?")
        press("Pair")
        waitsFor("Not paired: the computer said no, the code expired, or another phone used it. Run the pair command again.")
        waitsFor(MAY_BE_LISTED)
        assertNull(Computers(app).open())
    }

    @Test fun aNameThatNobodyCanSeeIsNoName() {
        open(link().replace(Regex("name=[^&]*"), "name=%E2%80%8B%20%E2%80%AE"))
        waitsFor("Pair with 127.0.0.1?")
        shown!!.onActivity { model().open(link().replace(Regex("name=[^&]*"), "name=my%E2%80%AEmac")) }
        waitsFor("Pair with my mac?")
    }

    @Test fun aStrangeLinkIsNoCode() {
        open("kovan://pair?v=9")
        waitsFor("The opened link is not a pairing code of your computer.")
        assertEquals(0, screen.onAllNodesWithTag("code").fetchSemanticsNodes().size)
        press("Dismiss")
        waitsFor("Your agents, one hive")
    }

    private companion object {
        const val LOOK_AROUND = "Look around without a computer"
        const val STAYS_PAIRED = "The phone stays paired with the computer from before."
        const val NOT_KNOWN = "The computer does not know this phone at the moment. It is asked again."
        const val OFF = "The computer has taken this phone off its list."
        const val MAY_BE_LISTED = "If you said yes on the computer, this phone may be on its list all the same. Look there with: kovan-app devices"
    }
}
