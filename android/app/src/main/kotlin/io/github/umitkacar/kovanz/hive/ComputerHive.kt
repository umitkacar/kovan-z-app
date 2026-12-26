package io.github.umitkacar.kovanz.hive

import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.umitkacar.kovanz.BESIDE_THE_PAGE
import io.github.umitkacar.kovanz.Command
import io.github.umitkacar.kovanz.EarsPlace
import io.github.umitkacar.kovanz.EarsRoom
import io.github.umitkacar.kovanz.LeadsTheEarOn
import io.github.umitkacar.kovanz.LettersUpTo
import io.github.umitkacar.kovanz.LocalIsBesideTheHive
import io.github.umitkacar.kovanz.LocalIsUnder
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.OnCommand
import io.github.umitkacar.kovanz.QuestionText
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.Under
import io.github.umitkacar.kovanz.WhenLeft
import io.github.umitkacar.kovanz.agents.EndCard
import io.github.umitkacar.kovanz.agents.Ending
import io.github.umitkacar.kovanz.agents.MoreOfHer
import io.github.umitkacar.kovanz.answers.MyAnswers
import io.github.umitkacar.kovanz.answers.MyAnswersPage
import io.github.umitkacar.kovanz.board.BoardPage
import io.github.umitkacar.kovanz.board.BoardRoom
import io.github.umitkacar.kovanz.changes.ChangesPage
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText
import io.github.umitkacar.kovanz.isShortOfRoom
import io.github.umitkacar.kovanz.isWide
import io.github.umitkacar.kovanz.joy.touched
import io.github.umitkacar.kovanz.liesAbove
import io.github.umitkacar.kovanz.link.ComputerLine
import io.github.umitkacar.kovanz.link.ComputerTitle
import io.github.umitkacar.kovanz.link.Led
import io.github.umitkacar.kovanz.link.SameProjectLines
import io.github.umitkacar.kovanz.search.SearchPage
import io.github.umitkacar.kovanz.search.SearchRoom
import io.github.umitkacar.kovanz.several.Heard
import io.github.umitkacar.kovanz.several.HoldsTheScreen
import io.github.umitkacar.kovanz.several.SeveralPage
import io.github.umitkacar.kovanz.several.SeveralPlace
import io.github.umitkacar.kovanz.several.SeveralRow
import io.github.umitkacar.kovanz.several.everybodyIn
import io.github.umitkacar.kovanz.several.isWorthAWay
import io.github.umitkacar.kovanz.share.FromOutside
import io.github.umitkacar.kovanz.share.SharePage
import io.github.umitkacar.kovanz.share.Wish
import io.github.umitkacar.kovanz.share.takes
import io.github.umitkacar.kovanz.talk.AgentFrame
import io.github.umitkacar.kovanz.talk.AllBack
import io.github.umitkacar.kovanz.talk.CameBackPage
import io.github.umitkacar.kovanz.talk.Closed
import io.github.umitkacar.kovanz.talk.GivenPage
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.Mouth
import io.github.umitkacar.kovanz.talk.OneBack
import io.github.umitkacar.kovanz.talk.PhoneMouth
import io.github.umitkacar.kovanz.talk.TalkScreen
import io.github.umitkacar.kovanz.talk.TerminalSide
import io.github.umitkacar.kovanz.talk.leftOutWords
import io.github.umitkacar.kovanz.talk.rememberFileChoice
import io.github.umitkacar.kovanz.tasks.Said
import io.github.umitkacar.kovanz.terminal.HeardTerminal
import io.github.umitkacar.kovanz.terminal.OpenTerminal
import io.github.umitkacar.kovanz.terminal.OpenedPane
import io.github.umitkacar.kovanz.terminal.TerminalPage
import io.github.umitkacar.kovanz.terminal.Terminals
import kotlinx.coroutines.launch

/** Pages that keep something until the person leaves them. */
enum class Left { TASKS, BEGINNING, HAPPENED }

/**
 * The agents of a real computer, as a hive or as a list, who waits for the person, and the page of each agent. [story] and [call] are what the hive makes of
 * the readings. [room] gives what the app knows about an agent; it lives above
 * this page. [unsigned] hears why an answer did not leave the phone.
 */
