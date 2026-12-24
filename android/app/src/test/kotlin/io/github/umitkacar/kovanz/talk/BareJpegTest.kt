package io.github.umitkacar.kovanz.talk

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BareJpegTest {
    private fun bytes(vararg numbers: Int) = ByteArray(numbers.size) { numbers[it].toByte() }
    private fun part(mark: Int, vararg inside: Int) = bytes(0xFF, mark) + ByteBuffer.allocate(2).putShort((inside.size + 2).toShort()).array() + bytes(*inside)
    private val begin = bytes(0xFF, 0xD8)
    private val end = bytes(0xFF, 0xD9)
    /** The picture: an FF in it stands as FF 00, and a counting mark may stand between its lines. */
    private val scan = part(0xDA, 1, 1, 0, 0, 63, 0) + bytes(0x12, 0xFF, 0x00, 0x34, 0xFF, 0xD3, 0x56)
    private val head = part(0xE0, 0x4A, 0x46, 0x49, 0x46, 0)
    private val tables = part(0xDB, 0, 1, 2) + part(0xC0, 8, 0, 1, 0, 1) + part(0xC4, 0, 9)
    private val plain = begin + head + tables + scan + end

    @Test fun aPictureWithNothingBesideItStaysAsItIs() = assertArrayEquals(plain, bareJpeg(plain))

    @Test fun notesOfEveryKindGo() {
        val notes = part(0xE1, 0x45, 0x78, 0x69, 0x66) + part(0xE2, 1, 2) + part(0xED, 3) + part(0xEF, 4) + part(0xFE, 5, 6)
        assertArrayEquals(plain, bareJpeg(begin + head + notes + tables + scan + end))
        assertArrayEquals("also behind the tables", plain, bareJpeg(begin + head + tables + notes + scan + end))
    }

    /** Ultra HDR: a whole second JPEG behind the end of the first. */
    @Test fun aSecondPictureBehindTheFirstGoes() = assertArrayEquals(plain, bareJpeg(plain + plain))

    @Test fun aPictureInSeveralPassesStaysWhole() {
        val passes = begin + head + tables + scan + part(0xC4, 0, 7) + scan + end
        assertArrayEquals(passes, bareJpeg(passes))
    }

    @Test fun whatIsNotWholeIsNone() {
        for (length in 0 until plain.size) assertNull("cut at $length", bareJpeg(plain.copyOf(length)))
        assertNull(bareJpeg(byteArrayOf(1, 2, 3, 4, 5)))
        assertNull("a part that is longer than the file", bareJpeg(begin + bytes(0xFF, 0xDB, 0xFF, 0xFF, 1, 2)))
    }

    @Test fun aPhotoWithAPlaceLosesIt() {
        val photo = PhotoWithAPlace.of(plain, PhotoWithAPlace.TURNED_RIGHT)
        assertEquals(true, 0xE1 in PhotoWithAPlace.parts(photo))
        assertArrayEquals(plain, bareJpeg(photo))
    }
}
