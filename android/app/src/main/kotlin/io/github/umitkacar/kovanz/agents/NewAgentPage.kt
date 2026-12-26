package io.github.umitkacar.kovanz.agents

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.LooksAgain
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.Pulled
import io.github.umitkacar.kovanz.joy.Outcome
import io.github.umitkacar.kovanz.joy.Tells
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.ConnectionCheck
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.settings.CheckPage
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.tasks.ProjectRow
import io.github.umitkacar.kovanz.tasks.ProjectWarning
import io.github.umitkacar.kovanz.tasks.Said
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** So long the phone looks for her after the start. Then the hive shows her when she comes. */
private const val PATIENCE_MS = 10_000L
/** So long the word stands there about one whom the computer could not name. */
private const val UNNAMED_MS = 2_000L

/**
 * A folder and one tap: Claude Code starts there, and her page opens (NewAgentView of the iPhone app). [beginning] and [scope] live above
 * the page: a start that is on its way does not end with it. [last] is the folder of the last time. [check]: null for a page without the
 * way to it.
 */
@Composable
fun NewAgentPage(
    beginning: Beginning, scope: CoroutineScope, reading: HiveReading, last: String?, chose: (String) -> Unit, open: (Session, Pane) -> Unit, close: () -> Unit, check: ConnectionCheck?,
) {
    val colors = LocalPalette.current
    val leave = { beginning.leave(); close() }
    BackHandler(onBack = leave)
    val phase = beginning.phase
    val now by rememberUpdatedState(reading)
    Tells(phase, beginning) { _, then -> Outcome.of(then) }
    LaunchedEffect(beginning) { beginning.enter(last) }
    LaunchedEffect(phase) {
        if (phase !is Beginning.Phase.Began) return@LaunchedEffect
        // Without a name nobody guesses which one she is.
        val her = phase.agent?.id
        if (her == null) delay(UNNAMED_MS)
        else withTimeoutOrNull(PATIENCE_MS) { snapshotFlow { now }.mapNotNull { it.sessions.with(her) }.first() }?.let { (session, pane) ->
            beginning.leave()
            return@LaunchedEffect open(session, pane)
        }
        leave()
    }
    var isChecking by rememberSaveable { mutableStateOf(false) }
    if (isChecking && check != null) return CheckPage(check) { isChecking = false }
    val foot: @Composable () -> Unit = {
        when {
            phase == Beginning.Phase.Silent || phase == Beginning.Phase.Unsigned -> Box(Modifier.padding(vertical = 12.dp)) { HoneyButton(stringResource(R.string.look_again)) { scope.launch { beginning.look(beginning.chosen ?: last) } } }
            phase is Beginning.Phase.Began || phase == Beginning.Phase.OldHost -> Unit
            beginning.target != null || phase is Beginning.Phase.Failed -> Foot(beginning, if (check == null) null else ({ isChecking = true })) { beginning.chosen?.let(chose); scope.launch { beginning.start() } }
        }
    }
    // Under such letters it would be a lid over the folders: there it comes last on the page itself.
    val isLast = hasLargeLetters()
    Box(Modifier.testTag("beginning").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp)) {
            // Where the page itself offers to look again, or has nothing more to read, the head does not.
            val looksAgain = phase != Beginning.Phase.Silent && phase != Beginning.Phase.Unsigned && phase != Beginning.Phase.Sending && phase !is Beginning.Phase.Began
            Bar(stringResource(R.string.new_agent), leave) { if (looksAgain) LooksAgain { scope.launch { beginning.look(beginning.chosen ?: last) } } }
            ComputerLine(Modifier.padding(start = 16.dp, bottom = 8.dp))
            if (reading.isOld) OldReading(reading)
            Pulled({ beginning.look(beginning.chosen ?: last) }, Modifier.weight(1f).fillMaxWidth()) { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                when {
                    phase == Beginning.Phase.OldHost -> Said(R.string.not_yet, R.string.needs_newer_kovan_app, R.drawable.queen_asleep)
                    phase == Beginning.Phase.Silent -> Said(R.string.not_now, R.string.the_computer_did_not_answer_look, R.drawable.queen_asleep)
                    phase == Beginning.Phase.Unsigned -> Said(R.string.not_now, R.string.could_not_sign, R.drawable.queen_asleep)
                    phase is Beginning.Phase.Began -> Said(R.string.a_new_agent_is_starting, R.string.her_page_opens, R.drawable.queen_still)
                    phase == Beginning.Phase.Looking && beginning.projects.isEmpty() -> Turning(Modifier.padding(32.dp))
                    else -> Folders(beginning)
                }
                if (isLast) foot()
            } }
            if (!isLast) foot()
        }
    }
}