@Composable
fun ComputerHive(
    reading: HiveReading, story: HiveStory, /** Null: nobody waits for the person. */ call: HiveCall?, title: String?, room: (AgentId) -> HerRoom, unsigned: (NoSignature) -> Unit, /** Her words are read aloud now, or no longer: the hive is quiet meanwhile. */ isReading: (Boolean) -> Unit, modifier: Modifier = Modifier, /** The person goes to an agent. */ enters: (Pane) -> Unit = {}, /** The person has seen how these stand, on their pages or in the list: whoever is done is no news any more. */ sees: (List<Pane>) -> Unit = {}, /** The person turned from one of these pages to another. */ turned: () -> Unit = {},
    /** The live terminals. Null: the talk alone. */ terminals: Terminals? = null,
    /** The page of the tasks. It gets the ways to an agent and back to the list. Null: a computer without tasks. */ tasks: (@Composable (open: (Session, Pane, String) -> Unit, close: () -> Unit) -> Unit)? = null,
    /** The page for a new agent. It gets the way to her and back to the list. Null: this phone starts nobody. */ begins: (@Composable (open: (Session, Pane) -> Unit, close: () -> Unit) -> Unit)? = null,
    /** The page of the computers; the name over the hive leads to it. Null: there is one alone. */ computers: (@Composable (close: () -> Unit) -> Unit)? = null, /** On one that is not open. */ somebodyWaits: Boolean = false,
    /** The pages of the settings. */ settings: (@Composable (close: () -> Unit) -> Unit)? = null, mouth: (Context) -> Mouth = ::PhoneMouth,
    /** The page of what happened since the person looked last. It gets whose page stands beside it, the way to an agent and back to the Inbox. Null: there is none. */
    happened: (@Composable (beside: Pair<String, String>?, open: (Session, Pane) -> Unit, close: () -> Unit) -> Unit)? = null,
    /** The two lists of the owner. The way there stands in the Inbox only when the computer has one for this phone. */ board: BoardRoom? = null,
    /** Reads now and returns when that is done. Null: nobody can pull. */ refresh: (suspend () -> Unit)? = null,
    /** Where a touch from outside leads now. [arrived] hears that it was followed. */ led: Led? = null, arrived: (Led) -> Unit = {},
    /** The person wants the page for a new task, by a key. Null: there are no tasks. */ wantsTask: (() -> Unit)? = null,
    /** What the person allowed and denied from this phone. The way there stands in the Inbox once there is something. */ answers: MyAnswers? = null,
    /** My messages that came back from a computer. */ back: AllBack? = null,
    /** Something from another app, or a word of the icon. Null: the person came by themselves. */ outside: FromOutside? = null,
    /** The person went away from this page by a key, an alert or the icon, and not by its own way back. */ leaves: (Left) -> Unit = {},
    /** One message to several agents. Null: there is none here. [asksOwner]: the question of the lock before it goes. */ several: SeveralPlace? = null, asksOwner: ((answer: (Boolean) -> Unit) -> Unit)? = null,
    /** Where the person is on the way through those who need them. It lives above the door. */ round: Round = remember { Round() },
) {
    var showsTasks by rememberSaveable { mutableStateOf(false) }
    var showsSettings by rememberSaveable { mutableStateOf(false) }
    /** Counts the visits by a key: each begins at the head of the settings, also from a page inside them. */
    var visitsOfSettings by rememberSaveable { mutableIntStateOf(0) }
    var showsBeginning by rememberSaveable { mutableStateOf(false) }
    var showsComputers by rememberSaveable { mutableStateOf(false) }
    var showsInbox by rememberSaveable { mutableStateOf(false) }
    var showsHappened by rememberSaveable { mutableStateOf(false) }
    var showsBoard by rememberSaveable { mutableStateOf(false) }
    var showsAnswers by rememberSaveable { mutableStateOf(false) }
    var showsSeveral by rememberSaveable { mutableStateOf(false) }
    /** The one that came back and is read now, by its id. */
    var readsBack by rememberSaveable { mutableStateOf<String?>(null) }
    val search = rememberHiveSearch()
    /** The way to the search has stood there once, at this computer. It stays, or the words beside it would move under the finger. */
    var searchHasStood by rememberSaveable { mutableStateOf(false) }
    /** The same for the way to several, which stands there as long as the hive is too small for a search. */
    var severalHasStood by rememberSaveable { mutableStateOf(false) }
    val kept = LocalContext.current.let { remember(it) { LookStore(it) } }
    var look by remember { mutableStateOf(kept.look) }
    var unfolds by rememberSaveable { mutableStateOf<String?>(null) }
    fun turn(to: Look, session: Session? = null) { unfolds = session?.id; if (to != look) turned(); look = to; kept.look = to }
    var openedSession by rememberSaveable { mutableStateOf<String?>(null) }
    var openedPane by rememberSaveable { mutableStateOf<String?>(null) }
    var openedName by rememberSaveable { mutableStateOf("") }
    /** It decides the words, not the rights. */
    var isAgent by rememberSaveable { mutableStateOf(true) }
    /** The computer says that this is the terminal of a plain shell. */
    var isShell by rememberSaveable { mutableStateOf(false) }
    // The first program that was certain here, pin and process. Nobody else ever takes its place on this page.
    var opened by rememberSaveable(stateSaver = listSaver<AgentId?, String>({ it?.run { listOf(pin, process) }.orEmpty() }, { it.takeIf { it.size == 2 }?.let { (pin, process) -> AgentId(pin, process) } })) { mutableStateOf(null) }
    fun open(session: Session, pane: Pane) {
        // Beside the hive she can be tapped again. Another program in her pane is somebody else.
        if (openedSession == session.id && openedPane == pane.id && opened == pane.reach?.agent) return
        openedSession = session.id
        openedPane = pane.id
        openedName = session.labels.getValue(pane.id)
        isAgent = pane.isAgent
        isShell = false
        opened = pane.reach?.agent
        enters(pane)
    }
    /** To somebody who asks, and for that. [onHerCard]: false where her card stands before the person already, and leads on to her terminal. */
    fun openForQuestion(session: Session, pane: Pane, onHerCard: Boolean) { pane.reach?.agent?.let { room(it).leadsToQuestion(pane.reach, onHerCard) }; open(session, pane) }
    val screens = rememberSaveableStateHolder()
    // Whoever opens her once more begins at the head of her page.
    fun close() { openedSession = null; openedPane = null; opened = null; screens.removeState("her") }
    /** The next search begins at its head. */
    fun endsTheSearch() { search.close(); screens.removeState("search") }
    /** Away with every page that would lie over the next one. The next visit of these two begins at their head, as after the way back. */
    fun clears() {
        if (showsTasks) leaves(Left.TASKS)
        if (showsBeginning) leaves(Left.BEGINNING)
        if (showsHappened) leaves(Left.HAPPENED)
        showsTasks = false; showsSettings = false; showsBeginning = false; showsComputers = false; showsHappened = false; showsBoard = false; readsBack = null; screens.removeState("happened"); screens.removeState("board"); showsAnswers = false; screens.removeState("answers"); showsSeveral = false; several?.leaves(); endsTheSearch()
    }
    LaunchedEffect(led) {
        if (led == null) return@LaunchedEffect
        clears()
        showsInbox = false
        showsSettings = led.toAlerts
        val there = reading.sessions.firstOrNull { it.id == led.session }
        val her = there?.panes?.firstOrNull { it.id == led.pane }
        // Whoever has her page open already keeps it, and it turns to her question.
        if (her == null || openedSession != there.id || openedPane != her.id || opened != her.reach?.agent) close()
        if (her != null) openForQuestion(there, her, onHerCard = true)
        // The pages of the settings have one more step to go.
        if (!led.toAlerts) arrived(led)
    }
    val cameBack = back?.all?.firstOrNull { it.id == readsBack }
    // It does not open again by itself when it comes back later for another reason.
    LaunchedEffect(readsBack, cameBack == null) { if (cameBack == null) readsBack = null }
    /** The one whose words the person gives to another agent now, by its id: Android makes the page anew while the words wait for their place. */
    var gives by rememberSaveable { mutableStateOf<String?>(null) }
    /** The words are never in two places and never in none: it goes when that field is written down, so that they outlive the app there. */
    fun hasGiven(words: String, isWritten: Boolean) { back?.all?.firstOrNull { it.id == gives }?.takeIf { isWritten && it.goesWhenGiven && it.one.message.text == words }?.let { back?.remove?.invoke(it) }; gives = null }
    /** Whoever still lives has it in her talk. The others have a page of their own for it. Nobody knows whose it is, or who runs in a pane: two such are not the same agent. */
    fun reads(one: OneBack) {
        val (there, her) = reading.sessions.firstNotNullOfOrNull { session -> session.panes.firstOrNull { one.computer == null && one.one.agent != null && it.reach?.agent == one.one.agent }?.let { session to it } } ?: return run { readsBack = one.id }
        // Her page begins at the terminal, and there is nothing of it.
        one.one.agent?.let { room(it).leadsToMine() }
        open(there, her)
    }
    val session = reading.sessions.firstOrNull { it.id == openedSession }
    val pane = session?.panes?.firstOrNull { it.id == openedPane }
    val certain = pane?.reach?.agent
    LaunchedEffect(openedPane, certain) { if (openedPane != null && opened == null && certain != null) { opened = certain; isAgent = pane.isAgent; isShell = false } }
    // The page belongs to the program that was opened. In a plain shell programs come and go, and the head stays with its pane.
    val place = opened?.let { OpenedPane(it, pane, isShell) }
    val hers = if (opened == null) pane else place?.hers
    val shown = if (opened == null) pane else place?.shown
    val isWide = isWide()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // These five take a wide glass whole, as the other tabs of the iPad do. Her page is there again after them.
    val isElsewhere = showsTasks && tasks != null || showsBeginning && begins != null || showsComputers && computers != null || showsSettings && settings != null || showsSeveral && several != null
    // After a new start nothing is read yet: then nobody can say that she is not there.
    val showsHer = openedPane != null && reading.isRead
    val beside = openedSession?.let { session -> openedPane?.let { session to it } }?.takeIf { isWide }
    // Her question stands on her own page already, and one question has one place to answer it. Another program in her pane is not on that page.
    val answersBeside = beside?.takeIf { showsHer && (opened == null || hers != null) }
    fun leavesHer() { opened?.let { room(it).shelf.leave() }; close() }
    LaunchedEffect(round, reading) { round.hears(reading) }
    // Whoever goes to somebody else, or away, has ended it.
    LaunchedEffect(round, opened) { if (opened != round.here?.agent) round.end() }
    /** To the talk, also where a question can only be answered in her terminal: there no key lies under the finger that has just tapped. */
    fun goesTo(next: Pair<Session, Pane>?) {
        val (there, her) = next ?: return
        leavesHer()
        her.reach?.agent?.let { room(it).run { leadsToQuestion(her.reach, onHerCard = true); wantsTalk = true } }
        open(there, her)
    }
    val needed = if (round.here != null || reading.link != HiveReading.Link.LIVE) 0 else remember(reading) { Round.waiting(reading).size }
    val goesThrough: (@Composable () -> Unit)? = if (needed < Round.FROM) null else ({ GoesThrough(needed) { goesTo(round.begin(reading)) } })
    val wish = outside?.wish
    // What another app handed over comes first: the person says where it goes, and is on a page of their choice then.
    LaunchedEffect(wish, outside?.shared == null) {
        if (outside?.shared != null) return@LaunchedEffect
        when (wish) {
            null -> return@LaunchedEffect
            Wish.NEW_TASK -> { clears(); leavesHer(); outside?.tasks?.wants(); showsTasks = true }
            Wish.WHO_WAITS -> { clears(); leavesHer(); showsInbox = true }
            Wish.FIND_AN_AGENT -> { clears(); leavesHer(); showsInbox = false; search.open() }
        }
        outside?.done()
    }
    val shared = outside?.shared
    if (several != null) {
        LaunchedEffect(several, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { several.looks() } }
        HoldsTheScreen(several.room.isSending)
    }
    // The keys lead where the places at the bottom lead, from every page. Beside the hive her page stays.
    val isFree = shared == null
    fun goes() { clears(); if (!isWide) leavesHer() }
    OnCommand(Command.HIVE, isFree) { goes(); showsInbox = false }
    OnCommand(Command.INBOX, isFree) { goes(); showsInbox = true }
    OnCommand(Command.SETTINGS, isFree && settings != null) { goes(); showsSettings = true; visitsOfSettings += 1 }
    OnCommand(Command.NEW_TASK, isFree && tasks != null && wantsTask != null) { goes(); wantsTask?.invoke(); showsTasks = true }
    val files = LocalContext.current.contentResolver
    val photo = stringResource(R.string.file_photo) + ".jpg"
    Box(modifier.fillMaxSize()) {
    if (several != null) Heard(several.room)
    // The same two places on every glass, so that whoever turns a tablet finds her page as it was.
    // The word about a file that cannot be read is a small window, and the hive is seen around it.
    Under(shared != null, isSeen = shared?.isEmpty == true) { Row(Modifier.fillMaxSize()) {
        if (isWide || !showsHer) Box(if (isWide && !isElsewhere) Modifier.testTag("left").width(if (LocalConfiguration.current.screenWidthDp < 840) 340.dp else 390.dp).fillMaxHeight() else Modifier.weight(1f).fillMaxHeight()) {
            if (showsTasks && tasks != null) {
                screens.SaveableStateProvider("tasks") { tasks({ chosenSession, chosen, _ -> if (isWide) showsTasks = false; open(chosenSession, chosen) }) { showsTasks = false } }
            } else if (showsBeginning && begins != null) {
                begins({ chosenSession, chosen -> showsBeginning = false; open(chosenSession, chosen) }) { showsBeginning = false }
            } else if (showsComputers && computers != null) {
                computers { showsComputers = false }
            } else if (showsSettings && settings != null) {
                key(visitsOfSettings) { settings { showsSettings = false } }
            } else if (showsSeveral && several != null) {
                SeveralPage(several, reading, asksOwner, { showsSeveral = false }) { chosenSession, chosen -> showsSeveral = false; openForQuestion(chosenSession, chosen, onHerCard = true) }
            } else if (showsHappened && happened != null) {
                // It stands in the place of the Inbox, also on a wide glass. The next visit begins at its head.
                screens.SaveableStateProvider("happened") { happened(beside, ::open) { showsHappened = false; screens.removeState("happened") } }
            } else if (showsBoard && board != null) {
                screens.SaveableStateProvider("board") { BoardPage(board, reading) { showsBoard = false; screens.removeState("board") } }
            } else if (showsAnswers && answers != null) {
                screens.SaveableStateProvider("answers") { MyAnswersPage(answers, reading, beside, ::open) { showsAnswers = false; screens.removeState("answers") } }
            } else if (cameBack != null && back != null) {
                CameBackPage(cameBack, { gives = cameBack.id; back.toAnother(it) }, { back.remove(cameBack) }) { readsBack = null }
            } else {
                // Only who opens the Inbox asks whether there is one, and whoever pulls it down asks anew.
                var pulls by remember { mutableStateOf(0) }
                if (showsInbox && board != null) LaunchedEffect(board, lifecycle, pulls) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { board.seek() } }
                if (showsInbox) BackHandler { showsInbox = false }
                val isSearching = search.isOpen && !showsInbox
                if (isSearching) BackHandler { endsTheSearch() }
                val page = remember { EarsRoom() }
                // Whoever closes the search is at the button that opened it.
                val finds = remember { EarsPlace() }
                LeadsTheEarOn(isSearching, page, finds, leads = !isSearching && !showsInbox && !LocalIsUnder.current)
                val isWorthASearch = reading.sessions.sumOf { it.panes.size } >= HiveSearch.FROM
                SideEffect { if (isWorthASearch) searchHasStood = true }
                // Beside her page the key is for her talk.
                OnCommand(Command.SEARCH, !showsInbox && !isSearching && !(isWide && showsHer) && (isWorthASearch || searchHasStood)) { search.open() }
                screens.SaveableStateProvider(if (showsInbox) "inbox" else if (isSearching) "search" else "agents") {
                    val found = if (isSearching) rememberFound(search, reading.sessions) else null
                    // Somebody types on a low glass: the field and who is found have it alone.
                    val isShort = isSearching && isShortOfRoom()
                    // The order for the ear in a search is that of this page, also where hers stands beside it.
                    Column(Modifier.fillMaxSize().then(page.watched).semantics { isTraversalGroup = isSearching }.background(LocalPalette.current.background), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 4.dp)) { if (!isShort) LettersUpTo(BESIDE_THE_PAGE) {
                            // Hive and List lead out of the search as well.
                            if (!showsInbox) LookSwitch(look) { turn(it); endsTheSearch() }
                            if (!showsInbox && !isSearching) {
                                if (isWorthASearch || searchHasStood) Searches(finds, search::open)
                                else if (several != null && several.room.canBegin && reading.link == HiveReading.Link.LIVE) {
                                    val everybody = everybodyIn(reading.sessions)
                                    if (isWorthAWay(everybody, severalHasStood)) {
                                        SideEffect { severalHasStood = true }
                                        WritesToSeveral { several.chooses(everybody); showsSeveral = true }
                                    }
                                }
                            }
                            // Where the glass is too narrow the two stand below each other.
                            FlowRow(Modifier.weight(1f), Arrangement.End) {
                                if (begins != null && reading.link == HiveReading.Link.LIVE) Begins { showsBeginning = true }
                                if (tasks != null) Leads(R.string.tasks) { showsTasks = true }
                            }
                        } }
                        if (computers != null && title != null && !isShort) Box(Modifier.widthIn(max = 560.dp).fillMaxWidth()) { ComputerTitle(title, somebodyWaits) { showsComputers = true } }
                        if (several != null && !showsInbox && !isShort) Box(Modifier.widthIn(max = 560.dp)) { SeveralRow(several.room) { several.leaves(); showsSeveral = true } }
                        val head = title.takeIf { computers == null }
                        Pulled(refresh?.let { read -> { if (showsInbox) pulls += 1; read(); if (isSearching) search.anew() } }, Modifier.weight(1f).fillMaxWidth()) {
                            val below = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).widthIn(max = 560.dp)
                            if (showsInbox) InboxPage(reading, below, beside, goesThrough, if (happened == null) null else ({ showsHappened = true }), if (board?.isThere == true) ({ showsBoard = true }) else null, sees, back?.all.orEmpty(), { reads(it) }, if (answers?.all.isNullOrEmpty()) null else ({ showsAnswers = true })) { chosenSession, chosen -> openForQuestion(chosenSession, chosen, onHerCard = true) }
                            else if (found != null) FoundInTheHive(search, found, reading, isShort, below, beside, several?.takeIf { it.room.canBegin }?.let { { those: List<Pair<Session, List<Pane>>> -> it.chooses(those); showsSeveral = true } }) { chosenSession, chosen, _ -> open(chosenSession, chosen) }
                            else when (look) {
                                Look.HIVE -> HivePage(reading, story, call?.takeIf { it.session to it.pane != answersBeside }?.let { asking(it, reading, room, unsigned) { there, her -> openForQuestion(there, her, onHerCard = false) } }, below, title = head, others = { turn(Look.LIST, it) }, goesThrough = goesThrough, askedId = call?.let { listOf(it.session, it.pane, it.agent, it.question?.hash) }) { chosenSession, chosen, _ -> open(chosenSession, chosen) }
                                Look.LIST -> AgentList(reading, below, title = head, unfolds = unfolds, beside = beside) { chosenSession, chosen, _ -> open(chosenSession, chosen) }
                            }
                            // Until the first answer: the page is never empty without a word.
                            if (reading.link == HiveReading.Link.STARTING && reading.sessions.isEmpty())
                                Text(stringResource(R.string.connecting), Modifier.align(Alignment.Center), color = LocalPalette.current.textSecondary, fontSize = 17.sp)
                        }
                        fun go(toInbox: Boolean) { if (toInbox != showsInbox) turned(); showsInbox = toInbox }
                        val atTheEdge = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        if (found != null) LooksFor(search, found, isShort, atTheEdge, ::endsTheSearch)
                        else Places(showsInbox, (reading.inbox?.waiting ?: 0) + back?.all.orEmpty().size, atTheEdge, { go(false) }, { go(true) }, if (settings == null) null else ({ showsSettings = true }))
                    }
                }
            }
        }
        if (if (isWide) !isElsewhere else showsHer) Box(Modifier.testTag("right").weight(1f).fillMaxHeight().background(LocalPalette.current.background)) {
            if (showsHer) CompositionLocalProvider(LocalIsBesideTheHive provides isWide) { screens.SaveableStateProvider("her") {
                val name = shown?.let { session?.labels?.get(it.id) } ?: openedName
                val silent: (@Composable () -> Unit)? = if (reading.isOld) ({ OldReading(reading, helps = false) }) else null
                val her = opened
                // Only by the person's own tap, and only from a reading of now: an old one does not know who is there.
                val another: (() -> Unit)? = if (pane == null || certain == null || certain == her || reading.link != HiveReading.Link.LIVE) null else ({ opened = certain; isAgent = pane.isAgent; isShell = false; enters(pane) })
                // No program was certain here yet, so there is nobody to write to.
                if (her == null) NoAgentHere(name, shown, silent, ::close)
                else key(her) { HerPage(name, session?.name.orEmpty(), shown, hers, { reading.beganMs }, place?.terminal, { place?.mayAsk != false || !reading.isOfNow(SystemClock.elapsedRealtime()) }, isAgent, terminals, isShell, { isShell = true }, remember { room(her) }, unsigned, isReading, mouth, silent, ::close, sees, another, if (round.here?.agent != her) null else ({ RoundRow(round, reading, room(her), somebodyWaits, { to, mine -> goesTo(round.goOn(reading, to, mine)) }) }), entered = { round.entered(her) }) }
            } } else if (openedPane == null) Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Alignment.Center) { Said(R.string.choose_an_agent, R.string.her_terminal_and_your_talk, R.drawable.queen_still) }
        }
    } }
    if (shared != null) Box(Modifier.liesAbove()) {
        if (shared.isEmpty) Word(stringResource(R.string.file_cannot_be_read), stringResource(R.string.file_may_be_too_large), outside.done)
        else SharePage(shared, title?.let(TalkText::cleanLine) ?: stringResource(R.string.your_computer), reading, outside.tasks, {
            // First away from the page of the tasks, if it stood there: it forgets that somebody wanted a new one.
            clears(); leavesHer()
            outside.tasks?.takes(shared, files, photo)
            showsTasks = true
            hasGiven(shared.words, outside.tasks?.isWritten == true); outside.done()
        }, { session, pane, her ->
            room(her).takes(shared, files, photo)
            clears(); if (opened != her) leavesHer(); open(session, pane)
            hasGiven(shared.words, room(her).talk.isWritten); outside.done()
        }, { gives = null; outside.done() })
    }
    }
}

