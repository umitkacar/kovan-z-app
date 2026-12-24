package io.github.umitkacar.kovanz.link

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.Hexagon
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NoForeignWindows
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.allowsOnlyInSight
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.seesTheSightFree
import io.github.umitkacar.kovanz.settings.HelpButton
import io.github.umitkacar.kovanz.settings.HelpTopic
import io.github.umitkacar.kovanz.talk.Answering
import kotlinx.coroutines.delay

/** The name that a computer gives itself. When nothing of it can be seen, its address stands there. */
internal fun shownName(name: String?, address: Address?) = cleanLine(name).trim().ifEmpty { address?.host.orEmpty() }

/** Sixteen signs of a certificate in fours, as the iPhone app shows them: they are held against the window of the computer, and break only between the fours. */
internal fun beginning(fingerprint: String) = fingerprint.take(16).chunked(4).joinToString(" ")

/** What went wrong with the end of a pairing. The help for a new one says nothing about it. */
private val ofTakingOff = setOf(R.string.could_not_unpair, R.string.unsent_messages_stay)

/** How a phone is paired (PairView.swift of the iPhone app), plain. A number to compare or a link to answer comes before everything else, and before the camera too. */
@Composable
internal fun PairScreen(model: AppModel, phoneEye: (Context) -> Eye = ::PhoneEye) = WithScanner(model.pairing == null && model.opened == null, model::read, phoneEye) { scan ->
    val colors = LocalPalette.current
    Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 560.dp).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.pair_with_computer), Modifier.semantics { heading() }, colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            (model.failure ?: model.notice)?.let { NoticeCard(it, if (model.failure != null && it.words !in ofTakingOff) HelpTopic.PAIRING else null) }
            if (model.failure?.run { staysPaired || about != null } == true) PlainButton(stringResource(R.string.dismiss), model::dismiss)
            val running = model.pairing
            val link = model.opened
            when {
                running != null -> Running(running, model::cancel)
                link != null -> Opened(link, model::arrival, model::pair, model::dismiss)
                else -> { Steps(); scan(); Paste(model::read); if (model.pairsAnother) PlainButton(stringResource(R.string.cancel), model::dismiss) }
            }
        }
    }
}

/** What a person types at the computer stands between two `, as on the iPhone. */
internal fun withCode(words: String): AnnotatedString = buildAnnotatedString {
    words.split('`').forEachIndexed { i, part -> if (i % 2 == 1) withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(part) } else append(part) }
}

@Composable
internal fun NoticeCard(notice: Notice, /** The question of the help that belongs to it. */ help: HelpTopic? = null) = Card(LocalPalette.current.coral) {
    val words = if (notice.detail == null) stringResource(notice.words) else stringResource(notice.words, notice.detail)
    notice.about?.let { Text(stringResource(R.string.computer_named, it), color = LocalPalette.current.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
    Text(withCode(words), Modifier.testTag("notice").semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.staysPaired) Text(stringResource(R.string.stays_paired), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.mayBeListed) Text(stringResource(R.string.may_be_listed), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    help?.let { HelpButton(it) }
}

@Composable
private fun Card(edge: Color = LocalPalette.current.cellStroke.copy(alpha = 0.45f), modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(LocalPalette.current.cellFill).border(1.dp, edge, shape).padding(16.dp), Arrangement.spacedBy(12.dp), content = content)
}

/** The honey of the iPhone's button with dark letters on it, by day and at night. */
@Composable
internal fun HoneyButton(words: String, isOn: Boolean = true, modifier: Modifier = Modifier, press: () -> Unit) {
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFF5A623).copy(alpha = if (isOn) 1f else 0.4f))
            .clickable(isOn, role = Role.Button, onClick = press).heightIn(52.dp).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(words, color = Color(0xFF2C2113), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
}

/** What stands in the place of the hive when the computer does not know this phone any more. What the person wrote is still there. */
@Composable
internal fun OffTheList(/** The way to the other computers. Null with one. */ others: (() -> Unit)? = null, unpair: () -> Unit) = Column(Modifier.testTag("off").verticalScroll(rememberScrollState()).widthIn(max = 560.dp).padding(16.dp), Arrangement.spacedBy(16.dp)) {
    Card(LocalPalette.current.coral, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(R.string.phone_taken_off), color = LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.what_you_wrote_is_kept), color = LocalPalette.current.textSecondary, fontSize = 15.sp)
        HelpButton(HelpTopic.PAIRING)
    }
    if (others != null) HoneyButton(stringResource(R.string.computers), press = others)
    Unpair(unpair)
}

/** The way out. It asks once more, on the page itself. */
@Composable
internal fun Unpair(unpair: () -> Unit) {
    var asks by rememberSaveable { mutableStateOf(false) }
    if (!asks) PlainButton(stringResource(R.string.unpair_this_phone)) { asks = true }
    else Card {
        Text(stringResource(R.string.forget_the_pairing), color = LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.unsent_messages_go_too), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
        Text(withCode(stringResource(R.string.cut_off_there_too)), color = LocalPalette.current.textSecondary, fontSize = 13.sp)
        HoneyButton(stringResource(R.string.unpair)) { asks = false; unpair() }
        PlainButton(stringResource(R.string.cancel)) { asks = false }
    }
}

@Composable
internal fun PlainButton(words: String, press: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = press).heightIn(48.dp), contentAlignment = Alignment.Center) {
        Text(words, color = LocalPalette.current.honey, fontSize = 17.sp)
    }
}

