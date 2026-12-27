package io.github.umitkacar.kovanz.terminal

import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.contract.TerminalWord.FitWhy
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.link.TerminalLink
import io.github.umitkacar.kovanz.terminal.OpenTerminal.Phase
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A computer in memory: it sends what the test says and keeps what arrives. [gate] holds everything back while it is closed. */
private class Line(private val answersLooks: Boolean = true) : TerminalLink {
    override val events = Channel<LineEvent>(Channel.UNLIMITED)
    val log = mutableListOf<String>()
    val pressed = mutableListOf<Long>()
    var gate: CompletableDeferred<Unit>? = null
    var isClosed = false
    var sent = 0L

    val typed: List<String> get() = log.filter { !it.startsWith("{") }
    fun words(name: String) = log.filter { "\"$name\"" in it }

    override suspend fun type(bytes: ByteArray, pressedAt: Long): Boolean {
        gate?.await()
        if (isClosed) return false
        log += String(bytes)
        pressed += pressedAt
        return true
    }

    override suspend fun say(word: String): Boolean {
        gate?.await()
        if (isClosed) return false
        log += word
        if (answersLooks && word == PhoneWord.seen(true)) present()
        return true
    }

    override fun close() { isClosed = true; events.close() }

    fun present() = tell(TerminalWord.Present(sent))
    fun tell(word: TerminalWord) { events.trySend(LineEvent.Word(word)) }
    fun end(end: TerminalEnd) { events.trySend(LineEvent.Over(end)) }
    fun paint(text: String) { val bytes = text.toByteArray(); sent += bytes.size; events.trySend(LineEvent.Bytes(bytes)) }
    fun open(text: String = "hello", fits: Boolean = false, isShell: Boolean = false) {
        tell(TerminalWord.Open(20, 4, fits, isShell))
        paint("\u001b[?1049h\u001b[0m\u001b[2J")
        row(1, text)
    }
    fun row(row: Int, text: String) = paint("\u001b[$row;1H\u001b[0m\u001b[2K$text\u001b[1;1H\u001b[?25h")
}

/** Every rule for a key, each with the case in which it must not go. The times are short here. */
@RunWith(RobolectricTestRunner::class)
class LiveTerminalTest {
    private var now = 100_000L
    private var onTheWall = 1_000_000L
    private val times = LiveTerminal.Times(patience = 2_000, pauses = listOf(20, 30, 40), quiet = 10, hidden = 40, fit = 120, trust = 150)

    private inner class Desk(scope: CoroutineScope, times: LiveTerminal.Times) {
        val lines = mutableListOf<Line>()
        val asked = mutableListOf<Boolean>()
        /** What the next opening brings: a line, or null for no way to the computer. */
        var next: () -> Line? = { Line() }
        var wait: CompletableDeferred<Unit>? = null
        val live = LiveTerminal(scope, { now }, times = times, time = { onTheWall }) { asShell ->
            asked += asShell
            val line = next()
            withContext(NonCancellable) { wait?.await() } // a computer that answers although nobody waits any more
            line?.also { lines += it } ?: throw IOException("no way")
        }
        val line get() = lines.last()
        val text get() = live.glass?.rows?.joinToString("|") { row -> row.joinToString("") { it.text } }

        suspend fun open(text: String = "hello", fits: Boolean = false, isShell: Boolean = false): Line {
            live.takesKeys = true
            until("a line") { lines.isNotEmpty() && !line.isClosed }
            line.open(text, fits, isShell)
            until("live") { live.phase == Phase.Live && line.words("seen").isNotEmpty() }
            settle()
            return line
        }
    }

    private suspend fun until(what: String, holds: () -> Boolean) {
        repeat(300) { if (holds()) return; delay(5) }
        assertTrue(what, holds())
    }
    /** All that can happen by now has happened. */
    private suspend fun settle() = delay(25)

    private fun desk(times: LiveTerminal.Times = this.times, work: suspend Desk.() -> Unit) = runBlocking {
        val page = Job(coroutineContext.job)
        try { Desk(this + page, times).work() } finally { page.cancelAndJoin() }
    }

    // The place that the glass follows

