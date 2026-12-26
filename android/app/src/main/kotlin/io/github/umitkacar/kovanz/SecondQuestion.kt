package io.github.umitkacar.kovanz

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.talk.Answering
import kotlinx.coroutines.delay

/**
 * Whether [question] has stood on the glass long enough to be answered. A yes that cannot be taken back asks for this: it often comes
 * to lie under the finger that has just tapped, and a thumb that taps twice has read nothing. A no never needs it.
 */
@Composable
internal fun hasStoodAMoment(question: Any? = Unit): Boolean {
    var hasStood by remember(question) { mutableStateOf(false) }
    LaunchedEffect(question) { delay(Answering.SETTLING_MS); hasStood = true }
    return hasStood
}

/**
 * A yes that waits for a finger does not wait while the app is gone: whoever comes back asks for it anew (whenLeft of the iPhone app).
 * Under the shade the app is not gone, and a phone that is only turned keeps the question.
 */
@Composable
internal fun WhenLeft(forget: () -> Unit) {
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) forget() }
}

/** The yes of such a question. It is pale until it counts, so that whoever taps early sees why nothing happened. */
@Composable
internal fun LateYes(act: () -> Unit, question: Any? = Unit, modifier: Modifier = Modifier, words: @Composable RowScope.() -> Unit) {
    val counts = hasStoodAMoment(question)
    // As the buttons of a question: alpha() beside the clip() of a TextButton can keep the old paleness.
    TextButton(act, Modifier.graphicsLayer { alpha = if (counts) 1f else 0.45f }.then(modifier), counts, content = words)
}
