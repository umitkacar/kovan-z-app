package io.github.umitkacar.kovanz.changes

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import io.github.umitkacar.kovanz.KeepsItsEnd
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.PageKeys
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Turns
import io.github.umitkacar.kovanz.Waiting
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Change
import io.github.umitkacar.kovanz.contract.ChangedFile
import io.github.umitkacar.kovanz.contract.Changes
import io.github.umitkacar.kovanz.groundToTheEdge
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hive.Pulled
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.said
import io.github.umitkacar.kovanz.tasks.Said
import io.github.umitkacar.kovanz.terminal.Ink
import io.github.umitkacar.kovanz.turnsPages
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * What is not committed in the folder of one agent: the files, and behind each its lines (ChangesView of the iPhone app). It reads
 * and has nothing that writes. git does not know who changed something, so nothing here says that she did.
 */
@Composable
fun ChangesPage(agent: AgentId, way: ChangesWay, close: () -> Unit) = ChangesPage(agent, close) { ChangesRoom(agent, way) }

/** Keeps the room while the phone is turned, and not a moment longer. */
internal class ChangesKeeper : ViewModel() {
    private var room: ChangesRoom? = null
    private var agent: AgentId? = null
    private var list: Job? = null
    private var file: Job? = null

    fun room(agent: AgentId, make: () -> ChangesRoom): ChangesRoom {
        room?.let { if (this.agent == agent) return it else forget(it) }
        return make().also { room = it; this.agent = agent }
    }
    /** Once for each room. */
    fun begin() { if (list == null) read() }
    fun read() {
        val room = room ?: return
        list?.cancel()
        list = viewModelScope.launch { room.read() }
    }
    fun open(one: ChangedFile) {
        val room = room ?: return
        file?.cancel()
        file = viewModelScope.launch { if (room.open(one)) read() }
    }
    /** For whoever pulls: they come back when it is read. */
    suspend fun refresh() { read(); list?.join() }
    suspend fun refresh(one: ChangedFile) { open(one); file?.join() }
    fun closeFile() { file?.cancel(); room?.close() }
    /** The end of an older page takes nothing from a newer one. */
    fun forget(old: ChangesRoom) {
        if (old !== room) return
        list?.cancel()
        file?.cancel()
        list = null
        file = null
        room = null
        agent = null
    }
}

@Composable
internal fun ChangesPage(agent: AgentId, close: () -> Unit, make: () -> ChangesRoom) {
    val activity = LocalActivity.current as ComponentActivity
    val keeper = remember(activity) { ViewModelProvider(activity)[ChangesKeeper::class.java] }
    val room = remember(keeper, agent) { keeper.room(agent, make) }
    // Behind a locked phone nothing of the folder stays in the memory.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!activity.isChangingConfigurations) close() }
    DisposableEffect(keeper, room) {
        keeper.begin()
        onDispose { if (!activity.isChangingConfigurations) keeper.forget(room) }
    }
    BackHandler { if (room.opened != null) keeper.closeFile() else close() }
    // Whoever comes back from a file finds the list where it was.
    val place = remember(room) { LazyListState() }
    val file = room.opened
    if (file == null) ListPage(room, place, close, keeper::read, { keeper.refresh() }, keeper::open)
    else FilePage(room, file, keeper::closeFile, { keeper.open(room.current ?: file) }) { keeper.refresh(room.current ?: file) }
}

private val WIDEST = 720.dp
private val ChangedFile.ownName get() = name.substringAfterLast('/')

@get:StringRes private val ChangesNo.sentence: Int get() = when (this) {
    ChangesNo.OLD_HOST -> R.string.needs_newer_kovan_app
    ChangesNo.NO_REPOSITORY -> R.string.not_kept_with_git
    ChangesNo.NO_CHANGE -> R.string.file_not_changed_any_more
    ChangesNo.TOO_SLOW -> R.string.took_too_long_to_compare
    ChangesNo.GONE -> R.string.this_agent_has_ended
    ChangesNo.BUSY -> R.string.reading_something_else
}

