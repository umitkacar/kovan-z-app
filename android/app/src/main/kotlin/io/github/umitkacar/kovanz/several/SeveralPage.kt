package io.github.umitkacar.kovanz.several

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NoForeignWindows
import io.github.umitkacar.kovanz.NotAllowed
import io.github.umitkacar.kovanz.PageKeys
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Turns
import io.github.umitkacar.kovanz.allowsOnlyInSight
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.hive.HerName
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.Round.Companion.isWithout
import io.github.umitkacar.kovanz.hive.HiveSearch
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.isAgent
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.hive.rows
import io.github.umitkacar.kovanz.isLow
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.pressesWithEnter
import io.github.umitkacar.kovanz.seesTheSightFree
import io.github.umitkacar.kovanz.several.ToSeveral.One
import io.github.umitkacar.kovanz.talk.AnswerTo
import io.github.umitkacar.kovanz.talk.AnswerTo.State
import io.github.umitkacar.kovanz.talk.Covered
import io.github.umitkacar.kovanz.talk.HerWords
import io.github.umitkacar.kovanz.talk.canBeCopied
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.timeText
import io.github.umitkacar.kovanz.turnsPages
import kotlinx.coroutines.delay

/**
 * One message to several agents: who gets it, the words, all of it once more, and then what became of it. A tap here becomes twenty
 * turns, so each step has a page of its own. [asksOwner] is the question of the phone's lock, for whoever has set the door; its answer
 * comes once. Null: there is no door.
 */
@Composable
internal fun SeveralPage(place: SeveralPlace, reading: HiveReading, asksOwner: ((answer: (Boolean) -> Unit) -> Unit)?, close: () -> Unit, open: (Session, Pane) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val choice = place.choice
    val isLive = reading.link == HiveReading.Link.LIVE
    // An old reading does not know who is there.
    LaunchedEffect(choice, reading.sessions, isLive) { if (isLive) choice?.update(reading.sessions) }
    LaunchedEffect(choice, lifecycle) { if (choice != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { place.reads() } }
    val now by rememberUpdatedState(reading)
    if (choice == null) {
        LaunchedEffect(place, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { place.answers.reads({ place.room.message?.askable.takeIf { !place.room.isSending } }, { now }) } }
        DisposableEffect(place) { onDispose { place.answers.leaves() } }
    }
    // Nothing is chosen and nothing was sent: there is nothing to show here.
    LaunchedEffect(choice, place.room.message) { if (choice == null && place.room.message == null) close() }
    val leaves = { place.leaves(); close() }
    BackHandler { if (choice == null) close() else if (choice.looksOnce) choice.writeAgain() else if (choice.isWriting) choice.chooseAgain() else leaves() }
    val pages = remember { PageKeys() }
    Box(Modifier.testTag("several").turnsPages(pages).fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
            when {
                choice == null -> Became(place, reading, close, open)
                choice.looksOnce -> OnceMore(place, choice, isLive, asksOwner, pages)
                choice.isWriting -> Write(place, choice)
                else -> Choose(choice, leaves)
            }
        }
        if (choice != null) TakenAway(choice)
    }
}

@Composable
private fun Head(words: String, modifier: Modifier = Modifier) = Text(words, modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, LocalPalette.current.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Note(words: String, modifier: Modifier = Modifier) = Text(words, modifier.padding(16.dp, 8.dp), LocalPalette.current.textSecondary, fontSize = 15.sp)

/** The buttons of a page, always at its foot and never under the words that they are about. */
@Composable
private fun Foot(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().background(LocalPalette.current.background).padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp), content = content)

private fun Choice.Person.name(): String = session.labels[pane.id] ?: cleanLine(pane.name)

/** The names of a page by their sessions, in the order of the hive. */
private fun LazyListScope.bySession(people: List<Choice.Person>, row: @Composable (Choice.Person) -> Unit) {
    val groups = people.groupBy { it.session.id }
    for ((id, hers) in groups) {
        item("head\n$id") { Head(cleanLine(hers.first().session.name)) }
        rows(hers, inset = 16.dp, key = { "pane\n$id\n${it.pane.id}" }, row = row)
    }
}

// Who gets it

@Composable
private fun ColumnScope.Choose(choice: Choice, leave: () -> Unit) {
    /** How often one more was asked for than fit. */ var refused by remember(choice) { mutableIntStateOf(0) }
    val number = choice.ticked.size
    Bar(stringResource(R.string.who_gets_the_message), leave)
    LazyColumn(Modifier.testTag("choose").weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
        // Not beside the title: in large letters it would take the whole of it. It stays when there is nothing to untick, or the rows would move.
        item("untick") { Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { Plain(stringResource(R.string.untick_all), Modifier.testTag("untick"), number > 0) { refused = 0; choice.untickAll() } } }
        bySession(choice.people) { one -> PersonLine(one) { isTicked -> if (choice.tick(one, isTicked)) refused = 0 else refused += 1 } }
    }
    val most = if (refused > 0 || choice.isTooMany || choice.isOneLeftOut && choice.isFull) stringResource(R.string.most_at_a_time, Choice.MOST) else ""
    Told("most-heard", most, refused)
    Foot {
        if (most.isNotEmpty()) Text(most, Modifier.testTag("most"), LocalPalette.current.honey, fontSize = 15.sp)
        HoneyButton(if (number == 0) stringResource(R.string.write_to_several) else pluralStringResource(R.plurals.write_to_agents, number, number), number > 0, Modifier.testTag("write")) { choice.write() }
    }
}

