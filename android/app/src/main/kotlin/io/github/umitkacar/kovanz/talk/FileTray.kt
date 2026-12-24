package io.github.umitkacar.kovanz.talk

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.TalkText.seen
import io.github.umitkacar.kovanz.talk.TalkRoom.Attachment

/** What goes along with my next words, above the field (FileTray of the iPhone app): each file by its name, and whether the computer has it. */
@Composable
fun FileTray(files: List<Attachment>, limits: FileLimits?, canRetry: (Attachment) -> Boolean, retry: (Attachment) -> Unit, remove: (Attachment) -> Unit, modifier: Modifier = Modifier) {
    if (files.isEmpty()) return
    val colors = LocalPalette.current
    Column(modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 6.dp), Arrangement.spacedBy(2.dp)) {
        for (file in files) Row(Modifier.testTag("file").fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            // The name comes from the document, whoever wrote it.
            val name = seen(file.name)
            val failed = file.state as? Attachment.State.Failed
            FileSign(file.kind)
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(1.dp)) {
                Text(name, color = colors.textPrimary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(words(file, limits), color = if (failed != null) colors.danger else colors.textSecondary, fontSize = 13.sp)
            }
            if (file.state == Attachment.State.Going) CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics {}, colors.accent, 2.dp)
            if (failed != null && canRetry(file)) Press(R.drawable.ic_again, stringResource(R.string.file_send_again, name)) { retry(file) }
            Press(R.drawable.ic_clear, stringResource(R.string.file_remove, name)) { remove(file) }
        }
        if (files.any { it.kind != FileKind.JPEG && it.kind != FileKind.PNG }) Text(stringResource(R.string.file_the_agent_reads_it), Modifier.padding(bottom = 4.dp), colors.textSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun Press(sign: Int, words: String, run: () -> Unit) = Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = run).semantics { contentDescription = words }, Alignment.Center) {
    Icon(painterResource(sign), null, Modifier.size(18.dp), LocalPalette.current.textSecondary)
}

@Composable
private fun FileSign(kind: FileKind) {
    val (sign, words) = when (kind) {
        FileKind.JPEG, FileKind.PNG -> R.drawable.ic_photo to R.string.file_photo
        FileKind.PDF -> R.drawable.ic_file to R.string.file_pdf
        FileKind.TEXT -> R.drawable.ic_file to R.string.file_text
        FileKind.GONE, FileKind.OTHER -> R.drawable.ic_file to R.string.file_any
    }
    Icon(painterResource(sign), stringResource(words), Modifier.size(24.dp), LocalPalette.current.honey)
}

@Composable
private fun words(file: Attachment, limits: FileLimits?): String = when (val state = file.state) {
    Attachment.State.Going -> stringResource(R.string.file_on_its_way)
    Attachment.State.There -> stringResource(R.string.file_on_the_computer)
    is Attachment.State.Failed -> when (state.why) {
        PutResult.TooLong -> limits?.largest?.get(file.kind)?.let { stringResource(R.string.file_too_large_at_most, Formatter.formatShortFileSize(LocalContext.current, it)) } ?: stringResource(R.string.file_too_large)
        PutResult.WrongKind -> stringResource(R.string.file_wrong_kind)
        PutResult.NoRoom -> stringResource(R.string.file_no_room)
        PutResult.Clock -> stringResource(R.string.file_clocks)
        PutResult.Busy -> stringResource(R.string.file_busy)
        PutResult.NoAnswer, PutResult.There -> stringResource(R.string.file_not_whole)
        PutResult.HasPlace -> stringResource(R.string.file_has_place)
        PutResult.NotAllowed -> stringResource(R.string.file_not_taken)
    }
}
