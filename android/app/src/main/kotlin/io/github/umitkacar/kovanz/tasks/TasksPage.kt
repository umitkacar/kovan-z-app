package io.github.umitkacar.kovanz.tasks

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OneLine
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Under
import io.github.umitkacar.kovanz.Waiting
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkFile
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.hive.CellBee
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.Pulled
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.liesAbove
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.link.SameProjectLines
import io.github.umitkacar.kovanz.link.withCode
import io.github.umitkacar.kovanz.pressesWithEnter
import io.github.umitkacar.kovanz.share.Pasted
import io.github.umitkacar.kovanz.share.Takes
import io.github.umitkacar.kovanz.share.rememberLanding
import io.github.umitkacar.kovanz.share.rememberWords
import io.github.umitkacar.kovanz.share.takesWhatIsPasted
import io.github.umitkacar.kovanz.talk.CommandsPage
import io.github.umitkacar.kovanz.talk.FileChoice
import io.github.umitkacar.kovanz.talk.FileTray
import io.github.umitkacar.kovanz.talk.FileWays
import io.github.umitkacar.kovanz.talk.FilesOf
import io.github.umitkacar.kovanz.talk.LocalSentences
import io.github.umitkacar.kovanz.talk.NotSaved
import io.github.umitkacar.kovanz.talk.QuotedNote
import io.github.umitkacar.kovanz.talk.landsHere
import io.github.umitkacar.kovanz.talk.leftOutWords
import io.github.umitkacar.kovanz.talk.offers
import io.github.umitkacar.kovanz.talk.rememberFileChoice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What the hive has to do: a sentence for an agent, in one of the folders of the computer (TasksView of the iPhone app). The list,
 * a new task and one task are here; [open] leads to the page of an agent.
 *
 * The [room] has to outlive a turn of the phone: it holds the id of a task that may have arrived. [last] is the project of the
 * last task, kept by whoever shows this page.
 */
@Composable
fun TasksPage(
    room: TaskRoom, reading: HiveReading, /** Whether this phone may write to the computer. */ mayGive: Boolean, last: String?, chose: (String) -> Unit,
    open: (Session, Pane, String) -> Unit, close: () -> Unit,
) {
    var isWriting by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // Here and not in the page of a new task: whoever wishes one from outside gets the field, also where the list was left open over it.
    val showsSentences = rememberSaveable { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<RemoveResult?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Above the pages: a task that is on its way is not broken off by going back to the list.
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(room, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                room.refresh()
                now = System.currentTimeMillis()
                delay(EVERY_MS)
            }
        }
    }
    DisposableEffect(room, lifecycle) {
        // Android may end the app while the person chooses a photo, and the person may wipe it away.
        val stops = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) room.save() }
        lifecycle.addObserver(stops)
        onDispose { lifecycle.removeObserver(stops); room.save() }
    }
    val canGive = mayGive && room.phase == TaskRoom.Phase.LIVE && room.projects.isNotEmpty()
    LaunchedEffect(room, room.wantsNew, canGive) {
        if (!room.wantsNew || !canGive) return@LaunchedEffect
        // A task that is on its way empties the field when it has arrived. New words wait for that.
        snapshotFlow { room.giving }.first { it != TaskRoom.Giving.Sending }
        // And until the person has seen that nobody knows whether it did.
        if (room.holdsMore) {
            showsSentences.value = false
            opened = null
            isWriting = true
            room.settles()
        }
        room.begins()
        showsSentences.value = false
        opened = null
        isWriting = true
    }
    val remove = { task: Task -> scope.launch { trouble = room.remove(task); if (trouble == null && opened == task.id) opened = null }; Unit }
    val shown = opened
    // Whoever comes back from a task stands where they were in the list, and whoever has given one sees it.
    val place = rememberLazyListState()
    when {
        isWriting -> NewTask(room, reading, last, showsSentences, { isWriting = false }) { project ->
            chose(project)
            scope.launch { if (room.give(Pasted.leaving(room.text, room.pasted), project)) { place.requestScrollToItem(0); isWriting = false; room.refresh() } }
        }
        shown != null -> OneTask(room, shown, reading, now, mayGive, remove, open) { opened = null }
        else -> TaskList(room, reading, now, place, canGive, mayGive, { isWriting = true }, { opened = it.id }, remove) { room.leaves(); close() }
    }
    val why = trouble
    val leftOut = room.leftOut
    when {
        why != null -> Told(stringResource(R.string.not_now), stringResource(why.sentence)) { trouble = null }
        room.isUnread -> Told(stringResource(R.string.file_cannot_be_read), stringResource(R.string.file_may_be_too_large)) { room.isUnread = false }
        leftOut != null -> Told(null, leftOutWords(leftOut)) { room.leftOut = null }
        room.notArrived > 0 -> Told(null, pluralStringResource(R.plurals.files_not_arrived, room.notArrived, room.notArrived)) { room.notArrived = 0 }
    }
}

