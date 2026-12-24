package io.github.umitkacar.kovanz.tasks

import io.github.umitkacar.kovanz.contract.Project
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Task
import io.github.umitkacar.kovanz.contract.Task.State
import io.github.umitkacar.kovanz.tasks.TaskRoom.Giving
import io.github.umitkacar.kovanz.tasks.TaskRoom.Phase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The page of the tasks against a small computer that keeps the rules of the real one, case by case as TaskRoomTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class TaskRoomTest {
    private class Desk : TaskWay {
        val tasks = linkedMapOf<String, Task>()
        val calls = mutableListOf<UUID>()
        /** How many answers are lost on the way back, after the task was made. */
        var lost = 0
        var isOld = false
        var isGone = false
        var refusal: GiveResult? = null
        var folders = listOf(Project("p", "garden", "~/work/garden", 1, null, true))
        var hold: CompletableDeferred<Unit>? = null
        fun set(vararg names: String) { folders = names.map { Project(it, it, "~/$it", 0, null, false) } }
        fun put(state: State, text: String, at: Long) = UUID.randomUUID().toString().let { tasks[it] = task(it, "p", text, state, at) }
        private fun task(id: String, project: String, text: String, state: State, at: Long = 0) = Task(id, project, text, state, null, null, at, at, null, false)

        override suspend fun read(): TasksRead {
            val now = if (isOld) TasksRead.OldHost else if (isGone) TasksRead.Lost else TasksRead.Page(tasks.values.toList(), folders)
            hold?.await()
            return now
        }
        override suspend fun give(text: String, project: String, id: UUID): GiveResult {
            calls += id
            refusal?.let { return it }
            if (isGone) return GiveResult.NoAnswer
            if (project != "p") return GiveResult.NoProject
            val task = tasks.getOrPut(id.toString()) { task(id.toString(), project, text, State.WAITING) }
            hold?.await()
            if (lost > 0) { lost -= 1; return GiveResult.NoAnswer }
            return GiveResult.Given(task)
        }
        override suspend fun drop(task: String) = remove(task) { it.canBeDropped }
        override suspend fun forget(task: String) = remove(task) { it.canBeForgotten }
        private fun remove(id: String, may: (Task) -> Boolean): RemoveResult {
            if (tasks[id]?.let(may) != true) return RemoveResult.UNDERWAY
            tasks.remove(id)
            return RemoveResult.REMOVED
        }
    }

    private val desk = Desk()
    private val room = TaskRoom(desk, pauseMs = 0)

    @Test fun theGroupsStandInTheOrderInWhichAPersonNeedsThem() = runBlocking {
        assertEquals(Phase.STARTING, room.phase)
        listOf(State.DONE, State.WAITING, State.UNKNOWN, State.WORKING, State.NEEDS_YOU, State.OTHER).forEachIndexed { n, state -> desk.put(state, "$n", n.toLong()) }
        room.refresh()
        assertEquals(Phase.LIVE, room.phase)
        assertEquals(listOf(State.NEEDS_YOU, State.WORKING, State.WAITING, State.DONE), room.groups.map { it.first })
        assertEquals("what nobody knows stands with what is over, the newest first", listOf("5", "2", "0"), room.groups.last().second.map { it.text })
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

    @Test fun aClockAfterALostAnswerIsStillADoubt() = runBlocking {
        desk.isGone = true
        room.give("cut the hedge", "p")
        assertEquals(Giving.Unsure, room.giving)
        for (refusal in listOf(GiveResult.Clock, GiveResult.NotAllowed)) {
            desk.refusal = refusal
            room.give("cut the hedge", "p")
            assertEquals("it may have been made before", Giving.Unsure, room.giving)
        }
        assertEquals(1, desk.calls.distinct().size)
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
        assertTrue("a sign is one letter, however it is stored", TaskRoom.canGive("🐝".repeat(TaskRoom.LONGEST)))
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

    @Test fun everyAnswerHasItsMeaning() {
        fun reply(name: String): Reply {
            val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "$name.json").readText()).getJSONObject("reply")
            return Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())
        }
        assertTrue(GiveResult.of(reply("task-new")) is GiveResult.Given)
        assertEquals(GiveResult.NoProject, GiveResult.of(reply("no-project")))
        assertEquals(GiveResult.TooMany, GiveResult.of(reply("too-many")))
        assertEquals("it did answer: nothing was kept", GiveResult.NoClaude, GiveResult.of(reply("no-claude")))
        assertEquals(GiveResult.BadText, GiveResult.of(reply("bad-text")))
        assertEquals("nothing was kept, and asking again does not help", GiveResult.BadText, GiveResult.of(reply("bad-request")))
        assertEquals(GiveResult.Clock, GiveResult.of(reply("clock")))
        assertEquals(GiveResult.NotAllowed, GiveResult.of(reply("refused")))
        assertEquals(GiveResult.NoAnswer, GiveResult.of(reply("busy")))
        assertEquals(RemoveResult.REMOVED, RemoveResult.of(reply("task-drop")))
        assertEquals(RemoveResult.NOT_ALLOWED, RemoveResult.of(reply("refused")))
        assertEquals(RemoveResult.NO_ANSWER, RemoveResult.of(reply("busy")))
    }
}
