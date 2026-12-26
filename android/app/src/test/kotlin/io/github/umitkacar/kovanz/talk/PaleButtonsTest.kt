package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.layout.SubcomposeSlotReusePolicy
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.Constraints
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.LookAlikes
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A list keeps a card that has left the glass, and makes it ready again before it comes back. Its buttons begin to count while nobody
 * sees them, and then they have to look like it. What is compared are the dots on the glass: a test that asks the button hears that all is well.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class PaleButtonsTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val answering = Answering({ phone.mainClock.currentTime }, pauseMs = 1)
    /** What a lazy list does with its items, one step at a time and none of them left to chance. */
    private val slots = SubcomposeLayoutState(SubcomposeSlotReusePolicy(1))
    private var isOnTheGlass by mutableStateOf(true)

    private val card: @Composable () -> Unit = { answering.question?.let { QuestionCard(it, answering, openTerminal = {}) {} } }

    private fun draw(choices: List<Choice>) {
        answering.show(Question("a", "Run this command?", null, "swift test", isCut = false, isAltered = false, isAnswerable = true, choices, LookAlikes.NONE), AgentId("1.2.3", "70.99"))
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme {
            SubcomposeLayout(slots) { room ->
                val items = if (isOnTheGlass) subcompose("question", card).map { it.measure(Constraints(maxWidth = room.maxWidth)) } else emptyList()
                layout(room.maxWidth, room.maxHeight) { for (item in items) item.place(0, 0) }
            }
        } } }
        pass()
    }
    private fun pass() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(Answering.SETTLING_MS + 100); phone.waitForIdle() }

    private fun dots(tag: String, at: Int): List<Color> = phone.onAllNodesWithTag(tag)[at].captureToImage().toPixelMap().let { map -> List(map.width * map.height) { map[it % map.width, it / map.width] } }
    private fun Color.isLike(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue) < 0.03f

    private fun looksTheSameWhenItComesBack(vararg buttons: Pair<String, Int>) {
        val before = buttons.map { (tag, at) -> dots(tag, at) }
        phone.runOnIdle { isOnTheGlass = false }
        pass()
        for ((tag, _) in buttons) assertEquals("it has left the glass, or this shows nothing", 0, phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size)
        phone.runOnIdle { slots.precompose("question", card) }
        pass()
        phone.runOnIdle { isOnTheGlass = true }
        pass()
        val others = buttons.mapIndexed { i, (tag, at) ->
            phone.onAllNodesWithTag(tag)[at].assertIsEnabled()
            val now = dots(tag, at)
            assertEquals("$tag $at has its size", before[i].size, now.size)
            "$tag $at: ${now.indices.count { !now[it].isLike(before[i][it]) }}"
        }
        assertEquals("dots of another colour than before", buttons.map { (tag, at) -> "$tag $at: 0" }, others)
    }

    @Test fun theButtonsOfAQuestionThatComesBack() {
        draw(listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "Always allow in this session", Role.ALWAYS), Choice(3, "No", Role.DENY)))
        looksTheSameWhenItComesBack("allow" to 0, "deny" to 0, "there" to 0, "always" to 0)
    }

    @Test fun theAnswersOfAQuestionThatComesBack() {
        draw(listOf(Choice(1, "The small one", Role.OTHER), Choice(2, "The large one", Role.OTHER), Choice(3, "Neither", Role.DENY)))
        looksTheSameWhenItComesBack("choice" to 0, "choice" to 1, "choice" to 2)
    }
}
