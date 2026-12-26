package io.github.umitkacar.kovanz.terminal

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TerminalWord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OpenedPaneTest {
    private val shell = AgentId("1.2.3.4.5", "5.100")

    /** As the computer writes it, so that the reading is tried as well. */
    private fun pane(process: String?, pin: String? = "1.2.3.4.5", agent: String? = null, refusal: String? = null): Pane {
        val reach = pin?.let { JSONObject().put("pin", it).put("process", process ?: JSONObject.NULL).put("refusal", refusal ?: JSONObject.NULL) }
        val pane = JSONObject().put("id", "%4").put("name", "zsh %4").put("agent", agent ?: JSONObject.NULL).put("state", "working").put("reach", reach ?: JSONObject.NULL)
        val data = JSONObject().put("sessions", JSONArray().put(JSONObject().put("session", "a").put("panes", JSONArray().put(pane))))
        return Session.all(Reply.read(200, JSONObject().put("version", 2).put("data", data).toString().toByteArray())).single().panes.single()
    }

    @Test fun `a shell stays while another program is in front`() {
        val now = OpenedPane(shell, pane("9.300"), isShell = true)
        assertNotNull(now.terminal)
        assertEquals(pane("9.300"), now.shown)
        assertNull("what is typed as a message belongs to a program and not to a pane", now.hers)
    }

    @Test fun `anything else ends with its program`() {
        val now = OpenedPane(shell, pane("9.300"), isShell = false)
        assertNull(now.terminal)
        assertNull(now.shown)
        assertNull(now.hers)
    }

    @Test fun `a shell ends with its pane`() {
        for (gone in listOf(null, pane("5.100", pin = "1.2.3.4.6"), pane("5.100", pin = null))) {
            val now = OpenedPane(shell, gone, isShell = true)
            assertNull(now.terminal)
            assertNull(now.shown)
        }
    }

    @Test fun `an agent that begins in a shell does not take the page`() {
        val now = OpenedPane(shell, pane("9.300", agent = "claude"), isShell = true)
        assertNotNull("it is still the terminal of the shell", now.terminal)
        assertNull(now.hers)
        assertFalse(now.shown!!.isAgent)
        assertEquals("her state is not that of the shell", Pane.State.UNKNOWN, now.shown!!.state)
        assertEquals("zsh %4", now.shown!!.name)
    }

    @Test fun `the rights are those of the last reading`() {
        assertTrue(OpenedPane(shell, pane("9.300"), isShell = true).terminal!!.canType)
        assertFalse(OpenedPane(shell, pane("9.300", refusal = "split"), isShell = true).terminal!!.canType)
    }

    @Test fun `a program that is not certain is a doubt and no end`() {
        val now = OpenedPane(shell, pane(null, refusal = "no_process"), isShell = false)
        assertNotNull(now.hers)
        assertFalse(now.terminal!!.canType)
        assertEquals(Refusal.Why.NO_PROCESS, now.terminal!!.refusal)
        assertEquals(pane("5.100"), OpenedPane(shell, pane("5.100"), isShell = false).hers)
        assertNull("in another pane it is her end", OpenedPane(shell, pane(null, pin = "1.2.3.4.6", refusal = "no_process"), isShell = false).hers)
    }

    /** No is said only by a reading that says it. */
    @Test fun `who is not certain may ask`() {
        fun mayAsk(state: Pane.State, detail: String? = null, agent: String? = "claude", asks: Boolean = false, isShell: Boolean = false) =
            pane("5.100", agent = agent).let { OpenedPane(shell, it.copy(state = state, detail = detail, reach = it.reach!!.copy(asks = asks)), isShell).mayAsk }
        for (state in listOf(Pane.State.WORKING, Pane.State.IDLE, Pane.State.DONE)) assertFalse("$state", mayAsk(state))
        assertFalse("words wait in her field", mayAsk(Pane.State.UNKNOWN, "composer_has_text"))
        assertFalse("her last turn failed", mayAsk(Pane.State.UNKNOWN, "last_turn_failed"))
        for (other in listOf("codex", "one_of_tomorrow")) for (word in listOf("composer_has_text", "last_turn_failed")) assertTrue("$other can ask over $word", mayAsk(Pane.State.UNKNOWN, word, agent = other))
        assertTrue("a word that nobody knows yet", mayAsk(Pane.State.UNKNOWN, "word_of_tomorrow"))
        assertTrue("her own question goes before the words in her field", mayAsk(Pane.State.UNKNOWN, "composer_has_text", asks = true))
        assertTrue("a question", mayAsk(Pane.State.WORKING, asks = true))
        assertTrue("one that nobody could name", mayAsk(Pane.State.BLOCKED))
        assertTrue("nobody knows", mayAsk(Pane.State.UNKNOWN))
        assertFalse("a shell asks nothing", mayAsk(Pane.State.UNKNOWN, agent = null, isShell = true))
        assertTrue("an agent that has begun in it does", mayAsk(Pane.State.BLOCKED, isShell = true))
        assertTrue("she is not in the list", OpenedPane(shell, null, isShell = false).mayAsk)
    }

    @Test fun `only the computer's true makes a shell`() {
        fun open(more: String) = TerminalWord.read("""{"t":"open","columns":80,"rows":24$more}""")
        assertEquals(TerminalWord.Open(80, 24, fits = false, isShell = true), open(""","shell":true"""))
        for (more in listOf("", ""","shell":false""", ""","shell":1""", ""","shell":"yes"""")) assertEquals(TerminalWord.Open(80, 24, false), open(more))
    }
}
