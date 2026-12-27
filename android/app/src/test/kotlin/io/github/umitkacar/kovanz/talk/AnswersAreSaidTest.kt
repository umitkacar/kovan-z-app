package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One voice for the answers to several agents, as at the head of the hive. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class AnswersAreSaidTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private fun one(hash: String, process: String) = Answering({ phone.mainClock.currentTime }, pauseMs = 1).also {
        it.show(Question(hash, "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY))), AgentId("1.2.3", process))
    }
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun said() = phone.onNodeWithTag("answered").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    @Test fun theEndOfOneWordDoesNotTakeAwayTheNext() {
        val (ada, eve) = one("a", "70.1") to one("b", "70.2")
        phone.mainClock.autoAdvance = false
        phone.setContent { HiveTheme { AnswersAreSaid(listOf(ada, eve), null) } }
        pass(700)
        phone.runOnIdle { MainScope().launch { ada.answer(1, "a") { _, _, _, _, _ -> AnswerResult.SENT } } }
        pass(3_000)
        assertEquals(listOf("Allowed"), said())
        phone.runOnIdle { MainScope().launch { eve.answer(2, "b") { _, _, _, _, _ -> AnswerResult.SENT } } }
        pass(2_000)
        assertEquals(listOf("Denied"), said())
        pass(2_500)
        assertEquals("the time of the first one is over", listOf("Denied"), said())
        pass(3_000)
        assertEquals(emptyList<String>(), said())
    }
}