/** The call at the head of the hive. Null when the computer does not answer: an old question is not one any more. */
private fun asking(call: HiveCall, reading: HiveReading, room: (AgentId) -> HerRoom, unsigned: (NoSignature) -> Unit, open: (Session, Pane) -> Unit): (@Composable () -> Unit)? {
    if (reading.link != HiveReading.Link.LIVE) return null
    val session = reading.sessions.firstOrNull { it.id == call.session } ?: return null
    val pane = session.panes.firstOrNull { it.id == call.pane } ?: return null
    return { key(call.session, call.pane, call.agent) { Calling(call, remember { call.agent?.let(room) }, { reading.beganMs }, unsigned) { open(session, pane) } } }
}

/** Whoever pulls down what is in it does not wait for the next reading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Pulled(refresh: (suspend () -> Unit)?, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    if (refresh == null) return Box(modifier, Alignment.TopCenter, content = content)
    val colors = LocalPalette.current
    val scope = rememberCoroutineScope()
    val state = rememberPullToRefreshState()
    var isReading by remember { mutableStateOf(false) }
    PullToRefreshBox(
        isReading, { scope.launch { isReading = true; try { refresh() } finally { isReading = false } } }, modifier, state, Alignment.TopCenter,
        indicator = { PullToRefreshDefaults.Indicator(state, isReading, Modifier.align(Alignment.TopCenter), containerColor = colors.cellFill, color = colors.honey) }, content = content,
    )
}

/** The same for whoever cannot pull: on a page that does not read by itself. */
@Composable
internal fun LooksAgain(look: () -> Unit) {
    val words = stringResource(R.string.look_again)
    Box(Modifier.testTag("again").size(48.dp).clickable(role = Role.Button, onClick = look).semantics { contentDescription = words }, Alignment.Center) {
        Icon(painterResource(R.drawable.ic_again), null, Modifier.size(20.dp), LocalPalette.current.textPrimary)
    }
}

