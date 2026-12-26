package io.github.umitkacar.kovanz.talk

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.goesTo
import io.github.umitkacar.kovanz.key
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A file of hers that is open, for whoever does not see it or has no two fingers for it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class GivenPageTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()

    @Test fun aPictureHasANameAndGrowsWithoutTwoFingers() {
        val bytes = ByteArrayOutputStream().also { Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val file = GivenFile("9d3c1f0a7b5e4d2c8a6f1e0b3c5d7f92", "plan.png", FileKind.PNG, bytes.size.toLong(), "0".repeat(64), 1)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { GivenPage(GivenShelf.Shown(file, bytes)) {} } } }
        phone.waitUntil(10_000) { phone.onAllNodesWithTag("leaf").fetchSemanticsNodes().isNotEmpty() }
        fun leaf() = phone.onNodeWithTag("leaf").fetchSemanticsNode()
        fun does(what: String) {
            val one = leaf().config[SemanticsActions.CustomActions].single { it.label == what }
            phone.runOnUiThread { assertTrue(one.action()) }
            phone.waitForIdle()
        }
        assertEquals(listOf("plan.png"), leaf().config[SemanticsProperties.ContentDescription])
        val before = leaf().size.width
        does("Larger")
        assertEquals(1.5f, leaf().size.width / before.toFloat(), 0.01f)
        does("Smaller")
        does("Smaller")
        assertEquals("never smaller than the glass", before, leaf().size.width)
    }

    /** Pages as [PdfPages] gives them. What the phone itself reads out of a PDF: GivenOnPhoneTest. */
    private class Pages(private vararg val said: String?) : GivenInside.Leaves(said.size, isPicture = false) {
        val asked = mutableListOf<Int>()
        override suspend fun draw(page: Int, width: Int): Bitmap = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        override suspend fun words(page: Int): String? { asked += page; return said[page] }

        override var reading = GivenInside.Reading.HERE
        /** Where an address stands, as parts of each page. */
        val links = mutableMapOf<Rect, String>()
        /** A line of words, and what they are. */
        var line = Rect(0.1f, 0.4f, 0.9f, 0.6f) to "make test\nmake run"
        val wishes = mutableListOf<MarkingWish>()
        /** The reader takes its time until this has come. */
        var isSlow: CompletableDeferred<Unit>? = null
        var isLate: CompletableDeferred<Unit>? = null
        override suspend fun address(page: Int, at: Offset, reach: Float): WebAddress? {
            isLate?.await()
            return links.map { (spot, text) -> LinkOnAPage(text, listOf(spot)) }.asSequence().under(at, reach)?.let { WebAddress.of(it.text) }
        }
        override suspend fun addresses(page: Int) = links.values.mapNotNull(WebAddress::of)
        override suspend fun mark(wish: MarkingWish): Marking? {
            wishes += wish
            isSlow?.await()
            return if (reading == GivenInside.Reading.HERE && line.first.contains(wish.from)) Marking(wish.page, line.second, listOf(line.first)) else null
        }
    }
    private fun shows(pages: Pages) { phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Leaves(pages, "plan.pdf") } } }; phone.waitForIdle() }

    @Test fun whoHearsTheScreenHearsWhatStandsOnAPage() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        shows(Pages("Good morning\nto everybody", null))
        assertEquals(listOf("Page 1 of 2", "Page 2 of 2"), phone.onAllNodesWithTag("leaf").fetchSemanticsNodes().map { it.config[SemanticsProperties.ContentDescription].single() })
        val said = phone.onAllNodesWithTag("said").fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
        assertEquals("a page that cannot be read has its name only", listOf("Good morning\nto everybody"), said)
    }

    @Test fun nobodyListensAndNothingIsRead() {
        val pages = Pages("Good morning")
        shows(pages)
        assertEquals(emptyList<Int>(), pages.asked)
        assertTrue(phone.onAllNodesWithTag("said").fetchSemanticsNodes().isEmpty())
    }

    /** At this part of the first page. The tap counts once no second one has come. */
    private fun touches(x: Float, y: Float, how: TouchInjectionScope.(Offset) -> Unit = { click(it) }) {
        val leaf = phone.onAllNodesWithTag("leaf").onFirst().fetchSemanticsNode()
        val glass = phone.onNodeWithTag("leaves").fetchSemanticsNode()
        val at = leaf.positionInRoot - glass.positionInRoot + Offset(leaf.size.width * x, leaf.size.height * y)
        phone.onNodeWithTag("leaves").performTouchInput { how(at) }
        phone.mainClock.advanceTimeBy(1_000)
        phone.waitForIdle()
    }
    private fun isThere(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun isSaid(words: String) = phone.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun aTapOnAnAddressAsksBeforeItOpens() {
        shows(Pages(null).apply { links[Rect(0.1f, 0.1f, 0.4f, 0.2f)] = "https://one.example/plan" })
        touches(0.8f, 0.8f)
        assertFalse("beside it nothing is asked", isThere("address"))
        touches(0.2f, 0.15f)
        phone.onNodeWithTag("address").assertTextEquals("https://one.example/plan")
        assertNull("and nothing is opened yet", shadowOf(phone.activity).nextStartedActivity)
    }

    @Test fun aDoubleTapOnAnAddressEnlargesAndAsksNothing() {
        shows(Pages(null).apply { links[Rect(0f, 0f, 1f, 1f)] = "https://one.example/" })
        val before = phone.onNodeWithTag("leaf").fetchSemanticsNode().size.width
        touches(0.5f, 0.5f) { doubleClick(it) }
        assertEquals(2.5f, phone.onNodeWithTag("leaf").fetchSemanticsNode().size.width / before.toFloat(), 0.01f)
        assertFalse(isThere("address"))
    }

    /** The same finger covers a smaller part of a page that is near. */
    @Test fun aFingerIsAsBroadOnANearPage() {
        shows(Pages(null).apply { links[Rect(0.1f, 0.2f, 0.4f, 0.24f)] = "https://one.example/"; links[Rect(0.1f, 0.3f, 0.4f, 0.34f)] = "https://two.example/" })
        touches(0f, 0f) { doubleClick(it + Offset(2f, 2f)) }
        touches(0.2f, 0.29f)
        phone.onNodeWithTag("address").assertTextEquals("https://two.example/")
        phone.onNodeWithText("Cancel").performClick()
        for (y in listOf(0.37f, 0.6f)) {
            touches(0.2f, y)
            assertFalse("far from both, at $y", isThere("address"))
        }
    }

    @Test fun aFingerThatStaysMarksAndOneSeesWhatIsCopied() {
        val pages = Pages(null)
        shows(pages)
        touches(0.5f, 0.5f) { longClick(it) }
        assertTrue(pages.wishes.single().isOneWord && isThere("marked"))
        phone.onNodeWithTag("to-copy").assertTextEquals("make test ↵ make run")
        assertTrue(isSaid("2 lines, 18 characters"))
        phone.onNodeWithTag("copy").performClick()
        val clipboard = phone.activity.getSystemService(ClipboardManager::class.java)
        assertEquals("make test\nmake run", clipboard.primaryClip?.getItemAt(0)?.text)
        touches(0.5f, 0.9f)
        assertFalse("a tap ends it", isThere("marked") || isThere("copies"))
    }

    @Test fun anEndIsMovedWithItsDrop() {
        val pages = Pages(null)
        shows(pages)
        touches(0.5f, 0.5f) { longClick(it) }
        phone.onNodeWithTag("drop-last").performTouchInput { down(center); moveBy(Offset(-60f, 0f)); moveBy(Offset(-60f, 0f)); up() }
        phone.waitForIdle()
        val wish = pages.wishes.last()
        assertEquals("the other end stays", 0.1f, wish.from.x, 0.001f)
        assertTrue("${wish.to}", wish.to.x < 0.9f && wish.to.x > 0.3f)
        assertTrue("and it is still marked", isThere("marked"))
    }

    @Test fun whereNoWordStandsThatIsSaid() {
        shows(Pages(null))
        touches(0.5f, 0.9f) { longClick(it) }
        assertTrue(isSaid("There are no words here"))
        touches(0.5f, 0.9f)
        assertFalse(isThere("instead"))
    }

    /** The person has gone on by then, and a question would come out of nowhere. */
    @Test fun anAddressThatComesTooLateAsksNothing() {
        val pages = Pages(null).apply { links[Rect(0f, 0f, 1f, 1f)] = "https://one.example/"; isLate = CompletableDeferred() }
        shows(pages)
        touches(0.5f, 0.5f)
        phone.mainClock.advanceTimeBy(3_000)
        phone.runOnIdle { pages.isLate!!.complete(Unit) }
        phone.waitForIdle()
        assertFalse(isThere("address"))
        touches(0.5f, 0.5f)
        assertTrue("the next tap asks", isThere("address"))
    }

    /** The plate shows a part, the clipboard gets all of it. */
    @Test fun allThatIsMarkedIsCopied() {
        val text = (0..199).joinToString("\n") { "line $it" }
        shows(Pages(null).apply { line = line.first to text })
        touches(0.5f, 0.5f) { longClick(it) }
        phone.onNodeWithTag("copy").performClick()
        assertEquals(text, phone.activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text)
    }

    @Test fun aLateAnswerTakesTheNextWishNotAway() {
        val pages = Pages(null).apply { isSlow = CompletableDeferred() }
        shows(pages)
        touches(0.5f, 0.9f) { longClick(it) }
        touches(0.5f, 0.5f) { longClick(it) }
        assertEquals("the first is still being looked for", 1, pages.wishes.size)
        phone.runOnIdle { pages.isSlow!!.complete(Unit) }
        phone.waitForIdle()
        assertTrue("the word that is held now", isThere("marked"))
        assertFalse(isThere("instead"))
    }

    @Test fun aReaderThatEndsUnderAMovingDropIsNotSilent() {
        val pages = Pages(null)
        shows(pages)
        touches(0.5f, 0.5f) { longClick(it) }
        pages.reading = GivenInside.Reading.NOT_IN_THIS_FILE
        phone.onNodeWithTag("drop-last").performTouchInput { down(center); moveBy(Offset(-60f, 0f)); moveBy(Offset(-60f, 0f)); up() }
        phone.waitForIdle()
        assertTrue(isSaid("The words of this file could not be read"))
        assertFalse(isThere("marked"))
    }

    @Test fun aPhoneThatCannotReadSaysSoOnceAndSharesInstead() {
        var shared = 0
        val pages = Pages(null).apply { reading = GivenInside.Reading.NOT_ON_THIS_PHONE }
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Leaves(pages, "plan.pdf", share = { shared++ }) } } }
        phone.waitForIdle()
        assertFalse("nobody has touched anything", isThere("instead"))
        touches(0.5f, 0.5f)
        assertTrue(isSaid("This phone cannot read the words of a PDF"))
        phone.onNodeWithText("Share").performClick()
        assertEquals(1, shared)
        touches(0.5f, 0.5f)
        touches(0.5f, 0.5f)
        assertFalse("once for a tap", isThere("instead"))
        touches(0.5f, 0.5f) { longClick(it) }
        assertTrue("and each time for whoever wants to mark", isThere("instead"))
    }

    @Test fun aFileThatWasTooMuchIsNotTheFaultOfThePhone() {
        shows(Pages(null).apply { reading = GivenInside.Reading.NOT_IN_THIS_FILE })
        touches(0.5f, 0.5f)
        assertTrue(isSaid("The words of this file could not be read"))
    }

    @Test fun whoHearsTheScreenOpensAnAddressWithoutPointing() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        shows(Pages("Good morning").apply { links[Rect(0f, 0f, 0.1f, 0.1f)] = "https://one.example/plan"; links[Rect(0.2f, 0f, 0.3f, 0.1f)] = "https://two.example/" })
        val actions = phone.onNodeWithTag("leaf").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Open one.example?", "Open two.example?", "Copy", "Larger", "Smaller"), actions.map { it.label })
        phone.runOnUiThread { actions.first().action() }
        phone.waitForIdle()
        phone.onNodeWithTag("address").assertTextEquals("https://one.example/plan")
    }

    @Test fun whoHearsTheScreenHearsThatThePhoneCannot() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        shows(Pages(null, null).apply { reading = GivenInside.Reading.NOT_ON_THIS_PHONE })
        assertTrue(isSaid("This phone cannot read the words of a PDF"))
        phone.onNodeWithText("Dismiss").performClick()
        assertFalse("nobody has to touch the page for it", isThere("instead"))
    }

    private fun opens(name: String, bytes: ByteArray) {
        val file = GivenFile("9d3c1f0a7b5e4d2c8a6f1e0b3c5d7f92", name, FileKind.TEXT, bytes.size.toLong(), "0".repeat(64), 1)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { GivenPage(GivenShelf.Shown(file, bytes)) {} } } }
        phone.waitUntil(10_000) { phone.onAllNodesWithTag("opens").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun aTextIsCopiedAsAWhole() {
        val text = (0..399).joinToString("\n") { "line $it" }
        opens("build.log", text.toByteArray())
        phone.onNodeWithContentDescription("Copy").performClick()
        assertEquals(text, phone.activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text)
        phone.onNodeWithContentDescription("Copied").assertExists()
    }

    /** The whole of it is meant, so no box stands around it. With blanks make does not run, and a table is one column. */
    @Test fun aFileIsCopiedWithItsTabs() {
        opens("Makefile", "\uFEFFall:\tapp\r\n\t./build\u200B app\r\n```\r\n\tone\r\n```\r\n\ttwo".toByteArray())
        phone.onNodeWithText("    ./build  app", substring = true).assertExists("the glass draws blanks")
        phone.onNodeWithContentDescription("Copy").performClick()
        assertEquals("all:\tapp\n\t./build  app\n```\n\tone\n```\n\ttwo", phone.activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text)
    }

    @Test fun aTextThatIsTooLongForTheClipboardSaysSo() {
        opens("build.log", "0123456789\n".repeat(20_000).toByteArray())
        phone.onNodeWithContentDescription("Copy").performClick()
        assertTrue(isSaid("too long to copy"))
        assertNull(phone.activity.getSystemService(ClipboardManager::class.java).primaryClip)
    }

    @Test fun aLongNameKeepsItsEnd() {
        val name = "a report about everything that has happened in the hive since ".repeat(3) + "monday-part-2.pdf"
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { GivenCard(GivenFile("9d3c1f0a7b5e4d2c8a6f1e0b3c5d7f92", name, FileKind.PDF, 9, "0".repeat(64), 1), false, null, {}, {}) } } }
        phone.waitForIdle()
        assertTrue(phone.onAllNodesWithText("…y-part-2.pdf", substring = true).fetchSemanticsNodes().isNotEmpty())
        phone.onNodeWithContentDescription(name).assertExists()
    }

    /** At a real keyboard: nobody can stand in a text that is only read, so its pages are turned from the bar. */
    private fun isReadByKeys(name: String, text: String, last: String) {
        val bytes = text.toByteArray()
        val file = GivenFile("9d3c1f0a7b5e4d2c8a6f1e0b3c5d7f92", name, FileKind.TEXT, bytes.size.toLong(), "0".repeat(64), 1)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { GivenPage(GivenShelf.Shown(file, bytes)) {} } } }
        phone.waitUntil(10_000) { phone.onAllNodesWithTag("opens").fetchSemanticsNodes().isEmpty() }
        val window = phone.activity.window
        phone.beginsWithKeys(window)
        phone.goesTo(window, phone.onNodeWithContentDescription("Back"))
        fun isSeen(words: String) = phone.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().any { it.boundsInRoot.height > 0 }
        assertTrue("it begins at its beginning", isSeen("line 0") && !isSeen(last))
        repeat(20) { phone.key(window, KeyEvent.KEYCODE_PAGE_DOWN) }
        assertTrue("and is read to its end", isSeen(last) && !isSeen("line 0"))
        repeat(20) { phone.key(window, KeyEvent.KEYCODE_PAGE_UP) }
        assertTrue("and back", isSeen("line 0") && !isSeen(last))
    }

    @Test fun aLongTextIsReadByKeys() = isReadByKeys("build.log", (0..399).joinToString("\n") { "line $it" }, "line 399")

    /** Her notes are drawn as a whole, and not line by line. */
    @Test fun herNotesAreReadByKeys() = isReadByKeys("notes.md", (0..99).joinToString("\n\n") { "line $it" }, "line 99")
}
