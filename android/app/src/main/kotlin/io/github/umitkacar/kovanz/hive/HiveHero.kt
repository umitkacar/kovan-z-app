package io.github.umitkacar.kovanz.hive

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.Palette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.hive.HiveStory.Mood
import io.github.umitkacar.kovanz.hive.HiveStory.Tally.Part
import io.github.umitkacar.kovanz.joy.BeePictures
import io.github.umitkacar.kovanz.joy.drawCaller
import io.github.umitkacar.kovanz.joy.drawQueen
import io.github.umitkacar.kovanz.joy.drawSleepingQueen
import io.github.umitkacar.kovanz.joy.drawWorker
import io.github.umitkacar.kovanz.joy.light
import io.github.umitkacar.kovanz.joy.picture
import io.github.umitkacar.kovanz.joy.rememberBeePictures
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The person wants no movement, or the battery is saved. It hears of the battery while the page is open. */
@Composable
fun rememberIsStill(): Boolean {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saves by remember(power) { mutableStateOf(power.isPowerSaveMode) }
    DisposableEffect(context) {
        val listener = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { saves = power.isPowerSaveMode } }
        context.registerReceiver(listener, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { context.unregisterReceiver(listener) }
    }
    return saves || !ValueAnimator.areAnimatorsEnabled()
}

/**
 * The place above the comb (HiveHero of the iPhone app): the queen, the hive with its gate, the workers that are out, and in words who
 * waits and who works. [story] says who is where and what changed; [clock] is the one its readings were made with. The screen reader
 * hears the words and passes the picture by.
 */
@Composable
fun HiveHero(
    story: HiveStory, modifier: Modifier = Modifier, isStill: Boolean = rememberIsStill(), clock: () -> Long = System::currentTimeMillis, pictures: BeePictures = rememberBeePictures(),
    /** Some fifty pictures, away from the main thread. */
    prepare: suspend (BeePictures) -> Unit = { withContext(Dispatchers.Default) { it.prepareHive() } },
) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(24.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(colors.cellFill).border(1.dp, colors.cellStroke.copy(alpha = 0.45f), shape)) {
        LivingHive(story, isStill || story.mood == Mood.ASLEEP, clock, pictures, prepare)
        Column(Modifier.padding(16.dp, 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
            Text(headline(story), Modifier.semantics { heading() }, color = if (story.mood == Mood.CALLING) colors.coral else colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(detail(story), color = colors.textSecondary, fontSize = 15.sp)
        }
    }
}

@Composable
private fun headline(story: HiveStory): String = when (story.mood) {
    Mood.ASLEEP -> stringResource(R.string.hive_out_of_reach)
    Mood.CALLING -> pluralStringResource(R.plurals.agents_need_you, story.tally.waiting, story.tally.waiting)
    Mood.CALM -> stringResource(when {
        story.tally == HiveStory.Tally() -> R.string.hive_is_empty
        story.tally.run { working + resting + done } == 0 -> R.string.hive_is_quiet
        story.tally.working > 0 -> R.string.hive_is_busy
        else -> R.string.hive_is_resting
    })
}

@Composable
private fun detail(story: HiveStory): String {
    val known = story.tally.parts(outOfReach = story.mood == Mood.ASLEEP).map { (part, count) ->
        when (part) {
            Part.WAITING -> pluralStringResource(R.plurals.agents_need_you, count, count)
            Part.WORKING -> stringResource(R.string.count_working, count)
            Part.RESTING -> stringResource(R.string.count_standby, count)
            Part.DONE -> stringResource(R.string.count_done, count)
            Part.UNCLEAR -> pluralStringResource(R.plurals.agents_unclear, count, count)
            Part.DOWN -> stringResource(R.string.count_down, count)
            Part.UNREAD -> pluralStringResource(R.plurals.sessions_unread, count, count)
        }
    }.joinToString(" · ").ifEmpty { null }
    return when {
        story.mood != Mood.ASLEEP -> known ?: stringResource(if (story.mood == Mood.CALLING) R.string.nobody_else_at_work else R.string.no_agents_to_show)
        // While the computer does not answer these are old words, and the line says so.
        story.hasReading -> stringResource(R.string.last_reading_was, known ?: stringResource(R.string.no_agents))
        else -> stringResource(R.string.no_reading_yet)
    }
}

@Composable
private fun LivingHive(story: HiveStory, isStill: Boolean, clock: () -> Long, pictures: BeePictures, prepare: suspend (BeePictures) -> Unit) {
    val colors = LocalPalette.current
    var isReady by remember(pictures) { mutableStateOf(false) }
    LaunchedEffect(pictures) { prepare(pictures); isReady = true }
    /** Everybody keeps her place in the air and at the queen while others come and go. */
    val seats = remember { arrayOf(HivePlaces()) }
    val places = remember(story.workers) { seats[0].updated(story.workers).also { seats[0] = it } }
    // Read only while drawing: a new time draws the picture anew and composes nothing.
    var nowMs by remember { mutableLongStateOf(clock()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // A new reading may wake a hive that rests: it does not wait for the end of a long pause.
    LaunchedEffect(isStill, isReady, lifecycle, story) {
        if (isStill || !isReady) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                withFrameNanos { nowMs = clock() }
                // The wait for the next frame of the screen is part of the pause.
                delay(HivePicture.pauseMs(story, nowMs) - 8)
            }
        }
    }
    val measurer = rememberTextMeasurer()
    val isAsleep = story.mood == Mood.ASLEEP
    // The last reading of a computer that does not answer: still there, clearly not live.
    val old = remember { Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.3f) }); alpha = 0.7f } }
    Box(Modifier.testTag("living-hive").fillMaxWidth().height(176.dp).drawWithContent {
        if (!isAsleep) return@drawWithContent drawContent()
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), old)
            drawContent()
            canvas.restore()
        }
    }) {
        Canvas(Modifier.fillMaxSize()) { if (size.minDimension >= 1) ground(colors, HivePicture(size.width.toDouble(), size.height.toDouble()), isAsleep) }
        if (isReady) Canvas(Modifier.fillMaxSize()) {
            if (size.minDimension < 1) return@Canvas
            val map = HivePicture(size.width.toDouble(), size.height.toDouble())
            val at = if (isStill) 0L else nowMs
            val bees = map.bees(story.workers, places, at, isStill)
            flowers(pictures, map.seconds(at, isStill))
            val hive = map.hive
            val corner = Offset(hive.x.toFloat(), hive.y.toFloat())
            picture(pictures.of(R.drawable.hive_back), corner, hive.width.toFloat(), hive.height.toFloat())
            val hole = Path().apply { addOval(Rect(Offset(map.opening.x.toFloat(), map.opening.y.toFloat()), Size(map.opening.width.toFloat(), map.opening.height.toFloat()))) }
            clipPath(hole) { for (bee in bees) if (bee.isInGate) draw(pictures, colors, bee, isStill) }
            picture(pictures.of(R.drawable.hive_front), corner, hive.width.toFloat(), hive.height.toFloat())
            val seat = map.queen(story.mood, at, isStill).let { Offset(it.x.toFloat(), it.y.toFloat()) }
            val tall = map.queenSize.toFloat()
            if (isAsleep) {
                drawSleepingQueen(pictures, seat, tall)
                listOf(13, 17, 22).forEachIndexed { i, letter ->
                    val z = measurer.measure("z", TextStyle(colors.textSecondary, letter.sp, FontWeight.Bold))
                    drawText(z, topLeft = seat + Offset(tall * 0.42f + i * 8.dp.toPx() - z.size.width / 2f, -tall * 0.44f - i * 12.dp.toPx() - z.size.height / 2f))
                }
            } else {
                light(if (story.mood == Mood.CALLING) colors.coral else colors.accent.copy(alpha = 0.45f), seat, tall * 0.95f)
                drawQueen(pictures, seat, tall, map.seconds(at, isStill), isStill)
            }
            for (bee in bees) if (!bee.isInGate) draw(pictures, colors, bee, isStill)
        }
    }
}

