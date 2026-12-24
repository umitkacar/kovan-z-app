package io.github.umitkacar.kovanz.contract

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** What a file is. The computer looks at its bytes, never at its name. */
enum class FileKind {
    JPEG, PNG, PDF, TEXT,
    /** It is not on the computer any more. */
    GONE,
    /** Something that a newer computer knows. */
    OTHER;

    internal companion object { fun of(name: String?) = word<FileKind>(name) ?: OTHER }
}

/** What a computer takes: the answer to `GET /v2/file`. A kind that is not in [largest] it does not take. */
data class FileLimits(
    /** In bytes. */
    val largest: Map<FileKind, Long>,
    /** So many files go with one message or one task. */
    val withWords: Int,
    /** An older computer would start a task without its files and not say so. */
    val withTasks: Boolean = false,
) {
    companion object {
        private val SENT = setOf(FileKind.JPEG, FileKind.PNG, FileKind.PDF, FileKind.TEXT)

        fun of(reply: Reply): FileLimits = reply.good().let { body ->
            val limits = body.needObject("limits")
            FileLimits(limits.keys().asSequence().filter { FileKind.of(it) in SENT }.associate { FileKind.of(it) to limits.needNumber(it) }, body.count("with_words"), body.isTrue("with_tasks"))
        }
    }
}

/** A file that the computer has now: the answer to `POST /v2/file`. The [name] is only for the eye. */
data class SentFile(val id: UUID, val name: String, val kind: FileKind, val size: Long) {
    companion object {
        fun of(reply: Reply): SentFile = reply.good().needObject("file").let { file ->
            val id = try { UUID.fromString(file.needText("id")) } catch (e: IllegalArgumentException) { throw NotTheContract("id") }
            SentFile(id, file.needText("name"), FileKind.of(file.needText("kind")), file.needNumber("size"))
        }
    }
}

/** A file in a talk. When it is [FileKind.GONE], nobody knows its name any more. */
data class TalkFile(val name: String, val kind: FileKind) {
    internal companion object {
        /** An entry that cannot be read is left out: the words it stands with stay readable. */
        fun all(list: JSONArray): List<TalkFile> = (0 until list.length()).mapNotNull { list.opt(it) as? JSONObject }.mapNotNull { file ->
            val (name, kind) = file.text("name") to file.text("kind")
            if (name == null || kind == null) null else TalkFile(name, FileKind.of(kind))
        }
    }
}
