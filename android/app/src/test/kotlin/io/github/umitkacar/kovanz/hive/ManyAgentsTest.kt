package io.github.umitkacar.kovanz.hive

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.happened.HappenedPage
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.share.SharePage
import io.github.umitkacar.kovanz.share.Shared
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A computer with 120 agents in 14 sessions, read anew every three seconds. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class ManyAgentsTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var reading by mutableStateOf(HiveReading())
    private var question by mutableStateOf(false)
    private val opened = mutableListOf<String>()

    /** The answer of the contract with as many agents: [asks] and [failed] of them wait. [change] gets the panes by their number. */
    private fun answer(asks: Set<Int> = (0 until 9).map { it * 13 }.toSet(), failed: Set<Int> = setOf(5, 45, 85), change: (List<JSONObject>) -> Unit = {}): Reply {
        val body = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONObject("reply").getJSONObject("body")
        val data = body.getJSONObject("data")
        val (works, waits) = data.getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").run { getJSONObject(0).toString() to getJSONObject(1).toString() }
        fun state(n: Int) = when { n in asks -> "blocked"; n in failed -> "unknown"; n % 3 == 0 -> "done"; n % 3 == 1 -> "working"; else -> "idle" }
        val panes = List(120) { n ->
            JSONObject(if (n in asks) waits else works).put("id", "%$n").put("name", "agent $n").put("window", "0 w").put("task", "").put("attention", false).put("state", state(n)).apply {
                if (n in failed) put("detail", "last_turn_failed")
                getJSONObject("reach").put("pin", "1.2.3.4.$n").put("process", "$n.1").put("done_ms", if (n % 3 == 0) 1_797_800_000_000 else JSONObject.NULL)
            }
        }
        change(panes)
        // One session holds a third of them.
        var first = 0
        val sessions = (listOf(40) + List(12) { 6 } + 8).mapIndexed { i, size -> JSONObject().put("session", "session $i").put("id", "$$i").put("panes", JSONArray(panes.subList(first, first + size))).also { first += size } }
        fun place(n: Int) = if (n < 40) 0 else minOf(1 + (n - 40) / 6, 13)
        data.put("sessions", JSONArray(sessions)).getJSONObject("inbox").put("complete", true).put("errors", JSONArray()).put("items", JSONArray((asks.sorted() + failed.sorted() + (0 until 120).filter { it % 3 == 0 && it !in asks && it !in failed }).map { n ->
            JSONObject(mapOf("kind" to "pane", "session" to "session ${place(n)}", "id" to "%$n", "name" to "agent $n", "state" to if (n in asks) "blocked" else if (n in failed) "turn failed" else "done"))
        }))
        return Reply.read(200, body.toString().toByteArray())
    }
    private var atMs = 0L
    /** Each one a little later, as on a phone. */
    private fun HiveReading.next(reply: Reply) = read(Session.all(reply), ++atMs, inbox = Inbox.of(reply))
    private fun reads(reply: Reply) = phone.runOnIdle { reading = reading.next(reply) }
    /** The first one, before there is a page: runOnIdle would wait two seconds for one. */
    private fun begins(reply: Reply) = phone.runOnUiThread { reading = reading.next(reply) }

    private fun draws(page: @Composable () -> Unit) { begins(answer()); phone.setContent { HiveTheme { page() } } }
    private fun list() = draws { AgentList(reading) { session, pane, name -> opened += "${session.id} ${pane.id} $name" } }
    private fun hive() = draws {
        HivePage(reading, HiveStory().read(reading.sessions, 0), if (question) ({ Text("a question", Modifier.height(200.dp)) }) else null, others = {}, isStill = true, clock = { 0L }) { session, pane, name -> opened += "${session.id} ${pane.id} $name" }
    }
    private fun inbox() = draws { InboxPage(reading) { _, _ -> } }

    private fun place(words: String): Float { phone.waitForIdle(); return phone.onNodeWithText(words).fetchSemanticsNode().positionInRoot.y }
    /** Whoever reads these [words] far down has them at the same place of the glass after [what]. */
    private fun staysAt(words: String, what: () -> Unit) {
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(words))
        val before = place(words)
        what()
        assertEquals(words, before, place(words), 1f)
    }

    @Test fun whoeverReadsTheInboxStaysWhereTheyAre() {
        inbox()
        staysAt("agent 99") { reads(answer(asks = (0 until 9).map { it * 13 }.toSet() + setOf(1, 2, 4))) }
    }

    /** The row at the very top begins to ask, and stands at the head of the page then. The reader stays with the others. */
    @Test fun nobodyIsTakenAlongToTheHead() {
        inbox()
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("agent 99"))
        val seen = (0 until 120 step 3).filter { count("agent $it") > 0 }
        reads(answer(asks = (0 until 9).map { it * 13 }.toSet() + seen.first()))
        phone.waitForIdle()
        assertEquals("those below are still on the glass", 1, count("agent ${seen[2]}"))
        phone.onNodeWithText("Waiting for you").assertDoesNotExist()
    }
    private fun count(words: String, isPart: Boolean = false) = phone.onAllNodes(hasText(words, substring = isPart)).fetchSemanticsNodes().size

    @Test fun whoeverReadsTheListStaysWhereTheyAre() {
        list()
        staysAt("agent 100") { phone.runOnIdle { reading = reading.lost() } }
        reads(answer())
        staysAt("agent 100") { reads(answer { panes -> for (n in 3..5) panes[n].put("agent", JSONObject.NULL) }) }
    }

    @Test fun whoeverLooksAtACombStaysThereWhenAQuestionComes() {
        hive()
        staysAt("session 9") { phone.runOnIdle { question = true } }
        staysAt("session 9") { phone.runOnIdle { question = false } }
    }

    /** She stands above the glass, does something new and goes to the head, and three others come there with her. */
    @Test fun whoeverReadsWhatHappenedStaysWhereTheyAre() {
        fun row(n: Int, at: Long) = JSONObject(mapOf("name" to "agent $n", "pin" to "1.2.3.4.$n", "process" to "$n.1", "pane" to "%$n", "session" to "session", "finished" to 1, "finished_ms" to at, "asked" to 0)).put("asked_ms", JSONObject.NULL).put("began_ms", JSONObject.NULL).put("ended_ms", JSONObject.NULL)
        var rows = (0 until 60).map { row(it, 1_797_800_000_000 - it * 1_000) }
        val room = HappenedRoom(ComputerWays { _ ->
            val body = JSONObject(File(System.getProperty("kovanz.contract")!!, "happened.json").readText()).getJSONObject("reply").getJSONObject("body")
            body.getJSONObject("data").put("agents", JSONArray(rows))
            Reply.read(200, body.toString().toByteArray())
        }, null, {})
        draws { HappenedPage(room, reading, null, { _, _ -> }, {}) {} }
        phone.waitUntil(20_000) { room.told != null }
        staysAt("agent 50") {
            rows = listOf(70, 71, 72, 20).map { row(it, 1_797_800_100_000) } + rows.filterNot { it.getString("name") == "agent 20" }
            phone.waitUntil(20_000) { phone.mainClock.advanceTimeBy(3_000); room.told!!.rows.size == 63 }
        }
    }

    @Test fun whoeverChoosesWhereItGoesStaysWhereTheyAre() {
        draws { SharePage(Shared("words"), "test-host", reading, null, {}, { _, _, _ -> }, {}) }
        staysAt("agent 100") { reads(answer { panes -> for (n in 3..5) panes[n].put("agent", JSONObject.NULL) }) }
    }

    /** The first thing on the page is what has just come there. */
    @Test fun whoeverStandsAtTheHeadSeesTheNotice() {
        list()
        phone.runOnIdle { reading = reading.lost() }
        phone.waitForIdle()
        phone.onNodeWithTag("old").assertIsDisplayed()
    }

    @Test fun whoeverStandsAtTheHeadOfTheHiveSeesItToo() {
        hive()
        phone.runOnIdle { reading = reading.lost() }
        phone.waitForIdle()
        phone.onNodeWithTag("old").assertIsDisplayed()
    }

    @Test fun onlyWhatIsOnTheGlassIsComposed() {
        begins(answer())
        val rows = composed { phone.setContent { HiveTheme { AgentList(reading) { _, _, _ -> } } }; phone.waitForIdle() }.getValue("CellBee")
        assertTrue("$rows rows", rows in 5..20)
    }

    /** The same answer once more, and one with another word of one agent. */
    @Test fun inTheListOnlyWhoHasChangedIsComposedAnew() {
        list()
        phone.waitForIdle()
        fun anew(reply: Reply) = composed { reads(reply); phone.waitForIdle() }
        val same = anew(answer())
        assertTrue("the page itself has the new reading: $same", "AgentList" in same)
        assertEquals(null, same["AgentRow"])
        assertEquals("the row, and what is drawn in it", 2, anew(answer { it[2].put("task", "tidies up") })["AgentRow"])
        phone.onNodeWithText("agent 2").performClick()
        assertEquals("the others lead there as well", listOf("$0 %2 agent 2"), opened)
    }

    @Test fun inTheCombOnlyWhoHasChangedIsComposedAnew() {
        hive()
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("session 0"))
        phone.waitForIdle()
        fun anew(reply: Reply) = composed { reads(reply); phone.waitForIdle() }
        val same = anew(answer())
        assertTrue("the page itself has the new reading: $same", "HivePage" in same)
        assertEquals(null, same["AgentCell"])
        assertEquals(1, anew(answer { it[2].put("task", "tidies up") })["AgentCell"])
    }

    /** The next answer says no more than that nothing is new. */
    private fun nothingNew() = composed { phone.runOnIdle { reading = reading.again(2, 2, agedMs = 3_000) }; phone.waitForIdle() }
    private fun readsAnew(reply: Reply) { phone.runOnIdle { reading = HiveReading().read(Session.all(reply), 1, 1, Inbox.of(reply)) }; phone.waitForIdle() }

    @Test fun whileNothingIsNewTheListIsNotComposed() { list(); phone.waitForIdle(); assertEquals(emptyMap<String, Int>(), nothingNew()) }
    @Test fun whileNothingIsNewTheCombIsNotComposed() { hive(); phone.waitForIdle(); assertEquals(emptyMap<String, Int>(), nothingNew()) }

    /** How long ago somebody finished goes on, and nothing beside it. */
    @Test fun whileNothingIsNewOnlyTheAgesGoOn() {
        inbox()
        readsAnew(answer())
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("agent 99"))
        assertTrue(count("17 min, 29 sec", isPart = true) > 0)
        val same = nothingNew()
        assertTrue("the page itself stays: $same", "InboxPage" !in same)
        assertEquals(0, count("17 min, 29 sec", isPart = true))
        assertTrue(count("17 min, 32 sec", isPart = true) > 0)
        // More than an hour ago: hours and minutes are said, and three seconds change no word.
        readsAnew(answer { panes -> panes.map { it.getJSONObject("reach") }.filterNot { it.isNull("done_ms") }.forEach { it.put("done_ms", 1_797_801_049_288 - 65 * 60_000) } })
        assertTrue(count("1 hr, 5 min", isPart = true) > 0)
        assertEquals(emptyMap<String, Int>(), nothingNew())
    }

    @Test fun whoeverIsAsBeforeIsTheSameObject() {
        val first = HiveReading().next(answer())
        val again = first.next(answer { it[41].put("task", "tidies up") })
        assertSame(first.sessions[0], again.sessions[0])
        assertNotSame(first.sessions[1], again.sessions[1])
        assertSame(first.sessions[1].panes[0], again.sessions[1].panes[0])
        assertEquals("tidies up", again.sessions[1].panes[1].task)
        assertEquals("what is shown is the new answer", Session.all(answer { it[41].put("task", "tidies up") }), again.sessions)
    }

    /** No computer should say one twice, and the app does not fall over it. */
    @Test fun whoeverIsNamedTwiceStandsThereTwice() {
        begins(answer { it[1].put("id", "%0") })
        val twice = reading.copy(sessions = reading.sessions.take(2) + reading.sessions[1], inbox = reading.inbox!!.run { copy(items = items.take(2) + items.take(2)) })
        phone.runOnUiThread { reading = twice }
        var page by mutableStateOf(0)
        phone.setContent { HiveTheme { when (page) { 0 -> AgentList(reading) { _, _, _ -> }; 1 -> HivePage(reading, HiveStory(), null, others = {}, isStill = true, clock = { 0L }) { _, _, _ -> }; else -> InboxPage(reading) { _, _ -> } } } }
        for (n in 0..2) { phone.runOnIdle { page = n }; phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(if (n < 2) "session 1" else "agent 13")) }
    }

    /** Once as an agent and once as a shell of the same session, right below her. */
    @Test fun whoeverIsAlsoAShellStandsThereTwice() {
        begins(answer { it[45].put("id", "%44").put("agent", JSONObject.NULL) })
        phone.setContent { HiveTheme { AgentList(reading) { _, _, _ -> } } }
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("1 other pane"))
        phone.onNodeWithText("1 other pane").performClick()
        phone.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("shell"))
        assertEquals("she, and the shell with her id", 2, count("agent 44"))
    }
}
