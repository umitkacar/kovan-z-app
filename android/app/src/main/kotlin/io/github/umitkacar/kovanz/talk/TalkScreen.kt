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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.LocalQuestionsHead
import io.github.umitkacar.kovanz.PageKeys
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Under
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.hive.ForEachReading
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.joy.Outcome
import io.github.umitkacar.kovanz.joy.Tells
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.liesAbove
import io.github.umitkacar.kovanz.link.ComputerOnTheCard
import io.github.umitkacar.kovanz.link.computerWithoutALine
import io.github.umitkacar.kovanz.link.sentenceMeanwhile
import io.github.umitkacar.kovanz.link.withCode
import io.github.umitkacar.kovanz.share.Takes
import io.github.umitkacar.kovanz.share.rememberWords
import io.github.umitkacar.kovanz.talk.TalkRoom.Gate
import io.github.umitkacar.kovanz.timeText
import io.github.umitkacar.kovanz.turnsPages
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
    /** Null: a talk without files. */ choice: FileChoice? = null, /** Null: a talk without a button to stop her. */ stopping: Stopping? = null, stopWay: StopWay? = null, /** When the last reading that shows [hers] was asked for. */ beganMs: () -> Long? = { null }, /** Says that the computer is silent. See [IfNoTalkSaysIt]. */ silent: (@Composable () -> Unit)? = null, openTerminal: (() -> Unit)? = null, search: (() -> Unit)? = null, /** Her terminal, one tap beside. */ terminal: TerminalSide? = null, mouth: (Context) -> Mouth = ::PhoneMouth, phoneEar: (Context) -> Ear = ::PhoneEar,
    /** For an answer and a message: whoever leaves her page does not break off one that is on its way. */ answers: CoroutineScope = rememberCoroutineScope(), /** The files that she gave. Null: a talk without them. */ shelf: GivenShelf? = null, givenWay: GivenWay? = null, /** Gives an answer of hers to another agent. Null: that cannot be done from here. */ give: ((TalkItem) -> Unit)? = null, /** What she understands with a "/" in front. Null: a talk without them. */ commands: HerCommands? = null, /** How often something was brought for the talk while her page stood here. */ brought: Int = 0, /** How often the person was led to a message of mine here. */ toMine: Int = 0, /** The person came for her question, and the talk begins there. */ atTheEnd: Boolean = false, /** How often they came for it while her page stood here. */ toQuestion: Int = 0, /** What else can be done with her. */ more: (@Composable () -> Unit)? = null, /** Stands between the talk and the field. */ overField: (@Composable () -> Unit)? = null, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val phone = LocalContext.current
    val texts = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reach = hers?.reach
    val phase = room.reading.phase
    LaunchedEffect(room, reach, hers?.state, hers?.isBackground) { room.update(reach, hers?.state, hers?.isBackground == true) }
    var showsCommands by rememberSaveable { mutableStateOf(false) }
    /** All of the words of another agent that lie over the field. */
    var showsCard by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(room.card == null) { if (room.card == null) showsCard = false }
    // Her page stays under her terminal and under whatever else is opened from it.
    val isInSight by rememberUpdatedState(!LocalIsUnder.current && !showsCommands && !showsCard && terminal?.isShown != true)
    // Turning the phone, or the door of the app, is no new visit. It stands before the first look, which would send.
    var isVisited by rememberSaveable(room) { mutableStateOf(false) }
    LaunchedEffect(room) { if (!isVisited) { room.isVisitedAnew(); isVisited = true } }
    LaunchedEffect(room, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { room.looks(PAUSE_MS) { isInSight } } }
    DisposableEffect(room, lifecycle) {
        // Android may end the app while the page of the system for a photo stands before it.
        val stops = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) room.save() }
        lifecycle.addObserver(stops)
        onDispose { lifecycle.removeObserver(stops); room.save() }
    }
    // In a doubt nothing is known about her turn. To forget it would bring the button back after a key that nobody saw the end of.
    val isDoubt = hers != null && reach?.agent == null
    ForEachReading(beganMs, stopping, reach?.turn, isDoubt) { began -> if (!isDoubt) stopping?.show(reach?.turn, began) }
    val stop: (() -> Unit)? = if (stopping == null || stopWay == null || isDoubt) null else ({ scope.launch { stopping.stop(room.agent, stopWay) } })
    // Her question while it is certain that it stands there now. An old one may be read, and not answered.
    val isCertain = reach?.agent != null && (phase == TalkReading.Phase.READY || phase == TalkReading.Phase.NO_TALK)
    val asked = if (isCertain && room.gate == Gate.Question) reach.question else null
    // She waits, and the computer names no question. Behind an answer that is her old screen, and its card stays for that long.
    val isWordless = isCertain && room.gate == Gate.Question && !reach.asks
    ForEachReading(beganMs, answering, asked, isCertain, isWordless) { began -> if (!isWordless) answering.show(asked, room.agent, isCertain, began) }
    LaunchedEffect(answering, isWordless, answering.phase) {
        if (!isWordless) return@LaunchedEffect
        while (answering.settlesForMs > 0) delay(answering.settlesForMs)
        answering.show(null, room.agent)
    }
    // The certain one, or the one that was answered when the line broke.
    val question = answering.question?.takeIf { answering.agent == room.agent }
    // While her talk is read for the first time, a moment as a rule, a question that has a name waits for its own buttons: the way to the
    // terminal would lie there alone and go again under the finger. A line that breaks ends this phase, and the way is there.
    val isOnlyRead = room.gate == Gate.Question && question == null && asked == null && phase == TalkReading.Phase.LOADING && reach?.agent != null && reach.question != null
    val card: (@Composable () -> Unit)? = when {
        question != null -> ({
            QuestionCard(question, answering, openTerminal = openTerminal) { choice ->
                answers.launch { try { answering.answer(choice.n, question.hash, answerWay) } catch (e: NoSignature) { unsigned(e) } }
            }
        })
        room.gate == Gate.Question && asked == null -> ({ Waiting(reach?.question, reach?.screen.orEmpty(), room.noSignature, openTerminal, isOnlyRead) })
        else -> null
    }
    val message = room.outgoing
    val fate = room.fate
    val first = room.kept.firstOrNull { room.fateOf(it) is TalkRoom.Fate.AtTheComputer }
    // After one that went now the next may come to lie under a finger that taps twice, also the one that waits on the phone.
    val isSettled = hasStoodAMoment(first?.message?.id to room.kept.size)
    // Gone from the line under the talk is not yet there: the person can have it back before anything was drawn in between.
    Tells(room.newest to room.newestFate, room) { (of, old), (id, now) -> Outcome.of(old.takeIf { of == id }, now).takeIf { now != null || room.isNewestThere } }
    val asks = room.gate == Gate.Question
    val voice = rememberTalkVoice(asks, isReading, mouth)
    val isWritable = room.gate == Gate.Open
    val known = commands?.all.orEmpty()
    // An agent who has just begun knows her commands only behind her first turn, so an empty list is asked for again with each word.
    LaunchedEffect(commands, if (isWritable) room.reading.items.size + room.given.size else null) { if (isWritable && commands?.all?.isEmpty() == true) commands.read() }
    LaunchedEffect(brought) { if (brought > 0) { showsCommands = false; showsCard = false } }
    val field = remember { FocusRequester() }
    var goesToTheField by remember { mutableStateOf(false) }
    /** Into the field, and never further. */
    fun writeCommand(one: HerCommand) { room.draft = HerCommands.written(one, room.draft); goesToTheField = true; showsCommands = false }
    // Below what saves the room, and above the list, which writes at the cursor of the field that it lies over.
    val mine = rememberWords({ room.draft }, { room.draft = it })
    val sentences = LocalSentences.current
    fun writeSentence(one: String) { mine.puts(one); sentences?.used(one); goesToTheField = true; showsCommands = false }
    val pages = remember { PageKeys() }
    Under(showsCommands || showsCard, Modifier.turnsPages(pages), isLedOn = goesToTheField) { AgentFrame(name, shown, close, search, terminal, more) {
        // Her terminal or the search lies over the talk: what nobody sees is not read into the room.
        val isUnder = LocalIsUnder.current
        LaunchedEffect(isUnder) { if (isUnder) voice.stop() }
        LaunchedEffect(isUnder, goesToTheField) { if (goesToTheField && !isUnder) { goesToTheField = false; if (isWritable) field.requestFocus() } }
        val speaking = rememberSpeaking(room.gate == Gate.Open && !isUnder, { room.draft }, { room.draft = it }, isReading, begins = voice::stop, phoneEar)
        // The field gets its room first, and what stands over it what is left.
        Column(Modifier.weight(1f).clipToBounds()) {
            IfNoTalkSaysIt(room.reading, silent)
            TalkView(
                room.reading, room.activity, Modifier.weight(1f), card, if (card == null) null else (question ?: reach?.question)?.hash ?: Unit, isACard = question != null, saysWhy = isOnlyRead, atTheEnd, toQuestion,
                mine = if (room.kept.isEmpty() && (message == null || fate == null)) null else ({
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        // One loop and one place for all: the line that says what became of a message stays the same one when the computer takes it, so its new words are heard.
                        val all = room.kept.map { it.message to it } + listOfNotNull(message?.takeIf { fate != null }?.let { it to null })
                        for ((mine, one) in all) key(mine.id) {
                            val now: (() -> Unit)? = when {
                                one == null -> if (room.canSendNow) ({ answers.launch { room.sendNow() } }) else null
                                room.canGoNow(one) -> ({ answers.launch { room.sendNow(mine.id) } })
                                else -> null
                            }
                            Outgoing(
                                mine, if (one == null) checkNotNull(fate) else room.fateOf(one), one == null && room.isHeldByHerProgram, now, if (one == null) room.whyNotNow else room.whyNotNow(one), { answers.launch { room.takeBack(mine.id) } }, openTerminal,
                                room.asked != null, room.asked?.takeIf { it.id == mine.id }, room.missed?.takeIf { it.id == mine.id }, isFirst = one == null || one == first, isSettled = isSettled, hasNoLine = room.hasNoLine, noSignature = room.noSignature, didNotGo = room.didNotGo == mine.id,
                                isWanted = one != null && room.isWantedBack(one), isOfAnEarlierRun = one != null, isBehind = one == null && room.kept.any { it.isGoing },
                                removal = one?.let(room::removalOf), putsAway = { room.putsAway(mine.id) },
                            )
                        }
                    }
                }),
                mineId = room.newest, toMine = toMine,
                pages = pages, canWrite = room.gate == Gate.Open, openTerminal = openTerminal, stopping = stopping, stop = stop,
                // While she asks nothing is read, and a button that does nothing is none.
                readAloud = if (asks) null else ({ item, text -> ReadAloudButton(voice, item, text, asks = false, Modifier.weight(1f, fill = false), begins = speaking.ear::stop) }), give = give, seen = room::seen, older = { scope.launch { room.readOlder() } },
                given = if (shelf == null) emptyList() else room.given,
                // Whoever leaves her page does not break off what the computer was told.
                givenCard = { file -> if (shelf != null) GivenCard(file, shelf.loading == file.id, shelf.trouble[file.id], touched { shelf.tap(file) }) { if (givenWay != null) answers.launch { if (!room.takeOut(file, givenWay)) shelf.missed(file) } } },
            )
            // What goes along stands over the field, and behind a question it waits as the draft does.
            if (room.gate == Gate.Open) room.card?.let { lies -> LettersUpTo(BESIDE_THE_PAGE) { CardOverTheField(lies, room.cardFrom, { showsCard = true }, room::takesOut) } }
            // The ear hears a place that was there before its words, so it takes a line of the glass also while it is empty. Under a keyboard on a low glass that line is somebody else's until a card lies there.
            val isLow = isShortOfRoom()
            if (room.gate == Gate.Open && (room.card != null || !isLow)) WhyNotWithTheCard(room.hasCommandBesideCard, room.lettersTooMany)
            val wait = room.files.count { it.isWell }
            // Before the notes: nothing goes along that the person does not see.
            if (room.gate == Gate.Open) FileTray(room.files, room.limits, { room.canRetry(it.id) }, { scope.launch { room.retry(it.id) } }, { scope.launch { room.detach(it.id) } },
                // With a keyboard and large letters there may be no room for all of them: a finger still comes to the last.
                Modifier.verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 8.dp, top = 6.dp))
            // One line and not each file: the room is the question's. They stand here again when it is answered.
            else if (asks && wait > 0) Text(
                pluralStringResource(R.plurals.files_wait, wait, wait),
                Modifier.testTag("files-wait").padding(horizontal = 18.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.textSecondary, fontSize = 13.sp,
            )
            // It stands there always, so the ear hears why nothing can go.
            Box(Modifier.testTag("too-many").heightIn(1.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                if (room.tooMany > 0) Text(stringResource(R.string.too_many_files, room.mostFiles), Modifier.padding(horizontal = 18.dp, vertical = 4.dp), LocalPalette.current.honey, fontSize = 13.sp)
            }
            // The mark of what I have read is saved too. Without words or files of mine there is nothing to lose.
            val hasText = room.draft.isNotEmpty() || room.card != null || message != null || room.kept.isNotEmpty()
            if (room.isNotSaved && (hasText || room.files.isNotEmpty())) NotSaved(files = !hasText)
            if (sentences != null) SentenceNote(sentences)
            TurnIsOver(name, hers, room.agent, stopping)
            HasArrived(room)
            AnswersAreSaid(listOf(answering), question)
            ReadingNote(voice)
            if (speaking.ear.phase == TalkEar.Phase.LISTENING) ListeningNote()
            val hints = if (isWritable && room.card == null) HerCommands.beginning(room.draft, known) else emptyList()
            // The head is away, and whoever writes still sees to whom.
            if (isWritable && hints.isEmpty() && isShortOfRoom()) LettersUpTo(BESIDE_THE_PAGE) {
                Text(name, Modifier.testTag("whom").padding(horizontal = 18.dp), LocalPalette.current.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            if (hints.isNotEmpty()) CommandHints(hints, ::writeCommand)
            MayBeRead(room.mayBeRead)
        }
        // What is known stands there at once, and what somebody has written meanwhile comes to it.
        val hasSentences = sentences?.all.orEmpty().isNotEmpty()
        val list = if (known.isEmpty() && sentences == null) null else ListToChooseFrom(nameOfTheList(known.isNotEmpty(), hasSentences), known.isNotEmpty() || hasSentences, isInTheMenu = sentences != null) {
            showsCommands = true
            if (commands != null && known.isNotEmpty()) scope.launch { commands.read() }
        }
        val takes = if (isUnder) null else Takes(choice?.takes ?: { _, _ -> }, room::hasPasted)
        overField?.invoke()
        TalkField({ room.draft }, mine, room.gate, room.canSend, room.files.isNotEmpty(), room.placesLeft, choice.takeIf { room.limits != null }, speaking, list, field, takes, hasCard = room.card != null) {
            // Enter comes here also when nothing can go. Then whoever speaks is still heard.
            if (room.canSend) {
                speaking.ear.stop()
                val time = timeText(phone, locale, System.currentTimeMillis())
                val (line, late) = listOf(R.string.written_to_her, R.string.written_to_her_late).map { texts.getString(it, time) }
                // Whoever sends it and goes away at once has sent it.
                answers.launch { room.send(line, late) }
            }
        }
    } }
    if (showsCommands) Box(Modifier.liesAbove()) { CommandsPage(known, ::writeCommand, sentences, { room.draft }, ::writeSentence) { showsCommands = false } }
    val lies = room.card
    if (showsCard && lies != null) Box(Modifier.liesAbove()) { CardPage(lies) { showsCard = false } }
}

/**
 * She stands still until somebody answers, and the app cannot do it from here: nobody could name the question, or the reading is
 * old. It shows what is known and leads to the terminal (WaitingCard of the iPhone app). [screen]: the last lines of hers.
 */
@Composable
private fun Waiting(question: Question?, screen: List<String>, /** [TalkRoom.noSignature] */ noSignature: NoSignature.Why?, openTerminal: (() -> Unit)?, /** Her talk is read first, and the buttons of the question come behind that. */ isOnlyRead: Boolean) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.testTag("waiting").fillMaxWidth().background(colors.cellFill, shape).border(1.5.dp, colors.coral.copy(alpha = 0.75f), shape).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        val computer = computerWithoutALine()
        if (computer != null) ComputerOnTheCard(computer, LocalQuestionsHead.current)
        Text(if (question == null) stringResource(R.string.she_waits_for_you) else titleOf(question), Modifier.leadsTheEar(LocalQuestionsHead.current.takeIf { computer == null }).semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        question?.detail?.takeIf { it.isNotEmpty() }?.let { Text(stringResource(R.string.in_her_words, TalkText.clean(it)), color = colors.textSecondary, fontSize = 13.sp) }
        val command = question?.let { commandOf(it) }.orEmpty()
        if (command.isNotEmpty()) { if (question?.isWords == true) ToRead(TalkText.clean(command)) else CodeCard(TalkText.clean(command), isCommand = true) }
        else if (question == null && screen.isNotEmpty()) CodeCard(screen.joinToString("\n") { TalkText.cleanLine(it) })
        if (question?.isCut == true) Text(stringResource(R.string.only_the_beginning), color = colors.textSecondary, fontSize = 13.sp)
        noSignature?.sentenceMeanwhile?.let { Text(withCode(stringResource(it)), Modifier.testTag("unsigned").semantics { liveRegion = LiveRegionMode.Polite }, colors.honey, fontSize = 13.sp) }
        if (isOnlyRead) Text(stringResource(R.string.reading_the_talk), Modifier.testTag("only-read"), colors.textSecondary, fontSize = 15.sp)
        else if (openTerminal != null) Box(Modifier.testTag("terminal").fillMaxWidth().background(colors.accent, RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = openTerminal).heightIn(54.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.answer_in_the_terminal), color = Color(0xFF291A08), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
