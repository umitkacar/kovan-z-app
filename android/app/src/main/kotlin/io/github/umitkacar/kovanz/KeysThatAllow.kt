package io.github.umitkacar.kovanz

import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.Window
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import io.github.umitkacar.kovanz.talk.Answering
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tells a step of the person, with Tab or an arrow, from a focus that came by itself: Android gives one to the first thing on a page
 * when keys are used, and a screen reader takes it along. It only looks on, and stays with its window.
 */
internal class Steps(private val own: Window.Callback) : Window.Callback by own {
    /** The key that is being handled now is such a step. */
    var isNow = false
        private set
    /** How often something else came before this window: another one, or the lock of the phone. */
    var losses = 0
        private set

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        isNow = event.action == KeyEvent.ACTION_DOWN && event.keyCode in steps
        return try { own.dispatchKeyEvent(event) } finally { isNow = false }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) losses++
        own.onWindowFocusChanged(hasFocus)
    }
    // These two have a body in Android, and Kotlin does not hand on what has one. KeysThatAllowTest tells of a third.
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) = own.onProvideKeyboardShortcuts(data, menu, deviceId)
    override fun onPointerCaptureChanged(hasCapture: Boolean) = own.onPointerCaptureChanged(hasCapture)

    companion object {
        private val steps = setOf(KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

        fun of(window: Window): Steps? = window.callback?.let { it as? Steps ?: Steps(it).also { made -> window.callback = made } }
    }
}

/**
 * For a button that can allow something: a key presses it only when the person's own step led to it, a moment ago and in this window,
 * and only where no other app can draw over the page. [held] hears why a key did nothing, and null when one was taken. It looks at every
 * key, wherever it comes from.
 *
 * What a screen reader, Switch Access or Voice Access does is neither a key nor a touch and does not come by here. That is meant so and
 * no gap to be closed: it is the only way in which such a person can allow anything.
 */
internal data class ChosenByKey(private val window: Window?, private val held: (NotAllowed?) -> Unit) : ModifierNodeElement<ChosenByKeyNode>() {
    override fun create() = ChosenByKeyNode(window, held)
    override fun update(node: ChosenByKeyNode) { node.window = window; node.held = held }
    override fun InspectorInfo.inspectableProperties() { name = "chosenByKey" }
}

internal class ChosenByKeyNode(var window: Window?, var held: (NotAllowed?) -> Unit) : Modifier.Node(), FocusEventModifierNode, KeyInputModifierNode {
    private val steps: Steps? get() = window?.let(Steps::of)
    private var hasFocus = false
    private var settling: Job? = null
    /** So often had the window been left when the person came to the button. Null: they did not come, or not long enough ago. */
    private var chosenAt: Int? = null
    private val isChosen: Boolean get() = chosenAt != null && chosenAt == steps?.losses
    /** What was pressed here and is still down. */
    private val down = mutableSetOf<Int>()

    // Before the first key: it has to be there when the step comes.
    override fun onAttach() { steps }
    override fun onDetach() { hasFocus = false; forget() }

    private fun forget() { settling?.cancel(); settling = null; chosenAt = null; down.clear() }

    override fun onFocusEvent(focusState: FocusState) {
        if (focusState.hasFocus == hasFocus) return
        hasFocus = focusState.hasFocus
        forget()
        val steps = steps
        if (!hasFocus || steps?.isNow != true) return
        val losses = steps.losses
        // Tab and Enter behind each other are a habit of the fingers and no choice.
        settling = coroutineScope.launch { delay(Answering.SETTLING_MS); chosenAt = losses }
    }

    override fun onPreKeyEvent(event: androidx.compose.ui.input.key.KeyEvent): Boolean {
        val key = event.nativeKeyEvent
        if (key.keyCode !in presses) return false
        if (key.action != KeyEvent.ACTION_DOWN) return !down.remove(key.keyCode) || !isChosen
        val isHeld = key.repeatCount > 0
        if (isHeld && key.keyCode in down) return true
        val why = when {
            window?.isFreeOfOthers != true -> NotAllowed.ONLY_BY_TOUCH
            // One that is held was pressed for something else.
            isHeld || !isChosen -> NotAllowed.NOT_CHOSEN
            else -> null
        }
        held(why)
        if (why == null) down += key.keyCode
        return why != null
    }
    override fun onKeyEvent(event: androidx.compose.ui.input.key.KeyEvent): Boolean = false

    private companion object {
        /** All that Compose takes for a click. */
        val presses = setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE)
    }
}
