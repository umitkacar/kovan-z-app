package io.github.umitkacar.kovanz.talk

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NoForeignWindows
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.allowsOnlyInSight
import io.github.umitkacar.kovanz.changes.LookAlikeNotes
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Role as Kind
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.joy.Outcome
import io.github.umitkacar.kovanz.joy.Tells
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.seesTheSightFree
import io.github.umitkacar.kovanz.talk.Answering.Phase
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * What an agent asks, whole, and the answers she offers (QuestionCard of the iPhone app). A person allows only what can be
 * read here: a command is never cut and never leads out to the side. Every word of hers is cleaned here and nowhere else.
 */
@Composable
fun QuestionCard(question: Question, answering: Answering, modifier: Modifier = Modifier, openTerminal: (() -> Unit)? = null, answer: (Question.Choice) -> Unit) {
    // Another question is another card: a finger that is down on the old one lets go, and an open window of hers closes.
    key(question.hash, answering.agent) {
        Tells(answering.phase, answering) { _, now -> Outcome.of(now) }
        val colors = LocalPalette.current
        val shape = RoundedCornerShape(22.dp)
        // The buttons begin to count a moment after the question has come into sight: also when what lay over it has gone.
        val isUnder = LocalIsUnder.current
        var isSettled by remember { mutableStateOf(false) }
        LaunchedEffect(isUnder) { isSettled = false; if (!isUnder) { delay(Answering.SETTLING_MS); isSettled = true } }
        // Another app's window lay over ours when the person touched a button that allows. The next touch without one takes the word away.
        val isCovered = remember { mutableStateOf(false) }
        Column(
            modifier.testTag("card").seesTheSightFree { isCovered.value = false }.fillMaxWidth().background(colors.cellFill, shape).background(colors.coral.copy(alpha = 0.04f), shape)
                .border(1.5.dp, colors.coral.copy(alpha = 0.75f), shape).padding(16.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(if (question.isPlainPermission) R.string.asks_for_permission else R.string.asks_you), color = colors.coral, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(titleOf(question), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp)
            }
            question.command?.takeIf { it.isNotEmpty() }?.let { Command(TalkText.clean(it), question.lookAlikes.known.map { one -> one.written }) }
            // Named where the command stands, before her own words and before the buttons.
            if (!question.lookAlikes.isEmpty) LookAlikeNotes(question.lookAlikes, colors.honey)
            // Hers, and she can write it over any command: under what will run, and smaller.
            question.detail?.takeIf { it.isNotEmpty() }?.let { Small(stringResource(R.string.in_her_words, TalkText.clean(it))) }
            when (val phase = answering.phase) {
                Phase.Ready -> if (question.isAnswerable) Choices(question, isSettled, isCovered, openTerminal, answer) else {
                    Word(stringResource(R.string.only_in_the_terminal), R.drawable.ic_info)
                    Terminal(R.string.answer_in_the_terminal, openTerminal)
                }
                is Phase.Sending -> Word(stringResource(R.string.sending_your_answer), null)
                is Phase.Sent -> Word(doneWith(question.choices.firstOrNull { it.n == phase.n }), R.drawable.ic_check, colors.leaf)
                is Phase.Failed -> {
                    Word(stringResource(sentence(phase.why)), R.drawable.ic_info)
                    if (phase.why.canGoAgain) Choices(question, isSettled, isCovered, openTerminal, answer)
                    else Terminal(if (phase.why == AnswerResult.NOT_POSSIBLE) R.string.answer_in_the_terminal else R.string.open_the_terminal, openTerminal)
                }
                Phase.Unsure -> {
                    Word(stringResource(R.string.answer_not_certain), R.drawable.ic_info, colors.coral)
                    Terminal(R.string.open_the_terminal, openTerminal)
                }
            }
        }
    }
}

/**
 * The few questions that the computer itself writes, in the person's language. An agent's own words stay as she wrote them.
 * The computer writes them in English, letter for letter as the app's own English texts.
 */
@Composable
internal fun titleOf(question: Question): String {
    val title = TalkText.clean(question.title)
    val phone = LocalContext.current
    val settings = LocalConfiguration.current
    // Her tool keeps its name in every language.
    val tool = Regex("Use ([^ ]+)\\?").matchEntire(title)?.groupValues?.get(1)
    if (tool != null) return stringResource(R.string.use_this_tool, tool)
    val own = remember(phone, settings, title) {
        val english = phone.createConfigurationContext(Configuration(settings).apply { setLocale(Locale.ENGLISH) })
        questionsOfTheComputer.firstOrNull { english.getString(it) == title }
    }
    return if (own == null) title else stringResource(own)
}

