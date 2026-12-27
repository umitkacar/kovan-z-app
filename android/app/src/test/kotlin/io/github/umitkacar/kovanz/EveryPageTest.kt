package io.github.umitkacar.kovanz

import android.content.ClipData
import android.net.Uri
import android.view.DragEvent
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.OpeningRun
import io.github.umitkacar.kovanz.link.AppModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.DragEventBuilder

/**
 * Every page of the app that the sample has, for the ear, the eye and the hand ([PageCheck]): by day and by night, and with the
 * largest letters in both languages; on a wide glass, where two of them stand beside each other. All that is wrong is named at once, with its page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryPageTest {
    init { Joy.opening = { OpeningRun.Kind.NONE } }
    @get:Rule val phone = createAndroidComposeRule<MainActivity>()
    private val check by lazy { PageCheck(phone) }
    private val notReached = mutableListOf<String>()
    /** Each with its reason. The rule of the check stays as it is. */
    private val onPurpose by lazy {
        listOf(
            OnPurpose(null, PageCheck.Kind.SAME_NAME, "2 places: ${say(R.string.hive)}", "The place below and the way to look at it, as on the iPhone. One is a tab, the other one of two in the group Layout, and both say so."),
            OnPurpose("the search in the hive", PageCheck.Kind.ORDER, "(states to hits)", "The field and the states stand below the rows, by the thumb, and are heard before them: whoever hears the page types first."),
            OnPurpose("nobody is found", PageCheck.Kind.ORDER, "(states to hits)", "The field and the states stand below the rows, by the thumb, and are heard before them: whoever hears the page types first."),
        ) + tasksInACell.map { OnPurpose("the hive", PageCheck.Kind.CUT, it, "A cell has one line for what she works on, in letters of 11 and no smaller, as on the iPhone. The ear gets it whole, and a touch opens her page.") }
    }
    /** What they work on in the sample, where it is longer than its line. Her name and how she is are never cut there. */
    private val tasksInACell = listOf("PR", "Splitting the work", "Running the tests", "Reading a change")

    private fun say(@StringRes words: Int) = phone.activity.getString(words)
    private fun isThere(what: SemanticsMatcher) = phone.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()
    private fun waitsFor(what: SemanticsMatcher) = phone.waitUntil(20_000) { phone.mainClock.advanceTimeBy(100); phone.waitForIdle(); isThere(what) }
    private fun waitsFor(tag: String) = waitsFor(hasTestTag(tag))
    private fun back() { phone.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }; phone.waitForIdle() }

    /** By the action and not by the finger: whether a finger finds the place is asked by the check. */
    private fun press(what: SemanticsMatcher) {
        val place = what and hasClickAction()
        // On a wide glass the list and the talk beside it both move. The one of the two that has no such place says so with an error.
        val lists = phone.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes()
        for (i in lists.indices) if (lists[i].root == lists.last().root && !isThere(place)) try { phone.onAllNodes(hasScrollToNodeAction())[i].performScrollToNode(place) } catch (_: AssertionError) {}
        phone.onAllNodes(place).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        phone.waitForIdle()
    }
    private fun press(@StringRes words: Int) = press(hasText(say(words)) or hasContentDescription(say(words)))
    private fun press(tag: String) = press(hasTestTag(tag))

    /** The search has places of its own under the same tag. */
    private val home by lazy { hasTestTag("places") and hasAnyDescendant(hasText(say(R.string.tab_inbox))) }
    private fun goesHome() {
        for (n in 1..6) if (!isThere(home)) back()
        press(R.string.hive)
    }

    /** One page that cannot be reached does not hide what is wrong with the others. */
    private fun page(name: String, isPage: Boolean = true, way: () -> Unit) {
        try { goesHome(); way(); check.look(name, isPage) } catch (e: Throwable) { notReached += "$name: ${e.withItsWay()}" }
    }
    private fun her(name: String) { press(R.string.list); press(hasTestTag("agent") and hasText(name)); waitsFor("title") }
    private fun talk(name: String) { her(name); press(R.string.talk) }
    /** A finger holds a file over the field and does not let it go. */
    private fun holdsAFile() {
        val at = phone.onNodeWithTag("field").fetchSemanticsNode().boundsInRoot.center
        val clip = ClipData.newRawUri("", Uri.parse("content://documents/a.txt"))
        val drawn = (phone.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)
        for (step in listOf(DragEvent.ACTION_DRAG_STARTED, DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION))
            phone.runOnIdle { drawn.dispatchDragEvent(DragEventBuilder.newBuilder().setAction(step).setX(at.x).setY(at.y).setClipDescription(clip.description).build()) }
    }
    private fun more(name: String) { her(name); press("more") }
    private fun changes() { more("ios-builder"); press(R.string.changes_in_this_folder); waitsFor("file") }

    private fun begins() {
        phone.waitUntil(20_000) { phone.waitForIdle(); ViewModelProvider(phone.activity)[AppModel::class.java].isKnown }
        phone.waitForIdle()
    }

    private fun walk() {
        begins()
        check.look("the first page")
        phone.waitsForTheSample()
        page("the hive") {}
        page("a code that was opened") { phone.runOnUiThread { ViewModelProvider(phone.activity)[AppModel::class.java].open(CODE) } }
        page("the list") { press(R.string.list) }
        page("the search in the hive") { press("finds"); phone.onNodeWithTag("wanted").performTextInput("e"); waitsFor("hits") }
        page("nobody is found") { press("finds"); phone.onNodeWithTag("wanted").performTextInput("zzz"); waitsFor("nobody") }
        page("the Inbox") { press(R.string.tab_inbox) }
        page("what happened") { press(R.string.tab_inbox); press(R.string.what_happened); waitsFor("did") }
        page("a new agent") { press("begins"); waitsFor(hasText(say(R.string.start))) }
        page("the tasks") { press(R.string.tasks); waitsFor("tasks") }
        page("a new task") { press(R.string.tasks); waitsFor("tasks"); press(R.string.new_task); waitsFor("project") }
        page("the settings") { press(R.string.settings) }
        page("music and sounds") { press(R.string.settings); press(R.string.music_and_sounds) }
        page("what the bees say") { press(R.string.settings); press(R.string.music_and_sounds); press(R.string.what_the_bees_say) }
        page("the help") { press(R.string.settings); press(R.string.help); press(R.string.computer_does_not_answer) }
        page("the licences") { press(R.string.settings); press(R.string.open_source_licences) }
        page("her terminal") { her("ios-builder") }
        page("her talk") { talk("ios-builder") }
        page("her talk, with a file over the field") { talk("help-desk"); check.lights("her talk, with a file over the field", phone.onNodeWithTag("open")) { holdsAFile() } }
        page("a talk with a file") { talk("docs-writer") }
        page("her question") { talk("release-notes") }
        page("the file she gave") { talk("docs-writer"); press("given"); waitsFor("given-page") }
        page("her words for another agent") { talk("docs-writer"); press(R.string.give_to_another); waitsFor("give") }
        page("the search") { talk("docs-writer"); press("searches"); waitsFor("search") }
        page("what else can be done", isPage = false) { more("ios-builder") }
        page("before she is closed", isPage = false) { more("code-review"); press(R.string.close_this_agent); waitsFor("ending") }
        page("what she has changed") { changes() }
        page("a changed file") { changes(); press("file"); waitsFor("line") }
        check.isRight(onPurpose, notReached, texts = 200, steps = 200)
    }

    /** On a wide glass a page stands beside the list, and the row that it belongs to has a ground of its own. */
    private fun walkBeside() {
        begins()
        phone.waitsForTheSample()
        page("the list beside her") { her("ios-builder") }
        for (name in listOf("release-notes", "docs-writer", "help-desk")) page("the list beside $name") { talk(name) }
        page("the Inbox beside her") { talk("release-notes"); press(R.string.tab_inbox) }
        check.isRight(onPurpose, notReached, texts = 50, steps = 50)
    }

    private companion object { val CODE = "kovan://pair?v=1&host=192.0.2.20&port=8765&fp=${"ab".repeat(32)}&code=${"A".repeat(43)}&name=my-computer" }

    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-notnight-xhdpi") fun byDay() = walk()
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-night-xhdpi") fun byNight() = walk()
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land-notnight-xhdpi") fun besideEachOtherByDay() = walkBeside()
    @Test @Config(qualifiers = "en-rUS-w1000dp-h700dp-land-night-xhdpi") fun besideEachOtherByNight() = walkBeside()
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-notnight-xhdpi", fontScale = 2f) fun withTheLargestLetters() = walk()
    @Test @Config(qualifiers = "tr-rTR-w400dp-h800dp-night-xhdpi", fontScale = 2f) fun withTheLargestLettersInTurkish() = walk()
}
