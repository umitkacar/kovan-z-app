package io.github.umitkacar.kovanz.terminal

/** The colours that a program names, as the iPhone app shows them: the sixteen of a Mac's terminal, a cube of 216 and 24 greys. */
internal object TerminalColours {
    fun argb(tint: Tint): Int = when (tint) {
        is Tint.True -> argb(tint.red, tint.green, tint.blue)
        is Tint.Numbered -> table[tint.number.coerceIn(0, 255)]
    }

    private fun argb(red: Int, green: Int, blue: Int) = (0xff shl 24) or (red shl 16) or (green shl 8) or blue

    private val sixteen = intArrayOf(
        0x000000, 0xc23621, 0x25bc24, 0xadad27, 0x492ee1, 0xd338d3, 0x33bbc8, 0xcbcccd, 0x818383, 0xfc391f, 0x31e722, 0xeaec23, 0x5833ff, 0xf935f8, 0x14f0f0, 0xe9ebeb,
    )

    private val table = IntArray(256) { n ->
        fun step(of: Int) = if (of == 0) 0 else 55 + 40 * of
        when {
            n < 16 -> (0xff shl 24) or sixteen[n]
            n < 232 -> (n - 16).let { argb(step(it / 36), step(it / 6 % 6), step(it % 6)) }
            else -> (8 + 10 * (n - 232)).let { argb(it, it, it) }
        }
    }
}
