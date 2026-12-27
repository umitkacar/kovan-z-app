package io.github.umitkacar.kovanz.talk

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.FOUND_MS
import io.github.umitkacar.kovanz.HEARD_MS
import io.github.umitkacar.kovanz.LOOKS_MS
import io.github.umitkacar.kovanz.LeadsTheEarOn
import io.github.umitkacar.kovanz.LocalCoveredFrom
import io.github.umitkacar.kovanz.LocalHiveBeside
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.LocalQuestionsHead
import io.github.umitkacar.kovanz.NoForeignWindows
import io.github.umitkacar.kovanz.NotAllowed
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.allowsOnlyInSight
import io.github.umitkacar.kovanz.changes.LookAlikeNotes
import io.github.umitkacar.kovanz.changes.warningsOf
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Role as Kind
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.frameStandsOn
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.joy.Outcome
import io.github.umitkacar.kovanz.joy.Tells
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.link.ComputerOnTheCard
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.link.LARGE_BUTTON
import io.github.umitkacar.kovanz.link.computerWithoutALine
import io.github.umitkacar.kovanz.link.sentence
import io.github.umitkacar.kovanz.link.withCode
import io.github.umitkacar.kovanz.seesTheSightFree
import io.github.umitkacar.kovanz.talk.Answering.Phase
import io.github.umitkacar.kovanz.terminal.isReadAloud
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * What an agent asks, whole, and the answers she offers (QuestionCard of the iPhone app). A person allows only what can be
 * read here: a command is never cut and never leads out to the side. Every word of hers is cleaned here and nowhere else.
 */