@Composable
private fun PersonLine(one: Choice.Person, tick: (Boolean) -> Unit) {
    val colors = LocalPalette.current
    Row(
        Modifier.testTag("person").fillMaxWidth().toggleable(one.isTicked, enabled = one.canBeTicked, role = Role.Checkbox, onValueChange = tick).heightIn(56.dp).padding(16.dp, 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            HerName(one.name())
            Text(stringResource(wordOf(one.gets)), color = colors.textSecondary, fontSize = 15.sp)
            if (one.gets.canBe) LastWordsOf(one.words)
        }
        Checkbox(one.isTicked, null, enabled = one.canBeTicked, colors = CheckboxDefaults.colors(checkedColor = colors.honey, uncheckedColor = colors.textSecondary, checkmarkColor = colors.background))
    }
}

/** Her last sentence. Of a question nothing is left out: the person ticks her with it before their eyes. */
@Composable
private fun LastWordsOf(words: LastWords?) {
    val colors = LocalPalette.current
    if (words == null) return Text(stringResource(R.string.last_words_are_read), color = colors.textSecondary, fontSize = 13.sp)
    val text = words.text ?: return Text(stringResource(R.string.last_words_not_read), color = colors.honey, fontSize = 13.sp)
    if (words.isQuestion) Text(stringResource(if (words.asks) R.string.she_ended_with_a_question else R.string.last_words_not_read), color = colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    if (text.isNotBlank()) Text(sentence(TalkText.clean(text), words.isQuestion), color = colors.textPrimary, fontSize = 13.sp, maxLines = if (words.isQuestion) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
}

/** The lines with a question mark, or else the last line that has a letter: the end of a block of code has none. */
internal fun sentence(text: String, isQuestion: Boolean): String {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val asked = if (isQuestion) lines.filter { line -> line.any { it in LastWords.marks } } else emptyList()
    return if (asked.isEmpty()) (lines.lastOrNull { it.any(Char::isLetterOrDigit) } ?: lines.lastOrNull()).orEmpty() else asked.joinToString("\n")
}

private fun wordOf(gets: Gets): Int = when (gets) {
    Gets.AT_ONCE -> R.string.gets_it_at_once
    Gets.WHEN_FREE -> R.string.gets_it_when_free
    Gets.ASKS -> R.string.she_asks_and_gets_nothing
    Gets.IN_DOUBT -> R.string.earlier_one_in_doubt
    Gets.NOT_FROM_HERE -> R.string.cannot_be_written_to
    Gets.ENDED -> R.string.has_ended_and_gets_nothing
}

// The words

/** Nothing is sent from here. The button closes the keyboard and leads to the page where all of it stands once more. */
@Composable
private fun ColumnScope.Write(place: SeveralPlace, choice: Choice) {
    val colors = LocalPalette.current
    val focus = LocalFocusManager.current
    val number = choice.ticked.size
    val name = stringResource(R.string.your_message_to_several)
    val shape = RoundedCornerShape(24.dp)
    val not = NotForSeveral.of(place.draft)
    fun goesOn() { if (NotForSeveral.of(place.draft) == null) { focus.clearFocus(); choice.lookOnce() } }
    @Composable fun Title() = Bar(pluralStringResource(R.plurals.write_to_agents, number, number), choice::chooseAgain)
    @Composable fun Field(modifier: Modifier) = BasicTextField(
        place.draft, { place.draft = it }, modifier.testTag("words").fillMaxWidth().padding(16.dp, 8.dp).background(colors.cellFill, shape).border(1.dp, colors.cellStroke.copy(alpha = 0.7f), shape).semantics { contentDescription = name }.pressesWithEnter(focus, ::goesOn),
        textStyle = TextStyle(colors.textPrimary, 17.sp), cursorBrush = SolidColor(colors.honey), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
    ) { letters ->
        Box(Modifier.padding(18.dp, 14.dp)) {
            if (place.draft.isEmpty()) Text(name, Modifier.clearAndSetSemantics {}, colors.textSecondary, fontSize = 17.sp)
            letters()
        }
    }
    @Composable fun WhyNot() = when (not) {
        NotForSeveral.COMMAND -> Text(stringResource(R.string.several_not_a_command), Modifier.testTag("why-not"), colors.honey, fontSize = 15.sp)
        NotForSeveral.SHORT -> Text(stringResource(R.string.several_too_short), Modifier.testTag("why-not"), colors.textSecondary, fontSize = 15.sp)
        NotForSeveral.EMPTY, null -> Unit
    }
    val isLarge = hasLargeLetters()
    // Between the keyboard and large letters the title and the reason would leave nothing of the field.
    if (isLarge) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
        Title()
        Field(Modifier.heightIn(min = 160.dp))
        Box(Modifier.padding(16.dp, 8.dp)) { WhyNot() }
    } else {
        if (!isShortOfRoom()) Title()
        Field(Modifier.weight(1f))
    }
    Foot {
        if (!isLarge) WhyNot()
        HoneyButton(stringResource(R.string.who_gets_it, number), not == null, Modifier.testTag("once-more"), ::goesOn)
    }
}

// All of it once more

/** When it was written is the moment of the press, and not that of the picture. */
@Composable
private fun writtenNow(): () -> String {
    val phone = LocalContext.current
    val texts = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    return { texts.getString(R.string.written_to_several, timeText(phone, locale, System.currentTimeMillis())) }
}

@Composable
private fun ColumnScope.OnceMore(place: SeveralPlace, choice: Choice, isLive: Boolean, asksOwner: ((answer: (Boolean) -> Unit) -> Unit)?, pages: PageKeys) {
    val colors = LocalPalette.current
    val number = choice.ticked.size
    val written = writtenNow()
    fun send() = place.send(written())
    var isAsking by remember { mutableStateOf(false) }
    val isLiveNow by rememberUpdatedState(isLive)
    /** What the person says yes to: who gets it, and what each of them has said. */
    fun agreed() = choice.ticked.map { it.agent to it.words }
    /** Whoever has gone on may have asked something meanwhile. */
    fun areRead() = choice.ticked.all { it.isRead }
    /** Why the button did not take a touch or a key. */ var held by remember { mutableStateOf<NotAllowed?>(null) }
    // The names and what they have said are what the yes is for. No other app covers them.
    NoForeignWindows()
    Bar(stringResource(R.string.message_to_several), choice::writeAgain)
    val list = rememberLazyListState()
    pages.Turns(list)
    LazyColumn(Modifier.testTag("once").weight(1f).fillMaxWidth().seesTheSightFree { held = null }, list, contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
        item("words") { Words(place.draft.trim()) }
        item("each") { Note(stringResource(R.string.each_works_on_it)) }
        bySession(choice.names) { one -> OnceMoreLine(one) }
    }
    val notKept = if (place.isNotKept) stringResource(R.string.not_sent_not_kept) else ""
    Told("not-kept-heard", notKept)
    Foot {
        if (notKept.isNotEmpty()) Text(notKept, Modifier.testTag("not-kept"), colors.danger, fontSize = 15.sp)
        held?.let { Covered(it) }
        // It begins anew with each other name and with new words: whoever was about to press has read the old ones.
        val counts = hasStoodAMoment(agreed())
        HoneyButton(pluralStringResource(R.plurals.send_to_agents, number, number), counts && isLive && number > 0 && areRead() && !isAsking && place.room.canReplace, Modifier.testTag("send-to-all").allowsOnlyInSight { held = it }) {
            held = null
            if (asksOwner == null) send()
            else {
                isAsking = true
                // The yes is for those whom the person has seen. Is one of them lost meanwhile, the page says who, and they press again.
                val those = agreed()
                asksOwner { isYes -> isAsking = false; if (isYes && isLiveNow && agreed() == those && areRead()) send() }
            }
        }
    }
}

/** Whoever lost her tick meanwhile stays in her place, with the reason. */
@Composable
private fun OnceMoreLine(one: Choice.Person) {
    val colors = LocalPalette.current
    Column(Modifier.testTag("name").fillMaxWidth().semantics(mergeDescendants = true) {}.heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(2.dp)) {
        HerName(one.name())
        if (one.isTicked) Text(stringResource(if (one.isRead) wordOf(one.gets) else R.string.last_words_are_read), color = colors.textSecondary, fontSize = 15.sp)
        else Text(whyNot(one), color = colors.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (one.gets.canBe) LastSentenceOf(one)
    }
}

/** The yes is for what each has said, and not for names alone. A question stands at the end of a line, so a long one is cut at its beginning. */
@Composable
private fun LastSentenceOf(one: Choice.Person) {
    val words = one.words ?: return
    val colors = LocalPalette.current
    // Of words that are cut the last line is not her last.
    if (words.text == null || words.isQuestion && !words.asks) { if (one.isTicked) Text(stringResource(R.string.last_words_not_read), color = colors.honey, fontSize = 13.sp); return }
    val line = sentence(TalkText.clean(words.text), words.asks).lines().last()
    if (line.isNotEmpty()) Text(line, Modifier.testTag("last-sentence"), colors.textPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.StartEllipsis)
}

@Composable
private fun whyNot(one: Choice.Person): String {
    // What holds her back now, or else what it was when she lost the tick.
    val gets = one.gets.takeIf { !it.canBe } ?: one.lost?.gets?.takeIf { !it.canBe }
    return stringResource(if (gets != null) wordOf(gets) else if (one.lost?.words?.asks == true) R.string.she_ended_with_a_question else R.string.last_words_not_read)
}

/** Said once for each: a tick that goes away by itself is seen by nobody who does not look at that line. */
@Composable
private fun TakenAway(choice: Choice) {
    val lost = choice.people.filter { it.hasLostIt }.map { it.name() }
    Told("lost", if (lost.isEmpty()) "" else stringResource(R.string.no_longer_ticked, lost.joinToString()))
}

/** For the ear alone. It stands there before there is anything to say: what comes together with its region is often not said. [again]: the same words count once more. */
@Composable
private fun Told(tag: String, words: String, again: Any = Unit) {
    var said by remember { mutableStateOf("") }
    LaunchedEffect(words, again) { says(said, words) { said = it } }
    Region(tag, said)
}

/** The same words twice are no change, and then the ear gets nothing the second time. So the place is empty for a moment in between. */
internal suspend fun says(before: String, words: String, put: (String) -> Unit) {
    if (before.isNotEmpty()) { put(""); delay(EMPTY_MS) }
    put(words)
    if (words.isNotEmpty()) { delay(SAID_MS); put("") }
}

@Composable
internal fun Region(tag: String, said: String) = Box(Modifier.testTag(tag).size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; if (said.isNotEmpty()) contentDescription = said })

@Composable
private fun Words(text: String, modifier: Modifier = Modifier) = LocalPalette.current.let { colors ->
    Text(TalkText.clean(text), modifier.testTag("all-words").fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.cellFill).padding(16.dp), colors.textPrimary, fontSize = 17.sp)
}

