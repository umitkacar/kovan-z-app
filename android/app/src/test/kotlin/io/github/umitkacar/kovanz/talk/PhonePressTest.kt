package io.github.umitkacar.kovanz.talk

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What leaves the phone of a photo: what the eye sees, and nothing else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhonePressTest {
    /** Red on the left half, blue on the right one. */
    private fun picture(width: Int, height: Int, form: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG, isClear: Boolean = false): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (!isClear) Canvas(bitmap).run { drawColor(Color.RED); clipRect(width / 2, 0, width, height); drawColor(Color.BLUE) }
        return ByteArrayOutputStream().also { bitmap.compress(form, 95, it) }.toByteArray()
    }
    private fun press(bytes: ByteArray) = runBlocking { PhonePress.jpeg(bytes) }
    private fun look(bytes: ByteArray): Bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    private fun ByteArray.says(words: String) = words in toString(Charsets.ISO_8859_1)
    private fun Bitmap.isMostly(color: Int, x: Int, y: Int) = getPixel(x, y).let { p -> listOf(Color::red, Color::green, Color::blue).all { part -> kotlin.math.abs(part(p) - part(color)) < 40 } }

    @Test fun nothingOfThePlaceTheTimeAndTheCameraGoesAlong() {
        val photo = PhotoWithAPlace.of(picture(400, 200), PhotoWithAPlace.TURNED_RIGHT)
        // The photo of this test is one: else the test would see nothing in anything.
        val place = FloatArray(2)
        assertTrue("the photo has a place", ExifInterface(ByteArrayInputStream(photo)).getLatLong(place) && place[0] == 40f && place[1] == -30f)
        assertTrue(photo.says(PhotoWithAPlace.CAMERA) && photo.says(PhotoWithAPlace.TIME) && 0xE1 in PhotoWithAPlace.parts(photo))

        val sent = press(photo)!!
        assertEquals("only the picture and how to read it", emptyList<Int>(), PhotoWithAPlace.parts(sent).filter { it in 0xE1..0xEF || it == 0xFE })
        for (word in listOf("Exif", PhotoWithAPlace.CAMERA, PhotoWithAPlace.TIME, "http", "GPS")) assertFalse(word, sent.says(word))
        assertFalse(ExifInterface(ByteArrayInputStream(sent)).getLatLong(place))
    }

    @Test fun aPhotoThatWasTakenUprightIsUpright() {
        val seen = look(press(PhotoWithAPlace.of(picture(400, 200), PhotoWithAPlace.TURNED_RIGHT))!!)
        assertEquals(200 to 400, seen.width to seen.height)
        assertTrue("its left side is on top now", seen.isMostly(Color.RED, 100, 50) && seen.isMostly(Color.BLUE, 100, 350))
    }

    @Test fun aLargePictureGetsSmallerAndASmallOneStays() {
        assertEquals(2_000 to 1_000, look(press(picture(4_000, 2_000))!!).run { width to height })
        assertEquals(300 to 200, look(press(picture(300, 200))!!).run { width to height })
        assertEquals("never thinner than one dot", 2_000 to 1, look(press(picture(5_000, 2))!!).run { width to height })
    }

    /** Letters on a clear ground would stand on black. */
    @Test fun whatIsClearBecomesWhite() = assertTrue(look(press(picture(40, 40, Bitmap.CompressFormat.PNG, isClear = true))!!).isMostly(Color.WHITE, 20, 20))

    @Test fun everyFormOfAPhoneBecomesAJpeg() {
        for (form in listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP_LOSSY)) {
            val sent = press(picture(60, 40, form))
            assertNotNull("$form", sent)
            assertEquals(listOf(0xFF, 0xD8, 0xFF), sent!!.take(3).map { it.toInt() and 0xFF })
        }
    }

    @Test fun whatIsNoPictureIsNone() {
        assertNull(press(ByteArray(0)))
        assertNull(press("%PDF-1.7 and more".toByteArray()))
        assertNull("half a picture", press(picture(400, 200).copyOf(300)))
    }
}
