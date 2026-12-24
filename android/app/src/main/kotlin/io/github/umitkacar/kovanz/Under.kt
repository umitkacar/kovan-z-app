package io.github.umitkacar.kovanz

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics

/** Something lies over this part of the page: what stands here was not seen. */
val LocalIsUnder = compositionLocalOf { false }

/**
 * A page that goes on while another one lies over it. It is not read out, and no key of a keyboard reaches a button of it: nobody
 * allows anything that they do not see. The touches are for the page above to keep.
 */
@Composable
internal fun Under(isUnder: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val focus = LocalFocusManager.current
    var hasFocus by remember { mutableStateOf(false) }
    // The page above may have taken it already.
    LaunchedEffect(isUnder) { if (isUnder && hasFocus) focus.clearFocus() }
    CompositionLocalProvider(LocalIsUnder provides (isUnder || LocalIsUnder.current)) {
        Box(
            modifier.onFocusChanged { hasFocus = it.hasFocus }.focusProperties { if (isUnder) onEnter = { cancelFocusChange() } }.focusGroup()
                .then(if (isUnder) Modifier.clearAndSetSemantics {} else Modifier),
            content = content,
        )
    }
}
