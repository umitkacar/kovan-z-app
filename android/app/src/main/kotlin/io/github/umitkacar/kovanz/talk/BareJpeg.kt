package io.github.umitkacar.kovanz.talk

import java.io.ByteArrayOutputStream

/**
 * A JPEG with the picture and nothing beside it. The phone writes these bytes itself, and phones differ: some put notes of their own
 * in, and from Android 14 on a second picture for bright screens can hang behind the first. So every part that is not needed to read
 * the picture goes, and everything behind its end. Null: this is no whole JPEG.
 */
internal fun bareJpeg(jpeg: ByteArray): ByteArray? {
    fun at(i: Int) = jpeg[i].toInt() and 0xFF
    if (jpeg.size < 4 || at(0) != 0xFF || at(1) != 0xD8) return null
    val out = ByteArrayOutputStream(jpeg.size)
    out.write(jpeg, 0, 2)
    var i = 2
    while (i + 1 < jpeg.size) {
        if (at(i) != 0xFF) return null
        val mark = at(i + 1)
        // Signs that only fill.
        if (mark == 0xFF) { i++; continue }
        if (mark == 0xD9) { out.write(jpeg, i, 2); return out.toByteArray() }
        if (i + 3 >= jpeg.size) return null
        var end = i + 2 + ((at(i + 2) shl 8) or at(i + 3))
        // The picture itself follows its head without a length, up to the next mark. 00 and the counting marks belong to it.
        if (mark == 0xDA) while (end + 1 < jpeg.size && !(at(end) == 0xFF && at(end + 1) != 0 && at(end + 1) !in 0xD0..0xD7)) end++
        if (end > jpeg.size) return null
        val isBeside = mark in 0xE1..0xEF || mark == 0xFE
        if (!isBeside) out.write(jpeg, i, end - i)
        i = end
    }
    return null
}
