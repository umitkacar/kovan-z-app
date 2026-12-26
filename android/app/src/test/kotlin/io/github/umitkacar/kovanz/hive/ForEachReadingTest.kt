package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a page hears of the times of the readings. A time says: at that moment all this still stood there. */
@RunWith(RobolectricTestRunner::class)
class ForEachReadingTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    @Test fun aNewTimeNeverComesWithAnOlderQuestion() {
        var shown by mutableStateOf("first" to HiveReading.Times(0, 1))
        val heard = mutableListOf<Pair<String, Long?>>()
        phone.setContent {
            val (question, times) = shown
            ForEachReading({ times.beganMs }, question) { heard += question to it }
        }
        phone.waitForIdle()
        phone.runOnIdle { shown.second.goOn(0, 2, 0) }
        phone.waitForIdle()
        // The same question in a new reading, and then another one.
        phone.runOnIdle { shown = "first" to HiveReading.Times(0, 3) }
        phone.waitForIdle()
        phone.runOnIdle { shown = "second" to HiveReading.Times(0, 4) }
        phone.waitForIdle()
        phone.runOnIdle { shown.second.goOn(0, 5, 0) }
        phone.waitForIdle()
        assertEquals(listOf("first" to 1L, "first" to 2L, "first" to 3L, "second" to 4L, "second" to 5L), heard)
    }
}
