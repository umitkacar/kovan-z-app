package io.github.umitkacar.kovanz.link

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.agents.Beginnings
import io.github.umitkacar.kovanz.alerts.AlertSwitch
import io.github.umitkacar.kovanz.alerts.HeldUp
import io.github.umitkacar.kovanz.alerts.Listening
import io.github.umitkacar.kovanz.alerts.Notices
import io.github.umitkacar.kovanz.alerts.tellsOff
import io.github.umitkacar.kovanz.answers.MyAnswers
import io.github.umitkacar.kovanz.answers.nameOf
import io.github.umitkacar.kovanz.board.BoardRoom
import io.github.umitkacar.kovanz.brake.BrakeMemory
import io.github.umitkacar.kovanz.brake.BrakePlace
import io.github.umitkacar.kovanz.brake.BrakeRoom
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Phone
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.contract.ProjectWord
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.hive.Round
import io.github.umitkacar.kovanz.hive.RoundOverAll
import io.github.umitkacar.kovanz.hive.SeenEnds
import io.github.umitkacar.kovanz.hive.WhatTheySaid
import io.github.umitkacar.kovanz.hive.isAgent
import io.github.umitkacar.kovanz.joy.AppGate
import io.github.umitkacar.kovanz.joy.Joy
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.joy.SoundStore
import io.github.umitkacar.kovanz.joy.Tone
import io.github.umitkacar.kovanz.outside.Board
import io.github.umitkacar.kovanz.outside.Moment
import io.github.umitkacar.kovanz.outside.NewLanguage
import io.github.umitkacar.kovanz.sample.SampleScript
import io.github.umitkacar.kovanz.sample.SampleVisit
import io.github.umitkacar.kovanz.search.LinesRead
import io.github.umitkacar.kovanz.settings.AppLanguage
import io.github.umitkacar.kovanz.settings.LanguageStore
import io.github.umitkacar.kovanz.settings.Settings as Choices
import io.github.umitkacar.kovanz.settings.SettingsStore
import io.github.umitkacar.kovanz.several.SeveralMemory
import io.github.umitkacar.kovanz.several.SeveralPlace
import io.github.umitkacar.kovanz.several.SeveralRoom
import io.github.umitkacar.kovanz.share.Shared
import io.github.umitkacar.kovanz.share.Wish
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.CameBack
import io.github.umitkacar.kovanz.talk.FileBasket
import io.github.umitkacar.kovanz.talk.GivenFolder
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.OneBack
import io.github.umitkacar.kovanz.talk.OwnSentences
import io.github.umitkacar.kovanz.talk.PhonePress
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.talk.headsOfTheWords
import io.github.umitkacar.kovanz.tasks.TaskOnItsWay
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.terminal.LiveTerminal
import io.github.umitkacar.kovanz.terminal.TerminalStore
import io.github.umitkacar.kovanz.terminal.Terminals
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A sentence for the person, and what stands in it. */
data class Notice(@param:StringRes val words: Int, val detail: String? = null, val mayBeListed: Boolean = false, val staysPaired: Boolean = false, /** The computer that it is about, when that is not the one on the glass. */ val about: String? = null, /** Only at the computer it can be ended, and that is said with it. */ val endsThere: Boolean = false, /** The computer can still type what it has. */ val mayStillGo: Boolean = false, /** And how that is stopped, where nothing else here says it. */ val isStoppedThere: Boolean = false, /** The messages are still on this phone. */ val messagesStay: Boolean = false)

