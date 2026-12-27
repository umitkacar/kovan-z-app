package io.github.umitkacar.kovanz

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.flow.collectLatest

/**
 * A phone that is turned makes its page anew. Whoever was writing in this [field] writes on: it asks for the focus again, which opens the
 * keyboard, and the cursor stands where it stood. Whoever had closed the keyboard reads, and it stays closed. [focus] leads into the field.
 */
@Composable
internal fun Modifier.writesOnWhenTurned(field: TextFieldState, focus: FocusRequester): Modifier {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    var isInside by remember { mutableStateOf(false) }
    /** Where the cursor stood while somebody wrote. */
    var cursor by rememberSaveable { mutableIntStateOf(NOBODY_WRITES) }
    LaunchedEffect(field, keyboard, density) {
        if (cursor != NOBODY_WRITES) {
            field.edit { selection = TextRange(cursor.coerceIn(0, length)) }
            focus.requestFocus()
        }
        snapshotFlow { if (isInside && keyboard.getBottom(density) > 0) field.selection.max else NOBODY_WRITES }.collect { cursor = it }
    }
    return focusRequester(focus).onFocusChanged { isInside = it.hasFocus }
}

/**
 * A page that scrolls brings the line of the cursor above the keyboard, and what stands around that line stays below its edge. Whoever writes
 * here sees the field whole: it is brought up when the keyboard comes or grows. It stands before what draws and pads the field.
 */
@Composable
internal fun Modifier.staysWholeAboveTheKeyboard(): Modifier {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val field = remember { BringIntoViewRequester() }
    var isInside by remember { mutableStateOf(false) }
    LaunchedEffect(field, keyboard, density) {
        snapshotFlow { if (isInside) keyboard.getBottom(density) else 0 }.collectLatest { height ->
            if (height == 0) return@collectLatest
            // The page gives way to the keyboard with the next frame, and has its new height behind that.
            repeat(2) { withFrameNanos {} }
            field.bringIntoView()
        }
    }
    return bringIntoViewRequester(field).onFocusChanged { isInside = it.hasFocus }
}

private const val NOBODY_WRITES = -1
