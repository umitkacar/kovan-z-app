package io.github.umitkacar.kovanz.talk

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Draws a picture anew with the decoder of the phone, so every form that it can show can be sent, HEIC as well. The decoder turns the
 * picture upright and makes it smaller while it reads, so that a very large one never lies in memory as a whole.
 */
object PhonePress : PhotoPress {
    private const val QUALITY = 85

    override suspend fun jpeg(bytes: ByteArray): ByteArray? = withContext(Dispatchers.Default) {
        try { draw(bytes) } catch (_: IOException) { null } catch (_: OutOfMemoryError) { null }
    }

    private fun draw(bytes: ByteArray): ByteArray? {
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // A computer that does not know the wide colours of a phone would show pale ones.
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val (width, height) = info.size.width to info.size.height
            val longest = max(width, height)
            if (longest > PhotoPress.LONGEST_SIDE) {
                fun smaller(side: Int) = max(1L, side.toLong() * PhotoPress.LONGEST_SIDE / longest).toInt()
                decoder.setTargetSize(smaller(width), smaller(height))
            }
        }
        val whole = if (picture.hasAlpha()) picture.onWhite() else picture
        // The second picture of an Ultra HDR photo, for bright screens. No agent sees it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) whole.gainmap = null
        return ByteArrayOutputStream().takeIf { whole.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }?.let { bareJpeg(it.toByteArray()) }
    }

    /** A JPEG knows no transparency; it would be black, and dark letters on it could not be read. */
    private fun Bitmap.onWhite(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { paper ->
        Canvas(paper).apply { drawColor(Color.WHITE); drawBitmap(this@onWhite, 0f, 0f, null) }
        recycle()
    }
}
