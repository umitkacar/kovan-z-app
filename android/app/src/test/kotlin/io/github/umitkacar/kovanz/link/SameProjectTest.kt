package io.github.umitkacar.kovanz.link

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a person reads when a project of theirs is open on another computer as well. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class SameProjectTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val mine = ProjectWord("g".repeat(22), "main", true)
    private var found by mutableStateOf(emptyList<Pair<String, SameProject>>())
    private var onlyUrgent by mutableStateOf(false)
    private var language by mutableStateOf<Locale?>(null)
    private fun show(where: (ProjectWord?) -> List<Pair<String, SameProject>> = { if (it == mine) found else emptyList() }) = screen.setContent {
        InTheLanguageOfTheTexts(language) { HiveTheme { CompositionLocalProvider(LocalSameProject provides where) { Column(Modifier.testTag("page")) { SameProjectLines(mine, onlyUrgent = onlyUrgent) } } } }
    }
    private fun words(): List<String> { screen.waitForIdle(); return screen.onAllNodesWithTag("elsewhere").fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString { it.text } } }

    @Test fun eachOfTheFourIsSaidInItsWords() {
        show()
        assertEquals("nothing is said, also not that there is none", emptyList<String>(), words())
        assertEquals(0.dp, screen.onNodeWithTag("page").getUnclippedBoundsInRoot().height)
        found = listOf("studio" to SameProject("a", "main", true, true), "attic" to SameProject("b", "main", true, false), "barn" to SameProject("c", "bees", false, false), "shed" to SameProject("d", null, false, false))
        val all = listOf(
            "The same project and the same branch are open on studio. Both have changes that are not committed.", "The same project and the same branch are open on attic.",
            "The same project is open on barn, branch bees.", "The same project is open on shed.",
        )
        assertEquals(all, words())
        onlyUrgent = true
        assertEquals("where there is little room", all.take(1), words())
        found = found.drop(1)
        assertEquals(emptyList<String>(), words())
        onlyUrgent = false
        language = Locale("tr")
        assertEquals(listOf("Aynı proje ve aynı dal attic bilgisayarında da açık.", "Aynı proje barn bilgisayarında da açık, dal: bees.", "Aynı proje shed bilgisayarında da açık."), words())
    }

    /** Seven others are the most, and letters can be twice as large. What the page is about keeps its place, and each line can be read. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun manyOfThemLeaveThePageItsPlace() {
        found = (1..7).map { "computer $it" to SameProject("$it", "main", true, true) }
        show()
        assertEquals(7, words().size)
        assertTrue(screen.onNodeWithTag("page").getUnclippedBoundsInRoot().height <= 120.dp)
        screen.onAllNodesWithTag("elsewhere")[6].performScrollTo().assertIsDisplayed()
    }

    /** Nobody answers any more, so nothing else changes on the page. The line has to go all the same. */
    @Test fun anOldWordLeavesThePageByItself() {
        var now = 0L
        var answers = true
        val her = Reach(null, false, null, false, null, emptyList(), project = mine)
        val others = OtherComputers({ now }) {
            object : OtherComputers.Line {
                override suspend fun look() = if (answers) Computer.Look(listOf(Session("s", "s", listOf(Pane("%0", "her", "claude", Pane.State.IDLE, null, false, her)))), null) else throw NoAnswer(NoAnswer.Why.LINE)
                override fun close() = Unit
            }
        }
        val studio = PairedComputer(listOf(Address("192.168.0.2", 8765)), "%064x".format(2), "0123456789abcdef", "studio", "key")
        fun look() = runBlocking { others.look(listOf(studio)) }
        show { project -> others.same(project).map { "studio" to it } }
        assertEquals(0, words().size)
        look()
        assertEquals("it comes by itself too", 1, words().size)
        answers = false
        look()
        assertEquals(1, words().size)
        now += OtherComputers.FRESH_MS + 1
        look()
        assertEquals(0, words().size)
    }
}
