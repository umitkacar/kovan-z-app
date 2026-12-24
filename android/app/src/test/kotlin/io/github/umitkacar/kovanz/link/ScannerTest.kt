package io.github.umitkacar.kovanz.link

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.isWhole
import org.junit.Assert.assertEquals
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
    private var mayScan by mutableStateOf(true)
    private val eye = object : Eye {
        override fun open(owner: LifecycleOwner, seen: (String) -> Unit, broken: () -> Unit) { steps += "opens"; sees = seen; breaks = broken }
        override fun close() { steps += "closes" }
        @Composable override fun Picture(modifier: Modifier) = Box(modifier)
    }

    @Before fun hasOne() = shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
    private fun allows() = shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
    private fun draw() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme {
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
    private fun answers(how: Int) { val asked = asked(); phone.runOnUiThread { phone.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(how)) }; phone.waitForIdle() }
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
        phone.onNodeWithTag("nocamera").assertTextEquals("Hive-Z may not use the camera. Paste the text of the code instead, or allow the camera in the settings of the phone.")
        phone.onNodeWithTag("paste").assertTextEquals("kovan://half")
        phone.onNodeWithText("Scan pairing code").assertIsDisplayed()
        assertEquals(emptyList<String>(), steps)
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
        phone.runOnUiThread { breaks() }
        phone.waitForIdle()
        assertEquals("a camera that is closed already has no trouble to tell", 0, count("nocamera"))
        assertEquals("never open twice at once", steps.indices.map { if (it % 2 == 0) "opens" else "closes" }, steps)
    }
    /** Compose hears it from the observer of the window, as the cover does. */
    private fun focus(has: Boolean) {
        phone.runOnUiThread { ReflectionHelpers.callInstanceMethod<Unit>(phone.activity.window.decorView.viewTreeObserver, "dispatchOnWindowFocusChange", ClassParameter.from(Boolean::class.javaPrimitiveType, has)) }
        phone.waitForIdle()
    }

    @Test fun aCameraThatDoesNotStartIsNamed() {
        allows()
        draw()
        press("Scan pairing code")
        phone.runOnUiThread { breaks() }
        phone.waitForIdle()
        phone.onNodeWithTag("nocamera").assertTextEquals("The camera scanner is not available on this device.")
        assertEquals(listOf("opens", "closes"), steps)
        press("Scan pairing code")
        assertEquals("a new try takes the word away", 0 to 1, count("nocamera") to count("camera"))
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
