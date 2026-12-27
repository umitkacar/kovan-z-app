package io.github.umitkacar.kovanz.hive

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.Command
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.LeadsTheEarOn
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OnCommand
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.leadsTheEar
import io.github.umitkacar.kovanz.link.There
import io.github.umitkacar.kovanz.several.Region
import io.github.umitkacar.kovanz.several.says
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import kotlinx.coroutines.delay

/** The way through [many] who need the person, one after the other. */
@Composable
internal fun GoesThrough(many: Int, begin: () -> Unit) = Box(Modifier.testTag("go-through")) { Way(pluralStringResource(R.plurals.go_through, many, many), R.drawable.ic_hand, begin, Modifier) }

/** The same over several computers. */
@Composable
internal fun GoesThrough(needed: RoundOverAll.Companion.Needed, /** Where nobody waits here, the first step leaves this computer. Else null. */ leaves: RoundFurther?, begin: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val held = holdsHere(leaves, leaves?.held?.invoke().orEmpty())
    var isWarned by remember(leaves) { mutableStateOf(false) }
    val counts = hasStoodAMoment(isWarned)
    AsksAgain(isWarned, { leaves?.keeps?.invoke() == false }) { isWarned = false }
    var stays by remember(leaves) { mutableIntStateOf(0) }
    val words = if (held != null || isWarned) stringResource(held?.word ?: R.string.round_words_go) else ""
    val press: () -> Unit = {
        if (held != null) stays += 1
        else if (!isWarned && leaves?.keeps?.invoke() == false) { isWarned = true; stays += 1 }
        else if (!isWarned || counts) begin()
    }
    // Each press that goes nowhere is answered to the ear as well.
    var said by remember { mutableStateOf("") }
    LaunchedEffect(stays) { if (stays > 0) says(said, words) { said = it } }
    Box(Modifier.testTag("go-through")) {
        Way(pluralStringResource(R.plurals.go_through_on, needed.computers, needed.agents, needed.computers), R.drawable.ic_hand, press, Modifier)
        Region("go-through-heard", said)
    }
    if (words.isNotEmpty()) Text(words, Modifier.padding(horizontal = 16.dp), LocalPalette.current.textSecondary, fontSize = 13.sp)
}

/** While the warning stands the phone tries to save the words again. When it can, nothing is lost any more, and the warning goes. */
@Composable
private fun AsksAgain(isWarned: Boolean, losesWords: () -> Boolean, ends: () -> Unit) {
    val loses by rememberUpdatedState(losesWords)
    val goes by rememberUpdatedState(ends)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(isWarned, lifecycle) {
        if (isWarned) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { do delay(2_000) while (loses()); goes() }
    }
}

private val RoundOverAll.Held.word: Int get() = when (this) { RoundOverAll.Held.ANSWER -> R.string.round_answer_on_its_way; RoundOverAll.Held.FILES -> R.string.round_files_on_their_way; RoundOverAll.Held.OTHERS -> R.string.round_others_on_their_way }

/** What may be said of a computer that is not open. Null: nothing has to be. */
@Composable
internal fun There.sentence(name: String): String? = when (this) {
    There.Nobody -> null
    There.Silent -> stringResource(R.string.round_silent, name)
    There.Unclear -> stringResource(R.string.round_unclear, name)
    is There.Some, There.Perhaps, There.Unknown -> stringResource(R.string.round_perhaps_on, name)
}

/** How many wait there, as far as it is known. */
@Composable
private fun There.count(): String? = (this as? There.Some)?.run { pluralStringResource(if (isWhole) R.plurals.agents_wait else R.plurals.at_least_wait, many, many) }

/** Which of [those] keeps the person here now. It ends by itself when the wait has been long enough. */
@Composable
private fun holdsHere(further: RoundFurther?, those: Set<RoundOverAll.OnItsWay>): RoundOverAll.Held? {
    var held by remember(further?.all, those) { mutableStateOf(those.minOfOrNull { it.held }) }
    LaunchedEffect(further?.all, those) { while (further != null) { held = further.all.holds(those); if (held == null) break; delay(1_000) } }
    return held
}

/** An answer of mine that may not have arrived, or a message that is not hers yet: one that waits on the phone, or did not go, stands on her page alone, and nothing brings it from another one. What the computer keeps for her she gets, and that is no doubt. */
private val HerRoom.isInDoubt: Boolean
    get() = answering.phase is Answering.Phase.Sending || answering.phase == Answering.Phase.Unsure || talk.outgoing != null && talk.fate != TalkRoom.Fate.Sent || talk.kept.any { one -> talk.removalOf(one) != TalkMemory.Removal.TOO_LATE && (talk.isWantedBack(one) || talk.fateOf(one).let { it != TalkRoom.Fate.Sent && it !is TalkRoom.Fate.AtTheComputer }) }

