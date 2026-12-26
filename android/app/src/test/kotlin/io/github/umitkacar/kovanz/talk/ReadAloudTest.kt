package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The button under her words, and everything that makes the voice silent. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS")
class ReadAloudTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val told = mutableListOf<String>()
    private val quiet = mutableListOf<Boolean>()
    private var all = listOf(SpeechVoice("tr", "tr", false, true, 300), SpeechVoice("en", "en", false, true, 300))
    private val mouth = object : Mouth {
        override fun voices(told: (List<SpeechVoice>) -> Unit) = told(all)
        override fun say(pieces: List<String>, voice: SpeechVoice, ended: () -> Unit) = true.also { told += pieces }
        override fun beSilent() { told += "silent" }
        override fun close() { told += "closed" }
    }
    private var asks by mutableStateOf(false)
    private var isThere by mutableStateOf(true)

    private fun show(text: String = "Şimdi hazır:\n```\nx\n```") = screen.setContent {
        if (isThere) {
            val voice = rememberTalkVoice(asks, { quiet += it }) { mouth }
            Column { ReadAloudButton(voice, "7", text, asks); ReadingNote(voice) }
        }
    }
    private fun press(words: String) { screen.onAllNodesWithText(words).onFirst().performClick(); screen.waitForIdle() }

    /** On an English phone, too, a Turkish voice says Turkish words. */
    @Test fun theVoiceOfTheAnswerSpeaksItsLanguage() {
        show()
        press("Read aloud")
        assertEquals(listOf("Şimdi hazır:", "Kod ekranda."), told)
        press("Stop reading")
        assertEquals("silent", told.last())
        screen.onNodeWithText("Stop reading").assertDoesNotExist()
    }

    /** What stands there as a table is called one. Lines that are none are the code that is seen. */
    @Test fun aTableIsCalledATable() {
        val table = "| Ad | Durum |\n|---|---|\n| test | hazır |"
        show("Şimdi hazır:\n$table\n\n```\nx\n```\n```\ny\n```\nThe end\n| a |\n| b |")
        press("Read aloud")
        assertEquals(listOf("Şimdi hazır:", "Tablo ekranda.", "Kod ekranda.", "The end", "Kod ekranda."), told)
    }

    @Test fun anEnglishAnswerSaysItInEnglish() {
        show("This is the list:\n| a | b |\n|---|---|\n| c | d |")
        press("Read aloud")
        assertEquals(listOf("This is the list:", "The table is on the screen."), told)
    }

    @Test fun aQuestionMakesHerSilentAndNothingBeginsWhileItWaits() {
        show()
        press("Read aloud")
        screen.runOnIdle { asks = true }
        screen.waitForIdle()
        assertEquals("silent", told.last())
        told.clear()
        press("Read aloud")
        assertEquals(emptyList<String>(), told)
    }

    @Test fun whoLeavesTheAppTakesNoVoiceAlong() {
        show()
        press("Read aloud")
        screen.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("silent", told.last())
        assertEquals(false, quiet.last())
    }

    /** The app is still seen, but something else lies over it: another app, or a question of the phone. */
    @Test fun whatLiesOverTheAppEndsTheReading() {
        show()
        press("Read aloud")
        screen.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertEquals("silent", told.last())
        assertEquals(false, quiet.last())
        screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals("nothing begins again by itself", "silent", told.last())
    }

    @Test fun thePageThatGoesEndsTheReading() {
        show()
        press("Read aloud")
        screen.runOnIdle { isThere = false }
        screen.waitForIdle()
        assertEquals(listOf("silent", "closed"), told.takeLast(2))
    }

    @Test fun withoutAVoiceOfThePhoneItSaysSo() {
        all = listOf(SpeechVoice("tr-net", "tr", true, true, 500))
        show()
        press("Read aloud")
        screen.onNodeWithText("This phone has no voice for this language", substring = true).assertExists()
        assertEquals(emptyList<String>(), told)
    }
}
