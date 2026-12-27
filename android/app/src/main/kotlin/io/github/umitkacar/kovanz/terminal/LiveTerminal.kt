package io.github.umitkacar.kovanz.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.PhoneWord
import io.github.umitkacar.kovanz.contract.TerminalWord
import io.github.umitkacar.kovanz.link.LineEvent
import io.github.umitkacar.kovanz.link.TerminalLink
import io.github.umitkacar.kovanz.terminal.OpenTerminal.Phase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * The terminal of one program: its picture, and the keys for it (LiveTerminal and TerminalSession of the iPhone app).
 *
 * A key goes out only when all of this is true at the moment in which it leaves, and else it is thrown away and never kept:
 * the line lives, the person may type, somebody looks, the picture is the one of now and certain, and the press is younger than
 * two seconds. With one key that is too late go all that were pressed until then: half a line is worse than none.
 *
 * Each line has a queue of its own that dies with it, so no key can come over to the next line.
 *
 * Everything runs in [scope], on one thread. [clock] is a clock that never jumps, in milliseconds (SystemClock.elapsedRealtime).
 * [time] is the clock on the wall. [open] opens one line, as that of a plain shell when it is told so; whatever it throws is a broken line. [reads]: see [wholeLines].
 */
class LiveTerminal(
    private val scope: CoroutineScope, private val clock: () -> Long, isShell: Boolean = false, private val times: Times = Times(), private val reads: suspend () -> Lines? = { null },
    private val time: () -> Long = System::currentTimeMillis,
    private val open: suspend (asShell: Boolean) -> TerminalLink,
) : OpenTerminal {
    /** In milliseconds. */
    class Times(
        /** A key that waited longer was meant for a picture that is gone: "1" would answer the next question. */
        val patience: Long = 2_000,
        /** Before each try that comes by itself. After them the person decides. */
        val pauses: List<Long> = listOf(1_000, 2_000, 4_000),
        /** So long nothing came: the last row is finished. */
        val quiet: Long = 50,
        /** So long the cursor was hidden: it stays so, and no picture is on its way that ends with it. */
        val hidden: Long = 300,
        /** So long the computer may take to change her window. */
        val fit: Long = 4_000,
        /** So long a picture must have been certain before a doubt opens the terminal anew by itself again. */
        val trust: Long = 60_000,
    )

    override suspend fun wholeLines(): Lines? = reads()

    override var phase: Phase by mutableStateOf(Phase.Opening)
        private set
    override var glass: Glass? by mutableStateOf(null)
        private set
    override var readAtMs: Long? = null
        private set
    override var isShell by mutableStateOf(isShell)
        private set
    override var isTryingAgain by mutableStateOf(false)
        private set
    override var droppedKeys by mutableStateOf(false)
        private set
    override var canFit by mutableStateOf(false)
        private set
    override var isFitted by mutableStateOf(false)
        private set
    override var fitRefusal: TerminalWord.FitWhy? by mutableStateOf(null)
        private set
    /** What the computer sent that this app cannot read, by its kind and without a word of the screen. For a report of a fault. */
    var strange: String? by mutableStateOf(null)
        private set

    /** Not after [close]: then whoever closed it opens another, or nobody is there. */
    override val canOpenAgain: Boolean get() = !isClosed && (phase as? Phase.Ended)?.end.let { it != null && it !is TerminalEnd.Refused && it != TerminalEnd.TakenOff }

    private var mayType by mutableStateOf(false)
    override var takesKeys: Boolean
        get() = mayType
        set(value) {
            mayType = value
            if (!value) line?.throwKeysAway()
        }

    private var line: Line? = null
    private var opening: Job? = null
    private var tries = 0
    private var isSeen = true
    private var isClosed by mutableStateOf(false)
    /** A doubt may open the terminal anew by itself, once. */
    private var mayDoubt = true

    private var room: Pair<Int, Int>? = null
    /** The person's wish, and the size that was asked for. It stays when the phone is turned or the letters grow: at each new width
     *  her program writes its last lines once more, and they stay in her history. */
    private var wantsFit = false
    private var asked: Pair<Int, Int>? = null

    init { openLine() }

    // The page

    override fun press(key: TerminalKey) = offer { key.bytes(it.arrowsForProgram) }
    override fun type(text: String, control: Boolean) = offer { TerminalKeys.typed(text, control) }
    override fun paste(text: String) = offer { TerminalKeys.pasted(text, it.marksPastes) }
    override fun turn(steps: Int, column: Int, row: Int) = offer { TerminalKeys.wheel(steps, column, row) }

    private fun offer(bytes: (TerminalPicture) -> ByteArray) {
        if (!mayType || phase is Phase.Ended) return
        val line = line
        val picture = line?.picture
        if (line == null || picture == null || !line.isFresh) droppedKeys = true else line.key(bytes(picture))
    }

    override fun show(isSeen: Boolean) {
        if (isSeen == this.isSeen || isClosed) return
        this.isSeen = isSeen
        line?.show(isSeen)
        // The computer gives the old size back while nobody looks. Whoever comes back gets the fitted one again.
        if (!isSeen) isFitted = false else if (wantsFit) line?.ask(asked)
        // Nothing is opened behind a page that nobody sees.
        if (!isSeen && isTryingAgain) {
            opening?.cancel()
            opening = null
            isTryingAgain = false
        }
        // What broke while nobody looked is opened when somebody does.
        val end = (phase as? Phase.Ended)?.end
        if (isSeen && opening == null && (end == TerminalEnd.Lost || (end is TerminalEnd.NotCertain && mayDoubt))) {
            if (end is TerminalEnd.NotCertain) mayDoubt = false
            tries = 0
            openLine()
        }
    }

    override fun again() {
        if (!canOpenAgain || (opening != null && !isTryingAgain)) return
        tries = 0
        openLine()
    }

    override fun forgetNotices() {
        droppedKeys = false
        fitRefusal = null
    }

    override fun close(end: TerminalEnd) {
        isClosed = true
        stop()
        isFitted = false
        phase = Phase.Ended(end)
    }

    private fun stop() {
        opening?.cancel()
        opening = null
        isTryingAgain = false
        line?.close()
        line = null
    }

    // The window

    override fun hasRoomFor(columns: Int, rows: Int) { room = columns to rows }

    override fun fitToPhone(wanted: Boolean) {
        if (!canFit || wanted == wantsFit || (wanted && room == null)) return
        wantsFit = wanted
        fitRefusal = null
        asked = room.takeIf { wanted }
        line?.ask(asked)
    }

    private fun fitted(word: TerminalWord.Fitted) {
        canFit = true
        isFitted = word.on && wantsFit
        val why = word.why
        // Unseen: the wish stands. The word may come late, when the person is back and has asked anew; then the answer follows.
        if (word.on || why == null || why == TerminalWord.FitWhy.UNSEEN) return
        wantsFit = false
        fitRefusal = why
    }

    // Opening

    /** [pause]: it comes by itself. */
    private fun openLine(pause: Long? = null) {
        stop()
        isTryingAgain = pause != null
        if (pause == null) phase = Phase.Opening
        val next = scope.launch(start = CoroutineStart.LAZY) {
            if (pause != null) delay(pause)
            val link = try { open(isShell) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            // Closed while the computer was still thinking: nobody would ever read this line.
            if (opening != coroutineContext.job) return@launch link?.close() ?: Unit
            opening = null
            isTryingAgain = false
            if (link == null) over(TerminalEnd.Lost) else line = Line(link).also { it.start() }
        }
        opening = next // before it runs: it looks whether it is still the one
        next.start()
    }

    private fun over(end: TerminalEnd) {
        line?.close()
        line = null
        isFitted = false
        phase = Phase.Ended(end)
        if (!isSeen) return
        if (end == TerminalEnd.Lost && tries < times.pauses.size) openLine(times.pauses[tries++])
        if (end is TerminalEnd.NotCertain && mayDoubt) {
            mayDoubt = false
            openLine(0)
        }
    }

    // One line

    private sealed interface Out {
        class Key(val bytes: ByteArray, val pressedAt: Long) : Out
        class Reply(val answer: Answer) : Out
        class Word(val text: String) : Out
        /** How much is drawn, by the number of the moment in which it leaves. */
        data object Drawn : Out
    }

    private inner class Line(private val link: TerminalLink) {
        private val work = scope + SupervisorJob(scope.coroutineContext[Job])
        private val sight = Sight()
        private val queue = ArrayDeque<Out>()
        private var isWriting = false
        private var isOver = false
        private var quiet: Job? = null
        private var hidden: Job? = null
        private var showings = 0
        /** The program does without the cursor. */
        private var isHidden = false
        private var noAnswer: Job? = null
        private var drawn = 0L
        private var size: Pair<Int, Int>? = null
        private var sizeAsked: Pair<Int, Int>? = null
        var picture: TerminalPicture? = null
            private set

        val isFresh: Boolean get() = drawn > 0 && sight.isFresh

        fun start() {
            work.launch {
                for (event in link.events) when (event) {
                    is LineEvent.Bytes -> paint(event.bytes)
                    is LineEvent.Word -> hear(event.word)
                    is LineEvent.Over -> {
                        // Its last word came while the picture was the one of now. Of a line that broke nobody knows until when it was.
                        if (event.end != TerminalEnd.Lost && isFresh) readAtMs = time()
                        end(event.end)
                    }
                }
                end(TerminalEnd.Lost) // it broke without a word
            }
        }

        /** A line ends once: when the phone has closed it, what its reader finds then is no broken line. */
        private fun end(end: TerminalEnd) { if (!isOver) over(end) }

        fun close() {
            isOver = true
            queue.clear()
            link.close()
            work.cancel()
        }

        private fun hear(word: TerminalWord) {
            when (word) {
                is TerminalWord.Open -> {
                    size = word.columns to word.rows
                    picture = TerminalPicture(word.columns, word.rows)
                    if (word.isShell) isShell = true
                    show(isSeen)
                    if (word.fits) canFit = true
                    if (wantsFit && isSeen) ask(asked)
                }
                is TerminalWord.Pane -> {
                    // At once and before anything else: the next bytes are made for it.
                    size = word.columns to word.rows
                    picture?.resize(word.columns, word.rows)
                    hand()
                }
                is TerminalWord.Present -> {
                    sight.present(word.bytes)
                    // Nothing new since then is a reading, too.
                    if (drawn > 0) readAtMs = time()
                    if (drawn >= word.bytes) picture?.settle()
                    hand()
                }
                is TerminalWord.Fitted -> {
                    noAnswer?.cancel()
                    sight.changed(paintsAnew = size != sizeAsked)
                    fitted(word)
                }
                is TerminalWord.End -> Unit // the line makes its Over of it
            }
        }

        private fun paint(bytes: ByteArray) {
            val picture = picture
            if (picture == null || isOver) return
            for (answer in picture.feed(bytes)) send(Out.Reply(answer))
            drawn += bytes.size
            sight.drew(drawn)
            if (!picture.isCertain) {
                strange = picture.strange
                throwKeysAway()
                return end(TerminalEnd.NotCertain(picture.strange.orEmpty()))
            }
            readAtMs = time()
            if (Out.Drawn !in queue) send(Out.Drawn)
            looksForTheCursor(picture)
            hand()
            if (phase != Phase.Live) {
                phase = Phase.Live
                tries = 0
                if (!mayDoubt) work.launch { delay(times.trust); mayDoubt = true }
            }
            quiet?.cancel()
            quiet = work.launch { delay(times.quiet); picture.settle(); hand() }
        }

        private fun looksForTheCursor(picture: TerminalPicture) {
            if (picture.cursor != null || picture.showings != showings) {
                showings = picture.showings
                hidden?.cancel()
                hidden = null
                isHidden = false
            }
            if (picture.cursor == null && hidden == null) hidden = work.launch { delay(times.hidden); isHidden = true; hand() }
        }

        /** What the person sees. The old glass stays until this line has painted something. */
        private fun hand() {
            val picture = picture ?: return
            val old = glass
            val sight = picture.cursor ?: if (isHidden) lastWords(picture.rows) else old?.sight
            if (drawn == 0L || (phase == Phase.Live && old != null && old.rows === picture.rows && old.cursor == picture.cursor &&
                    old.cursorShape == picture.cursorShape && old.columns == picture.columns && old.sight == sight)) return
            glass = Glass(picture.columns, picture.rows, picture.cursor, picture.cursorShape, sight)
        }

        // Out: everything goes through one queue with one writer. KOVAN reads the order: a key before or behind its question means
        // another thing.

        fun key(bytes: ByteArray) { if (bytes.isNotEmpty()) send(Out.Key(bytes, clock())) }

        fun show(seen: Boolean) {
            if (!seen) throwKeysAway()
            sight.look(seen)
            if (picture != null) send(Out.Word(PhoneWord.seen(seen)))
        }

        /** Asks for her window in this size, or for the old one. No key leaves until the computer has answered and her program has
         *  painted itself anew: it would answer a picture that is just going. */
        fun ask(size: Pair<Int, Int>?) {
            if (picture == null) return
            sizeAsked = this.size
            sight.changes()
            send(Out.Word(if (size == null) PhoneWord.fitNoMore() else PhoneWord.fit(size.first, size.second)))
            noAnswer?.cancel()
            noAnswer = work.launch {
                delay(times.fit)
                hear(TerminalWord.Fitted(false, TerminalWord.FitWhy.REFUSED))
            }
        }

        fun throwKeysAway() { if (queue.removeAll { it is Out.Key }) droppedKeys = true }

        private fun send(out: Out) {
            queue += out
            if (isWriting) return
            isWriting = true
            work.launch { write() }
        }

        private suspend fun write() {
            while (true) {
                val out = queue.removeFirstOrNull() ?: break
                val isThere = when (out) {
                    is Out.Reply -> link.type(out.answer.bytes, clock())
                    is Out.Word -> link.say(out.text)
                    Out.Drawn -> link.say(PhoneWord.drawn(drawn))
                    is Out.Key -> when {
                        clock() - out.pressedAt > times.patience || !mayType || !isFresh -> {
                            droppedKeys = true
                            throwKeysAway()
                            true
                        }
                        else -> link.type(out.bytes, out.pressedAt)
                    }
                }
                if (!isThere) break // the end of the line comes with its events
            }
            isWriting = false
        }
    }
}
