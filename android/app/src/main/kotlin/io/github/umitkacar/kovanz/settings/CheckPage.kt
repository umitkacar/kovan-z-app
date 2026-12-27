package io.github.umitkacar.kovanz.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.ComputerCheck.State
import io.github.umitkacar.kovanz.contract.ComputerCheck.Subject
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.joy.Page
import io.github.umitkacar.kovanz.joy.Section
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.ConnectionCheck
import io.github.umitkacar.kovanz.link.ConnectionReport
import io.github.umitkacar.kovanz.link.ConnectionReport.Trouble
import io.github.umitkacar.kovanz.link.withCode

/** Why does something not work? What the phone reaches just now, and what the computer says about itself (ConnectionCheckPage of the iPhone app). */
@Composable
internal fun CheckPage(check: ConnectionCheck, close: () -> Unit) = Page(R.string.connection_check, close) {
    // Not again when the phone is turned.
    var hasLooked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(check) { if (!hasLooked) { hasLooked = true; check.open() } }
    check.report?.let { report ->
        Section(null, null) {
            val troubles = report.troubles
            if (troubles.isEmpty()) Finding(true, R.string.everything_is_there)
            for (trouble in troubles) Finding(false, *trouble.words)
        }
        if (report.ways.isNotEmpty()) Section(R.string.ways_to_the_computer, R.string.at_home_the_wifi_answers) { for (way in report.ways) Way(way) }
        val said = report.word as? ConnectionReport.Word.Checks
        if (said != null && (said.kovan != null || listOf(Subject.KOVAN, Subject.CLAUDE, Subject.QUESTIONS).any { report.stateOf(it) == State.OK })) Section(R.string.file_on_the_computer, null) {
            if (report.stateOf(Subject.KOVAN) == State.OK) Finding(true, R.string.kovan_answers)
            if (report.stateOf(Subject.CLAUDE) == State.OK) Finding(true, R.string.claude_is_found)
            if (report.stateOf(Subject.QUESTIONS) == State.OK) Finding(true, R.string.questions_come)
            said.kovan?.let { Fact(stringResource(R.string.version), it) }
        }
    }
    Section(null, null) {
        val colors = LocalPalette.current
        Row(
            Modifier.testTag("again").fillMaxWidth().clickable(!check.looks, role = Role.Button, onClick = check::look).heightIn(56.dp).padding(16.dp, 12.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.check_again), Modifier.weight(1f), if (check.looks) colors.textSecondary else colors.honey, fontSize = 17.sp)
            if (check.looks) CircularProgressIndicator(Modifier.testTag("looks").size(20.dp).clearAndSetSemantics {}, colors.honey, 2.dp)
        }
    }
}

@Composable
private fun Finding(isGood: Boolean, @StringRes vararg words: Int) = Row(
    Modifier.testTag(if (isGood) "good" else "trouble").fillMaxWidth().semantics(mergeDescendants = true) {}.padding(16.dp, 12.dp), Arrangement.spacedBy(10.dp),
) {
    val colors = LocalPalette.current
    val state = stringResource(if (isGood) R.string.in_order else R.string.look_at_this)
    Icon(painterResource(if (isGood) R.drawable.ic_check else R.drawable.ic_failed), state, Modifier.size(20.dp), if (isGood) colors.leaf else colors.coral)
    Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) { for (one in words) Text(withCode(stringResource(one)), color = colors.textPrimary, fontSize = 15.sp) }
}

@Composable
private fun Way(way: ConnectionReport.Way) = Row(Modifier.testTag("way").fillMaxWidth().semantics(mergeDescendants = true) {}.padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val colors = LocalPalette.current
    // Beside the address the word would leave it hardly any room.
    val isLarge = hasLargeLetters()
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(way.address.kind.words, color = colors.textPrimary, fontSize = 17.sp)
        Text(way.address.toString(), color = colors.textSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        if (isLarge) Answers(way)
    }
    if (!isLarge) Answers(way)
}

@Composable
private fun Answers(way: ConnectionReport.Way) = Text(
    stringResource(if (way.isUsed) R.string.way_in_use else if (way.answers) R.string.way_answers else R.string.no_answer_from_here),
    color = if (way.answers) LocalPalette.current.leaf else LocalPalette.current.textSecondary, fontSize = 15.sp,
)

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
    Text(name, color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    Text(value, Modifier.weight(1f), LocalPalette.current.textSecondary, fontSize = 15.sp)
}

internal val Address.Kind.words: String @Composable get() = when (this) {
    Address.Kind.WIFI -> stringResource(R.string.wi_fi)
    Address.Kind.TAILSCALE -> "Tailscale"
    Address.Kind.OTHER -> stringResource(R.string.direct)
}

private val Trouble.words: IntArray get() = when (this) {
    Trouble.Silent -> intArrayOf(R.string.check_silent, R.string.check_sleeps, R.string.check_no_serve, R.string.check_no_tailscale, R.string.check_other_network)
    Trouble.Stuck -> intArrayOf(R.string.check_stuck)
    Trouble.Cut -> intArrayOf(R.string.check_cut)
    Trouble.Stranger -> intArrayOf(R.string.check_stranger)
    Trouble.Clock -> intArrayOf(R.string.check_clock)
    Trouble.OldHost -> intArrayOf(R.string.needs_newer_kovan_app)
    Trouble.Failed -> intArrayOf(R.string.check_failed)
    Trouble.KovanOff -> intArrayOf(R.string.check_kovan_off)
    Trouble.KovanOld -> intArrayOf(R.string.check_kovan_old)
    Trouble.NoClaude -> intArrayOf(R.string.check_no_claude)
    Trouble.NoQuestions -> intArrayOf(R.string.check_no_questions)
    Trouble.TailscaleNotHere -> intArrayOf(R.string.check_tailscale_not_here)
    is Trouble.Gone -> intArrayOf(if (subject == Subject.TAILSCALE) R.string.check_tailscale_gone else R.string.check_wifi_gone)
    is Trouble.NotKnown -> intArrayOf(when (subject) {
        Subject.KOVAN -> R.string.check_kovan_unknown
        Subject.CLAUDE -> R.string.check_claude_unknown
        Subject.QUESTIONS -> R.string.check_questions_unknown
        Subject.WIFI, Subject.TAILSCALE -> R.string.check_ways_unknown
    })
}
