package io.github.umitkacar.kovanz.link

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The page that says why something does not work. It looks when the page opens and when the person asks again, never by itself, and it
 * repairs nothing. It outlives a turn of the phone, so a turn asks nothing anew. [ask]: null when the phone gave no signature, and that
 * is said elsewhere. For the main thread only.
 */
class ConnectionCheck(private val scope: CoroutineScope, private val ask: suspend () -> ConnectionReport?) {
    var report by mutableStateOf<ConnectionReport?>(null); private set
    var looks by mutableStateOf(false); private set

    /** The page opens: what an earlier look has seen is not true any more. */
    fun open() { report = null; look() }

    fun look() {
        if (looks) return
        looks = true
        scope.launch { try { ask()?.let { report = it } } finally { looks = false } }
    }
}
