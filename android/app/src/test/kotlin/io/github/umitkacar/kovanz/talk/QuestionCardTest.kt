package io.github.umitkacar.kovanz.talk

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.window.DialogWindowProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.LookAlike
import io.github.umitkacar.kovanz.contract.LookAlikes
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.assertEquals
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

    private fun question(hash: String = "a", title: String = "Run this command?", detail: String? = null, command: String? = "swift test", isCut: Boolean = false, isAnswerable: Boolean = true, choices: List<Choice> = all, look: LookAlikes = LookAlikes.NONE) =
        Question(hash, title, detail, command, isCut, isAltered = false, isAnswerable, choices, look)

    private fun draw(first: Question, hasTerminal: Boolean = true, settled: Boolean = true) {
        phone.mainClock.autoAdvance = false
        answering.show(first, her)
        phone.setContent {
            InTheLanguageOfTheTexts { HiveTheme {
                val scope = rememberCoroutineScope()
                answering.question?.let { question ->
                    QuestionCard(question, answering, openTerminal = if (hasTerminal) ({ terminals++ }) else null) { choice ->
                        scope.launch { answering.answer(choice.n, question.hash) { n, hash, _, _ -> asked += n to hash; word.await() } }
                    }
                }
            } }
        }
        pass(if (settled) Answering.SETTLING_MS + 50 else 32)
    }
    /** What changed is drawn, then time passes. The clock stands still otherwise, so without this a change made from here is not seen. */
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun tap(tag: String) { phone.onNodeWithTag(tag).performClick(); pass(100) }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun words(tag: String) = phone.onAllNodesWithTag(tag, useUnmergedTree = false).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }

    @Test fun aYesGoesToTheQuestionThatWasRead() {
        draw(question(detail = "Runs the tests"))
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
        phone.onNodeWithText("Allow from now on").performClick(); pass(100)
        assertEquals(listOf(2 to "b"), asked)
        assertEquals(listOf("Allowed"), words("word"))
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
                    phone.onNodeWithText("Allow from now on").performClick(); pass(100)
                }
                assertEquals("$about ${choice.label}", listOf(choice.n to question.hash), asked)
            }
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
        phone.onNodeWithText("This question has hidden characters. It can be allowed only at the computer.").assertIsDisplayed()
        tap("deny")
        assertEquals(listOf(3 to "a"), asked)
        phone.runOnUiThread { answering.show(question("b", isCut = true), her) }
        pass(700)
        phone.onNodeWithText("This command is longer than what came here. It can be allowed only at the computer.").assertIsDisplayed()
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
