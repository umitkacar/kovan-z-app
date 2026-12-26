package io.github.umitkacar.kovanz.hive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow

/**
 * [show] hears for each reading when it was asked for, also for one that brought nothing new: then nothing is composed, and yet it shows
 * that all this still stands there. [of]: what of the reading [show] speaks of. A time never comes to it with something older than that.
 */
@Composable
internal fun ForEachReading(beganMs: () -> Long?, vararg of: Any?, show: (Long?) -> Unit) {
    val began by rememberUpdatedState(beganMs)
    LaunchedEffect(*of) { snapshotFlow { began() }.collect { show(it) } }
}
