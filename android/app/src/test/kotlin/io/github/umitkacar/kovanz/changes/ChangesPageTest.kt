package io.github.umitkacar.kovanz.changes

import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Change
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.goesTo
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.layoutOf
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.terminal.Ink
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1600dp")
class ChangesPageTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val agent = AgentId("1.2.3", "70.99")
    private var list = exampleOf("changes")
    private var file: Reply = exampleOf("change")
    private val asked = mutableListOf<String>()
    private var closed = 0
    private var isSilent = false
    /** The computer takes its time. */
    private var word: CompletableDeferred<Unit>? = null
    /** Null: there is only one computer. */
    private var computer: String? = null
    private val way = ComputerWays { call -> asked += call.path; word?.await(); if (isSilent) throw IOException("nobody"); if (call.path == "/v2/changes") list else file }

    private fun draw() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalComputerName provides computer) { ChangesPage(agent, { closed += 1 }) { ChangesRoom(agent, way, pauseMs = 1) } } } } }
        phone.waitForIdle()
    }
    private fun texts(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }

    @Test fun theListSaysWhatHappenedToEachFile() {
        draw()
        assertEquals(listOf("~/work/garden · main|3f2a9c1  The first bee flies"), texts("compared"))
        assertEquals(listOf("6 files · not committed yet"), texts("count"))
        assertEquals(listOf(
            "bee.py|12 lines added|3 lines taken away|Changed|src", "çiçek.md|9 lines added|New|notes", "hive.py|1 line added|1 line taken away|Renamed|src|before: src/box.py",
            "old.txt|4 lines taken away|Deleted", "picture.png|Changed|Not text", ".env|New|This kind of file often holds a secret. Look at it at the computer.",
        ), texts("file"))
        assertEquals("nobody says that she did it", listOf("Compared with the last commit. Not every change must be from this agent. You only read here; nothing is changed on the computer."), texts("what-it-is"))
        assertEquals(emptyList<String>(), texts("more-files"))
        val leads = phone.onAllNodesWithTag("file").fetchSemanticsNodes().map { SemanticsActions.OnClick in it.config }
        assertEquals("a picture and a secret lead nowhere", listOf(true, true, true, true, false, false), leads)
    }

    /** The same folder can lie on two computers. */
    @Test fun withSeveralComputersItSaysOnWhichOneTheFolderLies() {
        computer = "studio"
        draw()
        assertEquals(listOf("Computer: studio|~/work/garden · main|3f2a9c1  The first bee flies"), texts("compared"))
    }

    private fun pull(page: String) { phone.onNodeWithTag(page).performTouchInput { swipeDown(startY = height * 0.2f, endY = height * 0.9f) }; phone.waitForIdle() }
    private fun turning() = phone.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate), useUnmergedTree = true).fetchSemanticsNodes().size

    /** The sign turns until the answer is there, and what was read before stays under it. */
    @Test fun aListThatIsPulledDownIsReadAnew() {
        draw()
        list = exampleOf("changes") { it.put("files", JSONArray()) }
        word = CompletableDeferred()
        pull("changes")
        assertEquals(listOf("/v2/changes", "/v2/changes"), asked)
        assertEquals(1 to 6, turning() to texts("file").size)
        word!!.complete(Unit)
        phone.waitForIdle()
        assertEquals(listOf("All is committed|Nothing is changed in this folder."), texts("said"))
        assertEquals(0, turning())
    }

    @Test fun aFileThatIsPulledDownIsReadAnew() {
        draw()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        file = exampleOf("no-change")
        word = CompletableDeferred()
        pull("change")
        assertEquals(listOf("/v2/changes", "/v2/change", "/v2/change"), asked)
        assertEquals(1, turning())
        word!!.complete(Unit)
        phone.waitForIdle()
        assertEquals(listOf("This file is not changed any more. It was committed, or it is as it was."), texts("note"))
        phone.onNodeWithTag("change").assertExists()
        assertEquals("the list named a file that is not in it any more", "/v2/changes", asked.last())
        assertEquals(0, turning())
    }

    /** The dark page of one file has words of its own beside the wheel. */
    @Test fun aFileThatIsOnItsWaySaysSo() {
        draw()
        word = CompletableDeferred()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        phone.onNodeWithText("Reading the file").assertExists()
        word!!.complete(Unit)
        phone.waitForIdle()
        phone.onNodeWithText("Reading the file").assertDoesNotExist()
    }

    @Test fun theLinesOfOneFileAndBack() {
        draw()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        assertEquals(listOf("def fly(bee):", "    return bee", "    ask(\"раypal.com\")", "    return bee.up()"), texts("line"))
        val fates = phone.onAllNodesWithTag("line").fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.StateDescription) }
        assertEquals("said, and not by the colour alone", listOf(null, "taken away, line 11", "added, line 11", "added, line 12"), fates)
        assertEquals(listOf("Each line of this file ends as on Windows."), texts("note"))
        assertEquals(listOf("“paypal” is not what it seems. These letters come from another alphabet: р а"), texts("alike"))
        phone.onNodeWithTag("changes").assertDoesNotExist()
        back()
        phone.onNodeWithTag("changes").assertExists()
        assertEquals("the way back leaves the file first", 0, closed)
        back()
        assertEquals(1, closed)
        assertEquals("the list was read once", listOf("/v2/changes", "/v2/change"), asked)
    }

    @Test fun whatThePageLeavesOutIsSaid() {
        list = exampleOf("changes") { it.put("more", true).put("base", JSONObject.NULL).put("branch", JSONObject.NULL) }
        file = exampleOf("change") { data ->
            data.put("cut", true).put("altered", true).put("crlf", false).put("look_alikes", "x")
            data.getJSONArray("pieces").put(JSONObject(mapOf("from_old" to 40, "from_new" to 41, "lines" to JSONArray(listOf(JSONObject(mapOf("mark" to " ", "text" to "later")))))))
        }
        draw()
        assertEquals(listOf("~/work/garden"), texts("compared"))
        assertEquals(listOf("Only the first 6 files are shown."), texts("more-files"))
        assertEquals(listOf("There is no commit yet, so every file is new. You only read here; nothing is changed on the computer."), texts("what-it-is"))
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        assertEquals(listOf("The computer has written out signs that cannot be seen.", "Only the beginning is shown. Read the rest on the computer."), texts("note"))
        assertEquals("a warning that cannot be read is still one", listOf("A word here reads as something else than it is. Look at it at the computer."), texts("alike"))
        assertEquals("a gap stands between two pieces", 1, texts("left-out").size)
        assertEquals("later", texts("line").last())
    }

    /** The end of a name tells which of several files it is, and nothing below repeats it. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h1600dp", fontScale = 2f) fun inTheLargestLettersAFileAndACommitAreKnownByTheirNames() {
        val name = "what_the_queen_says_when_the_bees_come_home_late_in_the_evening_test.kt"
        val commit = "The bees come home before the rain, and whoever is late waits at the door until somebody opens it"
        list = exampleOf("changes") { data ->
            data.getJSONObject("base").put("title", commit)
            data.getJSONArray("files").getJSONObject(0).put("name", "src/$name")
        }
        draw()
        phone.isWhole("3f2a9c1  $commit", lines = 99)
        phone.onAllNodesWithTag("file").onFirst().performClick()
        phone.waitForIdle()
        val title = phone.layoutOf(phone.onAllNodes(isHeading()).onFirst())
        assertFalse("nothing is cut off below", title.didOverflowHeight || (0 until title.lineCount).any { title.isLineEllipsized(it) })
        assertTrue("${title.layoutInput.text}", title.layoutInput.text.endsWith("evening_test.kt".takeLast(12)))
        assertTrue("the file has the page: ${title.lineCount} lines", title.lineCount <= 3)
        phone.onNodeWithContentDescription(name).assertExists("the ear gets all of it")
    }

    @Test fun aFileThatChangedSaysSoAndTheListIsReadAnew() {
        file = exampleOf("change") { it.getJSONObject("file").put("stamp", "ffffffffffffffff") }
        draw()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        assertEquals("The file has changed since the list was read. This is how it is now.", texts("note").first())
        assertEquals(listOf("/v2/changes", "/v2/change", "/v2/changes"), asked)
        list = exampleOf("changes") { it.getJSONArray("files").getJSONObject(0).put("stamp", "ffffffffffffffff") }
        back()
        phone.onNodeWithContentDescription("Look again").performClick()
        phone.waitForIdle()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        assertEquals(listOf("Each line of this file ends as on Windows."), texts("note"))
    }

    @Test fun everyEndHasItsSentence() {
        list = exampleOf("changes") { it.put("files", JSONArray()) }
        draw()
        assertEquals(listOf("All is committed|Nothing is changed in this folder."), texts("said"))
        for ((name, words) in listOf(
            "no-repository" to "Nothing to read|This folder is not kept with Git, so there is nothing to compare with.", "too-slow" to "Nothing to read|The computer took too long to compare. Try again.",
            "not-found" to "Nothing to read|The computer needs a newer kovan-app for this.", "agent-ended" to "Nothing to read|This agent has ended.",
            "busy" to "Nothing to read|The computer is reading something else for this phone. Look again in a moment.", "kovan-failed" to "Not now|KOVAN does not answer. Type on the computer: kovan doctor",
        )) {
            list = exampleOf(name)
            phone.onNodeWithContentDescription("Look again").performClick()
            // A busy computer is asked again after a pause, which ends only when the main thread's clock goes on.
            phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); texts("said") == listOf(words) }
        }
        isSilent = true
        phone.onNodeWithContentDescription("Look again").performClick()
        phone.waitForIdle()
        assertEquals("only who is silent", listOf("Not now|The computer did not answer. Look again in a moment."), texts("said"))
        isSilent = false
        list = exampleOf("changes")
        file = exampleOf("no-change")
        phone.onNodeWithContentDescription("Look again").performClick()
        phone.waitForIdle()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        assertEquals(listOf("This file is not changed any more. It was committed, or it is as it was."), texts("note"))
    }

    @Test fun aFingerFindsEachControl() {
        draw()
        phone.onNodeWithContentDescription("Look again").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        for (index in 0..3) phone.onAllNodesWithTag("file")[index].assertHeightIsAtLeast(48.dp)
        phone.onNodeWithContentDescription("Back").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, closed)
    }

    @Test fun aTurnedPhoneKeepsTheOpenFile() {
        draw()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        phone.activityRule.scenario.recreate()
        phone.activityRule.scenario.onActivity { it.setContent { InTheLanguageOfTheTexts { HiveTheme { ChangesPage(agent, { closed += 1 }) { error("a second room") } } } } }
        phone.waitForIdle()
        phone.onNodeWithText("def fly(bee):").assertIsDisplayed()
        assertEquals("nothing is asked for a second time", listOf("/v2/changes", "/v2/change"), asked)
        assertEquals(0, closed)
    }

    @Test fun aClosedPageLeavesNothingBehind() {
        var isThere by mutableStateOf(true)
        var rooms = 0
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { if (isThere) ChangesPage(agent, {}) { rooms += 1; ChangesRoom(agent, way, pauseMs = 1) } } } }
        phone.waitForIdle()
        phone.onNodeWithText("bee.py").performClick()
        phone.waitForIdle()
        isThere = false
        phone.waitForIdle()
        isThere = true
        phone.waitForIdle()
        assertEquals(2, rooms)
        phone.onNodeWithTag("change").assertDoesNotExist()
        assertEquals(listOf("/v2/changes", "/v2/change", "/v2/changes"), asked)
    }

    @Test fun nothingStaysWhenTheAppIsLeft() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { ChangesPage(agent, way) { closed += 1 } } } }
        phone.waitForIdle()
        phone.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertTrue("the page closes behind a locked phone", closed > 0)
    }

    /** The word stands out in the line that came, each time that it is there, and in no other line. */
    @Test fun aWordThatIsNotWhatItSeemsStandsOutInItsLine() {
        fun marked(mark: Change.Mark) = wordsOf(Change.Line(mark, "ab x ab", null, null), listOf("ab")).spanStyles.map { Triple(it.start, it.end, it.item.background) }
        assertEquals(listOf(Triple(0, 2, Ink.cursor), Triple(5, 7, Ink.cursor)), marked(Change.Mark.ADDED))
        assertEquals(emptyList<Any>(), marked(Change.Mark.GONE) + marked(Change.Mark.BOTH))
        assertFalse(wordsOf(Change.Line(Change.Mark.BOTH, "", 1, 1), emptyList()).text.isEmpty())
    }

    /** At a real keyboard: a line leads nowhere, so nobody stands in the list, and its pages are turned from the bar. */
    @Test fun byKeysAFileIsReadToItsEnd() {
        file = exampleOf("change") { data ->
            val lines = JSONArray((0..199).map { JSONObject(mapOf("mark" to " ", "text" to "later $it")) })
            data.getJSONArray("pieces").put(JSONObject(mapOf("from_old" to 40, "from_new" to 41, "lines" to lines)))
        }
        draw()
        val window = phone.activity.window
        phone.beginsWithKeys(window)
        phone.goesTo(window, phone.onAllNodesWithTag("file")[0])
        phone.key(window, KeyEvent.KEYCODE_ENTER)
        phone.goesTo(window, phone.onNodeWithContentDescription("Back"))
        phone.onNodeWithText("later 199").assertDoesNotExist()
        repeat(5) { phone.key(window, KeyEvent.KEYCODE_PAGE_DOWN) }
        phone.onNodeWithText("later 199").assertIsDisplayed()
        repeat(5) { phone.key(window, KeyEvent.KEYCODE_PAGE_UP) }
        phone.onNodeWithText("def fly(bee):").assertIsDisplayed()
    }
}
