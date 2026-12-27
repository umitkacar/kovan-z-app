package io.github.umitkacar.kovanz.joy

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.umitkacar.kovanz.Hexagon
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hive.CellBee
import io.github.umitkacar.kovanz.hive.LooksAgain
import io.github.umitkacar.kovanz.hive.PaneLook
import io.github.umitkacar.kovanz.hive.Pulled
import kotlinx.coroutines.launch

@get:StringRes internal val Song.title get() = when (this) {
    Song.EVENING -> R.string.song_evening
    Song.HONEY -> R.string.song_honey
    Song.WALK -> R.string.song_walk
    Song.MEADOW -> R.string.song_meadow
    Song.COMB -> R.string.song_comb
    Song.SUNRISE -> R.string.song_sunrise
    Song.FEAST -> R.string.song_feast
}
@get:StringRes private val Song.Pace.word get() = when (this) {
    Song.Pace.SLOW -> R.string.pace_slow
    Song.Pace.MEDIUM -> R.string.pace_medium
    Song.Pace.LIVELY -> R.string.pace_lively
}
@get:StringRes private val SoundSet.title get() = when (this) {
    SoundSet.WINGS -> R.string.set_wings
    SoundSet.WOOD -> R.string.set_wood
    SoundSet.DROP -> R.string.set_drop
    SoundSet.BELL -> R.string.set_bell
    SoundSet.FELT -> R.string.set_felt
}

/** Music and sounds. Settings opens it; [voices] opens the page about what the bees say. */
@Composable
fun SoundPage(choosing: SoundChoosing, voices: () -> Unit, close: () -> Unit) {
    // Who leaves the page, or the app, has quiet.
    DisposableEffect(choosing) { onDispose(choosing::stop) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { choosing.stop() }
    val choice = choosing.choice
    Page(R.string.music_and_sounds, close) {
        Section(R.string.music, R.string.touch_a_piece) {
            Toggle(R.string.music_when_the_app_opens, choice.switches.song, turn = choosing::music)
            if (choice.switches.song) for (song in Song.entries) {
                Choice(stringResource(song.title), stringResource(song.pace.word), song == choice.song, song == choosing.heard) { choosing.piece(song) }
            }
        }
        Section(R.string.sounds, R.string.every_set_says_the_same) {
            Toggle(R.string.the_hive_calls, choice.switches.sounds, turn = choosing::calls)
            Toggle(R.string.tap_sounds, choice.switches.touches, turn = choosing::touches)
            if (choice.switches.sounds || choice.switches.touches) for (set in SoundSet.entries) {
                Choice(stringResource(set.title), null, set == choice.set, false) { choosing.set(set) }
            }
        }
        Section(null, null) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = voices).heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(stringResource(R.string.what_the_bees_say), Modifier.weight(1f), LocalPalette.current.textPrimary, fontSize = 17.sp)
                Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), LocalPalette.current.textSecondary)
            }
        }
    }
}

/** What the bees say: every state of an agent, with her picture, what it means, and her voice under the finger. */
@Composable
fun VoicesPage(choosing: SoundChoosing, close: () -> Unit) = Page(R.string.what_the_bees_say, close) {
    val colors = LocalPalette.current
    Section(null, R.string.every_agent_has_a_pitch) {
        for ((state, look, meaning) in voices) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing.voice(state) }.padding(16.dp, 14.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                CellBee(look, Worker.entries[choosing.pitch % Worker.entries.size])
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(look.word), color = colors.of(look.tone), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(meaning), color = colors.textSecondary, fontSize = 15.sp)
                }
                Icon(painterResource(R.drawable.ic_sound), null, Modifier.size(20.dp), colors.textSecondary)
            }
        }
    }
}

private val voices = listOf(
    Triple(Pane.State.WORKING, PaneLook.WORKING, R.string.voice_working),
    Triple(Pane.State.IDLE, PaneLook.STANDBY, R.string.voice_idle),
    Triple(Pane.State.BLOCKED, PaneLook.NEEDS_YOU, R.string.voice_blocked),
    Triple(Pane.State.DONE, PaneLook.DONE, R.string.voice_done),
    Triple(Pane.State.DOWN, PaneLook.DOWN, R.string.voice_down),
    Triple(Pane.State.UNKNOWN, PaneLook.UNKNOWN, R.string.voice_unknown),
)

