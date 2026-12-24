package io.github.umitkacar.kovanz.link

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Reads a QR code from the grey picture of a camera, on the phone itself. Nothing of the picture is kept. */
object CodeReader {
    /** [row] bytes for each line, of which the first [width] are the picture. Null: no code in it. */
    fun read(grey: ByteArray, row: Int, width: Int, height: Int): String? {
        val picture = PlanarYUVLuminanceSource(grey, row, height, 0, 0, width, height, false)
        // A dark terminal shows the code light on dark.
        return read(picture) ?: read(picture.invert())
    }

    private fun read(picture: LuminanceSource) = try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture))).text } catch (_: ReaderException) { null }
}
