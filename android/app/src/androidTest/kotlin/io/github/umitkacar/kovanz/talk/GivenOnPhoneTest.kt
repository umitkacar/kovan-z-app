package io.github.umitkacar.kovanz.talk

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.GivenFile
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A PDF and a picture of hers with the phone's own readers, which no test without a phone has. */
@RunWith(AndroidJUnit4::class)
class GivenOnPhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val place = File(context.cacheDir, "given-test")
    private val folder = GivenFolder(place)

    private fun read(kind: FileKind, bytes: ByteArray) = runBlocking { GivenInside.of(GivenShelf.Shown(GivenFile("0", "x", kind, bytes.size.toLong(), "", 0), bytes), folder, context) }

    /** One page for each colour, each one 200 by 100. */
    private fun pdf(vararg colors: Int) = ByteArrayOutputStream().also { out ->
        val document = PdfDocument()
        colors.forEachIndexed { i, color ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(200, 100, i + 1).create())
            page.canvas.drawRect(50f, 25f, 150f, 75f, Paint().apply { this.color = color })
            document.finishPage(page)
        }
        document.writeTo(out)
        document.close()
    }.toByteArray()

    @Test fun everyPageIsDrawnAsWideAsItIsAskedFor() = runBlocking {
        val leaves = read(FileKind.PDF, pdf(Color.RED, Color.BLUE)) as GivenInside.Leaves
        assertEquals(2, leaves.count)
        assertTrue("nothing of it has a name on the disk", place.walk().none { it.isFile })
        // The list asks for several at a time, and the reader of the phone holds one page open.
        val drawn = listOf(0, 1, 0, 1).map { async { leaves.draw(it, 400) } }.awaitAll()
        for ((i, picture) in drawn.withIndex()) {
            assertEquals(400 to 200, picture!!.width to picture.height)
            assertEquals(if (i % 2 == 0) Color.RED else Color.BLUE, picture.getPixel(200, 100))
            assertEquals("paper is white", Color.WHITE, picture.getPixel(5, 5))
        }
        assertEquals(2f, leaves.shapes[0])
        val large = leaves.draw(0, 20_000)!!
        assertTrue("no page takes all the memory", large.width.toLong() * large.height <= GivenInside.MOST_DOTS + large.width)
        leaves.close()
        assertNull("a page that is asked for after that is none", leaves.draw(0, 100))
    }

    /** The process of the reader ends in the middle of its work: a sentence on the page and no end of the app. */
    @Test fun aReaderThatDiesTakesNothingWithIt() = runBlocking {
        val leaves = read(FileKind.PDF, pdf(*IntArray(40) { Color.RED })) as GivenInside.Leaves
        val drawn = (0 until 40).map { async(Dispatchers.IO) { leaves.draw(it, 4_000) } }
        assertNotNull(drawn.first().await())
        leaves.close()
        assertTrue("what was not drawn yet is none", drawn.awaitAll().any { it == null })
        val next = read(FileKind.PDF, pdf(Color.BLUE)) as GivenInside.Leaves
        assertEquals("the next file has a reader of its own", Color.BLUE, next.draw(0, 400)!!.getPixel(200, 100))
        next.close()
    }

    @Test fun aLongFileShowsItsFirstPagesAndSaysHowManyThereAre() {
        val leaves = read(FileKind.PDF, pdf(*IntArray(201) { Color.RED })) as GivenInside.Leaves
        assertEquals(200 to 201, leaves.count to leaves.all)
        leaves.close()
    }

    @Test fun whatIsNoPdfAndNoPictureOpensNothing() {
        for (kind in listOf(FileKind.PDF, FileKind.PNG, FileKind.JPEG)) {
            assertSame("$kind", GivenInside.Nothing, read(kind, "no such file".toByteArray()))
            assertSame("$kind, empty", GivenInside.Nothing, read(kind, ByteArray(0)))
        }
        val whole = pdf(Color.RED)
        assertNotNull("half a PDF does not end the app", read(FileKind.PDF, whole.copyOf(whole.size / 2)))
        assertTrue(place.walk().none { it.isFile })
    }

    @Test fun aLargePictureComesInSmaller() = runBlocking {
        val bytes = ByteArrayOutputStream().also { Bitmap.createBitmap(6_000, 4_000, Bitmap.Config.RGB_565).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val picture = (read(FileKind.PNG, bytes) as GivenInside.Leaves).draw(0, 100)!!
        assertTrue("${picture.width} x ${picture.height}", picture.width.toLong() * picture.height <= GivenInside.MOST_DOTS)
        assertEquals(1.5f, picture.width.toFloat() / picture.height, 0.01f)
    }
}
