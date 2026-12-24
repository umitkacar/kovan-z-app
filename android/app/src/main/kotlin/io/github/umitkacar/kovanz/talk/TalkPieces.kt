package io.github.umitkacar.kovanz.talk

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OpensAddress
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.contract.WebAddress
import io.github.umitkacar.kovanz.contract.Work
import kotlinx.coroutines.delay

/** What an agent wrote: words to read, code that keeps its columns. No bubble, so that a long answer gets the whole width (TalkBlocks of the iPhone app). */
@Composable
internal fun HerWords(text: String) {
    val colors = LocalPalette.current
    val blocks = remember(text) { TalkText.blocks(text) }
    var asked by remember { mutableStateOf<WebAddress?>(null) }
    val ask: (WebAddress) -> Unit = remember { { asked = it } }
    asked?.let { OpensAddress(it) { asked = null } }
    SelectionContainer {
        Column(Modifier.testTag("hers").fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (block in blocks) when (block) {
                is TalkText.Block.Paragraph -> Words(block.text, ask)
                is TalkText.Block.Heading -> Words(block.text, ask, Modifier.padding(top = 4.dp).semantics { heading() }, weight = FontWeight.SemiBold)
                is TalkText.Block.Item -> Row(Modifier.padding(start = 16.dp * block.level).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
                    Text(block.mark, color = colors.honey, fontSize = 17.sp, lineHeight = 25.sp)
                    Words(block.text, ask)
                }
                is TalkText.Block.Quote -> Words(block.text, ask, Modifier.drawBehind { drawRoundRect(colors.cellStroke, size = Size(3.dp.toPx(), size.height), cornerRadius = CornerRadius(1.5.dp.toPx())) }.padding(start = 12.dp), colors.textSecondary)
                is TalkText.Block.Code -> CodeCard(block.text)
                TalkText.Block.Line -> Box(Modifier.fillMaxWidth().height(1.dp).background(colors.cellStroke.copy(alpha = 0.5f)))
            }
        }
    }
}

@Composable
private fun Words(text: String, ask: (WebAddress) -> Unit, modifier: Modifier = Modifier, color: Color = LocalPalette.current.textPrimary, weight: FontWeight? = null) {
    val ground = LocalPalette.current.cellFill
    val honey = LocalPalette.current.honey
    Text(remember(text, ground, honey, ask) { styled(text, ground, honey, ask) }, modifier, color, fontSize = 17.sp, fontWeight = weight, lineHeight = 25.sp)
}

/** Code inside a sentence stands on a cell, so that a file name reads as one thing. A tap on an address asks; nothing in her words leads anywhere else. */
private fun styled(text: String, ground: Color, honey: Color, ask: (WebAddress) -> Unit): AnnotatedString = buildAnnotatedString {
    for (span in TalkText.inline(text)) withStyle(SpanStyle(
        fontWeight = if (span.bold) FontWeight.Bold else null, fontStyle = if (span.italic) FontStyle.Italic else null,
        fontFamily = if (span.code) FontFamily.Monospace else null, fontSize = if (span.code) 16.sp else 17.sp, background = if (span.code) ground else Color.Unspecified,
    )) { append(span.text) }
    val look = TextLinkStyles(SpanStyle(color = honey, textDecoration = TextDecoration.Underline))
    for (found in WebAddress.all(toAnnotatedString().text)) addLink(LinkAnnotation.Clickable("address", look) { ask(found.address) }, found.range.first, found.range.last + 1)
}

/** Before a command, as in the terminal. It is no part of it, so it is not read out. */
@Composable
internal fun Prompt() = Text("$", Modifier.clearAndSetSemantics { testTag = "prompt" }, Color(0xFFFFC247), fontSize = 13.sp, fontFamily = FontFamily.Monospace)

/** Code on dark ink by day and by night, as in the terminal. It scrolls sideways and never wraps. */
@Composable
internal fun CodeCard(text: String, isCommand: Boolean = false) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.testTag("code").fillMaxWidth().background(Color(0xFF0E0B07), shape).border(1.dp, LocalPalette.current.cellStroke.copy(alpha = 0.5f), shape).horizontalScroll(rememberScrollState())) {
        Row(Modifier.padding(14.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
            if (isCommand) Prompt()
            Text(text, color = Color(0xFFF5EBD6), fontSize = 13.sp, fontFamily = FontFamily.Monospace, softWrap = false)
        }
    }
}

