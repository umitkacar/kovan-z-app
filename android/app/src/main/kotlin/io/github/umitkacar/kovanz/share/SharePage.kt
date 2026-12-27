package io.github.umitkacar.kovanz.share

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Waiting
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hive.AgentRow
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.heading
import io.github.umitkacar.kovanz.hive.isAgent
import io.github.umitkacar.kovanz.hive.keys
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.hive.rows
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.link.said
import io.github.umitkacar.kovanz.talk.ChosenFile
import io.github.umitkacar.kovanz.talk.FileBasket
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.LARGEST_READ
import io.github.umitkacar.kovanz.talk.isPicture
import io.github.umitkacar.kovanz.talk.nameOf
import io.github.umitkacar.kovanz.talk.read
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.tasks.TaskRoom
import java.lang.ref.Reference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What brought the person here from outside the app and is still to be done. [done]: it is, or the person does not want it. */
class FromOutside(val shared: Shared?, val wish: Wish?, /** Null: a computer without tasks. */ val tasks: TaskRoom?, val done: () -> Unit)

/** She has a talk, and this phone may write in it. */
internal val Pane.canBeGiven: Boolean get() = isAgent && reach?.hasTalk == true && reach.canType

/**
 * Where something from another app goes. The person says it here, and before that nothing of it is read or leaves the phone. Nothing
 * is marked beforehand. The words are sent on the next page, by the person.
 */
@Composable
internal fun SharePage(shared: Shared, /** Where the files go. */ computer: String, reading: HiveReading, tasks: TaskRoom?, toTask: () -> Unit, toHer: (Session, Pane, AgentId) -> Unit, cancel: () -> Unit) {
    BackHandler(onBack = cancel)
    val colors = LocalPalette.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // A new task needs a project, and only the computer knows them.
    if (tasks != null) LaunchedEffect(tasks, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { tasks.refresh(); delay(EVERY_MS) } } }
    val isLive = reading.link == HiveReading.Link.LIVE
    Box(Modifier.testTag("share").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 560.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
            item { Bar(stringResource(R.string.where_does_it_go), cancel) }
            item { ComputerLine(Modifier.padding(start = 16.dp, bottom = 8.dp)) }
            item { Handed(shared, computer) }
            if (!isLive) item { Box(Modifier.padding(top = 12.dp)) { if (reading.link == HiveReading.Link.STARTING) Waiting(stringResource(R.string.connecting)) else OldReading(reading) } }
            if (tasks != null) item { NewTaskRow(tasks, isLive, toTask) }
            // An old reading does not know who is there.
            if (isLive) for ((place, session) in reading.sessions.keys { it.id }.zip(reading.sessions)) {
                val hers = session.panes.filter { it.canBeGiven }
                if (hers.isEmpty()) continue
                val labels = session.labels
                item("head\n$place") { Text(cleanLine(session.heading), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                rows(hers, key = { "pane\n$place\n${it.id}" }) { pane -> AgentRow(pane, labels.getValue(pane.id), reading.isUnseen(pane)) { pane.reach?.agent?.let { toHer(session, pane, it) } } }
            }
            val rest = when {
                !isLive -> null
                // She may be in it.
                reading.sessions.any { it.isUnavailable } -> R.string.not_every_session_was_read
                reading.sessions.none { session -> session.panes.any { it.canBeGiven } } -> R.string.no_agents_to_show
                else -> null
            }
            if (rest != null) item("rest") { Text(stringResource(rest), Modifier.padding(start = 16.dp, top = 20.dp), colors.textSecondary, fontSize = 15.sp) }
        }
    }
}

private const val EVERY_MS = 3_000L
/** Fewer than the narrower field of the next page shows: what has no room there is counted here. */
private const val LINES = 4