    @Test fun whereAnAgentHidesTheCursorTheSightIsAtHerLastWords() = desk {
        val line = open()
        assertEquals(Cursor(0, 0), live.glass?.sight)
        line.paint("\u001b[?25l\u001b[3;1H\u001b[2KDo you want?\u001b[1;1H")
        until("her last words") { live.glass?.sight == Cursor(2, 0) }
        assertNull("no cursor is drawn for it", live.glass?.cursor)
        line.paint("\u001b[4;1H\u001b[2K2. No\u001b[1;1H")
        until("she goes on") { live.glass?.sight == Cursor(3, 0) }
        line.paint("\u001b[2;3H\u001b[?25h")
        until("it is shown again") { live.glass?.sight == Cursor(1, 2) }
    }

    /** Each picture hides the cursor first and comes in several pieces. Until it is whole the glass stays where it was. */
    @Test fun aPictureOnItsWayMovesNothing() = desk(LiveTerminal.Times(quiet = 10, hidden = 60_000)) {
        val events = JSONObject(File(System.getProperty("kovanz.contract")!!).resolveSibling("terminal/vim.json").readText()).getJSONArray("events").run { List(length()) { getJSONArray(it) } }
        until("a line") { lines.isNotEmpty() }
        val size = events.first().getJSONObject(1)
        line.tell(TerminalWord.Open(size.getInt("columns"), size.getInt("rows"), false, false))
        var seen: Cursor? = null
        var pieces = 0
        for (event in events) if (event.getString(0) == "b") {
            val before = live.glass
            line.events.trySend(LineEvent.Bytes(Base64.getDecoder().decode(event.getString(1))))
            settle()
            val now = live.glass
            if (now?.cursor != null) seen = now.cursor
            else if (now != null && now !== before) pieces += 1
            assertEquals(seen, now?.sight)
        }
        assertTrue("many end without the cursor, or this shows nothing: $pieces", pieces > 20)
    }

    // The keys

    @Test fun keysArriveInTheOrderInWhichTheyWereMade() = desk {
        val line = open()
        val keys = List(300) { "$it " }
        keys.forEach { live.type(it) }
        until("all keys") { line.typed.size == 300 }
        assertEquals(keys, line.typed)
        assertFalse(live.droppedKeys)
    }

    @Test fun answersAndKeysShareOneOrder() = desk {
        val line = open()
        line.gate = CompletableDeferred()
        live.type("a")
        line.paint("\u001b[5n")
        settle()
        live.type("b")
        line.gate!!.complete(Unit)
        until("all") { line.typed.size == 3 }
        assertEquals(listOf("a", "\u001b[0n", "b"), line.typed)
    }

    @Test fun nothingIsTypedBeforeThePictureOfNow() = desk {
        next = { Line(answersLooks = false) }
        live.takesKeys = true
        until("a line") { lines.isNotEmpty() }
        live.type("too early")
        line.tell(TerminalWord.Open(20, 4, false))
        settle()
        live.type("on an empty glass")
        line.paint("\u001b[2J")
        line.row(1, "half of it")
        until("live") { live.phase == Phase.Live }
        live.type("on a picture that nobody has called complete")
        line.sent += 7
        line.present()
        settle()
        live.type("seven bytes are missing")
        line.sent -= 7
        line.paint("\u001b[?25h\u001b")
        line.paint("[0m")
        settle()
        assertTrue(live.droppedKeys)
        live.type("now")
        until("the key") { line.typed.isNotEmpty() }
        assertEquals(listOf("now"), line.typed)
    }

    @Test fun whoMayOnlyLookTypesNothingAndStillAnswersTheView() = desk {
        val line = open()
        live.takesKeys = false
        live.type("x")
        live.press(TerminalKey.ENTER)
        live.paste("x")
        live.turn(2, 1, 1)
        line.paint("\u001b[5n")
        until("the answer") { line.typed.isNotEmpty() }
        settle()
        assertEquals(listOf("\u001b[0n"), line.typed)
        assertFalse("nobody has lost a key", live.droppedKeys)
    }

    @Test fun nobodyMayTypeUntilAReadingAllowsIt() = desk {
        assertFalse(live.takesKeys)
        until("a line") { lines.isNotEmpty() }
        line.open()
        until("live") { live.phase == Phase.Live }
        live.type("x")
        settle()
        assertEquals(emptyList<String>(), line.typed)
    }