// What became of it

/** Heard at the press, at the end, and after a taking back, and not with each answer. It stands beside all pages of the hive: whoever goes on in the app has to hear when they can leave it. */
@Composable
internal fun Heard(room: SeveralRoom) {
    val now by rememberUpdatedState(room.message?.let { inOneSentence(room, it) }.orEmpty())
    var said by remember(room) { mutableStateOf("") }
    val before = remember(room) { room.ends }
    LaunchedEffect(room, room.isSending, room.ends) {
        if (!room.isSending && room.ends == before) return@LaunchedEffect
        says(said, now) { said = it }
    }
    Region("heard", said)
}

@Composable
private fun inOneSentence(room: SeveralRoom, message: ToSeveral): String =
    if (room.isSending) message.ones.size.let { pluralStringResource(R.plurals.sending_to_agents, it, it) } + " " + stringResource(R.string.keep_the_app_open)
    else {
        val about = howItStands(room, message) + " " + stringResource(aboutTheBack(room, message) ?: afterwards(room))
        if (room.isWishNotWritten) about + " " + stringResource(R.string.taking_back_not_written) else about
    }

private fun aboutTheBack(room: SeveralRoom, message: ToSeveral): Int? = when (room.back) {
    SeveralRoom.Back.NOT_ALL -> R.string.not_all_taken_back.takeIf { !room.isSettled || message.inDoubt > 0 }
    SeveralRoom.Back.NOTHING -> R.string.nothing_taken_back
    SeveralRoom.Back.NOT_AWAY -> R.string.it_was_not_removed
    SeveralRoom.Back.NOT_KEPT -> R.string.it_was_not_hidden
    SeveralRoom.Back.NOT_DELETED -> R.string.it_was_not_deleted
    null -> null
}

