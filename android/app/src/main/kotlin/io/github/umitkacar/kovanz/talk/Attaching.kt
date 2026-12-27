package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.NotTheContract
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.SentFile
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What became of a file on its way. */
sealed interface PutResult {
    data object There : PutResult
    /** Nothing was kept. */
    data object TooLong : PutResult
    data object WrongKind : PutResult
    data object NoRoom : PutResult
    data object NotAllowed : PutResult
    data object Clock : PutResult
    /** The photo still said where it was taken. */
    data object HasPlace : PutResult
    /** Another file is on its way to this computer. The same one may be sent again in a moment. */
    data object Busy : PutResult
    /** The line broke, or other bytes arrived than were signed. The same id with the same bytes is the same file. */
    data object NoAnswer : PutResult

    /** The same file can pass later. One that is too large, or of a kind that nobody takes, never does. */
    val mayPassLater: Boolean get() = when (this) {
        NoAnswer, Busy, NoRoom, Clock -> true
        There, TooLong, WrongKind, HasPlace, NotAllowed -> false
    }

    companion object {
        /** The answer to the file with this [id]. An answer about another one names a file that nobody here has chosen. */
        fun of(reply: Reply, id: UUID): PutResult = when (reply.refusal?.kind) {
            null -> try { if (SentFile.of(reply).id == id) There else NotAllowed } catch (_: NotTheContract) { NoAnswer }
            Refusal.Kind.TOO_LONG -> TooLong
            Refusal.Kind.NO_ROOM -> NoRoom
            Refusal.Kind.BUSY -> Busy
            Refusal.Kind.CLOCK -> Clock
            Refusal.Kind.BAD_FILE -> when (reply.refusal.why) {
                Refusal.Why.KIND -> WrongKind
                Refusal.Why.PLACE -> HasPlace
                else -> NoAnswer // broken on the way: once more
            }
            Refusal.Kind.KOVAN_FAILED, Refusal.Kind.UNKNOWN -> NoAnswer
            else -> NotAllowed
        }
    }
}

/** What a computer says about the files that it takes. */
sealed interface LimitsRead {
    data class Takes(val limits: FileLimits) : LimitsRead
    /** An older computer: there is no paper clip, and it is not asked again. */
    data object TakesNone : LimitsRead
    data object Lost : LimitsRead
}

/** The way of a file to the computer. Nothing here throws but the end of the page (cancellation). */
interface FileWay {
    suspend fun limits(): LimitsRead
    /** One try. The same [id] with the same bytes is the same file. */
    suspend fun put(bytes: ByteArray, name: String, id: UUID): PutResult
    /** The computer throws it away. When the word is lost it goes by itself after some days. */
    suspend fun forget(id: UUID)
}

/** What leaves the phone. */
class ReadyFile(val bytes: ByteArray, val kind: FileKind)

/**
 * Draws a picture anew as a JPEG, at most [LONGEST_SIDE] points on the longer side and upright, with nothing taken over but
 * what the eye sees: no place, no time, no camera. Null when it is no picture. Only this needs a real Android.
 */
fun interface PhotoPress {
    suspend fun jpeg(bytes: ByteArray): ByteArray?

    companion object { const val LONGEST_SIDE = 2_000 }
}

/** By the bytes, never by the name. Null: none that a computer takes. */
fun kindOf(bytes: ByteArray): FileKind? {
    fun begins(vararg signs: Int) = bytes.size >= signs.size && signs.indices.all { bytes[it] == signs[it].toByte() }
    return when {
        begins(0xFF, 0xD8, 0xFF) -> FileKind.JPEG
        begins(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> FileKind.PNG
        begins(0x25, 0x50, 0x44, 0x46, 0x2D) -> FileKind.PDF
        bytes.isEmpty() || bytes.any { it == 0.toByte() } -> null
        else -> if (isText(bytes)) FileKind.TEXT else null
    }
}

/** Piece by piece: nobody needs the letters, and all of them at once would take twice the room of the file. */
private fun isText(bytes: ByteArray): Boolean {
    val decoder = Charsets.UTF_8.newDecoder()
    val from = ByteBuffer.wrap(bytes)
    val letters = CharBuffer.allocate(8 * 1024)
    while (true) {
        letters.clear()
        val said = decoder.decode(from, letters, true)
        if (!said.isOverflow) return !said.isError
    }
}

/** So much is looked at in no time. Whatever is longer does not hold up the page. */
private const val AT_ONCE = 64 * 1024

/**
 * Every picture is drawn anew, wherever it was chosen and whatever its form: a phone writes HEIC, which no computer takes,
 * and none may keep its place. Null: nothing that can be sent.
 */
suspend fun PhotoPress.ready(bytes: ByteArray, isPhoto: Boolean): ReadyFile? {
    val kind = if (bytes.size <= AT_ONCE) kindOf(bytes) else withContext(Dispatchers.Default) { kindOf(bytes) }
    if (!isPhoto && (kind == FileKind.PDF || kind == FileKind.TEXT)) return ReadyFile(bytes, kind)
    return jpeg(bytes)?.let { ReadyFile(it, FileKind.JPEG) }
}
