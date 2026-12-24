package io.github.umitkacar.kovanz.terminal

/** The keys that a phone's keyboard does not have, in the form that the program asked for. */
enum class TerminalKey(private val plain: String, private val forProgram: String = plain) {
    ESCAPE("\u001b"), TAB("\t"), BACK_TAB("\u001b[Z"), ENTER("\r"),
    UP("\u001b[A", "\u001bOA"), DOWN("\u001b[B", "\u001bOB"), RIGHT("\u001b[C", "\u001bOC"), LEFT("\u001b[D", "\u001bOD");

    fun bytes(arrowsForProgram: Boolean): ByteArray = (if (arrowsForProgram) forProgram else plain).toByteArray()
}

/** The ctrl key of a phone: one tap holds it for the next key, a second one locks it, a third lets go. */
enum class ControlKey {
    UP, ONCE, LOCKED;

    val isDown get() = this != UP
    fun tapped() = when (this) { UP -> ONCE; ONCE -> LOCKED; LOCKED -> UP }
    /** A key was pressed with it. */
    fun used() = if (this == ONCE) UP else this
}

object TerminalKeys {
    /** This byte would end KOVAN's view. The computer drops it as well. */
    private const val END_OF_THE_VIEW = 0x1d.toChar()

    /** What the keyboard gives. A new line is Enter. */
    fun typed(text: String, control: Boolean = false): ByteArray {
        val signs = text.replace("\r\n", "\r").replace('\n', '\r')
        return (if (control && signs.length == 1) controlled(signs[0]).toString() else signs).filter { it != END_OF_THE_VIEW }.toByteArray()
    }

    /** ctrl and a letter, or one of `@ [ \ ^ _ ?` and the blank. Anything else stays what it is. */
    private fun controlled(sign: Char): Char = when (sign) {
        in 'a'..'z' -> sign - 0x60
        in '@'..'_' -> sign - 0x40
        ' ' -> 0.toChar()
        '?' -> 0x7f.toChar()
        else -> sign
    }

    /**
     * Text from the clipboard. Its control signs are left out, so nothing in it can press a key or end the marks around it.
     * Without marks every line end would be an Enter: the program gets blanks for them.
     */
    fun pasted(text: String, marksPastes: Boolean): ByteArray {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n').filter { it == '\n' || it == '\t' || !it.isISOControl() }
        return (if (marksPastes) "\u001b[200~${clean.replace('\n', '\r')}\u001b[201~" else clean.replace('\n', ' ').replace('\t', ' ')).toByteArray()
    }

    /**
     * A finger that goes on where the picture ends looks back in the pane. KOVAN's view takes the reports of a mouse wheel for
     * that, three lines each, and never types them. [steps]: positive ones lead to older lines. Counted from one.
     */
    fun wheel(steps: Int, column: Int, row: Int): ByteArray {
        val report = "\u001b[<${if (steps > 0) 64 else 65};${maxOf(1, column)};${maxOf(1, row)}M"
        return report.repeat(kotlin.math.abs(steps.coerceIn(-MOST_STEPS, MOST_STEPS))).toByteArray()
    }

    /** One jump of a finger is not the whole history. */
    private const val MOST_STEPS = 20
}