@Composable
private fun Bar(title: String, color: Color, close: () -> Unit, again: () -> Unit, /** The name of a file: its end tells which one it is. */ isAFile: Boolean = false) = Box(Modifier.widthIn(max = WIDEST).fillMaxWidth().heightIn(56.dp), contentAlignment = Alignment.Center) {
    IconButton(R.drawable.ic_back, stringResource(R.string.back), color, Modifier.align(Alignment.CenterStart).padding(start = 4.dp), close)
    val place = Modifier.padding(horizontal = 56.dp).semantics { heading() }
    if (isAFile) KeepsItsEnd(title, place, color, 17.sp, FontWeight.SemiBold, TextAlign.Center, large = 3)
    else Text(title, place, color, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    IconButton(R.drawable.ic_again, stringResource(R.string.look_again), color, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp), again)
}

@Composable
private fun IconButton(@DrawableRes sign: Int, words: String, color: Color, modifier: Modifier, press: () -> Unit) =
    Box(modifier.size(48.dp).clickable(role = Role.Button, onClick = press).semantics { contentDescription = words }, contentAlignment = Alignment.Center) {
        Icon(painterResource(sign), null, Modifier.size(20.dp), color)
    }

// The list.

@Composable
private fun ListPage(room: ChangesRoom, place: LazyListState, close: () -> Unit, again: () -> Unit, pulled: suspend () -> Unit, open: (ChangedFile) -> Unit) {
    val colors = LocalPalette.current
    val pages = remember { PageKeys() }
    pages.Turns(place)
    Column(Modifier.testTag("changes").turnsPages(pages).fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        Bar(stringResource(R.string.changes_in_this_folder), colors.textPrimary, close, again)
        Pulled(pulled, Modifier.weight(1f).widthIn(max = WIDEST).fillMaxWidth()) { LazyColumn(Modifier.fillMaxSize(), place, PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val list = room.list) {
                ChangesRead.Reading -> item { Waiting(stringResource(R.string.reading_the_changes), Modifier.testTag("waits").padding(vertical = 24.dp)) }
                is ChangesRead.There -> content(list.value, open)
                is ChangesRead.Failed -> item { Said(R.string.nothing_to_read, list.why.sentence, R.drawable.queen_asleep) }
                is ChangesRead.Broken -> item { Said(R.string.not_now, list.words(), R.drawable.queen_asleep) }
            }
        } }
    }
}