    @Test fun aKeyThatStillWaitsFallsWhenTypingIsForbidden() = desk {
        val line = open()
        line.gate = CompletableDeferred()
        live.type("a")
        settle()
        live.type("b")
        live.takesKeys = false
        live.takesKeys = true
        line.gate!!.complete(Unit)
        until("the first") { line.typed.isNotEmpty() }
        settle()
        assertEquals("only what had left already", listOf("a"), line.typed)
        assertTrue(live.droppedKeys)
    }

    @Test fun keysThatWaitedTooLongFallTogetherAndAnswersGo() = desk {
        val line = open()
        line.gate = CompletableDeferred()
        live.type("a") // on its way at once, and slow
        settle()
        live.type("1")
        line.paint("\u001b[5n")
        settle()
        now += 1_999
        live.type("\n") // young, but behind a key that is lost
        now += 2
        line.gate!!.complete(Unit)
        until("the answer") { line.typed.size == 2 }
        settle()
        assertEquals(listOf("a", "\u001b[0n"), line.typed)
        assertTrue(live.droppedKeys)
        live.forgetNotices()
        assertFalse(live.droppedKeys)
        live.type("b")
        until("the next key") { line.typed.last() == "b" }
    }

    /** The line stands still: whatever happens to the picture until it goes on, a key of before must not come behind it. */
    @Test fun aKeyThatWaitsMeetsTheSameRulesWhenItLeaves() {
        suspend fun Desk.waiting(happens: suspend Desk.(Line) -> Unit): List<String> {
            next = { Line(answersLooks = false) }
            live.takesKeys = true
            until("a line") { lines.isNotEmpty() }
            line.open(fits = true)
            until("the look") { line.words("seen").isNotEmpty() }
            line.present()
            settle()
            line.gate = CompletableDeferred()
            live.type("a")
            settle()
            happens(line)
            settle()
            line.gate!!.complete(Unit)
            settle()
            assertTrue(live.droppedKeys)
            return line.typed
        }
        desk {
            assertEquals("her window is changing", listOf("a"), waiting {
                live.type("b")
                live.hasRoomFor(60, 30)
                live.fitToPhone(true)
            })
        }
        desk {
            assertEquals("the app was away for a moment", listOf("a"), waiting { line ->
                live.type("b")
                live.show(false)
                live.show(true)
                line.present()
            })
        }
        desk {
            assertEquals("pressed on an old picture, and the new one came before the line went on", listOf("a"), waiting { line ->
                live.show(false)
                live.show(true)
                live.type("b")
                line.present()
            })
        }
    }

    @Test fun aKeyOfTwoSecondsStillGoes() = desk {
        val line = open()
        line.gate = CompletableDeferred()
        live.type("a")
        settle()
        live.type("b")
        now += 2_000
        line.gate!!.complete(Unit)
        until("both") { line.typed == listOf("a", "b") }
    }

    @Test fun theMomentOfThePressGoesWithTheKey() = desk {
        val line = open()
        line.gate = CompletableDeferred()
        val first = now
        live.type("a")
        settle()
        now += 700
        live.type("b")
        now += 900
        line.gate!!.complete(Unit)
        until("both") { line.typed.size == 2 }
        assertEquals(listOf(first, first + 700), line.pressed.takeLast(2))
    }

    @Test fun oneThingAtATimeIsHandedOver() = desk {
        val line = open()
        line.gate = CompletableDeferred()
        live.type("a")
        live.type("b")
        settle()
        live.close() // both were still on this side
        line.gate!!.complete(Unit)
        settle()
        assertEquals(emptyList<String>(), line.typed)
    }

    @Test fun arrowsAndPastesTakeTheFormThatTheProgramAskedFor() = desk {
        val line = open()
        live.press(TerminalKey.UP)
        live.paste("a\nb")
        line.paint("\u001b[?1h\u001b[?2004h")
        settle()
        live.press(TerminalKey.UP)
        live.paste("a\nb")
        live.turn(-1, 3, 2)
        live.type("c", control = true)
        until("all") { line.typed.size == 6 }
        assertEquals(listOf("\u001b[A", "a b", "\u001bOA", "\u001b[200~a\rb\u001b[201~", "\u001b[<65;3;2M", "\u0003"), line.typed)
    }

    // Looking

