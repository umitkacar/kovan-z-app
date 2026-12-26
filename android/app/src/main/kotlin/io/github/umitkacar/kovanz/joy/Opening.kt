package io.github.umitkacar.kovanz.joy

import android.animation.ValueAnimator
import android.content.Context
import android.os.PowerManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.hive.HiveFlight.Point
import io.github.umitkacar.kovanz.joy.OpeningScene.Companion.ramp
import io.github.umitkacar.kovanz.joy.OpeningScene.Companion.smooth
import io.github.umitkacar.kovanz.joy.OpeningScene.Companion.spring
import io.github.umitkacar.kovanz.joy.OpeningScene.Layer
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How the opening goes on this phone, by its settings. */
fun openingKind(context: Context) = OpeningRun.kind(
    hasNoMotion = !ValueAnimator.areAnimatorsEnabled(),
    isRead = context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled,
    savesPower = context.getSystemService(PowerManager::class.java).isPowerSaveMode,
)

/**
 * The opening (SplashView of the iPhone app), over the app: at its end the gate of the hive becomes a window, and the app is behind
 * it. [begins] gets the milliseconds that have gone and asks for the sound; [leaves] is a tap that goes in at once. A phone that is
 * turned goes on where it was.
 */
@Composable
fun Opening(
    kind: OpeningRun.Kind, begins: (goneMs: Long) -> Unit, leaves: () -> Unit, onEnd: () -> Unit,
    /** Some thirty pictures: on the main thread they would hold up the first ones that are drawn. */
    prepare: suspend (BeePictures) -> Unit = { withContext(Dispatchers.Default) { it.prepareOpening() } },
) {
    val finish by rememberUpdatedState(onEnd)
    var gone by rememberSaveable { mutableDoubleStateOf(0.0) }
    var entry by rememberSaveable { mutableDoubleStateOf(OpeningRun.ENTRY) }
    var length by rememberSaveable { mutableDoubleStateOf(OpeningRun.ENTRY_LENGTH) }
    var isOver by remember { mutableStateOf(false) }
    val pictures = rememberBeePictures()
    /** Nobody looks for a picture before all of them are there. */
    var isReady by remember { mutableStateOf(false) }
    fun end() { if (!isOver) { isOver = true; finish() } }
    fun tap() {
        // Before the pictures are there no flight can be shown.
        if (kind != OpeningRun.Kind.MOVES || !isReady) return end()
        val run = OpeningRun(entry, length).tapped(gone)
        if (run.entry == entry) return
        entry = run.entry
        length = run.entryLength
        leaves()
    }

    LaunchedEffect(kind) {
        if (kind == OpeningRun.Kind.NONE) return@LaunchedEffect end()
        prepare(pictures)
        if (isOver) return@LaunchedEffect
        isReady = true
        if (kind == OpeningRun.Kind.STILL) { delay((kind.seconds * 1000).toLong()); return@LaunchedEffect end() }
        begins((gone * 1000).toLong())
        val before = gone
        val first = withFrameNanos { it }
        while (gone < entry + length) withFrameNanos { gone = before + (it - first) / 1e9 }
        end()
    }
    if (kind == OpeningRun.Kind.NONE) return

    val colors = LocalPalette.current
    val measurer = rememberTextMeasurer(32)
    val name = stringResource(R.string.app_name)
    val line = stringResource(R.string.your_agents_one_hive)
    val skips = stringResource(R.string.touch_skip_the_opening)
    Canvas(
        // A layer of its own: the hole in it shows the app, not black.
        Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            // Before the touch: it takes away only what stands behind it, and a reader's touch must end the opening, not start the flight.
            .clearAndSetSemantics { contentDescription = name; onClick(skips) { end(); true } }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = ::tap),
    ) {
        if (size.width < 1 || size.height < 1) return@Canvas
        if (!isReady) return@Canvas drawRect(colors.background)
        val isStill = kind == OpeningRun.Kind.STILL
        OpeningPainter(OpeningScene(size.width.toDouble(), size.height.toDouble()), colors, pictures, measurer, name, line)
            .run { paint(if (isStill) OpeningRun.STILL else gone, if (isStill) OpeningRun(Double.MAX_VALUE / 2) else OpeningRun(entry, length)) }
    }
}

private val honey = Color(0xFFFFB52E)
private val light = Color(0xFFFFE08A)
private val amber = Color(0xFFFF8A1F)
private val rose = Color(0xFFE8788C)

