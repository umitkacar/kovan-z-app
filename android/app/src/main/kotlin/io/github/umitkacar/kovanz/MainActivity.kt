package io.github.umitkacar.kovanz

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.agents.NewAgentPage
import io.github.umitkacar.kovanz.contract.ThisPhone
import io.github.umitkacar.kovanz.happened.HappenedPage
import io.github.umitkacar.kovanz.hive.ComputerHive
import io.github.umitkacar.kovanz.hive.HiveOrList
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.joy.BehindTheDoor
import io.github.umitkacar.kovanz.joy.DanceFloor
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.Opening
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.PageCover
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.joy.UnreadPage
import io.github.umitkacar.kovanz.joy.feels
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.link.ComputersPage
import io.github.umitkacar.kovanz.link.Glance
import io.github.umitkacar.kovanz.link.HoneyButton
import io.github.umitkacar.kovanz.link.IntroducePage
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.link.LocalSameProject
import io.github.umitkacar.kovanz.link.NoticeCard
import io.github.umitkacar.kovanz.link.OffTheList
import io.github.umitkacar.kovanz.link.OtherComputers
import io.github.umitkacar.kovanz.link.PairScreen
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.id
import io.github.umitkacar.kovanz.link.shownName
import io.github.umitkacar.kovanz.settings.Appearance
import io.github.umitkacar.kovanz.settings.DoorOffer
import io.github.umitkacar.kovanz.settings.SettingsPages
import io.github.umitkacar.kovanz.talk.SampleTalks
import io.github.umitkacar.kovanz.tasks.TasksPage
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model by viewModels<AppModel> { models ?: defaultViewModelProviderFactory }
    internal lateinit var cover: PageCover; private set

    internal companion object {
        /** Only for a test on a computer, which has no key store of Android. */
        var models: ViewModelProvider.Factory? = null
        /** Only for a test, which has no finger. */
        var owner: (Activity) -> Owner = ::PhoneOwner
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The one place that decides what somebody else may see of the app. While the door asks, only the closed door is behind the question.
        cover = PageCover(this, isAskingForTheOwner = { model.isKnown && model.gate.isAsking })
        model.phone = ThisPhone(this, lifecycle)
        model.isSeen = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        // Not again when the phone is turned: the link was answered or not, but it was seen.
        if (savedInstanceState == null) intent.dataString?.let(model::open)
        val owner = owner(this)
        if (model.isKnown) model.readLanguage()
        setContent { InTheLanguageOfTheTexts(model.ownLanguage) { InTheChosenLight(model) { Covered(cover, if (model.isKnown) model.computer != null else null); QuietKeyboard { App(model, owner) } } } }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        cover.modeChanged()
    }

    override fun onStart() {
        super.onStart()
        model.comesBack()
    }

    override fun onResume() {
        super.onResume()
        model.isInFront(true)
    }

    override fun onPause() {
        super.onPause()
        model.isInFront(false)
    }

    override fun onStop() {
        super.onStop()
        if (model.isKnown && !isChangingConfigurations) model.joy.sounds.leaveApp()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.dataString?.let(model::open)
    }
}

/** By day or by night, as the phone or as the person chose. The clock and the battery of the phone have to be seen on it too. */
@Composable
private fun InTheChosenLight(model: AppModel, content: @Composable () -> Unit) {
    val isNight = when (if (model.isKnown) model.choices.chosen.appearance else Appearance.PHONE) {
        Appearance.PHONE -> isSystemInDarkTheme()
        Appearance.DAY -> false
        Appearance.NIGHT -> true
    }
    val window = LocalActivity.current?.window
    LaunchedEffect(window, isNight) {
        if (window != null) WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !isNight; isAppearanceLightNavigationBars = !isNight }
    }
    HiveTheme(isNight, content)
}

/** Tells the cover before the picture is drawn that shows something of a computer. [isPaired]: null while nobody knows. */
@Composable
private fun Covered(cover: PageCover, isPaired: Boolean?) {
    val ground = LocalPalette.current.background.toArgb()
    SideEffect { cover.ground = ground; cover.paired(isPaired) }
}

/**
 * Every page of the app stands behind the door. While it is closed none of them is there, so the computer is not asked either. The
 * opening lies over all of it, once in a run of the app; what is under it is neither touched nor read out.
 */
