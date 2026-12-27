package io.github.umitkacar.kovanz.link

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.BeforeWords
import io.github.umitkacar.kovanz.Hexagon
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.NoForeignWindows
import io.github.umitkacar.kovanz.NotAllowed
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.allowsOnlyInSight
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hasStoodAMoment
import io.github.umitkacar.kovanz.isOnItsSide
import io.github.umitkacar.kovanz.joy.Outcome
import io.github.umitkacar.kovanz.joy.Tells
import io.github.umitkacar.kovanz.joy.WelcomeHive
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.seesTheSightFree
import io.github.umitkacar.kovanz.settings.HelpButton
import io.github.umitkacar.kovanz.settings.HelpTopic
import io.github.umitkacar.kovanz.settings.webPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The name that a computer gives itself. When nothing of it can be seen, its address stands there. */
internal fun shownName(name: String?, address: Address?) = cleanLine(name).trim().ifEmpty { address?.host.orEmpty() }

/** Sixteen signs of a certificate in fours, as the iPhone app shows them: they are held against the window of the computer, and break only between the fours. */
internal fun beginning(fingerprint: String) = fingerprint.take(16).chunked(4).joinToString(" ")

/** What went wrong with the end of a pairing. The help for a new one says nothing about it. */
private val ofTakingOff = setOf(R.string.could_not_unpair, R.string.unsent_messages_stay, R.string.computer_may_list_it)

/** On a lower glass the hive would push the yes out of sight. Larger letters need a higher one. */
private const val WITH_THE_HIVE = 700

/** How a phone is paired (PairView.swift of the iPhone app), plain. A number to compare or a link to answer comes before everything else, and before the camera too. */
@Composable
internal fun PairScreen(model: AppModel, phoneEye: (Context) -> Eye = ::PhoneEye) {
    val field = remember { FocusRequester() }
    val place = rememberScrollState()
    val reading = rememberCoroutineScope()
    // What comes of a text stands at the head of the page. The page goes there first: a screen reader says only what comes onto the glass.
    val read: (String) -> Unit = { text -> reading.launch { try { place.scrollTo(0) } finally { model.read(text) } } }
    WithScanner(model.pairing == null && model.opened == null, read, phoneEye, { field.requestFocus() }) { scan -> PairPage(model, place, field, read, scan) }
}

@Composable
private fun PairPage(model: AppModel, place: ScrollState, field: FocusRequester, read: (String) -> Unit, scan: @Composable () -> Unit) {
    val colors = LocalPalette.current
    val waits = model.pairing == null && model.opened == null
    // The main action is always in reach; it steps aside for the keyboard. With such letters, or on a low glass, it would lie over most of the page: there it comes last on the page itself.
    val isFoot = waits && !hasLargeLetters() && !isOnItsSide() && WindowInsets.ime.getBottom(LocalDensity.current) == 0
    val begins: @Composable () -> Unit = {
        scan()
        // Whoever has no computer here is not left standing in front of a closed door.
        if (model.computer == null) stringResource(R.string.language).let { language -> PlainButton(stringResource(R.string.look_around)) { model.startSample(language) } }
    }
    Column(Modifier.fillMaxSize().background(colors.background), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            // The page ends at the keyboard. If it went on under it, the field could lie there.
            Modifier.weight(1f).imePadding().verticalScroll(place).windowInsetsPadding(if (isFoot) WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) else WindowInsets.safeDrawing).widthIn(max = 560.dp).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Small above a question and the digits, where they and their buttons leave it room.
            if (!waits && model.failure == null && model.notice == null && !hasLargeLetters() && LocalConfiguration.current.run { screenHeightDp >= WITH_THE_HIVE * fontScale }) WelcomeHive(Modifier.fillMaxWidth().height(130.dp))
            Text(stringResource(R.string.pair_with_computer), Modifier.fillMaxWidth().semantics { heading() }, colors.textPrimary, fontSize = if (waits) 17.sp else 28.sp, fontWeight = FontWeight.Bold, textAlign = if (waits) TextAlign.Center else null)
            (model.failure ?: model.notice)?.let { NoticeCard(it, if (model.failure != null && it.words !in ofTakingOff) HelpTopic.PAIRING else null, isFailure = model.failure != null) }
            if (model.failure?.run { staysPaired || about != null } == true) PlainButton(stringResource(R.string.dismiss), model::dismiss)
            val running = model.pairing
            val link = model.opened
            when {
                running != null -> Running(running, model::cancel)
                link != null -> Opened(link, model.failure to model.notice, model::arrival, model::pair, model::dismiss)
                else -> { Welcome(); Steps(); Paste(field, read); if (!isFoot) begins(); if (model.pairsAnother) PlainButton(stringResource(R.string.cancel), model::dismiss) }
            }
        }
        if (isFoot) Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).widthIn(max = 560.dp).padding(horizontal = 16.dp).padding(top = 10.dp, bottom = if (model.computer == null) 0.dp else 10.dp)) { begins() }
    }
}

