package io.github.umitkacar.kovanz.link

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    private val model by lazy { AppModel(app, keys) }
    private val steps = mutableListOf<String>()
    private var sees: (String) -> Unit = {}
    private val eye = object : Eye {
        override fun open(owner: LifecycleOwner, seen: (String) -> Unit, broken: () -> Unit) { steps += "opens"; sees = seen }
        override fun close() { steps += "closes" }
        @Composable override fun Picture(modifier: Modifier) = Box(modifier)
    }

    @Before fun scans() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { PairScreen(model) { eye } } } }
        phone.onNodeWithText("Scan pairing code").performScrollTo().performClick()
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
        phone.onNodeWithText("Scan pairing code").performScrollTo().assertIsDisplayed()
        assertEquals("the camera does not open again by itself", listOf("opens", "closes"), steps)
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