@Composable
private fun App(model: AppModel, owner: Owner) {
    if (!model.isKnown) return Box(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
        model.unread?.let { UnreadPage(it == AppModel.Unread.STAYS, model::readAgain) }
    }
    val joy = model.joy
    val phone = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        Under(!joy.hasOpened) { BehindTheDoor(model.gate, model.needsDoor, owner) {
            Pages(model, owner)
            if (model.offersDoor) DoorOffer { model.wantsDoor(it, owner) }
            DanceFloor(joy.dance, model.story.tally.waiting)
            Felt(model.story.beat)
        } }
        if (!joy.hasOpened) Opening(remember { Joy.opening(phone) }, joy::opens, joy.sounds::leaveOpening, joy::opened)
    }
}

/** A touch of the hand for news that came while the person looks; not for what was known when the page came. */
@Composable
private fun Felt(beat: HiveStory.Beat?) {
    val page = LocalView.current
    var felt by remember { mutableStateOf(beat?.count) }
    LaunchedEffect(beat?.count) {
        if (beat != null && beat.count != felt) page.feels(beat)
        felt = beat?.count
    }
}

@Composable
private fun Pages(model: AppModel, owner: Owner) {
    var asks by rememberSaveable { mutableStateOf(false) }
    val computer = model.computer
    when {
        model.pairing != null || model.opened != null || model.failure != null || model.pairsAnother || computer == null && (asks || model.notice != null) -> {
            BackHandler(model.pairing == null) { asks = false; model.dismiss() }
            PairScreen(model)
        }
        computer != null -> PairedHive(model, computer, owner)
        else -> Column(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
            val below = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
            Box(Modifier.weight(1f).consumeWindowInsets(below)) { SampleHiveApp() }
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
                // Under every page of the sample, a talk and a question too. It must leave room for them.
                LettersUpTo(BESIDE_THE_PAGE) {
                    Text(stringResource(R.string.only_a_sample), Modifier.fillMaxWidth(), LocalPalette.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
                    HoneyButton(stringResource(R.string.pair_with_computer)) { asks = true }
                }
            }
        }
    }
}

/** The agents of the paired computer. It is asked only while the app is in front: nothing is signed for somebody who does not look. */
@Composable
private fun PairedHive(model: AppModel, computer: PairedComputer, owner: Owner) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(computer.key, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.follow(computer) } }
    val hasOthers = model.paired.size > 1
    if (hasOthers) LaunchedEffect(computer.key, model.paired.size, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { model.lookAtOthers(); delay(OtherComputers.PAUSE_MS) } } }
    /** [leave]: whoever goes to another computer, or pairs one, finds the hive there, and here again when they come back. */
    val computers: @Composable (leave: () -> Unit, close: () -> Unit) -> Unit = { leave, close ->
        val here = when (model.reading.link) { HiveReading.Link.LIVE -> Glance.Answers(model.story.tally.waiting); HiveReading.Link.UNREACHABLE -> Glance.Silent; else -> null }
        val one = model.introduction
        if (one != null) IntroducePage(one.room.phase, one.name, model.names[computer.id] ?: shownName(computer.name, computer.addresses.firstOrNull()), { model.names[it.id] ?: shownName(it.name, it.addresses.first()) },
            { model.works.launch { one.room.begin(one.name) } }, { model.works.launch { one.room.goOn() } }, { leave(); model.leaveIntroduction(); model.goTo(it.id) }, model::leaveIntroduction)
        else ComputersPage(model.paired, model.names, computer.id, model.others.glances + listOfNotNull(here?.let { computer.id to it }), model::lookAtOthers, { leave(); model.goTo(it) }, model::rename, { model.unpair(it) }, { leave(); model.pairAnother() }, close, model.further, model::lookFurther) { model.introduce(it, owner) }
    }
    var looksAtOthers by rememberSaveable(computer.key) { mutableStateOf(false) }
    CompositionLocalProvider(LocalComputerName provides model.nameBesideOthers(computer), LocalSameProject provides model::alsoOn) {
    Column(Modifier.fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        model.notice?.let { Box(Modifier.widthIn(max = 560.dp).padding(16.dp)) { NoticeCard(it) } }
        val places = rememberSaveableStateHolder()
        if (model.reading.link == HiveReading.Link.OFF) {
            if (looksAtOthers && hasOthers) computers({ looksAtOthers = false }) { looksAtOthers = false }
            else OffTheList(if (hasOthers) ({ looksAtOthers = true }) else null) { model.unpair() }
        }
        // Another computer has other talks. When it knows this phone again, the page that was open is there again.
        else places.SaveableStateProvider(computer.key) {
            ComputerHive(model.reading, model.story, model.call, model.names[computer.id] ?: shownName(computer.name, computer.addresses.firstOrNull()), model::room, model::unsigned, { model.joy.sounds.isReading = it }, Modifier.weight(1f), enters = { model.joy.sounds.run { buzz(it.id, it.state); endSong() } }, turned = { model.joy.sounds.touch() }, refresh = model::refresh, terminals = model.terminals, tasks = { open, close ->
                // A phone that is paired with a key may write; there is no other here.
                model.tasks?.let { TasksPage(it, model.reading, true, model.project, model::choseProject, open, close) }
            }, begins = { open, close ->
                model.beginning?.let { NewAgentPage(it, model.works, model.reading, model.beganIn, model::beganIn, open, close) }
            }, happened = { beside, open, close ->
                val visit = remember { model.visit() }
                HappenedPage(visit, model.reading, beside, open, { model.looked(visit) }) { model.leaves(visit); close() }
            }, computers = if (hasOthers) ({ close -> computers(close, close) }) else null, somebodyWaits = model.others.somebodyWaits, settings = { close ->
                SettingsPages(computer, model.reading, true, model.choices, owner, model.joy.choosing, model.joy.dance::rehearse, model.language, model::choose, { model.unpair() }, close, model.way?.collectAsState()?.value, model.check, model.names[computer.id], model.paired.size, { back -> computers(close, back) }, model.alerts)
            })
        }
    }
    }
}

