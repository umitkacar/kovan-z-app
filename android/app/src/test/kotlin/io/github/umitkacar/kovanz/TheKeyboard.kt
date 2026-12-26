package io.github.umitkacar.kovanz

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import org.junit.Assert.assertTrue

/** A phone on its side: 800 to 360, the clock at the top, and a keyboard that takes 230 of the 360. */
internal object LowGlass {
    const val KEYBOARD = 230
    const val CLOCK = 24
}

/** A test phone has no keyboard. So the app is told what Android would tell it: how much of the glass the keyboard covers. 0: it is closed. */
internal fun <A : ComponentActivity> AndroidComposeTestRule<*, A>.keyboard(height: Int = LowGlass.KEYBOARD) {
    waitForIdle()
    runOnUiThread {
        val glass = activity.window.decorView
        fun px(dp: Int) = (dp * glass.resources.displayMetrics.density).toInt()
        val said = WindowInsetsCompat.Builder().setInsets(Type.statusBars(), Insets.of(0, px(LowGlass.CLOCK), 0, 0))
            .setInsets(Type.ime(), Insets.of(0, 0, 0, px(height))).setVisible(Type.ime(), height > 0).build()
        ViewCompat.dispatchApplyWindowInsets(glass, said)
    }
    waitForIdle()
}

/** What can be seen of it is all of it, and it stands between the clock and the keyboard. */
internal fun AndroidComposeTestRule<*, *>.standsAboveTheKeyboard(what: String, node: SemanticsNodeInteraction, keyboard: Int = LowGlass.KEYBOARD) {
    val one = node.fetchSemanticsNode()
    val seen: Rect = one.boundsInRoot
    val scale = density.density
    val (top, bottom) = LowGlass.CLOCK * scale to (activity.resources.configuration.screenHeightDp - keyboard) * scale
    assertTrue("$what stands between $top and $bottom: $seen of ${one.size}", seen.top >= top - 1 && seen.bottom <= bottom + 1 && seen.height >= one.size.height - 1 && seen.width > 0)
}

/** The same for a field, and it has room for one whole line. */
internal fun AndroidComposeTestRule<*, *>.fieldStandsAboveTheKeyboard(what: String, node: SemanticsNodeInteraction, keyboard: Int = LowGlass.KEYBOARD) {
    standsAboveTheKeyboard(what, node, keyboard)
    val words = mutableListOf<TextLayoutResult>()
    val one = node.fetchSemanticsNode()
    runOnUiThread { one.config[SemanticsActions.GetTextLayoutResult].action!!(words) }
    val line = words.single().run { getLineBottom(0) - getLineTop(0) }
    assertTrue("$what has room for a line of $line: ${one.size}", line > 0 && one.size.height >= line - 1)
}
