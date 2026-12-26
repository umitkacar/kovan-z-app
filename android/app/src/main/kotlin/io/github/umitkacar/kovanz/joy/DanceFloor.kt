package io.github.umitkacar.kovanz.joy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.hasLargeLetters

/** Who dances says whose work it is. Null: a page that stands alone has no bees over it. */
val LocalDance = staticCompositionLocalOf<Dance?> { null }

/** Put this once over the whole app, inside its door. [waiting]: how many wait for the person. The film is drawn only for none, so it never shares a picture with a question. */
@Composable
fun DanceFloor(dance: Dance, waiting: Int, film: @Composable (begins: () -> Unit, ends: () -> Unit) -> Unit = { begins, ends -> DanceFilm(begins, ends) }) {
    val isTyping = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(isTyping) { dance.isTyping = isTyping }
    val isFree = DanceRule.isFree(waiting, dance.isBusy || isTyping)
    LaunchedEffect(isFree) { if (!isFree) dance.breaksOff() }
    // A film that stands still in the background would still lie there on the way back.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { dance.breaksOff() }
    val show = dance.show
    if (show != null && isFree) key(show.id) { DanceScene(show.who, dance::breaksOff) { film({ dance.isSeen(show.id) }, { dance.ends(show.id) }) } }
}

@Composable
private fun DanceFilm(begins: () -> Unit, ends: () -> Unit) = AndroidView({ FilmView(it, "dance-film.mp4", begins, ends) }, Modifier.fillMaxSize())

/** The film, the shade under it and whose work it is. The page stays, but steps back: words under the wings would be hard to look at. */
@Composable
private fun DanceScene(who: List<String>, touched: () -> Unit, film: @Composable () -> Unit) {
    val colors = LocalPalette.current
    Column(
        Modifier.fillMaxSize().background(colors.background.copy(alpha = 0.82f))
            // With the first touch, not when the finger goes; and nothing under the film gets it.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume(); touched() } },
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Column(Modifier.weight(1f, fill = false).widthIn(max = 460.dp).aspectRatio(0.8f)) { film() }
        if (who.isNotEmpty()) {
            // The names are words of the computer: nothing hidden in them comes onto the screen or into the reader's voice.
            val line = if (who.size == 1) stringResource(R.string.has_finished, TalkText.seen(who[0])) else stringResource(R.string.agents_have_finished, who.size)
            val shape = RoundedCornerShape(24.dp)
            Text(line, Modifier.padding(horizontal = 24.dp).background(colors.cellFill, shape).border(1.dp, colors.cellStroke.copy(alpha = 0.6f), shape).padding(18.dp, 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = if (hasLargeLetters()) 7 else 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
