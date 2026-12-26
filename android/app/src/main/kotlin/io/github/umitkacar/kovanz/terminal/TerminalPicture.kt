package io.github.umitkacar.kovanz.terminal

/** How a sign looks. A colour is null for the paper or ink of the app, else see [Tint]. */
data class Pen(val ink: Tint? = null, val paper: Tint? = null, val line: Tint? = null, val under: Under = Under.NONE, val looks: Set<Look> = emptySet()) {
    enum class Look { BOLD, FAINT, ITALIC, BLINKING, TURNED, HIDDEN, STRUCK, OVERLINED }
    enum class Under { NONE, SINGLE, DOUBLE, CURLED, DOTTED, DASHED }
}

/** One of the 256 numbered colours, or a true one. */
sealed interface Tint {
    data class Numbered(val number: Int) : Tint
    data class True(val red: Int, val green: Int, val blue: Int) : Tint
}

/** What takes one cell or two: a sign with everything that is joined to it. */
data class Cell(val text: String, val width: Int, val pen: Pen)

/** Counted from zero. */
data class Cursor(val row: Int, val column: Int)

/** All that the phone ever says by itself. Whatever a program on the computer prints, nothing else can leave here. */
enum class Answer(text: String) {
    /** Everything before this has been worked off. */
    DONE("\u001b[0n"),
    PASTE_MARKS_ON("\u001b[?2004;1\$y"),
    PASTE_MARKS_OFF("\u001b[?2004;2\$y"),
    /** A swipe never becomes arrow keys, whatever was set. */
    NO_ARROWS_FOR_SWIPES("\u001b[?1007;2\$y");

    private val sign = text.toByteArray()
    val bytes: ByteArray get() = sign.copyOf()
}

/**
 * The picture of an agent's pane, from the bytes of `/v2/terminal`.
 *
 * These are not the bytes of a program. KOVAN's own view paints them (its src/mux/paint.rs), and it knows a short list only:
 * go to a row, wipe it, write it with its colours; everything anew; the cursor; what the program asked of its terminal; and
 * three questions, and the sign that a picture is complete. So there is no scrolling here, no title, clipboard, link or picture, and nothing that would have to be shut.
 *
 * What is not on the list is never skipped in silence: from then on [isCertain] is false. The page says so, sends no key, and
 * opens the terminal anew, with a new picture.
 *
 * For one thread, the one that takes the keys as well: then an answer never overtakes a key.
 */
class TerminalPicture(columns: Int, rows: Int, private val width: (Int) -> Int = SignWidth::of) {
    var columns = columns.coerceIn(1, LARGEST)
        private set
    /**
     * Whole rows: one that is being written stands here when it is finished, or as far as it came when nothing more comes
     * ([settle]). A row that was handed out never changes, and one that was not painted again stays the same object, so `===`
     * tells what has to be drawn.
     */
    var rows: List<List<Cell>> = List(rows.coerceIn(1, LARGEST)) { emptyList() }
        private set
    val isCertain: Boolean get() = strange == null
    /** The first thing that was not on the list, for a report of a fault: its kind and none of the words on the screen. */
    var strange: String? = null
        private set
    /** Null: hidden. */
    val cursor: Cursor? get() = place.takeIf { isCursorShown }
    /** So often the program has shown it. Each picture on its way hides it first, and so an end without it does not say that it stays hidden. */
    var showings = 0
        private set
    /** 0 is the one that the person has chosen, else as in `CSI n SP q`. */
    var cursorShape = 0
        private set

    /** The program wants the other form of the arrow keys (DECCKM). */
    val arrowsForProgram: Boolean get() = 1 in modes
    /** The program wants to know what was pasted and what was typed. */
    val marksPastes: Boolean get() = 2004 in modes
    /** The program takes the mouse: a wheel report is for it, and it scrolls by itself. */
    val takesMouse: Boolean get() = MOUSE.any { it in modes }