/** Her page, while this very program is in the reading. */
private fun List<Session>.with(agent: AgentId): Pair<Session, Pane>? = firstNotNullOfOrNull { session -> session.panes.firstOrNull { it.reach?.agent == agent }?.let { session to it } }

@Composable
private fun Turning(modifier: Modifier) = Box(modifier.testTag("turning").fillMaxWidth().heightIn(52.dp), Alignment.Center) {
    CircularProgressIndicator(Modifier.size(24.dp).clearAndSetSemantics {}, LocalPalette.current.accent, 2.dp)
}

@Composable
private fun Folders(beginning: Beginning) {
    val colors = LocalPalette.current
    Text(stringResource(R.string.in_which_project), Modifier.padding(start = 16.dp, top = 12.dp).semantics { heading() }, colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    if (beginning.projects.isEmpty()) return Text(stringResource(R.string.no_folder_here_yet), Modifier.testTag("nowhere").padding(16.dp), colors.textSecondary, fontSize = 17.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.cellFill).selectableGroup()) {
        for (project in beginning.projects) ProjectRow(project, project.id == beginning.target?.id, !beginning.isBusy) { beginning.choose(project.id) }
    }
    Text(stringResource(R.string.claude_code_starts_there), Modifier.padding(16.dp, 4.dp, 16.dp, 16.dp), colors.textSecondary, fontSize = 13.sp)
}

/** Beside the button, so that it is read before she starts. */
@Composable
private fun Foot(beginning: Beginning, check: (() -> Unit)?, start: () -> Unit) = Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
    val phase = beginning.phase
    beginning.target?.let { ProjectWarning(it) }
    val kovanFailed = phase == Beginning.Phase.Unsure && beginning.kovanFailed
    val sentence = if (kovanFailed) R.string.kovan_did_not_say_whether else phase.sentence
    sentence?.let { Text(stringResource(it), Modifier.testTag("refusal").fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.danger, fontSize = 15.sp, textAlign = TextAlign.Center) }
    if (check != null && (kovanFailed || phase == Beginning.Phase.Failed(BeginResult.NoClaude))) Box(Modifier.testTag("check").fillMaxWidth().clickable(role = Role.Button, onClick = touched(check)).heightIn(48.dp), Alignment.Center) {
        Text(stringResource(R.string.connection_check), color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    if (phase == Beginning.Phase.Sending) Turning(Modifier)
    else Box(Modifier.testTag("start")) {
        HoneyButton(stringResource(if (phase == Beginning.Phase.Warns) R.string.start_all_the_same else R.string.start), !beginning.isBusy && beginning.target != null, press = start)
    }
}

@get:StringRes private val Beginning.Phase.sentence: Int? get() = when (this) {
    Beginning.Phase.Unsure -> R.string.not_certain_that_she_started
    is Beginning.Phase.Failed -> when (why) {
        BeginResult.NoProject -> R.string.this_folder_is_not_there_any
        BeginResult.TooMany -> R.string.too_many_agents_run
        BeginResult.NoClaude -> R.string.no_claude_code_there
        BeginResult.Unsigned -> R.string.could_not_sign
        BeginResult.Clock -> R.string.file_clocks
        BeginResult.Late -> R.string.too_late_nobody_started
        BeginResult.OldHost -> R.string.needs_newer_kovan_app
        BeginResult.NoAnswer, BeginResult.NotReached, BeginResult.KovanFailed -> R.string.the_computer_did_not_answer_look
        BeginResult.NotAllowed, is BeginResult.Began -> R.string.the_computer_does_not_allow_it
    }
    else -> null
}
