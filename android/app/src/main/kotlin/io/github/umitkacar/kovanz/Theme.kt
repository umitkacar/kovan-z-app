package io.github.umitkacar.kovanz

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.RippleDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import io.github.umitkacar.kovanz.hive.PaneLook

/** The colours of the iPhone app (ios/KovanApp/Theme.swift). Words keep at least 4.5:1 on cellFill and background. */
class Palette(
    val accent: Color, val background: Color, val cellFill: Color, val cellLight: Color, val cellStroke: Color,
    val textPrimary: Color, val textSecondary: Color, val honey: Color, val coral: Color, val leaf: Color, val wax: Color,
    private val dim: Color, private val gray: Color, val danger: Color,
    /** What the person sees now. A page asks here and not the phone: in Settings somebody may have chosen the night for this app alone. */ val isNight: Boolean,
) {
    /** See [Marks]. [shape]: of a place that is cut to anything but round corners. */
    internal fun marks(shape: Shape? = null) = Marks(textPrimary, background, shape)
    fun of(tone: PaneLook.Tone) = when (tone) {
        PaneLook.Tone.HONEY -> honey
        PaneLook.Tone.CORAL -> coral
        PaneLook.Tone.LEAF -> leaf
        PaneLook.Tone.WAX -> wax
        PaneLook.Tone.DIM -> dim
        PaneLook.Tone.GRAY -> gray
    }
}

private val day = Palette(
    accent = Color(0xFFC77D00), background = Color(0xFFFBF6EC), cellFill = Color(0xFFF3E3C4), cellLight = Color(0xFFFFF6E0),
    cellStroke = Color(0xFFC5A36B), textPrimary = Color(0xFF2C2113), textSecondary = Color(0xFF6B573C),
    honey = Color(0xFF8A5200), coral = Color(0xFFB03A1E), leaf = Color(0xFF2F6B33), wax = Color(0xFF6B573C),
    dim = Color(0xFF5E5B55), gray = Color(0xFF5A5853), danger = Color(0xFF9C1F4A), isNight = false,
)
private val night = Palette(
    accent = Color(0xFFF5A623), background = Color(0xFF15110A), cellFill = Color(0xFF2B2112), cellLight = Color(0xFF4A3818),
    cellStroke = Color(0xFF765827), textPrimary = Color(0xFFFFF2DA), textSecondary = Color(0xFFCBB997),
    honey = Color(0xFFFFC247), coral = Color(0xFFFF7A59), leaf = Color(0xFF6FBF73), wax = Color(0xFFCBB997),
    dim = Color(0xFF8F8B84), gray = Color(0xFF98958F), danger = Color(0xFFF48FB1), isNight = true,
)

val LocalPalette = staticCompositionLocalOf { day }

/** [isNight]: the phone's own choice, unless the person chose otherwise in Settings. */
@Composable
fun HiveTheme(isNight: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (isNight) night else day
    CompositionLocalProvider(
        LocalPalette provides colors, LocalIndication provides colors.marks(),
        // The buttons of Material draw their own ring.
        LocalRippleThemeConfiguration provides RippleDefaults.InsetFocusRingThemeConfiguration,
        LocalRippleConfiguration provides RippleConfiguration(RippleConfiguration.Focus.InsetRing(colors.textPrimary, colors.background)),
        content = content,
    )
}

/** Pointy-top hexagon with rounded corners. */
class Hexagon(private val corner: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val (w, h) = size
        val points = listOf(Offset(w / 2, 0f), Offset(w, h / 4), Offset(w, h * 3 / 4), Offset(w / 2, h), Offset(0f, h * 3 / 4), Offset(0f, h / 4))
        val cut = with(density) { corner.toPx() }
        val path = Path()
        points.forEachIndexed { i, point ->
            fun towards(other: Offset) = (other - point).let { point + it * (cut / it.getDistance()) }
            val begin = towards(points[(i + 5) % 6])
            val end = towards(points[(i + 1) % 6])
            if (i == 0) path.moveTo(begin.x, begin.y) else path.lineTo(begin.x, begin.y)
            path.quadraticTo(point.x, point.y, end.x, end.y)
        }
        path.close()
        return Outline.Generic(path)
    }
}
