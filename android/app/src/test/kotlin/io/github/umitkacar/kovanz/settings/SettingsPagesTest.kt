package io.github.umitkacar.kovanz.settings

import android.app.ActivityManager
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.BuildConfig
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.alerts.AlertSwitch
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.alerts.Notices
import io.github.umitkacar.kovanz.breaksNoWord
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.goesAndComesBack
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
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.LocalSentences
import io.github.umitkacar.kovanz.talk.OwnSentences
import java.io.File
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    private val sentences = OwnSentences(File(app.noBackupFilesDir, "sentences.json"))
    private val opened = mutableListOf<String>()
    private val done = mutableListOf<String>()

    private fun show(mayType: Boolean = true, paired: PairedComputer? = computer, name: String? = null, reading: HiveReading = HiveReading(link = HiveReading.Link.LIVE)) = screen.setContent {
        CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }, LocalSounds provides speaker.sounds, LocalSentences provides sentences) {
            SettingsPages(paired, reading, mayType, settings, owner, choosing, { done += "dance" }, AppLanguage.PHONE, { done += "$it" }, { done += "unpair" }, { done += "close" }, name = name, count = 3, computers = { back -> androidx.compose.material3.Text("the list", androidx.compose.ui.Modifier.clickable { back() }) }, check = ConnectionCheck(MainScope()) { done += "check"; null })
        }
    }
    private fun row(text: String) = screen.onNodeWithText(text).performScrollTo()

    /** A picture of this page says which package it was. */
    @Test fun theNumberOfTheVersionStandsThere() {
        show()
        val number = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        row(if (BuildConfig.COMMIT.isEmpty()) number else "$number · ${BuildConfig.COMMIT}").assertExists()
    }

    @Test fun theQuestionAboutTheSentencesGoesWithThePerson() {
        show()
        screen.runOnIdle { sentences.keep("Yes, go on") }
        row("Remove all").performClick()
        screen.onNodeWithText("Remove all your sentences?").assertExists()
        screen.activityRule.scenario.goesAndComesBack()
        screen.onNodeWithText("Remove all your sentences?").assertDoesNotExist()
        assertEquals(1, sentences.all.size)
    }

    @Test fun thePhoneSaysThatItKeepsSentencesAndTakesThemOff() {
        show()
        screen.onNodeWithText("Your sentences").assertDoesNotExist()
        screen.runOnIdle { sentences.keep("Yes, go on"); sentences.keep("How far are you?") }
        row("Your sentences").assertTextEquals("Your sentences", "2")
        row("They stay on this phone, also when you unpair a computer. They go into no backup.").assertExists()
        row("Remove all").performClick()
        screen.onNodeWithText("Remove all your sentences?").assertExists()
        screen.onNodeWithText("Cancel").performClick()
        assertEquals("a no changes nothing", 2, sentences.all.size)
        row("Remove all").performClick()
        // Its moment begins when it stands there.
        screen.onNodeWithText("Remove all your sentences?").assertExists()
        screen.mainClock.advanceTimeBy(Answering.SETTLING_MS + 100)
        screen.onAllNodesWithText("Remove all").filterToOne(hasAnyAncestor(isDialog())).performClick()
        screen.waitForIdle()
        assertEquals(emptyList<String>(), sentences.all)
        screen.onNodeWithText("Your sentences").assertDoesNotExist()
        screen.onNodeWithTag("sentence-note").assertTextEquals("Removed")
        row("Help").performClick()
        screen.waitForIdle()
        assertNull("no other page says it again", sentences.said)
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

    /** "On" alone would promise what cannot come. The first thing that holds it up stands below it, in the words and the order of the page behind it. */
    @Test fun belowTheRowStandsWhatHoldsTheAlertsUp() {
        val sentences = listOf(R.string.alerts_not_allowed, R.string.alerts_are_restricted, R.string.alerts_channel_is_off)
        val kept = app.getSharedPreferences("listens", android.content.Context.MODE_PRIVATE)
        kept.edit().putString(computer.key, "on").commit()
        val notices = app.getSystemService(NotificationManager::class.java)
        val phone = shadowOf(app.getSystemService(ActivityManager::class.java))
        Notices(app)
        fun alertsMay(importance: Int) { notices.getNotificationChannel(Notices.WAITS).importance = importance }
        val alerts = AlertSwitch(computer.key, Listening(kept, SoftKeys(), Computers(app)), MainScope(), { throw NoAnswer(NoAnswer.Why.NOT_SENT) }) {}
        fun says(value: String, sentence: Int?) = screen.waitUntil(10_000) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            screen.onAllNodes(hasText("Alerts") and hasText(value)).fetchSemanticsNodes().isNotEmpty() &&
                sentences.filter { screen.onAllNodes(hasText(app.getString(it))).fetchSemanticsNodes().isNotEmpty() } == listOfNotNull(sentence)
        }
        /** The person goes into the phone's settings and comes back. */
        fun after(change: () -> Unit) { screen.activityRule.scenario.moveToState(Lifecycle.State.STARTED); change(); screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED) }
        shadowOf(notices).setNotificationsEnabled(false)
        phone.setBackgroundRestricted(true)
        alertsMay(NotificationManager.IMPORTANCE_NONE)
        screen.setContent {
            SettingsPages(computer, HiveReading(link = HiveReading.Link.LIVE), true, settings, owner, choosing, {}, AppLanguage.PHONE, {}, {}, {}, alerts = alerts)
        }
        says("On", R.string.alerts_not_allowed)
        after { shadowOf(notices).setNotificationsEnabled(true) }
        says("On", R.string.alerts_are_restricted)
        after { phone.setBackgroundRestricted(false) }
        says("On", R.string.alerts_channel_is_off)
        after { alertsMay(NotificationManager.IMPORTANCE_HIGH) }
        says("On", null)
        // Whoever wants none has nothing that is held up.
        after { phone.setBackgroundRestricted(true); kept.edit().clear().commit() }
        says("Off", null)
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
        row("Your agents keep running. What they write is not stored on the phone.").assertExists()
    }

    /** In the sample one writes to the agents and speaks to them. A door belongs to a computer. */
    @Test fun theSampleHasNoDoorAndTheWholeHelp() {
        show(mayType = false, paired = null)
        screen.onNodeWithText("Ask who it is when Hive-Z opens").assertDoesNotExist()
        row("Help").performClick()
        for (question in listOf("I cannot type", "Can I speak instead of typing?", "The letters are too small or cut off", "Does my keyboard learn what I type?")) row(question).assertExists()
    }

    @Test fun thePairingIsTakenOffAfterASecondQuestion() {
        show()
        row("Connection details").performClick()
        row("192.0.2.7:7443").assertExists()
        row("Unpair this phone").performClick()
        assertEquals(emptyList<String>(), done)
        screen.mainClock.advanceTimeBy(700)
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

    /** A sign is found sooner than a sentence. Without a word: the question beside it says it all. */
    @Test fun aSignStandsBeforeEachQuestion() {
        screen.setContent { HelpPage(mayType = true, {}, sdk = 31) }
        assertEquals(11, screen.onAllNodesWithTag("sign", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("no two are alike", HelpTopic.entries.size, HelpTopic.entries.map { it.sign }.toSet().size)
    }

    /** Two fingers do nothing in a talk, and a phone that gave no answer is no phone without a recognizer. */
    @Test fun helpNamesThePlaceAndEveryReason() {
        screen.setContent { HelpPage(mayType = true, {}, sdk = 33) }
        row("The letters are too small or cut off").performClick()
        screen.onNodeWithText("In the terminal, spread two fingers", substring = true).assertExists()
        screen.onNodeWithText("Everywhere else the letters", substring = true).assertExists()
        row("Can I speak instead of typing?").performClick()
        screen.onNodeWithText("Or the phone has not answered: then try again later.", substring = true).assertExists()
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

    /** The smallest phone, in the language with the longer words. */
    @Test @Config(qualifiers = "tr-rTR-w320dp-h1200dp", fontScale = 2f) fun inTheLargestLettersTheCardBreaksNoWord() {
        show()
        screen.breaksNoWord(app.getString(R.string.reads_and_types))
    }

    private fun pane(id: String, refusal: Refusal.Why?) = Pane(id, "ada", "claude", Pane.State.IDLE, null, false, Reach(AgentId("1.2.$id", "7"), true, refusal, false, null, emptyList()))
    private fun hive(vararg panes: Pane) = HiveReading(listOf(Session("a", "a", panes.toList())), HiveReading.Link.LIVE)

    /** The phone may write, and the owner of the computer lets nobody. So the card does not promise it. */
    @Test fun whereTheOwnerLetsNobodyTypeTheCardSaysSo() {
        show(reading = hive(pane("1", Refusal.Why.MANAGED), pane("2", Refusal.Why.MANAGED), Pane("3", "sh", null, Pane.State.IDLE, null, false, null)))
        row("This computer only lets you look. Its owner decides that.").assertExists()
        screen.onNodeWithText(app.getString(R.string.reads_and_types)).assertDoesNotExist()
    }

    /** One of them can be written to, or nobody is there of whom the computer could say it. */
    @Test fun oneThatCanBeWrittenToIsEnoughForTheCard() {
        var reading by mutableStateOf(hive(pane("1", Refusal.Why.MANAGED), pane("2", null)))
        screen.setContent { SettingsPages(computer, reading, true, settings, owner, choosing, {}, AppLanguage.PHONE, {}, {}, {}) }
        for ((name, one) in listOf("one of two" to reading, "each for another reason" to hive(pane("1", Refusal.Why.WORKING)), "nobody" to HiveReading(link = HiveReading.Link.LIVE))) {
            reading = one
            screen.waitForIdle()
            assertEquals(name, 1 to 0, screen.onAllNodesWithText(app.getString(R.string.reads_and_types)).fetchSemanticsNodes().size to screen.onAllNodesWithText(app.getString(R.string.this_computer_only_lets_you_look)).fetchSemanticsNodes().size)
        }
    }

    @Test fun withoutAComputerTheRestIsThere() {
        show(paired = null)
        screen.onNodeWithText("Connection details").assertDoesNotExist()
        row("Dance for finished work").assertIsOn()
    }
}
