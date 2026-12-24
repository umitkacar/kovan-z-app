package io.github.umitkacar.kovanz

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/**
 * Asks the keyboard to learn nothing from what is typed: words to an agent, keys for a terminal, what is looked for, the link of a
 * pairing. It stands once around the whole app, so that no field is forgotten. A keyboard may do otherwise all the same, and the
 * app cannot see it.
 */
@Composable
fun QuietKeyboard(content: @Composable () -> Unit) = InterceptPlatformTextInput(asks, content)

/** One for all: another one would begin the typing anew. */
private val asks = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod(object : PlatformTextInputMethodRequest {
        override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
            request.createInputConnection(outAttributes).also { outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
    })
}
