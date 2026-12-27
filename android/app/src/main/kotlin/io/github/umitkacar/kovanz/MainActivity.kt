package io.github.umitkacar.kovanz

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.agents.NewAgentPage
import io.github.umitkacar.kovanz.contract.ThisPhone
import io.github.umitkacar.kovanz.happened.HappenedPage
import io.github.umitkacar.kovanz.hive.ComputerHive
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.hive.Left
import io.github.umitkacar.kovanz.hive.RoundBetween
import io.github.umitkacar.kovanz.hive.RoundFurther
import io.github.umitkacar.kovanz.hive.RoundOverAll
import io.github.umitkacar.kovanz.hive.SaidPlace
import io.github.umitkacar.kovanz.joy.BehindTheDoor
import io.github.umitkacar.kovanz.joy.DanceFloor
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.LocalDance
import io.github.umitkacar.kovanz.joy.LocalSounds
import io.github.umitkacar.kovanz.joy.Opening
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.PageCover
import io.github.umitkacar.kovanz.joy.PhoneOwner
import io.github.umitkacar.kovanz.joy.UnreadPage
import io.github.umitkacar.kovanz.joy.feels
import io.github.umitkacar.kovanz.link.AppModel
import io.github.umitkacar.kovanz.link.ComputersPage
import io.github.umitkacar.kovanz.link.Glance
import io.github.umitkacar.kovanz.link.IntroducePage
import io.github.umitkacar.kovanz.link.LocalComputerName
import io.github.umitkacar.kovanz.link.LocalSameProject
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.link.NoticeCard
import io.github.umitkacar.kovanz.link.OffTheList
import io.github.umitkacar.kovanz.link.OtherComputers
import io.github.umitkacar.kovanz.link.PairScreen
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.Touch
import io.github.umitkacar.kovanz.link.id
import io.github.umitkacar.kovanz.link.shownName
import io.github.umitkacar.kovanz.sample.SampleVisit
import io.github.umitkacar.kovanz.settings.Appearance
import io.github.umitkacar.kovanz.settings.DoorOffer
import io.github.umitkacar.kovanz.settings.SettingsPages
import io.github.umitkacar.kovanz.share.FromOutside
import io.github.umitkacar.kovanz.share.Shared
import io.github.umitkacar.kovanz.share.Wish
import io.github.umitkacar.kovanz.talk.AllBack
import io.github.umitkacar.kovanz.talk.LocalSentences
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.tasks.TasksPage
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model by viewModels<AppModel> { models ?: defaultViewModelProviderFactory }
    internal lateinit var cover: PageCover; private set
    private val commands = Commands()

    internal companion object {
        private const val SHARED = "shared"
        private const val TOUCH = "touch"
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
        if (savedInstanceState == null) comes(intent)
        // What waited for the person when Android ended the app. After a turn of the phone the model has it still.
        else {
            if (model.shared == null) Shared.of(savedInstanceState.getBundle(SHARED))?.let(model::hands)
            if (model.touch == null) Touch.of(savedInstanceState.getString(TOUCH))?.let(model::touches)
        }
        val owner = owner(this)
        if (model.isKnown) model.readLanguage()
        setContent { InTheLanguageOfTheTexts(model.ownLanguage) { InTheChosenLight(model) { Covered(cover, if (model.isKnown) model.computer != null else null); QuietKeyboard { WithCommands(commands) { App(model, owner) } } } } }
    }

    // Only a key that no field, no button and no terminal took comes as far as this.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = commands.down(event) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = commands.up(event, onBackPressedDispatcher) || super.onKeyUp(keyCode, event)

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        commands.list()?.let(data::add)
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
        if (!isChangingConfigurations) model.forgetsTheOthers()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        comes(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        model.shared?.let { outState.putBundle(SHARED, it.kept()) }
        model.touch?.let { outState.putString(TOUCH, it.from.name) }
    }

    /** From another app, from the icon, or a touch on an alert or on the home screen. Each only opens a page: the person decides there. */
    private fun comes(intent: Intent) {
        val shared = Shared.of(intent, packageName)
        val wish = Wish.of(intent)
        val touch = Touch.of(intent)
        when {
            shared != null -> model.hands(shared)
            wish != null -> model.wants(wish)
            touch != null -> model.touches(touch)
            else -> intent.dataString?.let(model::open)
        }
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
    CompositionLocalProvider(LocalSounds provides joy.sounds, LocalDance provides joy.dance, LocalSentences provides model.sentences) { Box(Modifier.fillMaxSize()) {
        Under(!joy.hasOpened, isSeen = true) { NoWayBack(!joy.hasOpened) { BehindTheDoor(model.gate, model.needsDoor, owner) {
            Pages(model, owner)
            if (model.offersDoor) DoorOffer { model.wantsDoor(it, owner) }
            val story = model.sample?.story ?: model.story
            DanceFloor(joy.dance, story.tally.waiting)
            Felt(story.beat)
        } } }
        if (!joy.hasOpened) Opening(remember { Joy.opening(phone) }, joy::opens, joy.sounds::leaveOpening, joy::opened)
    } }
}

