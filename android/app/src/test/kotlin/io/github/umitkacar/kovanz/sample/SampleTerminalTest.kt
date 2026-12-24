package io.github.umitkacar.kovanz.sample

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.terminal.TerminalEnd
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Her terminal in the sample (SampleSourceTests of the iPhone app). */
@RunWith(RobolectricTestRunner::class)
class SampleTerminalTest {
    private val text = ApplicationProvider.getApplicationContext<Context>().assets.open(SampleScript.FILE).use { it.reader().readText() }
    private var now = 1_800_000_000_000
    private fun computer(language: String = "en") = SampleComputer(SampleScript.read(text), language) { now }
    private fun her(name: String) = SampleComputer.agent(name)
    private fun SampleComputer.types(name: String, keys: String) = type(her(name), keys.toByteArray())
    private fun SampleComputer.pane(name: String) = Session.all(ask(Call.agents())).single().panes.single { it.name == name }
    private fun SampleComputer.talk(name: String) = TalkPage.of(ask(Call.talk(her(name)))).items
    private fun SampleComputer.say(name: String, words: String) = ask(Call.say(her(name), UUID.randomUUID().toString(), words))

    @Test fun keysWriteALineAndEnterSendsIt() {
        val computer = computer("tr")
        for (byte in "şığ".toByteArray()) computer.type(her("help-desk"), byteArrayOf(byte))
        computer.types("help-desk", "\u007F")
        assertTrue("one delete takes one letter, and not one byte", computer.frame(her("help-desk"))!!.moving.endsWith("> şı"))
        assertEquals("somebody writes in the terminal", Refusal.Why.DRAFT, computer.say("help-desk", "from the talk").refusal!!.why)
        computer.types("help-desk", "\r")
        assertEquals("şı", computer.talk("help-desk").last().text)
        computer.types("help-desk", "wait\r")
        assertTrue("she works, so the line stays where it is", computer.frame(her("help-desk"))!!.moving.endsWith("> wait"))
        repeat(9) { computer.types("help-desk", "\u007F") }
        assertEquals("", computer.frame(her("help-desk"))!!.moving)
    }

    @Test fun aKeyAnswersTheQuestionAndTheRestOfAPasteDoesNot() {
        val computer = computer()
        computer.types("release-notes", "\u001b[A")
        computer.types("release-notes", "9")
        assertEquals("neither an arrow nor a number without a choice is an answer", Pane.State.BLOCKED, computer.pane("release-notes").state)
        computer.types("release-notes", "3 and more\r")
        assertEquals("nothing of it waits in the line", "", computer.frame(her("release-notes"))!!.moving)
        now += SampleComputer.THINKING_MS
        assertEquals("denied", Pane.State.IDLE, computer.pane("release-notes").state)
        assertTrue(computer.talk("release-notes").none { it.said != null })
    }

    @Test fun escapeDeniesAndEnterAllows() {
        for ((key, state) in listOf("\u001b" to Pane.State.IDLE, "\r" to Pane.State.DONE)) {
            val computer = computer()
            computer.types("release-notes", key)
            now += SampleComputer.THINKING_MS
            assertEquals(state, computer.pane("release-notes").state)
        }
    }

    /** Whatever the visitor does and whenever, a terminal that was open all the time shows the same as a new one. */
    @Test fun printedTextOnlyGrows() {
        for (name in listOf("release-notes", "ios-builder", "help-desk")) {
            val computer = computer()
            var shown = computer.frame(her(name))!!
            for (step in 0 until 400) {
                now += 100
                if (step == 5) computer.types(name, "1") // before her own text is complete
                if (step == 300) computer.types(name, "2 more\r")
                val next = computer.frame(her(name))!!
                assertTrue("$name, step $step", next.printed.startsWith(shown.printed))
                shown = next
            }
        }
    }

    @Test fun aLineThatIsGoneIsCleared() {
        val clear = SampleFrame.CLEAR_LINE
        val old = SampleFrame(moving = "$clear> x")
        assertEquals(clear, SampleFrame().after(old))
        assertEquals(clear + "done", SampleFrame("done").after(old))
        assertEquals("", old.after(old))
    }

    @Test fun aLineSendsThePictureAndThenOnlyWhatHasChanged() = runBlocking {
        val computer = computer()
        val link = SampleLink(computer, her("help-desk"), this)
        suspend fun next() = withTimeout(10_000) { link.events.receive() }
        suspend fun bytes() = String((next() as LineEvent.Bytes).bytes)
        assertTrue((next() as LineEvent.Word).word is TerminalWord.Open)
        val picture = bytes() + bytes()
        assertEquals("\u001b[H\u001b[2J$ ", picture)
        assertTrue(link.say(PhoneWord.seen(true)))
        assertEquals("each look is answered with all that was sent", LineEvent.Word(TerminalWord.Present(picture.length.toLong())), next())
        assertTrue(link.type("a".toByteArray(), 0))
        assertEquals(SampleFrame.CLEAR_LINE + "> a", bytes())
        computer.types("help-desk", "\u007F")
        assertEquals(SampleFrame.CLEAR_LINE, bytes())
        val moment = computer.pane("help-desk").reach!!.moment!!
        assertEquals("another program is not closed from here", Refusal.Kind.REFUSED, computer.ask(Call.close(her("help-desk"), UUID.randomUUID().toString(), moment)).refusal!!.kind)
        link.close()
        assertFalse(link.type("b".toByteArray(), 0))
        assertTrue(link.events.tryReceive().isClosed)
    }

    @Test fun theTerminalOfSomebodyWhoIsGoneSaysSo() = runBlocking {
        val computer = computer()
        val link = SampleLink(computer, her("test-runner"), this)
        val ask = Call.close(her("test-runner"), UUID.randomUUID().toString(), computer.pane("test-runner").reach!!.moment!!)
        assertNull(computer.ask(ask).refusal)
        var last: LineEvent? = null
        withTimeout(10_000) { for (event in link.events) last = event }
        assertEquals(LineEvent.Over(TerminalEnd.AgentEnded), last)
    }
}