private fun DrawScope.draw(pictures: BeePictures, colors: Palette, bee: HivePicture.Bee, isStill: Boolean) {
    // By the name as the computer gave it: it decides which bee she is, and nobody reads it here.
    val who = Worker.of(bee.worker.name)
    val at = Offset(bee.at.x.toFloat(), bee.at.y.toFloat())
    val size = bee.size.toFloat()
    val alpha = bee.alpha.toFloat()
    if (bee.calls) {
        light(colors.coral, at, size * 0.95f)
        drawCaller(pictures, who, at, size, bee.phase, isStill, alpha)
    } else drawWorker(pictures, who, at, size, bee.heading, bee.phase, bee.worker.hasHoney, isStill, alpha)
}

private fun DrawScope.flowers(pictures: BeePictures, seconds: Double) = listOf(0.35f, 0.425f, 0.50f, 0.575f).forEachIndexed { i, x ->
    val side = size.height * if (i % 2 == 0) 0.27f else 0.21f
    withTransform({
        translate(size.width * x, size.height * 0.95f)
        rotate((0.05 * sin(1.1 * seconds + i * 1.4) * 180 / PI).toFloat(), Offset.Zero)
    }) { picture(pictures.of(if (i % 2 == 0) R.drawable.flower_daisy else R.drawable.flower_violet), Offset(-side / 2, -side), side, side) }
}

private fun DrawScope.ground(colors: Palette, map: HivePicture, isAsleep: Boolean) {
    val (w, h) = size
    drawRect(Brush.verticalGradient(listOf(colors.background, colors.cellFill)))
    val light = Offset(map.hive.middle.x.toFloat(), map.hive.middle.y.toFloat())
    drawRect(Brush.radialGradient(listOf(colors.accent.copy(alpha = if (isAsleep) 0.08f else 0.34f), colors.accent.copy(alpha = 0f)), light, w * 0.62f))
    val hill = Path().apply {
        moveTo(0f, h * 0.86f)
        cubicTo(w * 0.32f, h * 0.74f, w * 0.66f, h * 0.95f, w, h * 0.84f)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    drawPath(hill, Brush.verticalGradient(listOf(colors.cellStroke.copy(alpha = 0.55f), colors.cellFill), h * 0.78f, h))
}
