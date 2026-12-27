package io.github.umitkacar.kovanz.talk

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Waiting
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.dayAndTime
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.hive.AgentRow
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.OldReading
import io.github.umitkacar.kovanz.hive.heading
import io.github.umitkacar.kovanz.hive.keys
import io.github.umitkacar.kovanz.hive.labels
import io.github.umitkacar.kovanz.hive.rows
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.share.canBeGiven
import io.github.umitkacar.kovanz.tasks.Bar
import java.util.Locale

/** The answer that the person wants to give to somebody else, and where she who wrote it works. It lies in the memory alone, until an agent was chosen. */
data class Giving(val words: String, val atMs: Long, /** The computer has sent the beginning alone. */ val isCut: Boolean, val agent: AgentId, val name: String, val session: String, /** As the hive calls it. */ val place: String, val project: ProjectWord?) {
    /** How far apart two agents work. */
    enum class Apart { NOT, SESSION, PROJECT, /** Of one of the two nobody can say the project, and the sessions differ. */ UNKNOWN }

    fun apart(there: Session, her: Pane): Apart {
        val (one, other) = project?.same to her.reach?.project?.same
        return when {
            one != null && other != null && one != other -> Apart.PROJECT
            there.id == session -> Apart.NOT
            one == null || other == null -> Apart.UNKNOWN
            else -> Apart.SESSION
        }
    }
}

/** The head of the words of another agent in each language of the app: a message can be older than the choice of the language. */
internal fun Context.headsOfTheWords(): List<String> = listOf("en", "tr").map {
    createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(it)) }).getString(R.string.head_of_the_words)
}

/** Null: there are none in this message. */
@Composable
internal fun rememberWordsOfAnother(message: String): WordsOfAnother.Read? {
    val phone = LocalContext.current
    return remember(message, phone) { if ("\n>" in message) WordsOfAnother.read(message, phone.headsOfTheWords()) else null }
}

/** In parts for the ear and the keys. With an end of a line between them they are all of it. */
internal fun piecesOf(marked: String): List<String> {
    val all = mutableListOf<MutableList<String>>()
    for (line in marked.split('\n')) {
        val last = all.lastOrNull()
        if (last == null || last.last() == ">" && line != ">" || last.size == LINES) all += mutableListOf(line) else last += line
    }
    return all.map { it.joinToString("\n") }
}

/** No part is much higher than a glass. */
private const val LINES = 20

private fun LazyListScope.showsPieces(all: List<String>) = items(all.size, { "piece $it" }) {
    val colors = LocalPalette.current
    Text(all[it], Modifier.testTag("piece").fillMaxWidth().background(colors.cellFill).focusable().padding(16.dp, 1.dp), colors.textPrimary, fontSize = 15.sp, lineHeight = 22.sp)
}

/**
 * All of her words as they will go, and below their end the agents of this computer. A touch on one lays them over the field of her talk:
 * nothing is sent from here.
 */
