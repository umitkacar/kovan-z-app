package io.github.umitkacar.kovanz

import android.graphics.Rect
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.requestFocusForChildInRootBounds
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics

/** Something lies over this part of the page: what stands here was not seen. */
val LocalIsUnder = compositionLocalOf { false }

/**
 * Something small lies over the page as long as a finger stays. What stands under it was not seen either, but the page is still the one in
 * front: whoever reads aloud, listens or tells that her turn is over goes on.
 */
val LocalIsCovered = compositionLocalOf { false }

/** Where in the window a button of the page begins that lies over its lower part. What stands below that was not seen. */
val LocalCoveredFrom = staticCompositionLocalOf<FloatState> { mutableFloatStateOf(Float.POSITIVE_INFINITY) }

/**
 * A page that goes on while another one lies over it. It is not read out, and no key of a keyboard reaches a button of it: nobody
 * allows anything that they do not see. The touches are for the page above to keep.
 *
 * It keeps its size and all that it knows, but it is not laid on the glass: the way of the keys looks for places there alone. Else an
 * arrow, or the first key after the page above has opened, could choose a place under it. That place is refused, and then nothing at
 * all would happen. [isSeen]: what lies over it lets it through, so it has to stay on the glass.
 *
 * Whoever goes by keys comes back to the place where they stood, unless they are led to another one: [isLedOn].
 */
@Composable
internal fun Under(isUnder: Boolean, modifier: Modifier = Modifier, isSeen: Boolean = false, isLedOn: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val focus = LocalFocusManager.current
    var hasFocus by remember { mutableStateOf(false) }
    val view = LocalView.current
    val input = LocalInputModeManager.current
    val kept = remember { PageUnder() }
    // Before the page above asks for the focus: later nobody knows any more where the person stood.
    DisposableEffect(isUnder) {
        if (isUnder && hasFocus) { kept.stood = Rect().also(view::getFocusedRect); focus.clearFocus() } else if (isLedOn) kept.stood = null
        onDispose {}
    }
    LaunchedEffect(isUnder) {
        val stood = kept.stood.takeIf { !isUnder } ?: return@LaunchedEffect
        kept.stood = null
        // It is laid on the glass again with the next frame. Who touches needs no ring.
        withFrameNanos {}
        if (input.inputMode == InputMode.Keyboard) kept.node?.requestFocusForChildInRootBounds(stood.left, stood.top, stood.right, stood.bottom)
    }
    CompositionLocalProvider(LocalIsUnder provides (isUnder || LocalIsUnder.current)) {
        Layout(
            { Box(content = content) },
            modifier.then(PageUnderElement(kept)).onFocusChanged { hasFocus = it.hasFocus }.focusProperties { if (isUnder) onEnter = { cancelFocusChange() } }.focusGroup()
                .then(if (isUnder) Modifier.clearAndSetSemantics {} else Modifier),
        ) { inside, room ->
            val page = inside.single().measure(room)
            layout(page.width, page.height) { if (!isUnder || isSeen) page.place(0, 0) }
        }
    }
}

/** What is kept of a page while another one lies over it. */
private class PageUnder {
    var node: Modifier.Node? = null
    var stood: Rect? = null
}
private data class PageUnderElement(private val page: PageUnder) : ModifierNodeElement<PageUnderNode>() {
    override fun create() = PageUnderNode(page)
    override fun update(node: PageUnderNode) { node.page = page; page.node = node }
    override fun InspectorInfo.inspectableProperties() { name = "pageUnder" }
}
private class PageUnderNode(var page: PageUnder) : Modifier.Node() {
    override fun onAttach() { page.node = this }
    override fun onDetach() { page.node = null }
}

/** For the page above: no touch comes through it. The keys are kept by [Under]. */
internal fun Modifier.liesAbove(): Modifier = pointerInput(Unit) {}
