package io.github.umitkacar.kovanz.talk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.ui.geometry.Offset
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.WebAddress
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What is in a file of hers, read by the phone itself. Nothing in it runs and nothing in it is asked for from elsewhere. */
internal sealed interface GivenInside {
    /** Pages to draw, one at a time. */
    abstract class Leaves(val count: Int, val isPicture: Boolean, /** As many has the file. */ val all: Int = count) : GivenInside {
        /** Width by height of the pages that were drawn already. */
        val shapes = arrayOfNulls<Float>(count)
        /** Null: this page cannot be drawn. */
        abstract suspend fun draw(page: Int, width: Int): Bitmap?
        /** What stands on this page, for whoever does not see it. Null: it cannot be read. */
        open suspend fun words(page: Int): String? = null
        /** Whether words and addresses can be read out of these pages. */
        open val reading: Reading get() = Reading.NOT_ON_THIS_PHONE
        /** The address at this part of a page, or the nearest no further than [reach], a part of its width. */
        open suspend fun address(page: Int, at: Offset, reach: Float): WebAddress? = null
        /** The first addresses of a page, for whoever cannot point at one. */
        open suspend fun addresses(page: Int): List<WebAddress> = emptyList()
        /** Null: no words there. */
        open suspend fun mark(wish: MarkingWish): Marking? = null
        open fun close() {}
    }
    enum class Reading { HERE, NOT_ON_THIS_PHONE, /** It was too much for the reader. */ NOT_IN_THIS_FILE }
    class Words(val text: String) : GivenInside
    class Letters(val pieces: List<String>) : GivenInside
    data object Nothing : GivenInside

    companion object {
        /** More dots than this no page and no picture takes in the memory of the phone. */
        const val MOST_DOTS = 16_000_000
        /** Her notes read like her words, up to this size. */
        private const val LONGEST_NOTE = 100_000
        private const val PIECE = 2_000
        /** Two bytes for each letter there, and a megabyte is the most for all that goes from app to app at a time. */
        const val MOST_COPIED = 200_000

        suspend fun of(shown: GivenShelf.Shown, folder: GivenFolder, context: Context): GivenInside {
            var read: GivenInside? = null
            return try { withContext(Dispatchers.IO) { open(shown, folder, context).also { read = it } } }
            // The person has left in the meantime, and nobody else would close it.
            catch (e: CancellationException) { (read as? Leaves)?.close(); throw e }
        }

        private suspend fun open(shown: GivenShelf.Shown, folder: GivenFolder, context: Context): GivenInside =
            try {
                when (shown.file.kind) {
                    FileKind.PDF -> PdfPages.of(context) { folder.unnamed(shown.bytes) } ?: Nothing
                    FileKind.JPEG, FileKind.PNG -> Picture(picture(shown.bytes))
                    FileKind.TEXT -> text(shown.file.name, shown.bytes)
                    FileKind.GONE, FileKind.OTHER -> Nothing
                }
            }
            catch (e: CancellationException) { throw e }
            catch (_: IOException) { Nothing }
            // Bytes that only look like a picture.
            catch (_: RuntimeException) { Nothing }
            catch (_: OutOfMemoryError) { Nothing }

        @Throws(CharacterCodingException::class)
        private fun whole(bytes: ByteArray) = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF").replace("\r\n", "\n")

        /** All of a text at once. Null: the clipboard of Android would not take it, and would end the app. */
        fun toCopy(bytes: ByteArray): String? = if (bytes.size > MOST_COPIED) null else try { TalkText.fileToCopy(whole(bytes)) } catch (_: CharacterCodingException) { null }

        @Throws(CharacterCodingException::class)
        fun text(name: String, bytes: ByteArray): GivenInside {
            val text = TalkText.clean(whole(bytes))
            // Of a table or a log every column counts.
            return if (name.lowercase(Locale.ROOT).endsWith(".md") && bytes.size <= LONGEST_NOTE) Words(text) else Letters(pieces(text))
        }

        /** So that a long text is drawn piece by piece: whole lines where it can be, and together it is the same text. */
        fun pieces(text: String): List<String> = buildList {
            var from = 0
            while (from < text.length) {
                if (text.length - from <= PIECE) { add(text.substring(from)); break }
                val line = text.lastIndexOf('\n', from + PIECE)
                if (line > from) { add(text.substring(from, line)); from = line + 1 }
                else {
                    // One line without an end. A sign of two halves stays whole.
                    val end = from + PIECE - if (text[from + PIECE - 1].isHighSurrogate()) 1 else 0
                    add(text.substring(from, end)); from = end
                }
            }
        }

        @Throws(IOException::class)
        private fun picture(bytes: ByteArray): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val dots = info.size.width.toLong() * info.size.height
            if (dots > MOST_DOTS) decoder.setTargetSampleSize(ceil(sqrt(dots.toDouble() / MOST_DOTS)).toInt())
        }
    }

    private class Picture(private val picture: Bitmap) : Leaves(1, isPicture = true) {
        init { shapes[0] = picture.width.toFloat() / picture.height }
        override suspend fun draw(page: Int, width: Int) = picture
    }
}
