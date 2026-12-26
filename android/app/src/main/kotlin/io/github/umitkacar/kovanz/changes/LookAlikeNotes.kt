package io.github.umitkacar.kovanz.changes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.LookAlike
import io.github.umitkacar.kovanz.contract.LookAlikes

/** Says in words which word is not what it seems (LookAlikeNotes of the iPhone app). It forbids nothing: nobody can tell from here what was meant. */
@Composable
internal fun LookAlikeNotes(look: LookAlikes, color: Color, modifier: Modifier = Modifier) = Column(modifier.testTag("alike").semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp)) {
    for (one in warningsOf(look)) Warning(one, color)
}

@Composable
internal fun warningsOf(look: LookAlikes): List<String> = look.known.map { one ->
    // Both spellings look the same on the glass, so the letters themselves are named, each apart.
    val apart = one.letters.codePoints().toArray().joinToString(" ") { String(Character.toChars(it)) }
    stringResource(if (one.script == LookAlike.Script.OTHER) R.string.signs_that_look_alike else R.string.letters_of_another_alphabet, one.reads, apart)
} + if (look.hasUnreadable) listOf(stringResource(R.string.a_word_reads_as_something_else)) else emptyList()

@Composable
private fun Warning(words: String, color: Color) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(painterResource(R.drawable.ic_failed), null, Modifier.size(18.dp), color)
    Text(words, color = color, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
}