/** What I wrote, in honey, at the right. */
@Composable
internal fun MyWords(text: String) = Box(Modifier.fillMaxWidth().padding(start = 56.dp), contentAlignment = Alignment.CenterEnd) {
    SelectionContainer {
        Text(remember(text) { TalkText.clean(text) }, Modifier.testTag("mine")
            .background(Brush.verticalGradient(listOf(Color(0xFFF5A624), Color(0xFFDE8F14))), RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)).padding(16.dp, 12.dp),
            Color(0xFF291A08), fontSize = 17.sp, lineHeight = 25.sp)
    }
}

/** Her work in one line; a tap opens the steps. */
@Composable
internal fun WorkLine(work: Work) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    var open by rememberSaveable { mutableStateOf(false) }
    val hint = stringResource(if (open) R.string.hides_the_steps else R.string.shows_the_steps)
    Column(Modifier.fillMaxWidth().background(colors.cellFill, shape).border(1.dp, colors.cellStroke.copy(alpha = 0.6f), shape)) {
        Row(
            Modifier.testTag("work").fillMaxWidth().then(if (work.steps.isEmpty()) Modifier else Modifier.clickable(onClickLabel = hint, role = Role.Button) { open = !open }).heightIn(48.dp).padding(16.dp, 10.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            val (sign, color) = if (work.failed > 0) R.drawable.ic_failed to colors.danger else if (work.refused > 0) R.drawable.ic_denied to colors.textSecondary else R.drawable.ic_check to colors.leaf
            Icon(painterResource(sign), null, Modifier.size(18.dp), color)
            Text(work.summary, Modifier.weight(1f), colors.textPrimary, fontSize = 15.sp)
            if (work.steps.isNotEmpty()) Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(14.dp).rotate(if (open) 90f else 0f), colors.textSecondary)
        }
        if (open) Column(Modifier.padding(start = 46.dp, end = 16.dp, bottom = 14.dp), Arrangement.spacedBy(8.dp)) {
            for (step in work.steps) Row(Modifier.testTag("step").semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
                if (step.isRefused) Icon(painterResource(R.drawable.ic_denied), stringResource(R.string.step_denied), Modifier.size(16.dp), colors.textSecondary)
                Text(cleanLine(step.tool), color = if (step.isRefused) colors.textSecondary else if (step.ok == false) colors.danger else colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                Text(cleanLine(step.title), color = colors.textSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** For example: 12 files read · 2 edited */
internal val Work.summary: String
    @Composable @ReadOnlyComposable get() = listOfNotNull(
        if (read > 0) pluralStringResource(R.plurals.files_read, read, read) else null,
        if (edited > 0) stringResource(R.string.files_edited, edited) else null,
        if (ran > 0) pluralStringResource(R.plurals.commands_run, ran, ran) else null,
        if (other > 0) pluralStringResource(R.plurals.other_steps, other, other) else null,
        if (failed > 0) stringResource(R.string.steps_failed, failed) else null,
        if (refused > 0) stringResource(R.string.steps_denied, refused) else null,
    ).ifEmpty { listOf(stringResource(R.string.at_work)) }.joinToString(" · ")

/** Copies her words without the signs that nobody sees: they may end up in a terminal. */
@Composable
internal fun CopyButton(text: String) {
    val colors = LocalPalette.current
    val phone = LocalContext.current
    var isCopied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(isCopied) { if (isCopied) { delay(2000); isCopied = false } }
    val words = stringResource(if (isCopied) R.string.copied else R.string.copy)
    Row(
        Modifier.testTag("copy").clickable(role = Role.Button) {
            phone.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(words, TalkText.clean(text)))
            isCopied = true
        }.heightIn(48.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(if (isCopied) R.drawable.ic_check else R.drawable.ic_copy), null, Modifier.size(16.dp), colors.honey)
        Text(words, color = colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Everything below this line is new to me. */
@Composable
internal fun UnreadMark() {
    val colors = LocalPalette.current
    val words = stringResource(R.string.new_from_here)
    Row(Modifier.testTag("unread").fillMaxWidth().clearAndSetSemantics { heading(); text = AnnotatedString(words) }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val line = Modifier.weight(1f).height(1.dp).background(colors.accent.copy(alpha = 0.5f))
        Box(line)
        Text(stringResource(R.string.new_items), color = colors.honey, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Box(line)
    }
}