    @Test fun noKeyGoesToAnOldPicture() = desk {
        next = { Line(answersLooks = false) }
        live.takesKeys = true
        until("a line") { lines.isNotEmpty() }
        line.open()
        until("the look") { line.words("seen").size == 1 }
        line.present()
        settle()
        live.type("a")
        live.show(false)
        live.type("1")
        live.show(true)
        live.type("2") // seen again, and still the old picture
        line.row(1, "old, for a new size")
        settle()
        live.type("3")
        line.present()
        settle()
        live.type("4")
        until("the key") { line.typed.lastOrNull() == "4" }
        assertEquals(listOf("4"), line.typed) // "a" still waited when the app was left
        assertEquals(listOf(true, false, true).map { PhoneWord.seen(it) }, line.words("seen"))
        assertTrue(live.droppedKeys)
    }

    @Test fun eachLookHasItsOwnAnswer() {
        val sight = Sight()
        sight.drew(10)
        assertFalse("nobody has said that it is complete", sight.isFresh)
        sight.look(true)
        sight.present(10)
        assertTrue(sight.isFresh)
        sight.look(false)
        assertFalse(sight.isFresh)
        sight.look(true)
        sight.look(true)
        sight.present(10)
        assertFalse("that was for the look before", sight.isFresh)
        sight.present(12)
        assertFalse(sight.isFresh)
        sight.drew(12)
        assertTrue(sight.isFresh)
        sight.present(500)
        assertTrue("an answer that nobody asked for", sight.isFresh)
    }

    // The glass

    @Test fun theOldGlassStaysUntilTheNextPicture() = desk {
        val first = open("first")
        assertEquals("first|||", text)
        val old = live.glass
        first.end(TerminalEnd.Lost)
        until("the next line") { lines.size == 2 }
        assertSame(old, live.glass)
        assertEquals("it is not live on an old glass", Phase.Ended(TerminalEnd.Lost), live.phase)
        line.tell(TerminalWord.Open(20, 4, false))
        settle()
        assertSame(old, live.glass)
        line.paint("\u001b[2J")
        line.row(2, "second")
        until("live") { live.phase == Phase.Live && text == "|second||" }
        assertNotSame(old, live.glass)
    }

    @Test fun theComputerHearsHowMuchWasDrawn() = desk {
        val line = open()
        line.row(2, "ş")
        settle()
        assertEquals(PhoneWord.drawn(line.sent), line.words("drawn").last())
        line.gate = CompletableDeferred()
        repeat(50) { line.row(3, "$it") }
        settle()
        val before = line.words("drawn").size
        line.gate!!.complete(Unit)
        settle()
        assertEquals("the last number says it all", PhoneWord.drawn(line.sent), line.words("drawn").last())
        assertTrue(line.words("drawn").size - before <= 2)
    }

    @Test fun aRowThatStopsInTheMiddleIsShownAfterAMoment() = desk {
        val line = open()
        line.paint("\u001b[2;1H\u001b[0m\u001b[2Khalf")
        until("half") { text == "hello|half||" }
        line.paint(" done\u001b[?25h")
        until("whole") { text == "hello|half done||" }
        assertEquals(Phase.Live, live.phase)
    }

    @Test fun theSizeOfHerPaneCounts() = desk {
        val line = open()
        assertEquals(20 to 4, live.glass!!.columns to live.glass!!.rows.size)
        line.tell(TerminalWord.Pane(8, 2))
        line.paint("\u001b[0m\u001b[2J")
        line.row(2, "narrow")
        until("the size") { live.glass!!.columns == 8 && text == "|narrow" }
    }

    // Ends

    @Test fun aBrokenLineIsOpenedAgainAndAfterThreeTriesThePersonDecides() = desk {
        open()
        val old = line
        old.gate = CompletableDeferred()
        live.type("a")
        live.type("of before")
        next = { null }
        old.events.close() // without a word
        until("another try") { live.isTryingAgain }
        assertEquals(Phase.Ended(TerminalEnd.Lost), live.phase)
        until("three tries") { asked.size == 4 && !live.isTryingAgain }
        settle()
        assertEquals(4, asked.size)
        assertTrue(live.canOpenAgain && old.isClosed)
        next = { Line() }
        live.again()
        assertEquals(Phase.Opening, live.phase)
        until("a new line") { lines.size == 2 }
        line.open("again")
        until("live") { live.phase == Phase.Live }
        settle()
        assertEquals("no key of before", emptyList<String>(), line.typed)
    }

