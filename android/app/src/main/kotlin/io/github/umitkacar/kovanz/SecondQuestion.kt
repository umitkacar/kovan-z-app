package io.github.umitkacar.kovanz

import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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

/** The window of a question closes under the finger, and the second tap of a hurried one falls on what lies below. There it does not count until a moment has gone by. */
internal class AfterAQuestion {
    private var closedMs: Long? = null
    internal val isTooSoon: Boolean get() = closedMs?.let { SystemClock.uptimeMillis() - it < Answering.SETTLING_MS } == true
    fun begins() { closedMs = SystemClock.uptimeMillis() }
}

/** Every touch comes here first. A screen reader and the keys do not: they press what they stand on. */
internal fun Modifier.restsAfter(question: AfterAQuestion): Modifier = pointerInput(question) {
    awaitPointerEventScope { while (true) { val touch = awaitPointerEvent(PointerEventPass.Initial); if (question.isTooSoon) touch.changes.forEach { it.consume() } } }
}

/**
 * Whoever uses keys begins at the answer that leaves everything as it is, each time that the keys come into the question: Enter often
 * comes twice, and the second one has read nothing. From there Tab goes around: the no, the yes, [hasThird] a third answer, and the no again.
 * Every step is named, for whoever leaves the last answer comes in anew, and would begin at the no before all of them were reached.
 */
internal class SafeStart(hasThird: Boolean = false) {
    private val safe = FocusRequester()
    private val does = FocusRequester()
    private val third = FocusRequester()
    /** Around all the answers. */
    val answers = Modifier.focusProperties { onEnter = { safe.requestFocus() } }.focusGroup()
    /** Around the one that changes nothing. */
    val no = Modifier.focusRequester(safe).focusProperties { next = does; previous = if (hasThird) third else does }
    /** Around the one that does something. */
    val yes = Modifier.focusRequester(does).focusProperties { next = if (hasThird) third else safe; previous = safe }
    /** Around the third one. */
    val beside = Modifier.focusRequester(third).focusProperties { next = safe; previous = does }
}

/** A window that asks: [yes] does something, [no] leaves everything as it is, and there the keys begin. [beside]: a third answer, one button. */
@Composable
internal fun AskingWindow(
    onDismissRequest: () -> Unit, yes: @Composable () -> Unit, no: @Composable () -> Unit, modifier: Modifier = Modifier, title: @Composable () -> Unit, text: (@Composable () -> Unit)? = null,
    containerColor: Color, titleContentColor: Color, textContentColor: Color, beside: (@Composable () -> Unit)? = null,
) {
    val start = remember { SafeStart(hasThird = beside != null) }
    AlertDialog(
        onDismissRequest, { Box(start.yes) { yes() } }, modifier.then(start.answers), { if (beside != null) Box(start.beside) { beside() }; Box(start.no) { no() } }, title = title, text = text,
        containerColor = containerColor, titleContentColor = titleContentColor, textContentColor = textContentColor,
    )
}