private val questionsOfTheComputer = listOf(R.string.run_this_command, R.string.write_this_file, R.string.change_this_file, R.string.go_on_with_this_plan, R.string.she_asks_you_something)

@Composable
private fun Choices(question: Question, isSettled: Boolean, covered: MutableState<Boolean>, openTerminal: (() -> Unit)?, answer: (Question.Choice) -> Unit) {
    val colors = LocalPalette.current
    val isReadable = question.canBeAllowed
    var asksForGood by remember { mutableStateOf<Question.Choice?>(null) }
    var isCovered by covered
    val inSight = Modifier.allowsOnlyInSight { isCovered = true }
    NoForeignWindows()
    val allow = question.choices.firstOrNull { it.role == Kind.ALLOW }
    val deny = question.choices.firstOrNull { it.role == Kind.DENY }
    val always = question.choices.firstOrNull { it.role == Kind.ALWAYS }
    if (question.isPlainPermission && allow != null && deny != null) {
        @Composable fun Yes(modifier: Modifier) { if (isReadable) Big(stringResource(R.string.allow), "allow", modifier.then(inSight), isSettled, isHoney = true) { answer(allow) } }
        @Composable fun No(modifier: Modifier) = Big(stringResource(R.string.deny), "deny", modifier, isSettled) { answer(deny) }
        @Composable fun There(modifier: Modifier = Modifier) {
            if (openTerminal == null) return
            val words = stringResource(R.string.answer_in_the_terminal)
            Box(modifier.testTag("there").button(false, isSettled, openTerminal).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_terminal), null, Modifier.size(20.dp), colors.textPrimary)
            }
        }
        // One below the other, the lower one can lie under the edge of the glass: whoever sees one button sees the harmless one.
        if (hasLargeLetters()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { No(Modifier.fillMaxWidth()); Yes(Modifier.fillMaxWidth()); There(Modifier.fillMaxWidth()) }
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Yes(Modifier.weight(1f)); No(Modifier.weight(1f)); There() }
        if (always != null && isReadable) {
            Box(Modifier.testTag("always").then(inSight).fillMaxWidth().alpha(if (isSettled) 1f else 0.45f).clickable(isSettled, role = Role.Button) { asksForGood = always }.heightIn(48.dp), contentAlignment = Alignment.Center) {
                Text(TalkText.clean(always.label), color = colors.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
        }
    } else {
        // The computer writes its own word for a no: the person reads it in the own language. Two of them keep their words.
        val isOnlyNo = question.choices.count { it.role == Kind.DENY } == 1
        for (choice in question.open) Big(if (choice.role == Kind.DENY && isOnlyNo) stringResource(R.string.deny) else TalkText.clean(choice.label), "choice", if (choice.role == Kind.DENY) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().then(inSight), isSettled, isAtStart = true) {
            if (choice.asksOnceMore) asksForGood = choice else answer(choice)
        }
        Terminal(R.string.answer_in_the_terminal, openTerminal)
    }
    asksForGood?.let { choice ->
        AlertDialog(
            onDismissRequest = { asksForGood = null },
            modifier = Modifier.seesTheSightFree { isCovered = false },
            confirmButton = { Plain(stringResource(R.string.allow_from_now_on), inSight) { asksForGood = null; answer(choice) } },
            dismissButton = { Plain(stringResource(R.string.cancel)) { asksForGood = null } },
            title = { Text(TalkText.clean(choice.label), fontSize = 20.sp) }, text = {
                NoForeignWindows()
                QuestionText {
                    Text(stringResource(R.string.she_will_not_ask_again), fontSize = 15.sp)
                    if (isCovered) Covered()
                }
            },
            containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
        )
    }
    if (isCovered && asksForGood == null) Covered()
    if (!isReadable) Note(stringResource(if (question.isCut) R.string.command_is_longer else R.string.question_hides_something), R.drawable.ic_hidden, colors.coral, FontWeight.SemiBold)
    Note(stringResource(R.string.only_to_this_question), R.drawable.ic_lock, colors.textSecondary, FontWeight.Normal)
}

/**
 * A command as it will run: every sign of it, broken into lines instead of leading out of sight. [marked]: words that are not what
 * they seem. They stand out in the command itself.
 */