    @Test fun anOldPictureIsOfWhenTheComputerLastSentSomething() = desk {
        assertNull(live.readAtMs)
        open()
        assertEquals(1_000_000L, live.readAtMs)
        onTheWall = 2_000_000
        // A whole row, as the computer sends it: a letter outside of one is no picture that the app may trust.
        line.row(2, "x")
        until("it is painted") { live.readAtMs == 2_000_000L }
        onTheWall = 3_000_000
        next = { null }
        line.end(TerminalEnd.Lost)
        until("nobody comes any more") { live.phase is Phase.Ended && asked.size == 4 && !live.isTryingAgain }
        assertEquals("nobody knows until when it was the one of now", 2_000_000L, live.readAtMs)
        next = { Line() }
        live.again()
        until("a new line") { lines.size == 2 }
        settle()
        assertEquals("the old picture stands there still", 2_000_000L, live.readAtMs)
        line.open("again")
        until("live") { live.phase == Phase.Live }
        assertEquals(3_000_000L, live.readAtMs)
        settle()
        onTheWall = 4_000_000
        line.end(TerminalEnd.Closed)
        until("it is over") { live.phase is Phase.Ended }
        assertEquals("it was the one of now when the computer closed it", 4_000_000L, live.readAtMs)
    }

    @Test fun aPictureGivesTheTriesBack() = desk {
        open()
        repeat(4) { n ->
            line.end(TerminalEnd.Lost)
            until("by itself, time $n") { lines.size == n + 2 }
            line.open()
            until("live") { live.phase == Phase.Live }
        }
        next = { null }
        line.end(TerminalEnd.Lost)
        until("three more") { asked.size == 8 && !live.isTryingAgain }
    }

    @Test fun everyOtherEndWaitsForThePerson() = desk {
        for (end in listOf(TerminalEnd.AgentEnded, TerminalEnd.Changed, TerminalEnd.Late, TerminalEnd.Closed)) {
            val line = open()
            val before = asked.size
            line.end(end)
            until("$end") { live.phase == Phase.Ended(end) }
            live.type("y")
            delay(60)
            assertEquals("$end", before, asked.size)
            assertTrue("$end", live.canOpenAgain && !live.isTryingAgain && line.isClosed)
            assertEquals("the last picture stays", "hello|||", text)
            assertFalse("y" in line.typed)
            live.again()
            until("again") { asked.size == before + 1 }
        }
    }

    @Test fun aRefusalIsFinal() {
        for (end in listOf(TerminalEnd.Refused(Refusal.Why.OLD_CORE), TerminalEnd.TakenOff)) desk {
            open().end(end)
            until("$end") { live.phase == Phase.Ended(end) }
            assertFalse("$end", live.canOpenAgain)
            live.again()
            live.show(false)
            live.show(true)
            delay(60)
            assertEquals(1, asked.size)
        }
    }

    @Test fun aClosedPageOpensNothingAndClosesALateLine() = desk {
        wait = CompletableDeferred()
        until("asked") { asked.size == 1 }
        live.close(TerminalEnd.AgentEnded)
        assertFalse("no button that does nothing", live.canOpenAgain)
        wait!!.complete(Unit)
        settle()
        assertEquals(Phase.Ended(TerminalEnd.AgentEnded), live.phase)
        assertTrue("nobody would ever read it", lines.all { it.isClosed })
        live.again()
        live.show(false)
        live.show(true)
        delay(60)
        assertEquals(1, asked.size)
    }

    @Test fun whatBrokeWhileNobodyLookedIsOpenedWhenSomebodyDoes() = desk {
        val line = open()
        live.show(false)
        line.end(TerminalEnd.Lost)
        until("lost") { live.phase == Phase.Ended(TerminalEnd.Lost) }
        delay(120)
        assertEquals(1, asked.size)
        live.show(true)
        until("open") { asked.size == 2 }
        lines.last().end(TerminalEnd.Lost)
        until("another try") { live.isTryingAgain }
        live.show(false)
        delay(120)
        assertEquals("and no try behind a page that nobody sees", 2, asked.size)
    }

    @Test fun aShellNamesItselfWhenItIsOpenedAgain() = desk {
        open(isShell = true)
        assertTrue(live.isShell)
        line.end(TerminalEnd.Lost)
        until("again") { asked.size == 2 }
        assertEquals(listOf(false, true), asked)
        line.open(isShell = false)
        settle()
        assertTrue("once true, always true", live.isShell)
    }

