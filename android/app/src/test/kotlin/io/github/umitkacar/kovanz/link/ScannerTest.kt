package io.github.umitkacar.kovanz.link

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeDown
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.colourOf
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.settings.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** When the camera is open, and what a code may do. The camera is counted here; what a real one sees no test shows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class ScannerTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val link = "kovan://pair?v=1&host=192.168.0.20&port=8765&fp=${"ab".repeat(32)}&code=${"A".repeat(43)}&name=my-computer"
    private val steps = mutableListOf<String>()
    private val found = mutableListOf<String>()
    private var sees: (String) -> Unit = {}
    private var breaks: () -> Unit = {}
    private var pictures: () -> Unit = {}
    private var breaksAtOnce = false
    /** What the camera looks at. */
    private var ground by mutableStateOf(Color.Black)
    private var mayScan by mutableStateOf(true)
    private lateinit var colors: Palette
    private inner class Counted : Eye {
        override fun open(owner: LifecycleOwner, looks: () -> Unit, seen: (String) -> Unit, broken: () -> Unit) { steps += "opens"; pictures = looks; sees = seen; breaks = broken; if (breaksAtOnce) broken() }
        override fun close() { steps += "closes" }
        override var reach by mutableStateOf(1f..1f)
        override fun nears(to: Float) { nears += to }
        @Composable override fun Picture(modifier: Modifier) = Box(modifier.background(ground))
    }
    private val eye = Counted()
    /** What the camera was told. */
    private val nears = mutableListOf<Float>()

    @Before fun hasOne() = shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
    private fun allows() = shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
    private fun draw() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme {
            colors = LocalPalette.current
            WithScanner(mayScan, { found += it }, { eye }) { button -> Column {
                var text by rememberSaveable { mutableStateOf("") }
                button()
                BasicTextField(text, { text = it }, Modifier.testTag("paste"))
            } }
        } } }
        phone.waitForIdle()
    }
    private fun press(words: String) { phone.onNodeWithText(words).performClick(); phone.waitForIdle() }
    private fun sees(text: String) { phone.runOnUiThread { sees.invoke(text) }; phone.waitForIdle() }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun asked() = shadowOf(phone.activity).lastRequestedPermission
    /** Android notes with its answer that no question is open any more. Without that it answers the next one by itself, with nothing, before anybody has read it. */
    private fun answers(how: Int) {
        val asked = asked()
        phone.runOnUiThread {
            ReflectionHelpers.setField(Activity::class.java, phone.activity, "mHasCurrentPermissionsRequest", false)
            phone.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(how))
        }
        phone.waitForIdle()
    }
    private fun to(state: Lifecycle.State) = phone.activityRule.scenario.moveToState(state)

    /** What the camera is for is said at the touch, and only then Android asks. After a no the text field is still there with what was typed. */
    @Test fun androidAsksOnlyAfterTheTouchAndAfterOurSentence() {
        draw()
        phone.onNodeWithTag("paste").performTextInput("kovan://half")
        assertNull(asked())
        press("Scan pairing code")
        phone.onNodeWithText("The camera is used only to scan the pairing code. No picture of it is saved or sent.").assertIsDisplayed()
        assertNull("not yet", asked())
        press("Cancel")
        assertNull("a no here asks nothing", asked())
        press("Scan pairing code")
        press("Continue")
        assertEquals(listOf(Manifest.permission.CAMERA), asked().requestedPermissions.toList())
        answers(PackageManager.PERMISSION_DENIED)
        phone.onNodeWithTag("nocamera").assertTextEquals("The camera is off for this app in the settings of the phone. Turn it on there, or paste the text of the code.")
        phone.onNodeWithTag("paste").assertTextEquals("kovan://half")
        phone.onNodeWithText("Scan pairing code").assertIsDisplayed()
        assertEquals(emptyList<String>(), steps)
    }

    /** Whoever said no reads it when the page opens, and not behind a touch in vain: also after a new start of the app. */
    @Test fun thatTheCameraIsOffIsSaidAtOnce() {
        SettingsStore(app).cameraIsOff = true
        draw()
        phone.onNodeWithTag("nocamera").assertTextEquals("The camera is off for this app in the settings of the phone. Turn it on there, or paste the text of the code.")
        phone.onNodeWithText("Open the settings").assertIsDisplayed()
        press("Scan pairing code")
        phone.onNodeWithText("Continue").assertIsDisplayed()
        press("Cancel")
        assertEquals("it is off still", 1, count("nocamera"))
    }

    /** Turned off in the settings after a yes: this one Android tells by itself. */
    @Test fun aCameraThatWasTurnedOffLaterIsSaidAtOnceToo() {
        shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, true)
        draw()
        assertEquals(1, count("nocamera"))
        phone.onNodeWithText("Open the settings").assertIsDisplayed()
    }

    @Test fun whoeverWasNeverAskedReadsNothingOfIt() { draw(); assertEquals(0, count("nocamera")) }

    /** What Android would say of it: whether it asks once more after a no. */
    private fun asksOnceMore(isIt: Boolean) = shadowOf(app.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, isIt)
    private fun isAskedAndSaysNo(asksAgain: Boolean) {
        press("Scan pairing code"); press("Continue")
        asksOnceMore(asksAgain)
        answers(PackageManager.PERMISSION_DENIED)
        assertEquals("it is said now, whatever the no was", 1, count("nocamera"))
    }

    /** The second no is the last one, and Android tells nobody of it afterwards. */
    @Test fun theSecondNoIsRememberedAndForgottenWithTheRight() {
        draw()
        isAskedAndSaysNo(asksAgain = true)
        assertFalse("the first one Android knows by itself", SettingsStore(app).cameraIsOff)
        isAskedAndSaysNo(asksAgain = false)
        assertTrue("the second no", SettingsStore(app).cameraIsOff)
        to(Lifecycle.State.CREATED)
        allows()
        to(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertFalse("the right is there, so there is no no", SettingsStore(app).cameraIsOff)
        assertEquals(0, count("nocamera"))
    }

    /** Whoever only closes Android's question has turned nothing off. */
    @Test fun aQuestionThatWasOnlyClosedIsNoNoForLater() {
        draw()
        isAskedAndSaysNo(asksAgain = false)
        assertFalse(SettingsStore(app).cameraIsOff)
        to(Lifecycle.State.STARTED); to(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertEquals("this page says it as long as it stands", 1, count("nocamera"))
        phone.activityRule.scenario.recreate()
        draw()
        assertEquals("the next one says nothing of it", 0, count("nocamera"))
    }

    private val wide = 0.5f..8f
    private fun looksThrough() { allows(); draw(); press("Scan pairing code"); phone.runOnUiThread { eye.reach = wide }; phone.waitForIdle() }
    private fun picture() = phone.onNodeWithTag("camera")
    private fun ways() = picture().fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }
    private fun way(name: String) { val act = ways().single { it.label == name }.action; phone.runOnUiThread { assertTrue(name, act()) }; phone.waitForIdle() }

    /** A small code on a screen some way off: nobody has to walk up to it. */
    @Test fun twoFingersBringTheCodeNearer() {
        looksThrough()
        picture().performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(120f, 0f), center + Offset(40f, 0f), center + Offset(120f, 0f)) }
        phone.waitForIdle()
        assertTrue("$nears", nears.last() in 2f..3.2f)
        assertEquals("with the fingers, and not in a jump", nears.sorted(), nears)
        repeat(3) { picture().performTouchInput { pinch(center - Offset(20f, 0f), center - Offset(160f, 0f), center + Offset(20f, 0f), center + Offset(160f, 0f)) } }
        assertEquals("not nearer than the camera can", 8f, nears.last(), 0f)
        repeat(4) { picture().performTouchInput { pinch(center - Offset(160f, 0f), center - Offset(20f, 0f), center + Offset(160f, 0f), center + Offset(20f, 0f)) } }
        assertEquals("nor farther", 0.5f, nears.last(), 0f)
        assertEquals("the camera stays open", listOf("opens"), steps)
    }

    @Test fun oneFingerMovesNothing() {
        looksThrough()
        picture().performTouchInput { swipeDown() }
        assertEquals(emptyList<Float>(), nears)
    }

    /** For whoever has no two fingers for it: the ear and a switch. */
    @Test fun nearerAndFartherAreActionsToo() {
        looksThrough()
        assertEquals("Picture of the camera", picture().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        fun said() = picture().fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals("1.0×" to listOf("Nearer", "Farther"), said() to ways().map { it.label })
        way("Nearer")
        assertEquals(listOf(1.5f) to "1.5×", nears to said())
        way("Farther")
        assertEquals(1f, nears.last(), 0.001f)
        repeat(6) { if (ways().any { it.label == "Nearer" }) way("Nearer") }
        assertEquals("at the end only the way back", listOf("Farther"), ways().map { it.label })
        assertEquals(8f, nears.last(), 0f)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h900dp") fun theEarHearsItInTheLanguageOfTheApp() {
        allows(); draw(); press("Eşleştirme kodunu okut"); phone.runOnUiThread { eye.reach = wide }; phone.waitForIdle()
        way("Yakınlaştır")
        assertEquals("1,5×", picture().fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test fun aCameraThatCannotComeNearerPromisesNothing() {
        allows()
        draw()
        press("Scan pairing code")
        phone.onNodeWithText("Hold the code inside the frame.").assertIsDisplayed()
        assertEquals(emptyList<Any>(), ways())
        phone.runOnUiThread { eye.reach = wide }
        phone.waitForIdle()
        phone.onNodeWithText("Hold the code inside the frame. Two fingers bring it nearer.").assertIsDisplayed()
    }

    /** The camera opens as it is, so the page must not think that it is near still. */
    @Test fun eachOpeningBeginsAnew() {
        looksThrough()
        way("Nearer")
        focus(false); focus(true)
        way("Nearer")
        assertEquals(listOf(1.5f, 1.5f), nears)
    }

    /** One line at a time: why it is none of ours counts more than how to hold it. */
    @Test fun theHelpMakesRoomForTheFault() {
        looksThrough()
        assertEquals(1, count("aim"))
        sees("https://example.org")
        assertEquals(0 to 1, count("aim") to count("foreign"))
    }

    /** Coral says that an agent needs the person, and a foreign code is none. */
    @Test fun aForeignCodeIsRed() {
        looksThrough()
        sees("https://example.org")
        assertEquals(colors.danger, phone.colourOf("This is not a pairing code"))
    }

    /** The frame is drawn with two lines, a light and a dark one: it is seen before a white screen and in a dark room. */
    private fun theFrameIsSeen() {
        looksThrough()
        fun dots() = phone.onNodeWithTag("frame", useUnmergedTree = true).captureToImage().toPixelMap().buffer.toSet()
        for (behind in listOf(Color.White, Color.Black, Color(0xFFF5A623))) {
            ground = behind
            phone.waitForIdle()
            assertTrue("before $behind", dots().containsAll(listOf(Color.White.toArgb(), Color.Black.toArgb())))
        }
        val (picture, frame) = listOf("camera", "frame").map { phone.onNodeWithTag(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
        assertEquals("a code is square", frame.width, frame.height, 1f)
        assertTrue("$frame in $picture", frame.left >= picture.left && frame.right <= picture.right && frame.top >= picture.top && frame.bottom <= picture.bottom)
        val side = frame.height / phone.density.density
        assertTrue("room for a code: $side dp", side >= 96)
        assertTrue("the help lies above it", phone.onNodeWithTag("aim").fetchSemanticsNode().boundsInRoot.bottom <= frame.top)
        phone.onNodeWithText(phone.activity.getString(R.string.cancel)).assertIsDisplayed()
    }
    @Test fun theFrameIsSeenByDay() = theFrameIsSeen()
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp-night") fun theFrameIsSeenAtNight() = theFrameIsSeen()
    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land") fun theFrameIsSeenOnItsSide() = theFrameIsSeen()
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun theFrameIsSeenWithLargeLetters() = theFrameIsSeen()

    /** After a second no Android asks nobody any more: only its settings turn the camera on. */
    @Test fun aCameraThatIsOffHasAWayToTheSettings() {
        draw()
        phone.onNodeWithText("Open the settings").assertDoesNotExist()
        press("Scan pairing code")
        press("Continue")
        answers(PackageManager.PERMISSION_DENIED)
        press("Open the settings")
        val there = shadowOf(phone.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS to "package:${app.packageName}", there.action to there.dataString)
        to(Lifecycle.State.CREATED)
        to(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertEquals("it is off as before", 1, count("nocamera"))
        to(Lifecycle.State.CREATED)
        allows()
        to(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertEquals("it is on, and nothing says otherwise", 0, count("nocamera"))
        phone.onNodeWithText("Open the settings").assertDoesNotExist()
        press("Scan pairing code")
        assertEquals(listOf("opens"), steps)
    }

    @Test fun aYesOpensTheCamera() {
        draw()
        press("Scan pairing code")
        press("Continue")
        to(Lifecycle.State.STARTED)
        allows()
        answers(PackageManager.PERMISSION_GRANTED)
        assertEquals("Android's question is still there", emptyList<String>(), steps)
        to(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertEquals(listOf("opens"), steps)
        assertEquals(1, count("camera"))
    }

    /** A code can say anything. What is not our link is neither followed nor shown, and the camera goes on looking for the right one. */
    @Test fun onlyAPairingLinkCounts() {
        allows()
        draw()
        phone.onNodeWithTag("paste").performTextInput("typed before")
        press("Scan pairing code")
        val others = mapOf(
            "https://example.org/kovan://pair" to "not a link", "WIFI:S:home;T:WPA;P:secret;;" to "not a link", "tel:112" to "not a link", "" to "not a link",
            link.replace("v=1", "v=9") to "version", link.replace("192.168.0.20", "a/b") to "host", "$link&host=other" to "not a link", link.replace("AAA", "") to "code",
        )
        for ((text, why) in others) {
            sees(text)
            phone.onNodeWithTag("foreign").assertTextEquals("This is not a pairing code ($why).")
            if (text.isNotEmpty()) assertEquals(text, 0, phone.onAllNodesWithText(text.take(8), substring = true).fetchSemanticsNodes().size)
            assertEquals(text, emptyList<String>() to listOf("opens"), found to steps)
        }
        assertNull("no page is opened", shadowOf(phone.activity).nextStartedActivity)
        val late = sees
        sees(link)
        assertEquals("the camera is closed before anything else happens", listOf(link) to listOf("opens", "closes"), found to steps)
        assertEquals(0, count("camera"))
        phone.runOnUiThread { late(link) }
        phone.waitForIdle()
        assertEquals("one code, one answer", listOf(link), found)
        phone.onNodeWithTag("paste").assertTextEquals("typed before")
    }

    /** Each way out closes it, and what was seen before and is told later reaches nobody. */
    @Test fun theCameraClosesWithEverythingElse() {
        allows()
        draw()
        fun looks(): (String) -> Unit { if (count("camera") == 0) press("Scan pairing code"); assertEquals("opens", steps.last()); return sees }
        fun isClosed(why: String, late: (String) -> Unit) {
            assertEquals(why, "closes", steps.last())
            phone.runOnUiThread { late(link) }
            assertEquals(why, emptyList<String>(), found)
        }
        looks().let { press("Cancel"); isClosed("Cancel", it) }
        looks().let { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle(); isClosed("back", it); assertEquals(0, count("camera")) }
        looks().let { to(Lifecycle.State.STARTED); isClosed("another window lies over the app", it) }
        to(Lifecycle.State.RESUMED); phone.waitForIdle()
        assertEquals("the page still stands, so it looks again", "opens", steps.last())
        looks().let { to(Lifecycle.State.CREATED); isClosed("the app is left", it) }
        to(Lifecycle.State.RESUMED); phone.waitForIdle()
        looks().let { focus(false); isClosed("the cover lies over the page", it) }
        focus(true)
        looks().let { mayScan = false; phone.waitForIdle(); isClosed("a link came from outside", it); assertEquals(0, count("camera")) }
        mayScan = true; phone.waitForIdle()
        assertEquals("nobody asked for the camera again", 0, count("camera"))
        breaks()
        assertEquals("a camera that is closed already has no trouble to tell", 0, count("nocamera"))
        assertEquals("never open twice at once", steps.indices.map { if (it % 2 == 0) "opens" else "closes" }, steps)
    }
    /** Compose hears it from the observer of the window, as the cover does. */
    private fun focus(has: Boolean) {
        phone.runOnUiThread { ReflectionHelpers.callInstanceMethod<Unit>(phone.activity.window.decorView.viewTreeObserver, "dispatchOnWindowFocusChange", ClassParameter.from(Boolean::class.javaPrimitiveType, has)) }
        phone.waitForIdle()
    }

    private fun breaks(which: () -> Unit = breaks) { phone.runOnUiThread { which() }; phone.waitForIdle() }

    /** A phone with much to do needs longer than CameraX waits for the camera. The second time it is mostly there. */
    @Test fun aCameraThatDoesNotStartIsOpenedOnceMore() {
        allows()
        draw()
        press("Scan pairing code")
        val first = breaks
        breaks()
        assertEquals("nothing is said, and the page to look through stays", 0 to 1, count("nocamera") to count("camera"))
        assertEquals(listOf("opens", "closes", "opens"), steps)
        breaks(first)
        assertEquals("the first has nothing more to tell", listOf("opens", "closes", "opens"), steps)
        sees(link)
        assertEquals("and it reads as the first would have", listOf(link) to listOf("opens", "closes", "opens", "closes"), found to steps)
    }

    @Test fun aCameraThatDoesNotStartTwiceIsNamed() {
        allows()
        draw()
        press("Scan pairing code")
        breaks()
        breaks()
        phone.onNodeWithTag("nocamera").assertTextEquals("The camera did not open. Try again, or paste the text of the code.")
        assertEquals("not a third time by itself", listOf("opens", "closes", "opens", "closes"), steps)
        phone.onNodeWithText("Scan pairing code").assertDoesNotExist()
        press("Try again")
        assertEquals("a new try takes the word away", 0 to 1, count("nocamera") to count("camera"))
        breaks()
        assertEquals("and has its second one too", 0 to 1, count("nocamera") to count("camera"))
        press("Cancel")
        phone.onNodeWithText("Scan pairing code").assertIsDisplayed()
    }

    /** Whoever comes back from another app looks anew. */
    @Test fun eachOpeningHasItsSecondTry() {
        allows()
        draw()
        press("Scan pairing code")
        breaks()
        to(Lifecycle.State.STARTED)
        to(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        breaks()
        assertEquals(0 to 1, count("nocamera") to count("camera"))
        breaks()
        assertEquals(1 to 0, count("nocamera") to count("camera"))
    }

    private fun waits(ms: Long) { phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }

    /** Another app holds the camera: Android may name no trouble, and the glass would stay black. */
    @Test fun aCameraWithoutAPictureIsNamedWhateverTheReason() {
        allows()
        draw()
        press("Scan pairing code")
        waits(5_500)
        assertEquals("a slow one has its time", 0 to 1, count("nocamera") to count("camera"))
        waits(1_000)
        phone.onNodeWithTag("nocamera").assertTextEquals("The camera did not open. Try again, or paste the text of the code.")
        assertEquals(listOf("opens", "closes"), steps)
        press("Try again")
        assertEquals("and the next try has its own time", 0 to 1, count("nocamera") to count("camera"))
    }

    @Test fun aCameraThatIsTakenAwayInTheMiddleIsNamedToo() {
        allows()
        draw()
        press("Scan pairing code")
        repeat(20) { pictures(); waits(1_000) }
        assertEquals("whoever looks for a long time is not disturbed", listOf("opens") to 1, steps to count("camera"))
        waits(13_000)
        assertEquals(1 to 0, count("nocamera") to count("camera"))
        assertEquals(listOf("opens", "closes"), steps)
    }

    /** While the cover lies over the page the camera is closed, and nobody waits for a picture. */
    @Test fun aClosedCameraOwesNoPicture() {
        allows()
        draw()
        press("Scan pairing code")
        focus(false)
        waits(20_000)
        assertEquals(0, count("nocamera"))
        focus(true)
        waits(5_500)
        assertEquals("the time begins anew", 0 to 1, count("nocamera") to count("camera"))
    }

    /** The page asks until it is composed anew, and by then the camera may be open once more. */
    @Test fun whoAsksForTheOpeningBeforeEndsNothing() {
        var broken = 0
        val scan = CodeScan(eye, { found += it }) { broken++ }
        phone.runOnUiThread {
            scan.open(phone.activity)
            val before = scan.turn
            scan.close()
            scan.open(phone.activity)
            scan.stillLooks(before)
            assertEquals("the new one has its own time", listOf("opens", "closes", "opens") to 0, steps to broken)
            scan.stillLooks(scan.turn)
            assertEquals(listOf("opens", "closes", "opens", "closes") to 1, steps to broken)
        }
    }

    /** A camera that is broken before it has answered at all. */
    @Test fun aNoInTheMiddleOfTheOpeningIsHeardOnce() {
        var broken = 0
        breaksAtOnce = true
        val scan = CodeScan(eye, { found += it }) { broken++ }
        phone.runOnUiThread { scan.open(phone.activity) }
        assertEquals(listOf("opens", "closes", "opens", "closes") to 1, steps to broken)
    }

    /** Android can take the right back at any time. */
    @Test fun withoutTheRightAnyMoreThePageIsThere() {
        allows()
        draw()
        press("Scan pairing code")
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        phone.activityRule.scenario.recreate()
        draw()
        assertEquals(0 to 1, count("camera") to count("paste"))
        assertEquals("closes", steps.last())
    }

    @Test fun aDeviceWithoutACameraHasNoButton() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, false)
        draw()
        phone.onNodeWithText("Scan pairing code").assertDoesNotExist()
        phone.onNodeWithTag("nocamera").assertTextEquals("The camera scanner is not available on this device.")
        phone.onNodeWithTag("paste").assertExists()
    }

    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun onASmallGlassWithLargeLetters() {
        allows()
        draw()
        press("Eşleştirme kodunu okut")
        sees("https://example.org")
        phone.isWhole("Bu bir eşleştirme kodu değil (not a link).", lines = 6)
        phone.onNodeWithText("İptal").assertIsDisplayed()
        phone.isWhole("İptal")
        val height = phone.onNodeWithTag("camera").fetchSemanticsNode().boundsInRoot.height / phone.density.density
        assertTrue("room to look through: $height dp", height >= 150)
    }
}