/** A word at the head of the list that leads to another page. */
@Composable
private fun Leads(@StringRes words: Int, open: () -> Unit) = Box(Modifier.clickable(role = Role.Button, onClick = touched(open)).heightIn(48.dp).padding(horizontal = 12.dp), Alignment.Center) {
    Text(stringResource(words), color = LocalPalette.current.honey, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Begins(open: () -> Unit) {
    val words = stringResource(R.string.new_agent)
    Box(Modifier.testTag("begins").size(48.dp).clickable(role = Role.Button, onClick = open).semantics { contentDescription = words }, Alignment.Center) {
        Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(22.dp), LocalPalette.current.honey)
    }
}

/** A pane of which the computer does not know the program: nothing is read there and nothing sent. */
@Composable
private fun NoAgentHere(name: String, /** Null: it is not there now. */ pane: Pane?, silent: (@Composable () -> Unit)?, close: () -> Unit) = AgentFrame(name, pane, close) {
    if (silent != null) Box(Modifier.padding(16.dp, 8.dp)) { silent() }
    Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), Alignment.Center) { Said(R.string.no_agent_here, R.string.program_not_certain, R.drawable.queen_still) }
    if (pane?.state == Pane.State.BLOCKED || pane?.reach?.asks == true) Closed(R.string.only_in_the_terminal, R.drawable.ic_hand)
}