    private val modes = mutableSetOf<Int>()
    private var isCursorShown = true
    private var place = Cursor(0, 0)
    private var pen = Pen()
    /** The row that was just wiped takes text until the cursor goes elsewhere. */
    private var open: MutableList<Cell>? = null
    private var isJoined = false
    /** Cells of the open row that are taken. */
    private var taken = 0
    /** Within a string for the terminal itself, such as a title. The view never sends one: it is thrown away up to its end. */
    private var isInString = false
    /** Sizes that the computer has named and not painted yet. Until then rows of an old size may come, and that is no fault. */
    private var unpainted = 0
    /** The cursor was sent below the picture, for a row of the old size. */
    private var isOutside = false
    private var held = ByteArray(0)

    /**
     * The picture has another size now. KOVAN paints everything anew; until then the old picture stands, cut or filled up. The
     * word about it may come between two bytes of an old row.
     */
    fun resize(columns: Int, rows: Int) {
        val wide = columns.coerceIn(1, LARGEST)
        val high = rows.coerceIn(1, LARGEST)
        if (wide == this.columns && high == this.rows.size) return
        close()
        this.columns = wide
        this.rows = List(high) { cut(this.rows.getOrElse(it) { emptyList() }) }
        place = Cursor(minOf(place.row, high - 1), minOf(place.column, wide - 1))
        unpainted++
    }

    private fun cut(row: List<Cell>): List<Cell> {
        var end = 0
        val fits = row.takeWhile { cell -> (end + cell.width <= columns).also { end += cell.width } }
        return if (fits.size == row.size) row else fits
    }

    /** Cut anywhere, also within a letter. The answers have to go to the computer in this order, before any later key. */
    fun feed(bytes: ByteArray): List<Answer> {
        val data = held + bytes
        val answers = mutableListOf<Answer>()
        var at = 0
        while (at < data.size) {
            val next = if (isInString) string(data, at) else if (data[at] == ESCAPE) control(data, at, answers) else text(data, at)
            if (next == at) break
            at = next
        }
        held = data.copyOfRange(at, data.size)
        return answers
    }

    /**
     * Nothing has come for a moment, or the computer has said that the picture is complete: [rows] gets the last row as far as
     * it came. Behind a finished one the view says nothing when the cursor is hidden, and a slow line may stop in the middle of
     * one: it goes on where it stopped.
     */
    fun settle() {
        val row = open ?: return
        if (rows[place.row] != row) rows = rows.toMutableList().also { it[place.row] = row.toList() }
    }

    /** The cursor goes elsewhere: this row is finished. */
    private fun close() {
        settle()
        open = null
        isJoined = false
    }

    // Text

    /** Where it goes on, or [from] when the letter there is not complete yet. */
    private fun text(data: ByteArray, from: Int): Int {
        val first = data[from].toInt() and 0xff
        val size = when {
            first < 0x80 -> 1
            first in 0xc2..0xdf -> 2
            first in 0xe0..0xef -> 3
            first in 0xf0..0xf4 -> 4
            else -> 0
        }
        var good = minOf(size, 1)
        while (good in 1 until size && from + good < data.size && data[from + good].toInt() and 0xc0 == 0x80) good++
        if (size > 0 && good < size && from + good == data.size) return from
        if (good == 0 || good < size) {
            write(0xfffd)
            return from + maxOf(good, 1)
        }
        // Java refuses what is too long or half of a pair, and then gives more than one sign.
        val sign = String(data, from, size, Charsets.UTF_8)
        write(if (sign.codePointCount(0, sign.length) == 1) sign.codePointAt(0) else 0xfffd)
        return from + size
    }

    private fun write(sign: Int) {
        val row = open
        if (row == null && unpainted > 0) return
        if (row == null || sign < 0x20 || sign in 0x7f..0x9f) return refuse(if (row == null) "outside" else "sign ${sign.toString(16)}")
        val last = row.lastOrNull()
        val own = width(sign)
        val joins = when {
            last == null -> null
            isJoined -> last.width                                                              // behind a joiner
            sign == TEXT_AS_PICTURE && last.width == 1 -> 2
            own == 0 -> last.width
            sign in SKINS && last.width == 2 -> 2
            sign in FLAGS && last.text.codePointCount(0, last.text.length) == 1 && last.text.codePointAt(0) in FLAGS -> 2
            else -> null
        }
        isJoined = last != null && sign == JOINER
        val text = String(Character.toChars(sign))
        val more = if (joins != null && last != null) joins - last.width else maxOf(own, 1)
        if (taken + more > columns) return if (unpainted > 0) Unit else refuse("row-too-long")
        if (joins != null && last != null) {
            if (last.text.length + text.length > LONGEST_SIGN) return refuse("sign-too-long")
            row[row.size - 1] = last.copy(text = last.text + text, width = joins)
        } else {
            row += Cell(text, more, pen)
        }
        taken += more
    }

