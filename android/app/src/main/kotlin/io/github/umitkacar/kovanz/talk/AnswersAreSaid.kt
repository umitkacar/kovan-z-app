package io.github.umitkacar.kovanz.talk

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.umitkacar.kovanz.FOUND_MS
import io.github.umitkacar.kovanz.HEARD_MS
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Question
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** So long the word waits for the card to go. Most agents go on within this time. */
private const val STAYS_MS = 1_500L
/** When the card goes, a screen reader is led to other words, and whatever is being said then is cut off. */
private const val LED_MS = FOUND_MS + HEARD_MS
/** Long enough to be said, and then the ear does not find it on its way through the page. */
private const val SAID_MS = 5_000L

/** The same word twice is no change, and then the ear gets nothing the second time. */
private const val EMPTY_MS = 100L

/**
 * The card says what became of an answer to the eye, and it goes as soon as she goes on, often together with the word or before it.
 * So the ear is told here, once, by the page that outlives the card. Whoever has left the page meanwhile is told nothing, and the page to which they went says it only when the card stood there too. [all]: whose
 * answers this page can give. [asked]: the question whose card stands on it now.
 */
@Composable
internal fun AnswersAreSaid(all: List<Answering>, asked: Question?) {
    val isInFront by rememberUpdatedState(!LocalIsUnder.current && LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED))
    val there by rememberUpdatedState(asked?.hash)
    var said by remember { mutableStateOf<Answering.End?>(null) }
    for (one in all) key(one) {
        // What was over before this page came is no news.
        var last by remember { mutableStateOf(one.end) }
        LaunchedEffect(one.end) {
            val end = one.end
            if (end == null || end === last) return@LaunchedEffect
            last = end
            if (!isInFront) return@LaunchedEffect
            val hasGone = withTimeoutOrNull(STAYS_MS) { snapshotFlow { there == end.question.hash }.first { !it } } != null
            if (hasGone) delay(LED_MS)
            // On a wide glass the hive and her page stand side by side.
            if (!isInFront || !one.isFirstToSay(end)) return@LaunchedEffect
            said = null
            delay(EMPTY_MS)
            said = end
            // Somebody else's word may stand there by then.
            try { delay(SAID_MS) } finally { if (said === end) said = null }
        }
    }
    val now = said
    // Asked anew as long as the word stands there: beside the next question it must not sound like an answer to that one, and not behind it either.
    var isBefore by remember(now) { mutableStateOf(now?.isOlder == true) }
    if (now != null && there != null && there != now.question.hash) isBefore = true
    val words = when {
        now == null -> null
        isBefore -> stringResource(R.string.to_the_question_before, wordsAbout(now.question, now.phase))
        else -> wordsAbout(now.question, now.phase)
    }
    Box(Modifier.testTag("answered").size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; if (words != null) contentDescription = words })
}
