package io.github.umitkacar.kovanz.link

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.LifecycleOwner

/** What sees. The one of the phone is PhoneEye. All calls and all answers are on the main thread. */
interface Eye {
    /** [seen] gets the text of each code in front of the camera until [close]. [broken]: the camera does not start, or has stopped by itself. */
    fun open(owner: LifecycleOwner, seen: (String) -> Unit, broken: () -> Unit)
    /** At once. */
    fun close()
    /** What the camera sees now. */
    @Composable fun Picture(modifier: Modifier)
}

/**
 * Looks for one pairing code. Only a link that the text field would take as well counts ([Offer.read]), and it is not followed here:
 * [found] leads to the question whose computer it is. What stands in any other code is neither kept nor shown.
 */
class CodeScan(private val eye: Eye, private val found: (String) -> Unit, private val broken: () -> Unit) {
    /** Why the last code was none of ours. */
    var fault by mutableStateOf<Offer.Fault?>(null); private set
    private var isOpen = false
    /** Each time the camera opens has its own number: what an older one still tells is not taken. */
    private var turn = 0

    fun open(owner: LifecycleOwner) {
        if (isOpen) return
        isOpen = true
        fault = null
        val mine = ++turn
        eye.open(owner, { if (mine == turn) see(it) }) { if (mine == turn) { close(); broken() } }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        turn++
        eye.close()
    }

    private fun see(text: String) {
        try { Offer.read(text) } catch (e: Offer.Invalid) { fault = e.fault; return }
        close()
        found(text)
    }
}
