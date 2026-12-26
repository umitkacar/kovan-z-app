package io.github.umitkacar.kovanz.hive

import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The question came by the hook of Claude Code, and KOVAN has not read it on her screen: it still calls her "working". */
@RunWith(RobolectricTestRunner::class)
class WhoeverHasAQuestionCallsTest {
    /** The answer of the contract. Its second agent, "%1", has the question. [listed]: what KOVAN's own list says. */
    private fun answer(state: String = "working", vararg listed: JSONObject, change: (JSONObject) -> Unit = {}): Reply {
        val body = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONObject("reply").getJSONObject("body")
        val data = body.getJSONObject("data")
        data.getJSONObject("inbox").put("items", JSONArray(listed.toList()))
        change(data.getJSONArray("sessions").getJSONObject(0).getJSONArray("panes").getJSONObject(1).put("state", state).put("attention", false))
        return Reply.read(200, body.toString().toByteArray())
    }
    private fun item(id: String, state: String) = JSONObject(mapOf("kind" to "pane", "session" to "demo", "id" to id, "state" to state, "age_ms" to 180_000))
    private fun read(reply: Reply, before: HiveReading = HiveReading()) = before.read(Session.all(reply), 1, inbox = Inbox.of(reply))
    private fun HiveReading.rows() = inbox!!.items.map { it.id to it.state }

    @Test fun sheIsInTheHiveTheHeadlineAndTheInbox() {
        for (state in listOf("working", "idle", "done", "unknown")) {
            val now = read(answer(state))
            val call = HiveCall.next(null, now.sessions)
            assertEquals(state, listOf("%1", "Run this command?", 0), listOf(call?.pane, call?.asks, call?.others))
            assertNotNull("with her card", call?.question)
            assertEquals("the other one works", HiveStory.Tally(waiting = 1, working = 1), HiveStory().read(now.sessions, 0).tally)
            assertEquals(PaneLook.NEEDS_YOU, now.sessions.single().panes[1].look)
            assertEquals(1 to listOf("%1" to "blocked"), now.inbox!!.waiting to now.rows())
            assertEquals("a tap leads to her", "%1", now.page(now.inbox.items.single())?.second?.id)
        }
        val unread = read(answer { it.getJSONObject("reach").getJSONObject("question").remove("hash") })
        assertEquals("a question that this app cannot read is one", 1 to 1, HiveCall.count(unread.sessions) to unread.inbox!!.waiting)
        assertTrue("and everybody is known", HiveCall.isWhole(unread.sessions))
    }

    @Test fun sheGoesWithHerQuestion() {
        val asks = read(answer())
        val then = read(answer { it.getJSONObject("reach").put("question", JSONObject.NULL) }, asks)
        assertNull(HiveCall.next(HiveCall.next(null, asks.sessions), then.sessions))
        assertEquals(emptyList<Any>(), then.rows())
        assertEquals(HiveStory.Tally(working = 2), HiveStory().read(asks.sessions, 0).read(then.sessions, 3_000).tally)
    }

    @Test fun nobodyStandsThereTwice() {
        val both = read(answer("blocked", item("%0", "done"), item("%1", "blocked")))
        assertEquals(listOf("%0" to "done", "%1" to "blocked"), both.rows())
        assertEquals("KOVAN's own row stays as it is", 180_000L, both.inbox!!.items[1].ageMs)
        for (state in listOf("done", "unsent input")) {
            val now = read(answer(listed = arrayOf(item("%1", state), item("%0", "turn failed"))))
            assertEquals("$state: she comes behind who waited before", listOf("%0" to "turn failed", "%1" to "blocked"), now.rows())
            assertNull("that was the time of something else", now.inbox!!.items[1].ageMs)
            assertEquals(emptyList<Any>(), now.news)
        }
        val failed = read(answer(listed = arrayOf(item("%1", "turn failed"), item("%0", "done"))))
        assertEquals("she waited already, and now for an answer", listOf("%1" to "blocked", "%0" to "done"), failed.rows())
        assertNull("and not since then", failed.inbox!!.items[0].ageMs)
    }

    /** KOVAN has read it on her screen, and its list is of the moment before. */
    @Test fun whoeverWaitsForKovanIsInTheListToo() {
        val now = read(answer("blocked", item("%0", "done")) { it.remove("reach") })
        assertEquals(listOf("%0" to "done", "%1" to "blocked"), now.rows())
    }

    /** Her last turn has ended in an error, and KOVAN's list is of the moment before. */
    @Test fun whoseTurnHasFailedIsInTheListToo() {
        fun failed(vararg listed: JSONObject) = read(answer("unknown", *listed) { it.put("detail", "last_turn_failed").remove("reach") })
        assertEquals(listOf("%0" to "done", "%1" to "turn failed"), failed(item("%0", "done")).rows())
        assertEquals("she is no news as long as she waits", listOf("%1" to "turn failed"), failed(item("%1", "done")).rows())
        val told = failed(item("%1", "turn failed"))
        assertEquals("KOVAN has her already", listOf("%1" to "turn failed"), told.rows())
        assertEquals("and knows since when", 180_000L, told.inbox!!.items.single().ageMs)
        assertEquals("she looks as she does in the hive", PaneLook.FAILED, told.inbox!!.items.single().look)
        val asked = failed(item("%1", "blocked"))
        assertEquals("she no longer asks", listOf("%1" to "turn failed"), asked.rows())
        assertNull(asked.inbox!!.items.single().ageMs)
    }

    /** One that only shows has no reach, and one of before has no question in it. Without a list of KOVAN there is none. */
    @Test fun withoutAQuestionNothingIsDifferent() {
        for (change in listOf<(JSONObject) -> Unit>({ it.remove("reach") }, { it.getJSONObject("reach").remove("question") })) {
            val reply = answer("working", item("%0", "done"), change = change)
            val now = read(reply)
            assertEquals(Pane.State.WORKING, now.sessions.single().panes[1].state)
            assertNull(HiveCall.next(null, now.sessions))
            assertEquals(Inbox.of(reply), now.inbox)
        }
        assertNull(HiveReading().read(Session.all(answer()), 1).inbox)
    }
}
