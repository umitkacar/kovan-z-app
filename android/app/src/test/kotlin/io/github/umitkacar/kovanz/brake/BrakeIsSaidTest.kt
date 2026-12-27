package io.github.umitkacar.kovanz.brake

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.io.File
import java.io.IOException
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How the brake ended, for the ear. The pages themselves stand in ComputerHiveTest. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class BrakeIsSaidTest {
    @get:Rule(order = 0) val disk = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private var language by mutableStateOf(Locale.ENGLISH)

    /** An old report in the words of another language is the old report. */
    @Test fun anotherLanguageIsNoNews() {
        val memory = BrakeMemory(TalkMemory(File(disk.root, "notes")))
        memory.save(Braked(System.currentTimeMillis(), listOf(Braked.One(AgentId("1.2.3", "70"), "main", "p1", "agent1", Braked.End.NOT_STOPPED)), isOver = true, isSeen = true))
        val silent = ComputerWays { throw IOException("no answer") }
        val room = BrakeRoom(silent, silent, silent, { null }, memory)
        phone.setContent { InTheLanguageOfTheTexts(language) { HiveTheme { BrakeIsSaid(room) } } }
        for (one in listOf(Locale.ENGLISH, Locale.forLanguageTag("tr"))) {
            phone.runOnIdle { language = one }
            repeat(20) {
                phone.mainClock.advanceTimeBy(100); phone.waitForIdle()
                assertEquals(one.language, null, phone.onNodeWithTag("brake-said").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
            }
        }
    }
}
