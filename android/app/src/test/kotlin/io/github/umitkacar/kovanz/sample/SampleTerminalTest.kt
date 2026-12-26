package io.github.umitkacar.kovanz.sample

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.terminal.LiveTerminal
import io.github.umitkacar.kovanz.terminal.OpenTerminal
import io.github.umitkacar.kovanz.terminal.Pen
import io.github.umitkacar.kovanz.terminal.TerminalEnd
import io.github.umitkacar.kovanz.terminal.TerminalPicture
import io.github.umitkacar.kovanz.terminal.Tint
import java.util.UUID
import kotlinx.coroutines.delay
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

    /** The picture of the app itself. It ends at the first thing that KOVAN's view would not paint. */
    private class Glass {
        private val screen = SampleScreen(SampleLink.COLUMNS, SampleLink.ROWS)
        private val picture = TerminalPicture(SampleLink.COLUMNS, SampleLink.ROWS)
        val cells get() = picture.rows
        fun shows(frame: SampleFrame): List<String> {
            picture.feed(screen.paint(frame.text).toByteArray())
            picture.settle()
            assertNull("the picture is certain", picture.strange)
            assertEquals("nothing is sent twice", "", screen.paint(frame.text))
            return picture.rows.map { row -> row.joinToString("") { it.text }.trimEnd() }.dropLastWhile { it.isEmpty() }
        }
        /** The cells of the row that is written, and where the cursor stands in it. */
        val end get() = picture.cursor!!.let { place -> picture.rows[place.row].sumOf { it.width } to place.column }
    }

    @Test fun aLineThatIsGoneIsCleared() {
        val clear = SampleFrame.CLEAR_LINE
        val glass = Glass()
        assertEquals(listOf("one", "> " + "x".repeat(46), "xx"), glass.shows(SampleFrame("one\r\n$ ", "$clear> " + "x".repeat(48))))
        assertEquals("both rows of it", listOf("one", "$"), glass.shows(SampleFrame("one\r\n$ ")))
        assertEquals(listOf("one", "done"), glass.shows(SampleFrame("one\r\n$ ${clear}done\r\n")))
        assertEquals("a line of two rows goes whole", listOf("one", "done"), glass.shows(SampleFrame("one\r\n" + "x".repeat(50) + clear + "done")))
    }

    @Test fun aRowKeepsItsColoursAndTheLastRowsStay() {
        val glass = Glass()
        glass.shows(SampleFrame("\u001b[2m" + "x".repeat(50) + "\u001b[0m y\r\n\u001b[48;2;1;2;3m+ new\u001b[K\u001b[0m\r\nz"))
        val (one, two, three, four) = glass.cells
        assertEquals("a long line goes on in its colours", listOf(setOf(Pen.Look.FAINT), setOf(Pen.Look.FAINT), emptySet()), listOf(one[47], two[1], two[3]).map { it.pen.looks })
        assertEquals("the ground goes to the end of the row", 48 to Tint.True(1, 2, 3), three.size to three.last().pen.paper)
        assertEquals("and not into the next one", Pen(), four.single().pen)
        assertEquals((6..45).map { "row $it" }, glass.shows(SampleFrame((1..45).joinToString("\r\n") { "row $it" })))
    }

    /** Whatever she prints and whatever the visitor writes: the picture stays certain, and one that was open all the time shows the same as a new one. */
    @Test fun everyTerminalCanBeShown() {
        for (language in listOf("en", "tr")) for (name in listOf("release-notes", "team-planner", "ios-builder", "code-review", "test-runner", "docs-writer", "help-desk")) {
            val computer = computer(language)
            val glass = Glass()
            for (step in 0 until 400) {
                now += 100
                if (step == 100) computer.types(name, "1")
                if (step == 200) computer.types(name, "ş".repeat(60) + " \ud83d\udc69\u200d\ud83d\udcbb \ud83c\uddf9\ud83c\uddf7 \u261d\ud83c\udffd \u2764\ufe0f \u6f22\u5b57 ".repeat(9))
                if (step == 300) computer.types(name, "\r")
                val frame = computer.frame(her(name))!!
                val rows = glass.shows(frame)
                if (step % 50 == 49) assertEquals("$name in $language, step $step", Glass().shows(frame), rows)
            }
        }
    }

    /** A sign of many parts is one sign in the picture too. */
    @Test fun theCursorStandsBehindTheLastSign() {
        for (sign in listOf("a", "\u6f22", "\ud83d\udc69\u200d\ud83d\udcbb", "\u261d\ud83c\udffd", "\ud83d\udc4d\ud83c\udffd", "\u2764\ufe0f", "\ud83c\uddf9\ud83c\uddf7", "e\u0301", "a\u200d")) {
            val glass = Glass()
            glass.shows(SampleFrame(moving = "> " + sign.repeat(3)))
            assertEquals(sign, glass.end.first, glass.end.second)
        }
    }

    /** A joiner with nothing behind it holds no row of signs together, and a sign that stands before its number does not make a row too long. */
    @Test fun noSignEndsThePicture() {
        for (sign in listOf("a\u200d", "\u200d", "\u0600" + "1", "\u0301", "\ud83d\udc69\u200d")) for (before in 0..3) Glass().shows(SampleFrame(moving = "x".repeat(before) + sign.repeat(100)))
        assertEquals(listOf("> " + "a".repeat(46), "a".repeat(46)), Glass().shows(SampleFrame(moving = "> " + "a\u200d".repeat(92))))
    }

    @Test fun aTabInAMessageStandsAsBlanks() {
        val computer = computer()
        assertEquals(200, computer.say("help-desk", "one\ttwo").status)
        assertTrue(Glass().shows(computer.frame(her("help-desk"))!!).contains("> one    two"))
    }

    @Test fun herQuestionStandsThereWhole() {
        val computer = computer()
        val glass = Glass()
        glass.shows(computer.frame(her("release-notes"))!!)
        now += 60_000
        val rows = glass.shows(computer.frame(her("release-notes"))!!)
        assertEquals("a long line goes on in the next row", listOf("● Sorting the changes since 0.1 by what you noti", "ce."), rows.take(2))
        assertEquals(listOf("May I run this?", "❯ 1. Yes", "  2. Yes, do not ask again in this session", "  3. No, I'll say what to do"), rows.takeLast(4))
    }

    /** As the page opens it. A picture that is not certain would end it, and its keys would do nothing. */
    @Test fun herTerminalLivesAndTakesKeys() = runBlocking {
        val computer = computer()
        val live = LiveTerminal(this, { now }) { SampleLink(computer, her("help-desk"), this) }
        live.takesKeys = true
        fun rows() = live.glass?.rows.orEmpty().map { row -> row.joinToString("") { it.text }.trimEnd() }
        suspend fun until(what: String, isTrue: () -> Boolean) {
            repeat(400) { if (isTrue()) return; delay(10) }
            assertTrue("$what: ${live.phase}, ${live.strange}, ${rows().take(2)}", isTrue())
        }
        until("it lives") { live.phase == OpenTerminal.Phase.Live && rows().firstOrNull() == "$" }
        live.type("hello")
        until("what was typed stands there") { rows().first() == "> hello" }
        assertEquals("it lives on", OpenTerminal.Phase.Live, live.phase)
        assertFalse("no key was thrown away", live.droppedKeys)
        live.close()
    }

    @Test fun aLineSendsThePictureAndThenOnlyWhatHasChanged() = runBlocking {
        val computer = computer()
        val link = SampleLink(computer, her("help-desk"), this)
        suspend fun next() = withTimeout(10_000) { link.events.receive() }
        suspend fun bytes() = String((next() as LineEvent.Bytes).bytes)
        assertTrue((next() as LineEvent.Word).word is TerminalWord.Open)
        val picture = bytes() + bytes()
        val row = "\u001b[1;1H\u001b[0m\u001b[2K"
        assertEquals("\u001b[H\u001b[2J$row$ \u001b[1;3H", picture)
        assertTrue(link.say(PhoneWord.seen(true)))
        assertEquals("each look is answered with all that was sent", LineEvent.Word(TerminalWord.Present(picture.length.toLong())), next())
        assertTrue(link.type("a".toByteArray(), 0))
        assertEquals("$row> a\u001b[1;4H", bytes())
        computer.types("help-desk", "\u007F")
        assertEquals("$row$ \u001b[1;3H", bytes())
        val moment = computer.pane("help-desk").reach!!.moment!!
        assertEquals("another program is not closed from here", Refusal.Kind.REFUSED, computer.ask(Call.close(her("help-desk"), UUID.randomUUID().toString(), moment, Tap(0))).refusal!!.kind)
        link.close()
        assertFalse(link.type("b".toByteArray(), 0))
        assertTrue(link.events.tryReceive().isClosed)
    }

    @Test fun theTerminalOfSomebodyWhoIsGoneSaysSo() = runBlocking {
        val computer = computer()
        val link = SampleLink(computer, her("test-runner"), this)
        val ask = Call.close(her("test-runner"), UUID.randomUUID().toString(), computer.pane("test-runner").reach!!.moment!!, Tap(0))
        assertNull(computer.ask(ask).refusal)
        var last: LineEvent? = null
        withTimeout(10_000) { for (event in link.events) last = event }
        assertEquals(LineEvent.Over(TerminalEnd.AgentEnded), last)
    }
}
