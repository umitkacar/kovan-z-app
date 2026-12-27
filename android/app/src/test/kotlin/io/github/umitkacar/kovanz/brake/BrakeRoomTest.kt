package io.github.umitkacar.kovanz.brake

import io.github.umitkacar.kovanz.brake.Braked.Back
import io.github.umitkacar.kovanz.brake.Braked.End
import io.github.umitkacar.kovanz.brake.Braked.Held
import io.github.umitkacar.kovanz.brake.Braked.Miss
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Kept
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Pane.State
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Refusal
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.talk.DropResult
import io.github.umitkacar.kovanz.talk.GoesOnWith
import io.github.umitkacar.kovanz.talk.KeptRead
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.StopAnswer
import io.github.umitkacar.kovanz.talk.StopResult
import io.github.umitkacar.kovanz.talk.StopWay
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import io.github.umitkacar.kovanz.tasks.GiveResult
import io.github.umitkacar.kovanz.tasks.RemoveResult
import io.github.umitkacar.kovanz.tasks.TaskOnItsWay
import io.github.umitkacar.kovanz.tasks.TaskWay
import io.github.umitkacar.kovanz.tasks.TasksRead
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The brake: what waits first, then all at once, and nobody is called stopped who is not. */
@RunWith(RobolectricTestRunner::class)
class BrakeRoomTest {
    /** A computer with agents who get what waits as soon as they rest, as the real one does it. */
    private inner class Computer : TalkWay, TaskWay, StopWay {
        /** The turn of each agent. Null: she rests. */
        val turns = linkedMapOf<Int, String?>()
        val asks = mutableSetOf<Int>()
        /** Its list has lost the name of these. */
        val nameless = mutableSetOf<Int>()
        val gone = mutableSetOf<Int>()
        val queue = linkedMapOf<UUID, Int>()
        val tasks = linkedMapOf<String, Task.State>()
        /** Each call that changes something, in its order. */
        val calls = mutableListOf<String>()
        val says = mutableMapOf<Int, StopAnswer>()
        val drops = mutableMapOf<String, RemoveResult>()
        var saysOfMessages: DropResult? = null
        var isSilent = false
        var cannotRead = false
        var isMute = false
        var onDrop: () -> Unit = {}
        var onStop: suspend (Int) -> Unit = {}
        var looks = 0

        fun sessions() = listOf(Session("main", "main", if (cannotRead) emptyList() else turns.keys.filter { it !in gone }.map(::pane), isUnavailable = cannotRead))
        private fun pane(n: Int): Pane {
            val turn = turns[n]
            val state = if (n in asks) State.BLOCKED else if (turn != null) State.WORKING else State.IDLE
            val reach = Reach(if (n in nameless) null else her(n), true, null, n in asks, null, emptyList(), turn.takeIf { n !in nameless })
            return Pane("p$n", "agent$n", "claude", state, null, false, reach)
        }
        fun look(): List<Session>? { looks += 1; return if (isSilent) null else sessions() }

        override suspend fun stop(turn: String, agent: AgentId, id: UUID): StopAnswer {
            val n = agent.pin.substringAfterLast('.').toInt()
            calls += "stop $n"
            onStop(n)
            says[n]?.let { return it }
            if (turns[n] != turn) return StopResult.OVER
            turns[n] = null
            // Whoever rests gets what waits for her.
            queue.entries.firstOrNull { it.value == n }?.let { queue.remove(it.key); turns[n] = "with a message" }
            return StopResult.STOPPED
        }
        override suspend fun kept(): KeptRead = if (isMute) KeptRead.Lost else KeptRead.Rows(queue.map { (id, n) -> Kept.Row(id, her(n), Kept.Waits(Refusal.Why.WORKING, 9_000_000)) } + Kept.Row(UUID.randomUUID(), her(1), Kept.Sent))
        override suspend fun dropSaid(id: UUID): DropResult { calls += "message"; saysOfMessages?.let { return it }; return if (queue.remove(id) != null) DropResult.DROPPED else DropResult.BEGUN }
        override suspend fun read(): TasksRead = if (isMute) TasksRead.Lost() else TasksRead.Page(tasks.map { (id, state) -> Task(id, "f1", "words of $id", state, null, null, 5, 5, null, false) }, listOf(Project("f1", "garden", null, 1, null, null)))
        override suspend fun drop(task: String): RemoveResult {
            calls += "task $task"
            onDrop()
            drops[task]?.let { if (it == RemoveResult.UNDERWAY) { tasks[task] = Task.State.WORKING; turns[9] = "with a task" }; return it }
            tasks.remove(task)
            return RemoveResult.REMOVED
        }
        override suspend fun forget(task: String) = RemoveResult.NO_ANSWER
        override suspend fun give(text: String, project: String, id: UUID, files: List<UUID>, tap: Tap) = GiveResult.NoAnswer
        override suspend fun latest(agent: AgentId) = TalkRead.Lost
        override suspend fun newer(agent: AgentId, cursor: String) = TalkRead.Lost
        override suspend fun older(agent: AgentId, item: String) = TalkRead.Lost
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>) = SayResult.NoAnswer
    }

    @get:Rule val disk = TemporaryFolder()
    private val folder by lazy { File(disk.root, "notes") }
    private val notes by lazy { TalkMemory(folder) }
    private val computer = Computer()
    private var heldBack = 0
    /** The task whose call is out in that moment. */
    private var mine: TaskOnItsWay? = null
    private fun her(n: Int) = AgentId("1.2.$n", "70.$n")
    private fun room(headStartMs: Long = 2_000) = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { heldBack += 1; mine }, { 77 }, pauseMs = 1, headStartMs = headStartMs, afterMs = 1, lateMs = lateMs)
    private var lateMs = 1L
    private fun hold(room: BrakeRoom = room()) = room.also { runBlocking { withTimeout(20.seconds) { it.hold(computer.sessions()) } } }
    private fun BrakeRoom.ends() = braked!!.ones.associate { it.pane.drop(1).toInt() to it.end }
    private fun works(vararg all: Int) = all.forEach { computer.turns[it] = "t$it" }

    @Test fun allWhoWorkAreStoppedAndEachIsNamed() {
        works(1, 2); computer.turns[3] = null; works(4); computer.asks += 4
        val room = hold()
        assertEquals(mapOf(1 to End.STOPPED, 2 to End.STOPPED, 3 to End.RESTS, 4 to End.ASKS), room.ends())
        assertEquals("the key would answer her question", listOf("stop 1", "stop 2"), computer.calls)
        assertEquals(listOf("agent1", "agent2", "agent3", "agent4"), room.braked!!.ones.map { it.name })
        assertEquals(0, room.braked!!.open)
        assertTrue(room.braked!!.isOver)
        assertEquals("and nothing goes out from here by itself", 1, heldBack)
        assertEquals(emptySet<Miss>(), room.braked!!.misses)
    }

    @Test fun whatWaitsIsTakenBackBeforeAnybodyRests() {
        works(1, 2)
        computer.queue[UUID.randomUUID()] = 1
        computer.tasks["a"] = Task.State.WAITING; computer.tasks["b"] = Task.State.WORKING
        val room = hold()
        assertEquals(listOf("task a", "message"), computer.calls.take(2))
        assertEquals(setOf("stop 1", "stop 2"), computer.calls.drop(2).toSet())
        assertEquals("she would work on with the message", mapOf(1 to End.STOPPED, 2 to End.STOPPED), room.ends())
        assertEquals(Braked.Messages(taken = 1), room.braked!!.messages)
        assertEquals(listOf(Braked.Held("a", "words of a", "f1", "garden", 0, 5, Back.TAKEN)), room.braked!!.tasks)
    }

    @Test fun theWordsOfATaskAreOnTheDiskBeforeItIsTakenBack() {
        works(1)
        computer.tasks["a"] = Task.State.WAITING
        var there: Braked? = null
        computer.onDrop = { there = BrakeMemory(TalkMemory(folder)).load() }
        hold()
        assertEquals(listOf("words of a" to null), there!!.tasks.map { it.text to it.end })
        val later = room()
        assertEquals("also behind the end of the app", listOf("words of a"), later.braked!!.free.map { it.text })
        assertTrue(later.close())
        assertNull(later.braked)
        assertNull(room().braked)
        assertFalse(File(folder, "brake").exists() || folder.listFiles().orEmpty().any { "words of a" in it.readText() })
    }

    @Test fun whatCannotBeWrittenDownIsNotTakenBackAndTheStopGoesOn() {
        works(1)
        computer.queue[UUID.randomUUID()] = 2
        computer.tasks["a"] = Task.State.WAITING
        folder.writeText("no folder can be here")
        val room = hold()
        assertEquals(listOf("stop 1"), computer.calls)
        assertEquals(mapOf(1 to End.STOPPED), room.ends())
        assertEquals(setOf(Miss.NOT_WRITTEN), room.braked!!.misses)
        assertEquals(emptyList<Braked.Held>(), room.braked!!.tasks)
    }

    /** The disk gets full between the first writing and the words. */
    @Test fun theWordsAloneCannotBeWritten() {
        works(1)
        computer.queue[UUID.randomUUID()] = 2
        computer.tasks["a"] = Task.State.WAITING
        val room = BrakeRoom(computer, object : TaskWay by computer {
            override suspend fun read() = computer.read().also { folder.deleteRecursively(); folder.writeText("full") }
        }, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, pauseMs = 1, afterMs = 1)
        hold(room)
        assertEquals(listOf("stop 1"), computer.calls)
        assertEquals(setOf(Miss.NOT_WRITTEN), room.braked!!.misses)
        assertEquals("it still waits there, and nobody may give it twice", emptyList<Braked.Held>(), room.braked!!.tasks)
    }

    /** The page says then that none of what waits there was taken back. So no message is asked for later either. */
    @Test fun whatCannotBeWrittenDownIsNotWantedBackEither() {
        works(1)
        computer.queue[UUID.randomUUID()] = 2
        computer.tasks["a"] = Task.State.WAITING
        val wished = mutableListOf<List<UUID>>()
        hold(BrakeRoom(computer, object : TaskWay by computer {
            override suspend fun read() = computer.read().also { folder.deleteRecursively(); folder.writeText("full") }
        }, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1) { wished += it })
        assertEquals(emptyList<List<UUID>>() to listOf("stop 1"), wished to computer.calls)
    }

    /** With these nothing is lost: their words are on this phone without the report. Whoever was stopped would get them a moment later. */
    @Test fun aMessageWhoseWordsAreSafeIsTakenBackWithoutTheReport() {
        for (isFullFromTheStart in listOf(true, false)) {
            val (safe, hidden) = List(2) { UUID.randomUUID() }
            folder.deleteRecursively()
            computer.turns.clear(); computer.queue.clear(); computer.calls.clear()
            works(1, 2)
            computer.queue += mapOf(safe to 1, hidden to 2)
            computer.tasks["a"] = Task.State.WAITING
            fun getsFull() { folder.deleteRecursively(); folder.writeText("full") }
            if (isFullFromTheStart) getsFull()
            val wished = mutableListOf<List<UUID>>()
            val letGo = mutableListOf<UUID>()
            val room = hold(BrakeRoom(computer, object : TaskWay by computer { override suspend fun read() = computer.read().also { getsFull() } }, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1,
                hiddenWords = { if (it == hidden) "to all of you" else null }, hasHidden = { letGo += it }, onTheDisk = { setOf(safe, UUID.randomUUID()) }) { wished += it; computer.calls += "wish" })
            assertEquals("before anybody rests", listOf("wish", "message"), computer.calls.take(2))
            assertEquals(setOf("stop 1", "stop 2"), computer.calls.drop(2).toSet())
            assertEquals(listOf(listOf(safe)) to emptyList<UUID>(), wished to letGo)
            assertEquals("she stays at rest, and the other one got what nobody could take back", mapOf(1 to End.STOPPED, 2 to End.WORKS), room.ends())
            assertEquals(Braked.Messages(taken = 1) to setOf(Miss.NOT_WRITTEN), room.braked!!.run { messages to misses })
            assertEquals("nobody says that these came back", emptyList<Any>(), room.braked!!.run { tasks + words })
        }
    }

    /** Names and words of others stand in it. It goes as every draft does, and what was given out of it since does not make it younger. */
    @Test fun theReportGoesThirtyDaysBehindTheHold() {
        val now = 1_800_000_000_000L
        val day = 86_400_000L
        val memory = BrakeMemory(notes)
        val held = Held("a", "words of a", "f1", null, 0, 5, Back.TAKEN)
        fun saved(days: Int, tasks: List<Held>) = assertTrue(memory.save(Braked(now - days * day, tasks = tasks, isOver = true)))
        saved(29, listOf(held))
        notes.prune(nowMs = now)
        assertEquals("words of a", memory.load()?.tasks?.single()?.text)
        for (tasks in listOf(listOf(held), emptyList())) {
            saved(31, tasks)
            assertTrue("written just now", File(folder, "brake.beside").setLastModified(now))
            notes.prune(nowMs = now)
            assertNull("${tasks.size} tasks", memory.load())
            assertFalse(File(folder, "brake.beside").exists())
        }
        for ((days, isThere) in listOf(29 to true, 31 to false)) {
            assertTrue(notes.saveBeside("brake", "{damaged"))
            assertTrue(File(folder, "brake.beside").setLastModified(now - days * day))
            notes.prune(nowMs = now)
            assertEquals("a damaged one goes by its file: $days", isThere, File(folder, "brake.beside").exists())
        }
    }

    @Test fun nobodyWithoutAnAnswerIsCalledStopped() {
        works(1, 2, 3, 4, 5, 6)
        computer.says += mapOf(1 to StopResult.NO_ANSWER, 2 to StopResult.UNCERTAIN, 3 to StopResult.LATE, 4 to StopResult.CLOCK, 5 to StopResult.NOT_POSSIBLE, 6 to StopResult.NOT_SENT)
        computer.onStop = { if (it == 6) computer.isSilent = true }
        val room = hold()
        assertEquals(mapOf(1 to null, 2 to null, 3 to End.NOT_STOPPED, 4 to End.NOT_STOPPED, 5 to End.NOT_STOPPED, 6 to End.NOT_STOPPED), room.ends())
        assertEquals(6, room.braked!!.open)
        assertEquals(setOf(Miss.HIVE), room.braked!!.misses)
    }

    @Test fun aLaterLookKnowsMoreThanALostAnswer() {
        works(1, 2, 3)
        computer.says += mapOf(1 to StopResult.NO_ANSWER, 2 to StopResult.NO_ANSWER, 3 to StopResult.STOPPED)
        computer.onStop = { if (it == 1) computer.turns[1] = null }
        assertEquals("she rests, she works, and she works again", mapOf(1 to End.RESTS, 2 to End.NOT_STOPPED, 3 to End.WORKS), hold().ends())
    }

    @Test fun oneThatNeverAnswersHidesNobody() = runBlocking {
        works(1, 2, 3)
        val never = CompletableDeferred<Unit>()
        computer.onStop = { if (it == 1) never.await() }
        val room = room(headStartMs = 50)
        val holding = launch { room.hold(computer.sessions()) }
        withTimeout(8.seconds) { while (room.asked != setOf(her(1)) || computer.looks < 2) delay(5) }
        delay(50)
        assertEquals(mapOf(1 to null, 2 to End.STOPPED, 3 to End.STOPPED), room.ends())
        assertFalse(room.braked!!.isOver)
        assertFalse("its page stays until all have been asked", room.close())
        never.complete(Unit)
        holding.join()
        assertEquals(mapOf(1 to End.STOPPED, 2 to End.STOPPED, 3 to End.STOPPED), room.ends())
    }

    @Test fun aComputerThatIsSlowWithItsListsDoesNotHoldUpTheStop() = runBlocking {
        works(1)
        val slow = CompletableDeferred<Unit>()
        val room = BrakeRoom(computer, object : TaskWay by computer { override suspend fun read(): TasksRead { slow.await(); return computer.read() } }, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 50, 1)
        val holding = launch { room.hold(computer.sessions()) }
        withTimeout(8.seconds) { while (room.braked?.ones?.singleOrNull()?.end != End.STOPPED) delay(5) }
        slow.complete(Unit)
        holding.join()
        assertEquals(mapOf(1 to End.STOPPED), room.ends())
    }

    @Test fun whoLosesHerNameInTheListIsAskedAndNamed() {
        works(1, 2)
        val before = computer.sessions()
        computer.nameless += 1
        computer.says[1] = StopResult.NOT_POSSIBLE
        val room = room()
        runBlocking { room.hold(before) }
        assertEquals(setOf("stop 1", "stop 2"), computer.calls.toSet())
        assertEquals(mapOf(1 to End.NOT_STOPPED, 2 to End.STOPPED), room.ends())
        assertEquals(her(1), room.braked!!.ones.first().agent)
    }

    @Test fun aSilentComputerIsAskedForThoseOfTheLastReading() {
        works(1)
        val before = computer.sessions()
        computer.isSilent = true
        val room = room()
        runBlocking { room.hold(before) }
        assertEquals(mapOf(1 to End.STOPPED), room.ends())
        assertEquals("nobody has looked behind it", setOf(Miss.HIVE), room.braked!!.misses)
    }

    @Test fun aSessionThatCannotBeReadIsSaid() {
        works(1, 2)
        val before = computer.sessions()
        computer.cannotRead = true
        computer.says += mapOf(1 to StopResult.STOPPED, 2 to StopResult.NO_ANSWER)
        val room = room()
        runBlocking { room.hold(before) }
        assertEquals(mapOf(1 to End.STOPPED, 2 to null), room.ends())
        assertEquals(setOf(Miss.SESSION), room.braked!!.misses)
    }

    @Test fun aTaskThatSomebodyHasBegunIsNotTakenBackAndItsAgentIsStopped() {
        works(1)
        computer.tasks["a"] = Task.State.WAITING
        computer.drops["a"] = RemoveResult.UNDERWAY
        val room = hold()
        assertEquals(mapOf(1 to End.STOPPED, 9 to End.STOPPED), room.ends())
        assertEquals(Back.BEGUN, room.braked!!.tasks.single().end)
        assertTrue("she has it", room.braked!!.free.isEmpty())
    }

    @Test fun whoBeginsBehindTheHoldIsNamed() {
        works(1)
        computer.onStop = { works(7) }
        assertEquals(mapOf(1 to End.STOPPED, 7 to End.WORKS), hold().ends())
    }

    /** Under load the messages in the queue of her own terminal begin her next turn only behind the look of the hold. */
    @Test fun whoGoesOnBehindTheLookIsNotCalledStopped() = runBlocking {
        works(1, 2)
        val room = hold()
        assertEquals("or this shows nothing", mapOf(1 to End.STOPPED, 2 to End.STOPPED), room.ends())
        works(1)
        room.looksLater()
        assertEquals(mapOf(1 to End.WORKS, 2 to End.STOPPED), room.ends())
        assertEquals("on the disk too", mapOf(1 to End.WORKS, 2 to End.STOPPED), room().ends())
        computer.isSilent = true
        room.looksLater()
        assertEquals("a silent computer takes nothing away", mapOf(1 to End.WORKS, 2 to End.STOPPED) to true, room.ends() to room.braked!!.isSeen)
    }

    /** The computer has counted what waits in her terminal. The look of the hold can fall between her two turns. */
    @Test fun whoGoesOnWithWhatWaitedIsNeverCalledStopped() = runBlocking {
        works(1, 2, 3)
        computer.says += mapOf(1 to GoesOnWith(2), 2 to GoesOnWith(1))
        computer.onStop = { if (it == 1) computer.turns[1] = "with what waited"; if (it == 2) computer.turns[2] = null }
        fun BrakeRoom.queued() = braked!!.ones.map { it.end to it.queued }
        val room = hold()
        assertEquals("nobody saw her at work, and she is not at rest", listOf(End.WORKS to 2, End.WORKS to 1, End.STOPPED to null), room.queued())
        assertEquals(2, room.braked!!.open)
        assertEquals("on the disk too", room.queued(), room().queued())
        room.looksLater()
        assertEquals("by now she has gone through it", listOf(End.WORKS to 2, End.RESTS to null, End.STOPPED to null), room.queued())
    }

    /** She was stopped in the turn that is over. A question of the next one counts. */
    @Test fun whoGoesOnAndAsksStandsStill() {
        works(1, 2)
        computer.says += mapOf(1 to GoesOnWith(1), 2 to GoesOnWith(1))
        computer.onStop = { if (it == 1) computer.asks += 1 else computer.gone += 2 }
        assertEquals(listOf(End.ASKS to null, End.ENDED to null), hold().braked!!.ones.map { it.end to it.queued })
    }

    @Test fun aLaterLookSaysNothingAboutAnotherHold() = runBlocking {
        works(1)
        lateMs = 200
        val room = hold()
        val looked = computer.looks
        val later = launch { room.looksLater() }
        yield()
        room.hold(computer.sessions())
        val again = computer.looks
        later.join()
        assertEquals("the second hold has its own", again, computer.looks)
        assertTrue("or this shows nothing", again > looked)
        val last = launch { room.looksLater() }
        yield()
        assertTrue(room.close())
        last.join()
        assertNull("a report that was closed does not come back", room.braked)
        assertNull(room().braked)
    }

    @Test fun whoHasEndedIsSaidToHaveEnded() {
        works(1, 2)
        computer.onStop = { if (it == 2) computer.gone += 2 }
        assertEquals(mapOf(1 to End.STOPPED, 2 to End.ENDED), hold().ends())
    }

    @Test fun nobodyKnowsWhatWaitsAtAComputerThatDoesNotSayIt() {
        works(1)
        computer.isMute = true
        val room = hold()
        assertEquals(setOf(Miss.TASKS, Miss.MESSAGES), room.braked!!.misses)
        assertEquals(mapOf(1 to End.STOPPED), room.ends())
    }

    /** The computer may be silent, or the app may end here. */
    @Test fun theWishStandsBeforeTheComputerIsAskedForAMessage() {
        val id = UUID.randomUUID()
        val wished = mutableListOf<List<UUID>>()
        fun room() = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1) { wished += it; computer.calls += "wish" }
        computer.queue[id] = 1
        computer.saysOfMessages = DropResult.NO_ANSWER
        hold(room())
        assertEquals(listOf(listOf(id)) to listOf("wish", "message"), wished to computer.calls)
        computer.isMute = true
        hold(room())
        assertEquals("the phone knows by itself which ones wait", listOf(listOf(id), emptyList()), wished)
    }

    /** It has a room of its own, and the wish stands there as early. Without the report nothing of it is taken back. */
    @Test fun theMessageToSeveralHearsTheWishBeforeTheComputerIsAsked() {
        val id = UUID.randomUUID()
        val wished = mutableListOf<List<UUID>>()
        fun room() = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, wantsSeveral = { wished += it; computer.calls += "wish" })
        computer.queue[id] = 1
        computer.saysOfMessages = DropResult.NO_ANSWER
        hold(room())
        assertEquals(listOf(listOf(id)) to listOf("wish", "message"), wished to computer.calls)
        computer.isMute = true
        hold(room())
        assertEquals("the phone knows by itself which ones wait", listOf(listOf(id), emptyList()), wished)
        computer.isMute = false
        folder.deleteRecursively()
        folder.writeText("full")
        hold(room())
        assertEquals("the page says that it stays there", 2, wished.size)
    }

    @Test fun ofEachMessageItIsCountedWhatBecameOfIt() {
        for ((said, counted) in listOf(DropResult.UNKNOWN to Braked.Messages(gone = 1), DropResult.BEGUN to Braked.Messages(gone = 1), DropResult.NOT_THERE to Braked.Messages(gone = 1), DropResult.NO_ANSWER to Braked.Messages(unknown = 1))) {
            computer.queue.clear(); computer.queue[UUID.randomUUID()] = 1
            computer.saysOfMessages = said
            assertEquals(said.name, counted, hold().braked!!.messages)
        }
    }

    /** Their words are in no talk. */
    @Test fun aMessageToSeveralIsCountedByItself() {
        val (alone, first, second) = List(3) { UUID.randomUUID() }
        val told = mutableListOf<UUID>()
        fun room() = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, tellsSeveral = { told += it; it != alone })
        computer.queue += mapOf(alone to 1, first to 2, second to 3)
        assertEquals(Braked.Messages(taken = 1, several = 2), hold(room()).braked!!.messages)
        assertEquals("the next run of the app says the same", Braked.Messages(taken = 1, several = 2), room().braked!!.messages)
        for (said in DropResult.entries - DropResult.DROPPED) {
            told.clear(); computer.queue[first] = 2
            computer.saysOfMessages = said
            hold(room())
            assertEquals("$said: it is not called taken back", emptyList<UUID>(), told)
        }
    }

    /** Its page was hidden, so the report is the only place that can give them. */
    @Test fun theWordsOfAHiddenMessageComeIntoTheReport() {
        val (first, second, begun) = List(3) { UUID.randomUUID() }
        val hidden = mutableMapOf(first to "to all of you", second to "to all of you", begun to "one more")
        fun room() = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, hiddenWords = { hidden[it] }, hasHidden = { hidden -= it }, inTalks = { emptySet() })
        computer.queue += mapOf(first to 1, second to 2)
        hold(room())
        val later = room()
        assertEquals(listOf(Braked.Words("to all of you", 2)) to Braked.Messages(), later.braked!!.run { words to messages })
        assertEquals("they stand in one place", setOf(begun), hidden.keys)
        assertTrue("nobody closes it without a question", later.braked!!.isOnlyHere)
        computer.queue[begun] = 1
        computer.saysOfMessages = DropResult.BEGUN
        hold(later)
        assertEquals("the next hold leaves them there, and what she has did not come back", listOf(Braked.Words("to all of you", 2)) to Braked.Messages(gone = 1), later.braked!!.run { words to messages })
        assertTrue(begun in hidden)
    }
    /** The computer may have let go of it, and then nobody else has the words. */
    @Test fun ofAHiddenMessageWithoutAnAnswerTheWordsCanBeRead() {
        val id = UUID.randomUUID()
        val hidden = mutableMapOf(id to "to all of you")
        val whenAsked = mutableListOf<List<Braked.Words>>()
        val counts = object : TalkWay by computer { override suspend fun dropSaid(id: UUID) = computer.dropSaid(id).also { whenAsked += BrakeMemory(notes).load()!!.words } }
        fun room() = BrakeRoom(counts, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, hiddenWords = { hidden[it] }, hasHidden = { hidden -= it }, inTalks = { emptySet() })
        val open = Braked.Words("to all of you", 0, setOf(id))
        computer.queue[id] = 1
        for (said in listOf(DropResult.NO_ANSWER, DropResult.UNKNOWN)) {
            computer.saysOfMessages = said
            hold(room())
            val later = room().braked!!
            assertEquals("$said: once, however often it is asked for", listOf(open), later.words)
            assertEquals(emptyList<Braked.Words>() to listOf(open), later.wordsBack to later.wordsNotKnown)
            assertEquals(if (said == DropResult.NO_ANSWER) Braked.Messages(unknown = 1) else Braked.Messages(gone = 1), later.messages)
            assertTrue(later.isOnlyHere && id in hidden)
        }
        assertEquals("they stood there before each call", listOf(listOf(open), listOf(open)), whenAsked)
        computer.saysOfMessages = null
        hold(room())
        assertEquals(listOf(Braked.Words("to all of you", 1)) to Braked.Messages(), room().braked!!.run { words to messages })
        assertEquals(emptyMap<UUID, String>(), hidden)
    }

    /** The computer names none of them, and is asked for them later all the same. The words have to stand somewhere by then. */
    @Test fun withoutAListTheWordsOfAllHiddenMessagesStandInTheReport() {
        val ids = List(2) { UUID.randomUUID() }
        val stood = mutableListOf<List<Braked.Words>?>()
        val wished = mutableListOf<List<UUID>>()
        computer.isMute = true
        fun room() = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, allHidden = { ids.associateWith { "to all of you" } },
            wantsSeveral = { wished += it; stood += BrakeMemory(notes).load()?.words })
        hold(room())
        assertEquals("the words first, and then the wish", listOf(ids) to listOf<List<Braked.Words>?>(listOf(Braked.Words("to all of you", 0, ids.toSet()))), wished to stood)
        assertTrue("nobody knows whether more waits there", Braked.Miss.MESSAGES in room().braked!!.misses)
    }
    @Test fun withoutTheReportNoHiddenMessageIsWantedBack() {
        val wished = mutableListOf<UUID>()
        computer.isMute = true
        hold(BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, allHidden = { folder.deleteRecursively(); folder.writeText("full"); mapOf(UUID.randomUUID() to "to all of you") }, wantsSeveral = { wished += it }))
        assertEquals(emptyList<UUID>(), wished)
    }
    /** Its page was still there when all were stopped, and is gone when the answer comes. */
    @Test fun whatIsHiddenWhileTheComputerIsAskedStandsInTheReportToo() {
        val id = UUID.randomUUID()
        val hidden = mutableMapOf<UUID, String>()
        computer.queue[id] = 1
        val slow = object : TalkWay by computer { override suspend fun dropSaid(id: UUID) = computer.dropSaid(id).also { hidden[id] = "to all of you" } }
        hold(BrakeRoom(slow, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, hiddenWords = { hidden[it] }, hasHidden = { hidden -= it }, inTalks = { emptySet() }))
        assertEquals(listOf(Braked.Words("to all of you", 1)) to Braked.Messages(), room().braked!!.run { words to messages })
        assertEquals(emptyMap<UUID, String>(), hidden)
    }

    @Test fun whatTheReportCannotTakeStaysWhereItWas() {
        val id = UUID.randomUUID()
        val hidden = mutableMapOf(id to "to all of you")
        computer.queue[id] = 1
        hold(BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, hiddenWords = { folder.deleteRecursively(); folder.writeText("full"); hidden[it] }, hasHidden = { hidden -= it }))
        assertEquals(setOf(id), hidden.keys)
    }

    /** Whoever had put a message to several away has its words nowhere. */
    @Test fun ofWordsThatAreNowhereNobodySaysThatTheyStandInTheTalk() {
        val (inATalk, nowhere) = List(2) { UUID.randomUUID() }
        fun room(those: Set<UUID>?) = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 2_000, 1, inTalks = { those })
        computer.queue += mapOf(inATalk to 1, nowhere to 2)
        assertEquals(Braked.Messages(taken = 1, wordless = 1), hold(room(setOf(inATalk))).braked!!.messages)
        assertEquals("the next run of the app says the same", Braked.Messages(taken = 1, wordless = 1), room(null).braked!!.messages)
    }

    @Test fun aTaskWithoutAWordIsLookedForInTheList() {
        computer.tasks += mapOf("a" to Task.State.WAITING, "b" to Task.State.WAITING, "c" to Task.State.WAITING)
        computer.drops += mapOf("a" to RemoveResult.NO_ANSWER, "b" to RemoveResult.NO_ANSWER, "c" to RemoveResult.NO_ANSWER)
        computer.onDrop = { computer.tasks.remove("a"); computer.tasks["b"] = Task.State.WORKING }
        assertEquals(mapOf("a" to Back.TAKEN, "b" to Back.BEGUN, "c" to Back.WAITS), hold().braked!!.tasks.associate { it.id to it.end })
    }

    /** Days later the task can have begun, ended and been deleted, also from another phone, or lie behind the last ones of the list. */
    @Test fun laterTheListIsNoProofThatNobodyHasATask() {
        computer.tasks["a"] = Task.State.WAITING
        computer.drops["a"] = RemoveResult.NO_ANSWER
        computer.onDrop = { computer.isMute = true }
        val same = hold()
        assertEquals("or this shows nothing", listOf(null), same.braked!!.tasks.map { it.end })
        computer.isMute = false
        computer.tasks.clear()
        runBlocking { withTimeout(8.seconds) { same.looks() } }
        assertEquals("the app was not ended meanwhile", listOf(null), same.braked!!.tasks.map { it.end })
        val later = room()
        runBlocking { withTimeout(8.seconds) { later.looks() } }
        fun isNotKnown(when_: String) {
            assertEquals(when_, listOf("words of a" to null), later.braked!!.tasks.map { it.text to it.end })
            assertFalse("$when_: nobody may give it twice", later.gives("a") { true })
        }
        isNotKnown("a day later")
        hold(later)
        isNotKnown("another hold did not ask for it")
        computer.tasks["a"] = Task.State.DONE
        computer.isMute = true
        runBlocking {
            launch { delay(100); computer.isMute = false }
            withTimeout(20.seconds) { later.looks() }
        }
        assertEquals("it is asked until the list comes, and the list names it", listOf(Back.BEGUN), later.braked!!.tasks.map { it.end })
    }

    @Test fun theWordsOfAnEarlierHoldStayUntilThePersonHasThem() {
        computer.tasks["a"] = Task.State.WAITING
        val room = hold()
        computer.tasks["b"] = Task.State.WAITING
        hold(room)
        assertEquals(listOf("a", "b"), room.braked!!.free.map { it.id })
        assertFalse("the field could not be written down", room.gives("a") { false })
        assertEquals(2, room.braked!!.free.size)
        val words = mutableListOf<String>()
        assertTrue(room.gives("a") { words += it.text; true })
        assertFalse("nobody gives it twice", room.gives("a") { words += it.text; true })
        assertEquals(listOf("words of a"), words)
        assertEquals("also behind the end of the app", listOf("b"), room().braked!!.tasks.map { it.id })
    }

    /** The app ends, or the person opens another computer, before anybody has answered. Then nobody was asked to stop. */
    @Test fun whoWorkedStandsInTheReportFromTheFirstMomentOn() = runBlocking {
        works(1, 2); computer.turns[3] = null
        val before = computer.sessions()
        val never = CompletableDeferred<Unit>()
        val room = BrakeRoom(computer, computer, computer, { never.await(); null }, BrakeMemory(notes), { null }, { 77 }, 1, 60_000, 1)
        val holding = launch { room.hold(before) }
        withTimeout(8.seconds) { while (room.braked == null) delay(5) }
        val nobodyKnows = mapOf(1 to null, 2 to null, 3 to null)
        assertEquals("the app was ended", nobodyKnows to false, room().run { ends() to braked!!.isSeen })
        holding.cancelAndJoin()
        assertEquals("another computer was opened", nobodyKnows to false, room().run { ends() to braked!!.isSeen })
        assertEquals("on its page too", nobodyKnows, room.ends())
        assertEquals("and nobody was stopped", emptyList<String>(), computer.calls)
    }

    /** Whoever goes to another computer waits for the words and not for the look behind them. */
    @Test fun theWordsAreThereBeforeTheLookBehindThem() = runBlocking {
        works(1, 2)
        val word = CompletableDeferred<Unit>()
        computer.onStop = { if (it == 2) word.await() }
        val room = BrakeRoom(computer, computer, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 50, 60_000)
        assertFalse("nobody has stopped anybody", room.isAsking)
        val holding = launch { room.hold(computer.sessions()) }
        withTimeout(8.seconds) { while (room.asked != setOf(her(2))) delay(5) }
        delay(100)
        assertTrue("one word is still to come", room.isAsking)
        word.complete(Unit)
        withTimeout(8.seconds) { room.hasAsked() }
        assertEquals(mapOf(1 to End.STOPPED, 2 to End.STOPPED) to true, room.ends() to room.isHolding)
        holding.cancelAndJoin()
        assertEquals("they were stopped, and nobody has looked since", Triple(mapOf(1 to End.STOPPED, 2 to End.STOPPED), false, setOf(Miss.HIVE)), room.braked!!.run { Triple(room.ends(), isSeen, misses) })
    }

    /** The end of what is taken back belongs to it: a task that somebody gets now would let them work on. */
    @Test fun whatIsTakenBackHoldsTheWordsToo() = runBlocking {
        works(1)
        val slow = CompletableDeferred<Unit>()
        val room = BrakeRoom(computer, object : TaskWay by computer { override suspend fun read(): TasksRead { slow.await(); return computer.read() } }, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 50, 60_000)
        val holding = launch { room.hold(computer.sessions()) }
        withTimeout(8.seconds) { while (room.braked?.ones?.singleOrNull()?.end != End.STOPPED) delay(5) }
        // The last of the stops ends a moment behind its word.
        delay(100)
        assertTrue(room.isAsking)
        slow.complete(Unit)
        withTimeout(8.seconds) { room.hasAsked() }
        holding.cancelAndJoin()
    }

    /** Broken off before the lists have come, and between a call and its word. On the way back and behind a sudden end the report is the same. */
    @Test fun aHoldThatIsBrokenOffSaysWhatNobodyKnows() = runBlocking {
        works(1)
        computer.queue[UUID.randomUUID()] = 1
        computer.tasks["a"] = Task.State.WAITING
        val never = CompletableDeferred<Unit>()
        suspend fun brokenOff(tasks: TaskWay, talk: TalkWay, isThere: BrakeRoom.() -> Boolean): Pair<Set<Miss>, Int> {
            val room = BrakeRoom(talk, tasks, computer, { computer.look() }, BrakeMemory(notes), { null }, { 77 }, 1, 50, 60_000)
            val holding = launch { room.hold(computer.sessions()) }
            withTimeout(8.seconds) { while (!room.isThere()) delay(5) }
            val ended = room().braked!!
            holding.cancelAndJoin()
            assertEquals("the end of the app says the same", ended.run { misses to messages }, room.braked!!.run { misses to messages })
            assertFalse(room.isAsking)
            return room.braked!!.run { misses to messages.unknown }
        }
        assertEquals("no list has come", setOf(Miss.TASKS, Miss.MESSAGES, Miss.HIVE) to 0,
            brokenOff(object : TaskWay by computer { override suspend fun read(): TasksRead { never.await(); return computer.read() } }, computer) { braked != null && ends() == mapOf(1 to End.STOPPED) })
        works(1)
        computer.queue[UUID.randomUUID()] = 1
        var calls = 0
        assertEquals("the word about the message has not come", setOf(Miss.HIVE) to 1,
            brokenOff(computer, object : TalkWay by computer { override suspend fun dropSaid(id: UUID): DropResult { calls += 1; never.await(); return computer.dropSaid(id) } }) { calls == 1 })
    }

    /** That turn is over, says the computer. She can be in the next one. */
    @Test fun atRestIsOnlySaidBehindALook() {
        works(1, 2)
        computer.says += mapOf(1 to StopResult.OVER, 2 to StopResult.OVER)
        computer.onStop = { if (it == 2) computer.turns[2] = null }
        val room = hold()
        assertEquals("she works on in the next turn, and she rests", mapOf(1 to End.WORKS, 2 to End.RESTS), room.ends())
        assertTrue(room.braked!!.isSeen)
        val before = computer.sessions()
        computer.isSilent = true
        val silent = room()
        runBlocking { silent.hold(before) }
        assertEquals("nobody has looked", mapOf(1 to null, 2 to null) to false, silent.ends() to silent.braked!!.isSeen)
    }

    /** The words of a task that did not come back stand at the computer, and here nobody reads them again. */
    @Test fun theFileKeepsTheWordsOfWhatCameBackAlone() {
        fun words() = listOf("a", "b", "c", "d").filter { task -> folder.listFiles()!!.any { "words of $task" in it.readText() } }
        computer.tasks += listOf("a", "b", "c", "d").associateWith { Task.State.WAITING }
        computer.drops += mapOf("b" to RemoveResult.UNDERWAY, "c" to RemoveResult.NOT_ALLOWED, "d" to RemoveResult.NO_ANSWER)
        computer.onDrop = { computer.isMute = true }
        val room = hold()
        assertEquals("or this shows nothing", mapOf("a" to Back.TAKEN, "b" to Back.BEGUN, "c" to Back.WAITS, "d" to null), room.braked!!.tasks.associate { it.id to it.end })
        assertEquals(listOf("a", "d"), words())
        // The app ended in the middle of the hold: the next start does it.
        assertTrue(BrakeMemory(notes).save(Braked(77, tasks = listOf(Braked.Held("b", "words of b", "f1", null, 0, 5, Back.BEGUN), Braked.Held("a", "words of a", "f1", null, 0, 5, Back.TAKEN)))))
        assertEquals("or this shows nothing", listOf("a", "b"), words())
        room()
        assertEquals(listOf("a"), words())
    }
    /** The list names it already while its own call is still out, so it is asked for twice. */
    @Test fun whatComesBackAtTheSecondTryHasItsWords() {
        val out = CompletableDeferred<Unit>()
        mine = TaskOnItsWay("MINE", "words of MINE", "f1", 0, { out.await(); true }) {}
        computer.tasks["MINE"] = Task.State.WAITING
        computer.drops["MINE"] = RemoveResult.NOT_ALLOWED
        computer.onDrop = { if (out.isCompleted) computer.drops.clear() else out.complete(Unit) }
        val room = hold()
        assertEquals("or this shows nothing", listOf("task MINE", "task MINE"), computer.calls)
        assertEquals(listOf("words of MINE"), room.braked!!.free.map { it.text })
    }

    /** Its call was out when all were held, and it arrives behind the list that was read. [arrives]: as what it stands there then. */
    private fun behindTheList(arrives: Task.State?, has: Boolean = false, isMute: Boolean = false): BrakeRoom = runBlocking {
        works(1)
        computer.calls.clear(); computer.tasks.clear(); taken = 0
        val out = CompletableDeferred<Unit>()
        mine = TaskOnItsWay("MINE", "words of MINE", "f1", 0, { out.await(); has }) { taken += 1 }
        val room = room(headStartMs = 50)
        val holding = launch { room.hold(computer.sessions()) }
        withTimeout(8.seconds) { while (room.braked?.ones?.singleOrNull()?.end != End.STOPPED) delay(5) }
        assertEquals("nobody knows it yet, and the stop did not wait for it", listOf("MINE" to null), room.braked!!.tasks.map { it.id to it.end })
        arrives?.let { computer.tasks["MINE"] = it }
        computer.isMute = isMute
        out.complete(Unit)
        withTimeout(8.seconds) { holding.join() }
        computer.isMute = false
        room
    }
    private var taken = 0

    @Test fun aTaskThatArrivesBehindTheListIsTakenBackToo() {
        val room = behindTheList(Task.State.WAITING)
        assertEquals(listOf("stop 1", "task MINE"), computer.calls)
        assertEquals(listOf(Braked.Held("MINE", "words of MINE", "f1", null, 0, 77, Back.TAKEN)), room.braked!!.free)
        assertEquals("its words stand here alone now", 1, taken)
        assertTrue(room.braked!!.isOnlyHere)
        assertTrue("nothing of it is left there", computer.tasks.isEmpty())
    }
    /** The report cannot be written any more, and the app may end in the next moment. */
    @Test fun itsWordsLeaveTheFieldOnlyWhenTheReportHasThem() {
        computer.onDrop = { folder.deleteRecursively(); folder.writeText("full") }
        val room = behindTheList(Task.State.WAITING)
        assertEquals("or this shows nothing", listOf("stop 1", "task MINE") to listOf(Back.TAKEN), computer.calls to room.braked!!.tasks.map { it.end })
        assertEquals("they stand in the field still", 0, taken)
        assertEquals("so the report does not offer them too", emptyList<Braked.Held>(), room.braked!!.free)
    }
    @Test fun aTaskThatHasBegunMeanwhileIsNotCalledTakenBack() {
        assertEquals(listOf(Back.BEGUN), behindTheList(Task.State.WORKING, has = true).braked!!.tasks.map { it.end })
        assertEquals(0, taken)
    }
    @Test fun aTaskThatNeverArrivedStaysInItsField() {
        val room = behindTheList(null)
        assertEquals(emptyList<Braked.Held>(), room.braked!!.tasks)
        assertEquals("it is not taken out of there", 0, taken)
        assertEquals("and there is nothing to take back", listOf("stop 1"), computer.calls)
    }
    @Test fun aTaskOfWhichTheListSaysNothingIsNotKnown() {
        val room = behindTheList(Task.State.WAITING, isMute = true)
        assertEquals(listOf("MINE" to null), room.braked!!.tasks.map { it.id to it.end })
        assertFalse("its words stand in the field too", room.braked!!.isOnlyHere)
        val later = room()
        runBlocking { withTimeout(8.seconds) { later.looks() } }
        assertEquals("the next run of the app hears it", listOf(Back.WAITS), later.braked!!.tasks.map { it.end })
    }

    /** The app ends in the middle: of whoever has no word nobody says that she was stopped. */
    @Test fun behindASuddenEndNothingIsClaimed() = runBlocking {
        works(1, 2)
        computer.onStop = { if (it == 2) awaitCancellation() }
        val room = room()
        val holding = launch { room.hold(computer.sessions()) }
        withTimeout(8.seconds) { while (room.asked != setOf(her(2))) delay(5) }
        val after = room()
        assertEquals(mapOf(1 to End.STOPPED, 2 to null), after.ends())
        assertTrue(after.braked!!.isOver)
        assertFalse(after.isHolding)
        holding.cancelAndJoin()
    }

    @Test fun aFileThatCannotBeReadIsNeitherReplacedNorThrownAway() {
        computer.tasks["a"] = Task.State.WAITING
        hold()
        val file = folder.listFiles()!!.single { "words of a" in it.readText() }
        val words = file.readText()
        file.delete(); file.mkdirs(); File(file, "inside").writeText(words)
        works(1)
        computer.calls.clear(); computer.tasks["b"] = Task.State.WAITING
        val room = hold()
        assertEquals(listOf("stop 1"), computer.calls)
        assertEquals(setOf(Miss.NOT_WRITTEN), room.braked!!.misses)
        assertTrue(room.close())
        assertEquals(words, File(file, "inside").readText())
    }

    @Test fun itGoesWithThePairing() {
        computer.tasks["a"] = Task.State.WAITING
        hold()
        assertTrue(notes.clear())
        assertNull(BrakeMemory(TalkMemory(folder)).load())
    }
}