/** What the person can do now, or why it stopped. Whoever is taken back is asked for by the phone, one after the other. */
private fun afterwards(room: SeveralRoom): Int = if (room.isSending || room.isTakingBack) R.string.keep_the_app_open else when (room.stopped) {
    // Each look asks again, and only while the app is open.
    null -> if (room.asksOn) R.string.keep_the_app_open else R.string.you_can_leave_now
    SeveralRoom.Stop.LEFT -> R.string.keep_the_app_open
    SeveralRoom.Stop.NO_LINE -> R.string.computer_does_not_answer
    // Somebody has it or may have it: that nothing was sent is not true then, and all of it would go once more.
    SeveralRoom.Stop.CLOCK -> if (room.hasBegun) R.string.rest_not_sent_clock else R.string.not_sent_clock
    SeveralRoom.Stop.TAKEN_OFF -> R.string.computer_took_the_phone_off
    SeveralRoom.Stop.NOT_KEPT -> if (room.hasBegun) R.string.rest_not_sent_not_kept else R.string.not_sent_not_kept
}

/** One line about all of them. Whoever did not get it comes first. */
@Composable
internal fun howItStands(room: SeveralRoom, message: ToSeveral): String {
    if (room.isSending) return stringResource(R.string.sending_so_many, message.gone.coerceAtLeast(1), message.ones.size)
    val parts = mutableListOf<String>()
    @Composable fun part(words: Int, number: Int) { if (number > 0) parts += pluralStringResource(words, number, number) }
    if (room.stopped != null) {
        part(R.plurals.stopped_before, room.left)
        part(R.plurals.so_many_will_not, message.hasNot - room.left)
    } else part(R.plurals.so_many_did_not, message.hasNot)
    part(R.plurals.so_many_not_certain, message.inDoubt)
    part(R.plurals.so_many_have_it, message.has)
    val waiting = message.waiting
    if (waiting.isNotEmpty()) parts += pluralStringResource(R.plurals.so_many_wait, waiting.size, waiting.size, timeText(waiting.maxOf { it.untilMs }))
    part(R.plurals.so_many_taken_back, message.takenBack)
    return parts.joinToString(" ")
}

