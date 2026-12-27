package io.github.umitkacar.kovanz.link

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.endsWithItsTest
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

/** The camera on the page where a phone is paired. What it sees is only a pasted link that nobody had to paste. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class ScanToPairTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val link = "kovan://pair?v=1&host=192.168.0.20&port=8765&fp=${"ab".repeat(32)}&code=${"A".repeat(43)}&name=my-computer"
    private val keys = SoftKeys()
    private val model by lazy { AppModel(app, keys).endsWithItsTest() }
    private val steps = mutableListOf<String>()
    private var sees: (String) -> Unit = {}
    private var breaks: () -> Unit = {}
    private val eye = object : Eye {
        override fun open(owner: LifecycleOwner, looks: () -> Unit, seen: (String) -> Unit, broken: () -> Unit) { steps += "opens"; sees = seen; breaks = broken }
        override fun close() { steps += "closes" }
        @Composable override fun Picture(modifier: Modifier) = Box(modifier)
    }

    @Before fun scans() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { PairScreen(model) { eye } } } }
        phone.onNodeWithText("Scan pairing code").performClick()
        phone.waitForIdle()
        assertEquals(listOf("opens"), steps)
    }
    private fun onThePhone(run: () -> Unit) { phone.runOnUiThread(run); phone.waitForIdle() }

    /** The same question whose computer it is as after a pasted link, and nothing goes out before the answer. */
    @Test fun aScannedCodeIsOnlyAQuestion() {
        onThePhone { sees(link) }
        phone.onNodeWithText("Pair with my-computer?").assertIsDisplayed()
        assertEquals(link, model.opened)
        assertNull("nobody has said yes", model.pairing)
        assertEquals("and no key is made", 0, keys.pairs.size)
        assertEquals(listOf("opens", "closes"), steps)
        phone.onNodeWithText("Scan pairing code").assertDoesNotExist()
        phone.onNodeWithText("Cancel").performScrollTo().performClick()
        phone.waitForIdle()
        assertNull(model.opened)
        phone.onNodeWithText("Scan pairing code").assertIsDisplayed()
        assertEquals("the camera does not open again by itself", listOf("opens", "closes"), steps)
    }

    /** The field stands on the same page, and may be far above the words that name it. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h480dp") fun withoutACameraOneTouchLeadsToTheField() {
        onThePhone { breaks() }
        onThePhone { breaks() }
        phone.onNodeWithTag("nocamera").assertTextEquals("The camera did not open. Try again, or paste the text of the code.")
        phone.onNodeWithText("Paste the code text").performClick()
        phone.waitForIdle()
        phone.onNodeWithContentDescription("The code text").assertIsFocused().assertIsDisplayed()
        phone.onNodeWithContentDescription("The code text").performTextInput(link)
        phone.onNodeWithText("Pair").performScrollTo().performClick()
        phone.waitForIdle()
        assertEquals(link, model.opened)
    }

    /** Why it is no code stands at the head of the page, and the field far below. A screen reader says only what comes onto the glass, so it may never come above it. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h480dp") fun whyATextIsNoCodeIsSeenAtOnce() {
        onThePhone { breaks() }
        onThePhone { breaks() }
        fun gives(text: String) {
            phone.onNodeWithContentDescription("The code text").performScrollTo().performTextReplacement(text)
            phone.onNodeWithText("Pair").performScrollTo()
            phone.waitForIdle()
        }
        gives("no code")
        phone.onNodeWithText("Pair with your computer").assertIsNotDisplayed()
        phone.mainClock.autoAdvance = false
        phone.onNodeWithText("Pair").performClick()
        val heights = (1..60).flatMap {
            phone.mainClock.advanceTimeByFrame()
            phone.waitForIdle()
            phone.onAllNodesWithTag("notice").fetchSemanticsNodes().map { node -> node.boundsInRoot.height }
        }
        phone.mainClock.autoAdvance = true
        assertTrue("it came: $heights", heights.isNotEmpty())
        assertEquals("and never where nobody sees it", emptyList<Float>(), heights.filter { it <= 1f })
        phone.onNodeWithTag("notice").assertIsDisplayed()
        // The same reason once more is no change, and it is seen all the same.
        gives("still no code")
        phone.onNodeWithTag("notice").assertIsNotDisplayed()
        phone.onNodeWithText("Pair").performClick()
        phone.waitForIdle()
        phone.onNodeWithTag("notice").assertIsDisplayed()
        phone.onNodeWithContentDescription("The code text").assertTextEquals("still no code")
    }

    /** The words and the two ways stand below the page, and take no more than two thirds of a low glass from it. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h480dp") fun theWaysOutLeaveThePageItsRoom() {
        onThePhone { breaks() }
        onThePhone { breaks() }
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        for (words in listOf("Try again", "Continue")) { phone.onNodeWithText(words).performClick(); phone.waitForIdle() }
        val asked = shadowOf(phone.activity).lastRequestedPermission
        onThePhone { phone.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED)) }
        for (words in listOf("Open the settings", "Paste the code text")) phone.onNodeWithText(words).assertIsDisplayed()
        val page = phone.onNode(hasScrollAction() and hasAnyDescendant(hasContentDescription("The code text"))).fetchSemanticsNode().boundsInRoot.height / phone.density.density
        assertTrue("$page dp of 480", page >= 160)
    }

    /** Another app opens a link while the camera looks: its question comes first, and the camera is closed. */
    @Test fun aLinkFromOutsideClosesTheCamera() {
        onThePhone { model.open(link) }
        phone.onNodeWithText("Pair with my-computer?").assertIsDisplayed()
        phone.onNodeWithTag("camera").assertDoesNotExist()
        assertEquals(listOf("opens", "closes"), steps)
        onThePhone { sees(link.replace("my-computer", "other")) }
        assertEquals("what it still tells reaches nobody", link, model.opened)
    }
}
