package io.github.umitkacar.kovanz.settings

import android.app.KeyguardManager
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.umitkacar.kovanz.AskingWindow
import io.github.umitkacar.kovanz.BeforeWords
import io.github.umitkacar.kovanz.BuildConfig
import io.github.umitkacar.kovanz.LateYes
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.alerts.AlertSwitch
import io.github.umitkacar.kovanz.alerts.AlertsPage
import io.github.umitkacar.kovanz.alerts.HeldUp
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.TalkText.cleanLine
import io.github.umitkacar.kovanz.hasLargeLetters
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.joy.CoverRule
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.Page
import io.github.umitkacar.kovanz.joy.Section
import io.github.umitkacar.kovanz.joy.SoundChoosing
import io.github.umitkacar.kovanz.joy.SoundPage
import io.github.umitkacar.kovanz.joy.Toggle
import io.github.umitkacar.kovanz.joy.VoicesPage
import io.github.umitkacar.kovanz.joy.title
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.ConnectionCheck
import io.github.umitkacar.kovanz.link.Led
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.Unpair
import io.github.umitkacar.kovanz.link.beginning
import io.github.umitkacar.kovanz.link.said
import io.github.umitkacar.kovanz.link.shownName
import io.github.umitkacar.kovanz.link.withCode
import io.github.umitkacar.kovanz.talk.LocalSentences
import io.github.umitkacar.kovanz.talk.OwnSentences
import io.github.umitkacar.kovanz.talk.SentenceNote
import io.github.umitkacar.kovanz.timeText

private const val WEB = "https://github.com/umitkacar/kovan-z-app/blob/main/docs/"

/** A page for people, in the language on the screen. */
@Composable @ReadOnlyComposable
internal fun webPage(name: String) = WEB + (if (stringResource(R.string.language) == "tr") "tr/" else "") + "$name.md"

private enum class Place { SETTINGS, COMPUTERS, CONNECTION, CHECK, ALERTS, SOUNDS, VOICES, HELP, LICENCES }

/**
 * Settings and the pages behind it (SettingsView of the iPhone app). [mayType]: this phone may write to the agents, so it can have a
 * door. [language] and [choose] are the language of the app; the caller lays it over the page where the system does not.
 */
@Composable
fun SettingsPages(
    computer: PairedComputer?, reading: HiveReading, mayType: Boolean, settings: Settings, owner: Owner, choosing: SoundChoosing, rehearse: () -> Unit,
    language: AppLanguage, choose: (AppLanguage) -> Unit, unpair: () -> Unit, close: () -> Unit,
    /** The way that is used now (Ways.way). Null: that of the pairing. */ way: Address? = null, /** Null: a page without the check. */ check: ConnectionCheck? = null,
    /** What the open computer is called here. */ name: String? = null, /** How many this phone knows. */ count: Int = 1, /** Their page. */ computers: (@Composable (close: () -> Unit) -> Unit)? = null,
    /** Null: a page without them. */ alerts: AlertSwitch? = null,
    /** A touch from outside that leads to the alerts. [arrived] hears that it was followed. */ led: Led? = null, arrived: (Led) -> Unit = {},
) {
    var place by rememberSaveable { mutableStateOf(Place.SETTINGS) }
    fun home() { place = Place.SETTINGS }
    LaunchedEffect(led) { if (led != null) { place = Place.ALERTS; arrived(led) } }
    when {
        place == Place.CONNECTION && computer != null -> ConnectionPage(computer, reading, unpair, ::home, way, if (check == null) null else ({ place = Place.CHECK }))
        place == Place.CHECK && check != null -> CheckPage(check) { place = Place.CONNECTION }
        place == Place.COMPUTERS && computers != null -> computers(::home)
        place == Place.ALERTS && alerts != null -> AlertsPage(alerts, ::home)
        place == Place.SOUNDS -> SoundPage(choosing, { place = Place.VOICES }, ::home)
        place == Place.VOICES -> VoicesPage(choosing) { place = Place.SOUNDS }
        // Without a computer it is the help of the sample, and there one can type.
        place == Place.HELP -> HelpPage(mayType || computer == null, ::home)
        place == Place.LICENCES -> LicencesPage(::home)
        else -> Home(computer, reading, mayType, settings, owner, choosing, rehearse, language, choose, { place = it }, name, count.takeIf { computers != null }, alerts, close)
    }
}

