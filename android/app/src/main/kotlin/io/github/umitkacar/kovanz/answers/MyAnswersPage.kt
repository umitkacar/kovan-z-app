package io.github.umitkacar.kovanz.answers

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BeforeWords
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.happened.pageOf
import io.github.umitkacar.kovanz.hive.CellBee
import io.github.umitkacar.kovanz.hive.HerName
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.hive.rows
import io.github.umitkacar.kovanz.hive.worker
import io.github.umitkacar.kovanz.tasks.Bar
import io.github.umitkacar.kovanz.tasks.Said
import io.github.umitkacar.kovanz.timeText

/**
 * What the person allowed and denied from this phone. It is there to be read: nothing on it answers anything. A tap opens the page of the
 * agent while she is there, for the command and what came of it stand in her talk.
 */
@Composable
internal fun MyAnswersPage(answers: MyAnswers, reading: HiveReading, /** Whose page stands beside the list. */ beside: Pair<String, String>?, open: (Session, Pane) -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    LaunchedEffect(answers) { answers.dropOld() }
    val colors = LocalPalette.current
    var asks by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.testTag("my-answers").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 560.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
            // Its name takes two lines in Turkish, and they stand close to the edge of the bar.
            item { Box(Modifier.padding(bottom = 8.dp)) { Bar(stringResource(R.string.my_answers), close) } }
            if (answers.all.isEmpty()) item { Said(R.string.no_answers_yet, R.string.answers_stay_seven_days, R.drawable.queen_still) }
            else {
                rows(answers.all, { row -> beside != null && reading.sessions.pageOf(row.agent)?.let { (session, pane) -> session.id to pane.id } == beside }, key = { "${it.id}" }) { row ->
                    val page = reading.sessions.pageOf(row.agent)
                    // The name that she has in the hive. The one of then when she is not there any more, and then nothing opens.
                    if (page == null) MyAnswerRow(row, row.name, Worker.of(row.name), isThere = false, isOpen = false, open = null)
                    else page.let { (session, pane) -> MyAnswerRow(row, session.labels[pane.id] ?: row.name, pane.worker, isThere = true, isOpen = session.id to pane.id == beside) { open(session, pane) } }
                }
                val words = listOf(R.string.allowed_is_what_you_tapped, R.string.only_your_own_answers, R.string.answers_stay_seven_days)
                items(words.size) { Text(stringResource(words[it]), Modifier.testTag("foot").padding(start = 16.dp, top = if (it == 0) 12.dp else 4.dp, end = 16.dp), colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp) }
                item {
                    Box(Modifier.testTag("forget-all").padding(top = 12.dp).fillMaxWidth().clickable(role = Role.Button) { asks = true }.heightIn(56.dp).padding(16.dp, 12.dp), Alignment.CenterStart) {
                        Text(stringResource(R.string.forget_all), color = colors.danger, fontSize = 17.sp)
                    }
                }
            }
        }
    }
    WhenLeft { asks = false }
    if (asks) AlertDialog(
        onDismissRequest = { asks = false }, title = { Text(stringResource(R.string.forget_all_your_answers), fontSize = 20.sp) },
        text = { QuestionText { Text(stringResource(R.string.the_list_goes_the_yes_stays), fontSize = 15.sp) } },
        confirmButton = { LateYes({ /* What the phone could not remove stands there still, and so does the question. */ if (answers.forgetAll()) asks = false }) { Text(stringResource(R.string.forget_all), color = colors.danger) } },
        dismissButton = { TextButton({ asks = false }) { Text(stringResource(R.string.cancel), color = colors.textSecondary) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

@Composable
internal fun MyAnswerRow(row: MyAnswer, name: String, worker: Worker, isThere: Boolean, /** Her page stands beside the list. */ isOpen: Boolean, open: (() -> Unit)?) {
    val colors = LocalPalette.current
    Row(
        Modifier.testTag("answer").fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open)).padding(16.dp, 14.dp)
            .semantics(mergeDescendants = true) { if (isOpen) selected = true },
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        BeforeWords({ CellBee(if (isThere) PaneLook.STANDBY else PaneLook.DOWN, worker) }, Modifier.weight(1f)) { place -> Column(place, Arrangement.spacedBy(3.dp)) {
            HerName(name)
            // No colour that praises: a yes is not yet a good end.
            Line(listOfNotNull(stringResource(row.said.words), row.tool).joinToString(" · "), if (row.said == MyAnswer.Said.DENIED) R.drawable.ic_denied else R.drawable.ic_check, colors.textSecondary)
            Line(listOf(timeText(row.atMs), stringResource(row.fate.words)).joinToString(" · "), row.fate.sign, if (row.fate == MyAnswer.Fate.ARRIVED) colors.textSecondary else colors.honey)
        } }
        if (open != null) Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary.copy(alpha = 0.5f))
    }
}

@Composable
private fun Line(words: String, @DrawableRes sign: Int, tone: Color) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(painterResource(sign), null, Modifier.padding(top = 2.dp).size(16.dp), tone)
    Text(words, color = LocalPalette.current.textSecondary, fontSize = 15.sp)
}

private val MyAnswer.Said.words: Int get() = when (this) {
    MyAnswer.Said.ALLOWED -> R.string.allowed
    MyAnswer.Said.FOR_GOOD -> R.string.allowed_for_good
    MyAnswer.Said.DENIED -> R.string.denied
    MyAnswer.Said.OTHER -> R.string.answered_otherwise
}

/** The question mark stands only where nobody knows it. */
@get:DrawableRes
internal val MyAnswer.Fate.sign: Int get() = when (this) {
    MyAnswer.Fate.ARRIVED -> R.drawable.ic_clock
    MyAnswer.Fate.NOT_ARRIVED -> R.drawable.ic_failed
    MyAnswer.Fate.UNKNOWN -> R.drawable.ic_unsure
}

private val MyAnswer.Fate.words: Int get() = when (this) {
    MyAnswer.Fate.ARRIVED -> R.string.answer_arrived
    MyAnswer.Fate.NOT_ARRIVED -> R.string.answer_did_not_arrive
    MyAnswer.Fate.UNKNOWN -> R.string.answer_may_have_arrived
}
