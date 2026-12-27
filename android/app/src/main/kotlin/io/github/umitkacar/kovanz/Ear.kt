package io.github.umitkacar.kovanz

import android.graphics.Rect
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.semantics
import io.github.umitkacar.kovanz.terminal.isReadAloud
import kotlinx.coroutines.delay

/** A part of the page, for the question whether a screen reader is there. */
internal class EarsRoom {
    private var place: LayoutCoordinates? = null
    val watched = Modifier.onGloballyPositioned { place = it }

    /**
     * Whether all that the frame of a screen reader holds lies in this part, where it is on the glass, and is [words], if they matter. Android
     * says it, no wish of ours. Null: no frame stands on this page, or the part itself does not.
     */
    fun holdsTheFrame(view: View, words: String? = null): Boolean? {
        val room = place?.takeIf { it.isAttached } ?: return null
        val one = view.accessibilityNodeProvider?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) ?: return null
        val frame = Rect().also(one::getBoundsInScreen)
        if (frame.isEmpty) return null
        // What is above the edge of a list reaches up behind the head of the page, and there other words stand.
        val glass = room.boundsInWindow().translate(room.positionOnScreen() - room.positionInWindow())
        val isInside = frame.left >= glass.left - 1 && frame.top >= glass.top - 1 && frame.right <= glass.right + 1 && frame.bottom <= glass.bottom + 1
        return isInside && (words == null || one.text.isAllOf(words))
    }

    /** Whether any of it can be seen now. */
    val isOnTheGlass: Boolean get() = place?.takeIf { it.isAttached }?.boundsInWindow()?.isEmpty == false

    /** Android gets no more than so many letters of one text. */
    private fun CharSequence?.isAllOf(words: String) = !isNullOrEmpty() && words.startsWith(toString()) && (length == words.length || length >= MOST_LETTERS - 1)
}

/** Whether the frame of a screen reader stands in [room] now, and on these [words], if they matter. Null: nobody can say it, or nobody [asks]. */
@Composable
internal fun frameStandsOn(words: String?, room: EarsRoom, asks: Boolean): Boolean? {
    val view = LocalView.current
    var stands by remember(room, words, asks) { mutableStateOf<Boolean?>(null) }
    // The frame moves without a word to the page.
    LaunchedEffect(room, words, asks) { while (asks) { stands = room.holdsTheFrame(view, words); delay(LOOKS_MS) } }
    return stands
}

/** As often as Android itself looks for what is new. */
internal const val LOOKS_MS = 100L

/** ParcelSafeTextLength of Compose, which cuts there. */
private const val MOST_LETTERS = 100_000

/** Android looks ten times in a second for what is new, and tells a screen reader of the focus only at a place that it has found before. */
internal const val FOUND_MS = 300L

/** Long enough for Android to tell of the focus, before it is let go. */
internal const val HEARD_MS = 500L

/** Words to which a screen reader is led when the ones under its frame have gone. For everybody else they are words like others. */
internal class EarsPlace {
    internal val requester = FocusRequester()
    internal var isLed by mutableStateOf(false)
    internal var isHeard by mutableStateOf(false)

    /** Words that have come just now stand for a moment first. */
    internal suspend fun takes(hands: InputModeManager, took: () -> Unit) {
        // Android says nothing of a focus that is there already. A place that takes none lets it go.
        isLed = false
        delay(FOUND_MS)
        try {
            isLed = true
            requester.requestFocus()
            took()
            delay(HEARD_MS)
        } finally {
            // With keys a focus that is let go falls on the first thing of the page: there it stays until the person goes on.
            if (hands.inputMode == InputMode.Touch) isLed = false
        }
    }
}

/** The place in the words of another part of the page. Null: nobody is led there. */
internal val LocalEarsPlace = staticCompositionLocalOf<EarsPlace?> { null }

/** The first words of a question in her talk. Null: nobody is led there from outside of its card. */
internal val LocalQuestionsHead = staticCompositionLocalOf<EarsPlace?> { null }

internal fun Modifier.leadsTheEar(to: EarsPlace?): Modifier = if (to == null) this else focusRequester(to.requester).focusProperties { canFocus = to.isLed }
    .onFocusChanged { if (to.isHeard && !it.hasFocus) to.isLed = false; to.isHeard = it.hasFocus }.focusTarget()
    // Otherwise it is no place of its own: Android would make one stop of all that stands in it.
    .semantics { if (to.isLed) focused = to.isHeard }

/**
 * When [what] stood in [room] gives way to something else while the frame of a screen reader is there, the reader is led [to] these
 * words. Else Android puts the frame anywhere, mostly on the first button of the page. [at]: which words these are, if they change.
 * [leads]: false for a change that leads somewhere by itself. [isInAList]: the change may come while a list is being measured. Then nobody
 * may ask Android, and what it said a moment before counts.
 */
@Composable
internal fun LeadsTheEarOn(what: Any?, room: EarsRoom, to: EarsPlace, at: Any? = null, leads: Boolean = true, isInAList: Boolean = false) {
    val view = LocalView.current
    val hands = LocalInputModeManager.current
    val isHeard = isReadAloud()
    val before = remember { arrayOf<Owed?>(null) }
    // Asked while the page is being composed: a moment later the old part has gone, and nobody knows where the frame stood.
    // The first time nothing has gone.
    val stood = if (isInAList) frameStandsOn(null, room, isHeard) else null
    val owed = remember(what) { Owed(leads && before[0]?.let { it.isOpen || isHeard && (if (isInAList) stood else room.holdsTheFrame(view)) == true } == true) }
    LaunchedEffect(owed, at) {
        before[0] = owed
        if (owed.isOpen) to.takes(hands) { owed.isOpen = false }
    }
}

/** Whether a way there is still to be gone. A second change within a moment takes it over. */
private class Owed(var isOpen: Boolean)
