package io.github.umitkacar.kovanz.talk

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.umitkacar.kovanz.agents.Ending
import io.github.umitkacar.kovanz.link.ComputerWays
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

/**
 * All that the app knows and does about one agent beside the readings of the hive. It lives above the door and the pages: what is
 * written, what is on its way and what was answered stay when a page goes. [scope] is for what must not end with a page, and ends
 * with the pairing. [isOpen] says whether the door is.
 */
class HerRoom(val talk: TalkRoom, /** What a page of hers asks the computer for. */ val ways: ComputerWays, val scope: CoroutineScope, private val isOpen: () -> Boolean = { true }) {
    val answering = Answering()
    val stopping = Stopping()
    val ending = Ending()

    /** Her page stands before the person. */
    var isShown by mutableStateOf(false)

    /** Something that was chosen could not be read, and the person has not been told yet. */
    var isUnread by mutableStateOf(false)

    /** So many of those that were chosen had no place any more, and so many go with one message. Null: nothing to say. */
    var leftOut by mutableStateOf<Pair<Int, Int>?>(null)

    /** Waits until a file can go with the next words: her page is there again, and the computer has said what it takes. Then how many. */
    suspend fun placesForFiles(): Int {
        snapshotFlow { isOpen() && isShown && talk.limits != null && talk.gate == TalkRoom.Gate.Open }.first { it }
        return talk.placesLeft
    }
}
