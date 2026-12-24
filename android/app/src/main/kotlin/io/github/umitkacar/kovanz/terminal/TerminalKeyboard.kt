package io.github.umitkacar.kovanz.terminal

import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What the phone's keyboard, or one that is plugged in, gives to a terminal. */
interface KeyTaker {
    fun typed(text: String)
    /** Several lines at once are no typing: the keyboard has put in something that was copied. */
    fun pasted(text: String)
    fun pressed(key: TerminalKey)
}

/** Opens the keyboard while [opened] is not zero; another number opens it again, after the person has closed it. */
internal fun Modifier.terminalKeyboard(opened: Int, keys: KeyTaker) = this then KeyboardElement(opened, keys)

private data class KeyboardElement(val opened: Int, val keys: KeyTaker) : ModifierNodeElement<KeyboardNode>() {
    override fun create() = KeyboardNode(opened, keys)
    override fun update(node: KeyboardNode) = node.take(opened, keys)
}

private class KeyboardNode(private var opened: Int, private var keys: KeyTaker) : Modifier.Node(), PlatformTextInputModifierNode {
    private var typing: Job? = null

    override fun onAttach() = open()
    override fun onDetach() { typing = null }

    fun take(opened: Int, keys: KeyTaker) {
        val isNew = opened != this.opened || keys !== this.keys
        this.opened = opened
        this.keys = keys
        if (isNew && isAttached) open()
    }

    private fun open() {
        typing?.cancel()
        typing = if (opened == 0) null else coroutineScope.launch {
            establishTextInputSession {
                startInputMethod(object : PlatformTextInputMethodRequest {
                    override fun createInputConnection(outAttributes: EditorInfo) = TerminalInput(view, keys, outAttributes)
                })
            }
        }
    }
}

/**
 * A keyboard for a terminal: what it says goes, letter by letter, and cannot be taken back. So it is asked for no suggestions, no
 * correction and no half words, by the one kind of field that all keyboards treat like that. One that sends half words all the
 * same is heard when the word is finished: what was sent never changes afterwards.
 */
internal class TerminalInput(view: View, private val keys: KeyTaker, field: EditorInfo) : BaseInputConnection(view, false) {
    /** The half word. */
    private var half = ""

    init {
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        field.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        field.initialSelStart = 0
        field.initialSelEnd = 0
    }

    private fun send(text: String) {
        half = ""
        when {
            text.isEmpty() -> Unit
            text.length > 1 && text.any { it == '\n' || it == '\r' } -> keys.pasted(text)
            else -> keys.typed(text)
        }
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean { send(text?.toString().orEmpty()); return true }
    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean { half = text?.toString().orEmpty(); return true }
    override fun finishComposingText(): Boolean { send(half); return true }
    override fun setComposingRegion(start: Int, end: Int) = true

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (half.isNotEmpty()) half = half.dropLast(beforeLength) else repeat(beforeLength.coerceIn(0, MOST_AT_ONCE)) { keys.typed(BACK) }
        return true
    }
    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) = deleteSurroundingText(beforeLength, afterLength)

    override fun performEditorAction(actionCode: Int): Boolean { keys.pressed(TerminalKey.ENTER); return true }
    override fun sendKeyEvent(event: KeyEvent): Boolean { if (event.action == KeyEvent.ACTION_DOWN) keys.take(event); return true }

    /** The keyboard learns nothing of what stands in the terminal. */
    override fun getTextBeforeCursor(length: Int, flags: Int): CharSequence = ""
    override fun getTextAfterCursor(length: Int, flags: Int): CharSequence = ""
    override fun getSelectedText(flags: Int): CharSequence? = null
    override fun getEditable() = null

    override fun closeConnection() { half = ""; super.closeConnection() }

    companion object {
        /** What a terminal understands as the key that takes a letter away. */
        const val BACK = "\u007f"
        private const val MOST_AT_ONCE = 64
    }
}

/** A key that is really pressed. False: it is not for the terminal, such as the ones for the volume. */
internal fun KeyTaker.take(event: KeyEvent, control: (String) -> Unit = { typed(it) }): Boolean {
    val key = when (event.keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> TerminalKey.ENTER
        KeyEvent.KEYCODE_ESCAPE -> TerminalKey.ESCAPE
        KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) TerminalKey.BACK_TAB else TerminalKey.TAB
        KeyEvent.KEYCODE_DPAD_UP -> TerminalKey.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> TerminalKey.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> TerminalKey.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> TerminalKey.RIGHT
        else -> null
    }
    if (key != null) { pressed(key); return true }
    if (event.keyCode == KeyEvent.KEYCODE_DEL) { typed(TerminalInput.BACK); return true }
    if (event.isSystem) return false
    val sign = event.getUnicodeChar(event.metaState and KeyEvent.META_CTRL_MASK.inv())
    // An accent that waits for its letter is no letter yet.
    if (sign <= 0 || sign and KeyCharacterMap.COMBINING_ACCENT != 0) return false
    val text = String(Character.toChars(sign))
    if (event.isCtrlPressed) control(text) else typed(text)
    return true
}
