package io.github.umitkacar.kovanz.link

import android.animation.ValueAnimator
import android.app.Application
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.NoSignature
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** What stands on the page while a phone is paired, beside the words: as on the iPhone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h900dp")
class PairingLookTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val model by lazy { AppModel(app, keys) }
    private val link = "kovan://pair?v=1&host=192.168.0.20&port=8765&fp=${"ab".repeat(32)}&code=${"A".repeat(43)}&name=my-computer"

    private fun animations(areOn: Boolean) {
        ReflectionHelpers.callStaticMethod<Any?>(ValueAnimator::class.java, "setDurationScale", ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, if (areOn) 1f else 0f))
    }
    @After fun asBefore() { animations(areOn = true) }

    private fun runs(pairing: AppModel.Pairing) = phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Running(pairing) {} } } }
    private fun page() = phone.setContent { InTheLanguageOfTheTexts { HiveTheme { PairScreen(model) } } }
    private fun wheel() = phone.onNodeWithTag("wheel", useUnmergedTree = true)
    private fun dots() = wheel().captureToImage().toPixelMap().buffer.toList()

    private fun hearsTheWordsAlone(words: String) {
        phone.onNodeWithText(words).assertIsDisplayed()
        wheel().assertIsDisplayed()
        phone.onNodeWithTag("turns", useUnmergedTree = true).assertExists()
        val wheels = phone.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals("the ear hears what goes on, and no wheel", 0, wheels)
    }

    @Test fun aWheelTurnsWhileItPairs() { runs(AppModel.Pairing()); hearsTheWordsAlone("Pairing…") }

    @Test fun aWheelTurnsWhileTheComputerIsNotReached() {
        runs(AppModel.Pairing(waitsForNetwork = true))
        hearsTheWordsAlone("The computer cannot be reached yet. Hive-Z keeps trying for up to a minute.")
    }

    @Test fun aWheelTurnsWhileThePhoneWaitsForTheYesAtTheComputer() { runs(AppModel.Pairing(code = "123456")); hearsTheWordsAlone("Confirm on your computer") }

    /** A wheel that only stopped could stop where nothing of it is seen. */
    @Test fun withoutAnimationsTheWheelStandsAndIsSeen() {
        animations(areOn = false)
        runs(AppModel.Pairing())
        phone.onNodeWithTag("stands", useUnmergedTree = true).assertExists()
        phone.onNodeWithTag("turns", useUnmergedTree = true).assertDoesNotExist()
        val before = dots()
        assertTrue("one colour is an empty place", before.toSet().size > 3)
        phone.mainClock.advanceTimeBy(700)
        assertEquals("it does not move", before, dots())
    }

    private val example = hasText("kovan://pair?v=1&…") and hasAnyAncestor(hasContentDescription("The code text"))

    @Test fun theEmptyFieldShowsHowACodeBegins() {
        page()
        phone.onNodeWithContentDescription("The code text").performScrollTo()
        phone.onNode(example, useUnmergedTree = true).assertIsDisplayed()
        assertTrue("so begins a real one too", link.startsWith("kovan://pair?v=1&"))
        phone.onNodeWithContentDescription("The code text").performTextInput("k")
        phone.onNode(example, useUnmergedTree = true).assertDoesNotExist()
    }

    /** What a keyboard is told: it changes no letter of a code. */
    @Test fun nobodyCorrectsACode() {
        page()
        phone.onNodeWithContentDescription("The code text").performScrollTo().performClick()
        phone.waitForIdle()
        fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
        val told = phone.runOnUiThread { EditorInfo().also { told -> assertTrue("no field takes letters", all(phone.activity.window.decorView).any { it.onCreateInputConnection(told) != null }) } }
        assertEquals(0, told.inputType and (InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS))
        assertTrue("it still takes several lines", told.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
    }

    private fun isQuestion() { page(); phone.runOnUiThread { model.open(link) }; phone.waitForIdle(); phone.onNodeWithText("Pair with my-computer?").assertExists() }

    @Test fun theSmallHiveStaysAboveTheQuestion() {
        isQuestion()
        val hive = phone.onNodeWithTag("welcome").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(130f, hive.height / phone.density.density, 1f)
        assertTrue("above it", hive.bottom <= phone.onNodeWithText("Pair with my-computer?").fetchSemanticsNode().boundsInRoot.top)
    }

    /** A computer of this name is known with another certificate: no question has more words. */
    private fun isLongestQuestion() {
        Computers(app).write(PairedComputer(listOf(Address("192.168.0.21", 8765)), "cd".repeat(32), "0123456789abcdef", "my-computer", keys.make()))
        page()
        phone.waitUntil(10_000) { Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); model.paired.isNotEmpty() }
        phone.runOnUiThread { model.open(link) }
        phone.waitForIdle()
        phone.onNodeWithText("Bu adı taşıyan bir bilgisayar başka bir sertifika", substring = true).assertExists()
    }
    /** The answer comes before the picture. A phone keeps about 96 dp for the clock and for its own three buttons, and none of them are here. */
    private fun theAnswerNeedsNoScrolling(height: Int) {
        val low = phone.onNodeWithText("İptal").getUnclippedBoundsInRoot().bottom
        assertTrue("the lower button ends at $low of $height", low <= (height - 96).dp)
    }

    @Test @Config(qualifiers = "tr-rTR-w360dp-h700dp") fun onASmallPhoneTheAnswerNeedsNoScrolling() {
        isLongestQuestion()
        phone.onNodeWithTag("welcome").assertIsDisplayed()
        theAnswerNeedsNoScrolling(700)
    }
    @Test @Config(qualifiers = "tr-rTR-w360dp-h700dp", fontScale = 1.3f) fun norWithLargerLetters() {
        isLongestQuestion()
        phone.onNodeWithTag("welcome").assertDoesNotExist()
        theAnswerNeedsNoScrolling(700)
    }
    @Test @Config(qualifiers = "tr-rTR-w360dp-h912dp", fontScale = 1.3f) fun largerLettersHaveTheHiveOnAHigherGlass() {
        isLongestQuestion()
        phone.onNodeWithTag("welcome").assertIsDisplayed()
        theAnswerNeedsNoScrolling(912)
    }

    @Test @Config(qualifiers = "en-rUS-w360dp-h690dp") fun onALowGlassThereIsNoHive() { isQuestion(); phone.onNodeWithTag("welcome").assertDoesNotExist() }

    /** What has gone wrong has the room of the hive, and the buttons move when it comes or goes: the yes is pale until the page has stood a moment. */
    @Test fun aNoticeTakesThePlaceOfTheHiveAndTheYesWaits() {
        fun yes() = phone.onNodeWithText("Pair")
        fun settles() { phone.mainClock.advanceTimeBy(700); phone.waitForIdle() }
        fun seen() = listOf("welcome", "notice").map { phone.onAllNodesWithTag(it).fetchSemanticsNodes().size }
        isQuestion()
        settles()
        phone.mainClock.autoAdvance = false
        fun moves(what: String, run: () -> Unit) {
            yes().assertIsEnabled()
            val before = seen()
            phone.runOnUiThread(run)
            // While the clock stands, the page hears of it only here.
            phone.waitForIdle()
            phone.mainClock.advanceTimeBy(100)
            assertNotEquals("$what: nothing has changed on the glass, or this shows nothing", before, seen())
            try { yes().assertIsNotEnabled() } catch (e: AssertionError) { throw AssertionError("$what: a thumb on its way to the no meets the yes", e) }
            settles()
            yes().assertIsEnabled()
        }
        moves("a failure comes") { model.read("nothing of ours") }
        phone.onNodeWithTag("welcome").assertDoesNotExist()
        moves("it goes, and the same link comes anew") { model.open(link) }
        phone.onNodeWithTag("welcome").assertIsDisplayed()
        moves("a notice comes") { model.unsigned(NoSignature(NoSignature.Why.NO_SCREEN_LOCK)) }
        phone.onNodeWithTag("welcome").assertDoesNotExist()
        phone.onNodeWithTag("notice").assertExists()
        moves("it goes too") { model.open(link) }
        phone.onNodeWithTag("welcome").assertIsDisplayed()
    }

    @Test @Config(fontScale = 2f) fun inTheLargestLettersThereIsNoHive() { isQuestion(); phone.onNodeWithTag("welcome").assertDoesNotExist() }
}