    private fun refuse(what: String) {
        if (strange == null) strange = what
    }

    // Controls

    /** It ends with BEL or `ESC \`. */
    private fun string(data: ByteArray, from: Int): Int {
        for (at in from until data.size) when (data[at]) {
            BELL -> return at + 1.also { isInString = false }
            ESCAPE -> {
                if (at + 1 == data.size) return at
                if (data[at + 1] == '\\'.code.toByte()) return at + 2.also { isInString = false }
            }
        }
        return data.size
    }

    private fun control(data: ByteArray, from: Int, answers: MutableList<Answer>): Int {
        if (from + 1 == data.size) return from
        if (data[from + 1] == ']'.code.toByte()) {
            // It stands in the bytes themselves. The computer's word about it counts up to its end, and that word is heard.
            val size = minOf(PRESENT.size, data.size - from)
            if ((0 until size).all { data[from + it] == PRESENT[it] }) return if (size == PRESENT.size) from + size else from
        }
        if (data[from + 1] != '['.code.toByte()) {
            refuse("ESC ${data[from + 1]}")
            isInString = data[from + 1].toInt().toChar() in "]PX^_"
            return from + 2
        }
        var end = from + 2
        while (end < data.size && data[end] in 0x20..0x3f) end++
        if (end == data.size && end - from < LONGEST) return from
        if (end == data.size || data[end] !in 0x40..0x7e) {
            refuse("endless")
            return end
        }
        val word = String(data, from + 2, end - from - 2, Charsets.US_ASCII)
        if (!obey(word, data[end].toInt().toChar(), answers)) refuse("CSI ${word.take(LONGEST_SIGN)}${data[end].toInt().toChar()}")
        return end + 1
    }

    /** False: this is not on the list. */
    private fun obey(word: String, last: Char, answers: MutableList<Answer>): Boolean {
        when {
            last == 'm' -> return colour(word)
            last == 'H' -> {
                val (row, column) = numbers(word, 2) ?: return false
                close()
                isOutside = row > rows.size
                if ((isOutside || column > columns) && unpainted == 0) return false
                place = Cursor(row.coerceIn(1, rows.size) - 1, column.coerceIn(1, columns) - 1)
            }
            last == 'K' && word == "2" -> {
                close()
                if (!isOutside) open = mutableListOf()
                taken = 0
            }
            last == 'J' && word == "2" -> {
                close()
                rows = List(rows.size) { emptyList() }
                if (unpainted > 0) unpainted--
            }
            last == 'q' && word.endsWith(" ") -> cursorShape = numbers(word.dropLast(1), 1)?.first() ?: return false
            last == 'n' && word == "5" -> answers += Answer.DONE
            last == 'p' && word == "?2004$" -> answers += if (marksPastes) Answer.PASTE_MARKS_ON else Answer.PASTE_MARKS_OFF
            last == 'p' && word == "?1007$" -> answers += Answer.NO_ARROWS_FOR_SWIPES
            (last == 'h' || last == 'l') && word.startsWith("?") -> when (val mode = word.drop(1).toIntOrNull() ?: return false) {
                25 -> { isCursorShown = last == 'h'; if (isCursorShown) showings++ }
                1, 2004, in MOUSE -> if (last == 'h') modes.add(mode) else modes.remove(mode)
                in WITHOUT_EFFECT -> Unit
                else -> return false
            }
            (last == 's' || last == 'r') && word == "?1007" -> Unit
            else -> return false
        }
        return true
    }

