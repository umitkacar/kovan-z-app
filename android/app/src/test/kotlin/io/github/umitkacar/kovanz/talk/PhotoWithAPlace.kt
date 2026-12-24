package io.github.umitkacar.kovanz.talk

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A photo as a camera writes it: the notes beside the picture say where and when it was taken, with which camera, and which side is up. The place is in the open sea. */
internal object PhotoWithAPlace {
    const val CAMERA = "Testcam"
    const val TIME = "2026:12:23 17:00:00"
    /** The camera was held upright: the picture has to be turned to the right by a quarter. */
    const val TURNED_RIGHT = 6

    private class Note(val tag: Int, val type: Int, val count: Int, val value: ByteArray)

    /** Puts the notes behind the first two bytes of a [jpeg]. */
    fun of(jpeg: ByteArray, way: Int): ByteArray {
        val exif = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + notes(way)
        val head = ByteBuffer.allocate(4).putShort(0xFFE1.toShort()).putShort((exif.size + 2).toShort()).array()
        return jpeg.copyOfRange(0, 2) + head + exif + jpeg.copyOfRange(2, jpeg.size)
    }

    /** The marks of the parts of a JPEG up to the picture itself, such as 0xE1 for the notes of a camera. */
    fun parts(jpeg: ByteArray): List<Int> {
        val found = mutableListOf<Int>()
        var at = 2
        while (at + 4 <= jpeg.size && jpeg[at] == 0xFF.toByte()) {
            val mark = jpeg[at + 1].toInt() and 0xFF
            found += mark
            if (mark == 0xDA) break
            at += 2 + (((jpeg[at + 2].toInt() and 0xFF) shl 8) or (jpeg[at + 3].toInt() and 0xFF))
        }
        return found
    }

    private fun words(text: String) = text.toByteArray(Charsets.US_ASCII) + 0
    private fun number(n: Int) = ByteBuffer.allocate(4).putInt(n).array()
    private fun small(n: Int) = ByteBuffer.allocate(4).putShort(n.toShort()).array()
    private fun parts(vararg numbers: Int) = ByteBuffer.allocate(numbers.size * 8).apply { for (n in numbers) { putInt(n); putInt(1) } }.array()

    private fun notes(way: Int): ByteArray {
        val place = { listOf(Note(1, 2, 2, words("N")), Note(2, 5, 3, parts(40, 0, 0)), Note(3, 2, 2, words("W")), Note(4, 5, 3, parts(30, 0, 0))) }
        val first = { gpsAt: Int -> listOf(Note(0x010F, 2, CAMERA.length + 1, words(CAMERA)), Note(0x0112, 3, 1, small(way)), Note(0x0132, 2, TIME.length + 1, words(TIME)), Note(0x8825, 4, 1, number(gpsAt))) }
        val gpsAt = 8 + list(first(0), 8).size
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).put("MM".toByteArray()).putShort(42).putInt(8).array() + list(first(gpsAt), 8) + list(place(), gpsAt)
    }

    /** One list of notes that begins at [at]. What is longer than four bytes stands behind the list. */
    private fun list(notes: List<Note>, at: Int): ByteArray {
        val behind = ByteArrayOutputStream()
        val after = at + 2 + notes.size * 12 + 4
        val list = ByteBuffer.allocate(2 + notes.size * 12 + 4).putShort(notes.size.toShort())
        for (note in notes) {
            list.putShort(note.tag.toShort()).putShort(note.type.toShort()).putInt(note.count)
            if (note.value.size <= 4) list.put(note.value.copyOf(4)) else { list.putInt(after + behind.size()); behind.write(note.value); if (behind.size() % 2 == 1) behind.write(0) }
        }
        return list.putInt(0).array() + behind.toByteArray()
    }
}
