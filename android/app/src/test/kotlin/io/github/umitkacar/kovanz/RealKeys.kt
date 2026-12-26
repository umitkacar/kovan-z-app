package io.github.umitkacar.kovanz

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Window
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowKeyCharacterMap

/** Android's own map gives no letter while Ctrl is held (KeyCharacterMap). That of the test phone gives one, and a field would write a 1 for Ctrl and 1. */
@Implements(KeyCharacterMap::class)
class NoLetterWithCtrl : ShadowKeyCharacterMap() {
    companion object {
        private val letters = ShadowKeyCharacterMap::class.java.getDeclaredMethod("nativeGetCharacter", Long::class.java, Int::class.java, Int::class.java).apply { isAccessible = true }

        @JvmStatic @Implementation(methodName = "nativeGetCharacter")
        fun letter(map: Long, key: Int, held: Int): Char = if (held and KeyEvent.META_CTRL_ON != 0) '\u0000' else letters.invoke(null, map, key, held) as Char
    }
}

/** Somebody begins to use keys: the glass is not touched any more, and Android gives the focus to the first thing on the page. */
internal fun ComposeTestRule.beginsWithKeys(window: Window) {
    runOnUiThread { window.decorView.requestFocusFromTouch() }
    waitForIdle()
}

/** A key as Android gives it to the window. [downs]: 0 is the press itself, every other one a repeat of a key that is held. [onTheGlass]: from the phone's own keyboard. */
internal fun ComposeTestRule.key(window: Window, code: Int, meta: Int = 0, downs: IntRange = 0..0, onTheGlass: Boolean = false) {
    runOnUiThread {
        val now = SystemClock.uptimeMillis()
        val device = if (onTheGlass) KeyCharacterMap.VIRTUAL_KEYBOARD else 1
        val flags = if (onTheGlass) KeyEvent.FLAG_SOFT_KEYBOARD else KeyEvent.FLAG_FROM_SYSTEM
        fun give(action: Int, repeat: Int) = window.decorView.dispatchKeyEvent(KeyEvent(now, now, action, code, repeat, meta, device, 0, flags, InputDevice.SOURCE_KEYBOARD))
        for (n in downs) give(KeyEvent.ACTION_DOWN, n)
        give(KeyEvent.ACTION_UP, 0)
    }
    waitForIdle()
}

internal val SemanticsNodeInteraction.isFocused: Boolean get() = fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true

/** With Tab alone, as a person goes. Whoever stands there already goes away and comes back. */
internal fun ComposeTestRule.goesTo(window: Window, place: SemanticsNodeInteraction) {
    // What had the focus may be gone. With the next key Android gives it to the page again.
    runOnUiThread { if (window.decorView.findFocus() == null) window.decorView.requestFocus() }
    waitForIdle()
    if (place.isFocused) {
        key(window, KeyEvent.KEYCODE_TAB)
        check(!place.isFocused) { "Tab leads away" }
        key(window, KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON)
    } else for (n in 1..12) if (!place.isFocused) key(window, KeyEvent.KEYCODE_TAB)
    check(place.isFocused) { "Tab leads there" }
}