/** The beginning of the words, and how many files. Who sees it knows what another app has handed over. */
@Composable
private fun Handed(shared: Shared, computer: String) {
    var isLong by remember(shared) { mutableStateOf(false) }
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.testTag("handed").fillMaxWidth().background(colors.cellFill, shape).border(1.dp, colors.cellStroke.copy(alpha = 0.45f), shape).padding(16.dp), Arrangement.spacedBy(8.dp)) {
        if (shared.words.isNotEmpty()) Text(shared.words, color = colors.textPrimary, fontSize = 17.sp, lineHeight = 25.sp, maxLines = LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { isLong = it.hasVisualOverflow })
        if (shared.isQuoted) Text(stringResource(R.string.shared_words_are_quoted), Modifier.testTag("quoted"), colors.honey, fontSize = 13.sp)
        val letters = shared.words.codePointCount(0, shared.words.length)
        if (isLong) Text(pluralStringResource(R.plurals.shared_words_are_long, letters, letters), Modifier.testTag("how-long"), colors.textSecondary, fontSize = 13.sp)
        if (shared.isCut) Text(stringResource(R.string.only_the_first_letters_fit, Shared.LONGEST), color = colors.textSecondary, fontSize = 13.sp)
        if (shared.count > 0) Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_clip), null, Modifier.size(20.dp), colors.honey)
            Text(pluralStringResource(R.plurals.files_shared, shared.count, shared.count), color = colors.textPrimary, fontSize = 17.sp)
        }
        Text(if (shared.count > 0) stringResource(R.string.files_go_when_chosen, computer) else stringResource(R.string.nothing_is_sent_yet), color = colors.textSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun NewTaskRow(tasks: TaskRoom, isLive: Boolean, press: () -> Unit) {
    val colors = LocalPalette.current
    val isOn = isLive && tasks.phase == TaskRoom.Phase.LIVE && tasks.projects.isNotEmpty()
    Row(
        Modifier.testTag("to-task").padding(top = 16.dp).clip(RoundedCornerShape(26.dp)).background(colors.cellFill).fillMaxWidth().clickable(isOn, role = Role.Button, onClick = press).heightIn(64.dp).padding(16.dp, 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(24.dp).alpha(if (isOn) 1f else 0.4f), colors.honey)
        Column {
            Text(stringResource(R.string.new_task), Modifier.alpha(if (isOn) 1f else 0.45f), colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            val why = when {
                tasks.phase == TaskRoom.Phase.OLD_HOST -> Notice(R.string.the_computer_is_not_ready_for)
                // The page says it above, and of everything.
                !isLive -> null
                tasks.phase == TaskRoom.Phase.OLD -> tasks.fault ?: Notice(R.string.mac_unreachable)
                tasks.phase == TaskRoom.Phase.LIVE && tasks.projects.isEmpty() -> Notice(R.string.no_folder_here_yet)
                else -> null
            }
            if (why != null) Text(why.said(), color = colors.textSecondary, fontSize = 13.sp)
        }
    }
}

// The two ways on from here. Both lead through the basket and the field that a person uses by hand.

internal fun TaskRoom.takes(shared: Shared, from: ContentResolver, photo: String) {
    if (shared.refused > 0) isUnread = true
    takes(shared.words, shared.chosen(from, photo) { limits }, shared.more)
}

internal fun HerRoom.takes(shared: Shared, from: ContentResolver, photo: String) {
    if (shared.refused > 0) isUnread = true
    takes(shared.words, shared.chosen(from, photo) { talk.limits }, shared.more)
}

private fun Shared.chosen(from: ContentResolver, photo: String, limits: () -> FileLimits?) = files.map { OfAnotherApp(from, it, photo, limits) }

/** Whether it is a photo only the other app knows. Whatever it answers and however much it hands over: no more is read than the computer takes. */
internal class OfAnotherApp(private val from: ContentResolver, private val file: Uri, private val photo: String, private val limits: () -> FileLimits?, /** What carries the right to read it. The right of a keyboard ends when nobody holds this any more. */ private val held: Any? = null) : ChosenFile {
    override val known = null
    override suspend fun look() = withContext(Dispatchers.IO) { from.isPicture(file).let { FileBasket.About(if (it) photo else from.nameOf(file), it) } }
    override suspend fun read(about: FileBasket.About): ByteArray? {
        // A picture gets smaller on the phone, so it may be larger before that.
        val most = if (about.isPhoto) LARGEST_READ else minOf(LARGEST_READ.toLong(), limits()?.largest?.values?.maxOrNull() ?: 0).toInt()
        return try { withContext(Dispatchers.IO) { from.read(file, most) } } finally { Reference.reachabilityFence(held) }
    }
}
