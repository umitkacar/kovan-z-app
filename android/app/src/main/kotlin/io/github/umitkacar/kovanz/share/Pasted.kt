package io.github.umitkacar.kovanz.share

import android.content.ClipData
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.contract.TalkText
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What the clipboard, the keyboard or an app beside this one puts into a field. Only the addresses of the files are here. */
internal class Pasted(/** Without a sign that a person cannot see. */ val words: String, val files: List<Uri>, /** So many have an address that this app does not open. */ val refused: Int) {
    /** As they go in behind [before]. At the beginning of a message they never are a command; then the second is true. */
    fun wordsBehind(before: CharSequence): Pair<String, Boolean> {
        val isCommand = TalkText.clean(before.toString()).isBlank() && Shared.isCommand(words.trimStart())
        return (if (isCommand) "> " + words.trimStart() else words) to isCommand
    }

    companion object {
        // The end of a long word is not kept: the beginning says enough.
        private val command = Regex("(?<![\\p{L}\\p{N}])(?=(${Shared.SIGNS})[\\s\\p{Z}]*([^\\s\\p{Z}]{1,12}))")

        /**
         * What would be a command, if all that stands before it were taken away. It is remembered until the words leave. [isOurs]: the
         * "> " at the beginning was put there by this field, and whoever takes it away has read the word about it. One that came along says nothing.
         */
        fun commandsIn(words: String, isOurs: Boolean = false): List<String> =
            command.findAll(words, if (isOurs) 3 else 0).map { it.groupValues[1] + it.groupValues[2] }.distinct().toList()

        /**
         * The words of a message as they leave. What stood before a command from outside can have been taken away since, and then the
         * command would be the beginning. One that the person has typed stays what it is. [pasted]: all [commandsIn] what came in.
         */
        fun leaving(words: String, pasted: List<String>): String {
            val own = words.trimStart()
            val its = if (Shared.isCommand(own)) commandsIn(own).firstOrNull() else null
            return if (its != null && pasted.any { it.startsWith(its) || its.startsWith(it) }) "> $own" else words
        }

        private val web = setOf("http", "https")

        /** [own]: the name of this package. No address is opened here to make words of it. */
        fun of(clip: ClipData, own: String): Pasted {
            val words = mutableListOf<String>()
            val files = mutableListOf<Uri>()
            var refused = 0
            for (item in List(clip.itemCount, clip::getItemAt)) {
                val file = item.uri
                when {
                    file?.isForeign(own) == true -> files += file
                    !item.text.isNullOrEmpty() -> words += item.text.toString()
                    file?.scheme in web -> words += file.toString()
                    file != null -> refused++
                }
            }
            return Pasted(TalkText.clean(words.joinToString("\n").replace("\r\n", "\n").replace('\r', '\n')), files, refused)
        }
    }
}

/** What a field shows of what comes in from outside. */
internal class Landing {
    /** A finger holds something over it: here it would land. */
    var isOver by mutableStateOf(false)
    /** The last words that came in began like a command, and "> " was put before them. */
    var isQuoted by mutableStateOf(false)
}

/** [words]: those of the field. In an empty one there is nothing that was quoted. */
@Composable
internal fun rememberLanding(words: String): Landing {
    val landing = remember { Landing() }
    val isEmpty = words.isEmpty()
    LaunchedEffect(isEmpty) { if (isEmpty) landing.isQuoted = false }
    return landing
}

/** Where it goes. [commands] hears the [Pasted.commandsIn] it. */
internal class Takes(val files: (Pasted, held: Any) -> Unit, val commands: (List<String>) -> Unit)

/**
 * Words and files that come from outside into [field], or onto what stands around it. All of it ends here and never in the field by
 * itself. [takes] is null where nobody sees the field: then nothing is taken.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.takesWhatIsPasted(own: String, field: TextFieldState, landing: Landing, takes: Takes?): Modifier = contentReceiver(object : ReceiveContentListener {
    override fun onDragEnter() { landing.isOver = takes != null }
    override fun onDragExit() { landing.isOver = false }
    override fun onDragEnd() { landing.isOver = false }
    override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
        landing.isOver = false
        if (takes == null) return null
        val pasted = Pasted.of(transferableContent.clipEntry.clipData, own)
        if (pasted.words.isNotEmpty()) {
            val (words, isCommand) = pasted.wordsBehind(field.text.subSequence(0, field.selection.min))
            field.edit {
                val from = selection.min
                replace(from, selection.max, words)
                selection = TextRange(from + words.length)
            }
            landing.isQuoted = isCommand
            takes.commands(Pasted.commandsIn(words, isOurs = isCommand))
        }
        takes.files(pasted, transferableContent)
        return null
    }
})

/**
 * The words of a [field], which live elsewhere: [words] says them and [write] changes them there. What comes into them without a key, such
 * as a command or spoken words, leaves the cursor behind it: the person writes on there.
 */
internal class FieldWords(private val words: () -> String, private val write: (String) -> Unit) {
    val field = TextFieldState(words())
    /** The same on both sides. What differs from it is the newer one. */
    private var both = field.text.toString()

    /** What stands in the field is written, also the last key. A button that sends does it first, and so does whoever leaves. */
    fun written() { field.text.toString().let { if (it != both) { both = it; write(it) } } }

    /** One more sentence at the cursor. Whoever stays in a field marks a word, so it goes behind what is marked and never in its place. */
    fun puts(words: String) {
        field.edit {
            val at = selection.max
            val before = if (at > 0 && !charAt(at - 1).isWhitespace()) " " else ""
            val behind = if (at < length && !charAt(at).isWhitespace()) " " else ""
            replace(at, at, before + words + behind)
            selection = TextRange(at + before.length + words.length)
        }
        written()
    }

    suspend fun keep(): Unit = coroutineScope {
        launch { snapshotFlow { field.text.toString() }.collect { written() } }
        snapshotFlow { words() }.collect {
            val now = words()
            if (now != both) { both = now; field.setTextAndPlaceCursorAtEnd(now) }
        }
    }
}

@Composable
internal fun rememberWords(words: () -> String, write: (String) -> Unit): FieldWords {
    val said by rememberUpdatedState(words)
    val writes by rememberUpdatedState(write)
    val all = remember { FieldWords({ said() }, { writes(it) }) }
    LaunchedEffect(all) { all.keep() }
    // Before the page around it saves: on the way out what came last goes first. So a page has to begin its saving above its field.
    DisposableEffect(all) { onDispose { all.written() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { all.written() }
    return all
}
