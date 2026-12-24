package io.github.umitkacar.kovanz.contract

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * A file that the agent has given to the person, on purpose. The phone knows its name, and loads it only when the person taps it.
 * [id] is made by the computer, [sha256] is that of the copy that the computer keeps.
 */
data class GivenFile(val id: String, /** For the eye alone, and cleaned already. */ val name: String, val kind: FileKind, val size: Long, val sha256: String, val atMs: Long) {
    /** A kind of tomorrow has a name on the phone and no page. */
    val canBeShown: Boolean get() = kind in SHOWN

    /** Whether [bytes] can be this file: as many as its card says, and of the kind that it names. The computer looks at the same signs. */
    fun fits(bytes: ByteArray): Boolean = bytes.size.toLong() == size && when (kind) {
        FileKind.PDF -> bytes.beginsWith(PDF)
        FileKind.PNG -> bytes.beginsWith(PNG)
        FileKind.JPEG -> bytes.beginsWith(JPEG)
        FileKind.TEXT -> try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)); true } catch (_: CharacterCodingException) { false }
        else -> false
    }

    /** What stands on the phone while the person looks at it. The ending says what is in it, so no other app takes it for more. */
    val nameOnDisk: String get() {
        val plain = name.map { if (it in "/:\\" || it.isISOControl()) '-' else it }.joinToString("").trimStart('.', ' ')
        val given = plain.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val endings = when (kind) {
            FileKind.PDF -> listOf("pdf")
            FileKind.PNG -> listOf("png")
            FileKind.JPEG -> listOf("jpg", "jpeg")
            // Text to read, and never a page that another app would run.
            else -> if (given in TEXTS) listOf(given) else listOf("txt")
        }
        var stem = if (given in endings) plain.substringBeforeLast('.') else plain
        while (stem.toByteArray().size > LONGEST_STEM) stem = stem.dropLast(if (stem.last().isLowSurrogate()) 2 else 1)
        return stem.ifEmpty { "file" } + "." + if (given in endings) given else endings[0]
    }

    companion object {
        /** More than this no phone loads, whatever a computer says. */
        const val LARGEST = 25_000_000L
        private const val LONGEST_STEM = 180
        private val PDF = "%PDF-".toByteArray()
        private val PNG = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        private val JPEG = byteArrayOf(-1, -40, -1)
        private fun ByteArray.beginsWith(start: ByteArray) = size >= start.size && start.indices.all { this[it] == start[it] }
        private val SHOWN = setOf(FileKind.PDF, FileKind.PNG, FileKind.JPEG, FileKind.TEXT)
        private val TEXTS = setOf("txt", "md", "csv", "tsv", "json", "log", "tex", "srt", "yaml", "yml", "toml")
        /** It becomes a part of an address. */
        private val ID = Regex("[0-9a-f]{32}")
        private val DIGEST = Regex("[0-9a-f]{64}")

        /** One that this app cannot read hides neither the others nor the words. */
        internal fun all(list: JSONArray): List<GivenFile> = (0 until list.length()).mapNotNull { (list.opt(it) as? JSONObject)?.let(::read) }

        private fun read(file: JSONObject): GivenFile? {
            val id = file.text("id")?.takeIf(ID::matches) ?: return null
            val sha256 = file.text("sha256")?.takeIf(DIGEST::matches) ?: return null
            val name = file.text("name") ?: return null
            val kind = FileKind.of(file.text("kind") ?: return null)
            val size = file.number("size")?.takeIf { it >= 0 } ?: return null
            return GivenFile(id, TalkText.seen(name), kind, size, sha256, file.number("at_ms") ?: return null)
        }
    }
}