/**
 * On a phone in a language the app does not have the texts are English. Then English also decides about one and many, about
 * the digits and about the side where reading begins, not the phone's language.
 */
@Composable
internal fun InTheLanguageOfTheTexts(/** What the person chose in the app. Null: the phone knows it. */ own: Locale? = null, content: @Composable () -> Unit) {
    val phone = LocalContext.current
    val settings = LocalConfiguration.current
    val language = own?.language ?: stringResource(R.string.language)
    val isThere = settings.locales[0].language == language
    val context = remember(phone, settings, language) {
        // Still leads to the activity: who starts something or asks for a permission needs it.
        if (isThere) phone else ContextThemeWrapper(phone, R.style.Hive).apply { applyOverrideConfiguration(Configuration(settings).apply { setLocale(Locale.forLanguageTag(language)) }) }
    }
    CompositionLocalProvider(
        LocalContext provides context,
        LocalConfiguration provides if (isThere) settings else context.resources.configuration,
        // One place for both cases: the pages stay as they are when the person chooses another language.
        LocalLayoutDirection provides if (isThere) LocalLayoutDirection.current else LayoutDirection.Ltr,
        content = content,
    )
}

/** The app before a computer is connected: the sample hive, which goes on with its work while somebody looks. */
@Composable
private fun SampleHiveApp() {
    val assets = LocalContext.current.assets
    val text = remember { assets.open(SampleHive.FILE).use { it.reader().readText() } }
    val hive = remember { SampleHive.read(text) }
    val talks = remember { SampleTalks.read(text) }
    val start = rememberSaveable { SystemClock.elapsedRealtime() }
    fun now() = (SystemClock.elapsedRealtime() - start) / 1000
    var seconds by remember { mutableLongStateOf(now()) }
    // What the visitor answered. It is part of the sample and goes nowhere.
    var answers by rememberSaveable(stateSaver = listSaver<List<SampleAnswer>, Any>({ all -> all.flatMap { listOf(it.name, it.n, it.atSeconds) } }, { all -> all.chunked(3) { (name, n, at) -> SampleAnswer(name as String, n as Int, at as Long) } })) { mutableStateOf(emptyList()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(start, lifecycle, answers) {
        // Awake only when something changes, and never again after the last change. Who comes back sees the hive of now.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                seconds = now()
                val next = hive.nextChangeAfter(seconds, answers) ?: break
                delay(start + next * 1000 - SystemClock.elapsedRealtime())
            }
        }
    }
    HiveOrList(hive, talks, seconds, answers) { name, n ->
        seconds = now()
        answers = answers + SampleAnswer(name, n, seconds)
    }
}
