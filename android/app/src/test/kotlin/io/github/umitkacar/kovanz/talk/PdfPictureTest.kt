package io.github.umitkacar.kovanz.talk

import android.graphics.Bitmap
import android.os.Binder
import android.os.Parcel
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Pages from a reader that a file may have taken over. The reader of the phone itself: GivenOnPhoneTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfPictureTest {
    private fun pages(answers: (reply: Parcel) -> Unit) = PdfPages(ReaderProcess(object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean { answers(reply!!); return true }
    }) {}, 1, PdfWords({ throw IOException() }, isHere = false) { null })

    @Test fun aReaderGivesNoPictureThatIsLargerThanAPage() = runBlocking {
        val drawn = pages { it.writeInt(1); Bitmap.createBitmap(4_001, 4_000, Bitmap.Config.ALPHA_8).writeToParcel(it, 0) }.draw(0, 100)
        assertTrue("${drawn?.width} x ${drawn?.height}", drawn == null || drawn.width.toLong() * drawn.height <= GivenInside.MOST_DOTS)
    }

    @Test fun itIsLookedAtBeforeThereIsAPicture() = runBlocking {
        fun drawn(wide: Int, high: Int) = runBlocking { pages { it.writeInt(wide); it.writeInt(high) }.draw(0, 4_000) }
        assertEquals(4_000 to 4_000, drawn(4_000, 4_000)?.let { it.width to it.height })
        for ((wide, high) in listOf(4_000 to 4_001, 4_001 to 1, 65_536 to 65_536, 0 to 0, -4 to -4, 1 to Int.MAX_VALUE, 100 to 0)) assertNull("$wide x $high", drawn(wide, high))
        assertNull("one that says nothing", pages {}.draw(0, 100))
    }
}
