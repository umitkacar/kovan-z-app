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
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Duration
import kotlinx.coroutines.MainScope
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
    private val jpeg = byteArrayOf(-1, -40, -1, 1, 2, 3)

    // What lives above the door, as in the model of the app.
    private var reading by mutableStateOf(live)
    private var gate = AppGate(isNeeded = true)
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        val ways = ComputerWays { call ->
            if (call.isFile) puts += call
            if (call.isFile) Reply.read(200, """{"version":2,"file":{"id":"${Regex("id=([^&]+)").find(call.query)!!.groupValues[1]}","name":"Photo.jpg","kind":"jpeg","size":6}}""".toByteArray())
            else reply(if (call.path == "/v2/file") "file-limits" else call.path.removePrefix("/v2/"))
        }
        HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, press = PhotoPress { jpeg }, pauseMs = 1), ways, MainScope()) { gate.isOpen }
    }
    private var asked: ((Boolean) -> Unit)? = null
    private val owner = object : Owner {
        override val asksOnAPageOfItsOwn = false
        override fun ask(answer: (Boolean) -> Unit) { asked = answer }
    }

    private lateinit var shown: ActivityScenario<ComponentActivity>
    @After fun close() = shown.close()
    private fun draw() { shown.onActivity { LookStore(it).look = Look.LIST; it.setContent { HiveTheme { BehindTheDoor(gate, isNeeded = true, owner) { ComputerHive(reading, HiveStory(), null, "test-host", ::room, {}, {}) } } } } }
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
        val asks = chooses("PDF or text")
        shown.onActivity { activity ->
            val files = List(6) { Uri.parse("content://documents/$it.txt") }
            files.forEachIndexed { i, file -> shadowOf(activity.contentResolver).registerInputStream(file, ByteArrayInputStream("text $i".toByteArray())) }
            val all = ClipData.newRawUri("files", files.first()).apply { files.drop(1).forEach { addItem(ClipData.Item(it)) } }
            activity.activityResultRegistry.dispatchResult(asks, Activity.RESULT_OK, Intent().apply { clipData = all })
        }
        shown.moveToState(Lifecycle.State.RESUMED)
        opens()
        phone.waitUntil(20_000) { passes(1); phone.onAllNodesWithText("2 files were left out. At most 4 go with one message.").fetchSemanticsNodes().isNotEmpty() }
        phone.waitUntil(20_000) { passes(1); puts.size >= 4 }
        passes(10)
        assertEquals(listOf("text 0", "text 1", "text 2", "text 3"), puts.map { String(it.body) })
        assertEquals(4, phone.onAllNodesWithTag("file").fetchSemanticsNodes().size)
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