@Composable
internal fun Page(@StringRes title: Int, close: () -> Unit, /** For whoever pulls it down. */ refresh: (suspend () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = close)
    val colors = LocalPalette.current
    val scope = rememberCoroutineScope()
    Pulled(refresh, Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 560.dp).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(56.dp), verticalAlignment = Alignment.CenterVertically) {
                val back = stringResource(R.string.back)
                Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = close).semantics { contentDescription = back }, Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_back), null, Modifier.size(20.dp), colors.textPrimary)
                }
                Text(stringResource(title), Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (refresh != null && !hasLargeLetters()) LooksAgain { scope.launch { refresh() } }
            }
            // Beside it a long word of the title would be broken in two.
            if (refresh != null && hasLargeLetters()) Box(Modifier.align(Alignment.End)) { LooksAgain { scope.launch { refresh() } } }
            content()
        }
    }
}

@Composable
internal fun Section(@StringRes title: Int?, @StringRes below: Int?, rows: @Composable ColumnScope.() -> Unit) {
    val colors = LocalPalette.current
    title?.let { Text(stringResource(it), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() }, colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
    val shape = RoundedCornerShape(26.dp)
    Column(Modifier.padding(top = if (title == null) 16.dp else 0.dp).fillMaxWidth().clip(shape).background(colors.cellFill).border(1.dp, colors.cellStroke.copy(alpha = 0.45f), shape), content = rows)
    below?.let { Text(stringResource(it), Modifier.padding(16.dp, 8.dp), colors.textSecondary, fontSize = 13.sp) }
}

/** The whole row is the switch, for a finger and for a screen reader. */
@Composable
internal fun Toggle(@StringRes words: Int, isOn: Boolean, /** False: it takes no touch now. */ isFree: Boolean = true, turn: (Boolean) -> Unit) {
    val colors = LocalPalette.current
    // Not by its `enabled`: whoever goes with the keys would lose their place each time.
    Row(Modifier.fillMaxWidth().alpha(if (isFree) 1f else 0.45f).semantics { if (!isFree) disabled() }.toggleable(isOn, role = Role.Switch) { if (isFree) turn(it) }.heightIn(56.dp).padding(16.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(stringResource(words), Modifier.weight(1f), colors.textPrimary, fontSize = 17.sp)
        Switch(isOn, null, colors = SwitchDefaults.colors(checkedTrackColor = colors.accent, checkedThumbColor = colors.background, uncheckedTrackColor = colors.background, uncheckedThumbColor = colors.textSecondary, uncheckedBorderColor = colors.textSecondary))
    }
}

/** One of several: a cell of the comb, the name, and the mark on the chosen one. */
@Composable
private fun Choice(title: String, note: String?, isChosen: Boolean, isHeard: Boolean, choose: () -> Unit) {
    val colors = LocalPalette.current
    val row = Modifier.fillMaxWidth().selectable(isChosen, role = Role.RadioButton, onClick = choose).heightIn(56.dp).padding(16.dp, 7.dp)
    @Composable fun Cell() {
        val shape = Hexagon(5.dp)
        Box(Modifier.size(38.dp, 42.dp).background(colors.cellLight, shape).border(if (isChosen) 2.dp else 1.dp, if (isChosen) colors.honey else colors.cellStroke, shape), Alignment.Center) {
            Icon(painterResource(if (isHeard) R.drawable.ic_sound else R.drawable.ic_note), null, Modifier.size(18.dp), if (isChosen) colors.honey else colors.textSecondary)
        }
    }
    @Composable fun Name(place: Modifier) = Text(title, place, colors.textPrimary, fontSize = 17.sp, fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal)
    @Composable fun Note() { note?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) } }
    @Composable fun Mark() = Box(Modifier.size(20.dp)) { if (isChosen) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), colors.honey) }
    // Side by side the largest letters would break the words in the middle.
    if (hasLargeLetters()) Column(row, Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Cell(); Mark() }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Name(Modifier); Note() }
    } else Row(row, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Cell(); Name(Modifier.weight(1f)); Note(); Mark() }
}
