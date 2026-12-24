package io.github.umitkacar.kovanz.talk

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.talk.Stopping.Phase

/** Only for the turn that stands here, and only once. [stop] is null while it is not certain which program would hear the key. */
@Composable
internal fun StopButton(stopping: Stopping, stop: (() -> Unit)?) {
    val colors = LocalPalette.current
    if (stopping.phase == Phase.Sending) {
        val words = stringResource(R.string.stopping)
        Box(Modifier.testTag("stopping").size(48.dp).semantics { contentDescription = words; liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(22.dp), colors.accent, 2.5.dp)
        }
    } else if (stop != null && stopping.isPossible) {
        val hint = stringResource(R.string.stop_hint)
        Box(Modifier.testTag("stop").clip(CircleShape).clickable(role = Role.Button, onClick = stop).semantics { onClick(hint, null) }.heightIn(48.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.background(colors.cellLight, CircleShape).border(1.dp, colors.cellStroke, CircleShape).heightIn(34.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_stop), null, Modifier.size(14.dp), colors.textPrimary)
                Text(stringResource(R.string.stop), color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** What became of the wish, where the talk itself does not show it. Over, or a question: she and her question show that. */
@Composable
internal fun StopWords(stopping: Stopping, openTerminal: (() -> Unit)?) {
    val phase = stopping.phase
    val view = LocalView.current
    var last by remember(stopping) { mutableStateOf(phase) }
    LaunchedEffect(phase) {
        if (phase == last) return@LaunchedEffect
        last = phase
        val isNew = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        if (phase == Phase.Stopped) view.performHapticFeedback(if (isNew) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK)
        if (phase == Phase.Unsure || phase == Phase.GoesOn || phase == Phase.Failed(StopResult.LATE)) view.performHapticFeedback(if (isNew) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
    }
    val (words, leadsAway) = when (phase) {
        Phase.Unsure -> R.string.stop_is_uncertain to true
        Phase.Failed(StopResult.NOT_POSSIBLE) -> R.string.stop_only_there to true
        Phase.GoesOn -> R.string.she_works_on to true
        Phase.Failed(StopResult.LATE) -> R.string.too_late_to_press to false
        Phase.Failed(StopResult.CLOCK) -> R.string.clocks_too_far_apart to false
        Phase.Failed(StopResult.NOT_SENT) -> R.string.stop_not_sent to false
        else -> return
    }
    Column(Modifier.padding(start = 49.dp)) {
        Text(stringResource(words), Modifier.testTag("stopword").semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.honey, fontSize = 13.sp)
        if (leadsAway && openTerminal != null) Act(R.string.open_the_terminal, openTerminal)
    }
}