    private fun numbers(word: String, count: Int): List<Int>? {
        val given = if (word.isEmpty()) emptyList() else word.split(';').map { if (it.isEmpty()) 1 else it.toIntOrNull() ?: return null }
        return if (given.size > count) null else given + List(count - given.size) { 1 }
    }

    /** `CSI ... m`: the numbers from left to right. A part with colons is one, the older form of a colour takes the next ones along. */
    private fun colour(word: String): Boolean {
        val parts = ArrayDeque(word.split(';'))
        var new = pen
        while (parts.isNotEmpty()) {
            // The terminal core of KOVAN writes 53, the line above a sign, as `5:3`.
            val part = parts.removeFirst().let { if (it == "5:3") "53" else it }.split(':').toMutableList()
            if (part.size > 1 && part[0] != "4" && part[0] !in COLOURED) return false
            if (part.size == 1 && part[0] in COLOURED) repeat(if (parts.firstOrNull() == "5") 2 else 4) { part += parts.removeFirstOrNull() ?: return false }
            val number = part[0].ifEmpty { "0" }.toIntOrNull() ?: return false
            new = when (number) {
                0 -> Pen()
                in LOOKS -> new.copy(looks = new.looks + LOOKS.getValue(number))
                4 -> new.copy(under = Pen.Under.entries.getOrNull(part.getOrElse(1) { "1" }.toIntOrNull() ?: return false) ?: return false)
                21 -> new.copy(under = Pen.Under.DOUBLE)
                in 30..37 -> new.copy(ink = Tint.Numbered(number - 30))
                in 90..97 -> new.copy(ink = Tint.Numbered(number - 82))
                in 40..47 -> new.copy(paper = Tint.Numbered(number - 40))
                in 100..107 -> new.copy(paper = Tint.Numbered(number - 92))
                38 -> new.copy(ink = ink(part) ?: return false)
                48 -> new.copy(paper = ink(part) ?: return false)
                58 -> new.copy(line = ink(part) ?: return false)
                39 -> new.copy(ink = null)
                49 -> new.copy(paper = null)
                else -> return false
            }
        }
        pen = new
        return true
    }

    /** `38:5:n`, `38:2:r:g:b` or `38:2::r:g:b`. */
    private fun ink(part: List<String>): Tint? {
        val numbers = part.drop(2).filter { it.isNotEmpty() }.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        return when {
            part[1] == "5" && numbers.size == 1 -> Tint.Numbered(numbers[0])
            part[1] == "2" && numbers.size == 3 -> Tint.True(numbers[0], numbers[1], numbers[2])
            else -> null
        }
    }

    private companion object {
        const val ESCAPE = 0x1b.toByte()
        const val BELL = 0x07.toByte()
        /** KOVAN's answer to a phone that looks: before this stands the picture of now (server/kovan_app/terminal.py). */
        val PRESENT = "\u001b]5682;present\u001b\\".toByteArray()
        /** Longer than any control of the view: a computer that never ends one must not fill the memory. */
        const val LONGEST = 256
        const val JOINER = 0x200d
        const val TEXT_AS_PICTURE = 0xfe0f
        val SKINS = 0x1f3fb..0x1f3ff
        val FLAGS = 0x1f1e6..0x1f1ff
        val COLOURED = setOf("38", "48", "58")
        val LOOKS = mapOf(1 to Pen.Look.BOLD, 2 to Pen.Look.FAINT, 3 to Pen.Look.ITALIC, 5 to Pen.Look.BLINKING, 7 to Pen.Look.TURNED,
            8 to Pen.Look.HIDDEN, 9 to Pen.Look.STRUCK, 53 to Pen.Look.OVERLINED)
        val MOUSE = setOf(1000, 1002, 1003)
        /** The other screen, the end of a line and the form of the mouse's reports: the view has done what they ask. */
        val WITHOUT_EFFECT = setOf(7, 1005, 1006, 1007, 1049)
        /** As the contract has it for the size of a pane. */
        const val LARGEST = 1000
        /** Far more than the core of KOVAN keeps for one cell (32 bytes). */
        const val LONGEST_SIGN = 64
    }
}
