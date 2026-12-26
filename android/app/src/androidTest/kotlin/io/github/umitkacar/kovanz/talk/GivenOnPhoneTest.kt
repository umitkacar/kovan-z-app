package io.github.umitkacar.kovanz.talk

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import androidx.compose.ui.geometry.Offset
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

    /** Android reads them since 15. Before that the page has none, and nothing falls. */
    @Test fun theWordsOfAPageAreReadWhereThePhoneCanDoIt() = runBlocking {
        val bytes = ByteArrayOutputStream().also { out ->
            val document = PdfDocument()
            for ((i, line) in listOf("Good morning", "").withIndex()) {
                val page = document.startPage(PdfDocument.PageInfo.Builder(200, 100, i + 1).create())
                page.canvas.drawText(line, 20f, 50f, Paint().apply { textSize = 14f })
                document.finishPage(page)
            }
            document.writeTo(out)
            document.close()
        }.toByteArray()
        val leaves = read(FileKind.PDF, bytes) as GivenInside.Leaves
        val said = leaves.words(0)
        assertEquals("Good morning".takeIf { leaves.reading == GivenInside.Reading.HERE }, said)
        assertEquals(if (Build.VERSION.SDK_INT >= 35) GivenInside.Reading.HERE else GivenInside.Reading.NOT_ON_THIS_PHONE, leaves.reading)
        assertNull("an empty page says nothing", leaves.words(1))
        assertNotNull("and it can still be drawn", leaves.draw(0, 400))
        leaves.close()
        assertNull(leaves.words(0))
    }

    /** Two lines on a page of 200 by 100, and an address under the first: written by hand, for Android writes no address into a PDF. */
    private fun withAnAddress(page: String = "/MediaBox [0 0 200 100]"): ByteArray {
        val words = "BT /F 14 Tf 20 70 Td (Good morning) Tj 0 -40 Td (to everybody) Tj ET"
        val parts = listOf(
            "<</Type /Catalog /Pages 2 0 R>>", "<</Type /Pages /Kids [3 0 R] /Count 1>>",
            "<</Type /Page /Parent 2 0 R $page /Contents 4 0 R /Resources <</Font <</F 5 0 R>>>> /Annots [6 0 R]>>",
            "<</Length ${words.length}>>\nstream\n$words\nendstream", "<</Type /Font /Subtype /Type1 /BaseFont /Helvetica>>",
            "<</Type /Annot /Subtype /Link /Rect [20 65 110 85] /Border [0 0 0] /A <</S /URI /URI (https://one.example/plan)>>>>",
        )
        val out = StringBuilder("%PDF-1.4\n")
        val starts = parts.mapIndexed { i, part -> out.length.also { out.append("${i + 1} 0 obj\n$part\nendobj\n") } }
        val list = out.length
        out.append("xref\n0 ${parts.size + 1}\n0000000000 65535 f \n")
        for (start in starts) out.append("%010d 00000 n \n".format(java.util.Locale.ROOT, start))
        out.append("trailer\n<</Size ${parts.size + 1} /Root 1 0 R>>\nstartxref\n$list\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }

    /** Whether the address and the first word are found where they are seen on this page. */
    private fun findsAt(bytes: ByteArray, x: Float, y: Float) = runBlocking {
        val leaves = read(FileKind.PDF, bytes) as GivenInside.Leaves
        val at = Offset(x, y)
        val address = leaves.address(0, at, 0.02f)
        val word = leaves.mark(MarkingWish(0, at, at))
        if (leaves.reading == GivenInside.Reading.HERE) {
            assertEquals("https://one.example/plan", address?.shown)
            assertEquals("Good", word?.text)
            assertTrue("it is marked where it was touched: ${word?.spots}", word!!.spots.single().inflate(0.02f).contains(at))
            assertEquals(listOf("https://one.example/plan"), leaves.addresses(0).map { it.shown })
        } else assertTrue("a phone that cannot do it finds nothing", address == null && word == null)
        leaves.close()
    }

    @Test fun anAddressAndAWordAreFoundUnderTheFinger() = findsAt(withAnAddress(), 0.15f, 0.26f)
    /** What is seen above at the left stands at the right side then, and is read downwards. */
    @Test fun alsoOnAPageThatIsTurned() = findsAt(withAnAddress("/MediaBox [0 0 200 100] /Rotate 90"), 0.74f, 0.15f)
    @Test fun alsoOnAPageThatIsCut() = findsAt(withAnAddress("/MediaBox [0 0 200 100] /CropBox [10 20 190 100]"), 0.11f, 0.32f)

    @Test fun theEndsOfAMarkAreMoved() = runBlocking {
        val leaves = read(FileKind.PDF, withAnAddress()) as GivenInside.Leaves
        val one = Offset(0.15f, 0.26f).let { leaves.mark(MarkingWish(0, it, it)) }
        if (one != null) {
            val all = leaves.mark(MarkingWish(0, one.first, Offset(0.95f, 0.66f)))
            assertEquals("Good morning\nto everybody", all?.text)
            assertEquals("the same ends give the same words", all?.text, leaves.mark(MarkingWish(0, all!!.first, all.last))?.text)
        } else assertTrue(leaves.reading != GivenInside.Reading.HERE)
        leaves.close()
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
