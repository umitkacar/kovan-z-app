package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.keyboard
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A phone that is turned makes its page anew. The words outlive it in the room, and whoever was writing writes on. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w411dp-h891dp-port-xhdpi")
class TurnedWhileWritingTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val turns by lazy { StateRestorationTester(phone) }
    private val her = AgentId("1.2.3", "70.99")
    private val pane = Pane("%1", "ada", "claude", Pane.State.IDLE, null, false, Reach(her, true, null, false, null, emptyList()))
    private val talk = object : TalkWay {
        override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage("r", "c", listOf(TalkItem("i1", 0, TalkItem.Who.AGENT, "Ready.", false, null, null)), false, null))
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = SayResult.Sent
        override suspend fun sayNow(text: String, agent: AgentId, id: UUID, files: List<UUID>, tap: Tap): SayResult = SayResult.Sent
        override suspend fun dropSaid(id: UUID) = DropResult.UNKNOWN
    }
    private val room by lazy { TalkRoom(her, talk, TalkMemory(File(place.root, "talk")), { 5_000L }, null) }
    private val field get() = phone.onNodeWithTag("field")

    @Before fun draw() {
        turns.setContent { InTheLanguageOfTheTexts { HiveTheme {
            TalkScreen("ada", pane, pane, room, Answering(), { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}, openTerminal = {}, search = {}, terminal = TerminalSide(false, {}, {})) {}
        } } }
        phone.waitForIdle()
        field.performTextInput("one two")
    }
    private fun turn() { turns.emulateSavedInstanceStateRestore(); phone.waitForIdle() }

    @Test fun whoeverWasWritingWritesOnWhereTheCursorStood() {
        phone.keyboard()
        field.performTextInputSelection(TextRange(3))
        turn()
        field.assertIsFocused()
        field.performTextInput(" more")
        phone.waitForIdle()
        assertEquals("one more two", room.draft)
        // Once is not enough: back upright it is the same. The focus has opened the keyboard again, which this one does not do by itself.
        phone.keyboard()
        turn()
        field.assertIsFocused()
        field.performTextInput(" and")
        phone.waitForIdle()
        assertEquals("one more and two", room.draft)
    }

    /** The cursor may still stand in the field, but the keyboard would take half of what they read. */
    @Test fun whoeverHadClosedTheKeyboardReadsOn() {
        phone.keyboard()
        phone.keyboard(0)
        field.assertIsFocused()
        turn()
        field.assertIsNotFocused()
        assertEquals("one two", room.draft)
    }
}
