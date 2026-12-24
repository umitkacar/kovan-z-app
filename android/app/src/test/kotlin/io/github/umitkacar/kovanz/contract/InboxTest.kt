package io.github.umitkacar.kovanz.contract

import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.ageText
import io.github.umitkacar.kovanz.hive.look
import java.io.File
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the Inbox may say, case by case as InboxNoticeTests of the iPhone app. */
@RunWith(RobolectricTestRunner::class)
class InboxTest {
    private fun inbox(json: String) = Inbox.of(JSONObject(json))

    @Test fun theOneOfTheContractIsEmptyAndWhole() {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("agents.json").readText()).getJSONObject("reply").getJSONObject("body")
        assertEquals(Inbox(emptyList(), emptyList(), true, 1797801049288), Inbox.of(Reply.read(200, reply.toString().toByteArray())))
        // A damaged one never hides the agents.
        reply.getJSONObject("data").put("inbox", JSONObject("""{"items":[{"kind":"pane"}]}"""))
        val damaged = Reply.read(200, reply.toString().toByteArray())
        assertNull(Inbox.of(damaged))
        assertEquals(1, Session.all(damaged).size)
    }

    @Test fun onlyAWholeReportCanSayThatNothingWaits() {
        assertTrue(inbox("""{"complete":true,"items":[],"errors":[]}""").isComplete)
        for (json in listOf("""{"complete":false,"items":[],"errors":["Pending handoffs unavailable."]}""", """{"complete":false,"items":[],"errors":[]}""", """{"items":[]}""",
            """{"complete":true}""", """{"complete":true,"items":null}""", """{"complete":true,"items":[],"errors":["Read failed"]}""", """{"complete":true,"items":[],"errors":[7]}""", """{"complete":true,"items":[],"errors":"x"}"""))
            assertFalse(json, inbox(json).isComplete)
        assertEquals(listOf("%1"), inbox("""{"complete":false,"items":[{"id":"%1","state":"blocked"}]}""").items.map { it.id })
    }

    /** Every state of KOVAN's table, and one that no table has yet. */
    @Test fun everyStateHasItsPlaceAndItsBee() {
        val report = inbox("""{"complete":true,"items":[{"id":"%1","kind":"pane","state":"blocked"},{"id":"%2","kind":"pane","state":"down"},
            {"id":"h1","kind":"handoff","state":"pending"},{"id":"h2","kind":"handoff","state":"assigning","needs_review":true},
            {"id":"h3","kind":"handoff","state":"expired","needs_review":true},{"id":"h4","kind":"handoff","state":"orphaned","needs_review":true},
            {"id":"%3","kind":"pane","state":"done"},{"id":"%4","kind":"pane","state":"turn failed"},{"id":"%7","kind":"pane","state":"done","needs_review":true},
            {"id":"%5","kind":"pane","state":"unsent input"},{"id":"%6","kind":"pane","state":"a word of tomorrow"}]}""")
        assertEquals(listOf("%1", "h1", "h2", "h3", "h4", "%4", "%7"), report.items.filter { it.isWaiting }.map { it.id })
        assertEquals(7, report.waiting)
        assertEquals(mapOf("%1" to PaneLook.Bee.CALLING, "%2" to PaneLook.Bee.NONE, "%3" to PaneLook.Bee.LANDED, "%4" to PaneLook.Bee.CALLING, "%5" to PaneLook.Bee.RESTING, "%6" to PaneLook.Bee.NONE, "%7" to PaneLook.Bee.LANDED),
            report.items.filter { it.isPane }.associate { it.id to it.look.bee })
    }

    @Test fun anAgeHasItsTwoLargestParts() {
        val minute = 60_000L
        assertEquals(listOf("0 sec", "3 min", "1 hr, 5 min", "2 days, 1 hr"), listOf(-5L, 3 * minute, 65 * minute, 49 * 60 * minute + 59 * minute).map { ageText(Locale.US, it) })
        assertTrue(ageText(Locale.forLanguageTag("tr"), 3 * minute).startsWith("3 d"))
    }
}
