package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.layoutOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What went wrong at a handoff does not look like what went well. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h2400dp")
class HandoffColoursTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    private fun colours(isNight: Boolean) {
        lateinit var its: Palette
        phone.setContent {
            HiveTheme(isNight) {
                its = LocalPalette.current
                Column { for (state in listOf("failed", "expired", "orphaned", "offline", "done", "ok", "pending", "accepted", "partial", "needs_input", "tomorrow")) Handoff(Inbox.Item("handoff", state, "main", state, null, null, null, false, "ada", "lin"), "", null) }
            }
        }
        phone.waitForIdle()
        val want = mapOf(
            "failed" to its.danger, "expired" to its.danger, "orphaned" to its.danger, "offline" to its.danger, "done" to its.leaf, "ok" to its.leaf, "pending" to its.wax,
            "accepted" to its.honey, "partial" to its.honey, "needs an answer" to its.coral, "tomorrow" to its.of(PaneLook.Tone.GRAY),
        )
        assertEquals(want, want.mapValues { (word, _) -> phone.layoutOf(phone.onNodeWithText(word, useUnmergedTree = true)).layoutInput.style.color })
    }
    @Test fun byDay() = colours(isNight = false)
    @Test fun byNight() = colours(isNight = true)
}
