package io.github.umitkacar.kovanz.link

import android.animation.ValueAnimator
import android.app.Application
import android.os.Looper
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.LowGlass
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.colourOf
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.endsWithItsTest
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.keyboard
import io.github.umitkacar.kovanz.layoutOf
import io.github.umitkacar.kovanz.touch
import java.time.Duration
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val model by lazy { AppModel(app, keys).endsWithItsTest() }
    private val link = "kovan://pair?v=1&host=192.168.0.20&port=8765&fp=${"ab".repeat(32)}&code=${"A".repeat(43)}&name=my-computer"

    private fun animations(areOn: Boolean) {
        ReflectionHelpers.callStaticMethod<Any?>(ValueAnimator::class.java, "setDurationScale", ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, if (areOn) 1f else 0f))
    }
    @After fun asBefore() { animations(areOn = true) }

    private fun runs(pairing: AppModel.Pairing) = phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Running(pairing) {} } } }
    private lateinit var colors: Palette
    private fun page() = phone.setContent { InTheLanguageOfTheTexts { HiveTheme { colors = LocalPalette.current; PairScreen(model) } } }
    private fun wheel() = phone.onNodeWithTag("wheel", useUnmergedTree = true)
    private fun dots() = wheel().captureToImage().toPixelMap().buffer.toList()

    private fun hearsTheWordsAlone(words: String) {
        phone.onNodeWithText(words).assertIsDisplayed()
        wheel().assertIsDisplayed()
        phone.onNodeWithTag("turns", useUnmergedTree = true).assertExists()
        val wheels = phone.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals("the ear hears what goes on, and no wheel", 0, wheels)
    }

    @Test fun whoHasUnpairedReadsWhatStopsTheMessages() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { NoticeCard(Notice(R.string.cut_off_there_too, mayStillGo = true, isStoppedThere = true)) } } }
        for (words in listOf("Messages that your computer already has", "kovan-app revoke on the computer stops them.")) phone.onNodeWithText(words, substring = true).assertExists()
    }

    @Test fun aWheelTurnsWhileItPairs() { runs(AppModel.Pairing()); hearsTheWordsAlone("Pairing…") }

    @Test fun aWheelTurnsWhileTheComputerIsNotReached() {
        runs(AppModel.Pairing(waitsForNetwork = true))
        hearsTheWordsAlone("The computer cannot be reached yet. Hive-Z keeps trying for up to a minute.")
    }

    @Test fun aWheelTurnsWhileThePhoneWaitsForTheYesAtTheComputer() { runs(AppModel.Pairing(code = "123456")); hearsTheWordsAlone("Confirm on your computer") }

    /** The digits as they stand on the glass, row for row, and how large their letters are there. None of them loses a part. */
    private fun digits(): Pair<List<String>, Float> {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { Box(Modifier.padding(16.dp)) { Running(AppModel.Pairing(code = "482913")) {} } } } }
        phone.onNodeWithContentDescription("Confirmation code 4 8 2 9 1 3").assertExists("the ear hears all six as one")
        val all = "482913".map { digit ->
            phone.isWhole("$digit")
            val node = phone.onNodeWithText("$digit", useUnmergedTree = true)
            Triple("$digit", node.fetchSemanticsNode().boundsInRoot, phone.layoutOf(node).layoutInput.run { with(density) { style.fontSize.toPx() } / density.density })
        }
        val rows = all.groupBy { (_, place, _) -> place.top }.toSortedMap().values.map { row -> row.sortedBy { (_, place, _) -> place.left }.joinToString("") { it.first } }
        return rows to all.map { it.third }.distinct().single()
    }
    private val large = 58f

    /** They are held against the window of the computer. Whoever needs the largest letters gets them as large as on the iPhone: each half has a row. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun inTheLargestLettersTheDigitsAreLargeAndWhole() = assertEquals(listOf("482", "913") to large, digits())
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp", fontScale = 1.5f) fun soTheyAreFromTheFirstOfTheLargeStepsOn() = assertEquals(listOf("482", "913") to large, digits())
    /** Narrower no window of Android becomes. */
    @Test @Config(qualifiers = "en-rUS-w220dp-h640dp", fontScale = 2f) fun andInTheNarrowestWindow() = assertEquals(listOf("482", "913") to large, digits())
    /** A phone on its side has room for all six beside each other, and none for a second row. */
    @Test @Config(qualifiers = "en-rUS-w640dp-h320dp-land", fontScale = 2f) fun onItsSideTheyStandInOneRow() = assertEquals(listOf("482913") to large, digits())
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp") fun inUsualLettersTheyStandInOneRow() = assertEquals(listOf("482913") to 28f, digits())

    /** The page can stand anywhere when they come, and a phone on its side is low. Neither the clock nor the buttons of the phone lie over them. */
    @Test @Config(qualifiers = "en-rUS-w320dp-h640dp", fontScale = 2f) fun theDigitsComeOntoTheGlassByThemselves() {
        val (page, foot) = 300 to 48
        var pairing by mutableStateOf(AppModel.Pairing())
        // As in the app: the page reaches under the bars of the phone, and has asked for them long before the digits come. Whoever asks later than the test phone says it gets none.
        var kept = 0
        phone.runOnUiThread { phone.activity.enableEdgeToEdge() }
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { kept = WindowInsets.safeDrawing.getBottom(LocalDensity.current); Column(Modifier.height(page.dp).verticalScroll(rememberScrollState())) { Spacer(Modifier.height(700.dp)); Running(pairing) {} } } } }
        phone.keyboard(foot)
        assertEquals("the page knows what the phone keeps", foot, kept)
        phone.runOnIdle { pairing = AppModel.Pairing(code = "482913") }
        phone.waitForIdle()
        for (digit in "482913") phone.onNodeWithText("$digit", useUnmergedTree = true).fetchSemanticsNode().run {
            assertEquals("a part of $digit is out of sight", size.height.toFloat(), boundsInRoot.height, 1f)
            assertTrue("$digit lies under what the phone keeps: $boundsInRoot", boundsInRoot.top >= LowGlass.CLOCK && boundsInRoot.bottom <= page - foot)
        }
    }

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
        opensBesideOneOfThisName(link)
        phone.onNodeWithText("Bu adı taşıyan bir bilgisayar başka bir sertifika", substring = true).assertExists()
    }
    private fun opensBesideOneOfThisName(link: String) {
        Computers(app).write(PairedComputer(listOf(Address("192.168.0.21", 8765)), "cd".repeat(32), "0123456789abcdef", "my-computer", keys.make()))
        page()
        phone.waitUntil(10_000) { Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); model.paired.isNotEmpty() }
        phone.runOnUiThread { model.open(link) }
        phone.waitForIdle()
    }

    /** Coral says that an agent needs the person, and here none does: what is no code is red, and a warning is honey. */
    @Test fun noWordHereHasTheColourOfAnAgentWhoWaits() {
        opensBesideOneOfThisName("kovan://pair?v=9")
        assertEquals(colors.danger, phone.colourOf("The opened link is not a pairing code of your computer."))
        phone.runOnUiThread { model.open(link) }
        phone.waitForIdle()
        assertEquals(colors.honey, phone.colourOf("A computer of this name shows another certificate."))
        phone.mainClock.advanceTimeBy(700)
        phone.touch(phone.onNodeWithText("Pair").performScrollTo(), MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        phone.waitForIdle()
        assertEquals(colors.honey, phone.colourOf("Another app draws over this one. Close it, then allow."))
    }

    /** The frame is three dots wide here, so it has dots of its own colour alone. Coral among them would say that an agent needs the person. */
    private fun hasNoCoral(what: String, edge: Color) {
        phone.waitForIdle()
        val dots = phone.onRoot().captureToImage().toPixelMap().buffer.toSet()
        assertEquals(what, true to false, (edge.toArgb() in dots) to (colors.coral.toArgb() in dots))
    }
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp-xxhdpi") fun aFrameSaysHowBadItIs() {
        page()
        phone.runOnUiThread { model.unsigned(NoSignature(NoSignature.Why.NO_SCREEN_LOCK)) }
        hasNoCoral("a notice", colors.honey)
        phone.runOnUiThread { model.read("nothing of ours") }
        hasNoCoral("a failure", colors.danger)
    }
    /** One computer or two that nobody reaches, the last one open. What [ends] it is said on the page, and here comes whether the frame is red. */
    private fun isRed(isAlone: Boolean, listens: Boolean, words: String, ends: (PairedComputer) -> Unit): Boolean {
        val all = (if (isAlone) listOf(2) else listOf(1, 2)).map { n ->
            PairedComputer(listOf(Address("127.0.0.1", 1)), "a$n".repeat(32), "0123456789abcdef", "home $n", keys.make()).also {
                Computers(app).write(it)
                if (listens) Listening(app).run { prepare(it.key); assertTrue(begin(it.key)) }
            }
        }
        fun waits(isTrue: () -> Boolean) = phone.waitUntil(20_000) { Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); isTrue() }
        page()
        waits { model.isKnown && model.paired.size == all.size }
        phone.runOnUiThread { ends(all.last()) }
        waits { model.paired.size == all.size - 1 && (model.notice ?: model.failure) != null }
        assertEquals("alone it is a notice, beside another one a failure, or this shows nothing", isAlone, model.notice != null)
        phone.onNodeWithText(words, substring = true).assertIsDisplayed()
        phone.waitForIdle()
        return colors.danger.toArgb() in phone.onRoot().captureToImage().toPixelMap().buffer.toSet()
    }
    private fun losesItsKey(isAlone: Boolean) = MainScope().let { scope ->
        try { isRed(isAlone, listens = false, "This phone has lost its key and is no longer paired.") { keys.refusal = NoSignature.Why.LOST; scope.launch { model.follow(it) } } } finally { scope.cancel() }
    }
    private fun isNotTold(isAlone: Boolean): Boolean {
        val ears = SoftKeys()
        Listening.makeKeys = { ears }
        try { return isRed(isAlone, listens = true, "but the computer may still list it as listening.") { model.unpair(it) } } finally { Listening.makeKeys = { PhoneKeys.listening() } }
    }
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp-xxhdpi") fun aLostKeyIsRedWithOneComputer() = assertTrue("the pairing is over", losesItsKey(isAlone = true))
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp-xxhdpi") fun aLostKeyIsRedBesideAnotherComputer() = assertTrue("the pairing is over", losesItsKey(isAlone = false))
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp-xxhdpi") fun whatTheComputerWasNotToldIsHoneyWithOneComputer() = assertFalse("it was taken off as the person wished", isNotTold(isAlone = true))
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp-xxhdpi") fun whatTheComputerWasNotToldIsHoneyBesideAnotherOne() = assertFalse("it was taken off as the person wished", isNotTold(isAlone = false))
    @Test @Config(qualifiers = "en-rUS-w400dp-h900dp-xxhdpi") fun whoIsTakenOffTheListSeesItInRed() {
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { colors = LocalPalette.current; OffTheList {} } } }
        phone.onNodeWithText("The computer has taken this phone off its list.").assertIsDisplayed()
        hasNoCoral("off the list", colors.danger)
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
