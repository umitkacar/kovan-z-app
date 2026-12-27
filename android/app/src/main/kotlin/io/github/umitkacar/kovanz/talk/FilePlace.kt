package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

/** A file that the person has chosen, before anybody has read it. */
interface ChosenFile {
    /** Known at once: a photo never has a name of its own. Null: [look] asks the app that has it, which can take its time. */
    val known: FileBasket.About?
    suspend fun look(): FileBasket.About
    /** Null: it cannot be read, or it is too large for every computer. */
    suspend fun read(about: FileBasket.About): ByteArray?
}

/**
 * Where chosen files go: beside the next words to her, or beside a new task. The page of the system on which the person chooses closes
 * the door, takes the page away, and Android may even end the app under it. So a file has its place here at once, and the rest waits.
 */
abstract class FilePlace {
    internal abstract val basket: FileBasket
    /** So many go at once. None: the computer takes none here. */
    abstract val mostFiles: Int
    /** Waits until files can go: the page is there again, nothing is on its way, and the computer has said what it takes. */
    protected abstract suspend fun opens()

    /** Something that was chosen could not be read, and the person has not been told yet. */
    var isUnread by mutableStateOf(false)
    /** So many of those that were chosen had no place any more, and so many go at once. Null: nothing to say. */
    var leftOut by mutableStateOf<Pair<Int, Int>?>(null)

    /** Each stands beside the words from this call on, and they wait for it. Then one after the other is read and goes. [more]: so many were chosen beside these and are only counted. */
    suspend fun bring(chosen: List<ChosenFile>, more: Int = 0) {
        val ids = basket.expect(chosen.map { it.known ?: FileBasket.About("", isPhoto = false) })
        try {
            val all = chosen.zip(ids).map { (one, id) -> Triple(one, id, one.known ?: one.look().also { basket.call(id, it) }) }
            opens()
            val out = basket.settle(ids, mostFiles) + more
            if (out > 0) leftOut = out to mostFiles
            for ((one, id, about) in all) if (basket.isComing(id)) {
                val bytes = one.read(about)
                if (bytes == null && basket.isComing(id)) isUnread = true
                basket.attach(bytes, id, about.isPhoto)
            }
        } catch (e: CancellationException) {
            basket.breakOff(ids)
            throw e
        } finally { basket.leave(ids) }
    }
}
