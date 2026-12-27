package io.github.umitkacar.kovanz

import android.os.Build
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.settings.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app at a real keyboard: from page to page without a finger, in the sample hive. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp", shadows = [NoLetterWithCtrl::class])
class KeysOfThePagesTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()

    private fun key(code: Int, meta: Int = 0, onTheGlass: Boolean = false) = phone.key(phone.activity.window, code, meta, onTheGlass = onTheGlass)
    private fun ctrl(code: Int, onTheGlass: Boolean = false) = key(code, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON, onTheGlass)
    private fun escape() = key(KeyEvent.KEYCODE_ESCAPE)
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun until(tag: String) = phone.waitUntil(20_000) { phone.waitForIdle(); count(tag) == 1 }
    private fun model() = ViewModelProvider(phone.activity)[AppModel::class.java]

    @Test fun ctrlLeadsToTheThreePlacesFromEveryPage() {
        phone.waitsForTheSample()
        assertEquals("the hive first", 1, count("hive"))
        ctrl(KeyEvent.KEYCODE_2)
        assertEquals("the Inbox", 1 to 0, count("inbox") to count("hive"))
        ctrl(KeyEvent.KEYCODE_3)
        assertEquals("the settings", 0 to 0, count("inbox") to count("places"))
        phone.onNodeWithText("Settings").assertIsDisplayed()
        phone.onNodeWithText("Help").performScrollTo().performClick()
        phone.onNodeWithText("The computer does not answer").assertExists()
        ctrl(KeyEvent.KEYCODE_3)
        phone.onNodeWithText("The computer does not answer").assertDoesNotExist()
        phone.onNodeWithText("Help").assertExists("the head of the settings, from a page inside them")
        ctrl(KeyEvent.KEYCODE_1)
        assertEquals("the hive", 1, count("hive"))
        ctrl(KeyEvent.KEYCODE_2, onTheGlass = true)
        key(KeyEvent.KEYCODE_2)
        assertEquals("not without Ctrl, and not from the glass", 1, count("hive"))
    }

    /** What was begun is there again, and Escape goes back one page at a time. */
    @Test fun aNewTaskKeepsItsWordsAndEscapeGoesBack() {
        phone.waitsForTheSample()
        ctrl(KeyEvent.KEYCODE_N)
        until("writing")
        phone.onNodeWithTag("text").performTextInput("Water the beds")
        ctrl(KeyEvent.KEYCODE_1)
        assertEquals(0 to 1, count("writing") to count("hive"))
        ctrl(KeyEvent.KEYCODE_N)
        until("writing")
        phone.onNodeWithText("Water the beds").assertExists()
        escape()
        assertEquals("the list of the tasks", 0 to 1, count("writing") to count("tasks"))
        escape()
        assertEquals("the hive", 0 to 1, count("tasks") to count("hive"))
    }

    @Test fun ctrlFFindsAnAgentAndSearchesInHerTalk() {
        phone.waitsForTheSample()
        ctrl(KeyEvent.KEYCODE_F)
        assertEquals("the search of the hive", 1, count("wanted"))
        escape()
        assertEquals(0 to 1, count("wanted") to count("hive"))
        phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText("docs-writer", useUnmergedTree = true).performClick()
        phone.onNodeWithText("Talk").performClick()
        phone.waitForIdle()
        ctrl(KeyEvent.KEYCODE_F)
        until("search")
        escape()
        assertEquals("her page is still there", 0 to 1, count("search") to count("title"))
        escape()
        assertEquals("the list", 0, count("title"))
    }

    private fun becomes(width: Int, height: Int) {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h${height}dp-${if (width > height) "land" else "port"}")
        phone.activityRule.scenario.recreate()
        until("title")
    }

    /** Escape brings the hive first and leaves her with the next press. A window that was narrow for a while is as it was. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h800dp-land") fun escapeBringsTheHiveBeforeItLeavesHer() {
        phone.waitsForTheSample()
        phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText("docs-writer", useUnmergedTree = true).performClick()
        phone.onNodeWithText("Talk").performClick()
        phone.onNodeWithTag("field").performTextInput("Water the beds")
        phone.onNodeWithTag("hive-beside").performClick()
        assertEquals(0 to 1, count("left") to count("title"))
        becomes(500, 800)
        assertEquals("the page of a phone", 0, count("hive-beside"))
        phone.onNodeWithContentDescription("Back").assertExists()
        becomes(1000, 800)
        assertEquals("she is alone again", 0 to 1, count("left") to count("hive-beside"))
        phone.onNodeWithText("Water the beds").assertExists()
        escape()
        assertEquals("the hive is there, and so is she", 1 to 1, count("left") to count("title"))
        phone.onNodeWithText("Water the beds").assertExists()
        escape()
        assertEquals("the hive", 1 to 0, count("left") to count("title"))
    }

    /** The key for a place at the bottom of the hive finds that place on the glass. */
    @Test @Config(qualifiers = "en-rUS-w1000dp-h800dp-land") fun aKeyToAPlaceBringsTheHiveAndKeepsHer() {
        phone.waitsForTheSample()
        phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText("docs-writer", useUnmergedTree = true).performClick()
        phone.onNodeWithTag("hive-beside").performClick()
        ctrl(KeyEvent.KEYCODE_2)
        assertEquals("the Inbox and she", Triple(1, 1, 1), Triple(count("left"), count("inbox"), count("title")))
        phone.onNodeWithTag("hive-beside").performClick()
        ctrl(KeyEvent.KEYCODE_N)
        until("writing")
        ctrl(KeyEvent.KEYCODE_3)
        phone.waitForIdle()
        escape()
        assertEquals("the settings take the glass whole, and she is alone again after them", 0 to 1, count("left") to count("title"))
    }

    /** As by its own way back: the page for a new agent begins anew, and what happened has been looked at. */
    @Test fun whoeverGoesAwayByAKeyHasLeftThePage() {
        phone.waitsForTheSample()
        phone.onNodeWithContentDescription("New agent").performClick()
        fun chosen() = phone.onAllNodesWithTag("project").fetchSemanticsNodes().indexOfFirst { it.config[SemanticsProperties.Selected] }
        fun untilRead() = phone.waitUntil(20_000) { phone.waitForIdle(); count("project") > 1 && model().sample!!.beginning.phase == Beginning.Phase.Ready }
        untilRead()
        assertEquals(0, chosen())
        phone.onAllNodesWithTag("project")[1].performScrollTo().performClick()
        assertEquals(1, chosen())
        ctrl(KeyEvent.KEYCODE_1)
        assertEquals(0 to 1, count("beginning") to count("hive"))
        phone.onNodeWithContentDescription("New agent").performClick()
        untilRead()
        assertEquals("nothing of the last time", 0, chosen())
        ctrl(KeyEvent.KEYCODE_2)
        phone.onNodeWithTag("inbox").performScrollToNode(hasText("What happened"))
        phone.onNodeWithText("What happened").performClick()
        until("happened")
        val look = model().sample!!.looks()
        ctrl(KeyEvent.KEYCODE_1)
        assertNotSame("the next look begins behind it", look, model().sample!!.looks())
    }

    /** Her terminal takes Tab, Escape and all that has Ctrl. With Shift too the three places are reached from there. */
    @Test fun ctrlAndShiftLeadOutOfHerTerminal() {
        phone.waitsForTheSample()
        phone.onNodeWithContentDescription("List").performClick()
        phone.onNodeWithText("ios-builder", useUnmergedTree = true).performClick()
        until("terminal")
        phone.waitUntil(20_000) { phone.waitForIdle(); phone.onNodeWithContentDescription("Enter").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null }
        val shift = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        phone.beginsWithKeys(phone.activity.window)
        // The focus belongs to what lies around the glass, and that has the name.
        val picture = phone.onNodeWithContentDescription("The picture of the terminal")
        phone.goesTo(phone.activity.window, picture)
        ctrl(KeyEvent.KEYCODE_2)
        key(KeyEvent.KEYCODE_2, shift, onTheGlass = true)
        assertEquals("these are for her", 1 to true, count("terminal") to picture.isFocused)
        key(KeyEvent.KEYCODE_2, shift)
        assertEquals(0 to 1, count("terminal") to count("inbox"))
        key(KeyEvent.KEYCODE_1, shift)
        // As it was left: a list.
        assertEquals("and from every other page", 0 to true, count("inbox") to (count("agent") > 0))
    }

    /** Android makes a Back of an Escape that nobody takes, and on the first page Back leaves the app. */
    @Test fun escapeNeverLeavesTheApp() {
        phone.waitsForTheSample()
        escape()
        phone.waitUntil(20_000) { phone.waitForIdle(); model().sample == null }
        val taken = phone.runOnUiThread { phone.activity.window.decorView.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0, 0, 1, 0)) }
        assertEquals("taken, so that nobody makes something else of it", true, taken)
        escape()
        for (code in listOf(KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_F)) ctrl(code)
        assertFalse(phone.activity.isFinishing)
        assertEquals("the first page has no hive", 0, count("places") + count("tasks"))
    }

    /** The word, the key, and what is held with it. */
    private fun list(): List<Triple<String, Int, Int>> {
        val groups = mutableListOf<KeyboardShortcutGroup>()
        phone.runOnUiThread { phone.activity.onProvideKeyboardShortcuts(groups, null, 1) }
        return groups.single().items.map { Triple(it.label.toString(), it.keycode, it.modifiers) }
    }

    @Test @Config(qualifiers = "ar-rEG-ldrtl-w400dp-h1200dp") fun theListOfTheKeysIsEnglishWhereTheTextsAre() {
        phone.waitsForTheSample()
        assertEquals(listOf("Send", "New line", "Back"), list().take(3).map { it.first })
    }

    /**
     * Android asks the window, which speaks the language of the phone. The words are those of the app, and only of what can be done now.
     * Before Android 13 the app lays its language over the page itself. After that the system makes the page anew, which no test phone does.
     */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun theListOfTheKeysSpeaksTheLanguageOfTheApp() {
        phone.waitsForTheSample()
        val (shift, ctrl) = KeyEvent.META_SHIFT_ON to KeyEvent.META_CTRL_ON
        val keys = listOf(
            KeyEvent.KEYCODE_ENTER to 0, KeyEvent.KEYCODE_ENTER to shift, KeyEvent.KEYCODE_ESCAPE to 0, KeyEvent.KEYCODE_1 to ctrl, KeyEvent.KEYCODE_1 to (ctrl or shift),
            KeyEvent.KEYCODE_2 to ctrl, KeyEvent.KEYCODE_2 to (ctrl or shift), KeyEvent.KEYCODE_3 to ctrl, KeyEvent.KEYCODE_3 to (ctrl or shift), KeyEvent.KEYCODE_N to ctrl, KeyEvent.KEYCODE_F to ctrl,
        )
        fun with(vararg words: String) = words.zip(keys) { word, (key, held) -> Triple(word, key, held) }
        assertEquals(with("Send", "New line", "Back", "Hive", "Hive", "Inbox", "Inbox", "Settings", "Settings", "New task", "Search"), list())
        phone.runOnUiThread { model().choose(AppLanguage.TURKISH) }
        phone.waitUntil(20_000) { phone.waitForIdle(); list().first().first != "Send" }
        assertEquals(with("Gönder", "Yeni satır", "Geri", "Kovan", "Kovan", "Gelen", "Gelen", "Ayarlar", "Ayarlar", "Yeni iş", "Ara"), list())
        ctrl(KeyEvent.KEYCODE_2)
        assertFalse("nothing to search in the Inbox", list().any { it.first == "Ara" })
    }
}