@Composable
private fun ColumnScope.Became(place: SeveralPlace, reading: HiveReading, close: () -> Unit, open: (Session, Pane) -> Unit) {
    val room = place.room
    val message = room.message ?: return
    val there = reading.sessions.flatMap { session -> session.panes.mapNotNull { pane -> pane.reach?.agent?.let { it to (session to pane) } } }.toMap()
    val answers = place.answers
    // Whoever did not get it comes first, once the calls have ended. Once more when all talks were read and there are words. A row leads to her page, so none moves away with an answer behind that.
    val hasWords = answers.isWhole && message.ones.any { answers.answer(it.id)?.words?.isNotEmpty() == true }
    val order = remember(message.sentMs, room.isSending, hasWords) { (if (room.isSending) message.ones else message.ones.sortedBy { rank(it, answers) }).map { it.id } }
    val byId = message.ones.associateBy { it.id }
    Bar(stringResource(R.string.message_to_several), close)
    // At the end the order changes once, and with each button that comes or goes above them the rows move. That also may lie under a finger.
    val asked = if (message.text == null) answers.asked(order) else null
    // What they said and how they stand decides how high each row is, and the card above them in large letters.
    val heights = message.ones.map { one -> answers.answer(one.id)?.let { Triple(it.state, it.isShared, it.words.size) } ?: answers[one.id] }
    val leads = hasStoodAMoment(listOf(asked == null, answers.isWhole, reading.isOld, room.isSending, room.left, message.waiting.size, room.back, message.text == null, place.draft.isBlank(), order, heights)) && !room.isSending
    // In large letters or on a phone on its side card and buttons would take the whole page. There they go with the names, before them: nothing says that buttons stand behind twenty.
    val isTight = hasLargeLetters() || isLow()
    LazyColumn(Modifier.testTag("became").weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
        // Always there and never empty: a list stays at the row that stood first in it, and what comes above that would not be seen.
        item("head") {
            Column(Modifier.testTag("above-the-rows").fillMaxWidth().heightIn(min = 1.dp)) {
                if (reading.isOld) Box(Modifier.padding(bottom = 12.dp)) { OldReading(reading, helps = false) }
                asked?.let { WhatIAsked(it, message.sentMs) }
            }
        }
        if (isTight) item("card") { Foot { Card(place, message); if (!room.isSending) Ways(place, message, reading, there) } }
        rows(order.mapNotNull { byId[it] }, inset = 16.dp, key = { it.id.toString() }) { one ->
            val her = there[one.agent]
            Column {
                BecameLine(her?.let { (session, pane) -> session.labels.getValue(pane.id) } ?: stringResource(if (reading.isRead && reading.isWithout(one.agent)) R.string.an_agent_that_has_ended else R.string.an_agent_that_cannot_be_read), wordsAbout(one, answers) ?: becameOf(one, room.isSending), isGood(one, answers), her?.takeIf { leads }?.let { (session, pane) -> { open(session, pane) } })
                answers.answer(one.id)?.let { HerAnswer(it) }
            }
        }
        // They stand in no other place, and can be copied from here.
        message.text?.let { text -> item("words") { SelectionContainer { Words(text, Modifier.padding(top = 16.dp).canBeCopied(text)) } } }
    }
    if (!isTight) Foot {
        Card(place, message)
        if (!room.isSending) Ways(place, message, reading, there)
    }
}