@Composable
private fun Command(text: String, marked: List<String>) = Row(
    Modifier.testTag("command").fillMaxWidth().background(Color(0xFF0E0B07), RoundedCornerShape(14.dp)).border(1.dp, LocalPalette.current.cellStroke.copy(alpha = 0.5f), RoundedCornerShape(14.dp)).padding(14.dp, 12.dp),
    Arrangement.spacedBy(8.dp),
) {
    Prompt()
    Text(remember(text, marked) { withMarks(text, marked) }, Modifier.weight(1f), Color(0xFFF5EBD6), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
}

private fun withMarks(text: String, marked: List<String>): AnnotatedString = buildAnnotatedString {
    append(text)
    for (word in marked) if (word.isNotEmpty()) {
        var at = text.indexOf(word)
        while (at >= 0) {
            addStyle(SpanStyle(Color(0xFF0E0B07), background = Color(0xFFFFC247)), at, at + word.length)
            at = text.indexOf(word, at + word.length)
        }
    }
}

@Composable
private fun Word(words: String, @DrawableRes icon: Int?, color: Color = LocalPalette.current.textSecondary) = Row(
    Modifier.testTag("word").heightIn(44.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp), color)
    else CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics {}, LocalPalette.current.accent, 2.dp)
    Text(words, color = LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Small(words: String) = Text(words, color = LocalPalette.current.textSecondary, fontSize = 13.sp)

@Composable
private fun Note(words: String, @DrawableRes icon: Int, color: Color, weight: FontWeight) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(painterResource(icon), null, Modifier.size(16.dp), color)
    Text(words, color = color, fontSize = 13.sp, fontWeight = weight)
}

@Composable
internal fun Covered() = Box(Modifier.testTag("covered").semantics { liveRegion = LiveRegionMode.Polite }) {
    Note(stringResource(R.string.another_app_draws_over), R.drawable.ic_hidden, LocalPalette.current.coral, FontWeight.SemiBold)
}

/** To answer there, or only to look when nothing waits for an answer any more. Without a terminal there is no button to it. */
@Composable
private fun Terminal(words: Int, open: (() -> Unit)?) { if (open != null) Big(stringResource(words), "terminal", Modifier.fillMaxWidth(), isOn = true, act = open) }

@Composable
private fun Plain(words: String, modifier: Modifier = Modifier, act: () -> Unit) = Box(modifier.clickable(role = Role.Button, onClick = act).heightIn(48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
    Text(words, color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Big(words: String, tag: String, modifier: Modifier, isOn: Boolean, isHoney: Boolean = false, isAtStart: Boolean = false, act: () -> Unit) =
    Box(modifier.testTag(tag).button(isHoney, isOn, act), contentAlignment = if (isAtStart) Alignment.CenterStart else Alignment.Center) {
        Text(words, color = if (isHoney) Color(0xFF291A08) else LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }

@Composable
private fun Modifier.button(isHoney: Boolean, isOn: Boolean, act: () -> Unit): Modifier {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    val ground = if (isHoney) Brush.verticalGradient(listOf(if (colors.isNight) Color(0xFFFFC052) else Color(0xFFE2A53B), colors.accent)) else SolidColor(colors.cellLight)
    return alpha(if (isOn) 1f else 0.45f).clip(shape).background(ground, shape).then(if (isHoney) Modifier else Modifier.border(1.dp, colors.cellStroke, shape))
        .clickable(isOn, role = Role.Button, onClick = touched(act)).heightIn(54.dp).padding(16.dp, 12.dp)
}

@Composable
private fun doneWith(choice: Question.Choice?): String = when (choice?.role) {
    Kind.ALLOW, Kind.ALWAYS -> stringResource(R.string.allowed)
    Kind.DENY -> stringResource(R.string.denied)
    Kind.OTHER -> TalkText.clean(choice.label)
    null -> stringResource(R.string.sent)
}

private fun sentence(why: AnswerResult): Int = when (why) {
    AnswerResult.ANSWERED_THERE -> R.string.already_answered
    AnswerResult.QUESTION_CHANGED, AnswerResult.CHANGED -> R.string.question_has_changed
    AnswerResult.AGENT_ENDED -> R.string.she_has_ended
    AnswerResult.CLOCK -> R.string.clocks_too_far_apart
    AnswerResult.LATE -> R.string.too_late_to_send
    else -> R.string.only_in_the_terminal
}