/**
 * While [isUnder] nobody goes back from these pages, neither by Android's own way nor with Escape: they are not seen. Else nothing is
 * given on, because a dialog finds the way back of its own window only where no other one is named.
 */
@Composable
private fun NoWayBack(isUnder: Boolean, pages: @Composable () -> Unit) {
    val none = rememberNavigationEventDispatcherOwner(enabled = false)
    val given: Array<ProvidedValue<*>> = if (isUnder) arrayOf(LocalNavigationEventDispatcherOwner provides none) else emptyArray()
    CompositionLocalProvider(*given, content = pages)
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
    val computer = model.computer
    // Behind the closed door this page is not there: nobody is looked for before the owner has come.
    val touch = model.touch
    if (touch != null && model.joy.hasOpened) LaunchedEffect(touch) { model.follow(touch) }
    val sample = model.sample
    val isAsked = model.opened != null || model.failure != null || model.pairsAnother
    when {
        model.pairing != null || isAsked || computer == null && sample == null -> {
            // The first page is the first one: back leaves the app there.
            BackHandler(model.pairing == null && (isAsked || model.notice != null), model::dismiss)
            PairScreen(model)
        }
        computer != null -> PairedHive(model, computer, owner)
        sample != null -> Column(Modifier.fillMaxSize().background(LocalPalette.current.background)) {
            // Before the pages of the sample: each of them has its own way back, and that one counts first.
            BackHandler(onBack = model::leaveSample)
            SampleBar(model::leaveSample)
            Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) { SampleHive(model, sample, owner) }
        }
    }
}

