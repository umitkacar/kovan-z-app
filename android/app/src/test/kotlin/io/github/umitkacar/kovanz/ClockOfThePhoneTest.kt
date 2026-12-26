package io.github.umitkacar.kovanz

import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import java.util.Calendar
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Whatever language the texts are in: the clock is the one that the person reads at the top of the glass. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "de-rDE")
class ClockOfThePhoneTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val at = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 14); set(Calendar.MINUTE, 30) }.timeInMillis
    private fun says(own: Locale? = null): String {
        phone.setContent { InTheLanguageOfTheTexts(own) { Text(timeText(at), Modifier.testTag("time")) } }
        return phone.onNodeWithTag("time").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("").replace('\u202f', ' ')
    }

    @Test fun aGermanPhone() = assertEquals("14:30", says())
    @Test @Config(qualifiers = "ja-rJP") fun aJapanesePhone() = assertEquals("14:30", says())
    /** It has the short day, and digits of its own. The digits belong to the words. */
    @Test @Config(qualifiers = "ar-rEG") fun anArabicPhone() = assertEquals("2:30 PM", says())

    @Test fun whoHasSetTheClockGetsThatOne() {
        Settings.System.putString(phone.activity.contentResolver, Settings.System.TIME_12_24, "12")
        assertEquals("2:30 PM", says())
    }

    /** Whoever changes it in the settings comes back to a page whose times are all of the new one. Until then they are all of the old one. */
    @Test fun allTimesOfAPageAreOfOneClock() {
        var isMore by mutableStateOf(false)
        phone.setContent { InTheLanguageOfTheTexts { Column { for (n in 0..if (isMore) 1 else 0) Text(timeText(at), Modifier.testTag("time")) } } }
        fun times() = phone.onAllNodesWithTag("time").fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString("").replace('\u202f', ' ') }
        assertEquals(listOf("14:30"), times())
        Settings.System.putString(phone.activity.contentResolver, Settings.System.TIME_12_24, "12")
        phone.runOnIdle { isMore = true }
        assertEquals(listOf("14:30", "14:30"), times())
        phone.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        phone.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        phone.waitForIdle()
        assertEquals(listOf("2:30 PM", "2:30 PM"), times())
    }

    /** Many a phone has a second language. For the app Android puts the one in front that the app has, and the clock stays that of the first. */
    @Suppress("DEPRECATION")
    private fun hasASecondLanguage() {
        val both = LocaleList.forLanguageTags("de-DE,en-US")
        for (one in listOf(Resources.getSystem(), phone.activity.applicationContext.resources)) one.updateConfiguration(Configuration(one.configuration).apply { setLocales(both) }, one.displayMetrics)
        assertEquals("the app has English", listOf("de", "en"), listOf(Resources.getSystem(), phone.activity.applicationContext.resources).map { it.configuration.locales[0].language })
        assertEquals("14:30", says())
    }
    @Test fun aGermanPhoneWithEnglishBehindIt() = hasASecondLanguage()
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun anOlderGermanPhoneWithEnglishBehindIt() = hasASecondLanguage()

    /** The choice of a language is none of a clock. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun whoHasChosenEnglishKeepsTheClock() = assertEquals("14:30", says(Locale.ENGLISH))

    /** From Android 13 on the system lays the choice over the whole app. */
    @Test @Config(qualifiers = "en-rUS") fun whoHasChosenTurkishKeepsTheClock() {
        @Suppress("DEPRECATION")
        phone.activity.applicationContext.resources.run { updateConfiguration(Configuration(configuration).apply { setLocale(Locale.forLanguageTag("tr")) }, displayMetrics) }
        assertEquals("ÖS 2:30", says(Locale.forLanguageTag("tr")))
    }
}
