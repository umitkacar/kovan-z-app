package io.github.umitkacar.kovanz.link

import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.Image
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A pairing code in the grey picture of a camera, as its bytes lie in the memory. */
class CodeReaderTest {
    private val link = "kovan://pair?v=1&host=192.168.0.20&port=8765&fp=${"ab".repeat(32)}&code=${"A".repeat(43)}&name=my-mac"
    private val width = 640
    private val height = 480
    private val row = 704

    /** The code stands in the middle; behind each line lie bytes that are not of the picture. */
    private fun picture(text: String, format: BarcodeFormat = BarcodeFormat.QR_CODE, change: (x: Int, y: Int, grey: Int) -> Int = { _, _, grey -> grey }): ByteArray {
        val code = MultiFormatWriter().encode(text, format, 400, 400, mapOf(EncodeHintType.MARGIN to 4))
        return ByteArray(row * height) { at ->
            val (x, y) = at % row to at / row
            val dark = x - 120 in 0 until code.width && y - 40 in 0 until code.height && code[x - 120, y - 40]
            (if (x >= width) 0 else change(x, y, if (dark) 40 else 200)).toByte()
        }
    }
    private fun read(picture: ByteArray) = CodeReader.read(picture, row, width, height)

    @Test fun darkOnLightAndLightOnDark() {
        assertEquals(link, read(picture(link)))
        assertEquals("a dark terminal", link, read(picture(link) { _, _, grey -> 240 - grey }))
    }

    @Test fun inTheShade() = assertEquals(link, read(picture(link) { x, _, grey -> grey * (400 + x) / 1040 }))

    @Test fun aPictureWithoutACode() {
        assertNull(read(ByteArray(row * height) { (it * 31 % 251).toByte() }))
        assertNull("another kind of code", read(picture("4006381333931", BarcodeFormat.EAN_13)))
        assertNull("half of it is covered", read(picture(link) { x, _, grey -> if (x > 320) 200 else grey }))
    }

    /** One picture of the camera, as it comes to the reader. */
    private inner class Taken(private val grey: ByteArray) : ImageProxy {
        var closed = 0
        override fun close() { closed++ }
        override fun getPlanes() = arrayOf<ImageProxy.PlaneProxy>(object : ImageProxy.PlaneProxy {
            override val rowStride get() = row
            override val pixelStride get() = 1
            override val buffer: ByteBuffer get() = ByteBuffer.wrap(grey)
        })
        override val width get() = this@CodeReaderTest.width
        override val height get() = this@CodeReaderTest.height
        override val format get() = ImageFormat.YUV_420_888
        override val cropRect: Rect get() = error("not asked")
        override fun setCropRect(rect: Rect?) = error("not asked")
        override fun getImageInfo(): ImageInfo = error("not asked")
        override fun getImage(): Image? = error("the picture itself is not asked for")
    }

    @Test fun eachPictureIsGivenBack() {
        val withCode = Taken(picture(link))
        // As some cameras give it: the last line ends with the picture.
        val short = Taken(picture(link).copyOf(row * height - (row - width)))
        val without = Taken(ByteArray(row * height))
        assertEquals(listOf(link, link, null), listOf(withCode, short, without).map(::readAndDrop))
        assertEquals(listOf(1, 1, 1), listOf(withCode, short, without).map { it.closed })
    }

    /** What takes a photo or a film, keeps a picture or sends one is not there, and one file alone knows the camera. */
    @Test fun noPictureIsKeptOrSent() {
        val sources = File(System.getProperty("kovanz.main")!!).resolve("kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources were read", sources.size > 50)
        val codes = sources.associate { it.name to it.readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("(?m)//.*$"), "") }
        fun naming(word: String) = codes.filterValues { word in it }.keys
        assertEquals(setOf("PhoneEye.kt"), naming("androidx.camera") + naming("ImageProxy"))
        for (never in listOf("ImageCapture", "VideoCapture", "android.hardware.camera2", "ACTION_IMAGE_CAPTURE", "ACTION_VIDEO_CAPTURE", "TakePicture", "CaptureVideo", "com.google.mlkit", "com.google.android.gms")) assertEquals(never, emptySet<String>(), naming(never))
        for (file in listOf("PhoneEye.kt", "CodeReader.kt", "CodeScan.kt")) for (never in listOf("java.io", "java.net", "okhttp", "File", "OutputStream", "Bitmap(", "toBitmap", "SignedLine", "PinnedLine", "SharedPreferences", "Uri", "Intent"))
            assertTrue("$file: $never", never !in codes.getValue(file).replace("BinaryBitmap(", ""))
    }
}