/** Over every page of the sample hive: nobody may take a prepared agent for a real one. It must leave room for them. */
@Composable
private fun SampleBar(leave: () -> Unit) = LettersUpTo(BESIDE_THE_PAGE) {
    val colors = LocalPalette.current
    // While somebody types on a low glass the sentence stays and the button waits.
    val isShort = isShortOfRoom()
    val hint = stringResource(R.string.touch_pair)
    Row(
        Modifier.testTag("sample").fillMaxWidth().background(colors.accent.copy(alpha = 0.14f)).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.only_a_sample), Modifier.weight(1f).padding(vertical = if (isShort) 2.dp else 8.dp), colors.textPrimary, fontSize = 13.sp)
        if (!isShort) Box(Modifier.clickable(onClickLabel = hint, role = Role.Button, onClick = leave).sizeIn(48.dp, 48.dp), Alignment.Center) {
            Text(stringResource(R.string.pair), color = colors.honey, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** What the way back of this page does too. */
private fun Left.leaves(tasks: TaskRoom?, beginning: Beginning?, happened: () -> Unit) = when (this) {
    Left.TASKS -> tasks?.leaves()
    Left.BEGINNING -> beginning?.leave()
    Left.HAPPENED -> happened()
}

/** The agents of the paired computer. It is asked only while the app is in front: nothing is signed for somebody who does not look. */
@Composable
private fun PairedHive(model: AppModel, computer: PairedComputer, owner: Owner) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(computer.key, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.follow(computer) } }
    val hasOthers = model.paired.size > 1
    LaunchedEffect(computer.key, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { model.looksForWhatCameBack(); delay(OtherComputers.PAUSE_MS) } } }
    if (hasOthers) LaunchedEffect(computer.key, model.paired.size, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { model.lookAtOthers(); delay(OtherComputers.PAUSE_MS) } } }
    /** [leave]: whoever goes to another computer, or pairs one, finds the hive there, and here again when they come back. */
    val computers: @Composable (leave: () -> Unit, close: () -> Unit) -> Unit = { leave, close ->
        val here = when (model.reading.link) { HiveReading.Link.LIVE -> Glance.Answers(HiveCall.count(model.reading.sessions, model.story.tally), HiveCall.isWhole(model.reading.sessions)); HiveReading.Link.UNREACHABLE -> Glance.Silent; else -> null }
        val one = model.introduction
        if (one != null) IntroducePage(one.room.phase, one.name, model.names[computer.id] ?: shownName(computer.name, computer.addresses.firstOrNull()), { model.names[it.id] ?: shownName(it.name, it.addresses.first()) },
            { model.works.launch { one.room.begin(one.name) } }, { model.works.launch { one.room.goOn() } }, { leave(); model.leaveIntroduction(); model.goTo(it.id) }, model::leaveIntroduction)
        else ComputersPage(model.paired, model.names, computer.id, model.others.glances + listOfNotNull(here?.let { computer.id to it }), model::lookAtOthers, { leave(); model.goTo(it) }, model::rename, { model.unpair(it) }, { leave(); model.pairAnother() }, close, model.further, model::lookFurther) { model.introduce(it, owner) }
    }
    var looksAtOthers by rememberSaveable(computer.key) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val further = if (!hasOthers) null else remember(model, computer.key) {
        RoundFurther(model.roundOverAll, computer.id, { since -> model.elsewhere(since).map { (one, there) -> one.id to there } }, { id -> model.names[id].orEmpty() }, model::onItsWay, model::goesRound, model::keepsWhatIsWritten, model::lookAtOthers)
    }
    val listOfSaid = rememberLazyListState()
    val said = remember(model, listOfSaid) {
        SaidPlace(model.whatTheySaid, { key -> model.paired.firstOrNull { it.key == key }?.let { model.names[it.id] ?: shownName(it.name, it.addresses.firstOrNull()) }.orEmpty() },
            { listOfSaid.requestScrollToItem(0); model.opensWhatTheySaid() }, model::closesWhatTheySaid, model::readsWhatTheySaid, { coroutineScope { launch { model.refresh() }; launch { model.lookAtOthers() } } },
            model::leadsFromWhatTheySaid, { key -> model.paired.firstOrNull { it.key == key }?.let { model.goTo(it.id) } }, listOfSaid)
    }
    // Whoever comes back to the app finds the page between two computers begun anew.
    LaunchedEffect(lifecycle) { var isBack = false; lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { if (isBack) model.roundOverAll.comesBack(); isBack = true } }
    val isBetween = further != null && model.roundOverAll.place is RoundOverAll.Place.Before
    CompositionLocalProvider(LocalComputerName provides model.nameBesideOthers(computer), LocalSameProject provides model::alsoOn) {
    Column(Modifier.fillMaxSize().background(LocalPalette.current.background).windowInsetsPadding(WindowInsets.safeDrawing), horizontalAlignment = Alignment.CenterHorizontally) {
        val isShort = isShortOfRoom()
        // On a low glass too: it stands there for some seconds, and without it a touch would seem lost. It comes in under the thumb, so it counts a moment later.
        val opensNext = @Composable {
            model.opensNext?.let { Box(Modifier.testTag("opens-next").widthIn(max = 560.dp).padding(16.dp)) { NoticeCard(Notice(R.string.stops_first_then_opens, it), press = R.string.stay_here, isOn = hasStoodAMoment(it), dismiss = model::staysHere) } }
            // Whoever takes it off has said yes to that already.
            if (model.isTakenOffNext) Box(Modifier.testTag("taken-off-next").widthIn(max = 560.dp).padding(16.dp)) { NoticeCard(Notice(R.string.stops_first_then_unpairs)) }
        }
        if (!isShort) model.notice?.let { Box(Modifier.widthIn(max = 560.dp).padding(16.dp)) { NoticeCard(it) } }
        if (!isShort) model.alertsLost?.let { Box(Modifier.widthIn(max = 560.dp).padding(16.dp)) { NoticeCard(it, dismiss = model::knowsOfTheAlerts) } }
        if (!isShort && model.isAlertOver && HiveCall.count(model.reading.sessions, model.story.tally) == 0) Box(Modifier.widthIn(max = 560.dp).padding(16.dp)) { NoticeCard(Notice(R.string.nobody_waits_any_more), dismiss = model::knowsThatItIsOver) }
        val places = rememberSaveableStateHolder()
        if (!isBetween && model.reading.link == HiveReading.Link.OFF) {
            opensNext()
            if (looksAtOthers && hasOthers) computers({ looksAtOthers = false }) { looksAtOthers = false }
            else OffTheList(if (hasOthers) ({ looksAtOthers = true }) else null) { model.unpair() }
        }
        // Another computer has other talks. When it knows this phone again, the page that was open is there again.
        else Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
        // Before it the hive is not there at all: a card under the page would have stood its moment unseen.
        if (!isBetween) places.SaveableStateProvider(computer.key) { CompositionLocalProvider(LocalIsUnder provides (LocalIsUnder.current || further?.all?.leadsTo != null)) {
            ComputerHive(model.reading, model.story, model.call, model.names[computer.id] ?: shownName(computer.name, computer.addresses.firstOrNull()), model::room, model::unsigned, { model.joy.sounds.isReading = it }, Modifier.fillMaxHeight(), enters = { model.joy.sounds.run { buzz(it.id, it.state); endSong() } }, turned = { model.joy.sounds.touch() }, sees = { model.hasSeen(it, computer) }, unsees = { model.hasNotSeen(it, computer) }, refresh = { model.refresh(); model.looksForWhatCameBack() }, led = model.led?.takeIf { it.pairing == computer.key }, arrived = model::arrived, terminals = model.terminals, tasks = { open, close ->
                // A phone that is paired with a key may write; there is no other here.
                model.tasks?.let { TasksPage(it, model.reading, true, model.project, model::choseProject, open, close) }
            }, begins = { open, close ->
                model.beginning?.let { NewAgentPage(it, model.works, model.reading, model.beganIn, model::beganIn, open, close, model.check) }
            }, happened = { beside, open, close ->
                val visit = remember { model.visit() }
                HappenedPage(visit, model.reading, beside, open, { model.looked(visit) }) { model.leaves(visit); close() }
            }, board = model.board, round = model.round, computers = if (hasOthers) ({ close -> computers(close, close) }) else null, somebodyWaits = model.others.somebodyWaits, settings = { close ->
                SettingsPages(computer, model.reading, true, model.choices, owner, model.joy.choosing, model.joy.dance::rehearse, model.language, model::choose, { model.unpair() }, close, model.way?.collectAsState()?.value, model.check, model.names[computer.id], model.paired.size, { back -> computers(close, back) }, model.alerts, model.led?.takeIf { it.pairing == computer.key && it.toAlerts }, model::arrived)
            }, wantsTask = model.tasks?.let { it::wants }, answers = model.answers, back = AllBack(model.allBack, { model.hands(Shared(it)) }, model.isRemovalNotWritten, model.hadGone, model::hasReadThatOneHadGone, model::removes), outside = if (model.shared == null && model.ofTheIcon == null) null else FromOutside(model.shared, model.ofTheIcon, model.tasks, model::placed),
                leaves = { it.leaves(model.tasks, model.beginning, model::leavesTheVisit) },
                several = model.several, brake = model.brake, further = further, said = said, asksOwner = if (!model.choices.chosen.hasDoor) null else ({ answer -> if (model.phone?.hasScreenLock == true) owner.askFor(R.string.to_write_to_several, answer) else answer(true) }))
        } }
        if (further != null && (isBetween || further.all.leadsTo != null)) RoundBetween(further, model.round, model.reading) { model.roundOverAll.comesBack(); scope.launch { model.refresh() } }
        }
        // At the lower edge, where the thumb is.
        if (model.reading.link != HiveReading.Link.OFF) opensNext()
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
        // A menu or a dialog has a window of its own, and there Compose gives the two above anew, from the phone. The words follow this one.
        LocalResources provides context.resources,
        LocalLongDay provides longDay(),
        // One place for both cases: the pages stay as they are when the person chooses another language.
        LocalLayoutDirection provides if (isThere) LocalLayoutDirection.current else LayoutDirection.Ltr,
        content = content,
    )
}

