package io.github.umitkacar.kovanz.brake

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.several.Region
import io.github.umitkacar.kovanz.several.says

/**
 * The ear hears that the hold begins and how it ends, and above all that somebody was not stopped, and not each name on the way. On every page
 * of the hive, that of the brake too: its own line goes out of the list as soon as somebody reads the names below. A later look that finds it
 * otherwise is said too.
 */
@Composable
internal fun BrakeIsSaid(room: BrakeRoom) {
    val braked = room.braked
    // On another page nobody would know what the numbers are about.
    val words = braked?.let { if (room.isHolding) inAll(room, it) else "${stringResource(R.string.stop_all)}: ${inAll(room, it)}" }.orEmpty()
    // Not the words: in another language they are no news.
    val now = if (braked == null) "" else if (room.isHolding) "has-begun" else braked.ones.map { "${it.end}" }.sorted().joinToString(prefix = "ends: ")
    // In the pocket and behind the door nobody hears it, so it waits for the person.
    val isInFront = !LocalIsUnder.current && LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    // What stands there when the person comes is no news. It outlives the door and a turn of the phone, in which a hold can end.
    var known by rememberSaveable { mutableStateOf(now) }
    var said by remember { mutableStateOf("") }
    LaunchedEffect(now, isInFront) {
        if (now == known) said = ""
        else if (isInFront) {
            known = now
            says(said, words) { said = it }
        }
    }
    Region("brake-said", said)
}
