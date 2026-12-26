package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.PageCheck
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.sentence
import io.github.umitkacar.kovanz.link.sentenceMeanwhile
import io.github.umitkacar.kovanz.link.withCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The words for a phone that cannot sign are long. Each is whole and can be read, by day and by night, and in the largest letters. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnsignedLookTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val her = AgentId("1.2.3", "70.99")
    private val question = Question("a", "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY)))
    private var shown by mutableStateOf<Pair<String, @Composable () -> Unit>?>(null)

    /** Behind an answer that did not leave the phone. */
    private fun asked(why: NoSignature.Why): Answering {
        var nowMs = 0L
        val answering = Answering({ nowMs }, pauseMs = 1).also { it.show(question, her) }
        nowMs = Answering.SETTLING_MS
        runBlocking { try { answering.answer(1, "a", ComputerWays { throw NoSignature(why) }) } catch (_: NoSignature) {} }
        assertEquals(Answering.Phase.Unsigned(why), answering.phase)
        return answering
    }
    private fun stopped(why: NoSignature.Why): Stopping {
        var nowMs = 0L
        val stopping = Stopping({ nowMs }, pauseMs = 1).also { it.show("t1") }
        nowMs = Answering.SETTLING_MS
        assertTrue(runBlocking { stopping.stop(her, ComputerWays { throw NoSignature(why) }) })
        return stopping
    }

    private fun walk() {
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme(isSystemInDarkTheme()) {
                Box(Modifier.fillMaxSize().background(LocalPalette.current.background).padding(16.dp)) { shown?.let { (name, content) -> key(name) { content() } } }
            } }
        }
        val check = PageCheck(phone)
        fun page(name: String, words: Int, content: @Composable () -> Unit) {
            phone.runOnUiThread { shown = name to content }
            phone.waitForIdle()
            phone.isWhole(withCode(phone.activity.getString(words)).text, lines = 30)
            check.look(name, isPage = false)
        }
        for (why in NoSignature.Why.entries - NoSignature.Why.AWAY) {
            page("a message, $why", why.sentenceMeanwhile!!) { Outgoing(TalkMemory.Outgoing("Good morning"), TalkRoom.Fate.Waiting(Refusal.Why.UNKNOWN), false, null, null, {}, {}, hasNoLine = true, noSignature = why) }
            val stopping = stopped(why)
            page("a stop, $why", why.sentence!!) { StopWords(stopping) {} }
            val answering = asked(why)
            page("a question, $why", why.sentence!!) { QuestionCard(question, answering, openTerminal = {}) {} }
        }
        assertEquals("", check.wrong.joinToString("\n"))
        assertTrue("something was measured", check.texts >= 20)
    }

    @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi") fun byDay() = walk()
    @Test @Config(qualifiers = "tr-rTR-w360dp-h800dp-night-xhdpi") fun byNightInTurkish() = walk()
    @Test @Config(qualifiers = "en-rUS-w360dp-h1600dp-night-xhdpi", fontScale = 2f) fun withTheLargestLettersByNight() = walk()
    @Test @Config(qualifiers = "tr-rTR-w360dp-h1600dp-notnight-xhdpi", fontScale = 2f) fun withTheLargestLettersInTurkish() = walk()
}