@Composable
private fun Home(
    computer: PairedComputer?, reading: HiveReading, mayType: Boolean, settings: Settings, owner: Owner, choosing: SoundChoosing, rehearse: () -> Unit,
    language: AppLanguage, choose: (AppLanguage) -> Unit, go: (Place) -> Unit, name: String?, count: Int?, alerts: AlertSwitch?, close: () -> Unit,
) = Page(R.string.settings, close) {
    val chosen = settings.chosen
    val web = LocalUriHandler.current
    if (computer != null) Section(null, null) {
        ComputerCard(computer, name, reading, mayType)
        Leads(stringResource(R.string.connection_details)) { go(Place.CONNECTION) }
        if (count != null) Leads(stringResource(R.string.computers), "$count") { go(Place.COMPUTERS) }
    }
    if (alerts != null) {
        val context = LocalContext.current
        var heldUp by remember { mutableStateOf<HeldUp?>(null) }
        LifecycleResumeEffect(alerts) { alerts.look(); heldUp = HeldUp.now(context); onPauseOrDispose {} }
        Section(null, if (alerts.word == R.string.computer_ended_alerts) R.string.computer_ended_alerts else heldUp?.word?.takeIf { alerts.isOn }) { Leads(stringResource(R.string.alerts), stringResource(if (alerts.isOn) R.string.on else R.string.off)) { go(Place.ALERTS) } }
    }
    val phone = LocalContext.current
    var isLockable by remember { mutableStateOf(true) }
    // Looked at again whenever the person comes back: the lock is set in the phone's own settings.
    LifecycleResumeEffect(phone) { isLockable = phone.getSystemService(KeyguardManager::class.java).isDeviceSecure; onPauseOrDispose {} }
    if (mayType) Section(null, if (isLockable) R.string.finger_face_or_screen_lock else R.string.no_lock_no_door) {
        Toggle(R.string.ask_who_it_is, chosen.hasDoor) { settings.door(it, owner) }
    }
    Section(null, null) {
        val song = choosing.choice
        Leads(stringResource(R.string.music_and_sounds), stringResource(if (song.switches.song) song.song.title else R.string.no_music)) { go(Place.SOUNDS) }
    }
    Section(null, R.string.when_the_bees_dance) {
        Toggle(R.string.dance_for_finished_work, chosen.dances) { settings.dance(it, rehearse) }
    }
    LocalSentences.current?.let { SentencesHere(it) }
    Section(R.string.app_language, null) {
        One(stringResource(R.string.as_the_phone), language == AppLanguage.PHONE) { choose(AppLanguage.PHONE) }
        // Each language by its own name, so that a person finds it in any other.
        One("English", language == AppLanguage.ENGLISH) { choose(AppLanguage.ENGLISH) }
        One("Türkçe", language == AppLanguage.TURKISH) { choose(AppLanguage.TURKISH) }
    }
    Section(R.string.appearance, null) {
        One(stringResource(R.string.automatic), chosen.appearance == Appearance.PHONE) { settings.appearance(Appearance.PHONE) }
        One(stringResource(R.string.day), chosen.appearance == Appearance.DAY) { settings.appearance(Appearance.DAY) }
        One(stringResource(R.string.night), chosen.appearance == Appearance.NIGHT) { settings.appearance(Appearance.NIGHT) }
    }
    Section(null, null) {
        Leads(stringResource(R.string.help)) { go(Place.HELP) }
        Leads(stringResource(R.string.privacy_policy)) { web.openUri(WEB + "privacy.md") }
        Leads(stringResource(R.string.open_source_licences)) { go(Place.LICENCES) }
        Value(R.string.version, listOf("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", BuildConfig.COMMIT).filter { it.isNotEmpty() }.joinToString(" · "))
    }
}

