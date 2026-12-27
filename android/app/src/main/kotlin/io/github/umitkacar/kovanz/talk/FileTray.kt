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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NameOfAFile
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.TalkText.seen
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment

/** What goes along with my next words (FileTray of the iPhone app): each file by its name, and whether the computer has it. [isOn]: it can be changed now. */
@Composable
fun FileTray(files: List<Attachment>, limits: FileLimits?, canRetry: (Attachment) -> Boolean, retry: (Attachment) -> Unit, remove: (Attachment) -> Unit, modifier: Modifier = Modifier.padding(start = 18.dp, end = 8.dp, top = 6.dp), isOn: Boolean = true) {
    if (files.isEmpty()) return
    val colors = LocalPalette.current
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        for (file in files) Row(Modifier.testTag("file").fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            // The name comes from the document, whoever wrote it. The app that has it says it a moment later.
            val name = seen(file.name).ifEmpty { stringResource(R.string.file_any) }
            val isMissing = file.state is Attachment.State.Failed || file.state == Attachment.State.Lost
            FileSign(file.kind)
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(1.dp)) {
                // As many as on the iPhone. What it is about stands below, and in a talk there is little room.
                NameOfAFile(name, color = colors.textPrimary, fontSize = 15.sp, large = 3)
                Text(words(file, limits), color = if (isMissing) colors.danger else colors.textSecondary, fontSize = 13.sp)
            }
            if (file.state == Attachment.State.Going || file.state == Attachment.State.Coming) CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics {}, colors.honey, 2.dp)
            if (isMissing && canRetry(file)) Press(R.drawable.ic_again, stringResource(R.string.file_send_again, name), isOn) { retry(file) }
            Press(R.drawable.ic_clear, stringResource(R.string.file_remove, name), isOn) { remove(file) }
        }
        if (files.any { it.kind != FileKind.JPEG && it.kind != FileKind.PNG && it.state != Attachment.State.Coming }) Text(stringResource(R.string.file_the_agent_reads_it), Modifier.padding(bottom = 4.dp), colors.textSecondary, fontSize = 13.sp)
    }
}

/** Why some of those that were chosen do not go: so many, and so many can go at once. */
@Composable
internal fun leftOutWords(leftOut: Pair<Int, Int>): String = leftOut.let { (count, most) ->
    if (most == 0) pluralStringResource(R.plurals.files_not_taken_yet, count, count) else pluralStringResource(R.plurals.files_left_out, count, count, most)
}

@Composable
private fun Press(sign: Int, words: String, isOn: Boolean, run: () -> Unit) = Box(Modifier.size(48.dp).clickable(isOn, role = Role.Button, onClick = run).semantics { contentDescription = words }, Alignment.Center) {
    Icon(painterResource(sign), null, Modifier.size(18.dp), LocalPalette.current.textSecondary)
}

@Composable
internal fun FileSign(kind: FileKind) {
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
    Attachment.State.Coming -> stringResource(R.string.file_the_phone_reads_it)
    Attachment.State.Going -> stringResource(R.string.file_on_its_way)
    Attachment.State.There -> stringResource(R.string.file_on_the_computer)
    Attachment.State.Lost -> stringResource(R.string.remove_it_and_add_it_again)
    is Attachment.State.Failed -> when (state.why) {
        PutResult.TooLong -> limits?.largest?.get(file.kind)?.let { stringResource(R.string.file_too_large_at_most, Formatter.formatShortFileSize(LocalContext.current, it)) } ?: stringResource(R.string.file_too_large)
        PutResult.WrongKind -> stringResource(R.string.file_wrong_kind)
        PutResult.NoRoom -> stringResource(R.string.file_no_room)
        PutResult.Clock -> stringResource(R.string.file_clocks)
        PutResult.Busy -> stringResource(R.string.file_busy)
        PutResult.NoAnswer, PutResult.There -> stringResource(R.string.file_not_certain)
        PutResult.HasPlace -> stringResource(R.string.file_has_place)
        PutResult.NotAllowed -> stringResource(R.string.file_not_taken)
    }
}
