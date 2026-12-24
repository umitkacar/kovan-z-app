package io.github.umitkacar.kovanz.hive

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.AgentState
import io.github.umitkacar.kovanz.HiveScreen
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.SampleAnswer
import io.github.umitkacar.kovanz.SampleHive
import io.github.umitkacar.kovanz.Under
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.talk.AgentPage
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.GivenCard
import io.github.umitkacar.kovanz.talk.GivenPage
import io.github.umitkacar.kovanz.talk.GivenShelf
import io.github.umitkacar.kovanz.talk.QuestionCard
import io.github.umitkacar.kovanz.talk.SampleTalks
import io.github.umitkacar.kovanz.talk.TalkReading
import kotlinx.coroutines.launch

internal enum class Look(@param:DrawableRes val picture: Int, @param:StringRes val word: Int) { HIVE(R.drawable.ic_hexagon, R.string.hive), LIST(R.drawable.ic_list, R.string.list) }

/** The phone keeps the choice, as the iPhone app does. */
internal class LookStore(context: Context) {
    private val kept = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    var look: Look
        get() = if (kept.getString("sessions", null) == "list") Look.LIST else Look.HIVE
        set(value) = kept.edit().putString("sessions", if (value == Look.LIST) "list" else "hive").apply()
}

/** The hive, or the same agents as a list. */
@Composable
fun HiveOrList(hive: SampleHive, talks: SampleTalks, seconds: Long, answers: List<SampleAnswer>, answer: (name: String, n: Int) -> Unit) {
    val language = stringResource(R.string.language)
    val startMs = rememberSaveable { System.currentTimeMillis() - seconds * 1000 }
    val nowMs = startMs + seconds * 1000
    val reading = hive.reading(seconds, language, answers)
    val session = reading.sessions.single()
    // By the id of the pane: two agents can have one name.
    val read = remember(language) { mutableStateMapOf<String, TalkReading>() }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // Whoever comes back from a talk finds the list where it was.
    val screens = rememberSaveableStateHolder()
    fun page(pane: Pane) = talks.page(pane.name, language, startMs, seconds, answers)
    val answering = remember { Answering() }
    val scope = rememberCoroutineScope()
    var takenOut by remember { mutableStateOf(emptySet<String>()) }
    val pane = session.panes.firstOrNull { it.id == opened }
    if (pane != null) {
        LaunchedEffect(pane.id, language, seconds, answers) {
            page(pane)?.let { read[pane.id] = read[pane.id]?.newer(it, nowMs) ?: TalkReading().latest(it, nowMs) }
        }
        val asked = talks.question(pane.name, language, answers)
        val her = talks.agent(pane.name)
        LaunchedEffect(asked, her) { answering.show(asked, her) }
        val question = answering.question?.takeIf { answering.agent == her }
        val card: (@Composable () -> Unit)? = if (question == null) null else ({
            QuestionCard(question, answering) { choice ->
                scope.launch { answering.answer(choice.n, question.hash) { n, _, _, _ -> answer(pane.name, n); AnswerResult.SENT } }
            }
        })
        // As with a computer: the card, the page over the talk, and the way to take it out.
        val shelf = remember(her, language) { GivenShelf(talks.way(pane.name, language, startMs), scope) }
        val given = remember(her, language, takenOut) { page(pane)?.given.orEmpty().filter { it.id !in takenOut } }
        val shown = shelf.shown
        Box(Modifier.fillMaxSize()) {
            Under(shown != null) {
                AgentPage(session.labels.getValue(pane.id), pane, read[pane.id] ?: TalkReading(), card, given = given,
                    givenCard = { file -> GivenCard(file, shelf.loading == file.id, shelf.trouble[file.id], { shelf.tap(file) }) { takenOut = takenOut + file.id } },
                    seen = { id -> read[pane.id]?.let { read[pane.id] = it.seen(id) } }, older = {}) { shelf.leave(); opened = null }
            }
            if (shown != null) Box(Modifier.pointerInput(Unit) {}) { GivenPage(shown) { shelf.close() } }
        }
        return
    }
    screens.SaveableStateProvider("agents") {
        val kept = LocalContext.current.let { remember(it) { LookStore(it) } }
        var look by remember { mutableStateOf(kept.look) }
        val bar = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        Column(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
            Row(Modifier.windowInsetsPadding(bar).fillMaxWidth().padding(horizontal = 16.dp), Arrangement.End) { LookSwitch(look) { look = it; kept.look = it } }
            val below = Modifier.weight(1f).consumeWindowInsets(bar)
            when (look) {
                Look.HIVE -> HiveScreen(hive, seconds, below, answers)
                Look.LIST -> Box(below.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    AgentList(reading, Modifier.windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 560.dp),
                        PaddingValues(16.dp), stringResource(R.string.hive)) { _, chosen, _ ->
                        page(chosen)?.let { read[chosen.id] = (read[chosen.id] ?: TalkReading()).latest(it, nowMs) }
                        opened = chosen.id
                    }
                }
            }
        }
    }
}

@Composable
internal fun LookSwitch(look: Look, choose: (Look) -> Unit) {
    val colors = LocalPalette.current
    val words = stringResource(R.string.layout)
    // By day the iPhone's ground under the two cannot be told from the page.
    val isNight = isSystemInDarkTheme()
    val ground = if (isNight) colors.textPrimary.copy(alpha = 0.07f) else Color.Transparent
    val chosen = colors.textPrimary.copy(alpha = if (isNight) 0.15f else 0.1f)
    Row(Modifier.background(ground, CircleShape).selectableGroup().semantics { contentDescription = words }) {
        for (one in Look.entries) {
            val word = stringResource(one.word)
            Box(
                Modifier.size(48.dp).selectable(look == one, role = Role.RadioButton) { choose(one) }.semantics { contentDescription = word }.padding(6.dp)
                    .clip(RoundedCornerShape(10.dp)).background(if (look == one) chosen else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(one.picture), null, Modifier.size(20.dp), colors.textSecondary) }
        }
    }
}

/** The sample hive as a computer would have told it. */
internal fun SampleHive.reading(seconds: Long, language: String, answers: List<SampleAnswer> = emptyList()): HiveReading {
    val panes = at(seconds, answers).mapIndexed { i, agent ->
        val state = when (agent.state) {
            AgentState.WORKING -> Pane.State.WORKING
            AgentState.NEEDS_YOU -> Pane.State.BLOCKED
            AgentState.DONE -> Pane.State.DONE
            AgentState.STANDBY -> Pane.State.IDLE
        }
        Pane("%$i", agent.name, "sample", state, detail = null, needsAttention = false, reach = null, task = agent.task[language])
    }
    return HiveReading().read(listOf(Session("sample", computer[language], panes)), 0)
}
