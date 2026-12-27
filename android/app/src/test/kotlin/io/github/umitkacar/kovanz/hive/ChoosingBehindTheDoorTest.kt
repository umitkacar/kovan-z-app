package io.github.umitkacar.kovanz.hive

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.joy.AppGate
import io.github.umitkacar.kovanz.joy.BehindTheDoor
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.PhotoPress
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import io.github.umitkacar.kovanz.tasks.TaskRoom
import io.github.umitkacar.kovanz.tasks.TasksPage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The page of the system for a photo lies before the app, so the door closes while the person chooses. The photo and the words
 * that were written have to be there when the owner opens the door again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class ChoosingBehindTheDoorTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createEmptyComposeRule()
    private fun reply(name: String) = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply")
        .let { Reply.read(it.getInt("status"), it.getJSONObject("body").toString().toByteArray()) }
    private val live = HiveReading().read(Session.all(reply("agents")), 1797801049282)
    private val puts = mutableListOf<Call>()
    /** Until then a file is on its way to the computer. */
    private var arrival: CompletableDeferred<Unit>? = null
    private val jpeg = byteArrayOf(-1, -40, -1, 1, 2, 3)

    // What lives above the door, as in the model of the app.
    private var reading by mutableStateOf(live)
    private var gate = AppGate(isNeeded = true)
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private val given = mutableListOf<Call>()
    private val ways = ComputerWays { call ->
        val isGiving = call.path == "/v2/tasks" && call.method == "POST"
        if (call.isFile) puts += call
        if (isGiving) given += call
        if (call.isFile) arrival?.await()
        if (call.isFile) Reply.read(200, """{"version":2,"file":{"id":"${Regex("id=([^&]+)").find(call.query)!!.groupValues[1]}","name":"Photo.jpg","kind":"jpeg","size":6}}""".toByteArray())
        else reply(if (isGiving) "task-new" else if (call.path == "/v2/file") "file-limits" else call.path.removePrefix("/v2/"))
    }
    private fun aRoomForTasks() = TaskRoom(ways, ways, { jpeg }, pauseMs = 1, scope = MainScope(), memory = TalkMemory(File(place.root, "tasks"))) { gate.isOpen }
    private lateinit var tasks: TaskRoom
    @Before fun begins() { tasks = aRoomForTasks() }
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, press = PhotoPress { jpeg }, pauseMs = 1), ways, MainScope()) { gate.isOpen }
    }
    private var asked: ((Boolean) -> Unit)? = null
    private val owner = object : Owner {
        override val asksOnAPageOfItsOwn = false
        override fun ask(answer: (Boolean) -> Unit) { asked = answer }
    }

    private lateinit var shown: ActivityScenario<ComponentActivity>
    @After fun close() = shown.close()
    private fun draw() { shown.onActivity { LookStore(it).look = Look.LIST; it.setContent { HiveTheme { BehindTheDoor(gate, isNeeded = true, owner) { ComputerHive(reading, HiveStory(), null, "test-host", ::room, {}, {}, tasks = { open, close -> TasksPage(tasks, reading, true, null, {}, open, close) }) } } } } }
    private fun opens() { phone.waitForIdle(); shown.onActivity { asked!!(true) }; phone.waitForIdle() }
    private fun waitsFor(tag: String) = phone.waitUntil(20_000) { passes(1); phone.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    private fun passes(times: Int) = repeat(times) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); phone.waitForIdle() }

    /** Up to the moment in which the page of the system for a photo is in front. Gives back the number of the question to it. */
    private fun chooses(what: String = "Photos"): Int {
        shown = ActivityScenario.launch(ComponentActivity::class.java)
        draw()
        opens()
        phone.onNodeWithText("work %0").performClick()
        waitsFor("clip")
        phone.onNodeWithTag("field").performTextInput("Look at this")
        phone.onNodeWithTag("clip").performClick()
        return leavesFor(what)
    }
    private fun choosesForATask(what: String = "Photos"): Int {
        shown = ActivityScenario.launch(ComponentActivity::class.java)
        draw()
        opens()
        phone.onNodeWithText("Tasks").performClick()
        waitsFor("new")
        phone.onNodeWithText("New task").performClick()
        waitsFor("add")
        phone.onNodeWithTag("text").performTextInput("Look at this")
        phone.onNodeWithTag("add").performClick()
        return leavesFor(what)
    }
    private fun leavesFor(what: String): Int {
        phone.onNodeWithText(what).performClick()
        phone.waitForIdle()
        var asks = -1
        shown.onActivity { asks = shadowOf(it).nextStartedActivityForResult.requestCode }
        shown.moveToState(Lifecycle.State.CREATED)
        return asks
    }
    private fun chosen(asks: Int, canBeRead: Boolean = true) {
        shown.onActivity {
            val photo = Uri.parse("content://photos/1")
            shadowOf(it.contentResolver).registerInputStream(photo, if (canBeRead) ByteArrayInputStream(jpeg) else object : InputStream() { override fun read(): Int = throw IOException() })
            it.activityResultRegistry.dispatchResult(asks, Activity.RESULT_OK, Intent().setData(photo))
        }
        shown.moveToState(Lifecycle.State.RESUMED)
        phone.waitForIdle()
    }
    private fun photoAndWordsAreThere() {
        waitsFor("file")
        phone.waitUntil(20_000) { passes(1); puts.isNotEmpty() }
        passes(10)
        assertEquals("it goes once", 1, puts.size)
        assertArrayEquals(jpeg, puts.single().body)
        assertEquals(1, phone.onAllNodesWithTag("file").fetchSemanticsNodes().size)
        phone.onNodeWithText("Look at this").assertExists()
    }

    @Test fun thePhotoComesInWhenTheDoorOpens() {
        val asks = chooses()
        chosen(asks)
        phone.onNodeWithText("The hive is closed").assertExists()
        passes(4)
        assertEquals("nothing goes out from behind the door", 0, puts.size)
        opens()
        photoAndWordsAreThere()
    }

    @Test fun aPhotoThatCannotBeReadIsNamedWhenTheDoorOpens() {
        val asks = chooses()
        chosen(asks, canBeRead = false)
        opens()
        phone.waitUntil(20_000) { passes(1); phone.onAllNodesWithText("This file cannot be read").fetchSemanticsNodes().isNotEmpty() }
        phone.onNodeWithText("OK").performClick()
        passes(2)
        phone.onNodeWithText("This file cannot be read").assertDoesNotExist()
        phone.onNodeWithText("Look at this").assertExists()
        assertEquals(0, puts.size)
    }

    /** The page for documents knows no limit. So many go as have a place, the first ones, and the person hears of the others. */
    @Test fun moreFilesThanPlacesAreCounted() {
        val asks = chooses("Photo, PDF or text")
        shown.onActivity { activity ->
            val files = List(6) { Uri.parse("content://documents/$it.txt") }
            files.forEachIndexed { i, file -> shadowOf(activity.contentResolver).registerInputStream(file, ByteArrayInputStream("text $i".toByteArray())) }
            val all = ClipData.newRawUri("files", files.first()).apply { files.drop(1).forEach { addItem(ClipData.Item(it)) } }
            activity.activityResultRegistry.dispatchResult(asks, Activity.RESULT_OK, Intent().apply { clipData = all })
        }
        shown.moveToState(Lifecycle.State.RESUMED)
        opens()
        phone.waitUntil(20_000) { passes(1); phone.onAllNodesWithText("2 files were left out. At most 4 can go at once.").fetchSemanticsNodes().isNotEmpty() }
        phone.waitUntil(20_000) { passes(1); puts.size >= 4 }
        passes(10)
        assertEquals(listOf("text 0", "text 1", "text 2", "text 3"), puts.map { String(it.body) })
        assertEquals(4, phone.onAllNodesWithTag("file").fetchSemanticsNodes().size)
    }

    /** The same way from a new task: its page is taken away by the door as well, and the task goes with the photo. */
    @Test fun aPhotoForATaskComesInWhenTheDoorOpens() {
        val asks = choosesForATask()
        chosen(asks)
        passes(4)
        assertEquals("nothing goes out from behind the door", 0, puts.size)
        opens()
        photoAndWordsAreThere()
        goesWithTheTask()
    }

    /** They go one after the other: the first one is there while the second one is still being read. */
    @Test fun theTaskWaitsForEveryFileThatWasChosen() {
        val asks = choosesForATask("Photo, PDF or text")
        val second = CountDownLatch(1)
        shown.onActivity { activity ->
            val files = List(2) { Uri.parse("content://documents/$it.txt") }
            shadowOf(activity.contentResolver).registerInputStream(files[0], ByteArrayInputStream("text 0".toByteArray()))
            shadowOf(activity.contentResolver).registerInputStream(files[1], object : ByteArrayInputStream("text 1".toByteArray()) {
                override fun read(b: ByteArray, off: Int, len: Int): Int { second.await(); return super.read(b, off, len) }
            })
            val all = ClipData.newRawUri("files", files.first()).apply { addItem(ClipData.Item(files[1])) }
            activity.activityResultRegistry.dispatchResult(asks, Activity.RESULT_OK, Intent().apply { clipData = all })
        }
        shown.moveToState(Lifecycle.State.RESUMED)
        opens()
        try {
            waitsFor("file")
            phone.waitUntil(20_000) { passes(1); puts.isNotEmpty() }
            passes(10)
            assertEquals(1, phone.onAllNodesWithText("The phone is reading it", useUnmergedTree = true).fetchSemanticsNodes().size)
            phone.onNodeWithText("Give the task").performClick()
            passes(4)
            assertEquals("the task went with one of two files", 0, given.size)
        } finally { second.countDown() }
        phone.waitUntil(20_000) { passes(1); puts.size == 2 }
    }

    /** Leaving the page ends nothing: a photo that is on its way arrives, and stands beside the words when the person comes back. */
    @Test fun aPhotoOnItsWayOutlivesThePage() {
        val hold = CompletableDeferred<Unit>()
        arrival = hold
        val asks = choosesForATask()
        chosen(asks)
        opens()
        phone.waitUntil(20_000) { passes(1); puts.isNotEmpty() }
        phone.onNodeWithContentDescription("Back").performClick()
        passes(2)
        phone.onAllNodesWithTag("file").assertCountEquals(0)
        hold.complete(Unit)
        passes(4)
        phone.onNodeWithText("New task").performClick()
        waitsFor("file")
        phone.onNodeWithText("On the computer", useUnmergedTree = true).assertExists()
        assertEquals("it went once", 1, puts.size)
    }

    @Test fun aPhotoForATaskComesInAfterTheAppWasEnded() {
        val asks = choosesForATask()
        shown.recreate()
        tasks = aRoomForTasks()
        gate = AppGate(isNeeded = true)
        draw()
        chosen(asks)
        opens()
        photoAndWordsAreThere()
        goesWithTheTask()
    }
    private fun goesWithTheTask() {
        phone.onNodeWithText("Give the task").performClick()
        phone.waitUntil(20_000) { passes(1); given.isNotEmpty() }
        val id = Regex("id=([^&]+)").find(puts.single().query)!!.groupValues[1]
        assertTrue(String(given.single().body), String(given.single().body).contains("\"files\":[\"$id\"]"))
    }

    /** A phone with little memory ends the app while the person looks at photos. Only what Android keeps and what was written down is left. */
    @Test fun thePhotoAndTheWordsComeBackAfterTheAppWasEnded() {
        val asks = chooses()
        shown.recreate()
        rooms.clear()
        gate = AppGate(isNeeded = true)
        reading = HiveReading()
        draw()
        chosen(asks)
        opens()
        passes(2)
        assertEquals("she was not read yet", emptyList<Any>(), phone.onAllNodesWithText("Look at this").fetchSemanticsNodes())
        phone.runOnIdle { reading = live }
        photoAndWordsAreThere()
    }
}
