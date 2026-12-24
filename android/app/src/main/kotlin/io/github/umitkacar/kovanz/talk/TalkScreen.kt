package io.github.umitkacar.kovanz.talk

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Under
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.joy.Outcome
import io.github.umitkacar.kovanz.joy.Tells
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.share.Takes
import io.github.umitkacar.kovanz.talk.TalkRoom.Gate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PAUSE_MS = 2_000L

/**
 * The talk with one agent, to read and to write (TalkScreen of the iPhone app). It draws what [room] and [answering] know and
 * keeps nothing of its own: both, and [stopping], live above the door of the app, because the page of the system for a photo closes that door.
 *
 * [shown] is what the head shows, null when nothing stands there now, [hers] the pane while her program is in it, as OpenedPane says after each reading. Null: she has
 * ended, and the talk can still be read. A pane whose program is not certain is a doubt and no end.
 */
@Composable
internal fun TalkScreen(
    name: String, shown: Pane?, hers: Pane?, room: TalkRoom, answering: Answering, answerWay: AnswerWay,
    /** An answer that did not leave the phone, and why. */ unsigned: (NoSignature) -> Unit,
    /** Her words are read aloud now, or no longer: nothing else is heard meanwhile. */ isReading: (Boolean) -> Unit,
    /** Null: a talk without files. */ choice: FileChoice? = null, /** Null: a talk without a button to stop her. */ stopping: Stopping? = null, stopWay: StopWay? = null, /** When the reading that shows [hers] was asked for. */ beganMs: Long? = null, /** Says that the computer is silent. See [IfNoTalkSaysIt]. */ silent: (@Composable () -> Unit)? = null, openTerminal: (() -> Unit)? = null, search: (() -> Unit)? = null, /** Her terminal, one tap beside. */ terminal: TerminalSide? = null, mouth: (Context) -> Mouth = ::PhoneMouth, phoneEar: (Context) -> Ear = ::PhoneEar,
    /** For an answer: whoever leaves her page does not break off one that is on its way. */ answers: CoroutineScope = rememberCoroutineScope(), /** The files that she gave. Null: a talk without them. */ shelf: GivenShelf? = null, givenWay: GivenWay? = null, /** What she understands with a "/" in front. Null: a talk without them. */ commands: HerCommands? = null, /** How often something was brought for the talk while her page stood here. */ brought: Int = 0, /** What else can be done with her. */ more: (@Composable () -> Unit)? = null, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reach = hers?.reach
    val phase = room.reading.phase
    LaunchedEffect(room, reach, hers?.state) { room.update(reach, hers?.state) }
    LaunchedEffect(room, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { room.look(); delay(PAUSE_MS) } } }
    DisposableEffect(room, lifecycle) {
        // Android may end the app while the page of the system for a photo stands before it.
        val stops = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) room.save() }
        lifecycle.addObserver(stops)
        onDispose { lifecycle.removeObserver(stops); room.save() }
    }
    // In a doubt nothing is known about her turn. To forget it would bring the button back after a key that nobody saw the end of.
    val isDoubt = hers != null && reach?.agent == null
    LaunchedEffect(stopping, reach?.turn, isDoubt, beganMs) { if (!isDoubt) stopping?.show(reach?.turn, beganMs) }
    val stop: (() -> Unit)? = if (stopping == null || stopWay == null || isDoubt) null else ({ scope.launch { stopping.stop(room.agent, stopWay) } })
    // Her question while it is certain that it stands there now. An old one may be read, and not answered.
    val isCertain = reach?.agent != null && (phase == TalkReading.Phase.READY || phase == TalkReading.Phase.NO_TALK)
    val asked = if (isCertain && room.gate == Gate.Question) reach.question else null
    LaunchedEffect(answering, asked, isCertain, beganMs) { answering.show(asked, room.agent, isCertain, beganMs) }
    // The certain one, or the one that was answered when the line broke.
    val question = answering.question?.takeIf { answering.agent == room.agent }
    val card: (@Composable () -> Unit)? = when {
        question != null -> ({
            QuestionCard(question, answering, openTerminal = openTerminal) { choice ->
                answers.launch { try { answering.answer(choice.n, question.hash, answerWay) } catch (e: NoSignature) { unsigned(e) } }
            }
        })
        room.gate == Gate.Question && asked == null -> ({ Waiting(reach?.question, reach?.screen.orEmpty(), openTerminal) })
        else -> null
    }
    val message = room.outgoing
    val fate = room.fate
    Tells(fate, room) { old, now -> Outcome.of(old, now) }
    val asks = room.gate == Gate.Question
    val voice = rememberTalkVoice(asks, isReading, mouth)
    val isWritable = room.gate == Gate.Open
    val known = commands?.all.orEmpty()
    // An agent who has just begun knows her commands only behind her first turn, so an empty list is asked for again with each word.
    LaunchedEffect(commands, if (isWritable) room.reading.items.size + room.given.size else null) { if (isWritable && commands?.all?.isEmpty() == true) commands.read() }
    var showsCommands by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(brought) { if (brought > 0) showsCommands = false }
    val field = remember { FocusRequester() }
    var goesToTheField by remember { mutableStateOf(false) }
    /** Into the field, and never further. */
    fun writeCommand(one: HerCommand) { room.draft = HerCommands.written(one, room.draft); goesToTheField = true; showsCommands = false }
    Under(showsCommands) { AgentFrame(name, shown, close, search, terminal, more) {
        // Her terminal or the search lies over the talk: what nobody sees is not read into the room.
        val isUnder = LocalIsUnder.current
        LaunchedEffect(isUnder) { if (isUnder) voice.stop() }
        LaunchedEffect(isUnder, goesToTheField) { if (goesToTheField && !isUnder) { goesToTheField = false; if (isWritable) field.requestFocus() } }
        val speaking = rememberSpeaking(room.gate == Gate.Open && !isUnder, { room.draft }, { room.draft = it }, isReading, begins = voice::stop, phoneEar)
        IfNoTalkSaysIt(room.reading, silent)
        TalkView(
            room.reading, room.activity, Modifier.weight(1f), card,
            mine = if (message == null || fate == null) null else ({ Outgoing(message, fate, if (room.canSendNow) ({ scope.launch { room.sendNow() } }) else null, room::takeBack, openTerminal) }), mineId = message?.id,
            canWrite = room.gate == Gate.Open, openTerminal = openTerminal, stopping = stopping, stop = stop,
            // While she asks nothing is read, and a button that does nothing is none.
            readAloud = if (asks) null else ({ item, text -> ReadAloudButton(voice, item, text, asks = false, Modifier.weight(1f, fill = false), begins = speaking.ear::stop) }), seen = room::seen, older = { scope.launch { room.readOlder() } },
            given = if (shelf == null) emptyList() else room.given,
            // Whoever leaves her page does not break off what the computer was told.
            givenCard = { file -> if (shelf != null) GivenCard(file, shelf.loading == file.id, shelf.trouble[file.id], touched { shelf.tap(file) }) { if (givenWay != null) answers.launch { if (!room.takeOut(file, givenWay)) shelf.missed(file) } } },
        )
        // The mark of what I have read is saved too. Without words of mine there is no text to lose.
        if (room.isNotSaved && (room.draft.isNotEmpty() || message != null)) NotSaved()
        ReadingNote(voice)
        if (speaking.ear.phase == TalkEar.Phase.LISTENING) ListeningNote()
        if (room.gate == Gate.Open) FileTray(room.files, room.limits, { room.canRetry(it.id) }, { scope.launch { room.retry(it.id) } }, { scope.launch { room.detach(it.id) } })
        if (isWritable) HerCommands.beginning(room.draft, known).let { if (it.isNotEmpty()) CommandHints(it, ::writeCommand) }
        // What is known stands there at once, and what somebody has written meanwhile comes to it.
        val openCommands: (() -> Unit)? = if (commands == null || known.isEmpty()) null else ({ showsCommands = true; scope.launch { commands.read() } })
        val takes = if (isUnder) null else Takes(choice?.takes ?: { _, _ -> }, room::hasPasted)
        TalkField({ room.draft }, { room.draft = it }, room.gate, room.canSend, room.files.isNotEmpty(), room.placesLeft, choice.takeIf { room.limits != null }, speaking, openCommands, field, takes) { speaking.ear.stop(); scope.launch { room.send() } }
    } }
    if (showsCommands) Box(Modifier.pointerInput(Unit) {}) { CommandsPage(known, ::writeCommand) { showsCommands = false } }
}

/**
 * She stands still until somebody answers, and the app cannot do it from here: nobody could name the question, or the reading is
 * old. It shows what is known and leads to the terminal (WaitingCard of the iPhone app). [screen]: the last lines of hers.
 */
@Composable
private fun Waiting(question: Question?, screen: List<String>, openTerminal: (() -> Unit)?) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.testTag("waiting").fillMaxWidth().background(colors.cellFill, shape).border(1.5.dp, colors.coral.copy(alpha = 0.75f), shape).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Text(if (question == null) stringResource(R.string.she_waits_for_you) else titleOf(question), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        question?.detail?.takeIf { it.isNotEmpty() }?.let { Text(stringResource(R.string.in_her_words, TalkText.clean(it)), color = colors.textSecondary, fontSize = 13.sp) }
        val command = question?.command.orEmpty()
        if (command.isNotEmpty()) CodeCard(TalkText.clean(command), isCommand = true)
        else if (question == null && screen.isNotEmpty()) CodeCard(screen.joinToString("\n") { TalkText.cleanLine(it) })
        if (openTerminal != null) Box(Modifier.testTag("terminal").fillMaxWidth().background(colors.accent, RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = openTerminal).heightIn(54.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.answer_in_the_terminal), color = Color(0xFF291A08), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
