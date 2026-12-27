package io.github.umitkacar.kovanz.talk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getAlignmentLinePosition
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.LookAlike
import io.github.umitkacar.kovanz.contract.LookAlikes
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.goesAndComesBack
import io.github.umitkacar.kovanz.goesTo
import io.github.umitkacar.kovanz.isFocused
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.ledTo
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.losesTheFrame
import io.github.umitkacar.kovanz.takesTheFrame
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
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
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class QuestionCardTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val her = AgentId("1.2.3", "70.99")
    private val asked = mutableListOf<Pair<Int, String>>()
    private var word = CompletableDeferred(AnswerResult.SENT)
    private var terminals = 0
    private val answering = Answering({ phone.mainClock.currentTime }, pauseMs = 1)
    private val all = listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "Always allow in this session", Role.ALWAYS), Choice(3, "No", Role.DENY))
    private val yesAndNo = all - all[1]
    private val long = (1..30).joinToString("\n") { "make part$it" }

    private fun question(hash: String = "a", title: String = "Run this command?", detail: String? = null, command: String? = "swift test", isCut: Boolean = false, isAnswerable: Boolean = true, choices: List<Choice> = all, look: LookAlikes = LookAlikes.NONE) =
        Question(hash, title, detail, command, isCut, isAltered = false, isAnswerable, choices, look)

    /** What this computer is called, where there are several. */
    private var ownName: String? = null
    private fun draw(first: Question, hasTerminal: Boolean = true, settled: Boolean = true, page: ScrollState? = null, high: () -> Dp = { 200.dp }, isUnder: () -> Boolean = { false }) {
        phone.mainClock.autoAdvance = false
        answering.show(first, her)
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalIsUnder provides isUnder(), LocalComputerName provides ownName) {
                val scope = rememberCoroutineScope()
                Box((if (page == null) Modifier else Modifier.height(high()).verticalScroll(page)).testTag(if (isLookedAt) "looked-at" else "page")) { answering.question?.let { question ->
                    QuestionCard(question, answering, openTerminal = if (hasTerminal) ({ terminals++ }) else null) { choice ->
                        scope.launch { answering.answer(choice.n, question.hash) { n, hash, _, _, _ -> asked += n to hash; word.await() } }
                    }
                } }
            } } }
        }
        pass(if (settled) Answering.SETTLING_MS + 50 else 32)
    }
    /** What changed is drawn, then time passes. The clock stands still otherwise, so without this a change made from here is not seen. */
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun tap(tag: String) { phone.onNodeWithTag(tag).performClick(); pass(100) }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun words(tag: String) = phone.onAllNodesWithTag(tag, useUnmergedTree = false).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }

    @Test fun aYesGoesToTheQuestionThatWasRead() {
        draw(question(detail = "Runs the tests", choices = yesAndNo))
        for (words in listOf("Asks for permission", "Run this command?", "swift test", "In her words: Runs the tests", "Your answer goes only to this question.")) phone.onNodeWithText(words).assertIsDisplayed()
        word = CompletableDeferred()
        tap("allow")
        assertEquals(listOf("Sending your answer…"), words("word"))
        assertEquals("nothing left to tap", 0, count("allow") + count("deny") + count("always"))
        word.complete(AnswerResult.SENT)
        pass(100)
        assertEquals(listOf("Allowed"), words("word"))
        assertEquals(listOf(1 to "a"), asked)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun inTurkish() {
        draw(question(choices = yesAndNo))
        for (words in listOf("İzin istiyor", "Bu komut çalıştırılsın mı?", "İzin ver", "Reddet")) phone.onNodeWithText(words).assertIsDisplayed()
        tap("deny")
        assertEquals(listOf("Reddedildi"), words("word"))
        assertEquals(listOf(3 to "a"), asked)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun theComputersOwnQuestionsAreTranslatedAndHersAreNot() {
        val words = mapOf("Run this command?" to "Bu komut çalıştırılsın mı?", "Write this file?" to "Bu dosya yazılsın mı?", "Change this file?" to "Bu dosya değiştirilsin mi?",
            "Go on with this plan?" to "Bu planla devam edilsin mi?", "She asks you something" to "Size bir şey soruyor", "Use WebFetch?" to "WebFetch kullanılsın mı?",
            "Use my plan?" to "Use my plan?", "Run this command now?" to "Run this command now?")
        draw(question("start"))
        for ((title, said) in words) {
            phone.runOnUiThread { answering.show(question(title, title = title), her) }
            pass(50)
            phone.onNodeWithText(said).assertIsDisplayed()
        }
    }

    @Test fun aThumbOnItsWayDoesNotMeetTheNextQuestion() {
        draw(question(), settled = false)
        phone.onNodeWithTag("allow").assertIsNotEnabled()
        tap("allow")
        assertEquals("too soon", emptyList<Any>(), asked)
        pass(600)
        phone.onNodeWithTag("allow").assertIsEnabled()
        phone.runOnUiThread { answering.show(question("b", command = "rm -r build"), her) }
        pass(32)
        phone.onNodeWithTag("allow").assertIsNotEnabled()
        tap("allow")
        assertEquals("the next question waits anew", emptyList<Any>(), asked)
        pass(600)
        tap("allow")
        assertEquals(listOf(1 to "b"), asked)
    }

    /** Whatever moved the page: a yes counts only when the first line of its own command has been on the glass, and a touch before that leads there. */
    @Test fun aYesToWhatNobodySawLeadsToItsBeginning() {
        val page = ScrollState(100_000)
        draw(question(command = long), page = page)
        fun toTheButtons() { phone.runOnUiThread { page.dispatchRawDelta(100_000f) }; pass(50) }
        for (tag in listOf("allow", "always")) {
            toTheButtons()
            if (tag == "always") { phone.runOnUiThread { answering.show(question("b", command = long), her) }; pass(700); toTheButtons() }
            val end = page.value
            assertTrue("the command is above the glass, or this shows nothing", end > 200)
            tap(tag)
            assertEquals("$tag: nothing opens", 0, phone.onAllNodesWithText("Allow from now on").fetchSemanticsNodes().size)
            pass(1_500)
            assertEquals("$tag: nothing was allowed", emptyList<Any>(), asked)
            phone.onNodeWithText("Run this command?").assertIsDisplayed()
            assertTrue("$tag: it led to the beginning: ${page.value} of $end", page.value < 200)
            phone.onNodeWithText(long).assertIsFocused()
        }
        toTheButtons()
        tap("allow")
        assertEquals("it has been seen", listOf(1 to "b"), asked)
    }

    private fun saysOfATouch(tag: String) = phone.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].label

    private fun whatItSaysBeforeItCounts(words: String) {
        val page = ScrollState(100_000)
        draw(question(command = long), page = page)
        assertTrue("the command is above the glass, or this shows nothing", page.value > 200)
        assertEquals("a no is a no", listOf(words, words, null), listOf("allow", "always", "deny").map(::saysOfATouch))
        tap("allow"); pass(1_500)
        assertEquals("it has been seen, and a touch allows", listOf(null, null, null), listOf("allow", "always", "deny").map(::saysOfATouch))
    }
    /** Before its beginning has been on the glass a touch allows nothing. Whoever hears the button hears that, and not "double-tap to activate". */
    @Test fun aYesThatDoesNotCountYetSaysWhereItLeads() = whatItSaysBeforeItCounts("show where the command begins")
    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun soItDoesInTurkish() = whatItSaysBeforeItCounts("komutun başını göstermek")
    /** Without a command it leads to her question. */
    @Test fun aYesWithoutACommandSaysThatItLeadsToTheQuestion() {
        val page = ScrollState(100_000)
        draw(question(title = "Go on with this plan?", detail = long, command = null), page = page)
        assertTrue("the question is above the glass, or this shows nothing", page.value > 200)
        assertEquals("show where the question begins", saysOfATouch("allow"))
        tap("allow"); pass(1_500)
        assertEquals(emptyList<Any>() to null, asked to saysOfATouch("allow"))
    }

    /** A question with words of its own on the buttons is no other one: each of them that is not a no leads there too. */
    @Test fun everyOtherChoiceLeadsToTheBeginningToo() {
        val page = ScrollState(100_000)
        draw(question(command = long, choices = listOf(Choice(1, "Yes, and the tests too", Role.OTHER), Choice(2, "Keep planning", Role.DENY))), page = page)
        assertTrue("the command is above the glass, or this shows nothing", page.value > 200)
        assertEquals(listOf("show where the command begins", null), listOf("Yes, and the tests too", "Deny").map { phone.onNodeWithText(it).fetchSemanticsNode().config[SemanticsActions.OnClick].label })
        phone.onNodeWithText("Yes, and the tests too").performClick(); pass(1_500)
        assertEquals("nobody has seen what it lets run", emptyList<Any>(), asked)
        assertTrue("it led to the beginning: ${page.value}", page.value < 200)
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }
        pass(50)
        phone.onNodeWithText("Yes, and the tests too").performClick(); pass(100)
        assertEquals(listOf(1 to "a"), asked)
    }

    /** In large letters the first word can break. Its first line alone does not say what would run. */
    @Test @Config(qualifiers = "en-rUS-w240dp-h1200dp", fontScale = 2f) fun aFirstWordThatBreaksIsSeenWithItsNextLineToo() {
        val page = ScrollState(100_000)
        val command = "swiftformatter --all\n" + long
        draw(question(command = command), page = page)
        fun goes(by: Float) { phone.runOnUiThread { page.dispatchRawDelta(by) }; pass(50) }
        fun toTheYes() = goes(phone.onNodeWithTag("allow").fetchSemanticsNode().positionInRoot.y - 60)
        val node = phone.onNodeWithText(command).fetchSemanticsNode()
        val text = mutableListOf<TextLayoutResult>().also { out -> phone.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(out) } }.single()
        assertEquals("its twelfth sign stands in the second line, or this shows nothing", 1, text.getLineForOffset(11))
        val glass = phone.onNodeWithTag("page").fetchSemanticsNode().boundsInRoot.bottom
        goes(node.positionInRoot.y + text.getLineBottom(0) + 4 - glass)
        val left = glass - phone.onNodeWithText(command).fetchSemanticsNode().positionInRoot.y
        assertTrue("the first line alone is on the glass, or this shows nothing: $left", left >= text.getLineBottom(0) && left < text.getLineBottom(1) - 2)
        pass(700)
        toTheYes()
        tap("allow")
        pass(1_500)
        assertEquals("nobody saw the whole word", emptyList<Any>(), asked)
        toTheYes()
        tap("allow")
        assertEquals("the way there has shown it", listOf(1 to "a"), asked)
    }

    /** Empty lines say nothing about what runs behind them. */
    @Test fun aCommandThatBeginsEmptyBeginsWithItsFirstWords() {
        val page = ScrollState(0)
        draw(question(command = "\n".repeat(20) + "  first words\n" + long), page = page)
        fun toTheButtons() { phone.runOnUiThread { page.dispatchRawDelta(100_000f) }; pass(50) }
        toTheButtons()
        val end = page.value
        tap("allow")
        pass(1_500)
        assertEquals("only empty lines were on the glass", emptyList<Any>(), asked)
        assertTrue("it led to the first words: ${page.value} of $end", page.value in 100 until end - 200)
        toTheButtons()
        tap("allow")
        assertEquals(listOf(1 to "a"), asked)
    }

    /** Two empty lines are little: the head of the card and the first words have room together. */
    @Test fun theHeadStaysWhereTheFirstWordsHaveRoomToo() {
        val page = ScrollState(100_000)
        draw(question(command = "\n\nfirst words\n" + long), page = page)
        assertTrue("the command is above the glass, or this shows nothing", page.value > 200)
        tap("allow")
        pass(1_500)
        assertEquals("nobody had seen it", emptyList<Any>(), asked)
        phone.onNodeWithText("Asks for permission").assertIsDisplayed()
        phone.onNodeWithText("Run this command?").assertIsDisplayed()
    }

    /** A page that runs over the beginning shows it to nobody. It has to stand on the glass for the whole moment, and three short looks are not a long one. */
    @Test fun aBeginningThatOnlyPassesWasNotSeen() {
        val page = ScrollState(100_000)
        draw(question(command = long), page = page)
        fun goes(by: Float) { phone.runOnUiThread { page.dispatchRawDelta(by) } }
        repeat(3) {
            goes(-100_000f)
            pass(400)
            assertEquals("its beginning is on the glass, or this shows nothing", 0, page.value)
            phone.onNodeWithTag("allow").assertIsNotEnabled()
            goes(100_000f)
            pass(400)
        }
        assertTrue("the command is above the glass, or this shows nothing", page.value > 200)
        tap("allow")
        assertEquals("nobody could read it", emptyList<Any>(), asked)
        pass(1_500)
        assertTrue("it led to the beginning: ${page.value}", page.value < 200)
        goes(100_000f)
        pass(50)
        tap("allow")
        assertEquals("there it stood, and nothing had to move", listOf(1 to "a"), asked)
    }

    /** A menu or a dialog of the app is a window of its own. What came under it was not seen, and a second tap on "Keep her" is no answer. */
    @Test fun aQuestionUnderAnotherWindowWaitsUntilThatHasGone() {
        draw(question())
        focus(false)
        phone.runOnUiThread { answering.show(question("b"), her) }
        pass(700)
        focus(true)
        pass(32)
        for (tag in listOf("allow", "deny", "always")) phone.onNodeWithTag(tag).assertIsNotEnabled()
        tap("allow")
        assertEquals("the second tap", emptyList<Any>(), asked)
        pass(700)
        tap("allow")
        assertEquals(listOf(1 to "b"), asked)
    }

    @Test fun aBeginningUnderAnotherWindowWasNotSeen() {
        val page = ScrollState(0)
        draw(question(), page = page)
        focus(false)
        phone.runOnUiThread { answering.show(question("b", command = long), her) }
        pass(700)
        assertEquals("its beginning lies under the window, or this shows nothing", 0, page.value)
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }
        pass(50)
        focus(true)
        pass(700)
        tap("allow")
        pass(1_500)
        assertEquals(emptyList<Any>(), asked)
        assertTrue("it led to the beginning: ${page.value}", page.value < 200)
    }

    /** Compose hears it from the observer of the window. A dialog of a test takes no focus by itself. */
    private fun focus(has: Boolean) = phone.runOnUiThread { ReflectionHelpers.callInstanceMethod<Unit>(phone.activity.window.decorView.viewTreeObserver, "dispatchOnWindowFocusChange", ClassParameter.from(Boolean::class.javaPrimitiveType, has)) }

    /** Where a line of the command begins on the glass. Each of its [lines] is as high as the others, and none is broken. */
    private fun topOf(line: Int, lines: Int): Float {
        val room = with(phone.density) { 12.dp.toPx() }
        return phone.onNodeWithTag("command").fetchSemanticsNode().run { positionInRoot.y + room + (size.height - 2 * room) * line / lines }
    }

    @Test fun aBeginningCutByTheUpperEdgeWasNotSeen() {
        val page = ScrollState(100_000)
        draw(question(command = long), page = page)
        phone.runOnUiThread { page.dispatchRawDelta((topOf(0, 30) + topOf(1, 30)) / 2) }
        pass(700)
        assertTrue("half of its first line is on the glass, or this shows nothing", topOf(0, 30) < -1 && topOf(1, 30) > 1)
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }
        pass(50)
        tap("allow")
        pass(1_500)
        assertEquals("nobody could read it", emptyList<Any>(), asked)
        assertTrue("it led to the beginning: ${page.value}", page.value < 200)
    }

    @Test fun sixtyEmptyLinesAreNoBeginning() {
        val page = ScrollState(0)
        val glass = with(phone.density) { 200.dp.toPx() }
        draw(question(command = "\n".repeat(60) + "make first\n" + long), page = page)
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }
        pass(50)
        assertTrue("its first word is above the glass, or this shows nothing", topOf(60, 91) < 0)
        tap("allow")
        pass(1_500)
        assertEquals("only empty lines were on the glass", emptyList<Any>(), asked)
        assertTrue("it led to the first word: ${topOf(60, 91)}", topOf(60, 91) >= 0 && topOf(61, 91) <= glass)
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }
        pass(50)
        tap("allow")
        assertEquals(listOf(1 to "a"), asked)
    }

    /** The glass ends in the middle of the first word: whoever looks sees a line of blanks alone. */
    @Test fun aLineOfBlanksIsNoBeginning() {
        val page = ScrollState(0)
        var high by mutableStateOf(200.dp)
        fun blanks(hash: String) = question(hash, command = " \t \t \nmake first\n$long")
        draw(blanks("a"), page = page, high = { high })
        val edge = (topOf(1, 32) + topOf(2, 32)) / 2
        phone.runOnUiThread { high = with(phone.density) { edge.toDp() }; answering.show(blanks("b"), her) }
        pass(700)
        assertTrue("the blanks are on the glass and the word is not, or this shows nothing", page.value == 0 && topOf(1, 32) < edge && topOf(2, 32) > edge)
        fun presses() { phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick); pass(1_500) }
        presses()
        assertEquals("nobody has seen a word of it", emptyList<Any>(), asked)
        assertTrue("it led to the first word: ${topOf(2, 32)} of $edge", topOf(1, 32) >= 0 && topOf(2, 32) <= edge + 1)
        presses()
        assertEquals(listOf(1 to "b"), asked)
    }

    /** What begins with letters that show nothing cannot be read, and then there is no yes at all, wherever the page stands. */
    @Test fun lettersThatShowNothingLeaveOnlyTheNo() {
        draw(question("start"), page = ScrollState(0), high = { 1_000.dp })
        for (sign in listOf("\u3164", "\u2800", "\u200B")) {
            asked.clear()
            phone.runOnUiThread { answering.show(question(sign, command = "$sign$sign\nmake first"), her) }
            pass(700)
            assertEquals("there is nothing to allow", 0 to 0, count("allow") to count("always"))
            phone.onNodeWithText(phone.activity.getString(R.string.question_hides_something)).assertIsDisplayed()
            tap("deny")
            assertEquals(listOf(3 to sign), asked)
        }
    }

    /** Without a command the title is what a yes allows. The words above it, "Asks for permission", are the same over every question. */
    @Test fun withoutACommandTheTitleItselfHasToBeSeen() {
        var high by mutableStateOf(200.dp)
        draw(question(title = "Use this server?", command = null), page = ScrollState(0), high = { high })
        val title = phone.onNodeWithText("Use this server?").fetchSemanticsNode()
        phone.runOnUiThread { high = with(phone.density) { title.positionInRoot.y.toDp() } + 10.dp; answering.show(question("b", title = "Use that server?", command = null), her) }
        pass(700)
        assertTrue("less than half of the title is on the glass, or this shows nothing", phone.onNodeWithText("Use that server?").fetchSemanticsNode().run { boundsInRoot.height < size.height / 2f })
        phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick)
        pass(100)
        assertEquals("nobody could read what it allows", emptyList<Any>(), asked)
    }

    /** What lies under another page was on nobody's glass. */
    @Test fun aBeginningUnderAnotherPageWasNotSeen() {
        val page = ScrollState(0)
        var isUnder by mutableStateOf(true)
        draw(question(command = long), page = page, isUnder = { isUnder })
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }
        pass(50)
        phone.runOnUiThread { isUnder = false }
        pass(700)
        assertTrue("the command is above the glass, or this shows nothing", page.value > 200)
        tap("allow")
        pass(1_000)
        assertEquals(emptyList<Any>(), asked)
        assertTrue("it led to the beginning: ${page.value}", page.value < 200)
    }

    /** Who hears the screen presses without a finger on the place. The first time leads to the command, and from there on the yes counts. */
    @Test fun whoHearsTheScreenCanAllowToo() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
        draw(question(command = long), page = ScrollState(100_000))
        fun presses() { phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick); pass(1_500) }
        presses()
        assertEquals("nobody has seen or heard it", emptyList<Any>(), asked)
        phone.onNodeWithText(long).assertIsFocused()
        presses()
        assertEquals(listOf(1 to "a"), asked)
    }

    /** The frame of the reader goes to these words, as at a swipe or under a finger that looks for them. */
    private fun hears(words: String) { phone.onNodeWithText(words).fetchSemanticsNode().let { phone.runOnUiThread { it.takesTheFrame() } }; pass(150) }
    private fun hasHeard(words: String) { hears(words); pass(700) }
    /** A double tap. */
    private fun allows() { phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick); pass(150) }
    private val server get() = question(title = "Use this server?", command = null)

    /** A finger that looks for the button finds it at once. The command stands on the glass, and nobody has heard it. */
    private fun allowsUnheard(question: Question, words: String) {
        aReaderIsOn()
        draw(question)
        hears("Allow")
        pass(1_000)
        allows()
        assertEquals("nobody has heard what it allows", emptyList<Any>(), asked)
        pass(1_500)
        phone.onNodeWithText(words).assertIsFocused()
        allows()
        assertEquals("the focus is our wish, and the frame has not come", emptyList<Any>(), asked)
        hasHeard(words)
        hears("Allow")
        allows()
        assertEquals(listOf(1 to "a"), asked)
    }
    @Test fun whoHasNotHeardTheCommandDoesNotAllowIt() = allowsUnheard(question(), "swift test")
    @Test fun whoHasNotHeardTheTitleDoesNotAllowIt() = allowsUnheard(server, "Use this server?")

    @Test fun whoHasHeardTheCommandAllowsItAtOnce() {
        aReaderIsOn()
        draw(question())
        hasHeard("swift test")
        hears("Allow")
        allows()
        assertEquals(listOf(1 to "a"), asked)
    }

    @Test fun aCommandThatOnlyPassedWasNotHeard() {
        aReaderIsOn()
        draw(question())
        hears("swift test")
        pass(200)
        hears("Allow")
        pass(1_000)
        allows()
        assertEquals(emptyList<Any>(), asked)
    }

    /** The reader says all of it, also what lies above the glass. */
    @Test fun whoHasHeardALongCommandNeedsNoWayToItsBeginning() {
        val page = ScrollState(100_000)
        aReaderIsOn()
        draw(question(command = long), page = page)
        assertTrue("the beginning is above the glass, or this shows nothing", page.value > 200)
        hasHeard(long)
        hears("Allow")
        allows()
        assertEquals(listOf(1 to "a"), asked)
    }

    @Test fun theNextQuestionWithTheSameCommandIsUnheard() {
        aReaderIsOn()
        draw(question())
        hasHeard("swift test")
        nextQuestion("b")
        pass(1_000)
        hears("Allow")
        allows()
        assertEquals(emptyList<Any>(), asked)
    }

    /** The frame has shown itself once, so a way to the words is not enough any more, wherever the frame has gone. */
    @Test fun aFrameThatHasGoneToTheClockHasNotHeardIt() {
        aReaderIsOn()
        draw(question())
        hears("Allow")
        allows()
        phone.onNodeWithText("Allow").fetchSemanticsNode().let { phone.runOnUiThread { it.losesTheFrame() } }
        pass(1_500)
        phone.onNodeWithText("swift test").assertIsFocused()
        allows()
        pass(1_500)
        allows()
        assertEquals(emptyList<Any>(), asked)
    }

    /** Above the glass a long command reaches up behind what stands there, and a button may float over the command. */
    private fun allowsAfter(heard: String, floats: String = "on it") {
        aReaderIsOn()
        phone.mainClock.autoAdvance = false
        answering.show(question(command = long), her)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Column {
            BasicText("her name", Modifier.padding(start = 100.dp).height(48.dp))
            Box(Modifier.height(200.dp)) {
                Box(Modifier.verticalScroll(ScrollState(100_000))) {
                    QuestionCard(answering.question!!, answering) { choice -> asked += choice.n to "a" }
                }
                BasicText(floats, Modifier.padding(start = 100.dp).height(4.dp))
            }
        } } } }
        pass(Answering.SETTLING_MS + 50)
        val command = phone.onNodeWithText(long).fetchSemanticsNode()
        assertTrue("the command reaches up over the name, or this shows nothing", command.positionInRoot.y < 0 && command.boundsInRoot.height > 10)
        hasHeard(heard)
        hears("Allow")
        allows()
    }
    @Test fun whoHasHeardWhatStandsAboveTheCardDoesNotAllowIt() { allowsAfter("her name"); assertEquals(emptyList<Any>(), asked) }
    @Test fun whoHasHeardWhatFloatsOverTheCommandDoesNotAllowIt() { allowsAfter("on it"); assertEquals(emptyList<Any>(), asked) }
    @Test fun whoHasHeardAWordThatIsItsBeginningDoesNotAllowIt() { allowsAfter(long.take(5), floats = long.take(5)); assertEquals(emptyList<Any>(), asked) }
    @Test fun whoHasHeardTheCommandThereAllowsIt() { allowsAfter(long); assertEquals(listOf(1 to "a"), asked) }

    /** The page gives the question to a list, as the talk does, and the list may be measuring when the next one comes. */
    @Test fun theNextQuestionInAListIsHeardFromItsHeadToo() {
        aReaderIsOn()
        phone.mainClock.autoAdvance = false
        answering.show(question(), her)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme {
            val question = answering.question!!
            LazyColumn(Modifier.height(600.dp)) { item("asked") { QuestionCard(question, answering) { choice -> asked += choice.n to question.hash } } }
        } } }
        pass(Answering.SETTLING_MS + 50)
        hears("Allow")
        phone.runOnUiThread { answering.show(question("b"), her) }
        pass(500)
        assertEquals(listOf("Asks for permission"), phone.ledTo())
    }

    /** The card comes while the list is being measured. Nothing has gone then, and nobody is led. */
    @Test fun aCardThatComesByScrollingLeadsNobody() {
        aReaderIsOn()
        phone.mainClock.autoAdvance = false
        answering.show(question(), her)
        val list = LazyListState()
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { LazyColumn(Modifier.height(600.dp), list) {
            item { BasicText("her words", Modifier.height(1_500.dp)) }
            item { QuestionCard(answering.question!!, answering) { choice -> asked += choice.n to "a" } }
        } } } }
        pass(100)
        hears("her words")
        assertEquals("the card is not there yet, or this shows nothing", 0, count("card"))
        phone.runOnUiThread { list.dispatchRawDelta(1_400f) }
        pass(1_000)
        assertEquals(1 to emptyList<String>(), count("card") to phone.ledTo())
        hasHeard("swift test")
        hears("Allow")
        allows()
        assertEquals(listOf(1 to "a"), asked)
    }

    @Test fun aNoNeedsNoEar() {
        aReaderIsOn()
        draw(question())
        hears("Deny")
        phone.onNodeWithTag("deny").performSemanticsAction(SemanticsActions.OnClick)
        pass(150)
        assertEquals(listOf(3 to "a"), asked)
    }

    /** It stood on the glass for somebody who saw it. */
    @Test fun whoeverBeginsToHearHasNotHeardItYet() {
        draw(question())
        pass(1_000)
        aReaderIsOn()
        pass(100)
        hears("Allow")
        allows()
        assertEquals(emptyList<Any>(), asked)
    }

    /** A long command goes on beyond the glass, behind the bar and behind whatever stands there. Here a word stands there. */
    private fun drawsOverAWord() {
        aReaderIsOn()
        phone.mainClock.autoAdvance = false
        answering.show(question(command = long), her)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val scope = rememberCoroutineScope()
            Box(Modifier.height(200.dp).verticalScroll(rememberScrollState())) {
                QuestionCard(answering.question!!, answering) { choice -> scope.launch { answering.answer(choice.n, "a") { n, hash, _, _, _ -> asked += n to hash; word.await() } } }
            }
            BasicText("Ada")
        } } } }
        pass(Answering.SETTLING_MS + 50)
    }

    @Test fun whatStandsWhereTheCommandGoesOnIsNotTheCommand() {
        drawsOverAWord()
        val command = phone.onNodeWithText(long).fetchSemanticsNode()
        assertTrue("the command goes on behind it, or this shows nothing", command.positionInRoot.y + command.size.height > phone.onNodeWithText("Ada").fetchSemanticsNode().boundsInRoot.bottom)
        hasHeard("Ada")
        allows()
        assertEquals("the reader said another word", emptyList<Any>(), asked)
        hasHeard(long)
        allows()
        assertEquals(listOf(1 to "a"), asked)
    }

    @Test fun whoeverHearsAnotherWordIsNotCalledToTheNextQuestion() {
        drawsOverAWord()
        hears("Ada")
        phone.runOnUiThread { answering.show(question("b", command = long), her) }
        repeat(40) {
            pass(32)
            assertEquals("nobody was on the card", emptyList<String>(), phone.ledTo())
        }
    }

    /** Whoever saw it was led there, and the reader comes afterwards. */
    @Test fun aWayOfTheEyesIsNoneOfTheEar() {
        draw(question(command = long), page = ScrollState(100_000))
        tap("allow")
        pass(1_500)
        aReaderIsOn()
        pass(100)
        allows()
        assertEquals(emptyList<Any>(), asked)
    }

    /** A reader that tells nobody where it is: one way to the words, and no closed door. */
    @Test fun withoutAFrameTheWayToTheWordsIsEnough() {
        aReaderIsOn()
        draw(question())
        allows()
        assertEquals(emptyList<Any>(), asked)
        pass(1_500)
        allows()
        assertEquals(listOf(1 to "a"), asked)
    }

    /** What has the focus, frame by frame behind [press], and how much of it is on the glass. */
    private fun focusBehind(press: () -> Unit): List<Pair<String, Float>> {
        val way = mutableListOf<Pair<String, Float>>()
        press()
        repeat(100) {
            for (node in phone.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true), useUnmergedTree = true).fetchSemanticsNodes())
                way += (node.config.getOrNull(SemanticsProperties.TestTag) ?: node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }) to node.boundsInRoot.height
            phone.mainClock.advanceTimeByFrame()
            phone.waitForIdle()
        }
        return way
    }

    /** A screen reader follows the focus only to what stands on the glass. */
    private fun leadsTheEar(to: String, question: Question, button: String, high: Dp = 200.dp) {
        val page = ScrollState(100_000)
        draw(question, page = page, high = { high })
        val target = phone.onNodeWithText(to)
        assertTrue("$to is above the glass, or this shows nothing", target.fetchSemanticsNode().boundsInRoot.height <= 0f)
        val way = focusBehind { phone.onNodeWithText(button).performSemanticsAction(SemanticsActions.OnClick) }
        assertEquals("only there, and never where nobody sees it", emptyList<Any>(), way.filter { (what, seen) -> what != to || seen <= 1f }.distinct())
        target.assertIsFocused()
        assertEquals("nobody has heard it yet", emptyList<Any>(), asked)
        phone.onNodeWithText(button).performSemanticsAction(SemanticsActions.OnClick)
        pass(100)
        assertEquals(1, asked.size)
    }
    // Higher than this, and the last lines of the command look out above the buttons.
    @Test fun theEarIsLedToTheCommandWhenItStandsOnTheGlass() = leadsTheEar(long, question(command = long), "Allow", high = 120.dp)
    @Test fun soItIsWithoutACommand() = leadsTheEar("Use this server?", question(title = "Use this server?", detail = long, command = null), "Allow")
    @Test fun soItIsWithWordsOfHerOwn() = leadsTheEar(long, question(command = long, choices = listOf(Choice(1, "Yes, and the tests too", Role.OTHER), Choice(2, "Keep planning", Role.DENY))), "Yes, and the tests too")
    @Test @Config(fontScale = 2f) fun soItIsOnALowGlassWithTheLargestLetters() = leadsTheEar(long, question(command = long), "Allow", high = 90.dp)

    /** Android tells a screen reader of the focus only when the words were on the glass before it came to them. */
    @Test fun androidTellsThatTheWordsHaveTheFocus() {
        draw(question(detail = long), page = ScrollState(100_000))
        val command = phone.onNodeWithText("swift test")
        assertTrue("the command is above the glass, or this shows nothing", command.fetchSemanticsNode().boundsInRoot.height <= 0f)
        whileAndroidIsAsked { times ->
            focusBehind { phone.onNodeWithText("Allow").performSemanticsAction(SemanticsActions.OnClick) }
            command.assertIsFocused()
            assertEquals("it is said, and once", 1, times())
        }
    }

    private var isLookedAt by mutableStateOf(false)
    /** [run] hears how often Android has told that a part of the page has the focus. */
    private fun whileAndroidIsAsked(run: (times: () -> Int) -> Unit) {
        val root = phone.onNodeWithTag("card").fetchSemanticsNode().root as ViewRootForTest
        var times = 0
        phone.runOnUiThread {
            root.forceAccessibilityForTesting(true)
            (root.view.parent as View).accessibilityDelegate = object : View.AccessibilityDelegate() {
                // The page as a whole has another name.
                override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
                    if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && event.className == "android.view.View") times += 1
                    return false
                }
            }
            // Compose looks when something changes, and what it finds the first time is new to it. In the hand of a person it has looked long before.
            isLookedAt = true
        }
        try {
            pass(500)
            assertEquals("nobody was led yet", 0, times)
            run { times }
        } finally { phone.runOnUiThread { root.forceAccessibilityForTesting(false) } }
    }

    private fun drawsOverAField(question: Question, room: Modifier = Modifier) {
        var written by mutableStateOf("")
        phone.mainClock.autoAdvance = false
        answering.show(question, her)
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Column {
            val scope = rememberCoroutineScope()
            Box(room) {
                QuestionCard(answering.question!!, answering) { choice -> scope.launch { answering.answer(choice.n, "a") { n, hash, _, _, _ -> asked += n to hash; word.await() } } }
            }
            BasicTextField(written, { written = it }, Modifier.testTag("field"))
        } } } }
        pass(Answering.SETTLING_MS + 50)
    }

    /** A finger stops the way, and the person writes to somebody. The beginning comes into sight later: the field and its keyboard stay, and the yes counts. */
    @Test fun whoeverHasGoneOnToAFieldStaysThere() {
        val page = ScrollState(100_000)
        drawsOverAField(question(command = long), Modifier.height(160.dp).verticalScroll(page))
        phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick)
        // In the middle of the way, and then back to the buttons.
        pass(50)
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }
        phone.onNodeWithTag("field").performClick()
        repeat(40) { phone.runOnUiThread { page.dispatchRawDelta(100_000f) }; phone.mainClock.advanceTimeByFrame(); phone.waitForIdle() }
        phone.onNodeWithTag("field").assertIsFocused()
        assertTrue("the beginning is above the glass, or this shows nothing", page.value > 200)
        phone.runOnUiThread { page.dispatchRawDelta(-100_000f) }
        pass(1_500)
        assertEquals("the beginning is there", 0, page.value)
        phone.onNodeWithTag("field").assertIsFocused()
        phone.onNodeWithTag("allow").performSemanticsAction(SemanticsActions.OnClick)
        pass(100)
        assertEquals("and the yes counts", listOf(1 to "a"), asked)
    }

    private fun aReaderIsOn() {
        val manager = phone.activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(manager).setEnabled(true); shadowOf(manager).setTouchExplorationEnabled(true)
    }
    /** What Android calls each part of the page. Of one that was not there before it tells a screen reader neither its words nor the focus. */
    private fun parts(): Set<Int> = phone.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().map { it.id }.toSet()
    private fun part(tag: String) = phone.onNodeWithTag(tag).fetchSemanticsNode()
    private fun isLedTo(tag: String) = part(tag).config.getOrNull(SemanticsProperties.Focused) == true

    /** The button under the frame of a screen reader goes away with the press, and the frame would fall somewhere on the page. */
    @Test fun whoHearsTheScreenIsLedToTheWordAboutTheAnswer() {
        aReaderIsOn()
        draw(question())
        val before = parts()
        word = CompletableDeferred()
        tap("deny")
        val said = part("word").id
        assertEquals(Triple(listOf("Sending your answer…"), true, true), Triple(words("word"), said in before, isLedTo("word")))
        word.complete(AnswerResult.SENT)
        pass(100)
        assertEquals("the same line has new words", Triple(listOf("Denied"), said, true), Triple(words("word"), part("word").id, isLedTo("word")))
    }

    @Test fun androidTellsThatTheWordAboutTheAnswerHasTheFocus() {
        aReaderIsOn()
        draw(question())
        whileAndroidIsAsked { times ->
            word = CompletableDeferred()
            tap("deny")
            pass(300)
            assertEquals("the button is gone, and the word is there", 1, times())
            word.complete(AnswerResult.SENT)
            pass(500)
            assertEquals("new words come to the same place", 1, times())
        }
    }

    /** A place that has the focus already gives no word of it. */
    @Test fun theSecondTryLeadsThereToo() {
        aReaderIsOn()
        draw(question())
        hasHeard("swift test")
        word = CompletableDeferred(AnswerResult.CLOCK)
        tap("allow")
        assertTrue("why nothing was sent", isLedTo("word"))
        pass(1_000)
        assertFalse(isLedTo("word"))
        word = CompletableDeferred()
        tap("allow")
        assertEquals(listOf("Sending your answer…") to true, words("word") to isLedTo("word"))
    }

    /** Nothing is lost there: no stop between the command and its buttons that says nothing. */
    @Test fun aLineWithoutWordsIsNoPlaceForAScreenReader() {
        aReaderIsOn()
        draw(question())
        val place = phone.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true).fetchSemanticsNode().id
        fun isAStop(): Boolean {
            val line = phone.onNode(SemanticsMatcher("the same line") { it.id == place }, useUnmergedTree = true).fetchSemanticsNode()
            return phone.runOnUiThread { (line.root as ViewRootForTest).view.accessibilityNodeProvider.createAccessibilityNodeInfo(line.id)!!.isScreenReaderFocusable }
        }
        assertFalse(isAStop())
        tap("deny")
        assertTrue(isAStop())
    }

    @Test fun whoeverGoesToAFieldBehindAFailureStaysThere() {
        aReaderIsOn()
        drawsOverAField(question())
        hasHeard("swift test")
        word = CompletableDeferred(AnswerResult.CLOCK)
        tap("allow")
        assertTrue("why nothing was sent", isLedTo("word"))
        tap("field")
        pass(1_000)
        phone.onNodeWithTag("field").assertIsFocused()
    }

    /** One press leads once, and what comes seconds later calls nobody back. */
    @Test fun whoeverGoesToAFieldWhileItIsSentStaysThere() {
        aReaderIsOn()
        drawsOverAField(question())
        word = CompletableDeferred()
        tap("deny")
        assertTrue("it is on its way", isLedTo("word"))
        tap("field")
        word.complete(AnswerResult.SENT)
        pass(1_000)
        assertEquals(listOf("Denied"), words("word"))
        phone.onNodeWithTag("field").assertIsFocused()
    }

    /** Android would give a focus that was let go to the first thing of the page. */
    @Test fun whoeverGoesByKeysStaysAtTheWord() {
        aReaderIsOn()
        hidesTheOthers()
        draw(question())
        hasHeard("swift test")
        phone.beginsWithKeys(window)
        phone.goesTo(window, allow())
        pass(700)
        word = CompletableDeferred(AnswerResult.CLOCK)
        press()
        pass(1_000)
        assertEquals("why nothing was sent", 1, asked.size)
        assertTrue(isLedTo("word"))
    }

    @Test fun withoutAScreenReaderTheFocusStays() {
        draw(question())
        tap("deny")
        assertEquals(listOf("Denied") to false, words("word") to isLedTo("word"))
    }

    /** The next question comes in the place of the one before, under the frame of a screen reader. */
    @Test fun theNextQuestionIsHeardFromItsHead() {
        aReaderIsOn()
        draw(question())
        hears("Allow")
        phone.runOnUiThread { answering.show(question("b"), her) }
        pass(500)
        assertEquals(listOf("Asks for permission"), phone.ledTo())
    }

    @Test fun nobodyIsLedToAnAnswerOfAnotherPage() {
        aReaderIsOn()
        draw(question())
        phone.runOnIdle { MainScope().launch { answering.answer(3, "a") { _, _, _, _, _ -> AnswerResult.SENT } } }
        pass(100)
        assertEquals(listOf("Denied") to false, words("word") to isLedTo("word"))
    }

    /** It is seen whole at once: one touch, as ever, and the focus stays where it was. */
    @Test fun aShortOneNeedsNoWayRound() {
        draw(question(), page = ScrollState(0))
        phone.onNodeWithText("swift test").assertIsNotFocused()
        phone.onNodeWithTag("allow").assertIsEnabled()
        tap("allow")
        assertEquals(listOf(1 to "a"), asked)
    }

    /** The choices come back under a thumb that may still be on its way, and a button that does nothing does not look like one that works. */
    @Test fun choicesThatComeBackBeginTheirMomentAnew() {
        draw(question())
        fun waits(why: String) { for (tag in listOf("allow", "always", "deny")) { println("$why: $tag"); phone.onNodeWithTag(tag).assertIsNotEnabled() } }
        word = CompletableDeferred(AnswerResult.CLOCK)
        tap("allow")
        assertEquals("nothing was sent, and the choices are there again", listOf(1 to "a") to 1, asked.toList() to count("allow"))
        waits("the clocks")
        pass(700)
        phone.onNodeWithTag("allow").assertIsEnabled()
        word = CompletableDeferred(AnswerResult.QUESTION_CHANGED)
        tap("allow")
        assertEquals("no choices", 2 to 0, asked.size to count("allow"))
        // The computer reads the same question once more: the tap was only too old.
        pass(1_000)
        phone.runOnUiThread { answering.show(question(), her, beganMs = phone.mainClock.currentTime) }
        pass(100)
        waits("too late")
        pass(700)
        word = CompletableDeferred(AnswerResult.SENT)
        tap("deny")
        assertEquals("the third one goes", listOf(1 to "a", 1 to "a", 3 to "a") to listOf("Denied"), asked to words("word"))
    }

    @Test fun aNoWaitsForNothing() {
        val page = ScrollState(100_000)
        draw(question(command = long), page = page)
        assertTrue("the command is above the glass, or this shows nothing", page.value > 200)
        phone.runOnUiThread { page.dispatchRawDelta(100_000f) }; pass(50)
        tap("deny")
        assertEquals(listOf(3 to "a"), asked)
    }

    /** What is allowed for good holds on one computer, and the window lies over its name. */
    @Test fun forGoodNamesTheComputerWhereThereAreSeveral() {
        ownName = "garden-pc"
        draw(question())
        assertEquals("her page has a row for it", 0, phone.onAllNodesWithText("Computer: garden-pc").fetchSemanticsNodes().size)
        tap("always")
        phone.onNodeWithText("She will not ask you again for this.").assertIsDisplayed()
        phone.onNodeWithText("Computer: garden-pc").assertIsDisplayed()
    }

    @Test fun forGoodIsAskedOnceMoreAndEndsWithItsQuestion() {
        draw(question())
        tap("always")
        phone.onNodeWithText("She will not ask you again for this.").assertIsDisplayed()
        assertEquals("nothing went yet", emptyList<Any>(), asked)
        phone.runOnUiThread { answering.show(question("b"), her) }
        pass(700)
        assertEquals("the window belongs to the question before", 0, phone.onAllNodesWithText("Allow from now on").fetchSemanticsNodes().size)
        tap("always")
        phone.onNodeWithText("Cancel").performClick(); pass(100)
        assertEquals(emptyList<Any>(), asked)
        tap("always")
        pass(600)
        phone.onNodeWithText("Allow from now on").performClick(); pass(100)
        assertEquals(listOf(2 to "b"), asked)
        assertEquals("the ear hears the same", listOf("Allowed from now on"), words("word"))
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun forGoodInTurkish() {
        draw(question())
        tap("always")
        pass(600)
        phone.onNodeWithText("Bundan sonra hep izin ver").performClick(); pass(100)
        assertEquals(listOf("Artık hep izinli"), words("word"))
    }

    /** A yes for good answers later questions too, so beside it that sentence is not true. */
    @Test fun thatAnAnswerGoesOnlyToThisQuestionIsSaidWhereNothingIsForGood() {
        draw(question())
        fun isSaid() = phone.onAllNodesWithText("Your answer goes only to this question.").fetchSemanticsNodes().size
        val inHerWords = listOf(Choice(1, "Yes, in this folder", Role.ALLOW), Choice(2, "Yes, always", Role.ALWAYS), Choice(3, "Something new", Role.OTHER), Choice(4, "No", Role.DENY))
        for ((asks, now) in listOf(question("b", choices = yesAndNo) to 1, question("c") to 0, question("d", choices = inHerWords) to 0, question("e", choices = inHerWords - inHerWords[1]) to 1, question("f", isCut = true) to 1)) {
            phone.runOnUiThread { answering.show(asks, her) }
            pass(700)
            assertEquals("${asks.hash}: ${asks.choices.map { it.label }}", now, isSaid())
        }
    }

    @Test fun forGoodIsForgottenWhenThePersonLeavesTheApp() {
        draw(question())
        tap("always")
        phone.onNodeWithText("Allow from now on").assertIsDisplayed()
        phone.activityRule.scenario.goesAndComesBack(); pass(700)
        assertEquals("the second question is gone, hers stands there", 0 to 1, phone.onAllNodesWithText("Allow from now on").fetchSemanticsNodes().size to count("always"))
        assertEquals(emptyList<Any>(), asked)
    }

    /** The examples of tests/contract/v2/agents.json, which the iPhone app reads as well: no choice is left out, and "for good" never goes at once. */
    @Test fun everyChoiceOfTheExamplesStandsThereAndForGoodIsAskedOnceMore() {
        val examples = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONArray("questions")
        assertTrue("examples", examples.length() >= 7)
        draw(question("start"))
        for (one in 0 until examples.length()) {
            val example = examples.getJSONObject(one)
            val about = example.getString("about")
            val asksOnceMore = example.getJSONArray("asks_once_more").let { all -> (0 until all.length()).map(all::getInt) }
            val question = Question(example.getJSONObject("question"))
            for (choice in question.choices) {
                asked.clear()
                phone.runOnUiThread { answering.show(question("between"), her) }
                pass(50)
                phone.runOnUiThread { answering.show(question, her) }
                pass(700)
                val isPlain = example.getBoolean("plain")
                assertEquals(about, if (isPlain) 1 to 0 else 0 to question.choices.size, count("allow") to count("choice"))
                phone.onNodeWithText(if (isPlain) "Asks for permission" else "Asks you").assertIsDisplayed()
                if (isPlain) tap(choice.role.name.lowercase())
                else {
                    val isOnlyNo = choice.role == Role.DENY && question.choices.count { it.role == Role.DENY } == 1
                    phone.onNodeWithText(if (isOnlyNo) "Deny" else choice.label).performClick(); pass(100)
                }
                if (choice.n in asksOnceMore) {
                    assertEquals("$about ${choice.label}: nothing went yet", emptyList<Any>(), asked)
                    pass(600)
                    phone.onNodeWithText("Allow from now on").performClick(); pass(100)
                }
                assertEquals("$about ${choice.label}", listOf(choice.n to question.hash), asked)
            }
        }
    }

    /** One of each kind that the host writes, out of the file of android/tools/questions.py: the card shows a yes and a no exactly where the host offers them. */
    @Test fun everyKindOfQuestionOfTheHostHasItsButtons() {
        val all = JSONObject(javaClass.getResource("/questions.json")!!.readText()).getJSONArray("questions")
        val kinds = (0 until all.length()).map { all.getJSONObject(it).getJSONObject("question") }
            .distinctBy { one -> listOf("kind", "command_cut", "command_altered").map(one::get) + one.isNull("detail") }
        assertTrue("${kinds.size} kinds", kinds.size >= 7)
        draw(question("start"))
        for (one in kinds) {
            val question = Question(one)
            phone.runOnUiThread { answering.show(question, her) }
            pass(700)
            val roles = question.choices.map { it.role }
            val about = "${one.getString("kind")}, ${one.getString("command").take(60)}"
            assertEquals(about, (if (Role.ALLOW in roles) 1 else 0) to (if (roles == listOf(Role.DENY)) 1 else 0), count("allow") to count("choice"))
            assertEquals("$about: the no", if (Role.DENY in roles) 1 else 0, phone.onAllNodesWithText("Deny").fetchSemanticsNodes().size)
        }
    }

    private val paypal = LookAlike("\u0440\u0430ypal", "\u0440\u0430", LookAlike.Script.CYRILLIC, "paypal")
    private fun marked() = phone.onNodeWithTag("command").onChildren().fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
        .flatMap { line -> line.spanStyles.filter { it.item.background != Color.Unspecified && it.item.background != it.item.color }.map { line.text.substring(it.start, it.end) } }

    /** Both spellings look the same on the glass: the word stands out in the command, and its letters are named before her words and before the buttons. */
    @Test fun aWordThatIsNotWhatItSeemsIsNamedAndNotForbidden() {
        val word = paypal.written
        draw(question(detail = "Looks at the page", command = "curl $word.com paypal.com $word.org", choices = yesAndNo, look = LookAlikes(listOf(paypal), false)))
        val said = "“paypal” is not what it seems. These letters come from another alphabet: \u0440 \u0430"
        assertEquals(listOf(said), words("alike"))
        assertEquals("each of them, and not the real one", listOf(word, word), marked())
        val order = listOf(phone.onNodeWithTag("command"), phone.onNodeWithTag("alike"), phone.onNodeWithText("In her words: Looks at the page"), phone.onNodeWithTag("allow")).map { it.getUnclippedBoundsInRoot().top.value }
        assertEquals(order.sorted(), order)
        tap("allow")
        assertEquals("nobody can say from here what was meant", listOf(1 to "a"), asked)
    }

    /** The eye sees the colour in the command. The ear hears a clean word there, and may go to the buttons behind it. */
    @Test fun whatIsHeardAsTheCommandSaysThatItIsNotWhatItSeems() {
        fun state(words: String) = phone.onNodeWithText(words).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        val command = "curl ${paypal.written}.com"
        draw(question(command = command, look = LookAlikes(listOf(paypal), true)))
        assertEquals("“paypal” is not what it seems. These letters come from another alphabet: \u0440 \u0430 A word here reads as something else than it is. Look at it at the computer.", state(command))
        phone.runOnUiThread { answering.show(question("b", title = "Use this?", command = null, look = LookAlikes(emptyList(), true)), her) }
        pass(700)
        assertEquals("A word here reads as something else than it is. Look at it at the computer.", state("Use this?"))
        phone.runOnUiThread { answering.show(question("c"), her) }
        pass(700)
        assertEquals("nothing to say", null, state("swift test"))
    }

    @Test fun signsAreNoLettersAndAWarningThatCannotBeReadIsStillOne() {
        val slash = LookAlike("github.com\u2215evil.example", "\u2215", LookAlike.Script.OTHER, "github.com/evil.example")
        draw(question(command = "curl ${slash.written}", look = LookAlikes(listOf(slash, paypal), true)))
        assertEquals(listOf(listOf("“github.com/evil.example” is not what it seems. These signs only look alike: \u2215",
            "“paypal” is not what it seems. These letters come from another alphabet: \u0440 \u0430", "A word here reads as something else than it is. Look at it at the computer.").joinToString("|")), words("alike"))
        assertEquals(listOf(slash.written), marked())
        // The word can stand in the name of a tool: then there is no command.
        phone.runOnUiThread { answering.show(question("b", title = "Use this?", command = null, look = LookAlikes(emptyList(), true)), her) }
        pass(700)
        assertEquals(listOf("A word here reads as something else than it is. Look at it at the computer."), words("alike"))
        phone.runOnUiThread { answering.show(question("c", command = "curl paypal.com"), her) }
        pass(700)
        assertEquals("nothing to say", 0 to emptyList<String>(), count("alike") to marked())
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun aWordThatIsNotWhatItSeemsInTurkish() {
        draw(question(command = "curl ${paypal.written}.com", look = LookAlikes(listOf(paypal), true)))
        assertEquals(listOf("“paypal” göründüğü gibi değil. Şu harfler başka bir alfabeden: \u0440 \u0430|Buradaki bir sözcük göründüğünden farklı. Ona bilgisayarda bakın."), words("alike"))
    }

    @Test fun toWhatCannotBeReadThereIsOnlyANo() {
        draw(question(command = "ls\u202Egpj.exe"))
        assertEquals("no yes in any form", 0, count("allow") + count("always"))
        phone.onNodeWithText("This question has characters that cannot be shown safely here. You can allow it only in her terminal.").assertIsDisplayed()
        tap("deny")
        assertEquals(listOf(3 to "a"), asked)
        phone.runOnUiThread { answering.show(question("b", isCut = true), her) }
        pass(700)
        phone.onNodeWithText("This command is longer than what came here. You can allow it only in her terminal.").assertIsDisplayed()
        assertEquals(0 to 1, count("allow") + count("always") to count("deny"))
    }

    /** A sign that turns the letters round stands in the middle of a choice: seen and heard, the letters stay in their order. */
    @Test fun aTurningSignTurnsNoWordRound() {
        draw(question(command = null, choices = listOf(Choice(1, "Al\u202Elow", Role.OTHER), Choice(2, "De\u2066ny it", Role.OTHER), Choice(3, "No", Role.DENY))))
        assertEquals("only the no can be tapped", listOf("Deny"), words("choice"))
        phone.runOnUiThread { answering.show(question("b", title = "Al\u202Elow or De\u202Eny?", command = null), her) }
        pass(700)
        phone.onNodeWithText("Al low or De ny?").assertIsDisplayed()
        assertEquals(listOf("Deny"), words("deny"))
        assertEquals(0, count("allow"))
    }

    private val presses = listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE)
    private val goFirst = "That key did nothing. Leave the button with Tab, come back to it, wait a moment, then press Enter."
    private val window: Window get() = phone.activity.window
    private fun hidesTheOthers() = shadowOf(phone.activity.application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    private fun press(code: Int = KeyEvent.KEYCODE_ENTER, on: Window = window, downs: IntRange = 0..0) { phone.key(on, code, downs = downs); pass(100) }
    private fun allow() = phone.onNodeWithTag("allow")
    private fun nextQuestion(hash: String) { asked.clear(); phone.runOnUiThread { answering.show(question(hash), her) }; pass(700) }

    /** Tab and Enter behind each other, as in every shell, are no choice. A moment later they are one. */
    @Test fun aKeyAllowsOnlyAMomentAfterThePersonsOwnStep() {
        hidesTheOthers()
        draw(question("start"))
        phone.beginsWithKeys(window)
        for (code in presses) {
            nextQuestion("$code")
            phone.goesTo(window, allow())
            press(code)
            assertEquals("the fingers were faster than the eyes", emptyList<Any>(), asked)
            assertEquals("and it is said", listOf(goFirst), words("covered"))
            pass(300)
            press(code)
            assertEquals("half of the moment is none", emptyList<Any>(), asked)
            pass(600)
            press(code)
            assertEquals(listOf(1 to "$code"), asked)
        }
    }

    /** Whoever goes by keys has chosen the button, and has not seen what it allows: the same Enter leads there, and the next one meets no button. */
    @Test fun aKeyLeadsToTheBeginningToo() {
        hidesTheOthers()
        val page = ScrollState(100_000)
        draw(question(command = long), page = page)
        phone.beginsWithKeys(window)
        phone.goesTo(window, allow())
        pass(700)
        assertTrue("the command is above the glass, or this shows nothing", page.value > 200)
        val way = focusBehind(::press)
        assertEquals("the next Enter is not for the button, and nothing out of sight has the focus", emptyList<Any>(), way.filter { (what, seen) -> what != long || seen <= 1f }.distinct())
        assertTrue("it led to the beginning: ${page.value}", page.value < 200)
        phone.onNodeWithText(long).assertIsFocused()
        press()
        assertEquals("nobody had seen what it allows", emptyList<Any>(), asked)
        phone.goesTo(window, allow())
        pass(700)
        press()
        assertEquals(listOf(1 to "a"), asked)
    }

    /** Android gives the focus to the first thing by itself, and a screen reader takes it along. Nobody has chosen anything there. */
    @Test fun aFocusThatCameByItselfAllowsNothing() {
        hidesTheOthers()
        draw(question())
        phone.beginsWithKeys(window)
        allow().performSemanticsAction(SemanticsActions.RequestFocus)
        pass(700)
        assertTrue("it stands there", allow().isFocused)
        for (code in presses + listOf(KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_A)) press(code)
        assertEquals(emptyList<Any>(), asked)
        assertEquals(listOf(goFirst), words("covered"))
        phone.goesTo(window, allow())
        pass(700)
        press()
        assertEquals("the person went there", listOf(1 to "a"), asked)
    }

    /** It was pressed for the message in the field, and the question came in between. */
    @Test fun aKeyThatIsHeldAllowsNothing() {
        hidesTheOthers()
        draw(question())
        phone.beginsWithKeys(window)
        phone.goesTo(window, allow())
        pass(700)
        press(downs = 1..5)
        assertEquals(emptyList<Any>(), asked)
        press(downs = 0..5)
        assertEquals("pressed here and held a little", listOf(1 to "a"), asked)
    }

    /** The phone was locked in between, or something else lay before the app: the next Enter may be meant for that. */
    @Test fun aStepIsForgottenWhenSomethingElseComesBeforeTheWindow() {
        hidesTheOthers()
        draw(question())
        phone.beginsWithKeys(window)
        phone.goesTo(window, allow())
        pass(700)
        phone.runOnUiThread { for (isBack in listOf(false, true)) window.decorView.dispatchWindowFocusChanged(isBack) }
        press()
        assertEquals(emptyList<Any>(), asked)
        assertEquals(listOf(goFirst), words("covered"))
    }

    /** Older than Android 12, or the right was refused: nobody can say whether another window lies there. */
    @Test fun whereOthersCanDrawOverItAKeyNeverAllows() {
        draw(question())
        phone.beginsWithKeys(window)
        for (tag in listOf("allow", "always")) {
            phone.goesTo(window, phone.onNodeWithTag(tag))
            pass(700)
            for (code in presses) press(code)
            assertEquals(tag, emptyList<Any>() to 0, asked to phone.onAllNodesWithText("Allow from now on").fetchSemanticsNodes().size)
            assertEquals(listOf("Another app could be covering this page, and this phone cannot rule that out. Answer by touch, not by key."), words("covered"))
        }
        phone.goesTo(window, phone.onNodeWithTag("deny"))
        press()
        assertEquals("a no is free, and needs no moment", listOf(3 to "a"), asked)
        nextQuestion("b")
        touch(allow(), 0)
        assertEquals("a touch allows", listOf(1 to "b"), asked)
    }

    /** The question that asks once more is a window of its own, with its own keys. */
    @Test fun forGoodNeedsItsOwnStepAndItsOwnMoment() {
        hidesTheOthers()
        draw(question())
        phone.onNodeWithTag("always").performClick(); pass(100)
        val yes = phone.onNodeWithText("Allow from now on")
        yes.performClick(); pass(100)
        assertEquals("the second tap of a thumb", emptyList<Any>(), asked)
        pass(600)
        val dialog = ((yes.fetchSemanticsNode().root as RootForTest as ViewRootForTest).view.parent as DialogWindowProvider).window
        phone.beginsWithKeys(dialog)
        yes.performSemanticsAction(SemanticsActions.RequestFocus)
        pass(700)
        press(on = dialog)
        assertEquals("nobody went there", emptyList<Any>(), asked)
        phone.goesTo(dialog, yes)
        press(on = dialog)
        assertEquals("only just now", emptyList<Any>(), asked)
        pass(600)
        press(on = dialog)
        assertEquals(listOf(2 to "a"), asked)
    }

    /** A finger on the glass, with what Android says about a window of another app that lies over ours. */
    private fun touch(on: SemanticsNodeInteraction, flags: Int) {
        val node = on.fetchSemanticsNode()
        val view = (node.root as RootForTest as ViewRootForTest).view
        val at = node.boundsInRoot.center
        val now = SystemClock.uptimeMillis()
        phone.runOnUiThread {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val finger = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
                val place = MotionEvent.PointerCoords().apply { x = at.x; y = at.y; pressure = 1f; size = 1f }
                val event = MotionEvent.obtain(now, now + if (action == MotionEvent.ACTION_UP) 20 else 0, action, 1, arrayOf(finger), arrayOf(place), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, flags)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        pass(100)
    }
    private val over = listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)
    private val coveredWords = "Another app draws over this one. Close it, then allow."

    /** The person has closed the other app. Any touch shows that, also one that chooses nothing. */
    @Test fun theWordAboutTheOtherWindowGoesWithTheNextFreeTouch() {
        draw(question())
        for (flag in over) {
            touch(phone.onNodeWithTag("allow"), flag)
            assertEquals(1, count("covered"))
            touch(phone.onNodeWithText("swift test"), flag)
            assertEquals("the window is still there", 1, count("covered"))
            touch(phone.onNodeWithText("swift test"), 0)
            assertEquals("the window is gone", 0, count("covered"))
        }
        assertEquals(emptyList<Any>(), asked)
        touch(phone.onNodeWithTag("allow"), 0)
        assertEquals("the look at the card takes no touch from its buttons", listOf(1 to "a"), asked)
    }

    @Test fun underAnotherWindowNothingIsAllowedAndItSaysWhy() {
        draw(question("start"))
        for (flag in over) {
            asked.clear()
            phone.runOnUiThread { answering.show(question("$flag"), her) }
            pass(700)
            assertEquals(0, count("covered"))
            touch(phone.onNodeWithTag("allow"), flag)
            assertEquals("a covered yes", emptyList<Any>(), asked)
            phone.onNodeWithText(coveredWords).assertIsDisplayed()
            touch(phone.onNodeWithTag("always"), flag)
            assertEquals("no window opens", 0, phone.onAllNodesWithText("Allow from now on").fetchSemanticsNodes().size)
            touch(phone.onNodeWithTag("deny"), flag)
            assertEquals("a no stays free", listOf(3 to "$flag"), asked)
        }
        asked.clear()
        phone.runOnUiThread { answering.show(question("free"), her) }
        pass(700)
        touch(phone.onNodeWithTag("allow"), 0)
        assertEquals("the same finger without a window over ours", listOf(1 to "free"), asked)
    }

    @Test fun underAnotherWindowNoOtherChoiceGoesAndNothingForGood() {
        val choices = listOf(Choice(1, "Yes, in this folder", Role.ALLOW), Choice(2, "Something new", Role.OTHER), Choice(3, "Yes, always", Role.ALWAYS), Choice(4, "No", Role.DENY))
        draw(question("start"))
        for (flag in over) {
            asked.clear()
            phone.runOnUiThread { answering.show(question("$flag", choices = choices), her) }
            pass(700)
            for (words in listOf("Yes, in this folder", "Something new", "Yes, always")) {
                touch(phone.onNodeWithText(words), flag)
                assertEquals(words, emptyList<Any>(), asked)
            }
            touch(phone.onNodeWithText("Yes, always"), 0)
            pass(600)
            touch(phone.onNodeWithText("Allow from now on"), flag)
            assertEquals("for good", emptyList<Any>(), asked)
            phone.onNodeWithText(coveredWords).assertIsDisplayed()
            touch(phone.onNodeWithText("Allow from now on"), 0)
            assertEquals(listOf(3 to "$flag"), asked)
        }
    }

    private fun hidesOverlays(window: Window): Boolean {
        val all = WindowManager.LayoutParams::class.java
        val flag = all.getField("SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS").getInt(null)
        return all.getField("privateFlags").getInt(window.attributes) and flag != 0
    }

    /** Android 12 and later: the windows of other apps go away, over the app and over the window that asks once more. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun whileAQuestionStandsThereNoOtherAppDrawsOverIt() {
        val permission = Manifest.permission.HIDE_OVERLAY_WINDOWS
        val app = phone.activity.packageManager.getPackageInfo(phone.activity.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue("the manifest names it", permission in app.requestedPermissions!!)
        shadowOf(phone.activity.application).grantPermissions(permission) // a phone does it when the app is installed
        draw(question())
        assertTrue("the app", hidesOverlays(phone.activity.window))
        tap("always")
        val dialog = ((phone.onNodeWithText("Allow from now on").fetchSemanticsNode().root as RootForTest as ViewRootForTest).view.parent as DialogWindowProvider).window
        assertTrue("the dialog", dialog !== phone.activity.window && hidesOverlays(dialog))
        pass(600)
        phone.onNodeWithText("Allow from now on").performClick(); pass(100)
        assertEquals("nothing is left to allow", false, hidesOverlays(phone.activity.window))
    }

    @Test fun anotherQuestionShowsItsOwnWords() {
        draw(question(title = "Which one first?", command = null, choices = listOf(Choice(1, "The list", Role.OTHER), Choice(2, "The talk", Role.OTHER), Choice(3, "Cancel", Role.DENY))))
        phone.onNodeWithText("Asks you").assertIsDisplayed()
        phone.onNodeWithText("Which one first?").assertIsDisplayed()
        assertEquals(listOf("The list", "The talk", "Deny"), words("choice"))
        phone.onNodeWithText("The talk").performClick(); pass(100)
        assertEquals(listOf("The talk"), words("word"))
        assertEquals(listOf(2 to "a"), asked)
    }

    @Test fun onlyTheTerminalCanAnswer() {
        draw(question(isAnswerable = false))
        assertEquals(listOf("This question can only be answered in the terminal."), words("word"))
        assertEquals(0, count("allow") + count("deny") + count("always"))
        tap("terminal")
        assertEquals(1, terminals)
    }

    @Test fun whatBecameOfItIsSaid() {
        val words = mapOf(
            AnswerResult.ANSWERED_THERE to "Already answered on the computer.", AnswerResult.QUESTION_CHANGED to "The question has changed. Nothing was sent.",
            AnswerResult.CHANGED to "The question has changed. Nothing was sent.", AnswerResult.AGENT_ENDED to "She has ended. Nothing was sent.",
            AnswerResult.NOT_POSSIBLE to "This question can only be answered in the terminal.",
            AnswerResult.UNCERTAIN to "It is not certain that your answer arrived. Look at the terminal.",
            AnswerResult.CLOCK to "The clocks of the phone and the computer are too far apart. Nothing was sent.",
            AnswerResult.LATE to "Too late to be sure, so nothing was sent. Try again.",
        )
        draw(question("start"))
        for ((result, said) in words) {
            word = CompletableDeferred(result)
            phone.runOnUiThread { answering.show(question("$result"), her) }
            pass(700)
            tap("allow")
            assertEquals(listOf(said), words("word"))
            assertEquals("another try only where nothing was sent", if (result == AnswerResult.CLOCK || result == AnswerResult.LATE) 1 else 0, count("allow"))
        }
    }

    @Test fun withoutATerminalNoButtonLeadsThere() {
        draw(question(isAnswerable = false), hasTerminal = false)
        assertEquals(0, count("terminal"))
    }

    /** As the computer sends it. Null: an older one does not say what it is. */
    private fun ofKind(kind: String?, command: String, isCut: Boolean = false, canAllow: Boolean = kind !in setOf("plan", "choice")) = Question(JSONObject().put("hash", "k$kind$isCut$canAllow").put("title", "She asks you something").put("command", command).put("command_cut", isCut).put("command_altered", false)
        .put("answerable", canAllow).put("choices", JSONArray(if (!canAllow) "[]" else """[{"n":1,"label":"Yes","role":"allow"},{"n":2,"label":"No","role":"deny"}]""")).apply { if (kind != null) put("kind", kind) })

    /** Also where the letters of the command are high and its lines stand lower. */
    @Test fun theSignBeforeACommandStandsOnItsFirstLine() {
        val command = "swift test\n\u0416"
        draw(question(command = command))
        fun line(node: SemanticsNodeInteraction) = (node.getUnclippedBoundsInRoot().top + node.getAlignmentLinePosition(FirstBaseline)).value
        assertEquals(line(phone.onNodeWithText(command)), line(phone.onNodeWithTag("prompt", useUnmergedTree = true)), 0.6f)
    }

    /** Nothing of a plan runs, and nothing of a question of her own. What this app does not know runs only when somebody can allow it. */
    @Test fun onlyWhatRunsLooksLikeACommand() {
        draw(question("start"))
        for ((kind, canAllow, runs) in listOf(Triple("permission", true, true), Triple("permission", false, true), Triple(null, true, true), Triple(null, false, true),
            Triple("of a later KOVAN", true, true), Triple("of a later KOVAN", false, false), Triple("plan", false, false), Triple("choice", false, false))) {
            val text = "First the tests, then the page. ".repeat(12) + "$kind $canAllow"
            phone.runOnUiThread { answering.show(ofKind(kind, text, canAllow = canAllow), her) }
            pass(700)
            val layouts = mutableListOf<TextLayoutResult>()
            phone.onNodeWithText(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            val seen = layouts.single()
            assertEquals("$kind: the sign before a command", if (runs) 1 else 0, phone.onAllNodesWithTag("prompt", useUnmergedTree = true).fetchSemanticsNodes().size)
            assertEquals("$kind: the letters of a command", runs, seen.layoutInput.style.fontFamily == FontFamily.Monospace)
            assertEquals("$kind: whole", text.length to false, seen.getLineEnd(seen.lineCount - 1) to seen.hasVisualOverflow)
        }
    }

    /** As the computer sends a plan: there is nothing to allow, and one way, to her terminal. */
    @Test fun aPlanIsReadHereAndAnsweredInTheTerminal() {
        val plan = "1. First the tests.\n2. Then the page."
        draw(Question(JSONObject().put("hash", "p").put("kind", "plan").put("title", "Go on with this plan?").put("command", plan).put("command_cut", false).put("command_altered", false).put("answerable", false).put("choices", JSONArray())))
        for (words in listOf("Asks you", "Go on with this plan?", plan)) phone.onNodeWithText(words).assertIsDisplayed()
        assertEquals("nothing of it runs", 0, phone.onAllNodesWithTag("prompt", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(listOf("This question can only be answered in the terminal."), words("word"))
        assertEquals("the one thing to touch", 1, phone.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag("card"))).fetchSemanticsNodes().size)
        phone.onNodeWithText("Answer in the terminal").performClick(); pass(100)
        assertEquals(1 to emptyList<Pair<Int, String>>(), terminals to asked)
    }

    /** The computer writes it in lines. A further line of hers is set in, so that it looks like no choice, and it stays so. */
    @Test fun herOwnQuestionStandsInItsLines() {
        val lines = "[Colour] Which colour?\n- Red: a warm one\n- a\n  b: c\n  - Green: not offered\n\nWhich days? (more than one can be chosen)\n- Monday: early"
        draw(ofKind("choice", lines))
        phone.onNodeWithText(lines).assertIsDisplayed()
        assertEquals("nothing of it runs", 0, phone.onAllNodesWithTag("prompt", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** Nobody shall take the beginning of a plan for all of it. A command that is longer has its own sentence beside the buttons. */
    @Test fun aPlanThatGoesOnSaysSo() {
        val sentence = "Only the beginning is shown. Read the rest on the computer."
        draw(question("start"))
        for ((kind, isCut, says) in listOf(Triple("plan", false, 0), Triple("plan", true, 1), Triple("choice", true, 1), Triple("permission", true, 0))) {
            phone.runOnUiThread { answering.show(ofKind(kind, "First the tests", isCut), her) }
            pass(700)
            assertEquals("$kind, cut: $isCut", says, phone.onAllNodesWithText(sentence).fetchSemanticsNodes().size)
            if (says == 1) assertTrue("$kind: under the words", phone.onNodeWithText(sentence).getUnclippedBoundsInRoot().top >= phone.onNodeWithText("First the tests").getUnclippedBoundsInRoot().bottom)
        }
    }

    /** The letters of a command warn a person before a yes, whatever the computer calls the question. */
    @Test fun whatCanBeAllowedLooksLikeACommand() {
        draw(question("start"))
        for (kind in listOf("plan", "choice", "of a later KOVAN")) for ((role, prompts) in listOf("deny" to 0, "allow" to 1, "always" to 1, "of a later KOVAN" to 1)) {
            val asked = JSONObject().put("hash", "$kind $role").put("title", "She asks you something").put("command", "make test").put("command_cut", false).put("command_altered", false).put("kind", kind).put("answerable", true)
                .put("choices", JSONArray().put(JSONObject().put("n", 1).put("label", "One").put("role", role)).put(JSONObject().put("n", 2).put("label", "No").put("role", "deny")))
            phone.runOnUiThread { answering.show(Question(asked), her) }
            pass(700)
            assertEquals("$kind, $role", prompts, phone.onAllNodesWithTag("prompt", useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    /** Words that are not what they seem stand out in a plan as well. */
    @Test fun aLookAlikeStandsOutInAPlanToo() {
        val plan = JSONObject().put("hash", "p").put("title", "Go on with this plan?").put("command", "Send it to раypal.com and end").put("command_cut", false).put("command_altered", false).put("answerable", false).put("choices", JSONArray())
            .put("kind", "plan").put("look_alikes", JSONArray("""[{"word":"раypal","reads":"paypal","letters":"ра","script":"Cyrillic"}]"""))
        draw(Question(plan))
        val text = phone.onNodeWithText("Send it to раypal.com and end").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertEquals(0 to listOf("раypal"), phone.onAllNodesWithTag("prompt", useUnmergedTree = true).fetchSemanticsNodes().size to text.spanStyles.map { text.text.substring(it.start, it.end) })
    }

    private val everywhere = "(everywhere in the file)"
    private val several = "(more than one can be chosen)"
    /** As the computer sends it, and [more] beside it, such as the few words of its own among hers. */
    private fun fromTheComputer(hash: String, command: String, more: String, canAllow: Boolean = true) = Question(JSONObject(more).put("hash", hash).put("title", "Change this file?").put("command", command).put("kind", "permission").put("answerable", true)
        .apply { for (name in listOf("command_cut", "command_altered")) if (!has(name)) put(name, false) }
        .put("choices", JSONArray(if (canAllow) """[{"n":1,"label":"Yes","role":"allow"},{"n":2,"label":"No","role":"deny"}]""" else """[{"n":2,"label":"No","role":"deny"}]""")))
    private fun named(code: String, line: Any, text: String) = JSONObject().put("own_words", JSONArray().put(JSONObject().put("code", code).put("line", line).put("text", text))).toString()

    /** She can write the same words. Only at the end of the line that the computer names are they its own. */
    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun theComputersOwnWordsAreInTurkishWhereItSaysThatTheyStand() {
        draw(question("start"))
        val change = "/garden/plan.txt\n- $everywhere\n+ water $everywhere\n$everywhere"
        val choice = "[Days] Which days?\n  $several $several\n- Monday $several"
        for ((n, one) in listOf(
            Triple(change, named("everywhere", 3, everywhere), change.removeSuffix(everywhere) + "(dosyanın her yerinde)"),
            Triple(choice, named("several", 1, several), "[Days] Which days?\n  $several (birden çok seçenek seçilebilir)\n- Monday $several"),
        ).withIndex()) {
            val (command, more, said) = one
            phone.runOnUiThread { answering.show(fromTheComputer("said $n", command, more), her) }
            pass(50)
            phone.onNodeWithText(said).assertIsDisplayed()
        }
    }

    /** Nothing of hers goes away or changes under the name of such a word, and one that this app does not know stays as it came. */
    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun whateverElseStandsThereStaysSignForSign() {
        draw(question("start"))
        val change = "/garden/plan.txt\n- make clean\n+ make $everywhere\n$everywhere"
        for ((n, more) in listOf(
            "{}", named("tomorrow", 3, everywhere), named("several", 3, everywhere), named("everywhere", 1, everywhere), named("everywhere", 1, "make clean"), named("everywhere", 1, ""), named("everywhere", 4, everywhere),
            named("everywhere", -1, everywhere), named("everywhere", 4294967299L, everywhere), named("everywhere", "3", everywhere), """{"own_words":"everywhere"}""", """{"own_words":["everywhere",null,{}]}""", """{"own_words":null}""",
        ).withIndex()) {
            phone.runOnUiThread { answering.show(fromTheComputer("stays $n", change, more), her) }
            pass(50)
            assertEquals(more, 1, phone.onAllNodesWithText(change).fetchSemanticsNodes().size)
        }
    }

    /** By ear a yes waits for the words of the command. They have to be the ones that stand there, or nobody could ever say yes. */
    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun whoHasHeardTheComputersOwnWordsAllowsIt() {
        aReaderIsOn()
        draw(fromTheComputer("a", "/garden/plan.txt\n$everywhere", named("everywhere", 1, everywhere)))
        hasHeard("/garden/plan.txt\n(dosyanın her yerinde)")
        hears("İzin ver")
        allows()
        assertEquals(listOf(1 to "a"), asked)
    }

    /** Where the name of a session alone stands in the way, a person can do something about it. Where something else does too, that would be a wrong promise. */
    @Test fun theNameOfASessionThatBlocksAYesIsSaid() {
        draw(question("start"))
        val name = "A session on this computer has characters in its name that cannot be shown safely. Give it another name there, then you can allow this here."
        val hidden = "This question has characters that cannot be shown safely here. You can allow it only in her terminal."
        val longer = "This command is longer than what came here. You can allow it only in her terminal."
        for ((n, one) in listOf(
            """{"command_altered":true,"altered_by":"session_name"}""" to name, """{"command_altered":true,"altered_by":null}""" to hidden, """{"command_altered":true}""" to hidden,
            """{"command_altered":true,"altered_by":"tomorrow"}""" to hidden, """{"command_altered":true,"altered_by":"session_name","detail":"a\u202eb"}""" to hidden,
            """{"command_altered":true,"command_cut":true,"altered_by":"session_name"}""" to longer,
        ).withIndex()) {
            val (more, said) = one
            phone.runOnUiThread { answering.show(fromTheComputer("name $n", "swift test", more, canAllow = false), her) }
            pass(700)
            assertEquals(more, listOf(said), listOf(name, hidden, longer).filter { phone.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() })
            assertEquals("$more: there is no yes", 0 to 1, count("allow") + count("always") to count("choice"))
        }
    }

    /** Whoever gives the session another name gets the same question once more, and "Allow" comes to where "Deny" stood alone. */
    @Test fun aYesThatComesToTheSameQuestionIsNotMetByAThumbForTheNo() {
        draw(fromTheComputer("a", "swift test", """{"command_altered":true,"altered_by":"session_name"}""", canAllow = false))
        phone.onNodeWithTag("choice").assertIsEnabled()
        phone.runOnUiThread { answering.show(fromTheComputer("a", "swift test", "{}"), her) }
        pass(32)
        for (tag in listOf("allow", "deny")) phone.onNodeWithTag(tag).assertIsNotEnabled()
        tap("allow")
        assertEquals("that touch was for the no", emptyList<Any>(), asked)
        pass(700)
        tap("allow")
        assertEquals("a moment later it is a yes", listOf(1 to "a"), asked)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h1200dp") fun theNameOfASessionInTurkish() {
        draw(fromTheComputer("a", "swift test", """{"command_altered":true,"altered_by":"session_name"}""", canAllow = false))
        phone.onNodeWithText("Bu bilgisayardaki bir oturumun adında güvenle gösterilemeyen karakterler var. Ona orada başka bir ad verin, sonra buradan izin verebilirsiniz.").assertIsDisplayed()
    }

    @Test fun aLongCommandIsWholeAndInsideTheCard() {
        val long = "swift test --filter " + "HiveStoryTests/testTheBeatKnowsWhoHasFinished ".repeat(12) + "&& echo end"
        draw(question(command = long))
        val command = phone.onNodeWithTag("command").fetchSemanticsNode().boundsInRoot
        val card = phone.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        assertTrue("$command in $card", command.left >= card.left && command.right <= card.right && command.height > 200)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        phone.onNodeWithText(long).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        assertEquals("no sign of it is missing", long.length to false, layouts.single().let { it.getLineEnd(it.lineCount - 1) to it.hasVisualOverflow })
    }
}
