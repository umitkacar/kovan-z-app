package io.github.umitkacar.kovanz.link

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.LifecycleOwner

/** What sees. The one of the phone is PhoneEye. All calls and all answers but one are on the main thread. */
interface Eye {
    /**
     * [looks] comes with every picture, on whatever thread. [seen] gets the text of each code in front of the camera until [close].
     * [broken]: the camera does not start, or has stopped by itself.
     */
    fun open(owner: LifecycleOwner, looks: () -> Unit, seen: (String) -> Unit, broken: () -> Unit)
    /** At once. */
    fun close()
    /** How far and how near it can look. At 1 it opens. */
    val reach: ClosedFloatingPointRange<Float> get() = 1f..1f
    /** Within [reach], and only while it is open. */
    fun nears(to: Float) {}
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
    var turn by mutableIntStateOf(0); private set
    /** How near the picture is. */
    var nearness by mutableFloatStateOf(1f); private set
    /** Whether a picture has come since somebody asked last. */
    @Volatile private var isFresh = false

    fun open(owner: LifecycleOwner) {
        if (isOpen) return
        isOpen = true
        fault = null
        looks(owner, mayTryAgain = true)
    }

    /** A phone with much to do needs longer than CameraX waits for the camera, so it is opened once more before anybody hears of it. */
    private fun looks(owner: LifecycleOwner, mayTryAgain: Boolean) {
        val mine = ++turn
        isFresh = false
        nearness = 1f
        eye.open(owner, { isFresh = true }, { if (mine == turn) see(it) }) {
            if (mine == turn) { if (mayTryAgain) { eye.close(); looks(owner, mayTryAgain = false) } else { close(); broken() } }
        }
    }

    /** [by]: how many times nearer than now. A small code on a screen some way off is read without walking up to it. */
    fun nears(by: Float) {
        if (!isOpen) return
        val to = (nearness * by).coerceIn(eye.reach)
        if (to == nearness) return
        nearness = to
        eye.nears(to)
    }

    /**
     * To be asked every [PATIENCE_MS], for the opening that has the number [of]. Another app may hold the camera, and not every reason
     * comes as an error: without a picture nobody looks any longer.
     */
    fun stillLooks(of: Int) {
        if (!isOpen || of != turn) return
        if (!isFresh) { close(); broken() }
        isFresh = false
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

    companion object {
        /** Twice what CameraX takes for a camera that does not open. */
        const val PATIENCE_MS = 6_000L
    }
}