private fun Point.offset() = Offset(x.toFloat(), y.toFloat())
private fun OpeningScene.Box.rect() = Rect(Offset(x.toFloat(), y.toFloat()), Size(width.toFloat(), height.toFloat()))

private class OpeningPainter(
    private val scene: OpeningScene, private val colors: Palette, private val pictures: BeePictures,
    private val measurer: TextMeasurer, private val name: String, private val line: String,
) {
    private val unit = scene.unit.toFloat()

    fun DrawScope.paint(t: Double, run: OpeningRun) {
        val flight = scene.flight(t, run)
        val camera = scene.camera(flight)
        val calm = 1 - ramp(flight, 0.0, 0.35)   // the words and lights leave first
        drawRect(colors.background)
        withTransform({
            translate(camera.to.x.toFloat(), camera.to.y.toFloat())
            scale(camera.zoom.toFloat(), camera.zoom.toFloat(), Offset.Zero)
            translate(-camera.from.x.toFloat(), -camera.from.y.toFloat())
        }) {
            lights(t, calm)
            comb(t, calm)
            val bees = scene.bees(t)
            val queen = scene.queen(t)
            for (bee in bees) if (bee.layer == Layer.BEHIND) draw(bee)
            hive(t, flight, bees, queen)
            rings(t, calm)
            // After an early tap somebody may still be in front of the gate: she fades before the camera is there.
            val near = 1 - ramp(flight, 0.4, 0.75)
            for (bee in bees) if (bee.layer == Layer.FRONT) draw(bee, near)
            if (queen != null && !queen.isInGate) draw(queen, near)
            words(t, calm)
        }
    }

    private fun DrawScope.draw(bee: OpeningScene.Bee, alpha: Double = 1.0) = drawWorker(pictures, bee.worker, bee.at.offset(), bee.size.toFloat(), bee.heading, bee.phase, bee.hasHoney, alpha = alpha.toFloat())

    private fun DrawScope.draw(queen: OpeningScene.Queen, alpha: Double = 1.0) {
        glow(queen.at.offset(), 104 * unit * queen.out.toFloat(), light, 0.4 * queen.out * alpha)
        drawQueen(pictures, queen.at.offset(), queen.size.toFloat(), queen.phase, alpha = alpha.toFloat())
    }

    /** The lit inside, whoever is in the gate, then the front with its see-through hole over them. */
    private fun DrawScope.hive(t: Double, flight: Double, bees: List<OpeningScene.Bee>, queen: OpeningScene.Queen?) {
        if (t <= 0) return
        val box = scene.hive(t, flight)
        val rect = box.rect()
        val alpha = max(ramp(t, 0.0, 0.12), ramp(flight, 0.0, 0.2)).toFloat()
        glow(scene.floor.offset(), 120 * unit, Color.Black, 0.45 * alpha, squash = 0.1f)
        picture(pictures.of(R.drawable.hive_back), rect.topLeft, rect.width, rect.height, alpha)
        for (bee in bees) if (bee.layer == Layer.GATE) draw(bee, alpha.toDouble())
        val gate = box.part(OpeningScene.GATE).rect()
        if (queen != null && queen.isInGate) clipPath(Path().apply { addOval(scene.gate.rect()) }) { draw(queen, alpha.toDouble()) }
        // The gate becomes a window: the app is behind it. Cut before the front is drawn, so its rim stays whole.
        if (flight > 0) drawOval(Color.Black.copy(alpha = ramp(flight, 0.12, 0.5).toFloat()), gate.topLeft - Offset(unit / 2, unit / 2), Size(gate.width + unit, gate.height + unit), blendMode = BlendMode.DstOut)
        picture(pictures.of(R.drawable.hive_front), rect.topLeft, rect.width, rect.height, alpha)
        if (flight > 0) box.part(OpeningScene.CLOSE_UP).rect().let { picture(pictures.of(R.drawable.gate), it.topLeft, it.width, it.height, alpha) }
    }

    /** A soft light without a blur: the camera comes very close, a filter would cost frames there. */
    private fun DrawScope.glow(at: Offset, radius: Float, color: Color, opacity: Double, squash: Float = 1f) {
        if (opacity <= 0.003 || radius <= 0.5f) return
        val alpha = opacity.toFloat().coerceAtMost(1f)
        withTransform({ translate(at.x, at.y); scale(1f, squash, Offset.Zero) }) {
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = alpha * 0.38f), color.copy(alpha = 0f)), Offset.Zero, radius), radius, Offset.Zero)
        }
    }

    private fun DrawScope.lights(t: Double, strength: Double) {
        val on = smooth(ramp(t, 0.9, 1.7)) * strength
        val c = scene.floor.offset() - Offset(0f, 110 * unit)
        glow(c, 250 * unit, honey, 0.16 * ramp(t, 0.0, 0.5) * strength + 0.2 * on)
        glow(c + Offset(-150 * unit, 60 * unit), 190 * unit, amber, 0.26 * on)
        glow(c + Offset(150 * unit, 40 * unit), 190 * unit, rose, 0.22 * on)
        glow(c - Offset(0f, 170 * unit), 170 * unit, light, 0.2 * on)
    }

    private fun hexagon(center: Offset, radius: Float) = Path().apply {
        for (i in 0 until 6) {
            val x = center.x + radius * sin(i * PI / 3).toFloat()
            val y = center.y - radius * kotlin.math.cos(i * PI / 3).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    /** A faint honeycomb that lights up outward from the hive. */
    private fun DrawScope.comb(t: Double, strength: Double) {
        if (strength <= 0) return
        val r = 34 * unit
        val w = r * sqrt(3f)
        val c = scene.floor.offset() - Offset(0f, 100 * unit)
        // As far as the farthest corner, so that it does not end in the middle of a phone on its side.
        val reach = max(520 * unit, 1.15f * hypot(size.width / 2, max(c.y, size.height - c.y)))
        val columns = ceil(size.width / 2 / w).toInt()
        for (row in -ceil(c.y / (r * 1.5f)).toInt()..ceil((size.height - c.y) / (r * 1.5f)).toInt()) for (column in -columns..columns) {
            val p = Offset(c.x + (column + if (row % 2 == 0) 0f else 0.5f) * w, c.y + row * r * 1.5f)
            val d = ((p - c).getDistance() / (0.75f * reach)).toDouble()
            val wave = ramp(t, 0.15 + d * 0.9, 0.55 + d * 0.9)
            val opacity = (0.1 * wave + 0.3 * sin(wave * PI)) * max(0.0, 1 - d * 0.75) * strength
            if (opacity > 0.01) drawPath(hexagon(p, r - 2 * unit), colors.accent.copy(alpha = opacity.toFloat()), style = Stroke(1.2f * unit))
        }
    }

    private fun DrawScope.rings(t: Double, strength: Double) {
        for (delay in listOf(1.62, 1.84)) {
            val p = ramp(t, delay, delay + 0.75)
            if (p <= 0 || p >= 1) continue
            drawPath(hexagon(scene.queenSeat.offset(), ((40 + 145 * (1 - (1 - p).pow(3))) * unit).toFloat()), light.copy(alpha = (0.55 * (1 - p) * strength).toFloat()), style = Stroke(2 * unit))
        }
    }

    /** The name is a picture here: it is as large as the phone, whatever size of letters the person reads. */
    private fun DrawScope.words(t: Double, strength: Double) {
        if (t <= 1.55 || strength <= 0.01) return
        fun size(units: Float): TextUnit = (units * unit).toSp()
        val letters = name.map { measurer.measure(it.toString(), TextStyle(colors.textPrimary, size(58f), FontWeight.Black)) }
        val gap = 3 * unit
        var x = scene.floor.x.toFloat() - (letters.sumOf { it.size.width } + gap * (letters.size - 1)) / 2
        val y = scene.floor.y.toFloat() + 74 * unit
        letters.forEachIndexed { i, letter ->
            val p = ramp(t, 1.55 + i * 0.055, 2.0 + i * 0.055)
            text(letter, Offset(x, y + 30 * unit * (1 - spring(p)).toFloat() - letter.size.height / 2f), ramp(p, 0.0, 0.35) * strength)
            x += letter.size.width + gap
        }
        val p = smooth(ramp(t, 1.65, 2.0))
        val below = measurer.measure(line, TextStyle(colors.textSecondary, size(17f), FontWeight.Medium))
        text(below, Offset(scene.floor.x.toFloat() - below.size.width / 2f, y + (50 + 8 * (1 - p)).toFloat() * unit - below.size.height / 2f), p * strength)
    }

    private fun DrawScope.text(what: TextLayoutResult, at: Offset, opacity: Double) = drawText(what, topLeft = at, alpha = opacity.toFloat().coerceIn(0f, 1f))
}