@Composable
fun QuestionCard(question: Question, answering: Answering, modifier: Modifier = Modifier, openTerminal: (() -> Unit)? = null, answer: (Question.Choice) -> Unit) {
    val room = remember { EarsRoom() }
    val own = remember { EarsPlace() }
    val head = LocalQuestionsHead.current ?: own
    LeadsTheEarOn(question.hash to answering.agent, room, head, isInAList = true)
    // Another question is another card: a finger that is down on the old one lets go, and an open window of hers closes.
    key(question.hash, answering.agent) {
        Tells(answering.phase, answering) { _, now -> Outcome.of(now) }
        val colors = LocalPalette.current
        val shape = RoundedCornerShape(22.dp)
        // The buttons begin to count a moment after the question has come into sight: also when what lay over it has gone. A menu or a dialog is a window of its own and takes the focus of this one.
        val isUnder = LocalIsUnder.current || !LocalWindowInfo.current.isWindowFocused
        // The same when the hive beside her goes or comes: every line and every button stands elsewhere then.
        // And when choices come back after an answer that did not go, or others come to the same question: the finger may still be on its way.
        val isSettled = hasStoodAMoment(listOf(isUnder, LocalHiveBeside.current?.isThere, answering.phase, question.open)) && !isUnder
        // A yes counts when the first line of what it allows, the first one with a word, has stood on the glass for a moment without a break, however the page was moved. A line that only passes was not seen, and another question begins unseen.
        var isBeginningThere by remember { mutableStateOf(false) }
        val covered = LocalCoveredFrom.current
        val beginning = remember(covered) { Beginning(covered) { isBeginningThere = it } }
        // Whoever hears the screen has not seen it, whatever stands on the glass, and the other way round.
        val isAloud = isReadAloud()
        var hasBegun by remember(isAloud) { mutableStateOf(false) }
        var leads by remember { mutableIntStateOf(0) }
        // The last way there that has come to its end. What is being brought has not come to rest, and its moment begins after that.
        var led by remember { mutableIntStateOf(0) }
        val standsThere = isBeginningThere && beginning.isFree && !isUnder && led == leads
        // The last way behind which the focus came to the words. A yes waits for that as well.
        var told by remember { mutableIntStateOf(0) }
        val command = commandOf(question)?.takeIf { it.isNotEmpty() }
        // By ear a yes counts when the frame of the reader has stood on these words for that moment, wherever the page stands.
        val sound = remember { EarsRoom() }
        val frame = frameStandsOn(command?.let(TalkText::clean) ?: titleOf(question), sound, isAloud && !hasBegun && !isUnder)
        var hasAFrame by remember(isAloud) { mutableStateOf(false) }
        if (frame != null) hasAFrame = true
        // A way that was gone before the reader began was one for the eyes.
        val ledByEye = remember(isAloud) { leads }
        val isWithTheWords = when {
            !isAloud -> standsThere
            hasAFrame -> frame == true
            // A reader whose frame nobody can find shall not stand before a closed door: whoever was led to the words since then has them.
            else -> leads > ledByEye && standsThere
        }
        if (hasStoodAMoment(isAloud to isWithTheWords) && isWithTheWords && (told == leads || hasAFrame && isAloud)) hasBegun = true
        val toTheTitle = remember { BringIntoViewRequester() }
        val toTheCommand = remember { BringIntoViewRequester() }
        // On the way the focus is at a place that nobody hears: the next Enter is not for the button.
        val onTheWay = remember { FocusRequester() }
        var isOnTheWay by remember { mutableStateOf(false) }
        val ear = remember { FocusRequester() }
        var isHeard by remember { mutableStateOf(false) }
        LaunchedEffect(leads) {
            // A second touch ends the first way, and that one may say so late.
            val mine = leads
            if (mine == 0) return@LaunchedEffect
            try {
                onTheWay.requestFocus()
                toTheTitle.bringIntoView()
                // The places are told with the next frame.
                withFrameNanos { }
                if (command != null) beginning.around()?.let { toTheCommand.bringIntoView(it) }
            } finally { led = mine }
        }
        // Whoever has gone on to another place meanwhile, to a field for example, stays there.
        // A screen reader hears of the focus only from what Android has already found on the glass, and it looks ten times in a second.
        LaunchedEffect(standsThere) { if (standsThere && told < leads) { delay(FOUND_MS); if (isOnTheWay) ear.requestFocus(); told = leads } }
        // What the yes allows. Not [focusable]: that would move the page once more, to the upper edge of a long command.
        // By ear they are the command, so they say themselves what is not what it seems.
        val warnings = warningsOf(question.lookAlikes).joinToString(" ")
        val words = sound.watched.focusRequester(ear).focusProperties { canFocus = leads > 0 }.onFocusChanged { isHeard = it.hasFocus }.focusTarget().semantics { focused = isHeard; if (warnings.isNotEmpty()) stateDescription = warnings }
        val onlyLeads = isSettled && !hasBegun && !isWithTheWords
        val yes = Consent(isSettled && hasBegun, if (onlyLeads) ({ leads += 1 }) else null, if (onlyLeads) stringResource(if (command == null) R.string.touch_show_the_question else R.string.touch_show_the_beginning) else null)
        // Why the button that allows did not take a touch or a key. The next touch without another app's window takes the word away.
        val held = remember { mutableStateOf<NotAllowed?>(null) }
        Column(
            modifier.testTag("card").then(room.watched).then(beginning.room).seesTheSightFree { held.value = null }.fillMaxWidth().background(colors.cellFill, shape).background(colors.coral.copy(alpha = 0.04f), shape)
                .border(1.5.dp, colors.coral.copy(alpha = 0.75f), shape).padding(16.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.bringIntoViewRequester(toTheTitle), Arrangement.spacedBy(4.dp)) {
                val computer = computerWithoutALine()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    if (computer != null) ComputerOnTheCard(computer, head)
                    Text(stringResource(if (question.isPlainPermission) R.string.asks_for_permission else R.string.asks_you), Modifier.focusRequester(onTheWay).focusProperties { canFocus = told < leads }.onFocusChanged { isOnTheWay = it.hasFocus }.focusTarget().leadsTheEar(head.takeIf { computer == null }), color = colors.coral, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                OwnLines(AnnotatedString(titleOf(question)), (if (command == null) beginning.seen.then(words) else Modifier).semantics { heading() }, TextStyle(colors.textPrimary, 20.sp, FontWeight.SemiBold, lineHeight = 25.sp)) { if (command == null) beginning.isLaidOut(it) }
            }
            command?.let {
                val marked = question.lookAlikes.known.map { one -> one.written }
                val place = Modifier.bringIntoViewRequester(toTheCommand).then(words)
                if (question.isWords) ToRead(TalkText.clean(it), marked, place.then(beginning.seen), beginning::isLaidOut) else Command(TalkText.clean(it), marked, beginning, place)
            }
            // Of a command it stands beside the buttons, for there it cannot be allowed.
            if (question.isWords && question.isCut) Small(stringResource(R.string.only_the_beginning))
            // Named where the command stands, before her own words and before the buttons.
            if (!question.lookAlikes.isEmpty) LookAlikeNotes(question.lookAlikes, colors.honey)
            // Hers, and she can write it over any command: under what will run, and smaller.
            question.detail?.takeIf { it.isNotEmpty() }?.let { Small(stringResource(R.string.in_her_words, TalkText.clean(it))) }
            // Whoever answers on another page is not led away here.
            var isMine by remember { mutableStateOf(false) }
            val answers: (Question.Choice) -> Unit = { isMine = true; answer(it) }
            val phase = answering.phase
            Column {
                val hasChoices = when (phase) { Phase.Ready -> question.isAnswerable; is Phase.Failed -> phase.why.canGoAgain; is Phase.Unsigned -> true; else -> false }
                Word(wordAbout(question, phase), isLast = phase is Phase.Sending || phase is Phase.Sent || !hasChoices && openTerminal == null, isLedTo = isMine, { isMine = false }, phase, letsGo = hasChoices) { answering.wasRead(phase) }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (phase) {
                        Phase.Ready -> if (hasChoices) Choices(question, isSettled, yes, held, openTerminal, answers) else Terminal(R.string.answer_in_the_terminal, openTerminal)
                        is Phase.Sending, is Phase.Sent -> {}
                        is Phase.Failed -> if (hasChoices) Choices(question, isSettled, yes, held, openTerminal, answers)
                            else Terminal(if (phase.why == AnswerResult.NOT_POSSIBLE) R.string.answer_in_the_terminal else R.string.open_the_terminal, openTerminal)
                        is Phase.Unsigned -> Choices(question, isSettled, yes, held, openTerminal, answers)
                        Phase.Unsure -> Terminal(R.string.open_the_terminal, openTerminal)
                    }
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
        val english = phone.inEnglish(settings)
        questionsOfTheComputer.firstOrNull { english.getString(it) == title }
    }
    return if (own == null) title else stringResource(own)
}

private fun Context.inEnglish(settings: Configuration) = createConfigurationContext(Configuration(settings).apply { setLocale(Locale.ENGLISH) })

/** The command as a person reads it: the few words of the computer among hers in their language, and everything else sign for sign. */
@Composable
internal fun commandOf(question: Question): String? {
    val phone = LocalContext.current
    val settings = LocalConfiguration.current
    val said = wordsOfTheComputer.values.associateWith { stringResource(it) }
    return remember(question, phone, settings, said) { question.commandWith({ phone.inEnglish(settings).getString(it) }) { said.getValue(it) } }
}

/**
 * She can write the same words, so they are the computer's only at the end of the line that it names. They have to be its own letter for
 * letter, as in the app's [english] texts: nothing of hers goes away under such a name. One that this app does not know stays as it came.
 */
internal fun Question.commandWith(english: (Int) -> String, said: (Int) -> String): String? {
    if (command == null || ownWords.isEmpty()) return command
    val lines = command.split('\n').toMutableList()
    for (one in ownWords) {
        val word = wordsOfTheComputer[one.code] ?: continue
        val line = lines.getOrNull(one.line) ?: continue
        if (one.text == english(word) && line.endsWith(one.text)) lines[one.line] = line.removeSuffix(one.text) + said(word)
    }
    return lines.joinToString("\n")
}

/** By the code that the computer gives them (OWN_WORDS in server/kovan_app/ask.py). */
internal val wordsOfTheComputer = mapOf("everywhere" to R.string.everywhere_in_the_file, "several" to R.string.more_than_one_can_be_chosen)

private val questionsOfTheComputer = listOf(R.string.run_this_command, R.string.write_this_file, R.string.change_this_file, R.string.go_on_with_this_plan, R.string.she_asks_you_something)

/** Whether a yes counts now. [leads]: it does not, for nobody has seen where the question begins, and a touch goes there. [hint] says so to the ear. */
private class Consent(val counts: Boolean, val leads: (() -> Unit)?, val hint: String?) {
    val isOn get() = counts || leads != null
    fun goes(act: () -> Unit): () -> Unit = leads ?: act
}

/**
 * The first signs of a text that can be read, and whether every line that they stand in is on the glass. In large letters the first word can
 * break, and its first line alone does not say what it is. [covered]: where something begins that lies over the page.
 */
private class Beginning(covered: FloatState, private val tells: (Boolean) -> Unit) {
    var top = 0f
        private set
    /** Where the line of the first sign ends, and where the line of the last of them. */
    private var ofTheFirst = 0f
    private var ofAll = 0f
    /**
     * On a glass lower than all of these lines they are never there together, and nobody could ever say yes: there the first one has to do.
     * A card that is cut above and below is as high as the glass. One that is only coming into it tells nothing about its height.
     */
    val bottom get() = if (isCut && ofAll - top > card.height) ofTheFirst else ofAll

    fun isLaidOut(text: TextLayoutResult) {
        val words = text.layoutInput.text
        val first = words.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        val signs = words.subSequence(first, minOf(first + FIRST_SIGNS, words.length)).takeWhile { !it.isWhitespace() }.length
        val line = text.getLineForOffset(first)
        top = text.getLineTop(line)
        ofTheFirst = text.getLineBottom(line)
        ofAll = text.getLineBottom(text.getLineForOffset(first + maxOf(signs - 1, 0)))
    }

    /** What is on the glass of the whole card. */
    private var card = Rect.Zero
    private var isCut = false
    /** What is on the glass of the text alone. */
    private var glass = Rect.Zero
    private var at = 0f
    /** Where the line ends in the window. */
    private var end by mutableFloatStateOf(0f)
    /** A word of its own beside the other one: what lies over the page comes and goes without the line. */
    val isFree by derivedStateOf { end <= covered.floatValue + 1 }

    val room: Modifier = Modifier.onGloballyPositioned {
        card = it.boundsInWindow()
        val from = it.positionInWindow().y
        isCut = from < card.top - 1 && from + it.size.height > card.bottom + 1
        look()
    }

    /**
     * What has to come into sight with the line, so that it stands a third below the upper edge and the rest of the command under it. As high as
     * the glass, so there is one place alone for it. On a very low glass the line itself goes before what is above it. Null: the line stands well inside already, and the head of the card may stay.
     */
    fun around(): Rect? {
        val from = at + top - card.top
        if (isFree && from >= 0 && from + bottom - top <= card.height * 2 / 3) return null
        val above = minOf(card.height / 3, card.height - (bottom - top)).coerceAtLeast(0f)
        return Rect(0f, top - above, 1f, top - above + card.height)
    }

    val seen: Modifier = Modifier.onGloballyPositioned {
        glass = it.boundsInWindow()
        at = it.positionInWindow().y
        look()
    }

    /** The card and the text tell their places one after the other, and each can change what the other one means. */
    private fun look() {
        end = at + bottom
        tells(bottom > 0 && glass.height > 0 && glass.top <= at + top + 1 && glass.bottom >= at + bottom - 1)
    }
}

/** So many of the first word, as on the iPhone. A path can be longer than the glass is high, and nobody could ever say yes to it. */
private const val FIRST_SIGNS = 12

@Composable
private fun Choices(question: Question, isSettled: Boolean, yes: Consent, heldBack: MutableState<NotAllowed?>, openTerminal: (() -> Unit)?, answer: (Question.Choice) -> Unit) {
    val colors = LocalPalette.current
    val isReadable = question.canBeAllowed
    var asksForGood by remember { mutableStateOf<Question.Choice?>(null) }
    var held by heldBack
    val inSight = Modifier.allowsOnlyInSight { held = it }
    NoForeignWindows()
    val allow = question.choices.firstOrNull { it.role == Kind.ALLOW }
    val deny = question.choices.firstOrNull { it.role == Kind.DENY }
    val always = question.choices.firstOrNull { it.role == Kind.ALWAYS }
    if (question.isPlainPermission && allow != null && deny != null) {
        @Composable fun Yes(modifier: Modifier) { if (isReadable) Big(stringResource(R.string.allow), "allow", modifier.then(inSight), yes.isOn, isHoney = true, isPale = !yes.counts, hint = yes.hint, act = yes.goes { answer(allow) }) }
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
            Box(Modifier.testTag("always").then(inSight).fillMaxWidth().alpha(if (yes.counts) 1f else 0.45f).clickable(yes.isOn, onClickLabel = yes.hint, role = Role.Button, onClick = yes.goes { asksForGood = always }).heightIn(48.dp), contentAlignment = Alignment.Center) {
                OwnLines(AnnotatedString(TalkText.clean(always.label)), style = TextStyle(colors.honey, 15.sp, FontWeight.SemiBold, textAlign = TextAlign.Center))
            }
        }
    } else {
        // The computer writes its own word for a no: the person reads it in the own language. Two of them keep their words.
        val isOnlyNo = question.choices.count { it.role == Kind.DENY } == 1
        for (choice in question.open) {
            if (choice.role == Kind.DENY) Big(if (isOnlyNo) stringResource(R.string.deny) else TalkText.clean(choice.label), "choice", Modifier.fillMaxWidth(), isSettled, isAtStart = true) { answer(choice) }
            else Big(TalkText.clean(choice.label), "choice", Modifier.fillMaxWidth().then(inSight), yes.isOn, isAtStart = true, isPale = !yes.counts, hint = yes.hint, act = yes.goes { if (choice.asksOnceMore) asksForGood = choice else answer(choice) })
        }
        Terminal(R.string.answer_in_the_terminal, openTerminal)
    }
    WhenLeft { asksForGood = null }
    asksForGood?.let { choice ->
        AskingWindow(
            onDismissRequest = { asksForGood = null },
            modifier = Modifier.seesTheSightFree { held = null },
            yes = { Plain(stringResource(R.string.allow_from_now_on), inSight, hasStoodAMoment(choice)) { asksForGood = null; answer(choice) } },
            no = { Plain(stringResource(R.string.cancel)) { asksForGood = null } },
            title = { Text(TalkText.clean(choice.label), fontSize = 20.sp) }, text = {
                NoForeignWindows()
                QuestionText {
                    Text(stringResource(R.string.she_will_not_ask_again), fontSize = 15.sp)
                    // It holds there alone, and this window lies over the name on her page.
                    LocalComputerName.current?.let { ComputerOnTheCard(it, null) }
                    held?.let { Covered(it) }
                }
            },
            containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
        )
    }
    held?.let { if (asksForGood == null) Covered(it) }
    if (!isReadable) Note(stringResource(if (question.isCut) R.string.command_is_longer else if (question.needsAnotherName) R.string.a_name_blocks_the_yes else R.string.question_hides_something), R.drawable.ic_hidden, colors.honey, FontWeight.SemiBold)
    // What holds from now on answers later questions too.
    if (question.open.none { it.asksOnceMore }) Note(stringResource(R.string.only_to_this_question), R.drawable.ic_lock, colors.textSecondary, FontWeight.Normal)
}

/**
 * A command as it will run: every sign of it, broken into lines instead of leading out of sight. [marked]: words that are not what
 * they seem. They stand out in the command itself.
 */
@Composable
private fun Command(text: String, marked: List<String>, beginning: Beginning, words: Modifier) = Row(
    Modifier.testTag("command").fillMaxWidth().background(Color(0xFF0E0B07), RoundedCornerShape(14.dp)).border(1.dp, LocalPalette.current.cellStroke.copy(alpha = 0.5f), RoundedCornerShape(14.dp)).padding(14.dp, 12.dp),
    Arrangement.spacedBy(8.dp),
) {
    Prompt()
    OwnLines(remember(text, marked) { withMarks(text, marked) }, words.weight(1f).alignByBaseline().then(beginning.seen), OF_A_COMMAND, isLaidOut = beginning::isLaidOut)
}

internal val OF_A_COMMAND = TextStyle(Color(0xFFF5EBD6), 13.sp, fontFamily = FontFamily.Monospace)

/** A plan or a question of hers, sign for sign as well, in the letters of the talk: nothing of it runs. */
@Composable
internal fun ToRead(text: String, marked: List<String> = emptyList(), modifier: Modifier = Modifier, isLaidOut: (TextLayoutResult) -> Unit = {}) =
    OwnLines(remember(text, marked) { withMarks(text, marked) }, modifier, TextStyle(LocalPalette.current.textPrimary, 17.sp, lineHeight = 25.sp), isLaidOut = isLaidOut)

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
private fun wordAbout(question: Question, phase: Phase): Said? = when (phase) {
    Phase.Ready -> if (question.isAnswerable) null else Said(stringResource(R.string.only_in_the_terminal), R.drawable.ic_info)
    is Phase.Sending -> Said(stringResource(R.string.sending_your_answer), null)
    is Phase.Sent -> Said(doneWith(question.choices.firstOrNull { it.n == phase.n }), R.drawable.ic_check, LocalPalette.current.leaf)
    is Phase.Failed -> Said(stringResource(sentence(phase.why)), R.drawable.ic_info)
    is Phase.Unsigned -> phase.why.sentence?.let { Said(withCode(stringResource(it)), R.drawable.ic_info) }
    Phase.Unsure -> Said(stringResource(R.string.answer_not_certain), R.drawable.ic_info, LocalPalette.current.honey)
}

/** The same words for the ear. */
@Composable
internal fun wordsAbout(question: Question, phase: Phase): String = wordAbout(question, phase)?.words?.text.orEmpty()

/** What became of an answer, or why there is none. [sign] null: it is on its way. */
private class Said(val words: AnnotatedString, @DrawableRes val sign: Int?, val color: Color? = null) {
    constructor(words: String, @DrawableRes sign: Int?, color: Color? = null) : this(AnnotatedString(words), sign, color)
}

/**
 * It stands there before there is anything to say, and stays the same one through all [phase]s: of a line that comes together with its
 * words Android tells a screen reader neither the words nor the focus. The pressed button goes away under the frame of that reader, so
 * the focus comes here, if the press was in this card: [isLedTo]. A press leads once, and says so with [led]: whoever has gone on meanwhile
 * is not called back. [letsGo]: buttons stand below, and the next press leads here once more.
 */
@Composable
private fun Word(said: Said?, isLast: Boolean, isLedTo: Boolean, led: () -> Unit, phase: Phase, letsGo: Boolean, wasRead: () -> Unit) {
    val ear = remember { FocusRequester() }
    val isHeard = isReadAloud()
    val focus = LocalFocusManager.current
    val hands = LocalInputModeManager.current
    var hasTheFocus by remember { mutableStateOf(false) }
    LaunchedEffect(phase) {
        if (said == null || !isHeard) return@LaunchedEffect
        if (isLedTo) { ear.requestFocus(); led() }
        if (!letsGo) return@LaunchedEffect
        delay(HEARD_MS)
        // With keys a focus that is let go falls on the first thing of the page. There the next Tab goes from here to the buttons.
        if (hasTheFocus && hands.inputMode == InputMode.Touch) focus.clearFocus()
    }
    // The page says it, for this card may go before that. See AnswersAreSaid.
    val isEnd = phase is Phase.Sent || phase is Phase.Failed || phase == Phase.Unsure
    val sound = remember { EarsRoom() }
    val view = LocalView.current
    LaunchedEffect(phase, isHeard) {
        // A reader reads what its frame comes to. Of words that change under a frame that stands there already it says nothing.
        // Only a word or two are said in so short a time. More than that may be cut off, and rather twice than not at all.
        if (said == null || !isEnd || said.words.length > SAID_AT_ONCE || !isHeard || sound.holdsTheFrame(view) == true) return@LaunchedEffect
        while (sound.holdsTheFrame(view) != true) delay(LOOKS_MS)
        delay(HEARD_MS)
        // Gone before that, it was cut off.
        if (sound.holdsTheFrame(view) == true) wasRead()
    }
    val place = if (said == null) Modifier.heightIn(1.dp) else Modifier.padding(bottom = if (isLast) 0.dp else 12.dp).testTag("word").heightIn(44.dp)
    Row(
        Modifier.fillMaxWidth().then(sound.watched).then(place).then(if (said != null && isHeard) Modifier.focusRequester(ear).onFocusChanged { hasTheFocus = it.hasFocus }.focusable() else Modifier)
            // Without words it is no place where a screen reader stops.
            .semantics(mergeDescendants = said != null) { if (!isEnd) liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        if (said == null) return@Row
        if (said.sign != null) Icon(painterResource(said.sign), null, Modifier.size(20.dp), said.color ?: LocalPalette.current.textSecondary)
        else CircularProgressIndicator(Modifier.size(20.dp).clearAndSetSemantics {}, LocalPalette.current.honey, 2.dp)
        Text(said.words, color = LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Small(words: String) = OwnLines(AnnotatedString(words), style = TextStyle(LocalPalette.current.textSecondary, 13.sp))

@Composable
private fun Note(words: String, @DrawableRes icon: Int, color: Color, weight: FontWeight) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(painterResource(icon), null, Modifier.size(16.dp), color)
    Text(words, color = color, fontSize = 13.sp, fontWeight = weight)
}

@Composable
internal fun Covered(why: NotAllowed) = Box(Modifier.testTag("covered").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
    Note(stringResource(why.words), R.drawable.ic_hidden, LocalPalette.current.honey, FontWeight.SemiBold)
}

/** To answer there, or only to look when nothing waits for an answer any more. Without a terminal there is no button to it. */
@Composable
private fun Terminal(words: Int, open: (() -> Unit)?) { if (open != null) Big(stringResource(words), "terminal", Modifier.fillMaxWidth(), isOn = true, act = open) }

@Composable
private fun Plain(words: String, modifier: Modifier = Modifier, isOn: Boolean = true, act: () -> Unit) = Box(Modifier.alpha(if (isOn) 1f else 0.45f).then(modifier).clickable(isOn, role = Role.Button, onClick = act).heightIn(48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
    Text(words, color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Big(words: String, tag: String, modifier: Modifier, isOn: Boolean, isHoney: Boolean = false, isAtStart: Boolean = false, isPale: Boolean = !isOn, hint: String? = null, act: () -> Unit) =
    Box(modifier.testTag(tag).button(isHoney, isOn, act, isPale, hint), contentAlignment = if (isAtStart) Alignment.CenterStart else Alignment.Center) {
        OwnLines(AnnotatedString(words), style = TextStyle(if (isHoney) Color(0xFF291A08) else LocalPalette.current.textPrimary, 17.sp, FontWeight.SemiBold))
    }

@Composable
private fun Modifier.button(isHoney: Boolean, isOn: Boolean, act: () -> Unit, isPale: Boolean = !isOn, hint: String? = null): Modifier {
    val colors = LocalPalette.current
    val shape = LARGE_BUTTON
    val ground = if (isHoney) Brush.verticalGradient(listOf(if (colors.isNight) Color(0xFFFFC052) else Color(0xFFE2A53B), colors.accent)) else SolidColor(colors.cellLight)
    // Not alpha(): at 1 that one takes its layer away, and beside clip() the old paleness can stay on a card that a list has made ready before it is on the glass.
    return graphicsLayer { alpha = if (isPale) 0.45f else 1f }.clip(shape).background(ground, shape).then(if (isHoney) Modifier else Modifier.border(1.dp, colors.cellStroke, shape))
        .clickable(null, colors.marks(shape), isOn, onClickLabel = hint, role = Role.Button, onClick = touched(act)).heightIn(54.dp).padding(16.dp, 12.dp)
}

/** So many letters are said within [HEARD_MS] or little more: "Allowed" took 0.6 s. A choice in her own words can be a whole sentence. */
private const val SAID_AT_ONCE = 12

@Composable
private fun doneWith(choice: Question.Choice?): String = when (choice?.role) {
    Kind.ALLOW -> stringResource(R.string.allowed)
    Kind.ALWAYS -> stringResource(R.string.allowed_for_good)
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