/** It has left the phone for certain. One that goes only while her page stands there keeps its id, and is a message of now all the same. */
private val TalkRoom.Fate?.isGone: Boolean get() = this == null || this == TalkRoom.Fate.Sent || this is TalkRoom.Fate.AtTheComputer

/** Longer than for an answer to her question, or the words would change on a slow line with each reading. */
internal const val LAST_WORD_MS = 15_000L

/** The phone comes out of a pocket with the reading of an hour ago, and until the first call has failed nothing else says that it is old. */
@Composable
private fun isOfNow(reading: HiveReading): Boolean {
    fun now() = reading.isOfNow(SystemClock.elapsedRealtime(), LAST_WORD_MS)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var isOfNow by remember(reading) { mutableStateOf(now()) }
    LaunchedEffect(reading, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { try { while (true) { isOfNow = now(); delay(1_000) } } finally { isOfNow = false } }
    }
    return isOfNow
}

/**
 * Over the field of the one whose turn it is: who comes behind her, and the way there. It stands there with either word from the first
 * drawing on, and is as high with every text, or the buttons of her question would move under a thumb.
 */
@Composable
internal fun RoundRow(round: Round, reading: HiveReading, room: HerRoom, /** On a computer that is not open. */ somebodyWaits: Boolean, /** To the page of the computers. Null: there is one alone. */ computers: (() -> Unit)? = null, /** The way over the other computers. Null as well. */ further: RoundFurther? = null, goOn: (to: AgentId, mine: Round.Mine) -> Unit) {
    // Before anything can take the row away: what was written meanwhile has to count.
    val newest = room.talk.newest?.toString().orEmpty()
    val before = rememberSaveable(round.here?.agent?.pin, round.here?.agent?.process) { if (room.talk.newestFate.isGone) newest else "" }
    // Somebody writes on a low glass: the field and the talk have it alone.
    if (isShortOfRoom()) return
    val colors = LocalPalette.current
    val coming = if (reading.link == HiveReading.Link.LIVE) round.coming(reading) else emptyList()
    val nearest = coming.firstOrNull()
    // The computer has taken the answer, and the next reading will say what she does now.
    fun mineNow() = Round.Mine(room.isInDoubt, isAnswered = room.answering.phase is Answering.Phase.Sent, hasWritten = room.talk.newest?.toString().orEmpty() != before)
    val mine = mineNow()
    val waits = mine.isInDoubt || round.isAsked && !mine.isAnswered
    val isOfNow = isOfNow(reading)
    // Whoever was put off here comes behind the other computers, and one that has fallen silent holds nobody.
    val over = further?.takeIf { it.all.place != null }
    val others = over?.there?.invoke(null).orEmpty()
    val computer = if (over == null || nearest != null && !round.comesAgain(reading) || reading.link != HiveReading.Link.LIVE && isOfNow) null else over.all.next(others)
    val next = nearest.takeIf { computer == null }
    val isOver = next == null && computer == null && !round.isAsked && !mine.isInDoubt && isOfNow && round.isWhole(reading)
    LaunchedEffect(over?.all, isOver) { over?.run { all.nears(isOver); if (isOver) asks() } }
    val end = if (isOver) over?.run { all.end(there) } else null
    val open = end as? RoundOverAll.End.Open
    // The line goes with the computer, and with it what is still on its way.
    val onItsWay = holdsHere(over, over?.held?.invoke().orEmpty())
    // It is asked for all the while, or its time would begin anew whenever the next computer falls silent for a moment.
    val held = onItsWay.takeIf { computer != null }
    val isHeld = held != null
    val isToldByHerCard = held == RoundOverAll.Held.ANSWER && room.answering.phase is Answering.Phase.Sending
    // Words that no note has are on the glass alone.
    val hasWords = room.talk.hasWords
    var isWarned by remember(round.here?.agent, computer, hasWords) { mutableStateOf(false) }
    fun losesWords(): Boolean { room.talk.save(); return hasWords && !room.talk.isWritten || over?.keeps?.invoke() == false }
    AsksAgain(isWarned, { losesWords() }) { isWarned = false }
    // They wait, and nobody can say who they are: no page of the round is theirs.
    val unnamed = if (next != null || computer != null || !isOfNow) 0 else HiveCall.waiting(reading.sessions).count { (_, pane) -> pane.reach?.agent == null }
    val isLast = next == null && computer == null && !isOver && (round.isAsked || mine.isInDoubt) && isOfNow && over?.all?.rest(others).isNullOrEmpty()
    // One choice, and no `?.let { } ?: if`: that is two for Compose, and it would make anew what stands below whenever the first one comes or the last one goes.
    val words = when {
        next != null -> stringResource(R.string.round_comes_next, next.first.labels.getValue(next.second.id))
        held != null -> stringResource(held.word)
        isWarned -> stringResource(R.string.round_words_go)
        computer != null && over != null -> stringResource(R.string.round_next_computer, over.name(computer))
        open != null -> stringResource(R.string.round_seen_on, open.seen, open.of)
        // The others have not said yet that nobody waits there.
        end == RoundOverAll.End.Asking || isOver && over != null && end == null -> stringResource(R.string.round_asks_others)
        unnamed > 0 -> pluralStringResource(R.plurals.agents_need_you, unnamed, unnamed)
        else -> stringResource(if (isOver && over != null) R.string.round_nobody_waits else if (isOver) R.string.round_is_over else if (isLast) R.string.round_last_one else R.string.round_may_go_on)
    }
    val more = listOfNotNull(
        // The line is cut at its end, so what counts most stands first. What the person wrote goes nowhere with them; where it could not be saved, her page says so.
        if (isOver && over == null && somebodyWaits) stringResource(R.string.agent_waits_elsewhere) else null,
        open?.rest?.firstOrNull()?.let { (id, there) -> there.sentence(over!!.name(id)) },
        if (hasWords && !isWarned && !room.talk.isNotSaved) stringResource(R.string.round_your_words_stay) else null,
        others.firstOrNull { it.first == computer }?.second?.count(),
        next?.let { (_, pane) -> stringResource(pane.look.word) },
        if (computer == null && coming.size > 1) pluralStringResource(R.plurals.round_more, coming.size - 1, coming.size - 1) else null,
    ).joinToString(" · ")
    val hers = next?.second?.reach?.agent
    val act: (() -> Unit)? = if (hers != null) ({ goOn(hers, mine) }) else if (computer != null && over != null) ({ if (!isWarned && losesWords()) isWarned = true else over.goes(computer) { mineNow() } }) else null
    val button = if (waits) R.string.round_later else R.string.round_next
    // Whoever is told that somebody waits elsewhere finds the way there under the same words.
    val leads = computers?.takeIf { isOver && if (over == null) somebodyWaits else open != null }
    // One place for both words and for every name: what has just come there does not count yet.
    val counts = hasStoodAMoment(listOf(round.here?.agent, hers ?: computer, if (leads != null) R.string.computers else button, isHeld, isWarned)) && !isHeld
    // When nobody comes next any more the button goes, and a screen reader may stand on it.
    val way = remember { EarsRoom() }
    val sentence = remember { EarsPlace() }
    LeadsTheEarOn(act != null, way, sentence, leads = act == null)
    OnCommand(Command.NEXT, act != null) { if (counts) act?.invoke() }
    LettersUpTo(BESIDE_THE_PAGE) { Row(Modifier.testTag("round").fillMaxWidth().padding(start = 18.dp, end = 6.dp).height(56.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        // The ear is led here before a touch counts, so the row is never called switched off: a touch that comes too early does nothing.
        val go = leads?.let { touched(it) }
        val toThem = if (go == null) Modifier else Modifier.clickable(onClickLabel = stringResource(R.string.touch_show_your_computers), role = Role.Button) { if (counts) go() }
        Row(Modifier.weight(1f).fillMaxHeight().leadsTheEar(sentence).then(toThem).semantics(mergeDescendants = true) { if (!isToldByHerCard) liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // As in a list: two agents of one folder are told apart by the end of their names.
                Text(words, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = if (next == null) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis)
                if (more.isNotEmpty()) Text(more, color = colors.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (leads != null) Box(Modifier.padding(end = 12.dp)) { Arrow() }
        }
        if (act != null) Box(Modifier.testTag("round-goes").then(way.watched).onGloballyPositioned { over?.all?.buttonAt = it.boundsInWindow() }.alpha(if (counts) 1f else 0.45f).clickable(counts, role = Role.Button, onClick = touched(act)).widthIn(64.dp).heightIn(48.dp).padding(horizontal = 12.dp), Alignment.Center) {
            Text(stringResource(button), color = colors.honey, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    } }
}
