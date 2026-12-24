package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.contract.GivenFile
import io.github.umitkacar.kovanz.contract.TalkItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What became of loading a file that the agent gave. */
sealed interface GivenResult {
    class Here(val bytes: ByteArray) : GivenResult
    /** The computer has it no more. */
    data object Gone : GivenResult
    /** Others are on their way already. */
    data object Busy : GivenResult
    /** Not the bytes that the computer has named. */
    data object Broken : GivenResult
    data object NoAnswer : GivenResult
}

/** The files that an agent gave, as the computer keeps them. Nothing here throws but the end of the page (cancellation). */
interface GivenWay {
    suspend fun given(file: GivenFile): GivenResult
    /** False: nobody knows that it is gone. */
    suspend fun forgetGiven(id: String): Boolean
}

/** A talk as a page shows it, in the order in which it happened. */
sealed interface TalkEntry {
    val key: String
    val atMs: Long

    data class Item(val item: TalkItem) : TalkEntry { override val key get() = ITEM + item.id; override val atMs get() = item.atMs }
    data class File(val file: GivenFile) : TalkEntry { override val key get() = GIVEN + file.id; override val atMs get() = file.atMs }

    companion object {
        internal const val ITEM = "item "
        internal const val GIVEN = "given "

        /** Each file stands where she gave it. One from before the first item comes with the older part of the talk. */
        fun order(items: List<TalkItem>, files: List<GivenFile>, hasMore: Boolean): List<TalkEntry> {
            val first = items.firstOrNull()
            val rest = ArrayDeque(files.distinctBy { it.id }.sortedWith(compareBy({ it.atMs }, { it.id })).filter { !hasMore || first == null || it.atMs >= first.atMs })
            return buildList {
                for (item in items) {
                    while (rest.isNotEmpty() && rest.first().atMs < item.atMs) add(File(rest.removeFirst()))
                    add(Item(item))
                }
                rest.forEach { add(File(it)) }
            }
        }
    }
}

/**
 * The file of hers that the person looks at. It comes with a tap, and it is in the app only while its page is open. It lives in
 * [HerRoom], above the door: the phone's own page for sharing closes that door. For the main thread only.
 */
class GivenShelf(private val way: GivenWay, private val scope: CoroutineScope) {
    class Shown(val file: GivenFile, val bytes: ByteArray)

    enum class Trouble {
        GONE, BUSY, BROKEN, NO_ANSWER,
        /** Too large, or a kind that this app does not know. */
        NOT_SHOWN,
    }

    /** The one that is on its way. */
    var loading by mutableStateOf<String?>(null)
        private set
    var shown by mutableStateOf<Shown?>(null)
        private set
    var trouble by mutableStateOf<Map<String, Trouble>>(emptyMap())
        private set
    private var job: Job? = null

    /** A second tap lets it be, and a tap on another one takes its place. */
    fun tap(file: GivenFile) {
        val wasOnItsWay = loading == file.id
        stop()
        if (wasOnItsWay) return
        if (!file.canBeShown || file.size > GivenFile.LARGEST) { trouble = trouble + (file.id to Trouble.NOT_SHOWN); return }
        trouble = trouble - file.id
        loading = file.id
        job = scope.launch {
            val result = way.given(file)
            // Another tap came first.
            if (loading != file.id) return@launch
            loading = null
            val why = when (result) {
                is GivenResult.Here -> { shown = Shown(file, result.bytes); return@launch }
                GivenResult.Gone -> Trouble.GONE
                GivenResult.Busy -> Trouble.BUSY
                GivenResult.Broken -> Trouble.BROKEN
                GivenResult.NoAnswer -> Trouble.NO_ANSWER
            }
            trouble = trouble + (file.id to why)
        }
    }

    private fun stop() { job?.cancel(); job = null; loading = null }

    /** The person has left its page. */
    fun close() { shown = null }

    /** The computer did not take it out. */
    fun missed(file: GivenFile) { trouble = trouble + (file.id to Trouble.NO_ANSWER) }

    /** The person has left the talk. */
    fun leave() { stop(); close() }
}