    // What this app cannot read

    @Test fun aDoubtDropsTheKeysAndOpensAnewByItselfOnce() = desk {
        val first = open()
        first.gate = CompletableDeferred()
        live.type("a")
        settle()
        live.type("b")
        first.paint("\u001b]0;secret words\u0007")
        until("another line") { lines.size == 2 }
        first.gate!!.complete(Unit)
        assertTrue(live.droppedKeys && first.isClosed)
        assertFalse("b" in first.typed)
        assertEquals("ESC 93", live.strange)
        line.open("fresh")
        until("live") { live.phase == Phase.Live && text == "fresh|||" }
        line.paint("\u001b[7Z")
        until("the second doubt") { live.strange != "ESC 93" && live.phase == Phase.Ended(TerminalEnd.NotCertain(live.strange!!)) }
        delay(60)
        assertEquals("a host with a new sign would go on for ever", 2, asked.size)
        assertTrue(live.canOpenAgain && !live.isTryingAgain)
        live.again()
        until("by hand") { lines.size == 3 }
        line.open()
        until("live") { live.phase == Phase.Live }
        delay(times.trust + 40) // it stood long enough
        line.paint("\u001b[7Z")
        until("by itself once more") { asked.size == 4 }
    }

    // Her window

    @Test fun withoutTheWordOfTheComputerThereIsNothingToFit() = desk {
        val line = open()
        live.hasRoomFor(60, 30)
        live.fitToPhone(true)
        settle()
        assertFalse(live.canFit || live.isFitted)
        assertEquals(emptyList<String>(), line.words("fit"))
    }

    @Test fun noKeyLeavesWhileHerProgramPaintsItselfAnew() = desk {
        val line = open(fits = true)
        assertTrue(live.canFit)
        live.hasRoomFor(60, 30)
        live.fitToPhone(true)
        until("asked") { line.words("fit") == listOf(PhoneWord.fit(60, 30)) }
        live.type("1")
        line.tell(TerminalWord.Pane(60, 30))
        line.tell(TerminalWord.Fitted(true, null))
        until("fitted") { live.isFitted }
        live.type("2") // the window has its size, the picture is the old one
        line.paint("\u001b[0m\u001b[2J")
        settle()
        live.type("3")
        until("the key") { line.typed.isNotEmpty() }
        assertEquals(listOf("3"), line.typed)
        live.fitToPhone(false)
        until("back") { line.words("fit").last() == PhoneWord.fitNoMore() }
        line.tell(TerminalWord.Fitted(false, null))
        until("no more") { !live.isFitted }
        assertNull("it was the person's wish", live.fitRefusal)
    }

    @Test fun aRefusalOrSilenceChangesNothingAndLetsTheKeysGo() = desk {
        val line = open(fits = true)
        live.hasRoomFor(60, 30)
        live.fitToPhone(true)
        line.tell(TerminalWord.Fitted(false, FitWhy.SPLIT))
        until("the reason") { live.fitRefusal == FitWhy.SPLIT }
        live.type("a")
        until("a") { line.typed == listOf("a") }
        live.forgetNotices()
        assertNull(live.fitRefusal)
        live.fitToPhone(true)
        settle()
        live.type("lost")
        until("nobody answers") { live.fitRefusal == FitWhy.REFUSED }
        live.type("b")
        until("b") { line.typed == listOf("a", "b") }
    }

    @Test fun whoComesBackGetsTheFittedWindowAgain() = desk {
        val line = open(fits = true)
        live.hasRoomFor(60, 30)
        live.fitToPhone(true)
        line.tell(TerminalWord.Fitted(true, null))
        until("fitted") { live.isFitted }
        live.show(false)
        assertFalse(live.isFitted)
        line.tell(TerminalWord.Fitted(false, FitWhy.UNSEEN))
        settle()
        assertNull("the wish stands", live.fitRefusal)
        live.hasRoomFor(30, 60) // turned meanwhile: the size that was asked for stays
        live.show(true)
        until("asked again") { line.words("fit").size == 2 }
        assertEquals(PhoneWord.fit(60, 30), line.words("fit").last())
        line.end(TerminalEnd.Lost)
        until("a new line") { lines.size == 2 }
        this.line.open(fits = true)
        until("asked on it as well") { this.line.words("fit") == listOf(PhoneWord.fit(60, 30)) }
    }
}