/** The phone says what it keeps, and the person can take all of it off. */
@Composable
private fun SentencesHere(sentences: OwnSentences) {
    val colors = LocalPalette.current
    var asks by rememberSaveable { mutableStateOf(false) }
    if (sentences.all.isNotEmpty()) Section(null, R.string.sentences_stay_on_this_phone) {
        Value(R.string.your_sentences, "${sentences.all.size}")
        Box(Modifier.testTag("remove-all").fillMaxWidth().clickable(role = Role.Button) { asks = true }.heightIn(56.dp).padding(16.dp, 12.dp), Alignment.CenterStart) { Text(stringResource(R.string.remove_all), color = colors.danger, fontSize = 17.sp) }
    }
    SentenceNote(sentences)
    WhenLeft { asks = false }
    if (asks) AskingWindow(
        onDismissRequest = { asks = false }, title = { Text(stringResource(R.string.remove_all_your_sentences), fontSize = 20.sp) },
        yes = { LateYes({ asks = false; sentences.removeAll() }) { Text(stringResource(R.string.remove_all), color = colors.danger) } }, no = { TextButton({ asks = false }) { Text(stringResource(R.string.cancel), color = colors.textSecondary) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

/** How the line to the computer is. An error in the words of the error. */
@Composable
private fun wordOf(reading: HiveReading): String = reading.fault?.said()?.text ?: stringResource(when (reading.link) {
    HiveReading.Link.STARTING -> R.string.connecting
    HiveReading.Link.LIVE -> R.string.live
    HiveReading.Link.UNREACHABLE, HiveReading.Link.FAILING -> R.string.mac_unreachable
    HiveReading.Link.OFF -> R.string.off_its_list
})

/** Once after a pairing: this phone can write to the agents now, so it may ask who holds it. */
@Composable
internal fun DoorOffer(answer: (Boolean) -> Unit) {
    val colors = LocalPalette.current
    AskingWindow(
        // A touch beside it is no answer: the question comes once.
        onDismissRequest = {},
        yes = { TextButton({ answer(true) }) { Text(stringResource(R.string.yes_ask_each_time), color = colors.honey) } },
        no = { TextButton({ answer(false) }) { Text(stringResource(R.string.not_now), color = colors.textSecondary) } },
        title = { Text(stringResource(R.string.open_only_for_you), fontSize = 20.sp) }, text = { QuestionText { Text(stringResource(R.string.this_phone_can_write_now), fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}

/** The computer this phone belongs to: awake or asleep, seen when, and what the phone may do there. */
@Composable
private fun ComputerCard(computer: PairedComputer, name: String?, reading: HiveReading, mayType: Boolean) {
    val colors = LocalPalette.current
    val isLive = reading.link == HiveReading.Link.LIVE
    val tone = if (isLive) colors.leaf else colors.coral
    val place = Modifier.padding(16.dp, 12.dp).semantics(mergeDescendants = true) {}
    val queen = @Composable { Image(painterResource(if (isLive) R.drawable.queen_still else R.drawable.queen_asleep), null, Modifier.size(84.dp)) }
    val words = @Composable { of: Modifier ->
        Column(of, Arrangement.spacedBy(4.dp)) {
            // Whole: two computers of one name differ in their last signs, and here somebody looks which one it is.
            Text(name ?: shownName(computer.name, computer.addresses.first()), Modifier.semantics { heading() }, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(tone, CircleShape))
                Text(listOfNotNull(wordOf(reading), reading.readAtMs?.let { timeText(it) }).joinToString(" · "), color = tone, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            // A version that only reads says so where it is said for the whole app.
            // The pairing allows it, and the owner of the computer may not.
            val reaches = reading.sessions.flatMap { it.panes }.mapNotNull { it.reach }
            val onlyLooks = reaches.isNotEmpty() && reaches.all { it.refusal == Refusal.Why.MANAGED }
            if (mayType) Text(stringResource(if (onlyLooks) R.string.this_computer_only_lets_you_look else R.string.reads_and_types), color = colors.textSecondary, fontSize = 13.sp)
        }
    }
    // Beside the queen the largest letters break a word in the middle.
    if (hasLargeLetters()) Column(place.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { queen(); words(Modifier) }
    else Row(place, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { queen(); words(Modifier.weight(1f)) }
}

/** Numbers for the day something is wrong, and the way out. */
@Composable
internal fun ConnectionPage(computer: PairedComputer, reading: HiveReading, unpair: () -> Unit, close: () -> Unit, way: Address? = null, openCheck: (() -> Unit)? = null) = Page(R.string.connection_details, close) {
    val address = way ?: computer.addresses.first()
    Section(null, null) {
        Value(R.string.address, address.toString())
        Value(R.string.way, address.kind.words)
        Value(R.string.certificate, beginning(computer.fingerprint) + " …", isCode = true)
        Value(R.string.device_id, cleanLine(computer.device), isCode = true)
        Value(R.string.connection, wordOf(reading))
        reading.readAtMs?.let { Value(R.string.last_reading, timeText(it, withSeconds = true)) }
    }
    if (openCheck != null) Section(null, R.string.does_something_not_work) { Leads(stringResource(R.string.connection_check), open = openCheck) }
    Box(Modifier.padding(vertical = 16.dp)) { Unpair(unpair) }
}

/** A name and its value; the value goes below when there is no room beside it. */
@Composable
private fun Value(@StringRes name: Int, value: String, isCode: Boolean = false) {
    val colors = LocalPalette.current
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(16.dp, 10.dp), Arrangement.spacedBy(2.dp)) {
        Text(stringResource(name), color = colors.textSecondary, fontSize = 13.sp)
        Text(value, color = colors.textPrimary, fontSize = 17.sp, fontFamily = if (isCode) FontFamily.Monospace else null)
    }
}

/** A row that leads to another page. */
@Composable
private fun Leads(words: String, value: String? = null, open: () -> Unit) {
    val colors = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = touched(open)).heightIn(56.dp).padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(words, Modifier.weight(1f), colors.textPrimary, fontSize = 17.sp)
        value?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
        Icon(painterResource(R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary)
    }
}

/** One of several words, with the mark on the chosen one. */
@Composable
private fun One(words: String, isChosen: Boolean, choose: () -> Unit) {
    val colors = LocalPalette.current
    Row(Modifier.fillMaxWidth().selectable(isChosen, role = Role.RadioButton, onClick = if (isChosen) choose else touched(choose)).heightIn(52.dp).padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(words, Modifier.weight(1f), colors.textPrimary, fontSize = 17.sp, fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal)
        Box(Modifier.size(20.dp)) { if (isChosen) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), colors.honey) }
    }
}

internal enum class HelpTopic(@param:StringRes val title: Int, /** Before the question. */ @param:DrawableRes val sign: Int, val steps: List<Int>) {
    UNREACHABLE(R.string.computer_does_not_answer, R.drawable.ic_no_wifi, listOf(R.string.is_the_computer_awake, R.string.are_both_on_the_same_network, R.string.then_pull_the_hive_down)),
    WAYS(R.string.at_home_and_outside, R.drawable.ic_house, listOf(R.string.at_home_over_the_wi_fi, R.string.outside_through_tailscale, R.string.changes_by_itself, R.string.no_server_in_between)),
    PAIRING(R.string.pairing_does_not_work, R.drawable.ic_pairing_code, listOf(R.string.keep_the_window_open, R.string.each_code_works_once)),
    EMPTY(R.string.i_see_no_agents, R.drawable.ic_hexagon, listOf(R.string.is_an_agent_running, R.string.start_with_the_name)),
    TYPING(R.string.i_cannot_type, R.drawable.ic_keyboard, listOf(R.string.paired_with_an_older_version, R.string.only_one_pane, R.string.answer_there_the_field_waits, R.string.one_setting_for_claude)),
    SPEAKING(R.string.how_do_i_speak, R.drawable.ic_microphone, listOf(R.string.tap_the_microphone, R.string.only_the_one_called_on_device, R.string.where_no_microphone_stands)),
    LETTERS(R.string.letters_too_small, R.drawable.ic_letters, listOf(R.string.spread_two_fingers_in_the_terminal, R.string.letters_of_the_other_pages, R.string.turn_the_phone)),
    KEYBOARD(R.string.does_my_keyboard_learn, R.drawable.ic_hidden, listOf(R.string.keyboard_is_asked)),
    /** Only where Android has no word for the recent apps alone (CoverRule). */
    SCREENSHOT(R.string.i_cannot_take_a_screenshot, R.drawable.ic_photo, listOf(R.string.no_screenshots_while_paired)),
    ALOUD(R.string.who_reads_aloud, R.drawable.ic_sound, listOf(R.string.the_speech_app_reads)),
    LOST(R.string.my_phone_is_lost, R.drawable.ic_phone_lost, listOf(R.string.revoke_with_the_id, R.string.agents_keep_running)),
}

/** What to do when something does not work. It is part of the app: the moment a person needs it is the moment nothing can be reached. */
@Composable
internal fun HelpPage(mayType: Boolean, close: () -> Unit, sdk: Int = Build.VERSION.SDK_INT, /** The question that is open at first. */ first: HelpTopic? = null) = Page(R.string.help, close) {
    val colors = LocalPalette.current
    val web = LocalUriHandler.current
    var open by rememberSaveable { mutableStateOf(first) }
    val page = webPage("troubleshooting")
    // Nothing is explained that this phone does not have.
    fun isHere(topic: HelpTopic) = when (topic) {
        HelpTopic.TYPING, HelpTopic.SPEAKING, HelpTopic.LETTERS, HelpTopic.KEYBOARD -> mayType
        HelpTopic.SCREENSHOT -> !CoverRule.hasOwnWord(sdk)
        else -> true
    }
    for (topic in HelpTopic.entries) if (isHere(topic)) Section(null, null) {
        val isOpen = topic == open
        fun turn() { open = if (isOpen) null else topic }
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = ::turn).semantics { heading(); if (isOpen) collapse { turn(); true } else expand { turn(); true } }.heightIn(56.dp).padding(16.dp, 12.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            BeforeWords({ Icon(painterResource(topic.sign), null, Modifier.testTag("sign").size(22.dp), colors.honey) }, Modifier.weight(1f)) {
                Text(stringResource(topic.title), it, colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            Icon(painterResource(if (isOpen) R.drawable.ic_down else R.drawable.ic_arrow), null, Modifier.size(16.dp), colors.textSecondary)
        }
        if (isOpen) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            topic.steps.forEachIndexed { i, step ->
                Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
                    Text("${i + 1}", color = colors.honey, fontSize = 15.sp, fontWeight = FontWeight.Black)
                    Text(withCode(stringResource(step)), color = colors.textPrimary, fontSize = 15.sp, lineHeight = 21.sp)
                }
            }
        }
    }
    Section(null, null) { Leads(stringResource(R.string.more_help_on_the_web)) { web.openUri(page) } }
}

/** Help where the trouble is: it opens the page at the right question, over the page with the trouble. */
@Composable
internal fun HelpButton(topic: HelpTopic) {
    var isShown by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.clickable(role = Role.Button) { isShown = true }.heightIn(48.dp), Alignment.CenterStart) {
        Text(stringResource(R.string.what_can_i_do), color = LocalPalette.current.honey, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    if (isShown) Dialog({ isShown = false }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { HelpPage(mayType = true, { isShown = false }, first = topic) }
}
