package io.github.umitkacar.kovanz

import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A button that is pale until it counts has a layer, and then has none. Whoever looks at its touches must outlive that: a tap once ended the app. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class TouchesLookedAtTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var isPale by mutableStateOf(true)
    private var taps = 0
    private val heard = mutableListOf<String>()

    /** Touched while it is pale, when it counts, and when it is pale again: each time by a free finger, then under another window. */
    private fun touches(looks: Modifier, /** For one free finger and one that is covered. */ hears: List<String>, tapsUnderAnother: Int) {
        phone.setContent { Box(looks.alpha(if (isPale) 0.45f else 1f).testTag("button").size(100.dp).clickable { taps++ }) }
        for (pale in listOf(true, false, true)) {
            phone.runOnIdle { isPale = pale; taps = 0; heard.clear() }
            phone.waitForIdle()
            phone.touch(phone.onNodeWithTag("button"), 0)
            assertEquals("a free finger, pale: $pale", 1, taps)
            phone.touch(phone.onNodeWithTag("button"), MotionEvent.FLAG_WINDOW_IS_OBSCURED)
            assertEquals("under another window, pale: $pale", 1 + tapsUnderAnother, taps)
            assertEquals("pale: $pale", hears, heard)
        }
    }

    @Test fun theOneThatAllowsOnlyInSight() = touches(Modifier.allowsOnlyInSight { heard += "$it" }, listOf("COVERED"), 0)
    @Test fun theOneThatSeesTheSightFree() = touches(Modifier.seesTheSightFree { heard += "free" }, listOf("free"), 1)
    @Test fun theOneThatSeesTheSightCovered() = touches(Modifier.seesTheSightCovered { heard += "covered" }, listOf("covered"), 1)
}
