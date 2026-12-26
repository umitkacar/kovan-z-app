package io.github.umitkacar.kovanz.talk

import android.os.Binder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What the app does with the answers of a reader that a file may have taken over. The reader of the phone itself: GivenOnPhoneTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfWordsTest {
    @get:Rule val disk = TemporaryFolder()
    private val hangs = CountDownLatch(1)
    private val started = AtomicInteger()
    private val ended = AtomicInteger()
    @After fun nobodyHangsOn() {
        hangs.countDown()
        val until = System.nanoTime() + 5_000_000_000
        while (PdfWords.lost.get() > 0 && System.nanoTime() < until) Thread.sleep(5)
    }

    private fun open(): ParcelFileDescriptor = ParcelFileDescriptor.open(disk.newFile(), ParcelFileDescriptor.MODE_READ_ONLY)

    private fun process(answers: (code: Int, reply: Parcel) -> Boolean) = ReaderProcess(object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
            if (code == PdfReader.OPEN_WORDS) { reply!!.writeInt(1); true } else answers(code, reply!!)
    }) { ended.incrementAndGet() }

    private fun words(isHere: Boolean = true, answers: (code: Int, reply: Parcel) -> Boolean) = PdfWords(::open, isHere, patienceMs = 300) { started.incrementAndGet(); process(answers) }
    private fun pages(answers: (code: Int, reply: Parcel) -> Boolean) = PdfPages(process(answers), 1, words(answers = answers))

    @Test fun itsProcessBeginsWithTheFirstQuestionAndEndsWithThePage() = runBlocking {
        val pages = pages { _, reply -> reply.writeString("Good\u200B morning\r\n"); true }
        assertEquals(0, started.get())
        assertEquals("a blank in the place of what is hidden", "Good  morning", pages.words(0))
        pages.words(0)
        assertEquals(1, started.get())
        pages.close()
        assertEquals("the one that draws, and the one for the words", 2, ended.get())
        assertNull(pages.words(0))
        assertEquals(1, started.get())
    }

    @Test fun aReaderThatNeverAnswersIsLeftAloneAndTheNextFileIsRead() = runBlocking {
        val stuck = words { _, _ -> hangs.await(); true }
        assertNull(stuck.ask(PdfReader.WORDS, { writeInt(0) }) { readString() })
        assertEquals(GivenInside.Reading.NOT_IN_THIS_FILE, stuck.reading)
        assertEquals("its process is told to end", 1, ended.get())
        assertNull(stuck.ask(PdfReader.WORDS, { writeInt(0) }) { readString() })
        assertEquals("nobody asks it again", 1, started.get())
        assertEquals("next", words { _, reply -> reply.writeString("next"); true }.ask(PdfReader.WORDS, { writeInt(0) }) { readString() })
    }

    @Test fun thePagesAreDrawnWhileTheWordsHang() = runBlocking {
        val pages = pages { code, reply ->
            if (code == PdfReader.DRAW) { reply.writeInt(4); reply.writeInt(2) } else hangs.await()
            true
        }
        assertNull(pages.words(0))
        assertEquals(4, pages.draw(0, 4)?.width)
    }

    @Test fun moreThanAFewThatNeverComeBackAreNotAllowed() = runBlocking {
        repeat(PdfWords.MOST_LOST + 3) { words { _, _ -> hangs.await(); true }.ask(PdfReader.WORDS, { writeInt(0) }) { readString() } }
        assertTrue("${started.get()} threads", started.get() <= PdfWords.MOST_LOST)
    }

    @Test fun aReaderThatDiesIsNotAskedAgain() = runBlocking {
        for (dies in listOf<(Int, Parcel) -> Boolean>({ _, _ -> false }, { _, _ -> throw IllegalStateException() })) {
            val words = words(answers = dies)
            assertNull(words.ask(PdfReader.WORDS, { writeInt(0) }) { readString() })
            assertEquals(GivenInside.Reading.NOT_IN_THIS_FILE, words.reading)
        }
    }

    @Test fun aPhoneThatCannotDoItStartsNothing() = runBlocking {
        val words = words(isHere = false) { _, reply -> reply.writeString("never"); true }
        assertNull(words.ask(PdfReader.WORDS, { writeInt(0) }) { readString() })
        assertEquals(GivenInside.Reading.NOT_ON_THIS_PHONE to 0, words.reading to started.get())
    }

    @Test fun onlyTheAddressOfAPageIsOne() = runBlocking {
        for (text in listOf("javascript:alert(1)", "intent://x#Intent;end", "file:///data/data", "content://settings", "tel:112", "https://bank.example@other.example", "https://a.example/\nb", "https://\u0430.example",
            "https://a.example/" + "a".repeat(3_000), "", null)) assertNull("$text", pages { _, reply -> reply.writeString(text); true }.address(0, Offset.Zero, 1f))
        assertEquals("https://a.example/b", pages { _, reply -> reply.writeString("HTTPS://a.example/b"); true }.address(0, Offset.Zero, 1f)?.shown)
    }

    @Test fun aListIsNeverAsLongAsAStrangerSays() = runBlocking {
        val all = pages { _, reply -> reply.writeInt(Int.MAX_VALUE); repeat(50) { reply.writeString("https://$it.example/") }; true }.addresses(0)
        assertEquals(PdfPages.MOST_ADDRESSES, all.size)
        assertEquals(emptyList<Any>(), pages { _, reply -> reply.writeInt(-5); true }.addresses(0))
        assertEquals("the same one once", 1, pages { _, reply -> reply.writeInt(3); reply.writeString("https://a.example/"); reply.writeString("https://a.example/"); reply.writeString("tel:112"); true }.addresses(0).size)
    }

    @Test fun whatIsMarkedComesBackCleanOrNotAtAll() = runBlocking {
        val wish = MarkingWish(0, Offset(0.1f, 0.1f), Offset(0.1f, 0.1f))
        assertEquals("a blank in the place of what is hidden", "make  test", pages { _, reply -> reply.writeString("make\u202E test"); reply.writeFloatArray(floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f)); true }.mark(wish)?.text)
        assertNull(pages { _, reply -> reply.writeString("make test"); reply.writeInt(Int.MAX_VALUE); true }.mark(wish))
    }
}