/** One word over the page. It goes when the person has read it. */
@Composable
private fun Told(title: String?, words: String, close: () -> Unit) {
    val colors = LocalPalette.current
    AlertDialog(
        onDismissRequest = close, confirmButton = { Plain(stringResource(R.string.ok), press = close) },
        title = title?.let { { Text(it, fontSize = 20.sp) } }, text = { QuestionText { Text(words, Modifier.testTag("trouble"), fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

private const val EVERY_MS = 3_000L
private val WIDEST = 560.dp

@Composable
internal fun Bar(title: String, back: () -> Unit, beside: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth().heightIn(56.dp), verticalAlignment = Alignment.CenterVertically) {
    val words = stringResource(R.string.back)
    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = back).semantics { contentDescription = words }, Alignment.Center) {
        Icon(painterResource(R.drawable.ic_back), null, Modifier.size(20.dp), LocalPalette.current.textPrimary)
    }
    Text(title, Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, LocalPalette.current.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    beside()
}

/** Names a computer that gives no reading, on each of the pages. */
@Composable
private fun Silence(room: TaskRoom, reading: HiveReading) {
    val shown = reading.beside(room.phase == TaskRoom.Phase.OLD, room.fault, room.readAtMs)
    if (shown.isOld) OldReading(shown)
}

@Composable
private fun Plain(words: String, isOn: Boolean = true, press: () -> Unit) = Box(Modifier.alpha(if (isOn) 1f else 0.45f).clickable(isOn, role = Role.Button, onClick = press).heightIn(48.dp).padding(horizontal = 12.dp), Alignment.Center) {
    Text(words, color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Small(words: String, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) =
    Text(words, modifier, LocalPalette.current.textSecondary, fontSize = 15.sp, maxLines = lines, overflow = TextOverflow.Ellipsis)

// The list.

@Composable
private fun TaskList(
    room: TaskRoom, reading: HiveReading, now: Long, place: LazyListState, canGive: Boolean, mayRemove: Boolean, write: () -> Unit, show: (Task) -> Unit, remove: (Task) -> Unit, close: () -> Unit,
) {
    BackHandler(onBack = close)
    val colors = LocalPalette.current
    Box(Modifier.testTag("tasks").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = WIDEST).fillMaxSize()) {
            // It stays there, as on the iPhone: whoever is far down in the list can begin a task as well.
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Bar(stringResource(R.string.tasks), close) }
                if (canGive && room.tasks.isNotEmpty()) Box(Modifier.testTag("new")) { Plain(stringResource(R.string.new_task), press = write) }
            }
            Pulled(room::refresh, Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(), place, PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
                    item { Silence(room, reading) }
                    when (room.phase) {
                        TaskRoom.Phase.STARTING -> item { Waiting(stringResource(R.string.reading_the_tasks), Modifier.padding(vertical = 24.dp)) }
                        TaskRoom.Phase.OLD_HOST -> item { Said(R.string.the_computer_is_not_ready_for, R.string.it_needs_a_newer_kovan_app, R.drawable.queen_asleep) }
                        TaskRoom.Phase.LIVE, TaskRoom.Phase.OLD -> {
                            // Before the first list nobody knows whether there is anything to do.
                            if (room.tasks.isEmpty() && room.readAtMs != null) item {
                                // Without a project there is no button either: then the page does not ask for a sentence, and says what comes first.
                                val hasNowhere = room.phase == TaskRoom.Phase.LIVE && room.projects.isEmpty()
                                Said(R.string.nothing_to_do, if (hasNowhere) R.string.no_folder_here_yet else R.string.write_one_sentence_choose_a_project, R.drawable.queen_still)
                                if (canGive) Box(Modifier.testTag("new").padding(top = 12.dp)) { HoneyButton(stringResource(R.string.new_task), press = write) }
                            }
                            for ((state, tasks) in room.groups) {
                                item { Text(stringResource(state.head), Modifier.testTag("head").padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, colors.of(state.look.tone), fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                                items(tasks.size, { tasks[it].id }) { i ->
                                    val top = if (i == 0) 26.dp else 0.dp
                                    val bottom = if (i == tasks.lastIndex) 26.dp else 0.dp
                                    Column(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.cellFill)) {
                                        if (i > 0) Box(Modifier.padding(start = 76.dp, end = 16.dp).fillMaxWidth().heightIn(1.dp).background(colors.cellStroke.copy(alpha = 0.6f)))
                                        TaskRow(tasks[i], room.projectOf(tasks[i]), room.saysMine(tasks[i]), now, tasks[i].id in room.leaving, mayRemove, { show(tasks[i]) }) { remove(tasks[i]) }
                                    }
                                }
                            }
                            if (room.tasks.isNotEmpty()) item { Text(stringResource(R.string.the_computer_keeps_the_text_of), Modifier.padding(16.dp, 12.dp), colors.textSecondary, fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
    }
}

/** A sentence with a face, where a list would be empty. */
@Composable
internal fun Said(title: Int, text: Int, face: Int) = Said(title, withCode(stringResource(text)), face)

@Composable
internal fun Said(title: Int, text: AnnotatedString, face: Int) = Column(Modifier.testTag("said").fillMaxWidth().padding(vertical = 24.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    Image(painterResource(face), null, Modifier.size(104.dp))
    Text(stringResource(title), Modifier.semantics { heading() }, color = LocalPalette.current.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    Text(text, color = LocalPalette.current.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
}

/** Who, where, since when, and whether from this phone. One name for two of them is said once. */
@Composable
private fun line(task: Task, project: Project?, saysMine: Boolean, now: Long): String = listOfNotNull(
    task.agent?.let { cleanLine(it.name) }, project?.let { cleanLine(it.name) },
    duration(now - task.sinceMs, LocalConfiguration.current.locales[0]), if (saysMine) stringResource(R.string.from_this_phone) else null,
).filter { it.isNotBlank() }.distinct().joinToString(" · ")

@Composable
internal fun TaskRow(task: Task, project: Project?, saysMine: Boolean, now: Long, isLeaving: Boolean, mayRemove: Boolean, show: () -> Unit, remove: () -> Unit) {
    val colors = LocalPalette.current
    val state = stringResource(task.state.word)
    var asks by rememberSaveable { mutableStateOf(false) }
    // Two lines of the largest letters hold three words, and many tasks begin with the same three.
    val most = if (hasLargeLetters()) 6 else 2
    val canGo = mayRemove && (task.canBeDropped || task.canBeForgotten)
    Row(
        Modifier.testTag("task").fillMaxWidth().alpha(if (isLeaving) 0.45f else 1f)
            .combinedClickable(!isLeaving, role = Role.Button, onLongClickLabel = if (canGo) stringResource(if (task.canBeDropped) R.string.touch_take_back else R.string.touch_delete) else null, onLongClick = if (canGo) ({ asks = true }) else null, onClick = show)
            .padding(16.dp, 14.dp).semantics(mergeDescendants = true) { stateDescription = state },
        Arrangement.spacedBy(12.dp),
    ) {
        CellBee(task.state.look, task.worker)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Text(cleanLine(task.text), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = most, overflow = TextOverflow.Ellipsis)
            // The head of the group says the state already.
            Small(line(task, project, saysMine, now))
            val more = task.result?.let { cleanLine(it) } ?: task.reason?.let { stringResource(it) }
            if (!more.isNullOrBlank()) Small(more, lines = most)
        }
    }
    if (asks) Removal(task, { asks = false }) { asks = false; remove() }
}

/** Asked once before a task leaves the list. */
@Composable
private fun Removal(task: Task, no: () -> Unit, yes: () -> Unit) {
    val colors = LocalPalette.current
    WhenLeft(no)
    AskingWindow(
        onDismissRequest = no, yes = { Plain(stringResource(task.removal), hasStoodAMoment(task.id), yes) }, no = { Plain(stringResource(R.string.cancel), press = no) },
        title = { Text(if (task.canBeDropped) cleanLine(task.text) else stringResource(R.string.delete_this_task), fontSize = 20.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = if (task.canBeDropped) null else ({ QuestionText { Text(stringResource(R.string.its_text_and_her_answer_go), fontSize = 15.sp) } }),
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

// One task: the whole sentence, what she answered, and the way to her.

@Composable
private fun OneTask(room: TaskRoom, id: String, reading: HiveReading, now: Long, mayRemove: Boolean, remove: (Task) -> Unit, open: (Session, Pane, String) -> Unit, back: () -> Unit) {
    BackHandler(onBack = back)
    val colors = LocalPalette.current
    // Stays readable when the task has left the list.
    var last by remember(id) { mutableStateOf<Task?>(null) }
    val listed = room.tasks.firstOrNull { it.id == id }
    val task = listed ?: last
    // Only a list that was read can say so. Whoever removes it here has just pressed, and knows.
    val isGone = listed == null && room.readAtMs != null && room.phase != TaskRoom.Phase.OLD_HOST && id !in room.leaving
    LaunchedEffect(task) { last = task }
    var asks by rememberSaveable(id) { mutableStateOf(false) }
    Box(Modifier.testTag("one").fillMaxSize().background(colors.background), Alignment.TopCenter) {
        Column(Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = WIDEST).padding(16.dp, 0.dp, 16.dp, 16.dp), Arrangement.spacedBy(14.dp)) {
            Bar(stringResource(R.string.task), back)
            Silence(room, reading)
            if (task == null && isGone) Small(stringResource(R.string.task_left_the_list))
            if (task != null) TaskBody(task, isGone, room.projectOf(task), room.saysMine(task), id in room.leaving, reading.sessions, now, mayRemove, open) { if (task.canBeDropped) remove(task) else asks = true }
        }
    }
    if (asks && task != null && !isGone) Removal(task, { asks = false }) { asks = false; remove(task) }
}

@Composable
private fun TaskBody(task: Task, /** What it was and did is not so any more. */ isGone: Boolean, project: Project?, saysMine: Boolean, isLeaving: Boolean, sessions: List<Session>, now: Long, mayRemove: Boolean, open: (Session, Pane, String) -> Unit, remove: () -> Unit) {
    val colors = LocalPalette.current
    val state = if (isGone) Task.State.UNKNOWN else task.state
    Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        CellBee(state.look, task.worker)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(stringResource(if (isGone) R.string.task_left_the_list else state.word), Modifier.testTag("state"), colors.of(state.look.tone), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Small(line(task, project, saysMine, now))
        }
    }
    if (!isGone) task.reason?.let { Small(stringResource(it)) }
    Words(R.string.the_task, task.text, task.files)
    task.result?.takeIf { it.isNotBlank() }?.let { result ->
        Words(R.string.her_answer, result)
        if (task.isResultCut) Text(stringResource(R.string.only_the_beginning_the_whole_answer), color = colors.textSecondary, fontSize = 13.sp)
    }
    sessions.paneOf(task)?.let { (session, pane) ->
        HoneyButton(stringResource(if (state == Task.State.NEEDS_YOU) R.string.answer_her else R.string.open_her_page)) { open(session, pane, session.labels.getValue(pane.id)) }
    }
    if (mayRemove && !isGone && (task.canBeDropped || task.canBeForgotten)) {
        Box(Modifier.testTag("remove").fillMaxWidth().alpha(if (isLeaving) 0.45f else 1f).clickable(!isLeaving, role = Role.Button, onClick = remove).heightIn(48.dp), Alignment.Center) {
            Text(stringResource(task.removal), color = colors.danger, fontSize = 17.sp)
        }
    }
}

@Composable
private fun Words(head: Int, text: String, files: List<TalkFile> = emptyList()) = Card {
    Text(stringResource(head), Modifier.semantics { heading() }, LocalPalette.current.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    SelectionContainer { Text(remember(text) { TalkText.clean(text) }, color = LocalPalette.current.textPrimary, fontSize = 17.sp, lineHeight = 25.sp) }
    FilesOf(files, isInACard = true)
}

@Composable
private fun Card(isLit: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.fillMaxWidth().background(colors.cellFill, shape).landsHere(isLit, shape, colors.cellStroke.copy(alpha = 0.45f)).padding(16.dp), Arrangement.spacedBy(6.dp), content = content)
}

// One sentence, one project. Who does it, the computer decides.

/** So much, and the field has more than half of it beside a column of 220. */
private const val WIDTH_FOR_TWO = 560

@Composable
private fun NewTask(room: TaskRoom, reading: HiveReading, last: String?, /** The list of the person's sentences lies over it. */ shows: MutableState<Boolean>, back: () -> Unit, give: (String) -> Unit) {
    BackHandler(onBack = back)
    val text = room.text
    val colors = LocalPalette.current
    val typing = remember { FocusRequester() }
    // Not again when the phone is turned: the mark never moves by itself.
    var hasBegun by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        typing.requestFocus()
        if (hasBegun && room.chosen != null) return@LaunchedEffect
        // After Android has ended the app this page is there before the first reading.
        snapshotFlow { room.projects.isNotEmpty() }.first { it }
        room.begin(last)
        hasBegun = true
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Asked at each opening, for the program on the computer may be a newer one by now; and again and again only while the line is broken.
    LaunchedEffect(room, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (!room.askForFiles()) delay(EVERY_MS) } }
    LifecycleResumeEffect(room) { room.isShown = true; onPauseOrDispose { room.isShown = false } }
    // The page of the system closes the door, so what was chosen comes in before this page is there again. Its work must not end with the page.
    val works = room.scope ?: rememberCoroutineScope()
    val choice = rememberFileChoice(room, room.placesLeft, works)
    val isSending = room.giving == TaskRoom.Giving.Sending
    val mine = rememberWords({ room.text }) { room.text = it; room.forgetRefusal() }
    val field = mine.field
    val landing = rememberLanding(text)
    val sentences = LocalSentences.current
    var showsSentences by shows
    var goesToTheField by remember { mutableStateOf(false) }
    LaunchedEffect(showsSentences, goesToTheField) { if (goesToTheField && !showsSentences) { goesToTheField = false; typing.requestFocus() } }
    // The field is emptied when a task has arrived. What came meanwhile would go with it.
    val takes = if (isSending || showsSentences || LocalIsUnder.current) null else Takes(choice.takes, room::hasPasted)
    val own = LocalContext.current.packageName
    // Also the name of the field for the ear: what stands in an empty field is gone with the first letter.
    val ask = stringResource(R.string.what_shall_be_done)
    // Enter gives no task whose warning nobody could read: first it leads to the button.
    var isInSight by remember { mutableStateOf(false) }
    // Another project has another warning.
    val isRead = hasStoodAMoment(isInSight to room.target?.id) && isInSight
    val button = remember { BringIntoViewRequester() }
    val page = rememberCoroutineScope()
    fun gives() {
        // The last key may not have come out of the field yet.
        mine.written()
        room.target?.let { give(it.id) }
    }
    fun entered() {
        mine.written()
        if (room.target == null || !room.canGive(Pasted.leaving(room.text, room.pasted))) return
        if (isRead) gives() else if (!isInSight) page.launch { button.bringIntoView() }
    }
    val foot: @Composable () -> Unit = {
        // Beside the button, so that it is read before the task goes.
        Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            val target = room.target
            target?.let {
                ProjectWarning(it)
                SameProjectLines(reading.sessions.wordOf(it))
            }
            room.giving.sentence?.let { Text(stringResource(it), Modifier.testTag("refusal").fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, colors.danger, fontSize = 15.sp, textAlign = TextAlign.Center) }
            if (room.holdsMore) Text(stringResource(R.string.what_you_shared_waits), Modifier.testTag("behind").fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
            if (isSending) Waiting(stringResource(R.string.giving_the_task), Modifier.testTag("sending"))
            else Box(Modifier.testTag("give").bringIntoViewRequester(button).onGloballyPositioned { isInSight = it.size.height > 0 && it.boundsInWindow().height >= it.size.height - 1 }) {
                HoneyButton(stringResource(if (room.giving == TaskRoom.Giving.Unsure) R.string.send_the_task_again else R.string.give_the_task), target != null && room.canGive(Pasted.leaving(text, room.pasted)), press = ::gives)
            }
        }
    }
    // Moved and not made anew: whoever hears the page stays on the button when the keyboard comes or goes.
    val footNow by rememberUpdatedState(foot)
    val theFoot = remember { movableContentOf { footNow() } }
    val isShort = isShortOfRoom()
    // Both are asked each time. Asked only sometimes, behind an "and" or an "or", they let Compose make the field below anew.
    val isWideEnough = LocalConfiguration.current.screenWidthDp >= WIDTH_FOR_TWO
    val isLarge = hasLargeLetters()
    // Then it stands beside the field, where there is width for two.
    val isBeside = isShort && isWideEnough
    // Under large letters it would be a lid over the page, and on a low glass too: there it comes last on the page itself.
    val isLast = !isBeside && (isShort || isLarge)
    // To whom it goes, and what may be lost. On a low glass it stands over the button: it is read before the task goes.
    val about: @Composable (Modifier) -> Unit = {
        ComputerLine(it)
        Silence(room, reading)
        if (room.isNotSaved) NotSaved(files = room.hasFilesAlone)
    }
    val yours = stringResource(R.string.your_sentences)
    val keys = LocalFocusManager.current
    val opens: (() -> Unit)? = if (sentences == null || isSending) null else ({ showsSentences = true })
    // Not before the sentences are there: until then nothing lies over this page.
    Under(showsSentences && sentences != null, isLedOn = goesToTheField) { Box(Modifier.testTag("writing").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = if (isBeside) 720.dp else WIDEST).padding(horizontal = 16.dp)) {
            if (!isShort) {
                Bar(stringResource(R.string.new_task), back)
                about(Modifier.padding(start = 16.dp, bottom = 8.dp))
            }
            // The field stays at the same place on every glass: a new one would close the keyboard.
            Row(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().takesWhatIsPasted(own, field, landing, takes).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    Card(landing.isOver) {
                        BasicTextField(
                            field, Modifier.testTag("text").fillMaxWidth().focusRequester(typing).offers(yours, opens).semantics { contentDescription = ask; if (opens != null) customActions = listOf(CustomAccessibilityAction(yours) { opens(); true }) }.pressesWithEnter(keys, ::entered), enabled = !isSending,
                            textStyle = TextStyle(colors.textPrimary, 17.sp, lineHeight = 25.sp), lineLimits = TextFieldLineLimits.MultiLine(if (isShort) 1 else 3, 10), cursorBrush = SolidColor(colors.honey),
                            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                            decorator = { letters ->
                                Box {
                                    if (text.isEmpty()) Text(ask, color = colors.textSecondary, fontSize = 17.sp, lineHeight = 25.sp)
                                    letters()
                                }
                            },
                        )
                        if (landing.isQuoted && text.startsWith("> ")) QuotedNote()
                        FileTray(room.files, room.limits, { room.canRetry(it.id) }, { works.launch { room.retry(it.id) } }, { works.launch { room.detach(it.id) } }, Modifier, isOn = !isSending)
                        if (room.placesLeft > 0) AddsFiles(choice)
                        if (opens != null && sentences?.all.orEmpty().isNotEmpty()) Adds("sentences", R.drawable.ic_list, yours, opens)
                    }
                    Text(stringResource(R.string.project), Modifier.padding(start = 16.dp, top = 12.dp).semantics { heading() }, colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.cellFill).selectableGroup()) {
                        for (project in room.projects) ProjectRow(project, project.id == room.target?.id, !isSending) { room.choose(project.id) }
                    }
                    Text(stringResource(R.string.a_claude_code_of_its_own), Modifier.padding(16.dp, 4.dp, 16.dp, 16.dp), colors.textSecondary, fontSize = 13.sp)
                    if (isLast) {
                        if (isShort) about(Modifier.padding(start = 16.dp))
                        theFoot()
                    }
                }
                if (isBeside) Column(Modifier.width(220.dp).verticalScroll(rememberScrollState())) {
                    LettersUpTo(BESIDE_THE_PAGE) {
                        about(Modifier.padding(top = 8.dp))
                        theFoot()
                    }
                }
            }
            if (!isLast && !isBeside) theFoot()
        }
    } }
    if (showsSentences && sentences != null) Box(Modifier.liesAbove()) {
        CommandsPage(emptyList(), {}, sentences, { room.text }, { mine.puts(it); sentences.used(it); goesToTheField = true; showsSentences = false }) { showsSentences = false }
    }
}

/** A photo or a file for the task. It leaves the phone when it is chosen, and goes to an agent with the task alone. */
@Composable
private fun AddsFiles(choice: FileChoice) = Box {
    var isOpen by remember { mutableStateOf(false) }
    Adds("add", R.drawable.ic_clip, stringResource(R.string.add_a_file)) { isOpen = true }
    FileWays(isOpen, { isOpen = false }, choice)
}

@Composable
private fun Adds(tag: String, @DrawableRes sign: Int, words: String, open: () -> Unit) {
    val honey = LocalPalette.current.honey
    Row(Modifier.testTag(tag).fillMaxWidth().clickable(role = Role.Button, onClick = open).heightIn(48.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(painterResource(sign), null, Modifier.size(22.dp), honey)
        Text(words, color = honey, fontSize = 17.sp)
    }
}

/** What a person has to know before an agent works there. Nothing where she asks. */
@Composable
internal fun ProjectWarning(project: Project) {
    if (project.asks == true) return
    val honey = LocalPalette.current.of(PaneLook.Tone.HONEY)
    Row(Modifier.testTag("warning").semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_failed), null, Modifier.size(18.dp), honey)
        Text(stringResource(if (project.asks == false) R.string.in_this_project_agents_work_without else R.string.the_computer_cannot_tell_whether_agents), color = honey, fontSize = 15.sp)
    }
}

@Composable
internal fun ProjectRow(project: Project, isChosen: Boolean, isOn: Boolean, choose: () -> Unit) {
    val colors = LocalPalette.current
    Row(
        Modifier.testTag("project").fillMaxWidth().selectable(isChosen, isOn, Role.RadioButton, onClick = choose).heightIn(56.dp).padding(16.dp, 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(cleanLine(project.name), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            project.place?.let { OneLine(cleanLine(it), color = colors.textSecondary, fontSize = 13.sp) }
        }
        if (project.asks == false) Icon(painterResource(R.drawable.ic_failed), stringResource(R.string.in_this_project_agents_work_without), Modifier.size(16.dp), colors.of(PaneLook.Tone.HONEY))
        Box(Modifier.size(20.dp)) { if (isChosen) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), colors.honey) }
    }
}
