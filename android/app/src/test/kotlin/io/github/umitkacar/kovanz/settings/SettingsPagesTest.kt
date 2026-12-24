package io.github.umitkacar.kovanz.settings

import android.app.Application
import android.app.KeyguardManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.BuildConfig
import io.github.umitkacar.kovanz.alerts.AlertSwitch
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.joy.LocalSounds
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.SoundChoosing
import io.github.umitkacar.kovanz.joy.SoundStore
import io.github.umitkacar.kovanz.joy.WrittenDown
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.ConnectionCheck
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.SoftKeys
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings with the real stores. The owner answers when the test says so. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class SettingsPagesTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = SettingsStore(app)
    private val settings = Settings(store.chosen) { store.chosen = it }
    private val asked = mutableListOf<(Boolean) -> Unit>()
    private val owner = object : Owner {
        override val asksOnAPageOfItsOwn = false
        override fun ask(answer: (Boolean) -> Unit) { asked += answer }
    }
    private val speaker = WrittenDown()
    private val sounds = SoundStore(app)
    private val choosing = SoundChoosing(speaker.sounds, sounds.choice, { sounds.choice = it }, { _, _ -> })
    private val computer = PairedComputer(listOf(Address("192.0.2.7", 7443)), "ab".repeat(32), "0123456789abcdef", "desk\u202E \u200Btop", "key")
    private val opened = mutableListOf<String>()
    private val done = mutableListOf<String>()

    private fun show(mayType: Boolean = true, paired: PairedComputer? = computer, name: String? = null) = screen.setContent {
        CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }, LocalSounds provides speaker.sounds) {
            SettingsPages(paired, HiveReading(link = HiveReading.Link.LIVE), mayType, settings, owner, choosing, { done += "dance" }, AppLanguage.PHONE, { done += "$it" }, { done += "unpair" }, { done += "close" }, name = name, count = 3, computers = { back -> androidx.compose.material3.Text("the list", androidx.compose.ui.Modifier.clickable { back() }) }, check = ConnectionCheck(MainScope()) { done += "check"; null })
        }
    }
    private fun row(text: String) = screen.onNodeWithText(text).performScrollTo()

    /** A picture of this page says which package it was. */
    @Test fun theNumberOfTheVersionStandsThere() {
        show()
        val number = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        row(if (BuildConfig.COMMIT.isEmpty()) number else "$number · ${BuildConfig.COMMIT}").assertExists()
    }

    @Test fun aPageThatOpensAndAnotherChoiceClick() {
        show()
        row("Help").performClick()
        assertEquals(listOf("wings-tap"), speaker.heard())
        screen.onNodeWithContentDescription("Back").performClick()
        speaker.heard()
        row("Night").performClick()
        assertEquals(listOf("wings-tap"), speaker.heard())
        row("Night").performClick()
        assertEquals("nothing has changed", emptyList<String>(), speaker.heard())
    }

    @Test fun theDoorGoesOnlyWithItsOwner() {
        show()
        row("Ask who it is when Hive-Z opens").assertIsOff().performClick()
        row("Ask who it is when Hive-Z opens").assertIsOn().performClick()
        screen.runOnIdle { asked.last()(false) }
        row("Ask who it is when Hive-Z opens").assertIsOn()
        assertEquals("the switch and the store say the same", true, SettingsStore(app).chosen.hasDoor)
    }

    /** Whoever does not look for it is told where the way to it is that the computer has ended it. */
    @Test fun theAlertsHaveTheirPage() {
        val kept = app.getSharedPreferences("listens", android.content.Context.MODE_PRIVATE)
        kept.edit().putString(computer.key, "ended").commit()
        val alerts = AlertSwitch(computer.key, Listening(kept, SoftKeys(), Computers(app)), MainScope(), { throw NoAnswer(NoAnswer.Why.NOT_SENT) }) {}
        screen.setContent {
            SettingsPages(computer, HiveReading(link = HiveReading.Link.LIVE), true, settings, owner, choosing, {}, AppLanguage.PHONE, {}, {}, {}, alerts = alerts)
        }
        screen.waitUntil(10_000) { shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); alerts.word != null }
        row("The computer has ended the alerts for this phone. You can switch them on again.").assertExists()
        row("Alerts").performClick()
        row("Tell me when an agent needs me").assertIsOff()
    }

    /** Without a lock of the phone the door opens for everybody, and the switch says so until there is one. */
    @Test fun theSwitchSaysWhenThePhoneHasNoLock() {
        val warning = "This phone has no screen lock. Set one first: until then Hive-Z opens for anybody."
        val guard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        guard.setIsDeviceSecure(false)
        show()
        row(warning).assertExists()
        // The person goes into the phone's settings and comes back.
        screen.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        guard.setIsDeviceSecure(true)
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        screen.waitForIdle()
        screen.onNodeWithText(warning).assertDoesNotExist()
    }

    @Test fun aPhoneThatOnlyReadsHasNoDoorAndNoHelpForTyping() {
        show(mayType = false)
        screen.onNodeWithText("Ask who it is when Hive-Z opens").assertDoesNotExist()
        row("Help").performClick()
        screen.onNodeWithText("I cannot type").assertDoesNotExist()
        row("My phone is lost").performClick()
        row("Your agents keep running. Nothing of theirs is stored on the phone.").assertExists()
    }

    @Test fun thePairingIsTakenOffAfterASecondQuestion() {
        show()
        row("Connection details").performClick()
        row("192.0.2.7:7443").assertExists()
        row("Unpair this phone").performClick()
        assertEquals(emptyList<String>(), done)
        row("Unpair").performClick()
        assertEquals(listOf("unpair"), done)
    }

    /** The phone's ID stands on the page of the connection. No pairing can hold one with a sign that turns the direction. */
    @Test fun anIdWithAHiddenSignIsNoPairing() {
        assertThrows(IllegalArgumentException::class.java) { computer.copy(device = "0123456789abcde\u202E") }
        show()
        row("Connection details").performClick()
        row("0123456789abcdef").assertExists()
    }

    @Test fun thePageSaysWhichWayItIsNow() {
        screen.setContent { ConnectionPage(computer, HiveReading(link = HiveReading.Link.LIVE), {}, {}, way = Address("100.64.0.7", 7443)) }
        row("100.64.0.7:7443").assertExists()
        row("Tailscale").assertExists()
    }

    /** Also without a computer: the package is the same. Nothing is opened in the web. */
    @Test fun theLicencesLieInTheApp() {
        show(paired = null)
        row("Open source licences").performClick()
        screen.onNodeWithText("Hive-Z carries the work of others. These are their names and their terms, in their own words.").assertExists()
        screen.onNodeWithContentDescription("Back").performClick()
        row("Open source licences").assertExists()
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun theComputersLieBehindTheirCount() {
        show(name = "desk of mine")
        row("desk of mine").assertExists()
        screen.onNodeWithText("3").assertExists()
        row("Computers").performClick()
        screen.onNodeWithText("the list").performClick()
        row("Computers").assertExists()
    }

    @Test fun theCheckLiesBehindTheConnection() {
        show()
        row("Connection details").performClick()
        assertEquals("nobody asks before the person does", emptyList<String>(), done)
        row("Connection check").performClick()
        screen.waitForIdle()
        assertEquals(listOf("check"), done)
        screen.onNodeWithContentDescription("Back").performScrollTo().performClick()
        row("Unpair this phone").assertExists()
    }

    @Test fun theOtherPagesAndTheWayBack() {
        show()
        row("Music and sounds").performClick()
        row("What the bees say").performClick()
        repeat(3) { screen.onNodeWithContentDescription("Back").performScrollTo().performClick() }
        assertEquals("voices, sounds, settings, out", listOf("close"), done)
    }

    @Test fun languageAppearanceAndTheWeb() {
        show()
        row("As the phone").assertIsSelected()
        row("Türkçe").performClick()
        row("Night").performClick()
        row("Night").assertIsSelected()
        row("Privacy policy").performClick()
        assertEquals(listOf("TURKISH"), done)
        assertEquals(Appearance.NIGHT, SettingsStore(app).chosen.appearance)
        assertEquals(listOf("https://github.com/umitkacar/kovan-z-app/blob/main/docs/privacy.md"), opened)
    }

    @Test fun moreHelpOpensInTheLanguageOfTheApp() {
        show()
        row("Help").performClick()
        row("More help on the web").performClick()
        assertEquals(listOf("https://github.com/umitkacar/kovan-z-app/blob/main/docs/troubleshooting.md"), opened)
    }

    @Test @Config(qualifiers = "tr-rTR") fun moreHelpOpensInTurkish() {
        show()
        row("Yardım").performClick()
        row("Web'de daha fazla yardım").performClick()
        assertEquals(listOf("https://github.com/umitkacar/kovan-z-app/blob/main/docs/tr/troubleshooting.md"), opened)
    }

    /** On newer phones screenshots work, and a question about them would only confuse. */
    @Test fun screenshotsAreExplainedOnlyWhereTheyDoNotWork() {
        screen.setContent { HelpPage(mayType = true, {}, sdk = 31) }
        row("I cannot take a screenshot").performClick()
        row("Does my keyboard learn what I type?").assertExists()
        screen.onNodeWithText("On this version of Android", substring = true).assertExists()
    }

    @Test fun whereScreenshotsWorkNobodyAsks() {
        screen.setContent { HelpPage(mayType = true, {}, sdk = 33) }
        screen.onNodeWithText("I cannot take a screenshot").assertDoesNotExist()
    }

    /** A name is a word of the computer. */
    @Test fun nothingHiddenStandsInTheNameOfTheComputer() {
        show()
        row("desk   top").assertExists()
    }

    /** The address behind the name is all that tells it from another one of the same name. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun theCardSaysTheWholeNameOfTheComputer() {
        val name = "the computer in the small room behind the garden · 192.168.0.108:8877"
        show(name = name)
        screen.isWhole(name, lines = 99)
    }

    @Test fun withoutAComputerTheRestIsThere() {
        show(paired = null)
        screen.onNodeWithText("Connection details").assertDoesNotExist()
        row("Dance for finished work").assertIsOn()
    }
}
