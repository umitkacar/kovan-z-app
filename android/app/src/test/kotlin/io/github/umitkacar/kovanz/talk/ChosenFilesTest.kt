package io.github.umitkacar.kovanz.talk

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChosenFilesTest {
    @Test fun aFileIsReadWholeOrNotAtAll() {
        val bytes = ByteArray(200_000) { it.toByte() }
        assertArrayEquals(bytes, ByteArrayInputStream(bytes).readAtMost(200_000))
        assertNull(ByteArrayInputStream(bytes).readAtMost(199_999))
        assertEquals(0, ByteArrayInputStream(ByteArray(0)).readAtMost(10)!!.size)
    }

    /** A document of the cloud can say nothing about its size, or lie. */
    @Test fun aFileWithoutAnEndDoesNotFillThePhone() {
        var given = 0L
        val endless = object : InputStream() {
            override fun read() = 0.also { given++ }
            override fun read(b: ByteArray, off: Int, len: Int) = len.also { given += it }
        }
        assertNull(endless.readAtMost(1_000_000))
        assertTrue("$given", given < 1_200_000)
    }
}
