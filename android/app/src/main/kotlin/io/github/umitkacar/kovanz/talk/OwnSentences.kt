package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.link.Offer.Companion.atMost
import io.github.umitkacar.kovanz.search.OldLines.Companion.fold
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The sentences that the person writes again and again, the last used first. Only Android. They belong to the person and to no computer:
 * they lie in one [file] beside the pairings, where no backup takes them along, and a computer gets one only as a message that the person sends.
 */
class OwnSentences(private val file: File) {
    /** What became of the last wish. Each is a new one, so that the same word is said again. */
    class Said(val what: What) { enum class What { KEPT, REMOVED, FULL, NOT_SAVED, NOT_REMOVED } }

    var all by mutableStateOf(emptyList<String>())
        private set
    var said by mutableStateOf<Said?>(null)

    /** The file is there and could not be read. It is not the same as no sentence, and nothing is written over it. */
    private var isUnread = false
    /** A whole list lies here for a moment before it takes the place of the old one. Whatever stays behind would outlive a "Remove". */
    private val beside = File(file.path + ".next")

    /** Reads a small file at once. */
    fun read() {
        isUnread = false
        beside.delete()
        all = try {
            if (file.exists()) JSONObject(file.readText()).getJSONArray("sentences").let { all -> List(all.length(), all::getString) } else emptyList()
        } catch (_: IOException) {
            isUnread = true
            emptyList()
        } catch (_: JSONException) { emptyList() }
    }

    /** Whether [text] is something to keep: words, not too many, and not here yet. */
    fun wants(text: String): Boolean = own(text).let { it.isNotEmpty() && !isTooLong(it) && it !in all }

    fun keep(text: String) {
        if (isUnread) read()
        val one = own(text)
        said = Said(when {
            one in all -> Said.What.KEPT
            !wants(text) -> return
            all.size >= MOST -> Said.What.FULL
            writes(listOf(one) + all) -> Said.What.KEPT
            else -> Said.What.NOT_SAVED
        })
    }

    fun remove(one: String) { said = Said(if (writes(all - one)) Said.What.REMOVED else Said.What.NOT_REMOVED) }

    fun removeAll() { said = Said(if (writes(emptyList())) Said.What.REMOVED else Said.What.NOT_REMOVED) }

    /** It was put into a field. That its place could not be saved is no trouble to speak of. */
    fun used(one: String) { if (one in all && all.first() != one) writes(listOf(one) + (all - one)) }

    /** The whole list or the old one, also when the phone goes dark in between. What is shown is what lies in the file. */
    private fun writes(next: List<String>): Boolean {
        if (isUnread) return false
        try {
            if (next.isEmpty()) {
                Files.deleteIfExists(beside.toPath())
                Files.deleteIfExists(file.toPath())
            } else {
                FileOutputStream(beside).use { it.write(JSONObject().put("sentences", JSONArray(next)).toString().toByteArray()); it.fd.sync() }
                Files.move(beside.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: IOException) {
            beside.delete()
            return false
        }
        all = next
        return true
    }

    companion object {
        const val MOST = 30
        const val LETTERS = 500

        /** Without a sign that a person cannot see: it would come back with every use. */
        private fun own(text: String) = TalkText.clean(text).trim()
        fun isTooLong(text: String): Boolean = own(text).let { it.atMost(LETTERS) != it }

        /** Whatever has these words in it, as a person writes them. */
        fun search(text: String, all: List<String>): List<String> {
            val words = text.split(' ', '\n', '\t', '\u00A0').filter { it.isNotBlank() }.map { fold(it) }
            return if (words.isEmpty()) all else all.filter { one -> fold(one).let { its -> words.all { it in its } } }
        }
    }
}

/** Those of the person. Null: a page without them. */
val LocalSentences = staticCompositionLocalOf<OwnSentences?> { null }
