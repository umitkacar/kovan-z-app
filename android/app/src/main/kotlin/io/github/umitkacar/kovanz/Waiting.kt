package io.github.umitkacar.kovanz

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A turning wheel in the place of what is not there yet, and [words] beside it: what is being waited for, for the eye and for the ear. */
@Composable
internal fun Waiting(words: String, modifier: Modifier = Modifier, wheel: Color = LocalPalette.current.honey, letters: Color = LocalPalette.current.textSecondary) = Row(
    modifier.fillMaxWidth().heightIn(52.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    CircularProgressIndicator(Modifier.size(24.dp).clearAndSetSemantics {}, wheel, 2.dp)
    Text(words, Modifier.weight(1f, fill = false), letters, fontSize = 15.sp)
}