private fun LazyListScope.content(changes: Changes, open: (ChangedFile) -> Unit) {
    item {
        val colors = LocalPalette.current
        Column(Modifier.testTag("compared").fillMaxWidth().background(colors.cellFill, RoundedCornerShape(16.dp)).padding(16.dp, 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
            ComputerLine()
            Text(listOfNotNull(changes.folder, changes.branch).joinToString(" · "), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            changes.base?.let { Text(it.commit + "  " + it.title, color = colors.textSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = if (hasLargeLetters()) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis) }
        }
    }
    if (changes.files.isEmpty()) item { Said(R.string.all_is_committed, R.string.nothing_is_changed_here, R.drawable.queen_still) }
    else item {
        val count = changes.files.size
        Text(pluralStringResource(R.plurals.changed_files, count, count) + " · " + stringResource(R.string.not_committed_yet),
            Modifier.testTag("count").padding(start = 4.dp, top = 8.dp).semantics { heading() }, LocalPalette.current.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
    items(changes.files) { file -> FileRow(file) { open(file) } }
    item {
        val colors = LocalPalette.current
        Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
            if (changes.hasMore) Text(stringResource(R.string.only_the_first_files, changes.files.size), Modifier.testTag("more-files"), colors.honey, fontSize = 13.sp)
            Text(stringResource(if (changes.base != null) R.string.compared_with_the_last_commit else R.string.no_commit_yet), Modifier.testTag("what-it-is"), colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

/** One file: what happened to it in words, its name before the way to it, and how many lines came and went. One without lines leads nowhere. */
@Composable
private fun FileRow(file: ChangedFile, open: () -> Unit) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    // In large letters the numbers take the half of such a line, and then two files have one name.
    val isLarge = LocalDensity.current.fontScale > 1.3f
    val lines = if (isLarge) Int.MAX_VALUE else 2
    Column(
        Modifier.testTag("file").fillMaxWidth().clip(shape).background(colors.cellFill).then(if (file.hasLines) Modifier.clickable(role = Role.Button, onClick = open) else Modifier.semantics(mergeDescendants = true) {})
            .heightIn(48.dp).padding(16.dp, 10.dp),
        Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(file.ownName, Modifier.weight(1f).alignByBaseline(), colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = lines, overflow = TextOverflow.Ellipsis)
            if (!isLarge) Counts(file, Modifier.alignByBaseline())
        }
        if (isLarge) Counts(file)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val word = when (file.state) {
                ChangedFile.State.NEW -> R.string.file_new
                ChangedFile.State.CHANGED, ChangedFile.State.OTHER -> R.string.file_changed
                ChangedFile.State.DELETED -> R.string.file_deleted
                ChangedFile.State.RENAMED -> R.string.file_renamed
            }
            Text(stringResource(word), color = colors.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            val folder = file.name.substringBeforeLast('/', "")
            if (folder.isNotEmpty()) Text(folder, color = colors.textSecondary, fontSize = 13.sp, maxLines = if (isLarge) Int.MAX_VALUE else 1, overflow = TextOverflow.MiddleEllipsis)
        }
        file.was?.let { Text(stringResource(R.string.name_before, it), color = colors.textSecondary, fontSize = 13.sp) }
        if (file.isSecret) Text(stringResource(R.string.often_holds_a_secret), color = colors.honey, fontSize = 13.sp)
        else if (file.isBinary) Text(stringResource(R.string.not_text), color = colors.textSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun Counts(file: ChangedFile, modifier: Modifier = Modifier) {
    val (added, removed) = (file.added ?: return) to (file.removed ?: return)
    Row(modifier, Arrangement.spacedBy(6.dp)) {
        if (added > 0) Count("+$added", pluralStringResource(R.plurals.lines_added, added, added), LocalPalette.current.leaf)
        if (removed > 0) Count("−$removed", pluralStringResource(R.plurals.lines_taken_away, removed, removed), LocalPalette.current.danger)
    }
}

/** [aloud] is what is heard: a sign before a number says little to the ear. */
@Composable
private fun Count(sign: String, aloud: String, color: Color) =
    Text(sign, Modifier.clearAndSetSemantics { text = AnnotatedString(aloud) }, color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

// One file. The sign stands before each line that came or went: the colour alone says nothing.

@Composable
private fun FilePage(room: ChangesRoom, file: ChangedFile, close: () -> Unit, again: () -> Unit, pulled: suspend () -> Unit) {
    val list = rememberLazyListState()
    val pages = remember { PageKeys() }
    pages.Turns(list)
    Column(Modifier.testTag("change").turnsPages(pages).fillMaxSize().groundToTheEdge(Ink.paper, hasLightSigns = true).background(Ink.paper), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().groundToTheEdge(Ink.bar).background(Ink.bar).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), Alignment.TopCenter) { Bar(file.ownName, Ink.text, close, again, isAFile = true) }
        Pulled(pulled, Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) { SelectionContainer(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).let { insets -> with(LocalDensity.current) { PaddingValues(top = 8.dp, bottom = 8.dp + insets.getBottom(this).toDp()) } }, horizontalAlignment = Alignment.CenterHorizontally) {
                when (val read = room.file) {
                    ChangesRead.Reading -> item { Waiting(stringResource(R.string.reading_the_file), Modifier.testTag("waits").padding(vertical = 24.dp), Ink.cursor, Ink.text) }
                    is ChangesRead.Failed -> item { Note(read.why.sentence) }
                    is ChangesRead.Broken -> item { Note(read.words()) }
                    is ChangesRead.There -> lines(read.value, room.isNewer)
                }
            }
        } }
    }
}

private fun LazyListScope.lines(change: Change, isNewer: Boolean) {
    if (isNewer) item { Note(R.string.changed_since_the_list) }
    if (change.isAltered) item { Note(R.string.signs_written_out) }
    if (change.endsAsOnWindows) item { Note(R.string.ends_as_on_windows) }
    if (!change.lookAlikes.isEmpty) item { LookAlikeNotes(change.lookAlikes, Ink.cursor, Modifier.widthIn(max = WIDEST).fillMaxWidth().padding(12.dp, 8.dp)) }
    val marked = change.lookAlikes.known.map { it.written }.filter { it.isNotEmpty() }
    change.pieces.forEachIndexed { index, piece ->
        if (index > 0) item { Text("⋯", Modifier.testTag("left-out").widthIn(max = WIDEST).fillMaxWidth().padding(12.dp, 6.dp).clearAndSetSemantics {}, Ink.text.copy(alpha = 0.5f)) }
        items(piece) { line -> LineRow(line, marked) }
    }
    if (change.isCut) item { Note(R.string.only_the_beginning) }
}

/** Only who did not answer is said to have given no answer. */
@Composable
private fun ChangesRead.Broken.words(): AnnotatedString = fault?.said() ?: AnnotatedString(stringResource(R.string.the_computer_did_not_answer_look))

@Composable
private fun Note(@StringRes words: Int) = Note(AnnotatedString(stringResource(words)))

@Composable
private fun Note(words: AnnotatedString) = Text(words, Modifier.testTag("note").widthIn(max = WIDEST).fillMaxWidth().padding(12.dp, 8.dp), Ink.cursor, fontSize = 13.sp, lineHeight = 18.sp)

/** [marked]: words that are not what they seem. They stand out in the line itself. */
@Composable
private fun LineRow(line: Change.Line, marked: List<String>) {
    val words = remember(line, marked) { wordsOf(line, marked) }
    val (sign, paper) = when (line.mark) {
        Change.Mark.ADDED -> Color(0xFF8CDB80) to Color(0xFF1A3B1A)
        Change.Mark.GONE -> Color(0xFFF58FB0) to Color(0xFF4A1724)
        Change.Mark.BOTH -> Ink.text to Color.Transparent
    }
    val number = line.new ?: line.old
    val fate = when (line.mark) { Change.Mark.ADDED -> stringResource(R.string.line_added); Change.Mark.GONE -> stringResource(R.string.line_taken_away); Change.Mark.BOTH -> null }
        // Whoever speaks of a changed line with her names it by its number.
        ?.let { if (number == null) it else it + ", " + stringResource(R.string.line_number, number) }
    Row(
        Modifier.testTag("line").widthIn(max = WIDEST).fillMaxWidth().background(paper).padding(8.dp, 1.5.dp).clearAndSetSemantics { text = AnnotatedString(line.text); if (fate != null) stateDescription = fate },
        Arrangement.spacedBy(6.dp),
    ) {
        // Whoever copies a line wants the line.
        DisableSelection {
            Text("${number ?: ""}", Modifier.widthIn(34.dp).alignByBaseline(), Ink.text.copy(alpha = 0.55f), fontSize = 13.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.End)
            Text(if (line.mark == Change.Mark.GONE) "−" else line.mark.sign, Modifier.alignByBaseline(), sign, fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        // Long lines break: nobody has to look to the side for what stands there.
        Text(words, Modifier.weight(1f).alignByBaseline(), Ink.text, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace)
    }
}

internal fun wordsOf(line: Change.Line, marked: List<String>): AnnotatedString = buildAnnotatedString {
    append(line.text.ifEmpty { " " })
    if (line.mark == Change.Mark.ADDED) for (word in marked) {
        var at = line.text.indexOf(word)
        while (at >= 0) {
            addStyle(SpanStyle(Ink.paper, background = Ink.cursor), at, at + word.length)
            at = line.text.indexOf(word, at + word.length)
        }
    }
}
