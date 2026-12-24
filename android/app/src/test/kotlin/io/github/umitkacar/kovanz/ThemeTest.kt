package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ThemeTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    private fun nights(chosen: Boolean?): List<Boolean> {
        val seen = mutableListOf<Boolean>()
        phone.setContent { if (chosen == null) HiveTheme { seen += LocalPalette.current.isNight } else HiveTheme(chosen) { seen += LocalPalette.current.isNight } }
        phone.waitForIdle()
        return seen.distinct()
    }

    @Config(qualifiers = "notnight") @Test fun theNightThatWasChosenHereCountsOnAPhoneByDay() = assertEquals(listOf(true), nights(true))
    @Config(qualifiers = "night") @Test fun theDayThatWasChosenHereCountsOnAPhoneByNight() = assertEquals(listOf(false), nights(false))
    @Config(qualifiers = "night") @Test fun whoeverChoseNothingHasTheNightOfThePhone() = assertEquals(listOf(true), nights(null))

    /** Whoever asks the phone on a page draws half a page for the day on one for the night. Two places may ask it, and they tell all others. */
    @Test fun noPageAsksThePhoneWhetherItIsNight() {
        val sources = File(System.getProperty("kovanz.main")!!, "kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.size > 5)
        assertEquals(listOf("MainActivity.kt", "Theme.kt"), sources.filter { "isSystemInDarkTheme" in it.readText() }.map { it.name }.sorted())
    }
}