/** The pages of the real app on the sample. What belongs to a computer has no page here: the pairing, the alerts and the other computers. */
@Composable
private fun SampleHive(model: AppModel, visit: SampleVisit, owner: Owner) {
    val language = stringResource(R.string.language)
    // Whoever chooses another language stays on the page where they chose it.
    val places = rememberSaveableStateHolder()
    if (visit.language != language) return LaunchedEffect(language) { model.startSample(language) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(visit, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { visit.follow() } }
    val sounds = model.joy.sounds
    // A visitor keeps nothing here, and those that the person keeps are not part of a prepared hive.
    CompositionLocalProvider(LocalSentences provides null) { places.SaveableStateProvider("sample") {
        ComputerHive(visit.reading, visit.story, visit.call, stringResource(R.string.hive), visit::room, {}, { sounds.isReading = it }, Modifier.windowInsetsPadding(WindowInsets.safeDrawing), enters = { sounds.buzz(it.id, it.state); sounds.endSong() }, turned = { sounds.touch() }, sees = visit::hasSeen, unsees = visit::hasNotSeen, refresh = { visit.read() }, terminals = model.terminals, tasks = { open, close ->
            TasksPage(visit.tasks, visit.reading, true, visit.project, { visit.project = it }, open, close)
        }, begins = { open, close ->
            NewAgentPage(visit.beginning, visit.works, visit.reading, visit.beganIn, { visit.beganIn = it }, open, close, check = null)
        }, happened = { beside, open, close ->
            val look = remember { visit.looks() }
            HappenedPage(look, visit.reading, beside, open, look::hasBeenSeen) { visit.looksNoMore(); close() }
        }, settings = { close ->
            // They stay when the last computer is unpaired, and then this is the only page that takes them off.
            CompositionLocalProvider(LocalSentences provides model.sentences) {
                SettingsPages(null, visit.reading, false, model.choices, owner, model.joy.choosing, model.joy.dance::rehearse, model.language, model::choose, {}, close)
            }
        }, wantsTask = visit.tasks::wants, round = visit.round, answers = visit.answers, leaves = { it.leaves(visit.tasks, visit.beginning, visit::looksNoMore) })
    } }
}