/** Her terminal first and the talk with her one tap beside, or the talk first when the person comes for something in it, and the ways to choose a photo or a document for it. */
@Composable
private fun HerPage(name: String, /** Her session. */ place: String, shown: Pane?, hers: Pane?, /** When the last reading was asked for. */ beganMs: () -> Long?, /** Who may type in the terminal. */ reach: Reach?, /** A key there may answer a question, for all that is known now. */ mayAsk: () -> Boolean, isAgent: Boolean, terminals: Terminals?, isShell: Boolean, saysShell: () -> Unit, room: HerRoom, unsigned: (NoSignature) -> Unit, isReading: (Boolean) -> Unit, mouth: (Context) -> Mouth, silent: (@Composable () -> Unit)?, close: () -> Unit, /** Hears, when the page goes, how she stood when the person had her before them. */ sees: (List<Pane>) -> Unit, /** To the program that is in her place now. Null: nobody else is. */ another: (() -> Unit)?, /** Who comes behind her. Null: the person goes through nobody. */ behindHer: (@Composable () -> Unit)?, /** Hears each Enter in her terminal. */ entered: () -> Unit) {
    val talk = room.talk
    LifecycleResumeEffect(room) { room.isShown = true; onPauseOrDispose { room.isShown = false } }
    val ending = room.ending
    var closes by rememberSaveable { mutableStateOf(false) }
    val moment = hers?.reach?.moment
    // In a doubt nobody can say that she is still there.
    val isCertain = hers?.reach?.agent != null
    ForEachReading(beganMs, ending, hers == null, moment, isCertain) { began -> if (hers != null) ending.show(moment, began.takeIf { isCertain }) }
    // The page of the system closes the door, so what was chosen comes in before this page is there again. Its work must not end with the page.
    val choice = rememberFileChoice(room, talk.placesLeft, room.scope)
    // Only the person ends the look at a file. The door and a turn of the phone do not.
    val leave = { room.shelf.leave(); close() }
    var searches by rememberSaveable { mutableStateOf(false) }
    var readsChanges by rememberSaveable { mutableStateOf(false) }
    var showsTerminal by rememberSaveable { mutableStateOf(terminals != null && !room.wantsTalk) }
    val atTheEnd = rememberSaveable { room.wantsQuestion }
    var toQuestion by remember { mutableIntStateOf(0) }
    LaunchedEffect(room.wantsQuestion) { if (room.wantsQuestion) { room.wantsQuestion = false; toQuestion += 1 } }
    // An end that came while another page lay over hers was not seen.
    val isCovered = searches || readsChanges || room.shelf.shown != null || LocalIsUnder.current
    var had by remember { mutableStateOf<Pane?>(null) }
    SideEffect { if (hers != null && !isCovered) had = hers }
    OnCommand(Command.SEARCH, !isCovered) { searches = true }
    val seesNow by rememberUpdatedState(sees)
    DisposableEffect(Unit) { onDispose { had?.let { seesNow(listOf(it)) } } }
    val terminal = terminals?.let {
        TerminalSide(showsTerminal, { isWanted -> showsTerminal = isWanted; it.turned() }) {
            var live by remember { mutableStateOf<OpenTerminal?>(null) }
            LaunchedEffect(live?.isShell) { if (live?.isShell == true) saysShell() }
            TerminalPage(reach, isAgent, it.habits, { HeardTerminal(it.open(talk.agent, room.scope, isShell), entered).also { made -> live = made } }, mayAsk, clicked = it.clicked, another = another)
        }
    }
    // Whatever else is open here would lie over what was brought for the talk.
    var brought by remember { mutableIntStateOf(0) }
    // From the first drawing on: the new words above it are not called read.
    var toMine by remember { mutableIntStateOf(if (room.wantsMine) 1 else 0) }
    LaunchedEffect(room.wantsTalk) { if (room.wantsTalk) { if (room.wantsMine) toMine += 1; room.wantsMine = false; room.wantsTalk = false; searches = false; readsChanges = false; showsTerminal = false; room.shelf.close(); brought += 1 } }
    // A phone on its side is low: there the terminal needs every row.
    val hasRoom = isWide() || LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    Column(Modifier.fillMaxSize()) { if (hasRoom) HerComputer(hers?.reach?.project, terminal?.isShown == true); Box(Modifier.weight(1f)) {
        // Her page stays under the search: a message that is on its way still goes. Nobody hears or touches it there.
        val given = room.shelf.shown
        Under(searches || readsChanges || given != null) {
            TalkScreen(name, shown, hers, talk, room.answering, room.ways, unsigned, isReading, choice, room.stopping, room.ways, beganMs, silent, if (terminal == null) null else ({ terminal.show(true) }), { searches = true }, terminal, mouth, answers = room.scope, shelf = room.shelf, givenWay = room.ways, commands = room.commands, brought = brought, toMine = toMine, atTheEnd = atTheEnd, toQuestion = toQuestion,
                more = if (!isAgent || hers?.reach == null) null else ({ MoreOfHer({ readsChanges = true }, if (moment == null || hers.reach.closes != true) null else ({ ending.ask(moment); closes = true })) }), overField = behindHer, close = leave)
        }
        if (given != null) Box(Modifier.liesAbove()) { GivenPage(given) { room.shelf.close() } }
        if (searches) Box(Modifier.liesAbove()) { SearchPage(talk.agent, name, room.ways, room.ways, if (showsTerminal) SearchRoom.Side.TERMINAL else SearchRoom.Side.TALK) { searches = false } }
        if (readsChanges) Box(Modifier.liesAbove()) { ChangesPage(talk.agent, room.ways) { readsChanges = false } }
    } }
    // What came of a yes stays until it is read. That she has moved on since is a question again.
    WhenLeft { if (ending.waitsForAYes) { closes = false; ending.keep() } }
    if (closes) EndCard(ending, name, place, hers, { room.scope.launch { ending.end(talk.agent, room.ways) } }, terminal?.let { { ending.keep(); closes = false; it.show(true) } }) {
        closes = false
        if (ending.phase == Ending.Phase.Over) leave() else ending.keep()
    }
    val leftOut = room.leftOut
    if (room.isUnread) Word(stringResource(R.string.file_cannot_be_read), stringResource(R.string.file_may_be_too_large)) { room.isUnread = false }
    else if (leftOut != null) Word(null, leftOutWords(leftOut)) { room.leftOut = null }
    else if (talk.notArrived > 0) Word(null, pluralStringResource(R.plurals.files_not_arrived, talk.notArrived, talk.notArrived)) { talk.notArrived = 0 }
}

/** Over her page: on which computer she is, and where else her project is open. */
@Composable
private fun ColumnScope.HerComputer(project: ProjectWord?, isBesideTerminal: Boolean) {
    ComputerLine(Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp))
    // The terminal needs its rows: there only what a person should act on.
    SameProjectLines(project, Modifier.align(Alignment.CenterHorizontally).widthIn(max = 720.dp).padding(16.dp, 4.dp), onlyUrgent = isBesideTerminal)
}

/** One word about a file that did not come along. It goes when the person has read it. */
@Composable
private fun Word(title: String?, words: String, close: () -> Unit) {
    val colors = LocalPalette.current
    AlertDialog(
        onDismissRequest = close, confirmButton = { TextButton(close) { Text(stringResource(R.string.ok), color = colors.honey) } },
        title = title?.let { { Text(it, fontSize = 20.sp) } }, text = { QuestionText { Text(words, fontSize = 15.sp) } },
        containerColor = colors.background, titleContentColor = colors.textPrimary, textContentColor = colors.textSecondary,
    )
}