@Composable
private fun Steps() = Card {
    val colors = LocalPalette.current
    Step(1, stringResource(R.string.pair_step_run))
    Text(stringResource(R.string.pair_command), Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.background).padding(12.dp), colors.textPrimary, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
    Step(2, stringResource(R.string.pair_step_scan))
    Step(3, stringResource(R.string.pair_step_compare))
    Text(stringResource(R.string.pair_trust), color = colors.textSecondary, fontSize = 13.sp)
}

@Composable
private fun Step(number: Int, words: String) = Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val colors = LocalPalette.current
    Box(Modifier.background(colors.accent.copy(alpha = 0.25f), Hexagon(3.dp)).border(1.5.dp, colors.accent, Hexagon(3.dp)).padding(11.dp, 8.dp)) {
        Text("$number", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
    }
    Text(words, color = colors.textPrimary, fontSize = 16.sp)
}

@Composable
private fun Paste(read: (String) -> Unit) = Card {
    val colors = LocalPalette.current
    var text by rememberSaveable { mutableStateOf("") }
    val name = stringResource(R.string.the_code_text)
    Text(stringResource(R.string.pair_paste), color = colors.textPrimary, fontSize = 16.sp)
    BasicTextField(
        text, { text = it }, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.background).heightIn(48.dp).padding(12.dp).semantics { contentDescription = name },
        textStyle = TextStyle(colors.textPrimary, 13.sp, fontFamily = FontFamily.Monospace), cursorBrush = SolidColor(colors.accent), maxLines = 4,
    )
    HoneyButton(stringResource(R.string.pair), text.isNotBlank()) { read(text) }
}

/** Any app can open such a link. So nobody says yes while another app's window lies over it and may hide whose computer this is. */
@Composable
private fun Opened(link: String, arrival: (Offer) -> Computers.Arrival, pair: (String) -> Unit, dismiss: () -> Unit) {
    var isCovered by remember { mutableStateOf(false) }
    // A thumb that was on its way to something else must not meet the yes to a link that has just come.
    var isSettled by remember(link) { mutableStateOf(false) }
    LaunchedEffect(link) { delay(Answering.SETTLING_MS); isSettled = true }
    Card(modifier = Modifier.seesTheSightFree { isCovered = false }) { Offered(link, arrival, isSettled, isCovered, Modifier.allowsOnlyInSight { isCovered = true }, pair, dismiss) }
}

@Composable
private fun Offered(link: String, arrival: (Offer) -> Computers.Arrival, isSettled: Boolean, isCovered: Boolean, inSight: Modifier, pair: (String) -> Unit, dismiss: () -> Unit) {
    val colors = LocalPalette.current
    val offer = try { Offer.read(link) } catch (_: Offer.Invalid) { null }
    if (offer == null) {
        Text(stringResource(R.string.opened_no_code), color = colors.coral, fontSize = 16.sp)
        PlainButton(stringResource(R.string.dismiss), dismiss)
    } else {
        NoForeignWindows()
        Text(stringResource(R.string.pair_with, shownName(offer.name, offer.address)), color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(offer.address.toString(), color = colors.textSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            Text(stringResource(R.string.certificate_beginning, beginning(offer.fingerprint)), color = colors.textSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }
        val would = arrival(offer)
        val words = when (would) {
            Computers.Arrival.FIRST -> null
            Computers.Arrival.NEW -> R.string.new_computer_beside
            Computers.Arrival.KNOWN -> R.string.known_computer_anew
            Computers.Arrival.NEW_OF_KNOWN_NAME -> R.string.known_name_new_certificate
            Computers.Arrival.NO_ROOM -> R.string.eight_are_the_most
        }
        words?.let { Text(stringResource(it), color = if (would == Computers.Arrival.NEW || would == Computers.Arrival.KNOWN) colors.textSecondary else colors.coral, fontSize = 13.sp) }
        if (would != Computers.Arrival.NO_ROOM) HoneyButton(stringResource(R.string.pair), isSettled, inSight) { pair(link) }
        if (isCovered) Text(stringResource(R.string.another_app_draws_over), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, colors.coral, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        PlainButton(stringResource(R.string.cancel), dismiss)
    }
}

@Composable
private fun Running(pairing: AppModel.Pairing, cancel: () -> Unit) = Card {
    val colors = LocalPalette.current
    val code = pairing.code
    if (code != null) {
        Text(stringResource(R.string.confirm_on_computer), Modifier.fillMaxWidth(), colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        val spoken = stringResource(R.string.confirmation_code, code.toList().joinToString(" "))
        Row(Modifier.testTag("code").fillMaxWidth().clearAndSetSemantics { contentDescription = spoken; liveRegion = LiveRegionMode.Assertive }, Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
            for (digit in code) Box(
                Modifier.weight(1f, fill = false).widthIn(40.dp, 48.dp).heightIn(54.dp).background(colors.background, Hexagon(5.dp)).border(2.dp, colors.accent, Hexagon(5.dp)).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
                // Six of them stand beside each other on the smallest phone too, and none may lose a part of its digit.
            ) { LettersUpTo(BESIDE_THE_PAGE) { Text("$digit", color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) } }
        }
        Text(stringResource(R.string.answer_y), Modifier.fillMaxWidth(), colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
    } else {
        Text(stringResource(if (pairing.waitsForNetwork) R.string.waits_for_network else R.string.pairing_runs), Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            colors.textPrimary, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
    PlainButton(stringResource(R.string.cancel), cancel)
}
