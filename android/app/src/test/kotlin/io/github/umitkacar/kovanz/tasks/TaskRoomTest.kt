package io.github.umitkacar.kovanz.tasks

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.FileKind
import io.github.umitkacar.kovanz.contract.FileLimits
import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.contract.Task.State
import io.github.umitkacar.kovanz.contract.TooLate
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.Notice
import io.github.umitkacar.kovanz.share.Pasted
import io.github.umitkacar.kovanz.talk.FileBasket
import io.github.umitkacar.kovanz.talk.FileBasket.Attachment
import io.github.umitkacar.kovanz.talk.FileWay
import io.github.umitkacar.kovanz.talk.LimitsRead
import io.github.umitkacar.kovanz.talk.Picked
import io.github.umitkacar.kovanz.talk.PutResult
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.tasks.TaskRoom.Giving
import io.github.umitkacar.kovanz.tasks.TaskRoom.Phase
import java.io.File
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

/** The page of the tasks against a small computer that keeps the rules of the real one, case by case as TaskRoomTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class TaskRoomTest {
    private class Desk : TaskWay, FileWay {
        val tasks = linkedMapOf<String, Task>()
        val calls = mutableListOf<UUID>()
        /** How many answers are lost on the way back, after the task was made. */
        var lost = 0
        var isOld = false
        var isGone = false
        var gone: TasksRead = TasksRead.Lost()
        var refusal: GiveResult? = null
        val taps = mutableListOf<Tap>()
        var folders = listOf(Project("p", "garden", "~/work/garden", 1, null, true))
        var hold: CompletableDeferred<Unit>? = null
        /** For the next reading alone. */
        var slow: CompletableDeferred<Unit>? = null
        var limits: FileLimits? = FileLimits(mapOf(FileKind.TEXT to 1_000L), 2, withTasks = true)
        val kept = mutableSetOf<UUID>()
        /** Of what came in, one after the other. */
        val sizes = mutableListOf<Int>()
        val went = mutableListOf<List<UUID>>()
        val forgotten = mutableListOf<UUID>()
        fun set(vararg names: String) { folders = names.map { Project(it, it, "~/$it", 0, null, false) } }
        fun put(state: State, text: String, at: Long) = UUID.randomUUID().toString().let { tasks[it] = task(it, "p", text, state, at) }
        private fun task(id: String, project: String, text: String, state: State, at: Long = 0) = Task(id, project, text, state, null, null, at, at, null, false)

        override suspend fun read(): TasksRead {
            val now = if (isOld) TasksRead.OldHost else if (isGone) gone else TasksRead.Page(tasks.values.toList(), folders)
            hold?.await()
            slow?.await()
            return now
        }
        override suspend fun give(text: String, project: String, id: UUID, files: List<UUID>, tap: Tap): GiveResult {
            calls += id
            taps += tap
            refusal?.let { return it }
            if (isGone) return GiveResult.NoAnswer
            if (!kept.containsAll(files)) return GiveResult.NoFile
            went += files
            if (project != "p") return GiveResult.NoProject
            val task = tasks.getOrPut(id.toString()) { task(id.toString(), project, text, State.WAITING) }
            hold?.await()
            if (lost > 0) { lost -= 1; return GiveResult.NoAnswer }
            return GiveResult.Given(task)
        }
        override suspend fun drop(task: String) = remove(task) { it.canBeDropped }
        override suspend fun forget(task: String) = remove(task) { it.canBeForgotten }
        override suspend fun limits(): LimitsRead = if (isGone) LimitsRead.Lost else limits?.let { LimitsRead.Takes(it) } ?: LimitsRead.TakesNone
        override suspend fun put(bytes: ByteArray, name: String, id: UUID): PutResult { hold?.await(); kept += id; sizes += bytes.size; return PutResult.There }
        override suspend fun forget(id: UUID) { forgotten += id }
        private fun remove(id: String, may: (Task) -> Boolean): RemoveResult {
            if (tasks[id]?.let(may) != true) return RemoveResult.UNDERWAY
            tasks.remove(id)
            return RemoveResult.REMOVED
        }
    }

    private val desk = Desk()
    @get:Rule val place = TemporaryFolder()
    private val room by lazy { another() }
    /** One that comes after Android has ended the app, or after the person has wiped it away: it knows what is on the disk, and nothing else. */
    private fun another(computer: String = "studio") = TaskRoom(desk, desk, pauseMs = 0, memory = TalkMemory(File(place.root, computer)))
    private suspend fun TaskRoom.attach(vararg files: Picked) { isShown = true; bring(files.toList()) }
    private suspend fun TaskRoom.attach(name: String) = attach(Picked(name))
    private val TaskRoom.seen get() = files.map { it.name to it.state }
    private suspend fun attached(vararg names: String): List<UUID> {
        assertTrue(room.askForFiles())
        for (name in names) room.attach(name)
        return room.files.map { it.id }
    }

    @Test fun theGroupsStandInTheOrderInWhichAPersonNeedsThem() = runBlocking {
        assertEquals(Phase.STARTING, room.phase)
        listOf(State.DONE, State.WAITING, State.UNKNOWN, State.WORKING, State.NEEDS_YOU, State.OTHER).forEachIndexed { n, state -> desk.put(state, "$n", n.toLong()) }
        room.refresh()
        assertEquals(Phase.LIVE, room.phase)
        assertEquals(listOf(State.NEEDS_YOU, State.WORKING, State.WAITING, State.UNKNOWN, State.DONE), room.groups.map { it.first })
        assertEquals("nobody knows whether these are over, the newest first", listOf("5", "2"), room.groups[3].second.map { it.text })
        assertEquals(listOf("0"), room.groups.last().second.map { it.text })
        assertEquals("garden", room.projectOf(room.tasks[0])?.name)
    }

    @Test fun aLostAnswerNeverMakesTwoTasks() = runBlocking {
        desk.lost = 2
        assertTrue(room.give("water the garden", "p"))
        assertEquals(3, desk.calls.size)
        assertEquals(1, desk.calls.distinct().size)
        assertEquals(1, desk.tasks.size)
        // All three answers are lost, but the task stands on the list: it is given.
        desk.lost = 3
        assertTrue(room.give("cut the hedge", "p"))
        assertEquals(Giving.Ready, room.giving)
        assertEquals(2, desk.calls.distinct().size)
        assertEquals(2, desk.tasks.size)
        // Afterwards the same words are a new task: the person wants it done once more.
        room.give("cut the hedge", "p")
        assertEquals(3, desk.tasks.size)
        assertEquals(Giving.Ready, room.giving)
    }

    @Test fun afterABrokenLineTheSameTextIsStillTheSameTask() = runBlocking {
        desk.isGone = true
        assertFalse(room.give("cut the hedge", "p"))
        assertEquals(Giving.Unsure, room.giving)
        desk.isGone = false
        assertTrue(room.give("cut the hedge", "p"))
        assertEquals(4, desk.calls.size)
        assertEquals(1, desk.calls.distinct().size)
    }

    /** The person stops all agents while its answer is lost. A further try would arrive behind that, and begin a new agent. */
    @Test fun whenAllAreStoppedNoFurtherTryGoesOut() = runBlocking {
        val room = TaskRoom(desk, desk, pauseMs = 50)
        assertNull("nothing is on its way", room.holdsBack())
        desk.isGone = true
        room.text = "cut the hedge"
        val giving = async { room.give("cut the hedge", "p") }
        while (desk.calls.isEmpty()) yield()
        val mine = checkNotNull(room.holdsBack())
        assertEquals(listOf(desk.calls.single().toString().uppercase(), "cut the hedge", "p"), listOf(mine.id, mine.text, mine.project))
        assertFalse(giving.await())
        assertFalse("the computer has not said that it has it", mine.ends())
        assertEquals(1, desk.calls.size)
        assertEquals("and its words stay", Giving.Unsure to "cut the hedge", room.giving to room.text)
        mine.isTaken()
        assertEquals("they stand elsewhere now", Giving.Ready to "", room.giving to room.text)
    }

    /** The answer comes after all: then the computer has it, and its words are not in the field. */
    @Test fun aTaskWhoseAnswerCameIsSaidToBeThere() = runBlocking {
        val hold = CompletableDeferred<Unit>().also { desk.hold = it }
        room.text = "cut the hedge"
        val giving = async { room.give("cut the hedge", "p") }
        while (desk.calls.isEmpty()) yield()
        val mine = checkNotNull(room.holdsBack())
        val ends = async { mine.ends() }
        yield()
        assertFalse("its call is still out", ends.isCompleted)
        hold.complete(Unit)
        assertEquals(true to true, giving.await() to ends.await())
        room.text = "something else"
        mine.isTaken()
        assertEquals("other words are not touched", "something else", room.text)
    }

    @Test fun aClockAfterALostAnswerIsStillADoubt() = runBlocking {
        desk.isGone = true
        room.give("cut the hedge", "p")
        assertEquals(Giving.Unsure, room.giving)
        for (refusal in listOf(GiveResult.Clock, GiveResult.NotAllowed, GiveResult.Unsigned, GiveResult.Late)) {
            desk.refusal = refusal
            room.give("cut the hedge", "p")
            assertEquals("it may have been made before", Giving.Unsure, room.giving)
        }
        assertEquals(1, desk.calls.distinct().size)
    }

    @Test fun withoutASignatureThereIsNoDoubt() = runBlocking {
        desk.refusal = GiveResult.Unsigned
        val file = attached("a.txt").single()
        assertFalse(room.give("cut the hedge", "p"))
        assertEquals(Giving.Failed(GiveResult.Unsigned) to 1, room.giving to desk.calls.size)
        room.detach(file)
        assertEquals("no agent can be reading it", listOf(file), desk.forgotten)
    }

    /** A task that names nobody can start an agent, so it holds for its moment. The words stay, and the next press is a moment of its own. */
    @Test fun aTaskCountsFromThePressThatGivesIt() = runBlocking {
        var atMs = 1_000L
        val room = TaskRoom(desk, desk, pauseMs = 0, steadyMs = { atMs })
        room.text = "cut the hedge"
        desk.isGone = true
        room.give("cut the hedge", "p")
        assertEquals("each further try is still of that press", List(3) { Tap(1_000) }, desk.taps)
        room.text = "water the garden"
        desk.isGone = false
        desk.refusal = GiveResult.Late
        assertFalse(room.give("water the garden", "p"))
        assertEquals(Giving.Failed(GiveResult.Late) to "water the garden", room.giving to room.text)
        desk.refusal = null
        atMs = 90_000
        assertTrue(room.give("water the garden", "p"))
        assertEquals(Tap(90_000), desk.taps.last())
    }

    /** It names nobody, so it starts an agent. A phone that fell asleep over it must not do that when it wakes. */
    @Test fun allTriesOfATaskBelongToOneTap() = runBlocking {
        val calls = mutableListOf<Call>()
        val room = TaskRoom(ComputerWays { call -> calls += call; ShadowSystemClock.advanceBy(Duration.ofSeconds(1)); throw NoAnswer(NoAnswer.Why.LINE) }, pauseMs = 0)
        assertFalse(room.give("cut the hedge", "p"))
        fun taps() = calls.filter { it.method == "POST" }.map { it.tap }
        assertEquals("three tries", 3, taps().size)
        assertNotNull(taps().first())
        assertEquals("a later try is no later tap", 1, taps().distinct().size)
        assertEquals(Giving.Unsure, room.giving)
        assertFalse(room.give("cut the hedge", "p"))
        assertNotEquals("sending again is a tap of its own", taps().first(), taps().last())
    }

    @Test fun aTaskThatIsTooLateStartsNobodyAndItsWordsStay() = runBlocking {
        for ((lost, giving) in listOf(0 to R.string.too_late_nobody_started, 1 to R.string.the_computer_did_not_answer_sending)) {
            var tries = 0
            val room = TaskRoom(ComputerWays { call -> throw if (call.method == "POST" && ++tries > lost) TooLate() else NoAnswer(NoAnswer.Why.LINE) }, pauseMs = 0)
            room.text = "cut the hedge"
            assertFalse(room.give(room.text, "p"))
            assertEquals("answers lost before: $lost", giving, room.giving.sentence)
            assertEquals("cut the hedge", room.text)
        }
    }

    /** Only Android: the page can go while the task is on its way. */
    @Test fun aPageThatGoesInTheMiddleNeverMakesTwoTasks() = runBlocking {
        desk.hold = CompletableDeferred()
        val page = launch { room.give("cut the hedge", "p") }
        while (desk.calls.isEmpty()) yield()
        page.cancelAndJoin()
        assertEquals("no wheel that turns for ever", Giving.Unsure, room.giving)
        desk.hold = null
        assertTrue(room.give("cut the hedge", "p"))
        assertEquals(1, desk.calls.distinct().size)
        assertEquals(1, desk.tasks.size)
    }

    /** Only Android: whoever gave it takes the text away in the same moment, and the phone may be locked in the next one. */
    @Test fun aGivenTaskIsSaidAtOnce() = runBlocking {
        desk.slow = CompletableDeferred()
        val page = async { room.give("cut the hedge", "p") }
        repeat(50) { yield() }
        assertTrue("not after another reading, in which the page could go", page.isCompleted)
        assertEquals("and the list has it", listOf("cut the hedge"), room.tasks.map { it.text })
    }

    @Test fun theMarkedProjectNeverMovesByItself() = runBlocking {
        desk.set("garden", "shop")
        room.refresh()
        room.begin(null)
        assertEquals("the one used last", "garden", room.target?.id)
        // Somebody works in the shop: the computer lists it first now.
        desk.set("shop", "garden")
        room.refresh()
        assertEquals("garden", room.target?.id)
        // The folder is gone while the person writes: no other one takes its place.
        desk.set("shop")
        room.refresh()
        assertNull(room.target)
        room.choose("shop")
        assertEquals("shop", room.target?.id)
        room.begin("garden")
        assertEquals("a new page begins with what is there", "shop", room.target?.id)
        desk.set()
        room.refresh()
        room.begin("shop")
        assertNull(room.target)
    }

    @Test fun aRefusalIsSaidAndGoesWithTheNextWord() = runBlocking {
        assertFalse(room.give("x", "elsewhere"))
        assertEquals(Giving.Failed(GiveResult.NoProject), room.giving)
        room.forgetRefusal()
        assertEquals(Giving.Ready, room.giving)
        for (empty in listOf("", " \n ", "a".repeat(TaskRoom.LONGEST + 1))) assertFalse(room.give(empty, "p"))
        assertEquals("an empty or endless text does not leave the phone", 1, desk.calls.size)
        assertTrue("a sign is one letter, however it is stored", TaskRoom.isGivable("🐝".repeat(TaskRoom.LONGEST)))
    }

    @Test fun onlyWaitingAndFinishedTasksGo() = runBlocking {
        for (state in State.entries) desk.put(state, state.name, 1)
        room.refresh()
        for (task in room.tasks) room.remove(task)
        assertEquals("what an agent works on is stopped, not deleted, and a state of tomorrow may be work", setOf(State.NEEDS_YOU, State.WORKING, State.OTHER), room.tasks.map { it.state }.toSet())
        assertTrue(room.leaving.isEmpty())
    }

    @Test fun anOldComputerAndABrokenLineAreTwoThings() = runBlocking {
        desk.put(State.WORKING, "a", 1)
        room.refresh()
        desk.isGone = true
        room.refresh()
        assertEquals(Phase.OLD, room.phase)
        assertEquals("the last reading stays", 1, room.tasks.size)
        assertNull("nobody has answered", room.fault)
        val read = room.readAtMs
        assertTrue("it has the time at which it was read", read != null)
        val busy = Notice(R.string.computer_is_busy)
        for (gone in listOf(TasksRead.Lost(busy), TasksRead.Unasked)) {
            desk.gone = gone
            room.refresh()
            assertEquals("$gone", listOf(Phase.OLD, busy, read), listOf(room.phase, room.fault, room.readAtMs))
        }
        desk.isOld = true
        room.refresh()
        assertEquals(Phase.OLD_HOST, room.phase)
        assertTrue(room.tasks.isEmpty())
    }

    /** A page that draws a list falls when one task stands in it twice. */
    @Test fun aTaskStandsInTheListOnce() = runBlocking {
        val id = "9b8c7d6e-5f40-4132-8a9b-0c1d2e3f4051"
        for (one in listOf(id, id.uppercase(), "other")) desk.tasks[one] = Task(one, "p", "text of $one", State.WORKING, null, null, 1, 1, null, false)
        room.refresh()
        assertEquals(listOf(id, "other"), room.tasks.map { it.id })
    }

    @Test fun anOlderReadingNeverReplacesANewerOne() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        desk.hold = gate
        val slow = launch { room.refresh() } // it has read an empty list
        yield()
        desk.hold = null
        desk.put(State.WORKING, "new", 1)
        room.refresh()
        gate.complete(Unit)
        slow.join()
        assertEquals(listOf("new"), room.tasks.map { it.text })
    }

    /** The list was made before the tap, and comes behind the answer to it. */
    @Test fun anOlderListDoesNotTakeAwayTheTaskThatWasJustGiven() = runBlocking {
        room.refresh()
        val gate = CompletableDeferred<Unit>()
        desk.hold = gate
        val slow = launch { room.refresh() }
        yield()
        desk.hold = null
        assertTrue(room.give("build it", "p"))
        gate.complete(Unit)
        slow.join()
        assertEquals(listOf("build it"), room.tasks.map { it.text })
    }

    @Test fun anOlderListDoesNotBringBackTheTaskThatWasJustTakenBack() = runBlocking {
        desk.put(State.WAITING, "not this one", 1)
        room.refresh()
        val gate = CompletableDeferred<Unit>()
        desk.hold = gate
        val slow = launch { room.refresh() }
        yield()
        val next = CompletableDeferred<Unit>()
        desk.hold = next
        val taking = launch { room.remove(room.tasks.single()) }
        while (room.tasks.isNotEmpty()) yield()
        gate.complete(Unit)
        slow.join()
        assertEquals("the reading behind the tap is still on its way", emptyList<String>(), room.tasks.map { it.text })
        next.complete(Unit)
        taking.join()
    }

    // Files with a task

    @Test fun filesGoWithTheTaskAndOnlyWithThisOne() = runBlocking {
        val ids = attached("a.txt", "b.txt", "c.txt")
        assertEquals("no more than the computer takes", listOf("a.txt", "b.txt"), room.files.map { it.name })
        assertTrue(room.give("build it", "p"))
        assertTrue(room.files.isEmpty())
        assertTrue(room.give("and now rest", "p"))
        assertEquals(listOf(ids, emptyList()), desk.went)
        assertEquals("an agent reads them now", emptyList<UUID>(), desk.forgotten)
    }

    /** An older computer would start the task without its files and not say so. */
    @Test fun aComputerThatDoesNotSayItGetsNoFileWithATask() = runBlocking {
        assertFalse("nobody has said yet that files are taken", room.takesFiles)
        for (limits in listOf(FileLimits(mapOf(FileKind.TEXT to 1_000L), 4), null)) {
            desk.limits = limits
            assertTrue(room.askForFiles())
            assertEquals(false to 0, room.takesFiles to room.placesLeft)
            room.attach("a.txt")
            assertTrue(room.files.isEmpty())
        }
        desk.limits = FileLimits(mapOf(FileKind.TEXT to 1_000L), 4, withTasks = true)
        room.askForFiles()
        assertEquals(true to 4, room.takesFiles to room.placesLeft)
        desk.isGone = true
        assertFalse("it is asked again", room.askForFiles())
        assertTrue("a broken line has said nothing", room.takesFiles)
    }

    /** They were chosen before Android ended the app, and now the computer takes none: the person hears of it. */
    @Test fun whatTheComputerDoesNotTakeIsSaid() = runBlocking {
        desk.limits = null
        room.askForFiles()
        val all = listOf(Picked("a.txt"), Picked("b.txt"))
        room.attach(*all.toTypedArray())
        assertEquals(2 to 0, room.leftOut)
        assertEquals("nothing is even read", listOf(0, 0) to emptyList<Attachment>(), all.map { it.reads } to room.files)
        assertTrue("the words can go alone", room.canGive("build it"))
    }

    /** The page of the documents knows no limit, and the person can come from it twice. */
    @Test fun whoComesLastHasNoPlace() = runBlocking {
        val hold = CompletableDeferred<Unit>()
        val first = launch { room.bring(listOf(Picked("a.txt"))) }
        val second = launch { room.bring(listOf(Picked("b.txt", held = hold), Picked("c.txt")), more = 3) }
        while (room.files.size < 3) yield()
        assertEquals("nobody knows yet how many go", listOf("a.txt", "b.txt", "c.txt"), room.files.map { it.name })
        room.isShown = true
        room.askForFiles()
        Snapshot.sendApplyNotifications()
        first.join()
        while (room.leftOut == null) yield()
        assertEquals("those that were only counted are out as well", 4 to 2, room.leftOut)
        assertEquals(listOf("a.txt" to Attachment.State.There, "b.txt" to Attachment.State.Coming), room.seen)
        assertEquals(0, room.placesLeft)
        hold.complete(Unit)
        second.join()
        assertTrue(room.canGive("build it"))
    }

    /** Each of them has its place from the choice on: reading takes a moment, and longer when it comes down from the cloud. */
    @Test fun theTaskWaitsForEveryFileThatWasChosen() = runBlocking {
        room.askForFiles()
        val hold = CompletableDeferred<Unit>()
        val way = launch { room.attach(Picked("a.txt", held = hold), Picked("b.txt")) }
        yield()
        assertEquals(listOf("a.txt" to Attachment.State.Coming, "b.txt" to Attachment.State.Coming), room.seen)
        assertEquals("nobody would say that it went without them", false to 0, room.give("build it", "p") to desk.calls.size)
        hold.complete(Unit)
        way.join()
        assertTrue(room.give("build it", "p"))
        assertEquals("both, in the order of the choice", listOf("a.txt", "b.txt").map { it.toByteArray().size } to 2, desk.sizes to desk.went.single().size)
    }

    /** A large photo is drawn anew before it goes. */
    @Test fun theTaskWaitsForAPhotoThatIsStillBeingDrawn() = runBlocking {
        val photo = byteArrayOf(-1, -40, -1, 1)
        val drawn = CompletableDeferred<Unit>()
        desk.limits = FileLimits(mapOf(FileKind.JPEG to 1_000L), 2, withTasks = true)
        val room = TaskRoom(desk, desk, { drawn.await(); photo }, pauseMs = 0)
        room.askForFiles()
        val way = launch { room.attach(Picked("Photo.jpg", photo, isPhoto = true), Picked("Photo.jpg", photo, isPhoto = true)) }
        repeat(5) { yield() }
        assertFalse("the task would go without it", room.canGive("look at this"))
        room.detach(room.files[0].id)
        drawn.complete(Unit)
        way.join()
        assertEquals("one was taken away while it was drawn", 1 to 1, room.files.size to desk.kept.size)
        assertTrue(room.canGive("look at this"))
    }

    @Test fun whatCannotBeReadIsSaidAndWhatWasTakenAwayIsNotEvenRead() = runBlocking {
        room.askForFiles()
        val hold = CompletableDeferred<Unit>()
        val (bad, away) = listOf(Picked("bad.txt", bytes = null, held = hold), Picked("away.txt"))
        val way = launch { room.attach(bad, away) }
        yield()
        room.detach(room.files[1].id)
        assertFalse(room.isUnread)
        hold.complete(Unit)
        way.join()
        assertEquals(true to 0, room.isUnread to away.reads)
        assertEquals(emptyList<Attachment>() to emptySet<UUID>(), room.files to desk.kept)
        assertTrue(room.canGive("build it"))
        // Nobody asks about one that the person did not want any more.
        room.isUnread = false
        val slow = CompletableDeferred<Unit>()
        val late = launch { room.attach(Picked("bad.txt", bytes = null, held = slow)) }
        yield()
        room.detach(room.files.single().id)
        slow.complete(Unit)
        late.join()
        assertFalse(room.isUnread)
    }

    /** A page without a room that outlives it: nothing stands there for ever. */
    @Test fun whatNobodyReadsAnyMoreDoesNotHoldTheTask() = runBlocking {
        room.askForFiles()
        val way = launch { room.attach(Picked("a.txt"), Picked("b.txt", held = CompletableDeferred())) }
        while (room.files.firstOrNull()?.state != Attachment.State.There) yield()
        way.cancelAndJoin()
        assertEquals(listOf("a.txt" to Attachment.State.There), room.seen)
        assertTrue(room.canGive("build it"))
        room.save()
        assertEquals("but it is said that one is missing", 1, another().notArrived)
    }

    @Test fun theTaskWaitsForItsFiles() = runBlocking {
        room.askForFiles()
        val hold = CompletableDeferred<Unit>()
        desk.hold = hold
        val way = launch { room.attach("a.txt") }
        while (room.files.isEmpty()) yield()
        assertFalse(room.canGive("build it"))
        assertFalse(room.give("build it", "p"))
        assertTrue("it never goes without the photo", desk.calls.isEmpty())
        hold.complete(Unit)
        way.join()
        assertTrue(room.canGive("build it"))
        assertFalse("a file without words is no task", room.canGive(" "))
    }

    @Test fun whatThePersonTakesAwayIsThrownAwayThereToo() = runBlocking {
        val ids = attached("a.txt", "b.txt")
        room.detach(ids[0])
        assertEquals(listOf(ids[0]) to listOf(ids[1]), desk.forgotten to room.files.map { it.id })
    }

    /** While the task is on its way nothing beside it changes. */
    @Test fun nothingIsTakenAwayOrAddedWhileTheTaskGoes() = runBlocking {
        val ids = attached("a.txt")
        val hold = CompletableDeferred<Unit>()
        desk.hold = hold
        val page = launch { room.give("build it", "p") }
        while (desk.calls.isEmpty()) yield()
        assertEquals(0, room.placesLeft)
        room.detach(ids[0])
        val next = Picked("b.txt")
        val late = launch { room.attach(next) }
        repeat(20) { yield() }
        assertEquals(listOf("a.txt" to Attachment.State.There, "b.txt" to Attachment.State.Coming) to 0, room.seen to next.reads)
        hold.complete(Unit)
        page.join()
        assertEquals(listOf(ids) to emptyList<UUID>(), desk.went to desk.forgotten)
        Snapshot.sendApplyNotifications()
        late.join()
        assertEquals("it is for the next task", listOf("b.txt" to Attachment.State.There), room.seen)
    }

    /** The answer was lost: the task may be there, and an agent may be reading the file. */
    @Test fun aFileOfADoubtfulTaskIsNotThrownAway() = runBlocking {
        val ids = attached("a.txt", "b.txt")
        desk.isGone = true
        assertFalse(room.give("build it", "p"))
        assertEquals(Giving.Unsure, room.giving)
        desk.isGone = false
        room.detach(ids[0])
        assertEquals(emptyList<UUID>(), desk.forgotten)
        // The page can go in the middle of the first try: nobody has said yet that the answer was lost.
        room.attach("c.txt")
        val c = room.files.last().id
        val hold = CompletableDeferred<Unit>()
        desk.hold = hold
        val before = desk.calls.size
        val page = launch { room.give("build it", "p") }
        while (desk.calls.size == before) yield()
        page.cancelAndJoin()
        desk.hold = null
        room.detach(c)
        assertEquals(emptyList<UUID>(), desk.forgotten)
    }

    @Test fun otherFilesAreAnotherTask() = runBlocking {
        attached("a.txt")
        desk.isGone = true
        repeat(2) { room.give("build it", "p") }
        desk.isGone = false
        room.attach("b.txt")
        room.give("build it", "p")
        assertEquals(7, desk.calls.size)
        assertEquals(1, desk.calls.take(6).distinct().size)
        assertFalse("the computer refuses the same id with other files", desk.calls[0] == desk.calls[6])
    }

    @Test fun aFileThatIsGoneStartsNothingAndIsChosenAnew() = runBlocking {
        attached("a.txt")
        desk.kept.clear()
        assertFalse(room.give("build it", "p"))
        assertEquals(Giving.Failed(GiveResult.NoFile), room.giving)
        assertEquals(listOf(Attachment.State.Lost), room.files.map { it.state })
        assertFalse("never by accident without it", room.canGive("build it"))
        room.detach(room.files[0].id)
        assertEquals(Giving.Ready, room.giving)
        room.attach("a.txt")
        assertTrue(room.give("build it", "p"))
    }

    private val TaskRoom.all get() = Triple(text, files.map { it.name }, chosen)

    /** Only Android: a task that is being written lives like a message. */
    @Test fun whatWasWrittenComesBackIntoANewRoomOfThisComputer() = runBlocking {
        desk.set("a", "p")
        room.refresh()
        room.begin("p")
        room.save()
        assertEquals("an empty page leaves nothing behind", false, File(place.root, "studio").exists())
        val ids = attached("a.txt")
        room.text = "build it with /clear"
        room.hasPasted(listOf("/clear"))
        room.save()
        val next = another()
        assertEquals(Triple("build it with /clear", listOf("a.txt"), "p") to listOf("/clear"), next.all to next.pasted)
        assertEquals("the same file at the computer, and nothing is missing", Triple(ids[0], Attachment.State.There, 0), Triple(next.files[0].id, next.files[0].state, next.notArrived))
        assertEquals("it is not at another computer", Triple("", emptyList<String>(), null), another("barn").all)
        next.refresh()
        next.begin("a")
        assertEquals("what was written for a folder stays with it", "p", next.target?.id)
        assertTrue(next.give(next.text, "p"))
        assertEquals(listOf(ids), desk.went)
        assertEquals("what was given is not there once more", Triple("", emptyList<String>(), null) to emptyList<String>(), another().let { it.all to it.pasted })
        next.begin("a")
        assertEquals("and the next one begins where it always does", "a", next.target?.id)
    }

    /** The folder has left the list while the app was closed: the words do not go to another one by themselves. */
    @Test fun wordsForAFolderThatIsGoneWaitForThePerson() = runBlocking {
        desk.set("a", "p")
        room.refresh()
        room.choose("p")
        room.text = "build it"
        room.save()
        desk.set("a")
        val next = another()
        next.refresh()
        next.begin("a")
        assertNull(next.target)
        next.choose("a")
        assertEquals("a", next.target?.id)
    }

    /** Words from another app wait for the page, also when the app ends before it is there. */
    @Test fun whatWasHandedOverIsNotLostBeforeThePageIsThere() {
        room.text = "Please"
        room.takes("look at this", emptyList(), 0)
        val next = another()
        assertEquals("the page opens for them", "Please" to true, next.text to next.wantsNew)
        next.begins()
        assertEquals("Please\nlook at this", next.text)
        room.begins()
        room.save()
        assertEquals("once", "Please\nlook at this" to "Please\nlook at this", room.text to another().text)
    }

    /** Two lines from another app, and the person takes the first one away: before the page, on it, and after the app was ended. */
    @Test fun aCommandFromOutsideStaysOneThatNobodyTyped() = runBlocking {
        fun TaskRoom.leaves(words: String) = Pasted.leaving(words, pasted)
        room.takes("Note:\n!rm x", emptyList(), 0)
        assertEquals("the page was not there yet", "> !rm x", another().let { it.begins(); it.leaves("!rm x") })
        room.begins()
        assertEquals("> !rm x", room.leaves("!rm x"))
        room.text = "!rm x"
        desk.isGone = true
        assertFalse(room.give(room.leaves(room.text), "p"))
        val next = another()
        assertEquals("the doubt is about these words, and they leave as before", Giving.Unsure to "> !rm x", next.giving to next.leaves(next.text))
        desk.isGone = false
        next.takes("see /clear", emptyList(), 0)
        assertTrue(next.give(next.leaves(next.text), "p"))
        assertEquals("one task", 1, desk.calls.distinct().size)
        assertEquals("what is typed after it is typed", "!rm x", next.leaves("!rm x"))
        next.begins()
        assertEquals("what came meanwhile stays", "see /clear" to "> /clear", next.text to next.leaves("/clear"))
    }

    /** The app ends while one task is on its way and the words for another one wait. Both in one field, nobody would hear that the first may have been made. */
    @Test fun wordsThatWaitDoNotHideADoubt() = runBlocking {
        room.text = "one"
        val hold = CompletableDeferred<Unit>()
        desk.hold = hold
        val page = launch { room.give("one", "p") }
        while (desk.calls.isEmpty()) yield()
        room.takes("two", emptyList(), 0)
        val next = another()
        page.cancelAndJoin()
        desk.hold = null
        assertEquals(Triple("one", Giving.Unsure, true), Triple(next.text, next.giving, next.holdsMore))
        assertTrue(next.give("one", "p"))
        assertEquals("one task", 1 to 1, desk.calls.distinct().size to desk.tasks.size)
        next.settles()
        next.begins()
        next.save()
        assertEquals("two" to "two", next.text to another().text)
    }

    @Test fun whatCouldNotBeSavedIsSaid() {
        val folder = File(place.root, "studio").apply { writeText("no folder") }
        room.text = "build it"
        room.save()
        assertTrue(room.isNotSaved)
        assertTrue(folder.delete())
        room.save()
        assertEquals(false to "build it", room.isNotSaved to another().text)
    }

    /** Its number is all that keeps a second try from making a second task, so nothing leaves before it is on the disk. */
    @Test fun aTaskThatCannotBeNotedIsNotGiven() = runBlocking {
        val folder = File(place.root, "studio").apply { writeText("no folder") }
        room.text = "build it"
        assertFalse(room.give("build it", "p"))
        assertEquals("nothing went out", 0, desk.calls.size)
        assertEquals(Giving.Failed(GiveResult.NotKept) to "build it", room.giving to room.text)
        assertTrue(folder.delete())
        assertTrue("and once it can be saved it goes", room.give("build it", "p"))
        assertEquals(1 to false, desk.calls.size to room.isNotSaved)
        assertTrue("a room without a place to write still gives", TaskRoom(desk, desk, pauseMs = 0).give("paint it", "p"))
    }

    /** The first try stands on the disk with its number, and it may have been made: nobody says that it was not. */
    @Test fun aSecondTryOfWhatIsNotedGoesAlsoWithAFullDisk() = runBlocking {
        room.text = "build it"
        desk.isGone = true
        assertFalse(room.give("build it", "p"))
        assertEquals(Giving.Unsure, room.giving)
        val folder = File(place.root, "studio")
        assertTrue(folder.deleteRecursively())
        folder.writeText("no folder")
        desk.isGone = false
        // Words from another app cannot be saved now. That is no reason to hold back a number that is.
        room.takes("more", emptyList(), 0)
        assertTrue(room.isNotSaved)
        val before = desk.calls.size
        assertTrue(room.give("build it", "p"))
        assertEquals("the same number", 1 to 1, desk.calls.size - before to desk.calls.distinct().size)
    }

    /** A turn of the phone makes the page anew and not the room: the file is still being read, and nobody has lost anything. */
    @Test fun aTurnOfThePhoneIsNoEndOfTheApp() = runBlocking {
        room.askForFiles()
        val hold = CompletableDeferred<Unit>()
        val way = launch { room.attach(Picked("a.txt", held = hold)) }
        yield()
        room.save()
        assertEquals(listOf("a.txt" to Attachment.State.Coming) to 0, room.seen to room.notArrived)
        hold.complete(Unit)
        way.join()
        assertEquals(listOf("a.txt" to Attachment.State.There), room.seen)
    }

    /** Android has thrown away what the phone had read. The person learns that something is missing beside the words. */
    @Test fun whatHadNotArrivedIsCounted() = runBlocking {
        attached("a.txt")
        val held = List(2) { CompletableDeferred<Unit>() }
        desk.hold = held[0]
        desk.limits = FileLimits(mapOf(FileKind.TEXT to 1_000L), 4, withTasks = true)
        room.askForFiles()
        val way = launch { room.attach(Picked("b.txt"), Picked("c.txt", held = held[1])) }
        while (room.files.none { it.state == Attachment.State.Going }) yield()
        room.basket.expect(listOf(FileBasket.About("large.txt", isPhoto = false))).let { ids -> room.basket.attach(ByteArray(2_000) { 'x'.code.toByte() }, ids.single(), isPhoto = false) }
        assertEquals(Attachment.State.Failed(PutResult.TooLong), room.files.last().state)
        room.save()
        val next = another()
        assertEquals("one was on its way and one was not even read; the one that is too large would not go a second time either", listOf("a.txt") to 2, next.files.map { it.name } to next.notArrived)
        next.save()
        assertEquals("nobody has read it yet", 2, another().notArrived)
        next.notArrived = 0
        next.save()
        assertEquals("once", 0, another().notArrived)
        way.cancelAndJoin()
    }

    /** Words, files and the name of the task belong together: under another name the same words would be made twice. */
    @Test fun aDoubtOutlivesTheApp() = runBlocking {
        val ids = attached("a.txt")
        desk.lost = 9
        desk.isGone = false
        room.text = "build it"
        // In the middle of the first try, and after it: the computer may have made it both times.
        val hold = CompletableDeferred<Unit>()
        desk.hold = hold
        val page = launch { room.give("build it", "p") }
        while (desk.calls.isEmpty()) yield()
        val early = another()
        page.cancelAndJoin()
        desk.hold = null
        assertEquals(Giving.Unsure, room.giving)
        val late = another()
        another().let { it.detach(ids[0]); assertEquals("an agent may be reading it", emptyList<UUID>(), desk.forgotten) }
        desk.lost = 0
        for (next in listOf(early, late)) {
            assertEquals(Giving.Unsure to "build it", next.giving to next.text)
            assertTrue(next.give("build it", "p"))
        }
        assertEquals("one task", 1 to 1, desk.calls.distinct().size to desk.tasks.size)
        assertEquals("without a doubt the same words are a new task", Giving.Ready, another().giving)
    }

    /** The person wrote on after the answer was lost. That is another task, until the words are the old ones again. */
    @Test fun aDoubtIsAboutItsOwnWords() = runBlocking {
        desk.isGone = true
        room.text = "build it"
        assertFalse(room.give("build it", "p"))
        room.text = "build it well"
        room.forgetRefusal()
        room.save()
        desk.isGone = false
        val next = another()
        assertEquals(Giving.Ready to "build it well", next.giving to next.text)
        assertTrue(next.give("build it", "p"))
        assertEquals("the old words have the old name", 1, desk.calls.distinct().size)
    }

    /** After the answer was lost the person has chosen another folder, or has taken the file away. That is another task too, and no page may call it the same one. */
    @Test fun aDoubtIsAboutItsOwnFolderAndFiles() = runBlocking {
        val ids = attached("a.txt")
        desk.isGone = true
        room.text = "build it"
        room.choose("p")
        assertFalse(room.give("build it", "p"))
        fun next() = another().run { giving to text }
        assertEquals("as it was", Giving.Unsure to "build it", next())
        room.choose("q")
        room.save()
        assertEquals("for another folder", Giving.Ready to "build it", next())
        room.choose("p")
        room.save()
        assertEquals("and back", Giving.Unsure to "build it", next())
        room.detach(ids[0])
        room.save()
        assertEquals("without its file", Giving.Ready to "build it", next())
    }

    /** Shared while nobody knows whether the last task was made. They have no row yet, and the app may end before they get one. */
    @Test fun filesThatWaitForADoubtAreCounted() = runBlocking {
        val room = TaskRoom(desk, desk, pauseMs = 0, scope = this, memory = TalkMemory(File(place.root, "studio")))
        room.askForFiles()
        room.isShown = true
        room.text = "one"
        desk.isGone = true
        assertFalse(room.give("one", "p"))
        room.takes("", listOf(Picked("a.txt"), Picked("b.txt")), 0)
        assertEquals("a row would stop the second try", emptyList<Any>() to true, room.seen to room.canGive("one"))
        room.leaves()
        assertTrue("the page still opens for them", room.wantsNew)
        assertEquals("the next start says it", Giving.Unsure to 2, another().let { it.giving to it.notArrived })
        desk.isGone = false
        assertTrue(room.give("one", "p"))
        while (room.seen.count { it.second == Attachment.State.There } < 2) { Snapshot.sendApplyNotifications(); yield() }
        room.save()
        assertEquals("they are there, and nothing is missing", listOf("a.txt", "b.txt") to 0, another().let { next -> next.files.map { it.name } to next.notArrived })
    }

    /** Only Android: the page of the photos lies before the app, so the door closes and the page goes while the person chooses. */
    @Test fun whatWasChosenWaitsForTheDoorAndThePage() = runBlocking {
        // Each time all is there but one thing, or nobody would see which of them it waits for.
        for (missing in listOf("the door", "the page", "the word of the computer")) {
            var isOpen by mutableStateOf(missing != "the door")
            val room = TaskRoom(desk, desk, pauseMs = 0) { isOpen }
            room.isShown = missing != "the page"
            if (missing != "the word of the computer") room.askForFiles()
            val file = Picked("a.txt")
            val way = launch { room.bring(listOf(file)) }
            repeat(20) { yield() }
            assertEquals("it waits for $missing", listOf("a.txt" to Attachment.State.Coming) to 0, room.seen to file.reads)
            isOpen = true
            room.isShown = true
            room.askForFiles()
            Snapshot.sendApplyNotifications()
            way.join()
            assertEquals(listOf("a.txt" to Attachment.State.There) to 1, room.seen to file.reads)
        }
    }

    @Test fun everyAnswerHasItsMeaning() {
        fun reply(name: String): Reply {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
            return Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())
        }
        assertTrue(GiveResult.of(reply("task-new")) is GiveResult.Given)
        assertEquals(GiveResult.NoProject, GiveResult.of(reply("no-project")))
        assertEquals(GiveResult.NoFile, GiveResult.of(reply("no-file")))
        assertEquals(GiveResult.TooMany, GiveResult.of(reply("too-many")))
        assertEquals("it did answer: nothing was kept", GiveResult.NoClaude, GiveResult.of(reply("no-claude")))
        assertEquals(GiveResult.BadText, GiveResult.of(reply("bad-text")))
        assertEquals("nothing was kept, and asking again does not help", GiveResult.BadText, GiveResult.of(reply("bad-request")))
        assertEquals(GiveResult.Clock, GiveResult.of(reply("clock")))
        assertEquals(GiveResult.NotAllowed, GiveResult.of(reply("refused")))
        fun notReady(why: String) = GiveResult.of(Reply.read(409, """{"version":2,"error":"not_ready","why":"$why"}""".toByteArray()))
        assertEquals("only a tap that was too old is certain", listOf(GiveResult.Late, GiveResult.NoAnswer), listOf(notReady("late"), notReady("unknown")))
        assertEquals(GiveResult.NoAnswer, GiveResult.of(reply("busy")))
        assertEquals(RemoveResult.REMOVED, RemoveResult.of(reply("task-drop")))
        assertEquals(RemoveResult.NOT_ALLOWED, RemoveResult.of(reply("refused")))
        assertEquals(RemoveResult.NO_ANSWER, RemoveResult.of(reply("busy")))
    }
}
