package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The three places at the bottom. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class PlacesTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    /** The two colours of the words are 1.08 to 1 apart by day. A line over the open one is there or not. */
    @Test fun theOpenPlaceIsNotMarkedByItsColourAlone() {
        var isInbox by mutableStateOf(false)
        var isNight by mutableStateOf(false)
        lateinit var colors: Palette
        phone.setContent { HiveTheme(isNight) { colors = LocalPalette.current; Places(isInbox, 0, hive = {}, inbox = {}, settings = {}) } }
        for (night in listOf(false, true)) for (inbox in listOf(false, true)) {
            phone.runOnIdle { isNight = night; isInbox = inbox }
            phone.waitForIdle()
            val marked = listOf("Hive", "Inbox", "Settings").filter { place -> phone.onNodeWithText(place).captureToImage().toPixelMap().let { it[it.width / 2, 1].toArgb() } == colors.honey.toArgb() }
            assertEquals("night: $night", listOf(if (inbox) "Inbox" else "Hive"), marked)
        }
    }
}