@Composable
private fun Card(place: SeveralPlace, message: ToSeveral) {
    val room = place.room
    val colors = LocalPalette.current
    Column(Modifier.testTag("card").fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Text(howItStands(room, message), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        inAll(place.answers, message)?.let { Text(it, Modifier.testTag("answered"), colors.textPrimary, fontSize = 15.sp) }
        // The computer has no sign for whoever was stopped, and half a sentence looks like a whole one.
        if (message.ones.any { place.answers.answer(it.id)?.state == State.ANSWERED }) Text(stringResource(R.string.what_answered_means), Modifier.testTag("what-answered-means"), colors.textSecondary, fontSize = 13.sp)
        Text(stringResource(afterwards(room)), color = colors.textSecondary, fontSize = 15.sp)
        // Else whoever did not get it stands there alone, and the text seems to be gone.
        if (!room.isSending && message.text == null && message.isInTheField && place.draft.isNotBlank() && message.ones.any { it.isFree }) Text(stringResource(R.string.your_text_is_kept), Modifier.testTag("kept"), colors.textSecondary, fontSize = 15.sp)
        aboutTheBack(room, message)?.let { Text(stringResource(it), Modifier.testTag("not-back"), colors.honey, fontSize = 15.sp) }
        if (room.isWishNotWritten) Text(stringResource(R.string.taking_back_not_written), Modifier.testTag("not-written"), colors.honey, fontSize = 15.sp)
    }
}

/** What can be done now. The buttons come where that of the page before was. */
@Composable
private fun Ways(place: SeveralPlace, message: ToSeveral, reading: HiveReading, there: Map<AgentId, Pair<Session, Pane>>) {
    val room = place.room
    val left = room.left
    val counts = hasStoodAMoment(left) && !room.isTakingBack
    val written = writtenNow()
    /** Why the button for the rest did not take a touch or a key. */ var held by remember(left) { mutableStateOf<NotAllowed?>(null) }
    // It begins their turns, and their names stand above it.
    if (left > 0) NoForeignWindows()
    held?.let { Covered(it) }
    if (left > 0) HoneyButton(if (left == 1) stringResource(R.string.send_to_the_last) else stringResource(R.string.send_to_the_rest, left), counts, Modifier.testTag("rest").allowsOnlyInSight { held = it }) { held = null; place.go(written()) }
    val waiting = message.waiting.size
    if (waiting > 0) Plain(if (waiting == 1) stringResource(R.string.take_back_the_last) else stringResource(R.string.take_back_the_waiting, waiting), Modifier.testTag("take-back"), counts) { place.takeBack() }
    // The words are in the field again, or can come there: nobody waits for them any more.
    else if (message.canChange || message.isInTheField && place.draft.isNotBlank() && message.ones.any { it.isFree && it.agent in there }) Plain(stringResource(R.string.change_the_message), Modifier.testTag("change"), counts) { place.changes(reading.sessions) }
    Plain(stringResource(R.string.put_away), Modifier.testTag("put-away"), counts) { place.putAway() }
    if (waiting > 0) Text(stringResource(R.string.those_that_wait_still_go), color = LocalPalette.current.textSecondary, fontSize = 13.sp)
}

/** Whoever needs the person comes first, then the words to read. */
private fun rank(one: One, answers: Answers): Int = when {
    one.isInDoubt -> 1
    one.end is ToSeveral.End.Waits -> 6
    one.end == ToSeveral.End.Has -> when (answers.answer(one.id)?.state) {
        State.ASKS, State.FAILED -> 2
        State.ANSWERED -> if (answers.isNew(one.id)) 3 else 4
        State.SHARED, State.WENT_ON -> 5
        else -> 7
    }
    one.end == ToSeveral.End.TakenBack -> 8
    else -> 0
}

// What they have said to it

/** Null: she does not have it, or nobody has looked yet. It never says that she has done it, and it bears no tick. */
@Composable
private fun wordsAbout(one: One, answers: Answers): String? {
    if (one.end != ToSeveral.End.Has) return null
    val answer = when (val found = answers[one.id] ?: return null) {
        is Answers.Found.Told -> found.answer
        Answers.Found.BegunAnew -> return stringResource(R.string.no_answer_begun_anew)
        Answers.Found.NotRead -> return stringResource(R.string.her_answer_was_not_read)
    }
    val words = stringResource(when (answer.state) {
        // The computer says that she has it, and more is not known.
        State.NOT_THERE -> R.string.she_has_it
        State.NOT_YET -> R.string.has_it_and_no_word_yet
        State.AT_WORK -> R.string.at_work
        State.SO_FAR -> R.string.at_work_so_far
        State.PERHAPS_MORE -> R.string.so_far_she_wrote
        State.SHARED -> return stringResource(R.string.another_message_came_before)
        State.ANSWERED -> if (answers.isNew(one.id)) R.string.has_answered_now else R.string.has_answered
        State.WITHOUT_WORDS -> R.string.rests_without_a_word
        State.ASKS -> R.string.asks_you
        State.FAILED -> R.string.stopped_at_an_error
        State.WENT_ON -> R.string.then_the_talk_went_on
    })
    if (!answer.isShared || answer.words.isEmpty()) return words
    val shared = stringResource(R.string.another_message_came_before)
    // What leads over to her words stands next to them.
    return if (answer.state == State.ASKS || answer.state == State.FAILED) words + "\n" + shared else shared + "\n" + words
}

private fun isGood(one: One, answers: Answers): Boolean = when (val found = answers[one.id].takeIf { one.end == ToSeveral.End.Has }) {
    null -> one.end == ToSeveral.End.Has || one.end is ToSeveral.End.Waits
    is Answers.Found.Told -> found.answer.state != State.ASKS && found.answer.state != State.FAILED
    Answers.Found.BegunAnew, Answers.Found.NotRead -> false
}

/** Null: nobody has looked at any of them yet. */
@Composable
private fun inAll(answers: Answers, message: ToSeveral): String? {
    if (!answers.isWhole) return null
    val states = message.ones.filter { it.end == ToSeveral.End.Has }.ifEmpty { return null }.map { answers.answer(it.id)?.state }
    val answered = states.count { it == State.ANSWERED }
    val ask = states.count { it == State.ASKS }
    val work = states.count { it == State.AT_WORK || it == State.SO_FAR }
    return listOfNotNull(
        stringResource(R.string.so_many_have_answered, answered, message.ones.size),
        if (ask > 0) pluralStringResource(R.plurals.so_many_ask_you, ask, ask) else null,
        if (work > 0) pluralStringResource(R.plurals.so_many_at_work, work, work) else null,
    ).joinToString("\n") // Not each of them ends like a sentence.
}

/** After hours nobody knows any more what it was, and the phone has not kept it. So it comes out of the talk of whoever has it. */
@Composable
private fun WhatIAsked(item: TalkItem, sentMs: Long) {
    val colors = LocalPalette.current
    var showsAll by rememberSaveable(item.said.toString()) { mutableStateOf(false) }
    var isTooLong by remember(item.said) { mutableStateOf(false) }
    Column(Modifier.testTag("what-i-asked").fillMaxWidth().padding(16.dp, 0.dp, 16.dp, 12.dp), Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.your_message_at, timeText(sentMs)), color = colors.textSecondary, fontSize = 13.sp)
        val text = remember(item.said) { TalkText.clean(item.text.orEmpty()).trim() }
        Text(text, Modifier.testTag("asked-words"), colors.textPrimary, fontSize = 15.sp, maxLines = if (showsAll) Int.MAX_VALUE else if (hasLargeLetters()) 6 else 2, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!showsAll) isTooLong = it.hasVisualOverflow })
        if (showsAll && item.isCut) Text(stringResource(R.string.rest_is_too_long), color = colors.textSecondary, fontSize = 13.sp)
        if (showsAll || isTooLong || item.isCut) Plain(stringResource(if (showsAll) R.string.show_less else R.string.show_all_of_it), Modifier.testTag("all-i-asked"), inset = 0.dp) { showsAll = !showsAll }
    }
}