/** What a new person reads first: the living hive, one promise, three steps. */
@Composable
private fun Welcome() = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val colors = LocalPalette.current
    WelcomeHive(Modifier.fillMaxWidth().height(250.dp))
    Text(stringResource(R.string.your_agents_one_hive), Modifier.padding(horizontal = 24.dp).semantics { heading() }, colors.textPrimary, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
    Text(stringResource(R.string.who_works_who_is_done), Modifier.padding(horizontal = 24.dp), colors.textSecondary, fontSize = 17.sp, textAlign = TextAlign.Center)
}

/** What a person types at the computer stands between two `, as on the iPhone. */
internal fun withCode(words: String): AnnotatedString = buildAnnotatedString {
    words.split('`').forEachIndexed { i, part -> if (i % 2 == 1) withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(part) } else append(part) }
}

/** With one computer the app keeps these sentences in another place than with several, and they are as bad in both: the one pairing is over, the other went as the person wished. */
private fun Notice.isBad(isFailure: Boolean) = when (words) {
    R.string.key_lost, R.string.key_lost_with_messages, R.string.key_lost_perhaps_with_messages -> true
    R.string.computer_may_list_it -> false
    else -> isFailure
}

@Composable
internal fun Notice.said(): AnnotatedString = withCode(if (detail == null) stringResource(words) else stringResource(words, detail))

