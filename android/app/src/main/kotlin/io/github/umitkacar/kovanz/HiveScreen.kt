package io.github.umitkacar.kovanz

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The hive so many seconds after it was opened: the queen's place, who waits, and a cell for every agent. */
@Composable
fun HiveScreen(hive: SampleHive, seconds: Long, modifier: Modifier = Modifier, answers: List<SampleAnswer> = emptyList()) {
    val colors = LocalPalette.current
    val language = stringResource(R.string.language)
    val agents = hive.at(seconds, answers)
    Box(modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 560.dp).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(stringResource(R.string.hive), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            QueensPlace(agents)
            agents.filter { it.state == AgentState.NEEDS_YOU }.let { waiting ->
                waiting.firstOrNull()?.let { Question(it, waiting.size - 1, language) }
            }
            Text(hive.computer[language], Modifier.semantics { heading() }, colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Comb(agents, language)
        }
    }
}

@Composable
private fun QueensPlace(agents: List<SampleAgent>) {
    val colors = LocalPalette.current
    val count = agents.groupingBy { it.state }.eachCount().withDefault { 0 }
    val waiting = count.getValue(AgentState.NEEDS_YOU)
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.cellFill).border(1.dp, colors.cellStroke.copy(alpha = 0.45f), shape)) {
        HiveScene(agents)
        Column(Modifier.padding(16.dp, 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                when {
                    waiting > 0 -> pluralStringResource(R.plurals.agents_need_you, waiting, waiting)
                    count.getValue(AgentState.WORKING) > 0 -> stringResource(R.string.hive_is_busy)
                    else -> stringResource(R.string.hive_is_resting)
                },
                color = if (waiting > 0) colors.coral else colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            )
            val others = listOf(
                AgentState.WORKING to R.string.count_working, AgentState.STANDBY to R.string.count_standby, AgentState.DONE to R.string.count_done,
            ).filter { count.getValue(it.first) > 0 }.map { stringResource(it.second, count.getValue(it.first)) }
            Text(others.joinToString(" · ").ifEmpty { stringResource(R.string.nobody_else_at_work) }, color = colors.textSecondary, fontSize = 15.sp)
        }
    }
}

/** What the queen brings: who asks, and what. The answer comes with the talk, in a later step. */
@Composable
private fun Question(agent: SampleAgent, others: Int, language: String) {
    val colors = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.cellFill).border(1.5.dp, colors.coral.copy(alpha = 0.75f), shape)
            .padding(16.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (others == 0) stringResource(R.string.agent_needs_you, agent.name) else stringResource(R.string.agent_and_more_need_you, agent.name, others),
            color = colors.coral, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        )
        agent.question?.let { Text(it[language], color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
    }
}