/** Which computers this phone is paired with and which of them is open, how a pairing goes, and the last reading. It outlives a turn of the phone. */
class AppModel(app: Application, keys: Keys?) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, null)

    /** That of the activity on the screen; it sets it each time it begins. */
    var phone: Phone? = null
    private val keys: Keys by lazy {
        keys ?: PhoneKeys(object : Phone {
            override val isInFront get() = phone?.isInFront == true
            override val isLocked get() = phone?.isLocked != false
            override val hasScreenLock get() = phone?.hasScreenLock == true
        })
    }
    private val computers = Computers(app)
    /** The person keeps them, whatever computer is paired. */
    val sentences = OwnSentences(File(app.noBackupFilesDir, "sentences.json"))

    /** False until the stores were read: nobody knows yet, and nothing is said. */
    var isKnown by mutableStateOf(false); private set
    /** What the page says while the only pairing cannot be read. Null at first: a start as usual shows nothing of it. */
    enum class Unread { A_MOMENT, STAYS }
    var unread by mutableStateOf<Unread?>(null); private set
    private val wishes = Channel<Unit>(Channel.CONFLATED)
    /** The person does not want to wait for the next second. */
    fun readAgain() { wishes.trySend(Unit) }
    /** What the person chose, and the door. Both are there when [isKnown] says so. */
    lateinit var choices: Choices; private set
    lateinit var gate: AppGate; private set
    lateinit var joy: Joy; private set
    /** Whether the page of this app is on the glass. The activity says it, as it does with [phone]. */
    var isSeen: () -> Boolean = { false }
    /** What the person chose here, and what has to be laid over the page for it: on Android 10 to 12 alone. */
    var language by mutableStateOf(AppLanguage.PHONE); private set
    var ownLanguage by mutableStateOf<Locale?>(null); private set
    private val languages by lazy { LanguageStore(app) }
    /** The question whether the app opens only for its owner. */
    var offersDoor by mutableStateOf(false); private set
    /** A phone without a computer has nothing to guard. */
    val needsDoor: Boolean get() = choices.chosen.hasDoor && computer != null
    /** The open one. */
    var computer by mutableStateOf<PairedComputer?>(null); private set
    /** All of them, the open one too. */
    var paired by mutableStateOf(emptyList<PairedComputer>()); private set
    /** What each is called here, by its id. */
    var names by mutableStateOf(emptyMap<String, String>()); private set
    /** A talk and the line that leads to its computer: another one while that is not the open one. Never that of another pairing. */
    private class TalkByLine(var line: Computer) { lateinit var talk: TalkRoom; /** What the hive called her when it was left. */ var name: String? = null }
    /** By pairing, those that were left with a message on its way. As long as the app runs. */
    private val staying = mutableMapOf<String, Map<AgentId, TalkByLine>>()
    val others = OtherComputers { one ->
        val line = Computer(one, this.keys, computers.store(one.id), isOpen = false)
        val stay = staying[one.key].orEmpty()
        for (its in stay.values) its.line = line
        object : OtherComputers.Line {
            private var running: Set<AgentId>? = null
            override suspend fun look() = line.look().also { running = CameBack.running(it.sessions) }
            override val back = CameBack(ComputerWays(line::ask), computers.memory(one), { stay.values.map { it.talk } }, calls = { agent -> stay[agent]?.name }, agents = { running })
            override suspend fun talk(agent: AgentId) = ComputerWays(line::ask).latest(agent)
            override fun forgets() = line.forgets()
            override suspend fun asksForTheWanted() = SeveralMemory(computers.memory(one)).asksForTheWanted(ComputerWays(line::ask))
            /** It is the open one now and has them back, or its pairing is gone. */
            override fun close() { if (staying[one.key] === stay) staying -= one.key; line.close() }
        }
    }
    /** What the bee on the home screen may say. */
    private val outside = Board(app)
    var reading by mutableStateOf(HiveReading()); private set
    /** What the hive shows of the readings: who works, who waits, and what has just happened. */
    var story by mutableStateOf(HiveStory()); private set
    /** Who calls the person now. She stays until she no longer waits, also when others begin to. */
    var call by mutableStateOf<HiveCall?>(null); private set
    /** What the last reading said. */
    var notice by mutableStateOf<Notice?>(null); private set
    /** Why the last pairing came to nothing. It stays until the person goes on; a reading of the old computer does not wipe it. */
    var failure by mutableStateOf<Notice?>(null); private set

    /** A pairing that runs. [code] is there when the person has to compare. */
    data class Pairing(val code: String? = null, val waitsForNetwork: Boolean = false, /** All agents of the open computer are being stopped, and nothing here begins before that. */ val waitsForTheStop: Boolean = false)
    var pairing by mutableStateOf<Pairing?>(null); private set

    /** A code from another app, the scanner or the text field. It can lead to a computer of a stranger: the person sees which one it is and decides. */
    var opened by mutableStateOf<String?>(null); private set
    /** A person without a computer looks at the sample hive. It never stands beside [computer], and a pairing ends it. */
    var sample by mutableStateOf<SampleVisit?>(null); private set
    /** What another app handed over, until the person has said where it goes. */
    var shared by mutableStateOf<Shared?>(null); private set
    /** What the person touched on the icon, until its page is there. */
    var ofTheIcon by mutableStateOf<Wish?>(null); private set
    /** The person wants one more computer: the page of the pairing stands before the hive. */
    var pairsAnother by mutableStateOf(false); private set
    private var job: Job? = null

    /** The line to [computer]: one for all pages, so that they share what it has learned about the clock. */
    private var line: Computer? = null
    /** The address that is used now. Another [computer] has another one. */
    val way: StateFlow<Address>? get() = line?.way
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    /** By agent of the open computer. */
    private val talks = mutableMapOf<AgentId, TalkByLine>()
    /** The tasks of the computer. It holds the id of a task that may have arrived, so it outlives the page and a turn of the phone. */
    var tasks by mutableStateOf<TaskRoom?>(null); private set
    /** One message to several agents. It holds the ids of messages that may have arrived, so it outlives the page too. */
    var several by mutableStateOf<SeveralPlace?>(null); private set
    var brake by mutableStateOf<BrakePlace?>(null); private set
    /** The two lists that the owner of the computer names for this phone. Nothing of them is kept on the phone. */
    var board by mutableStateOf<BoardRoom?>(null); private set
    /** The way of the person through those who need them. Each computer has its own. */
    var round by mutableStateOf(Round()); private set
    /** The way over all computers. It outlives each of them, and ends with every change that is not its own. */
    val roundOverAll = RoundOverAll()
    /** What the agents of all computers said at the ends that the person has not seen, while its page stands. */
    val whatTheySaid = WhatTheySaid()
    /** My messages that came back from the open one. */
    private var cameBack by mutableStateOf<CameBack?>(null)
    /** And from the others. */
    val allBack: List<OneBack> get() = cameBack?.let { of -> of.all.map { OneBack(it, null, of) } }.orEmpty() + others.messages.flatMap { (id, of) -> of.all.map { OneBack(it, names[id].orEmpty(), of) } }
    /** The disk refuses, and a message that the person has removed is here again when the app ends now. */
    val isRemovalNotWritten: Boolean get() = cameBack?.isNotWritten == true || others.messages.values.any { it.isNotWritten }
    /** One that the person wanted to remove had left already. */
    val hadGone: Boolean get() = cameBack?.hadGone == true || others.messages.values.any { it.hadGone }
    fun hasReadThatOneHadGone() { cameBack?.hasReadThatItHadGone(); for (one in others.messages.values) one.hasReadThatItHadGone() }
    /** [back] is the row as the person had read it, and what stood there goes along: it can have left since. */
    fun removes(back: OneBack) { val isHeld = back.canBeStopped; works.launch { back.of.remove(back.one.message.id, isHeld) } }
    /** Why something does not work, asked for by the person. */
    var check by mutableStateOf<ConnectionCheck?>(null); private set
    /** What I allowed and denied from this phone at the open computer. */
    var answers by mutableStateOf<MyAnswers?>(null); private set
    /** The look at what happened, while its page is open: it asks from one place all the time, so it outlives a turn of the phone and her page over it. */
    private var visit: HappenedRoom? = null
    /** Whether this phone listens to the open computer while the app is closed. */
    var alerts by mutableStateOf<AlertSwitch?>(null); private set
    private val listening by lazy { Listening(app) }
    /** After it nobody listens with the key of an older pairing. */
    private var swept: Job? = null
    /** The open computer was paired anew, and its alerts, which were on, are not on again. It stands until the person has read it, also after a new start. */
    var alertsLost by mutableStateOf<Notice?>(null); private set
    fun knowsOfTheAlerts() {
        alertsLost = null
        val pairing = alerts?.pairing ?: return
        viewModelScope.launch(Dispatchers.IO) { listening.knowsLost(pairing) }
    }
    /** The folder of the last task. */
    var project by mutableStateOf<String?>(null); private set
    /** The page for a new agent. A start that is on its way outlives the page too. */
    var beginning by mutableStateOf<Beginning?>(null); private set
    /** By pairing, those whose start was on its way when another computer was opened. One start has one owner: whoever comes back meanwhile finds the same page. */
    private val beginnings = mutableMapOf<String, Beginning>()
    private fun beginningOf(paired: PairedComputer, line: Computer): Beginning = beginnings.remove(paired.key)?.takeIf { it.phase == Beginning.Phase.Sending } ?: Beginning(
        // The line of then is closed, so one that comes back asks over that of now.
        ComputerWays { call -> (this.line?.takeIf { computer?.key == paired.key } ?: line).ask(call) }, Beginnings(computers.starts(paired.id)) { Moment.now(getApplication()) },
    )
    /** The folder of the last start, which is not that of the last task. */
    var beganIn by mutableStateOf<String?>(null); private set
    val works: CoroutineScope get() = viewModelScope
    /** The computers to which the open one can bring this phone, by the names of its owner. */
    var further by mutableStateOf(emptyList<String>()); private set
    /** The page on which it does so. [name]: where to. */
    class Introduction(val name: String, val room: IntroductionRoom)
    var introduction by mutableStateOf<Introduction?>(null); private set

    private val habits by lazy { TerminalStore(app) }
    /** The live terminals of the computer, or of the sample. */
    val terminals by lazy {
        Terminals(habits, clicked = { isEnter -> joy.sounds.touch(if (isEnter) Tone.InSet.ENTER else Tone.InSet.KEY) }, turned = { joy.sounds.touch() }) { agent, scope, isShell ->
            sample?.terminal(agent, scope) ?: checkNotNull(line).let { of -> LiveTerminal(scope, SystemClock::elapsedRealtime, isShell, reads = { if (isMetered(app)) null else (ComputerWays(of::ask).lines(agent) as? LinesRead.There)?.lines }) { asShell -> of.terminal(Call.terminal(agent, asShell)) } }
        }
    }

    /** Below everything that it touches: the stores can answer while this model is still being made. */
    init {
        others.told = { pairing, glance, sessions, beganMs ->
            val its = paired.firstOrNull { it.key == pairing }?.takeIf { whatTheySaid.all.isNotEmpty() }
            if (its != null) when {
                sessions != null -> whatTheySaid.hears(pairing, sessions, computers.ends(its.id), beganMs)
                glance == Glance.Silent -> whatTheySaid.isSilent(pairing, beganMs)
                else -> whatTheySaid.isUnclear(pairing, beganMs)
            }
        }
        others.counted = { pairing, sessions -> if (sessions != null) outside.read(pairing, sessions) else outside.silent(pairing) }
        viewModelScope.launch {
            val kept = SettingsStore(getApplication())
            var isSwept = true
            val (chosen, all) = withContext(Dispatchers.IO) {
                computers.moveOld(getApplication<Application>().getSharedPreferences("tasks", Context.MODE_PRIVATE))
                isSwept = computers.sweep()
                SampleVisit.place(getApplication()).deleteRecursively()
                listening.sweep(isStart = true)
                readLanguage()
                sentences.read()
                // Read here once: the main thread finds it in the memory.
                SoundStore(getApplication()).choice
                habits.letters
                // Whatever ended between the numbers and the door: here both say the same again.
                kept.chosen.also { outside.door(it.hasDoor) } to found().onEach { computers.memory(it.id).run { prune(); SeveralMemory(this).prune() } }
            }
            choices = Choices(chosen) { next -> if (next.hasDoor) outside.door(true); kept.chosen = next; if (!next.hasDoor) outside.door(false) }
            if (!isSwept) failure = Notice(R.string.unsent_messages_stay)
            knows(all)
            belongsTo(computers.open(all))
            gate = AppGate(needsDoor)
            joy = Joy(getApplication(), { isSeen() }) { choices.chosen.dances }
            isKnown = true
            viewModelScope.launch { snapshotFlow { gate.isOpen }.collect { seesWhoWaits() } }
            waitsForAPlace()
            looksAgain()
        }
    }

    /** One that could not be read at the start is no computer that is gone. It comes to the others as soon as it can be read, and the open one stays open. */
    private suspend fun looksAgain() {
        for (wait in LOOKS_AGAIN_MS) {
            val before = paired
            val found = withContext(Dispatchers.IO) { computers.look() }
            // Meanwhile the person may have paired or unpaired one: that was looked up later than this.
            if (paired === before && found.all.map { it.key } != before.map { it.key }) { knows(found.all); belongsTo(found.all.firstOrNull { it.key == computer?.key } ?: computers.open(found.all)) }
            if (found.isWhole) return
            delay(wait)
        }
    }

    /** Waits for a pairing that cannot be read yet: a phone with one must not look like a phone without. Beside others that can be read, not for long. */
    private suspend fun found(): List<PairedComputer> {
        var besideOthers = 0
        var seconds = 0
        while (true) {
            val found = computers.look()
            if (found.isWhole || found.all.isNotEmpty() && ++besideOthers > 3) return found.all
            if (found.all.isNotEmpty()) { delay(BESIDE_OTHERS_MS); continue }
            unread = if (seconds == 0) null else if (seconds < STAYS_AFTER) Unread.A_MOMENT else Unread.STAYS
            // A press looks at once, and the page begins anew: so it is seen that something was done.
            seconds = if (withTimeoutOrNull(READ_AGAIN_MS) { wishes.receive() } == null) seconds + 1 else 1
        }
    }

    private fun knows(all: List<PairedComputer>) {
        paired = all
        whatTheySaid.are(all.map { it.key }.toSet())
        Wish.offer(getApplication(), all.isNotEmpty())
        names = computers.names(all)
        outside.pairingsChanged()
        // Whoever was paired anew has another key now, and the one that listened before goes with the old pairing.
        swept = viewModelScope.launch { listens(withContext(Dispatchers.IO) { listening.sweep(); listening.isAny }) }
    }

    /** The service looks at what is written down, or ends. */
    private fun listens(isAny: Boolean) { Listening.wake(getApplication(), isAny) }

    private var isResumed = false
    fun isInFront(isIt: Boolean) {
        isResumed = isIt
        seesWhoWaits()
        // What is said next to them would find no key: it signs only while the app is in front.
        if (!isIt) several?.leavesTheFront()
        // Here and not later: behind the door that closes next, nothing is marked.
        if (!isIt) marksWhatWasRead()
        if (!isIt) outside.leaves()
        // Android ends the listening of an app that its settings restrict, and begins it by itself never again. One that goes on is not disturbed.
        // It never ends here: the switch may be writing down its "on" in this moment.
        else if (isKnown) viewModelScope.launch { if (withContext(Dispatchers.IO) { listening.isAny }) listens(true) }
    }

    /** The hive says itself who waits, so an alert that stands there is over. A closed door says nothing: whoever turns away there has seen nobody. */
    private fun seesWhoWaits() {
        val isIt = isResumed && isKnown && gate.isOpen
        Listening.isAppInFront = isIt
        if (isIt) Notices(getApplication()).clear()
    }

    /**
     * The only place where the open computer changes. What was read from another one goes with it: its agents never stand under a new
     * name. What was written to them stays with their computer. [isNew]: it was paired in this moment.
     */
    private fun belongsTo(paired: PairedComputer?, isNew: Boolean = false) {
        val isAnother = paired?.key != computer?.key
        // The book of the one that comes is read below, once.
        if (isAnother) marksWhatWasRead()
        if (paired != null) leaveSample()
        // A copy of a file from an agent goes with its computer. At the start it is what a sudden end has left.
        if (isAnother || !isKnown) GivenFolder(getApplication<Application>()).clear()
        if (isAnother) {
            for ((agent, its) in talks) reading.sessions.nameOf(agent).ifEmpty { null }?.let { its.name = it }
            reading = HiveReading(seen = paired?.let { computers.ends(it.id) } ?: SeenEnds())
            story = HiveStory()
            call = null
            settling?.cancel()
            rooms.values.forEach { it.shelf.leave(); it.scope.cancel() }
            rooms.clear()
            // One that is taken off or paired anew has none of the old pairing.
            computer?.takeIf { left -> paired != null && this.paired.any { it.key == left.key } }?.let { left -> staying[left.key] = talks.filterValues { it.talk.staysBehind() } }
            talks.clear()
            // Nobody looks at that page now, so nobody is led to whoever begins.
            computer?.let { left -> beginning?.takeIf { it.phase == Beginning.Phase.Sending }?.let { it.leave(); beginnings[left.key] = it } }
            line?.close()
            line = paired?.let { Computer(it, keys, computers.store(it.id)) }
            project = paired?.let { computers.last(Computers.Folder.TASK, it.id) }
            beganIn = paired?.let { computers.last(Computers.Folder.AGENT, it.id) }
            visit = null
            answers = paired?.let { MyAnswers(computers.memory(it.id)) }
            tasks?.scope?.cancel()
            tasks = line?.let { line ->
                val ways = ComputerWays(line::ask)
                TaskRoom(ways, ways, PhonePress, scope = untilAnother(), memory = computers.memory(checkNotNull(paired).id)) { gate.isOpen }
            }
            round = Round()
            // Only its own step has named the computer that comes now.
            if ((roundOverAll.place as? RoundOverAll.Place.Before)?.computer != paired?.id) roundOverAll.stop()
            several?.ends()
            several = line?.let { line ->
                val notes = computers.memory(checkNotNull(paired))
                val ways = ComputerWays(line::ask)
                val memory = SeveralMemory(notes)
                SeveralPlace(SeveralRoom(ways, memory, start = { Moment.now(getApplication()).start }), memory, ways, untilAnother()) { TalkRoom.isInDoubt(it, notes) }
            }
            brake?.ends()
            brake = line?.let { line ->
                val ways = ComputerWays(line::ask)
                val look: suspend () -> List<Session>? = { try { line.agents() } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
                BrakePlace(BrakeRoom(ways, ways, ways, look, BrakeMemory(computers.memory(checkNotNull(paired))), ::holdsBack, tellsSeveral = { several?.room?.wasTakenBack(it) == true }, hiddenWords = { several?.room?.hiddenWords(it) }, hasHidden = { several?.room?.letsGoOfHidden(it) }, allHidden = { several?.room?.allHidden().orEmpty() }, inTalks = { cameBack?.inTalks() }, onTheDisk = { cameBack?.onTheDisk().orEmpty() }, wantsSeveral = { several?.room?.wantsBack(it) }, wantsBack = { cameBack?.wantsBack(it) }), tasks, untilAnother()) { nameBesideOthers(paired) }
            }
            cameBack = line?.let { of -> CameBack(ComputerWays(of::ask), computers.memory(checkNotNull(paired)), { rooms.values.map { it.talk } }, calls = { agent -> reading.sessions.nameOf(agent).ifEmpty { null } }) { reading.takeIf { it.link == HiveReading.Link.LIVE }?.let { CameBack.running(it.sessions) } } }
            board = line?.let { BoardRoom(ComputerWays(it::ask)) { gate.isOpen } }
            beginning = line?.let { beginningOf(checkNotNull(paired), it) }
            further = emptyList()
            leaveIntroduction()
            alertsLost = null
            alerts = line?.let { line -> AlertSwitch(checkNotNull(paired).key, listening, viewModelScope, line::load) { isAny -> if (alerts?.isOn == true) alertsLost = null; listens(isAny) }.also { it.look() } }
            check = line?.let { line -> ConnectionCheck(viewModelScope) { try { line.check() } catch (e: NoSignature) { unsigned(e); null } } }
            // Before anybody else reads their notes: a second talk over one note would say the same words once more.
            line?.let { line -> for ((agent, its) in staying.remove(checkNotNull(paired).key).orEmpty()) { its.line = line; its.talk.isOpenedAgain(); rooms[agent] = roomOf(its, line) } }
        }
        computer = paired
        if (paired == null && isKnown) placed()
        others.are(this.paired.filter { it.id != paired?.id })
        alerts?.let { goOn(it, isNew) }
    }

    /** What this phone would still send by itself. It lies in the field again where her page is open, and else in the Inbox. A message to several says who has not got it. A task that is out right now is the answer. */
    private fun holdsBack(): TaskOnItsWay? {
        several?.room?.leave()
        for (room in rooms.values) room.talk.holdsBack()
        return tasks?.holdsBack()
    }

    /** What the computer is called that opens as soon as all are stopped on this one. */
    var opensNext by mutableStateOf<String?>(null); private set
    /** How often the person has said where they want to be. The last word counts. */
    private var places = 0
    fun staysHere() { places += 1; opensNext = null }

    /** Another computer is another hive. A pairing that runs is not left for it. */
    fun goTo(id: String) {
        if (pairing != null) return
        // The walk of an alert asks the others for a while yet, and would carry the person away again.
        walk?.cancel()
        roundOverAll.stop()
        closesWhatTheySaid()
        if (id == computer?.id) return staysHere()
        viewModelScope.launch { goes(id) }
    }

    /** The round goes on to another computer, by a tap. What is on its way here is asked for in the step of the change: until then the card that stands here takes an answer. */
    fun goesRound(to: String, mine: () -> Round.Mine = { Round.Mine() }) {
        if (pairing != null) return
        walk?.cancel()
        closesWhatTheySaid()
        viewModelScope.launch {
            goes(to) {
                val there = elsewhere().map { (one, who) -> one.id to who }
                // What came from outside meanwhile has its place in this hive.
                shared == null && ofTheIcon == null && roundOverAll.holds(onItsWay()) == null && if (roundOverAll.place is RoundOverAll.Place.Before) roundOverAll.pass(to, reading, there) else roundOverAll.leave(to, round, reading, there, mine())
            }
            // It began at another computer, and there is nothing to go to any more.
            if (roundOverAll.place is RoundOverAll.Place.On && round.here == null) roundOverAll.stop()
        }
    }

    /** All rooms go with their computer. False: in one of them words or files stand that the disk does not have. */
    fun keepsWhatIsWritten(): Boolean = rooms.values.map { it.talk }.onEach { it.save() }.all { it.isWritten || !it.hasWords }

    /** What would be broken off with this computer's line. */
    fun onItsWay(): Set<RoundOverAll.OnItsWay> = buildSet {
        for ((agent, room) in rooms) if (room.answering.phase is Answering.Phase.Sending) add(RoundOverAll.OnItsWay(RoundOverAll.Held.ANSWER, agent to room.answering.question?.hash))
        if (rooms.values.any { room -> room.talk.files.any { it.state == FileBasket.Attachment.State.Coming || it.state == FileBasket.Attachment.State.Going } }) add(RoundOverAll.OnItsWay(RoundOverAll.Held.FILES))
        several?.room?.takeIf { it.isSending }?.let { add(RoundOverAll.OnItsWay(RoundOverAll.Held.OTHERS, it)) }
        brake?.room?.takeIf { it.isAsking }?.let { add(RoundOverAll.OnItsWay(RoundOverAll.Held.OTHERS, it)) }
    }

    /** All are being stopped here, and then this computer is taken off. */
    var isTakenOffNext by mutableStateOf(false); private set

    /** For whatever ends the line of the open computer. [says]: only where there is something to wait for. False: there was nothing. */
    private suspend fun stopsFirst(says: () -> Unit): Boolean {
        val brake = brake?.takeIf { it.room.isAsking } ?: return false
        says()
        brake.letsGo()
        return true
    }

    /** The line goes with the computer, and with it each stop that has not gone out. So whoever has stopped all gets that first. */
    private suspend fun goes(id: String, /** Asked in the step in which the computer changes. */ leaves: () -> Boolean = { true }) {
        staysHere()
        val mine = places
        try { stopsFirst { opensNext = names[id] } } finally { if (mine == places) opensNext = null }
        if (mine != places) return
        // Read anew: meanwhile a computer may have said where else it can be reached.
        val all = withContext(Dispatchers.IO) { computers.all() }
        val next = all.firstOrNull { it.id == id }
        if (next == null || pairing != null || mine != places || !leaves()) return
        computers.choose(id)
        notice = null
        knows(all)
        belongsTo(next)
    }

    /** A touch that nobody has followed yet: it waits behind the door. */
    var touch by mutableStateOf<Touch?>(null); private set
    /** Where the last one leads. The hive goes there and says so ([arrived]). */
    var led by mutableStateOf<Led?>(null); private set
    /** An alert was touched and nobody waits any more, on any computer. */
    var isAlertOver by mutableStateOf(false); private set
    private var walk: Job? = null
    /** A touch is followed now. */
    val isUnderWay: Boolean get() = walk?.isActive == true
    fun touches(next: Touch) { touch = next; isAlertOver = false }
    fun arrived(there: Led) { if (led === there) led = null }
    fun knowsThatItIsOver() { isAlertOver = false }

    /**
     * The one way for every touch from outside. Where alerts have ended it leads to their page, first on the open computer. Else to the computer that was heard, or else to the open one, and to another one only when
     * nobody waits there. An alert leads to her where one agent alone waits, and else to the hive; the home screen leads to the hive, which calls for her. What was read before the touch counts for nothing.
     */
    fun follow(touch: Touch) {
        if (this.touch !== touch) return
        this.touch = null
        // A pairing that runs is not left for it.
        if (pairing != null || computer == null) return
        opened = null
        pairsAnother = false
        walk?.cancel()
        roundOverAll.stop()
        closesWhatTheySaid()
        staysHere()
        walk = viewModelScope.launch {
            if (touch.from == Touch.From.ENDED) return@launch leadsToTheAlerts()
            val heard = Listening.waiting
            val seen = mutableSetOf<String>()
            var isCertain = true
            var next = computer?.takeIf { it.key in heard } ?: heard.firstNotNullOfOrNull { key -> paired.firstOrNull { it.key == key } } ?: computer
            while (next != null) {
                val here = next
                seen += here.id
                if (here.key != computer?.key) goes(here.id)
                if (computer?.key != here.key) return@launch
                val now = readsNow(here)
                // The person has gone somewhere else meanwhile.
                if (computer?.key != here.key) return@launch
                val waiting = now?.let { HiveCall.waiting(it.sessions) }.orEmpty()
                if (waiting.isNotEmpty()) { led = waiting.singleOrNull()?.takeIf { touch.from == Touch.From.ALERT }?.let { (session, pane) -> Led(here.key, session.id, pane.id) } ?: Led(here.key); return@launch }
                isCertain = isCertain && now != null && HiveCall.isWhole(now.sessions)
                // The hive is the place, whatever the others say; a silent one can take its time.
                led = Led(here.key)
                lookAtOthers()
                if (computer?.key != here.key) return@launch
                val glances = others.glances
                next = paired.firstOrNull { it.id !in seen && glances[it.id].let { one -> one is Glance.Answers && one.waiting > 0 } }
                if (next == null) isAlertOver = touch.from == Touch.From.ALERT && isCertain && paired.all { it.id in seen || glances[it.id].let { one -> one is Glance.Answers && one.waiting == 0 && one.isWhole } }
            }
        }
    }

    /** Switched on again meanwhile: then there is nothing to show, and the app stays where it is. */
    private suspend fun leadsToTheAlerts() {
        val ended = withContext(Dispatchers.IO) { listening.ended() }
        val there = computer?.takeIf { it.key in ended } ?: paired.firstOrNull { it.key in ended } ?: return
        if (there.key != computer?.key) goes(there.id)
        if (computer?.key == there.key) led = Led(there.key, toAlerts = true)
    }

    /** A reading that begins from now on. Null: the computer does not answer in a while, and the hive says that by itself. */
    private suspend fun readsNow(here: PairedComputer): HiveReading? {
        val since = SystemClock.elapsedRealtime()
        return withTimeoutOrNull(TOUCH_MS) {
            while (computer?.key == here.key && reading.link != HiveReading.Link.OFF) {
                refresh()
                reading.takeIf { computer?.key == here.key && it.link == HiveReading.Link.LIVE && (it.beganMs ?: 0) >= since }?.let { return@withTimeoutOrNull it }
                delay(500)
            }
            null
        }
    }

    fun rename(id: String, to: String) { computers.rename(id, to); names = computers.names(paired) }

    suspend fun looksForWhatCameBack() { cameBack?.look() }

    suspend fun lookAtOthers(only: String? = null) = others.look(paired.filter { it.id != computer?.id }, only)

    /** Who waits on the others, in the order of the list. [sinceMs]: see [OtherComputers.there]. */
    fun elsewhere(sinceMs: Long? = null): List<Pair<PairedComputer, There>> =
        paired.filter { it.id != computer?.id }.map { it to if (sinceMs == null) others.there(it.id) else others.there(it.id, sinceMs) }

    suspend fun lookFurther() {
        val of = line ?: return
        val names = ComputerWays(of::ask).machines()
        if (line === of) further = names
    }

    /** Opens the page alone: nothing is asked before the person says so there. */
    fun introduce(name: String, owner: Owner) {
        val of = line ?: return
        introduce(name, owner, of::ask)
    }

    internal fun introduce(name: String, owner: Owner, ask: suspend (Call) -> Reply) {
        val from = computer ?: return
        // It is being taken off, and that can wait for the stop of all: it brings the phone nowhere any more.
        if (from.key in asked) return
        introduction = Introduction(name, IntroductionRoom(from.id, handsFor(owner), ask))
    }

    internal fun handsFor(owner: Owner) = object : IntroductionRoom.Hands {
        override suspend fun owner() = when {
            phone?.hasScreenLock != true -> IntroductionRoom.Owner.HAS_NO_LOCK
            suspendCancellableCoroutine { next -> owner.askFor(R.string.to_add_a_computer) { if (next.isActive) next.resume(it) } } -> IntroductionRoom.Owner.IS_THERE
            else -> IntroductionRoom.Owner.IS_NOT
        }
        override fun arrival(offer: Offer) = this@AppModel.arrival(offer)
        /** The code is confirmed already and lasts ninety seconds: nobody is asked anywhere, and a long wait for a network helps nobody. */
        override suspend fun pair(offer: Offer): PairedComputer {
            val new = Pairer(keys, computers, patience = 30.seconds, network = 12.seconds).pair(offer, name()) {}
            // It stands in the list. The person goes there by their own hand.
            computer?.let { computers.choose(it.id) }
            val all = withContext(Dispatchers.IO) { computers.all() }
            knows(all)
            // The one that brought it may have been taken off meanwhile, and it was the only one.
            if (computer == null) belongsTo(computers.open(all)) else others.are(all.filter { it.id != computer?.id })
            return new
        }
    }
    /** The wish ends with its page. Without that the phone would still be brought to another computer by one that is not open any more. */
    fun leaveIntroduction() { introduction?.room?.close(); introduction = null }

    /** What a pairing code would do to the computers that are here. */
    fun arrival(offer: Offer) = Computers.arrival(offer, paired, names)
    /** In the [language] on the glass. In another one the visit begins anew, as on the iPhone. */
    fun startSample(language: String) {
        if (computer != null || pairing != null) return
        dismiss()
        leaveSample()
        val script = SampleScript.read(getApplication<Application>().assets.open(SampleScript.FILE).use { it.reader().readText() })
        sample = SampleVisit(script, language, SampleVisit.place(getApplication()), viewModelScope, { gate.isOpen }, heads) { before, now -> if (gate.isOpen && joy.hasOpened) joy.dance.hears(before, now) }
    }
    fun leaveSample() {
        val visit = sample ?: return
        sample = null
        visit.leave()
        // One of its files may lie there to be shared.
        GivenFolder(getApplication<Application>()).clear()
    }
    override fun onCleared() = leaveSample()
    fun pairAnother() { failure = null; pairsAnother = true }

    /** For work that ends when the computer is another one, and not with a page. */
    private fun untilAnother() = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext.job))

    private val heads by lazy { getApplication<Application>().headsOfTheWords() }

    /** What the app knows about this agent of the computer. The same one until the computer is another one. */
    fun room(agent: AgentId): HerRoom = rooms.getOrPut(agent) {
        val of = checkNotNull(line)
        val its = TalkByLine(of)
        val ways = ComputerWays({ its.line.load(it) }) { its.line.ask(it) }
        its.talk = TalkRoom(agent, ways, computers.memory(checkNotNull(computer)), fileWay = ways, press = PhonePress, start = { Moment.now(getApplication()).start.takeIf { it >= 0 } }, heads = heads)
        roomOf(its, of)
    }
    private fun roomOf(its: TalkByLine, of: Computer): HerRoom {
        val agent = its.talk.agent
        talks[agent] = its
        return HerRoom(its.talk, ComputerWays(of::load, of::ask), untilAnother(), answers?.of(agent) { reading.sessions.nameOf(agent) }) { gate.isOpen }
    }

    /** The page of what happened opens, or is there again after her page. */
    fun visit(): HappenedRoom = visit ?: checkNotNull(computer).id.let { id ->
        HappenedRoom(ComputerWays(checkNotNull(line)::ask), computers.mark(id), { computers.mark(id, it) }) { gate.isOpen }.also { visit = it }
    }
    /** The person has seen what stood there. A page of a computer that is not open any more says nothing. */
    fun looked(room: HappenedRoom) { if (room === visit) room.hasBeenSeen() }
    /** The next visit begins behind this one. */
    fun leaves(room: HappenedRoom) { looked(room); if (room === visit) visit = null }
    fun leavesTheVisit() { visit?.let(::leaves) }

    /** The person has seen that they are done: by the page of one, or by a word in the list. A page of another computer, or one that nobody could see, says nothing. */
    fun hasSeen(panes: List<Pane>, on: PairedComputer) = marks(on) { it.with(panes, reading.sessions) }
    /** The person has taken that word back. */
    fun hasNotSeen(panes: List<Pane>, on: PairedComputer) = marks(on) { it.without(panes) }

    /** Its page opens: the open computer first, then the others in the order of the list. */
    fun opensWhatTheySaid() = whatTheySaid.begin((listOfNotNull(computer) + paired.filter { it.id != computer?.id }).map { it.key })
    /** The way back of that page, and each way to somewhere else. What was read there is written first. */
    fun closesWhatTheySaid() { marksWhatWasRead(); whatTheySaid.stop() }
    /**
     * A tap on that page, which stays beneath: to her on her own computer ([end]), or to whoever waits there. Who is not there any more is said on
     * the page itself, and nobody else's page opens.
     */
    fun leadsFromWhatTheySaid(key: String, end: WhatTheySaid.End?) {
        if (pairing != null || paired.none { it.key == key }) return
        walk?.cancel()
        roundOverAll.stop()
        staysHere()
        marksWhatWasRead()
        val way = WhatTheySaid.Way(key, end)
        whatTheySaid.goes(way)
        walk = viewModelScope.launch {
            try {
                val here = paired.firstOrNull { it.key == key } ?: return@launch
                fun her(sessions: List<Session>) = sessions.firstNotNullOfOrNull { session -> session.panes.firstOrNull { it.reach?.agent != null && it.reach.agent == end?.agent }?.let { session to it } }
                val isOpen = computer?.key == key
                if (!isOpen) goes(here.id)
                if (computer?.key != key) return@launch
                // Whoever stands in the reading of now is there. That somebody is gone needs one that begins now.
                val now = reading.takeIf { isOpen && it.link == HiveReading.Link.LIVE && (end == null || her(it.sessions) != null) } ?: readsNow(here)
                // The person has gone somewhere else meanwhile.
                if (computer?.key != key || whatTheySaid.all.isEmpty()) return@launch
                val waiting = now?.let { HiveCall.waiting(it.sessions) }.orEmpty()
                val to = if (end == null) waiting.singleOrNull() else now?.let { her(it.sessions) }
                if (end != null && now != null && to == null && HiveCall.isWhole(now.sessions)) whatTheySaid.isGone(key, end)
                led = when {
                    to != null -> Led(key, to.first.id, to.second.id, isFromSaid = true)
                    // Several wait: their hive is the place.
                    waiting.isNotEmpty() && end == null -> Led(key)
                    else -> Led(key, isFromSaid = true)
                }
            } finally { whatTheySaid.hasGone(way) }
        }
    }
    /** As long as its page stands in front: every computer is asked who has finished, and then for their words, one behind the other on each. */
    suspend fun readsWhatTheySaid(): Unit = coroutineScope {
        whatTheySaid.asksAgain()
        // One that was on its way when the page opened says nothing here, so it is asked for once more. Each by itself: a silent one holds up nobody.
        for (pairing in whatTheySaid.all.map { it.pairing }) launch {
            while (whatTheySaid.all.any { it.pairing == pairing && it.told == WhatTheySaid.Told.NOTHING_YET }) { if (pairing != computer?.key) lookAtOthers(pairing); delay(ASKS_AGAIN_MS) }
        }
        for (pairing in whatTheySaid.all.map { it.pairing }) launch {
            while (true) {
                val end = snapshotFlow { whatTheySaid.wanted(pairing).firstOrNull() }.filterNotNull().first()
                val read = if (computer?.key == pairing) line?.let { ComputerWays(it::ask).latest(end.agent) } else others.talk(pairing, end.agent)
                if (read != null) whatTheySaid.reads(pairing, end, read) else delay(ASKS_AGAIN_MS)
            }
        }
    }
    /** The app is not in front any more, and nothing of a computer that is not open stays. */
    fun forgetsTheOthers() { others.forgets(); whatTheySaid.leavesTheFront(paired.filter { it.key != computer?.key }.map { it.key }.toSet()) }
    /** What was read there is no news any more on its own computer. The page has no book: it says who was read, and each book is read, changed and written here in one step. */
    fun marksWhatWasRead() {
        if (!isKnown || !gate.isOpen || !joy.hasOpened) return
        for (read in whatTheySaid.takesRead()) {
            // Paired anew it is another computer, and one that was taken off has no book.
            val on = paired.firstOrNull { it.key == read.pairing } ?: continue
            if (on.key == computer?.key) marks(on) { it.with(read.ends, SeenEnds.among(reading.sessions)) }
            else computers.ends(on.id, computers.ends(on.id).with(read.ends, read.there))
        }
    }

    private fun marks(on: PairedComputer, change: (SeenEnds) -> SeenEnds) {
        if (computer?.key != on.key || !gate.isOpen || !joy.hasOpened) return
        val seen = change(reading.seen)
        if (seen == reading.seen) return
        reading = reading.copy(seen = seen)
        computers.ends(on.id, seen)
    }

    /** The app comes to the front. */
    fun comesBack() {
        answers?.dropOld()
        viewModelScope.launch(Dispatchers.IO) {
            GivenFolder(getApplication<Application>()).clearOld()
            // Also at those that nobody opens: seven days are seven days there too.
            for (one in computers.all()) MyAnswers.dropOld(computers.memory(one.id))
        }
    }

    /** From Android 13 on the phone's own settings can change it too. */
    fun readLanguage() { language = languages.language; ownLanguage = languages.own }
    fun choose(next: AppLanguage) { languages.language = next; language = next; ownLanguage = languages.own; NewLanguage.reaches(getApplication()) }

    /** The answer to the offer. Anybody may put the door there; only the owner takes it away. */
    fun wantsDoor(isYes: Boolean, owner: Owner) {
        offersDoor = false
        SettingsStore(getApplication()).wasOffered = true
        if (isYes) choices.door(true, owner)
    }

    fun choseProject(id: String?) { project = id; computer?.let { computers.last(Computers.Folder.TASK, it.id, id) } }
    fun beganIn(id: String?) { beganIn = id; computer?.let { computers.last(Computers.Folder.AGENT, it.id, id) } }

    /** An answer that did not leave the phone. */
    fun unsigned(e: NoSignature) { notice = sentence(e) }

    /** A newer share takes the place of one that still waits. Behind the door it waits as well. */
    fun hands(shared: Shared) { leavesThePageBetween(); this.shared = shared; ofTheIcon = null; if (isKnown) waitsForAPlace() }
    fun wants(wish: Wish) { leavesThePageBetween(); ofTheIcon = wish; if (isKnown) waitsForAPlace() }
    /** Only the hive has a place for what comes from outside, and it does not stand there between two computers. */
    private fun leavesThePageBetween() { if (roundOverAll.place is RoundOverAll.Place.Before) roundOverAll.stop() }
    /** It has its place, or the person does not want it. */
    fun placed() { shared = null; ofTheIcon = null }

    /** Without a computer there is no place. While the person pairs one it waits; else they are told, and nothing is kept for another day. */
    private fun waitsForAPlace() {
        if (computer != null || pairing != null || opened != null || pairsAnother) return
        // It is said on the first page, and the sample would lie over that.
        if (shared != null) { leaveSample(); notice = Notice(R.string.pair_first_then_share) }
        placed()
    }

    /** A newer code ends an attempt that still runs; that one neither writes nor says anything afterwards. */
    fun open(link: String) { stop(); opened = link; notice = null; failure = null }
    fun dismiss() { opened = null; notice = null; failure = null; pairsAnother = false; if (computer == null) placed() }

    /** What the person gave here in the app: when it is no code, the page stays and says why. */
    fun read(text: String) = try { Offer.read(text); open(text) } catch (e: Offer.Invalid) { failure = sentence(e) }

    fun pair(link: String) {
        val before = job
        before?.cancel()
        notice = null
        failure = null
        pairing = Pairing()
        job = viewModelScope.launch {
            var codeWasShown = false
            before?.join()
            // At the end of it another computer is open, and the line of this one goes.
            if (stopsFirst { pairing = Pairing(waitsForTheStop = true) }) pairing = Pairing()
            try {
                val paired = Pairer(keys, computers).pair(Offer.read(link), name(), { pairing = Pairing(waitsForNetwork = true) }) { codeWasShown = true; pairing = Pairing(it) }
                opened = null
                pairsAnother = false
                knows(withContext(Dispatchers.IO) { computers.all() })
                belongsTo(paired, isNew = true)
                // Without a screen lock the door would open for everybody: that is no offer, and the next pairing may still bring it.
                offersDoor = phone?.hasScreenLock == true && !choices.chosen.hasDoor && !SettingsStore(getApplication()).wasOffered
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // The computer says yes once, and that answer can be lost: a failure here does not say that it forgot this phone.
                // A code counts once.
                val isUsedUp = codeWasShown || e is NotPaired
                if (isUsedUp) opened = null
                // Nothing was paired yet, so nothing of it is lost.
                val said = if (e is NoSignature && e.why == NoSignature.Why.LOST) Notice(R.string.pairing_failed, e.why.name.lowercase()) else sentence(e)
                failure = said?.copy(mayBeListed = codeWasShown, staysPaired = isUsedUp && computer != null)
            }
            pairing = null
        }
    }

    /**
     * The computer was paired anew and its alerts were on: they stay on, without a touch. The old half ends before the new one begins, so
     * nobody hears twice. Later than in that moment nothing goes by itself: then it is said that they are off.
     */
    private fun goOn(its: AlertSwitch, isNew: Boolean) = viewModelScope.launch {
        swept?.join()
        if (!withContext(Dispatchers.IO) { listening.isLost(its.pairing) } || its !== alerts) return@launch
        // An alert that nobody can see is none.
        if (!getApplication<Application>().getSystemService(NotificationManager::class.java).areNotificationsEnabled()) return@launch its.cannot(HeldUp.NOT_ALLOWED.word)
        if (isNew) its.turn(true)?.join()
        // Over the hive the reason alone would not say that it is about the alerts. It stands on their page.
        if (!its.isOn && its === alerts) alertsLost = Notice(R.string.alerts_not_switched, about = nameBesideOthers(computer))
    }

    /** Takes the pairing off this phone. The computer hears only that nobody listens here any more: its owner cuts the phone off there, and reads how. */
    fun unpair(leaving: PairedComputer? = computer) {
        // The computer may take a moment to hear of it. A second yes meanwhile is the same one.
        if (leaving == null || !asked.add(leaving.key)) return
        val hadOthers = paired.size > 1
        val name = nameBesideOthers(leaving)
        stop()
        viewModelScope.launch {
            // Before anything else: from now on nobody is trusted because this one says so.
            if (computer?.key == leaving.key) {
                leaveIntroduction()
                // Its key goes too, and without it no stop can be signed.
                try { stopsFirst { isTakenOffNext = true } } finally { isTakenOffNext = false }
            }
            val isTold = hearsNobody(leaving)
            // The notes go with the pairing, so they are looked at before.
            val mayStillGo = withContext(Dispatchers.IO) { left(leaving) }.let { it.mayStillGo || !it.isWhole }
            if (!isGone(leaving)) { alerts?.look(); asked -= leaving.key; failure = Notice(R.string.could_not_unpair, staysPaired = true, about = nameBesideOthers(leaving)); return@launch }
            if (!isTold) {
                // Where another computer opens, its next reading would take a notice away.
                val word = Notice(R.string.computer_may_list_it, about = name, endsThere = true, mayStillGo = mayStillGo, isStoppedThere = mayStillGo)
                if (!hadOthers) notice = word else if (failure == null) failure = word
                return@launch
            }
            // The page has said it before the yes. Without another computer it is said once more, where the pairing begins. A reading may have found the key gone before this line: the person still hears what they asked for.
            if (!hadOthers && computer == null) notice = Notice(R.string.cut_off_there_too, mayStillGo = mayStillGo, isStoppedThere = mayStillGo)
        }
    }

    /** The keys of the pairings that the person wants off. A reading that finds one gone says nothing about it. */
    private val asked = mutableSetOf<String>()

    /**
     * Else its list would say that this phone listens until somebody cuts it off there. Once, with the key that goes next, and not for long:
     * the pairing goes also when the computer is out of reach. False: it may say so still.
     */
    private suspend fun hearsNobody(leaving: PairedComputer): Boolean {
        val (wasOn, isAny) = withContext(Dispatchers.IO) {
            val state = listening.state(leaving.key)
            // First here, as with the switch: without this half nobody listens, whatever the computer says.
            if (state == Listening.State.ON) listening.forget(leaving.key)
            (state == Listening.State.ON) to listening.isAny
        }
        if (!wasOn) return true
        listens(isAny)
        // The open one knows its way already.
        val own = line.takeIf { computer?.key == leaving.key }
        val way = own ?: Computer(leaving, keys, computers.store(leaving.id), isOpen = false)
        return try { withTimeoutOrNull(FAREWELL_MS) { tellsOff(way::load) } ?: false } finally { if (own == null) way.close() }
    }

    /** Takes it off, and shows another one if there is any. False: it stands there still. */
    private suspend fun isGone(leaving: PairedComputer, /** What was written to its agents could not be removed. */ stays: () -> Unit = { failure = Notice(R.string.unsent_messages_stay, staysPaired = computer != null) }): Boolean {
        // Before anything else: from now on nobody is trusted because this one says so.
        if (computer?.key == leaving.key) leaveIntroduction()
        val (all, isClear) = withContext(NonCancellable + Dispatchers.IO) {
            if (!computers.forget(leaving)) return@withContext null
            // The key only after the pairing: a pairing without its key would be of no use to anybody.
            runCatching { keys.forget(leaving.key) }
            // With the computer out of reach too: its half alone hears nothing.
            listening.forget(leaving.key)
            val isClear = computers.clear(leaving.id)
            computers.all() to isClear
        } ?: return false
        knows(all)
        // One that was opened or paired anew meanwhile keeps its place.
        if (computer?.key == leaving.key || computer == null) belongsTo(computers.open(all)) else others.are(all.filter { it.id != computer?.id })
        if (!isClear) stays()
        return true
    }

    /** Its name, where the person has to know which computer is meant: with two of them or more. */
    fun nameBesideOthers(one: PairedComputer?): String? = if (paired.size > 1) one?.let { names[it.id] } else null

    /** On which of the other computers this project is open too, each with its name on this phone. */
    fun alsoOn(project: ProjectWord?): List<Pair<String, SameProject>> = others.same(project).mapNotNull { one -> names[one.computer]?.let { it to one } }

    fun cancel() {
        if (pairing?.code != null) opened = null
        stop()
    }

    private fun stop() {
        if (pairing == null) return
        val before = job
        before?.cancel()
        pairing = null
        // Whoever stops it in the last moment may be paired already.
        viewModelScope.launch {
            before?.join()
            val all = withContext(Dispatchers.IO) { computers.all() }
            if (all.map { it.key } != paired.map { it.key }) { knows(all); belongsTo(computers.open(all), isNew = true) }
        }
    }

    /** What a reading brought, for the pages and for the hive. Behind the closed door and during the opening the hive says nothing. */
    internal fun hears(sessions: List<Session>, nowMs: Long, beganMs: Long? = null, inbox: Inbox? = null, agedMs: Long = 0) {
        reading = reading.read(sessions, nowMs, beganMs, inbox, agedMs)
        tells(story.read(sessions, nowMs))
        saysWhoHasFinished(beganMs)
    }

    /** The computer says that nothing is new: what the pages are drawn from stays as it is, and is of now. */
    internal fun hearsNothingNew(nowMs: Long, beganMs: Long? = null, agedMs: Long = 0) {
        reading = reading.again(nowMs, beganMs, agedMs)
        tells(story.again(reading.sessions, nowMs))
        saysWhoHasFinished(beganMs)
    }
    private fun saysWhoHasFinished(beganMs: Long?) { computer?.let { if (beganMs != null && whatTheySaid.all.isNotEmpty()) whatTheySaid.hears(it.key, reading.sessions, reading.seen, beganMs) } }

    private fun tells(next: HiveStory) {
        val before = story
        story = next
        computer?.let { outside.read(it.key, reading.sessions, story.tally) }
        calls()
        if (gate.isOpen && joy.hasOpened) joy.dance.hears(before, story)
    }

    /** Who calls now. What is held back behind an answer comes by itself, also when no other reading does. */
    private fun calls() {
        fun settles(agent: AgentId?): Long = agent?.let { rooms[it] }?.answering?.settlesForMs ?: 0L
        call = HiveCall.next(call, reading.sessions) { settles(it) > 0 }
        settling?.cancel()
        val left = HiveCall.waiting(reading.sessions).map { (_, pane) -> settles(pane.reach?.agent) }.filter { it > 0 }.minOrNull()
        settling = left?.let { viewModelScope.launch { delay(it); calls() } }
    }
    private var settling: Job? = null

    /**
     * Reads until the caller stops it: every three seconds, as the iPhone app does. One "unauthorized" is no proof: a computer that
     * is too busy to check a signature can say it too. After the second one in a row, signed anew after a pause, the phone is off the
     * list and shows nothing more. It goes on asking, but seldom, and throws nothing away: the key and the drafts go only when the person unpairs.
     */
    suspend fun follow(paired: PairedComputer): Unit = coroutineScope {
        val line = line ?: return@coroutineScope
        val watch = launch { line.watch(networks(getApplication())) }
        try { read(paired, line) } finally { watch.cancel() }
    }

    private suspend fun read(paired: PairedComputer, line: Computer) {
        var isDoubted = false
        // What the pages show.
        var shown: Computer.Look? = null
        while (computer?.key == paired.key) {
            val round = ++begun
            val beganMs = SystemClock.elapsedRealtime()
            try {
                val seen = line.look()
                // Meanwhile the phone may belong to another computer.
                if (computer?.key != paired.key) return
                if (seen.sessions === shown?.sessions && reading.isRead) hearsNothingNew(System.currentTimeMillis(), beganMs, seen.agedMs)
                else hears(seen.sessions, System.currentTimeMillis(), beganMs, seen.inbox, seen.agedMs)
                shown = seen
                notice = null
                isDoubted = false
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // Nobody looks, so nothing was asked: that says nothing about the computer.
                val isAway = e is NoSignature && e.why == NoSignature.Why.AWAY
                val isUnknown = e is Refused && e.refusal.kind == Refusal.Kind.UNAUTHORIZED
                // Whoever is off the list stays off it until the computer answers again.
                val isOff = isUnknown && isDoubted || reading.link == HiveReading.Link.OFF
                if (computer?.key == paired.key && !isAway) { reading = if (isOff) reading.off() else fault(e)?.let { reading.failed(it, isNamed = isUnknown || silence(e) != null) } ?: reading.lost(); story = if (isOff) HiveStory() else story.lostTheComputer(); if (isOff) { call = null; outside.off(paired.key) } else outside.silent(paired.key) }
                isDoubted = isUnknown
                if (computer?.key != paired.key) return
                if (!isAway) if (reading.link == HiveReading.Link.UNREACHABLE) whatTheySaid.isSilent(paired.key, beganMs) else whatTheySaid.isUnclear(paired.key, beganMs)
                notice = if (e is NoAnswer || isUnknown && isOff) null else if (isUnknown) Notice(R.string.phone_not_known_now) else silence(e)
                // Whoever leaves the app now hears it all the same: behind this nothing is left that could say it.
                if (e is NoSignature && e.why == NoSignature.Why.LOST) return withContext(NonCancellable) { losesTheKey(paired) }
            }
            ended.value = round
            // Nobody hurries a doubt: a computer that is too busy needs the pause.
            if (reading.link == HiveReading.Link.OFF) delay(OFF_MS) else if (isDoubted) delay(DOUBT_MS) else withTimeoutOrNull(3_000) { wish.receive() }
        }
    }

    /** What lies on this phone of the messages to its agents. */
    private fun left(paired: PairedComputer) = computers.memory(paired).let { it.lying() + SeveralMemory(it).lying() }

    /** The messages go with the pairing, so they are looked for before it goes. What became of them is said behind it. */
    private suspend fun losesTheKey(paired: PairedComputer) {
        val plain = notice
        val name = nameBesideOthers(paired)
        val had = withContext(Dispatchers.IO) { left(paired) }
        var stays = false
        if (!isGone(paired) { stays = true }) { stays = had != TalkMemory.Lying(); belongsTo(null) }
        val words = if (stays || had == TalkMemory.Lying(mayStillGo = had.mayStillGo)) R.string.key_lost else if (had.isOnlyHere) R.string.key_lost_with_messages else R.string.key_lost_perhaps_with_messages
        val lost = Notice(words, about = name, mayStillGo = had.mayStillGo || !had.isWhole, messagesStay = stays)
        if (name == null) { if (notice === plain) notice = lost; return }
        notice = null
        if (paired.key !in asked) failure = lost
    }

    /** The readings that have begun, and the last one that has ended. */
    private var begun = 0
    private val ended = MutableStateFlow(0)
    private val wish = Channel<Unit>(Channel.CONFLATED)

    /** The person pulled the hive down: the next reading comes now. Returns when it has ended, or when that takes too long. */
    suspend fun refresh() {
        val before = begun
        wish.trySend(Unit)
        withTimeoutOrNull(10_000) { ended.first { it > before } }
    }

    private fun name(): String = Settings.Global.getString(getApplication<Application>().contentResolver, Settings.Global.DEVICE_NAME)?.ifBlank { null } ?: Build.MODEL

    internal companion object {
        /** Long enough for a moment of too much work to pass. */
        const val DOUBT_MS = 5_000L
        /** Seldom: a list seldom changes back. Whoever comes to the app again is answered at once. */
        const val OFF_MS = 30_000L
        const val BESIDE_OTHERS_MS = 250L
        /** Between two looks for the page of what they said, until each has answered. */
        const val ASKS_AGAIN_MS = 500L
        /** The page says that it asks again each second. */
        const val READ_AGAIN_MS = 1_000L
        const val STAYS_AFTER = 5
        /** As long as the iPhone app looks for whoever an alert speaks of. */
        const val TOUCH_MS = 12_000L
        /** Whoever unpairs waits no longer than this for a computer that is out of reach. */
        const val FAREWELL_MS = 3_000L
        /** For about two minutes, and more and more seldom. */
        val LOOKS_AGAIN_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 64_000L)
    }
}
