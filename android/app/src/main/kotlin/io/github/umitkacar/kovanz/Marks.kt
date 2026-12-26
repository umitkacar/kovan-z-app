package io.github.umitkacar.kovanz

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * What a place shows that can be pressed: a shade under the finger, and a ring around the place where somebody stands who goes by keys.
 * The ring has two lines, a dark and a light one, so that it is seen on every ground. It lies inside, because most places are cut to
 * their [shape]; without one it is that of a card.
 */
internal data class Marks(private val line: Color, private val ground: Color, private val shape: Shape? = null) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = MarksNode(interactionSource, line, ground, shape)
}

private class MarksNode(private val source: InteractionSource, private val line: Color, private val ground: Color, private val shape: Shape?) :
    Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var presses by mutableIntStateOf(0)
    private var hovers by mutableIntStateOf(0)
    private var stands by mutableIntStateOf(0)

    override fun onAttach() {
        presses = 0; hovers = 0; stands = 0
        coroutineScope.launch {
            source.interactions.collect {
                when (it) {
                    is PressInteraction.Press -> presses++
                    is PressInteraction.Release, is PressInteraction.Cancel -> presses--
                    is HoverInteraction.Enter -> hovers++
                    is HoverInteraction.Exit -> hovers--
                    is FocusInteraction.Focus -> stands++
                    is FocusInteraction.Unfocus -> stands--
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (presses > 0) drawRect(Color.Black.copy(alpha = 0.3f)) else if (hovers > 0) drawRect(Color.Black.copy(alpha = 0.1f))
        // Her terminal has the focus also when it was touched. Whoever touches knows where they are.
        if (stands > 0 && currentValueOf(LocalInputModeManager).inputMode == InputMode.Keyboard) ring()
    }

    private fun DrawScope.ring() {
        val width = LINE.toPx()
        if (size.minDimension < 6 * width) return
        // As round as the roundest card, or its corners would be cut off there. A low place gets a pill of it, and a small square one a circle.
        val own = shape ?: RoundedCornerShape(26.dp)
        for ((n, colour) in listOf(line, ground).withIndex()) inset(width * (n + 0.5f)) { drawOutline(own.createOutline(size, layoutDirection, this), colour, style = Stroke(width)) }
    }

    private companion object {
        val LINE = 2.dp
    }
}