/** Her last words to it, and all of them on a press. Nothing can be allowed or sent from here: a question of hers has its card in her talk. */
@Composable
private fun HerAnswer(answer: AnswerTo) {
    val last = answer.words.lastOrNull() ?: return
    val colors = LocalPalette.current
    var showsAll by rememberSaveable(answer.message) { mutableStateOf(false) }
    var isTooLong by remember(last.id) { mutableStateOf(false) }
    Column(Modifier.testTag("her-answer").fillMaxWidth().padding(16.dp, 0.dp, 16.dp, 12.dp), Arrangement.spacedBy(6.dp)) {
        if (showsAll && answer.words.size > MOST_SHOWN) Text(stringResource(R.string.what_stood_before_is_in_her_talk), Modifier.testTag("more-in-her-talk"), colors.textSecondary, fontSize = 13.sp)
        if (showsAll) for (one in answer.words.takeLast(MOST_SHOWN)) {
            HerWords(one.text.orEmpty())
            if (one.isCut) Text(stringResource(R.string.rest_is_too_long), color = colors.textSecondary, fontSize = 13.sp)
        } else {
            val text = remember(last.id) { TalkText.clean(last.text.orEmpty()).trim() }
            Text(text, color = colors.textPrimary, fontSize = 15.sp, maxLines = LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { isTooLong = it.hasVisualOverflow })
            val asks = remember(last.id) { hasQuestion(text) }
            // A question stands at the end, and there the words are cut.
            if (isTooLong && asks) {
                Text(stringResource(R.string.a_question_is_in_it), color = colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(sentence(text, isQuestion = true), Modifier.testTag("her-question"), colors.textPrimary, fontSize = 15.sp)
            }
        }
        if (showsAll || isTooLong || last.isCut || answer.words.size > 1) Plain(stringResource(if (showsAll) R.string.show_less else R.string.show_all_of_it), Modifier.testTag("all-of-it"), inset = 0.dp) { showsAll = !showsAll }
    }
}
/** Of an answer that is not opened. */
private const val LINES = 8
/** A long turn has hundreds of them, and here all stand in one row of the list. */
private const val MOST_SHOWN = 10
/** A mark at the end of a word. In an address it stands before one. */
internal fun hasQuestion(text: String): Boolean = question.containsMatchIn(text)
private val question = Regex("[?？؟][^\\p{L}\\p{N}\\s?？؟]*(\\s|$)")

@Composable
private fun becameOf(one: One, isSending: Boolean): String = when (val end = one.end) {
    null -> stringResource(if (!one.tried) R.string.did_not_get_it_yet else if (isSending) R.string.on_its_way else R.string.not_certain_look_at_her)
    ToSeveral.End.Has -> stringResource(R.string.she_has_it)
    is ToSeveral.End.Waits -> stringResource(R.string.waits_there_until, timeText(end.untilMs))
    ToSeveral.End.TakenBack -> stringResource(R.string.taken_back_from_her)
    is ToSeveral.End.Back -> stringResource(when (end.why) {
        Kept.Why.LATE -> R.string.came_back_late
        Kept.Why.ENDED -> R.string.not_sent_ended
        Kept.Why.CLEARED -> R.string.came_back_cleared
        Kept.Why.SPOKEN -> R.string.came_back_spoken
        Kept.Why.REFUSED -> R.string.came_back_refused
        Kept.Why.NO_FILE -> R.string.not_sent_bad_text
        Kept.Why.DROPPED -> R.string.taken_back_from_her
        Kept.Why.UNCERTAIN -> R.string.not_certain_look_at_her
    })
    is ToSeveral.End.Not -> stringResource(when (end.why) {
        ToSeveral.Why.ENDED -> R.string.not_sent_ended
        ToSeveral.Why.CHANGED -> R.string.not_sent_changed
        ToSeveral.Why.BAD_TEXT -> R.string.not_sent_bad_text
        ToSeveral.Why.NOT_READY -> R.string.did_not_get_it_yet
        ToSeveral.Why.LATE -> R.string.too_late_for_her
    })
}

@Composable
private fun BecameLine(name: String, words: String, isGood: Boolean, open: (() -> Unit)?) {
    val colors = LocalPalette.current
    Row(Modifier.testTag("one").fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open)).semantics(mergeDescendants = true) { heading() }.heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            HerName(name)
            Text(words, color = if (isGood) colors.textSecondary else colors.honey, fontSize = 15.sp)
        }
        // Its place is kept, so that no line breaks anew when the row begins to lead somewhere.
        Box(Modifier.size(16.dp)) { if (open != null) Icon(painterResource(R.drawable.ic_arrow), null, Modifier.testTag("leads").size(16.dp), colors.textSecondary.copy(alpha = 0.5f)) }
    }
}

