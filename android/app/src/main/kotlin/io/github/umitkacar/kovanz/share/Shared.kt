package io.github.umitkacar.kovanz.share

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import androidx.core.os.BundleCompat
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.tasks.TaskRoom

/**
 * Words and files that another app handed over, until the person has said where they go. Only the addresses of the files are here:
 * nothing is read before that. It lies in the memory alone, and in what Android keeps for a page that comes back.
 */
data class Shared(
    /** As they are seen: no sign in them that a person cannot see. */
    val words: String = "",
    /** There were more words than have a place. */
    val isCut: Boolean = false,
    val files: List<Uri> = emptyList(),
    /** So many more files were handed over. */
    val more: Int = 0,
    /** So many had an address that this app does not open. */
    val refused: Int = 0,
    /** The words begin with a sign that makes a command for an agent, so the sign of a quotation stands before them. */
    val isQuoted: Boolean = false,
) {
    val count: Int get() = files.size + more
    val isEmpty: Boolean get() = words.isEmpty() && count == 0

    fun kept(): Bundle = Bundle().apply {
        putString(WORDS, words)
        putBoolean(CUT, isCut)
        putParcelableArrayList(FILES, ArrayList(files))
        putInt(MORE, more)
        putInt(REFUSED, refused)
        putBoolean(QUOTED, isQuoted)
    }

    companion object {
        /** More than go with one message anywhere. A list without an end would not fit into what Android keeps. */
        internal const val MOST = 10
        /** Fewer than a message can have: the person wants to say what shall be done with them. */
        internal const val LONGEST = TaskRoom.LONGEST - 500
        /** So much of a text is looked at. */
        private const val LOOKED_AT = 5 * LONGEST
        private const val WORDS = "words"
        private const val CUT = "cut"
        private const val FILES = "files"
        private const val MORE = "more"
        private const val REFUSED = "refused"
        private const val QUOTED = "quoted"
        /** "!" is a command for the shell, "/" one for Claude Code, "#" writes into her memory, "@" reads a file, and with "&" some versions sent the
         *  line to a session in the cloud. Some keyboards write them wide. */
        const val SIGNS = "[!/#@&！／＃＠＆]"
        private val command = Regex("^\\p{M}*$SIGNS")

        internal fun isCommand(words: String) = command.containsMatchIn(words)

        private val file = Regex("^\\p{M}*[@＠]")
        /** One of them that does its work in the middle of a message as well. */
        internal fun namesAFile(words: String) = file.containsMatchIn(words)

        fun of(kept: Bundle?): Shared? = if (kept == null) null else Shared(
            kept.getString(WORDS).orEmpty(), kept.getBoolean(CUT), BundleCompat.getParcelableArrayList(kept, FILES, Uri::class.java).orEmpty(), kept.getInt(MORE), kept.getInt(REFUSED), kept.getBoolean(QUOTED),
        )

        /** Null: nothing was handed over. Any app can make this [intent] and put anything into it. [own]: the name of this package. */
        fun of(intent: Intent, own: String): Shared? {
            val isOne = intent.action == Intent.ACTION_SEND
            if (!isOne && intent.action != Intent.ACTION_SEND_MULTIPLE || intent.isOld) return null
            return try {
                val all = if (isOne) listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                    else IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
                val files = all.filter { it.isForeign(own) }
                val (words, isCut) = words(intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
                // Also when a draft stands before them: the person can take that away again.
                val isQuoted = isCommand(words)
                Shared(if (isQuoted) "> $words" else words, isCut, files.take(MOST), maxOf(0, files.size - MOST), all.size - files.size, isQuoted)
            // A parcel that was made to end the app.
            } catch (_: RuntimeException) { Shared(refused = 1) }
        }

        /** A browser hands over the name of a page beside its address. */
        private fun words(title: CharSequence?, text: CharSequence?): Pair<String, Boolean> {
            val body = text?.take(LOOKED_AT)?.toString().orEmpty()
            val head = title?.take(LOOKED_AT)?.toString().orEmpty().trim()
            val all = TalkText.clean((if (body.isBlank() || head.isEmpty() || head in body) body else head + "\n" + body).replace("\r\n", "\n")).trim()
            val isLong = all.codePointCount(0, all.length) > LONGEST
            return (if (isLong) all.take(all.offsetByCodePoints(0, LONGEST)) else all) to (isLong || (text?.length ?: 0) > LOOKED_AT)
        }
    }
}

/** Never a way on the disk, and nothing that this app keeps itself. A number of a user can stand before the name. */
internal fun Uri.isForeign(own: String): Boolean = scheme == ContentResolver.SCHEME_CONTENT && !authority.isNullOrEmpty() && !authority!!.substringAfterLast('@').startsWith(own)

/** Opened once more out of the list of the last apps: what it says was done then. */
internal val Intent.isOld: Boolean get() = flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