@Composable
internal fun NoticeCard(notice: Notice, /** The question of the help that belongs to it. */ help: HelpTopic? = null, /** What the button says. */ @StringRes press: Int = R.string.dismiss, isOn: Boolean = true, /** Something did not go. */ isFailure: Boolean = false, dismiss: (() -> Unit)? = null) = Card(LocalPalette.current.run { if (notice.isBad(isFailure)) danger else honey }) {
    notice.about?.let { Text(stringResource(R.string.computer_named, it), color = LocalPalette.current.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
    Text(notice.said(), Modifier.testTag("notice").semantics { liveRegion = LiveRegionMode.Polite }, LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.messagesStay) Text(stringResource(R.string.unsent_messages_stay), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.mayStillGo) Text(stringResource(R.string.may_still_reach_them), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.isStoppedThere) Text(withCode(stringResource(R.string.revoke_stops_them)), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.staysPaired) Text(stringResource(R.string.stays_paired), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.mayBeListed) Text(stringResource(R.string.may_be_listed), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    if (notice.endsThere) Text(withCode(stringResource(R.string.cut_off_there_too)), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
    help?.let { HelpButton(it) }
    dismiss?.let { PlainButton(stringResource(press), isOn, it) }
}

@Composable
private fun Card(edge: Color = LocalPalette.current.cellStroke.copy(alpha = 0.45f), modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(LocalPalette.current.cellFill).border(1.dp, edge, shape).padding(16.dp), Arrangement.spacedBy(12.dp), content = content)
}

/** The ring of a button is as round as the button. */
internal val LARGE_BUTTON = RoundedCornerShape(16.dp)

/** The honey of the iPhone's button with dark letters on it, by day and at night. */
@Composable
internal fun HoneyButton(words: String, isOn: Boolean = true, modifier: Modifier = Modifier, press: () -> Unit) {
    HoneyButton(isOn, modifier, press) { HoneyWords(words) }
}

/** The same with something else than words alone on it. */
@Composable
internal fun HoneyButton(isOn: Boolean, modifier: Modifier = Modifier, press: () -> Unit, what: @Composable () -> Unit) {
    Box(
        modifier.fillMaxWidth().clip(LARGE_BUTTON).background(Color(0xFFF5A623).copy(alpha = if (isOn) 1f else 0.4f))
            .clickable(null, LocalPalette.current.marks(LARGE_BUTTON), isOn, role = Role.Button, onClick = touched(press)).heightIn(52.dp).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) { what() }
}

internal val ON_HONEY = Color(0xFF2C2113)

@Composable
internal fun HoneyWords(words: String) = Text(words, color = ON_HONEY, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)

/** What stands in the place of the hive when the computer does not know this phone any more. What the person wrote is still there. */
@Composable
internal fun OffTheList(/** The way to the other computers. Null with one. */ others: (() -> Unit)? = null, unpair: () -> Unit) = Column(Modifier.testTag("off").verticalScroll(rememberScrollState()).widthIn(max = 560.dp).padding(16.dp), Arrangement.spacedBy(16.dp)) {
    Card(LocalPalette.current.danger, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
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
    WhenLeft { asks = false }
    if (!asks) PlainButton(stringResource(R.string.unpair_this_phone)) { asks = true }
    else Card {
        Text(stringResource(R.string.forget_the_pairing), color = LocalPalette.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.unsent_messages_go_too), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
        Text(stringResource(R.string.may_still_reach_them), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
        Text(withCode(stringResource(R.string.revoke_stops_them)), color = LocalPalette.current.textPrimary, fontSize = 15.sp)
        Text(withCode(stringResource(R.string.cut_off_there_too)), color = LocalPalette.current.textSecondary, fontSize = 13.sp)
        HoneyButton(stringResource(R.string.unpair), hasStoodAMoment()) { asks = false; unpair() }
        PlainButton(stringResource(R.string.cancel)) { asks = false }
    }
}

@Composable
internal fun PlainButton(words: String, press: () -> Unit) = PlainButton(words, true, press)

@Composable
internal fun PlainButton(words: String, isOn: Boolean, press: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(isOn, role = Role.Button, onClick = press).heightIn(48.dp), contentAlignment = Alignment.Center) {
        Text(words, color = LocalPalette.current.honey.copy(alpha = if (isOn) 1f else 0.4f), fontSize = 17.sp)
    }
}

@Composable
private fun Steps() = Card {
    val colors = LocalPalette.current
    Step(1, stringResource(R.string.pair_step_run))
    CopyCommand(stringResource(R.string.pair_command))
    val web = LocalUriHandler.current
    val page = webPage("start")
    // On a phone without a browser nothing opens, and the page stays.
    Box(Modifier.clickable(role = Role.Button) { runCatching { web.openUri(page) } }.heightIn(48.dp), Alignment.CenterStart) {
        Text(stringResource(R.string.first_time), color = colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
    Step(2, stringResource(R.string.pair_step_scan))
    Step(3, stringResource(R.string.pair_step_compare))
    Text(stringResource(R.string.pair_trust), color = colors.textSecondary, fontSize = 13.sp)
}

/** A command for the computer. Copied here it can be pasted there when the two share a clipboard. */
@Composable
private fun CopyCommand(command: String) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(LocalPalette.current.background).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    val colors = LocalPalette.current
    val phone = LocalContext.current
    var isCopied by remember { mutableStateOf(false) }
    LaunchedEffect(isCopied) { if (isCopied) { delay(2000); isCopied = false } }
    val words = stringResource(if (isCopied) R.string.copied else R.string.copy_the_command)
    Text(command, Modifier.weight(1f).padding(vertical = 12.dp), colors.textPrimary, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
    Box(Modifier.testTag("copy").size(48.dp).clickable(role = Role.Button) {
        phone.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, command))
        isCopied = true
    }.semantics { contentDescription = words }, Alignment.Center) {
        Icon(painterResource(if (isCopied) R.drawable.ic_check else R.drawable.ic_copy), null, Modifier.size(18.dp), colors.textPrimary)
    }
}

@Composable
private fun Step(number: Int, words: String) {
    val colors = LocalPalette.current
    BeforeWords({
        LettersUpTo(BESIDE_THE_PAGE) {
            Box(Modifier.background(colors.accent.copy(alpha = 0.25f), Hexagon(3.dp)).border(1.5.dp, colors.accent, Hexagon(3.dp)).padding(11.dp, 8.dp)) {
                Text("$number", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }, Modifier.semantics(mergeDescendants = true) {}) { place -> Text(words, place, colors.textPrimary, fontSize = 16.sp) }
}

/** So begins the text of a code. */
private const val EXAMPLE = "kovan://pair?v=1&…"

@Composable
private fun Paste(field: FocusRequester, read: (String) -> Unit) = Card {
    val colors = LocalPalette.current
    var text by rememberSaveable { mutableStateOf("") }
    val name = stringResource(R.string.the_code_text)
    Text(stringResource(R.string.pair_paste), color = colors.textPrimary, fontSize = 16.sp)
    BasicTextField(
        text, { text = it }, Modifier.focusRequester(field).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.background).heightIn(48.dp).padding(12.dp).semantics { contentDescription = name },
        textStyle = TextStyle(colors.textPrimary, 13.sp, fontFamily = FontFamily.Monospace), cursorBrush = SolidColor(colors.honey), maxLines = 4,
        // A code is no word of a language: nobody corrects it.
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false),
    ) { letters ->
        Box {
            if (text.isEmpty()) Text(EXAMPLE, color = colors.textSecondary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            letters()
        }
    }
    HoneyButton(stringResource(R.string.pair), text.isNotBlank()) { read(text) }
}

/** Any app can open such a link. So nobody says yes while another app's window lies over it and may hide whose computer this is. */
@Composable
private fun Opened(link: String, /** What stands above it: the buttons move when it comes or goes. */ above: Any, arrival: (Offer) -> Computers.Arrival, pair: (String) -> Unit, dismiss: () -> Unit) {
    var held by remember { mutableStateOf<NotAllowed?>(null) }
    // A thumb that was on its way to something else must not meet the yes to a link that has just come, nor one that has just moved.
    val isSettled = hasStoodAMoment(link to above)
    Card(modifier = Modifier.seesTheSightFree { held = null }) { Offered(link, arrival, isSettled, held, Modifier.allowsOnlyInSight { held = it }, pair, dismiss) }
}

@Composable
private fun Offered(link: String, arrival: (Offer) -> Computers.Arrival, isSettled: Boolean, held: NotAllowed?, inSight: Modifier, pair: (String) -> Unit, dismiss: () -> Unit) {
    val colors = LocalPalette.current
    val offer = try { Offer.read(link) } catch (_: Offer.Invalid) { null }
    if (offer == null) {
        Text(stringResource(R.string.opened_no_code), color = colors.danger, fontSize = 16.sp)
        PlainButton(stringResource(R.string.dismiss), dismiss)
    } else {
        NoForeignWindows()
        Text(stringResource(R.string.pair_with, shownName(offer.name, offer.address)), Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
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
        words?.let { Text(stringResource(it), color = if (would == Computers.Arrival.NEW || would == Computers.Arrival.KNOWN) colors.textSecondary else colors.honey, fontSize = 13.sp) }
        if (would != Computers.Arrival.NO_ROOM) HoneyButton(stringResource(R.string.pair), isSettled, inSight) { pair(link) }
        if (held != null) Text(stringResource(held.words), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        PlainButton(stringResource(R.string.cancel), dismiss)
    }
}

@Composable
internal fun Running(pairing: AppModel.Pairing, cancel: () -> Unit) = Card {
    val colors = LocalPalette.current
    val code = pairing.code
    Tells(code) { _, now -> Outcome.DIGITS.takeIf { now != null } }
    if (code != null) {
        Text(stringResource(R.string.confirm_on_computer), Modifier.fillMaxWidth(), colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        val spoken = stringResource(R.string.confirmation_code, code.toList().joinToString(" "))
        val isLarge = hasLargeLetters()
        // The yes was pressed far down on the page, perhaps, and nobody should look for them. The page goes on under the bars of the phone, and the digits stay clear of them.
        val place = remember { BringIntoViewRequester() }
        var size by remember { mutableStateOf(IntSize.Zero) }
        val (top, bottom) = LocalDensity.current.let { WindowInsets.safeDrawing.getTop(it).toFloat() to WindowInsets.safeDrawing.getBottom(it).toFloat() }
        LaunchedEffect(code) { withFrameNanos {}; place.bringIntoView(Rect(0f, -top, size.width.toFloat(), size.height + bottom)) }
        Column(Modifier.testTag("code").bringIntoViewRequester(place).onSizeChanged { size = it }.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken; liveRegion = LiveRegionMode.Assertive }, Arrangement.spacedBy(6.dp)) {
            // Beside five others the largest digits have no room, so each half has a row. A phone on its side has the room, and none for a second row.
            for (half in if (isLarge && !isOnItsSide()) code.chunked(3) else listOf(code)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                for (digit in half) Digit(digit, isLarge)
            }
        }
        Wheel()
        Text(stringResource(R.string.answer_y), Modifier.fillMaxWidth(), colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
    } else {
        Wheel()
        Text(stringResource(if (pairing.waitsForTheStop) R.string.stops_first_then_pairs else if (pairing.waitsForNetwork) R.string.waits_for_network else R.string.pairing_runs), Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            colors.textPrimary, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
    PlainButton(stringResource(R.string.cancel), cancel)
}

/** As on the iPhone: 58 high in large letters, whichever of their steps it is, and none may lose a part. */
@Composable
private fun RowScope.Digit(digit: Char, isLarge: Boolean) {
    val colors = LocalPalette.current
    Box(
        Modifier.weight(1f, fill = false).widthIn(40.dp, if (isLarge) 96.dp else 48.dp).heightIn(if (isLarge) 100.dp else 54.dp).background(colors.background, Hexagon(5.dp)).border(2.dp, colors.accent, Hexagon(5.dp)).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) { LettersUpTo(if (isLarge) 1f else BESIDE_THE_PAGE) { Text("$digit", color = colors.textPrimary, fontSize = if (isLarge) 58.sp else 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) } }
}

/** Something is on its way. The words beside it say what, so the ear hears nothing of it. Who wants no movement sees it stand. */
@Composable
private fun Wheel() = Box(Modifier.testTag("wheel").fillMaxWidth(), Alignment.Center) {
    val color = LocalPalette.current.honey
    if (ValueAnimator.areAnimatorsEnabled()) CircularProgressIndicator(Modifier.testTag("turns").size(24.dp).clearAndSetSemantics {}, color, 2.dp)
    else CircularProgressIndicator({ 0.75f }, Modifier.testTag("stands").size(24.dp).clearAndSetSemantics {}, color, 2.dp)
}
