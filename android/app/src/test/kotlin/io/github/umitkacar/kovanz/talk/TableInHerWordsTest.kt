package io.github.umitkacar.kovanz.talk

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.PageCheck
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.layoutOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A table that an agent wrote stands there as one: for the eye, for the ear and for a finger. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class TableInHerWordsTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var words by mutableStateOf("")
    private val small = "| Test | State | Seconds |\n|---|:-:|--:|\n| the pairing | **green** | 7 |\n| `a \\| b` | | 12 |"

    private fun draw(text: String) {
        words = text
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.background).verticalScroll(rememberScrollState()).padding(16.dp)) { HerWords(words) }
        } } }
        phone.waitForIdle()
    }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun rows() = phone.onAllNodesWithTag("row").fetchSemanticsNodes()
    private fun heard() = rows().map { it.config[SemanticsProperties.ContentDescription].single() }
    private fun cell(words: String) = phone.onNodeWithText(words, useUnmergedTree = true)
    /** How far the table goes sideways. */
    private fun sideways(): Float {
        val range = phone.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)).fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        return phone.runOnUiThread { range.maxValue() }
    }

    @Test fun itStandsThereAsATable() {
        draw("## Result\n\n$small\n\nThat is all.")
        assertEquals("no code", 1 to 0, count("table") to count("code"))
        for (all in listOf("Test", "State", "Seconds", "the pairing", "green", "7", "a | b", "12")) phone.isWhole(all)
        phone.onNodeWithText("That is all.").assertIsDisplayed()
        fun weight(words: String) = phone.layoutOf(cell(words)).layoutInput.run { style.fontWeight to text.spanStyles.any { it.item.fontWeight == FontWeight.Bold } }
        assertEquals("the first row is bold", FontWeight.SemiBold to false, weight("Seconds"))
        assertEquals("and a word that she made bold", true, weight("green").second)
        assertEquals(false, weight("the pairing").let { it.first == FontWeight.SemiBold || it.second })
        assertEquals("it fits", 0f, sideways())
    }

    /** One stop for each row, and no column has to be counted. */
    @Test fun theEarGetsOneRowAsOneThing() {
        draw(small)
        assertEquals(listOf("Columns: Test, State, Seconds", "Test: the pairing, State: green, Seconds: 7", "Test: a | b, State: empty, Seconds: 12"), heard())
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h800dp") fun inTurkish() {
        draw("| Ad | Durum |\n|--|--|\n| İzmir | |\n| | hazır |")
        assertEquals(listOf("Sütunlar: Ad, Durum", "Ad: İzmir, Durum: boş", "Ad: boş, Durum: hazır"), heard())
    }

    @Test fun eachColumnStandsAtItsSide() {
        draw("| first head | second head | third head | fourth head |\n|---|:--|--:|:-:|\n| a | b | c | d |")
        fun left(words: String) = phone.layoutOf(cell(words)).run { getLineLeft(0) / (size.width - (getLineRight(0) - getLineLeft(0))) }
        for ((words, at) in listOf("a" to 0f, "b" to 0f, "c" to 1f, "d" to 0.5f)) assertEquals(words, at, left(words), 0.03f)
    }

    /** Neither a line too narrow, which would break a word, nor wider than its widest cell. */
    @Test fun aColumnIsAsWideAsItsWidestCell() {
        draw("| Head of them | n | Durum |\n|---|---|---|\n| **bold words here** | | `code_of_hers` |\n| ığşİĞŞ çöü | 10000 | şimdi değil, yarın |\n| x | 7 | |")
        for (column in listOf(listOf("Head of them", "bold words here", "ığşİĞŞ çöü", "x"), listOf("n", "10000", "7"), listOf("Durum", "code_of_hers", "şimdi değil, yarın"))) {
            val all = column.map { phone.layoutOf(cell(it)) }
            assertEquals(column.toString(), List(all.size) { 1 }, all.map { it.lineCount })
            val widest = all.maxOf { it.getLineRight(0) - it.getLineLeft(0) }
            for (one in all) assertEquals(column.toString(), widest, one.size.width.toFloat(), 1.5f)
        }
    }

    @Test fun aLongCellWrapsAndTheTableGoesSideways() {
        val long = List(60) { "word" }.joinToString(" ")
        draw("| one | two |\n|---|---|\n| $long | $long. |")
        val page = 368 * phone.density.density
        val width = cell(long).fetchSemanticsNode().size.width
        assertTrue("at most about 60 % of the page: $width of $page", width in (0.5f * page).toInt()..(0.6f * page).toInt())
        phone.isWhole(long, lines = 30)
        assertTrue("wider than the page", sideways() > 0.1f * page)
        fun place() = cell("two").fetchSemanticsNode().positionInRoot.x
        val before = place()
        phone.onNodeWithTag("table").performTouchInput { swipeLeft() }
        phone.waitForIdle()
        assertTrue("a finger shoves it", place() < before - 0.1f * page)
    }

    /** A short column leaves its room to a long one beside it, so nobody has to shove. */
    @Test fun aShortColumnLeavesItsRoom() {
        val long = List(60) { "word" }.joinToString(" ")
        draw("| n | what |\n|---|---|\n| 1 | $long |")
        assertEquals(0f, sideways())
        val width = cell(long).fetchSemanticsNode().size.width / (368 * phone.density.density)
        assertTrue("$width of the page", width > 0.7f)
    }

    @Test fun manyColumnsGoSideways() {
        draw((1..12).joinToString("|", "|", "|") { "column $it" } + "\n" + "|--".repeat(12) + "|\n" + (1..12).joinToString("|", "|", "|") { "value $it" })
        assertEquals(1 to 0, count("table") to count("code"))
        for (n in 1..12) phone.isWhole("value $n")
        assertTrue(sideways() > 400 * phone.density.density)
    }

    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersNothingIsCut() = fitsEverybody()
    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land") fun onItsSide() = fitsEverybody()
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-night") fun byNight() = fitsEverybody()
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-notnight") fun byDay() = fitsEverybody()

    private fun fitsEverybody() {
        val long = "A conversation about https://example.org/notes and `kovan-app serve`, with *all* of its responsibilities"
        draw("## Result\n\n| Name | What it does |\n|---|---|\n| pairing | $long |\n| **alerts** | short |")
        phone.isWhole("A conversation about https://example.org/notes and kovan-app serve, with all of its responsibilities", lines = 30)
        val check = PageCheck(phone)
        check.look("a table")
        assertEquals(emptyList<Any>(), check.wrong)
        assertTrue("something was measured", check.texts >= 6)
    }

    /** What Android gives to a reader aloud. Compose makes it only while somebody listens. */
    private fun givenToTheEar() = phone.runOnUiThread {
        val all = phone.onAllNodes(SemanticsMatcher("anything") { true }).fetchSemanticsNodes()
        val root = all.first().root as ViewRootForTest
        root.forceAccessibilityForTesting(true)
        try { all.flatMap { one -> root.view.accessibilityNodeProvider.createAccessibilityNodeInfo(one.id)?.actionList.orEmpty().mapNotNull { it.label?.toString() } } } finally { root.forceAccessibilityForTesting(false) }
    }
    private fun manyPages(count: Int) = "| page | state |\n|---|---|\n| ${(1..count).joinToString(" ") { "https://example.org/$it" }} | up |"

    @Test fun aRowOfManyAddressesDoesNotEndTheAppForTheEar() {
        draw(manyPages(31))
        assertEquals("none of them", 0, givenToTheEar().count { it.startsWith("Open") })
        assertEquals("it stays the code that it was", 0 to 1, count("table") to count("code"))
        assertEquals(listOf(Spoken.Code), SpokenText.of(manyPages(31)))
        phone.runOnIdle { words = manyPages(30) }
        phone.waitForIdle()
        assertEquals((1..30).map { "Open example.org/$it?" }, givenToTheEar().filter { it.startsWith("Open") })
    }

    /** Compose finds an action by its name, and of two that are called the same it takes the first. */
    @Test fun theEarOpensEachPageOfOneHost() {
        val pages = listOf("https://example.org/a", "https://example.org/b", "http://example.net/c", "https://example.net/c", "https://example.com")
        draw("| page | state |\n|---|---|\n| ${pages.joinToString(" ")} | up |")
        val opens = rows()[1].config[SemanticsActions.CustomActions].filter { it.label.startsWith("Open") }
        assertEquals("no two alike", 5, opens.map { it.label }.distinct().size)
        assertEquals("the host is enough where it has one page", "Open example.com?", opens.last().label)
        for ((page, open) in pages.zip(opens)) {
            phone.runOnUiThread { opens.first { it.label == open.label }.action() }
            phone.onNodeWithTag("address").assertTextEquals(page)
            phone.onNodeWithText("Cancel").performClick()
        }
    }

    @Test fun anAddressInACellAsksBeforeItOpens() {
        draw("| page | state |\n|---|---|\n| https://example.org/a | up |")
        cell("https://example.org/a").performFirstLinkClick()
        phone.onNodeWithText("Open example.org?").assertIsDisplayed()
        phone.onNodeWithTag("address").assertTextEquals("https://example.org/a")
        phone.onNodeWithText("Cancel").performClick()
        phone.onNodeWithTag("address").assertDoesNotExist()
        // Whoever hears the row has the same way.
        val opens = rows()[1].config[SemanticsActions.CustomActions].single { it.label == "Open example.org?" }
        phone.runOnUiThread { opens.action() }
        phone.onNodeWithTag("address").assertTextEquals("https://example.org/a")
    }

    @Test fun whatIsCopiedIsWhatSheWrote() {
        draw("So:\n\n$small")
        val clipboard = phone.activity.getSystemService(ClipboardManager::class.java)
        for (row in rows()) {
            clipboard.clearPrimaryClip()
            phone.runOnUiThread { row.config[SemanticsActions.CustomActions].single { it.label == "Copy" }.action() }
            assertEquals("So:\n\n$small", clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
        assertEquals(3, rows().size)
    }

    /** What is not certainly a table keeps the look that hides nothing. */
    @Test fun whatIsNoTableStaysAsSheWroteIt() {
        draw("")
        val head = "| a | b |\n|---|---|\n"
        for (text in listOf(
            "| Allow |\n|---|", "| Allow |\n|---|\n| Deny |", "| a | b |\n| c | d |", "$head| c |\n| d | e |", "$head| c | d | e |", "$head| c |", "| a | b |\n|---|\n| c | d |", "| a | b |\n|---|-x-|\n| c | d |",
            "|a".repeat(13) + "|\n" + "|-".repeat(13) + "|", head + "| c | d |\n".repeat(150).trim(),
        )) {
            words = text
            phone.waitForIdle()
            assertEquals(text.take(60), 0 to listOf(text), count("table") to phone.onAllNodesWithTag("code").fetchSemanticsNodes().single().children.map { it.config.getOrNull(SemanticsProperties.Text)!!.single().text })
        }
        words = "```\n$small\n```"
        phone.waitForIdle()
        assertEquals("code stays code", 0 to 1, count("table") to count("code"))
    }
}