@Composable
private fun Plain(words: String, modifier: Modifier = Modifier, isOn: Boolean = true, /** None in a row, where it stands under words. */ inset: Dp = 12.dp, press: () -> Unit) = Box(modifier.alpha(if (isOn) 1f else 0.45f).clickable(isOn, role = Role.Button, onClick = press).heightIn(48.dp).padding(horizontal = inset), Alignment.Center) {
    Text(words, color = LocalPalette.current.honey, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

/** At the head of the hive, of the list and of the search, until the person puts it away. It leads to the names. It is no live region, or it would speak with each of them. */
@Composable
internal fun SeveralRow(room: SeveralRoom, open: () -> Unit) {
    val message = room.message ?: return
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.testTag("to-several").padding(16.dp, 4.dp).fillMaxWidth().clip(shape).background(colors.cellFill).border(1.dp, if (room.stopped != null) colors.honey else colors.cellStroke.copy(alpha = 0.45f), shape).clickable(role = Role.Button, onClick = open).heightIn(48.dp).padding(16.dp, 10.dp), Arrangement.spacedBy(2.dp)) {
        // The ear gets all of it.
        Text(howItStands(room, message), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (room.isSending) Text(stringResource(R.string.keep_the_app_open), color = colors.textSecondary, fontSize = 13.sp)
    }
}

/** Every agent of the computer, under her session. */
internal fun everybodyIn(sessions: List<Session>): List<Pair<Session, List<Pane>>> = sessions.map { it to it.panes.filter(Pane::isAgent) }.filter { (_, panes) -> panes.isNotEmpty() }

/** Whether the way to several is worth its place among [them]. Once it [hasStood] it stays as long as there are two and one of them can get it. A window that stands in two sessions counts once. */
internal fun isWorthAWay(them: List<Pair<Session, List<Pane>>>, hasStood: Boolean): Boolean {
    val each = them.flatMap { (_, panes) -> panes }.distinctBy { it.reach?.agent ?: it.id }
    val canGetIt = each.count { Gets.of(it, isInDoubt = false).canBe }
    return canGetIt >= 2 || hasStood && each.size >= 2 && canGetIt == 1
}

/** The way in, above the rows of the search. Null: nobody among them can get one, or the computer is an older one. */
internal fun HiveSearch.Found.forSeveral(): List<Pair<Session, List<Pane>>>? =
    sections.map { it.session to it.agents }.filter { (_, panes) -> panes.isNotEmpty() }.takeIf { all -> all.any { (_, panes) -> panes.any { Gets.of(it, isInDoubt = false).canBe } } }

@Composable
internal fun WayToSeveral(isAsked: Boolean, found: List<Pair<Session, List<Pane>>>, choose: () -> Unit) {
    val number = found.sumOf { (_, panes) -> panes.count { Gets.of(it, isInDoubt = false).canBe } }
    val colors = LocalPalette.current
    Column(Modifier.testTag("way-to-several").fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.cellFill).clickable(role = Role.Button, onClick = choose).heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.Center) {
        Text(if (isAsked) stringResource(R.string.write_to_these, number) else stringResource(R.string.write_to_several), color = colors.honey, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (number > Choice.MOST) Text(stringResource(R.string.most_at_a_time, Choice.MOST), color = colors.textSecondary, fontSize = 13.sp)
    }
}

/** The page asks to keep the app open, and many phones go dark after half a minute. A computer that never answers does not keep the glass lit for ever. */
@Composable
internal fun HoldsTheScreen(isAtWork: Boolean) {
    if (!isAtWork) return
    val view = LocalView.current
    var isLong by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(LONGEST_MS); isLong = true }
    if (!isLong) DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
}

private const val LONGEST_MS = 180_000L
/** Long enough to be said, and then the ear does not find it on its way through the page. */
private const val SAID_MS = 5_000L
/** Several pictures long, or whoever reads the screen never finds it empty. */
private const val EMPTY_MS = 100L