@Composable
internal fun GivePage(given: Giving, /** Of the computer from which the words came, and of no other. */ reading: HiveReading, /** Whose words lie over the field of this one already, or come back there with her page. */ liesThere: (AgentId) -> String?, toHer: (Session, Pane, AgentId, WordsOfAnother, from: String?) -> Unit, cancel: () -> Unit) {
    BackHandler(onBack = cancel)
    val colors = LocalPalette.current
    val phone = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val head = stringResource(R.string.head_of_the_words)
    val card = remember(given, head, locale) { WordsOfAnother.of(head, given.name, dayAndTime(phone, locale, given.atMs), given.words) }
    val pieces = remember(card) { card?.let { piecesOf(it.marked) }.orEmpty() }
    val isLive = reading.link == HiveReading.Link.LIVE
    // The button that opened this page may have been tapped twice.
    val counts = hasStoodAMoment(isLive)
    val hers = if (!isLive) emptyList() else reading.sessions.keys { it.id }.zip(reading.sessions).map { (place, session) -> Triple(place, session, session.panes.filter { it.canBeGiven && it.reach?.agent != given.agent }) }.filter { it.third.isNotEmpty() }
    var chosen by remember(given) { mutableStateOf<AgentId?>(null) }
    /** The person knows that she works elsewhere. */
    var isElsewhere by remember(given) { mutableStateOf(false) }
    val there = hers.firstNotNullOfOrNull { (_, session, panes) -> panes.firstOrNull { it.reach?.agent == chosen }?.let { session to it } }
    // She has gone, or nobody knows any more who is there.
    LaunchedEffect(there == null) { if (there == null) { chosen = null; isElsewhere = false } }
    WhenLeft { chosen = null; isElsewhere = false }
    @Composable fun works(session: Session, pane: Pane) = stringResource(R.string.works_elsewhere, given.name, given.place, session.labels.getValue(pane.id), cleanLine(session.heading))
    Box(Modifier.testTag("give").fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        LazyColumn(Modifier.testTag("words-to-give").widthIn(max = 560.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
            item { Bar(stringResource(R.string.give_to_whom), cancel) }
            item { ComputerLine(Modifier.padding(start = 16.dp, bottom = 8.dp)) }
            if (card != null) {
                item { Head(stringResource(R.string.words_of, card.who)) }
                // It goes along, so the person reads it too.
                item { Small(card.head, "head") }
                showsPieces(pieces)
                if (card.hidden > 0) item { Small(pluralStringResource(R.plurals.signs_taken_out, card.hidden, card.hidden), "hidden") }
                if (card.parted > 0) item { Small(pluralStringResource(R.plurals.at_signs_changed, card.parted, card.parted), "parted") }
            }
            // Nobody could see anything in it.
            if (card == null) return@LazyColumn
            if (!card.fits || given.isCut) {
                item { Small(stringResource(R.string.too_long_to_give), "too-long") }
                return@LazyColumn
            }
            item { Small(stringResource(R.string.goes_as_it_stands), "goes") }
            if (!isLive) item { Box(Modifier.padding(top = 12.dp)) { if (reading.link == HiveReading.Link.STARTING) Waiting(stringResource(R.string.connecting)) else OldReading(reading) } }
            else if (hers.isEmpty()) item { Small(stringResource(R.string.no_other_agent_now), "nobody") }
            for ((place, session, panes) in hers) {
                val labels = session.labels
                item("head\n$place") { Head(cleanLine(session.heading)) }
                rows(panes, key = { "pane\n$place\n${it.id}" }) { pane -> AgentRow(pane, labels.getValue(pane.id), reading.isUnseen(pane)) { if (counts) chosen = pane.reach?.agent } }
            }
        }
    }
    val her = chosen
    if (there == null || her == null || card == null) return
    val (session, pane) = there
    val apart = given.apart(session, pane)
    val sentence = works(session, pane)
    val lies = liesThere(her)
    val asks = when {
        !isElsewhere && apart == Giving.Apart.PROJECT -> stringResource(R.string.gives_elsewhere, given.name, given.place, session.labels.getValue(pane.id), cleanLine(session.heading))
        // Nobody can say that the projects differ, and nobody that they do not.
        !isElsewhere && apart == Giving.Apart.UNKNOWN -> sentence
        lies != null -> stringResource(R.string.other_words_lie_there, lies)
        else -> null
    }
    // Once a question stood there only its yes leads on. When a reading takes the reason away, the window goes, and a finger may have been on its way to the no.
    var wasAsked by remember(her) { mutableStateOf(false) }
    if (asks == null) LaunchedEffect(her) { if (wasAsked) { chosen = null; isElsewhere = false } else toHer(session, pane, her, card, sentence.takeIf { apart == Giving.Apart.SESSION || apart == Giving.Apart.UNKNOWN }) }
    else LaunchedEffect(her) { wasAsked = true }
    if (asks != null) AskingWindow(
        { chosen = null; isElsewhere = false },
        { LateYes({ if (isElsewhere || apart == Giving.Apart.NOT || apart == Giving.Apart.SESSION || lies == null) toHer(session, pane, her, card, sentence.takeIf { apart == Giving.Apart.SESSION || apart == Giving.Apart.UNKNOWN }) else isElsewhere = true }, asks) { Text(stringResource(R.string.give_the_words), color = colors.honey) } },
        no = { TextButton({ chosen = null; isElsewhere = false }) { Text(stringResource(R.string.cancel), color = colors.honey) } },
        title = { Text(stringResource(R.string.give_to_another), fontSize = 20.sp) }, text = { Text(asks, Modifier.testTag("asks"), fontSize = 15.sp) },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

@Composable
private fun Head(words: String) = Text(words, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() }, LocalPalette.current.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Small(words: String, tag: String) = Text(words, Modifier.testTag(tag).padding(16.dp, 8.dp, 16.dp, 0.dp), LocalPalette.current.textSecondary, fontSize = 13.sp)

/** Over the field of her talk: whose words go along, how much it is and how it begins. A touch opens all of it. */
@Composable
internal fun CardOverTheField(card: WordsOfAnother, from: String?, open: () -> Unit, takeOut: () -> Unit) {
    val colors = LocalPalette.current
    Row(Modifier.testTag("card").padding(12.dp, 6.dp, 12.dp, 0.dp).fillMaxWidth().background(colors.cellFill, RoundedCornerShape(16.dp)), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.testTag("card-opens").weight(1f).clickable(onClickLabel = stringResource(R.string.show_all_of_it), role = Role.Button, onClick = open).heightIn(48.dp).padding(16.dp, 8.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            val letters = card.letters
            Text(stringResource(R.string.words_of, card.who) + " · " + pluralStringResource(R.plurals.letters_in_all, letters, letters), color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (!isShortOfRoom()) Text(card.beginning, color = colors.textSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (from != null) Text(from, Modifier.testTag("elsewhere"), colors.honey, fontSize = 13.sp)
        }
        val out = stringResource(R.string.take_the_words_out)
        Box(Modifier.testTag("take-out").size(48.dp).clickable(role = Role.Button, onClick = takeOut).semantics { contentDescription = out }, Alignment.Center) { Icon(painterResource(R.drawable.ic_clear), null, Modifier.size(20.dp), colors.textSecondary) }
    }
}

/** Why my line cannot go with the card. It stands there always, so the ear hears it. */
@Composable
internal fun WhyNotWithTheCard(isCommand: Boolean, tooMany: Int) = Box(Modifier.testTag("why-not").heightIn(1.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
    val words = if (isCommand) stringResource(R.string.command_goes_alone) else if (tooMany > 0) pluralStringResource(R.plurals.too_many_letters, tooMany, tooMany) else return@Box
    Text(words, Modifier.padding(horizontal = 18.dp, vertical = 4.dp), LocalPalette.current.honey, fontSize = 13.sp)
}

/** All of the card. */
@Composable
internal fun CardPage(card: WordsOfAnother, close: () -> Unit) {
    BackHandler(onBack = close)
    val pieces = remember(card) { piecesOf(card.marked) }
    Box(Modifier.testTag("card-page").fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(WindowInsets.safeDrawing), Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 560.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
            item { Bar(stringResource(R.string.words_of_another), close) }
            item { Head(stringResource(R.string.words_of, card.who)) }
            item { Small(card.head, "head") }
            showsPieces(pieces)
        }
    }
}
