package io.github.umitkacar.kovanz.answers

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.goesAndComesBack
import io.github.umitkacar.kovanz.hive.ComputerHive
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.hive.Look
import io.github.umitkacar.kovanz.hive.LookStore
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import java.io.File
import java.time.Duration
import kotlinx.coroutines.MainScope
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** From the card of a paired computer to the list in the Inbox, with the answers that stand in the contract. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class MyAnswersPageTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private fun reply(name: String): Reply {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply")
        return Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())
    }
    private val live = HiveReading().read(Session.all(reply("agents")), 1797801049282)
    private var reading by mutableStateOf(live)
    private val asked = mutableListOf<Call>()
    private val notes by lazy { TalkMemory(File(place.root, "talk")) }
    private val answers by lazy { MyAnswers(notes) }
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        val ways = ComputerWays { call -> asked += call; reply(call.path.removePrefix("/v2/")) }
        HerRoom(TalkRoom(agent, ways, notes, fileWay = ways, pauseMs = 1), ways, MainScope(), book = answers.of(agent) { reading.sessions.nameOf(agent) })
    }

    private fun show(look: Look = Look.LIST) {
        LookStore(phone.activity).look = look
        phone.setContent { HiveTheme { ComputerHive(reading, HiveStory().read(live.sessions, 1_000), HiveCall.next(null, live.sessions), "test-host", ::room, {}, {}, answers = answers) } }
    }
    private fun until(isTrue: () -> Boolean) = phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); isTrue() }
    private fun has(text: String) = phone.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun passes() = repeat(4) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); phone.waitForIdle() }
    private fun counts(text: String) = until { phone.onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false }
    private fun gives(word: String) {
        phone.onNodeWithText("work %1").performClick()
        until { has("Run this command?") }
        passes()
        counts(word)
        phone.onNodeWithText(word).performClick()
        until { answers.all.firstOrNull()?.fate == MyAnswer.Fate.ARRIVED }
    }
    private fun toTheInbox() { phone.onNodeWithContentDescription("Back").performClick(); phone.onNodeWithText("Inbox").performClick(); until { phone.onAllNodesWithTag("inbox").fetchSemanticsNodes().isNotEmpty() } }
    private fun toTheList() {
        toTheInbox()
        phone.onNodeWithTag("inbox").performScrollToNode(hasText(TITLE))
        phone.onNodeWithText(TITLE).performClick()
        until { phone.onAllNodesWithTag("my-answers").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun row() = phone.onNodeWithTag("answer")
    private fun words() = row().fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }

    @Test fun aYesOnHerPageStandsInTheListAndLeadsBackToHer() {
        show()
        gives("Allow")
        assertEquals("the card has sent it", listOf("/v2/answer"), asked.filter { it.method == "POST" }.map { it.path })
        toTheList()
        val words = words()
        assertEquals("work %1", words[0])
        assertEquals("Allowed · Bash", words[1])
        assertTrue(words[2], words[2].endsWith(" · Arrived"))
        assertEquals("the command stands nowhere here", emptyList<Any>(), phone.onAllNodesWithText("swift test", substring = true).fetchSemanticsNodes())
        row().assertHasClickAction()
        row().performClick()
        until { phone.onAllNodesWithTag("my-answers").fetchSemanticsNodes().isEmpty() }
        assertTrue("her page", has("Terminal") || has("Run this command?") || has("Talk"))
    }

    @Test fun aNoIsSaidAsANo() {
        show()
        gives("Deny")
        toTheList()
        assertEquals("Denied · Bash", words()[1])
    }

    @Test fun beforeTheFirstAnswerNoRowLeadsThere() {
        show()
        phone.onNodeWithText("Inbox").performClick()
        until { phone.onAllNodesWithTag("inbox").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(!has(TITLE))
    }

    /** That it did not arrive is known, and has another sign than what nobody knows. */
    @Test fun onlyWhatNobodyKnowsHasTheQuestionMark() =
        assertEquals(listOf(MyAnswer.Fate.UNKNOWN) to 3, MyAnswer.Fate.entries.filter { it.sign == R.drawable.ic_unsure } to MyAnswer.Fate.entries.map { it.sign }.toSet().size)

    /** The one of then: another agent can have her place by now, and nothing opens. */
    @Test fun whoeverHasGoneKeepsHerNameAndLeadsNowhere() {
        show()
        gives("Allow")
        phone.runOnIdle { reading = reading.copy(sessions = reading.sessions.map { one -> one.copy(panes = one.panes.filter { it.id != "%1" }) }) }
        phone.waitForIdle()
        if (phone.onAllNodesWithTag("inbox").fetchSemanticsNodes().isEmpty()) toTheList()
        assertEquals("work %1", words()[0])
        row().assertHasNoClickAction()
    }

    @Test fun allOfThemAreForgottenOnlyBehindAQuestion() {
        show()
        gives("Allow")
        toTheList()
        phone.onNodeWithTag("forget-all").performClick()
        until { has("Forget all your answers?") }
        assertEquals("nothing yet", 1, answers.all.size)
        phone.onNodeWithText("Cancel").performClick()
        phone.waitForIdle()
        assertEquals("a no keeps them", 1, answers.all.size)
        phone.onNodeWithTag("forget-all").performClick()
        until { has("Forget all your answers?") }
        until(::isLateYesThere)
        yes().performClick()
        until { answers.all.isEmpty() }
        assertEquals("and the disk", emptyList<File>(), File(place.root, "talk").walk().filter { it.isFile && "answers" in it.name }.toList())
        assertTrue(has("No answers from this phone"))
    }
    @Test fun whoeverComesBackIsNotAskedAboutThemAnyMore() {
        show()
        gives("Allow")
        toTheList()
        phone.onNodeWithTag("forget-all").performClick()
        until { has("Forget all your answers?") }
        phone.activityRule.scenario.goesAndComesBack()
        phone.waitForIdle()
        assertEquals(false to 1, has("Forget all your answers?") to answers.all.size)
    }
    /** The phone could not take the list away: nobody is let go with the belief that it is gone. */
    @Test fun whatCouldNotBeForgottenIsStillAskedAbout() {
        show()
        gives("Allow")
        toTheList()
        val file = File(place.root, "talk").walk().single { it.isFile && "answers" in it.name }
        assertTrue(file.delete() && File(file, "in-the-way").mkdirs())
        phone.onNodeWithTag("forget-all").performClick()
        until { has("Forget all your answers?") }
        until(::isLateYesThere)
        yes().performClick()
        phone.waitForIdle()
        assertEquals("the question and the list stay", true to 1, has("Forget all your answers?") to answers.all.size)
        assertTrue(File(file, "in-the-way").delete())
        yes().performClick()
        until { answers.all.isEmpty() && !has("Forget all your answers?") }
    }
    /** The one in the question stands behind the one of the page. */
    private fun yes() = phone.onAllNodesWithText("Forget all").let { all -> all[all.fetchSemanticsNodes().lastIndex] }
    private fun isLateYesThere() = phone.onAllNodesWithText("Forget all").fetchSemanticsNodes().last().config.contains(SemanticsProperties.Disabled).not()

    private companion object { const val TITLE = "Your answers from this phone" }
}
