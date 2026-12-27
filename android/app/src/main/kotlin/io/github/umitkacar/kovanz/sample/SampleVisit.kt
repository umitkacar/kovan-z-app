package io.github.umitkacar.kovanz.sample

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.umitkacar.kovanz.agents.Beginning
import io.github.umitkacar.kovanz.answers.MyAnswers
import io.github.umitkacar.kovanz.answers.nameOf
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.happened.HappenedRoom
import io.github.umitkacar.kovanz.hive.HiveCall
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.hive.Round
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.terminal.LiveTerminal
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job

/**
 * One look around in the sample hive, from the tap until the person leaves. It holds what the app holds of a paired computer, and has
 * neither a key nor an address nor a way to the pairings. What a visitor writes lies in a folder of this visit alone and goes with it.
 * [hears]: the hive before and after a reading. For the main thread only.
 */
class SampleVisit(
    script: SampleScript, val language: String, place: File, parent: CoroutineScope, private val isOpen: () -> Boolean = { true },
    /** Of the words of another agent, in each language of the app. */ private val heads: List<String> = emptyList(),
    private val hears: (before: HiveStory, now: HiveStory) -> Unit = { _, _ -> },
) {
    /** The time of day at the beginning, and from there a clock that only goes on: work does not end earlier because somebody sets the phone. */
    private val beganMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    private val computer = SampleComputer(script, language) { beganMs + SystemClock.elapsedRealtime() }
    private val ways = ComputerWays({ computer.load(it) }, { computer.ask(it) })
    val works = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val memory = TalkMemory(File(place, UUID.randomUUID().toString()))
    private val rooms = mutableMapOf<AgentId, HerRoom>()

    var reading by mutableStateOf(HiveReading()); private set
    var story by mutableStateOf(HiveStory()); private set
    var call by mutableStateOf<HiveCall?>(null); private set

    val tasks = TaskRoom(ways, scope = works, memory = memory, isOpen = isOpen)
    val beginning = Beginning(ways)
    /** The folders of the last task and of the last start. The app remembers those of a computer, and not these. */
    var project by mutableStateOf<String?>(null)
    var beganIn by mutableStateOf<String?>(null)
    private var look: HappenedRoom? = null

    // The hive stands there with the first picture: nothing has to be waited for.
    init { read() }

    val round = Round()
    /** What the visitor allowed and denied. It goes with the visit. */
    val answers = MyAnswers(memory)

    fun room(agent: AgentId): HerRoom = rooms.getOrPut(agent) { HerRoom(TalkRoom(agent, ways, memory, heads = heads), ways, works, answers.of(agent) { reading.sessions.nameOf(agent) }, isOpen) }

    /** Her terminal: that of the real app, on a line that leads nowhere. */
    fun terminal(agent: AgentId, scope: CoroutineScope): LiveTerminal = LiveTerminal(scope, SystemClock::elapsedRealtime) { SampleLink(computer, agent, scope) }

    /** What happened, from the last day on: nobody has looked at it before, and nothing is kept of the look. */
    fun looks(): HappenedRoom = look ?: HappenedRoom(ways, null, {}, isOpen).also { look = it }
    fun looksNoMore() { look = null }

    fun read() {
        val began = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        val reply = computer.ask(Call.agents())
        val sessions = Session.all(reply)
        val before = story
        reading = reading.read(sessions, now, began, Inbox.of(reply))
        story = before.read(sessions, now)
        call = HiveCall.next(call, sessions) { (rooms[it]?.answering?.settlesForMs ?: 0) > 0 }
        hears(before, story)
    }

    /** The person has seen that they are done. The visit forgets it with the rest. */
    fun hasSeen(panes: List<Pane>) { if (isOpen()) reading = reading.copy(seen = reading.seen.with(panes, reading.sessions)) }
    fun hasNotSeen(panes: List<Pane>) { if (isOpen()) reading = reading.copy(seen = reading.seen.without(panes)) }

    /** Until the caller stops it. Nobody has to be spared here, so it looks more often than at a computer. */
    suspend fun follow() { while (true) { read(); delay(EVERY_MS) } }

    /** Nothing of it stays, and what is still on its way writes nothing any more. */
    fun leave() {
        works.cancel()
        memory.clear()
    }

    companion object {
        private const val EVERY_MS = 1_000L

        /** Away from the drafts of the computers. What a sudden end of the app has left there goes with the next start. */
        fun place(context: Context) = File(context.cacheDir, "sample")
    }
}
