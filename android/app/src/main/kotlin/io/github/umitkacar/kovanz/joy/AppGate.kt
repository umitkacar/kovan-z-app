package io.github.umitkacar.kovanz.joy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID

/**
 * The door of the app on a phone that may type (AppGate of the iPhone app). It opens for its owner once and closes when the
 * app leaves the front. Only the rules are here: who asks and what is shown is the page's part.
 *
 * A phone that only watches, or whose owner switched it off, has no door.
 */
class AppGate(isNeeded: Boolean) {
    var isOpen by mutableStateOf(!isNeeded)
        private set
    /** The question that is on the glass now. An answer to any other one opens nothing. */
    private var asking by mutableStateOf<UUID?>(null)
    /** The door asks by itself once. After a no the person asks: else the question would come back for ever. */
    private var hasAsked = false

    val isAsking: Boolean get() = asking != null

    /**
     * The app has left the front. Not for the moment in which the question itself, a call or the shade lies over the app, and
     * not when the phone is only turned: that would close the door behind everybody who has just opened it.
     */
    fun leave(isNeeded: Boolean) {
        isOpen = !isNeeded
        asking = null
        hasAsked = false
    }

    /** The id of a new question, or null when none is to be asked. */
    fun ask(byItself: Boolean): UUID? {
        if (isOpen || asking != null || (byItself && hasAsked)) return null
        hasAsked = true
        return UUID.randomUUID().also { asking = it }
    }

    /** True when this answer opened the door. */
    fun answer(id: UUID, isOwner: Boolean): Boolean {
        if (asking != id) return false
        asking = null
        isOpen = isOwner
        return isOwner
    }

    /** Switched off in Settings, or unpaired: nothing is left to guard. */
    fun remove() {
        isOpen = true
        asking = null
    }
}
