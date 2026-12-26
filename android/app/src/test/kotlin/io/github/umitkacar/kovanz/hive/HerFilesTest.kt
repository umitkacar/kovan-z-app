package io.github.umitkacar.kovanz.hive

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.joy.AppGate
import io.github.umitkacar.kovanz.joy.BehindTheDoor
import io.github.umitkacar.kovanz.joy.Owner
import io.github.umitkacar.kovanz.link.Answer
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.talk.HerRoom
import io.github.umitkacar.kovanz.talk.PdfReader
import io.github.umitkacar.kovanz.talk.TalkMemory
import io.github.umitkacar.kovanz.talk.TalkRoom
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A file from the agent on the pages of a paired computer: its card in the talk, its page, the way out of the app, and the way out of the talk. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class HerFilesTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private fun contract(name: String) = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply")
    private fun reply(name: String, change: (JSONObject) -> Unit = {}): Reply {
        val reply = contract(name)
        change(reply.getJSONObject("body"))
        return Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())
    }
    private val live = HiveReading().read(Session.all(reply("agents")), 1797801049282)
    private var reading by mutableStateOf(live)
    private val asked = mutableListOf<Call>()
    private val id = "9d3c1f0a7b5e4d2c8a6f1e0b3c5d7f92"

    /** What the computer has, and what it hands out. */
    private var name = "notes.txt"
    private var kind = "text"
    private var bytes = "line one\nline two".toByteArray()
    private var status = 200
    private var isForgotten = false
    private var forgets = true
    /** Holds a file on its way. */
    private var comes: CompletableDeferred<Unit>? = null

    private fun talk() = reply("talk") { body ->
        val data = body.getJSONObject("data")
        data.put("given", if (isForgotten) JSONArray() else JSONArray(listOf(data.getJSONArray("given").getJSONObject(0).put("name", name).put("kind", kind).put("size", bytes.size).put("sha256", ComputerWays.digest(bytes)))))
    }
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun room(agent: AgentId) = rooms.getOrPut(agent) {
        val ways = ComputerWays({ call -> asked += call; comes?.await(); Answer(status, bytes) }) { call ->
            asked += call
            when (call.path) {
                "/v2/given/forget" -> if (forgets) { isForgotten = true; Reply.read(200, """{"version":2,"result":"forgotten"}""".toByteArray()) } else Reply.read(502, """{"version":2,"error":"kovan_failed"}""".toByteArray())
                "/v2/talk" -> talk()
                "/v2/file" -> reply("file-limits")
                else -> reply(call.path.removePrefix("/v2/"))
            }
        }
        HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, pauseMs = 1), ways, MainScope())
    }
    private var pages by mutableStateOf(true)

    private fun open(around: @Composable (hive: @Composable () -> Unit) -> Unit = { it() }) {
        LookStore(phone.activity).look = Look.LIST
        phone.setContent { HiveTheme { around { if (pages) ComputerHive(reading, HiveStory().read(live.sessions, 1_000), null, "test-host", ::room, {}, {}) } } }
        phone.onNodeWithText("work %0").performClick()
        waitsFor("Tap to open")
    }
    private fun until(isTrue: () -> Boolean) = phone.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); phone.waitForIdle(); isTrue() }
    private fun waitsFor(text: String) = until { phone.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun passes() = repeat(12) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); phone.waitForIdle() }
    /** The question has to stand on the glass before its moment can pass. */
    private fun settles() { phone.waitForIdle(); phone.mainClock.advanceTimeBy(700); phone.waitForIdle() }
    private fun loads() = asked.count { it.bringsFile }

    @Test fun aTapOpensItAndTheWayBackLeadsToTheTalk() {
        open()
        passes()
        phone.onNodeWithText("notes.txt").assertIsDisplayed()
        assertEquals("nothing of it is loaded before the tap", 0, loads())
        phone.onNodeWithTag("given").performClick()
        waitsFor("line one\nline two")
        assertEquals("id=$id", asked.single { it.bringsFile }.query)
        assertTrue("the talk under it is not read out", phone.onAllNodesWithTag("field").fetchSemanticsNodes().isEmpty())
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithTag("given-page").assertDoesNotExist()
        phone.onNodeWithTag("given").assertIsDisplayed()
        phone.runOnIdle { assertNull("nothing of it stays in the app", rooms.values.single().shelf.shown) }
        assertEquals("nor on the disk", emptyList<File>(), given())
    }
    private fun given() = File(phone.activity.cacheDir, "given").walk().filter { it.isFile }.toList()

    /** The page of the phone gets this one file and the right to read it, and nothing is there before the person asks for it. */
    @Test fun sharingHandsOutThisFileAlone() {
        open()
        phone.onNodeWithTag("given").performClick()
        waitsFor("line one")
        assertEquals(emptyList<File>(), given())
        phone.onNodeWithContentDescription("Share").performClick()
        var chooser: Intent? = null
        until { chooser = chooser ?: shadowOf(phone.activity).nextStartedActivity; chooser != null }
        assertEquals(Intent.ACTION_CHOOSER, chooser!!.action)
        @Suppress("DEPRECATION") val send = chooser!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        @Suppress("DEPRECATION") val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals(listOf(Intent.ACTION_SEND, "text/plain", "${phone.activity.packageName}.given", "notes.txt"), listOf(send.action, send.type, uri.authority, uri.lastPathSegment))
        assertEquals("only to read", Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
        assertEquals("line one\nline two", phone.activity.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) })
        assertEquals("one file", listOf("notes.txt"), given().map { it.name })
    }

    /** What draws a PDF has none of the rights of the app, and no other app reaches it or the shared copy by itself. */
    @Test fun theReaderIsAloneAndNobodyElseComesIn() {
        val packages = phone.activity.packageManager
        val reader = packages.getServiceInfo(ComponentName(phone.activity, PdfReader::class.java), 0)
        assertEquals("isolated", ServiceInfo.FLAG_ISOLATED_PROCESS, reader.flags and ServiceInfo.FLAG_ISOLATED_PROCESS)
        assertFalse(reader.exported)
        val copy = packages.resolveContentProvider("${phone.activity.packageName}.given", 0)!!
        assertEquals("only for the one it is given to", false to true, copy.exported to copy.grantUriPermissions)
    }

    /** The door, or the page of the phone for sharing, takes the pages away. The file that the person looked at is there again. */
    @Test fun theDoorDoesNotEndTheLook() {
        open()
        phone.onNodeWithTag("given").performClick()
        waitsFor("line one")
        phone.runOnIdle { pages = false }
        phone.waitForIdle()
        phone.runOnIdle { pages = true }
        phone.waitForIdle()
        assertEquals("line one\nline two", String(rooms.values.single().shelf.shown!!.bytes))
    }

    /** Its page lies under the door like every other one, and a file that comes while the door is closed is not seen before it opens. */
    @Test fun behindAClosedDoorNothingOfItIsThere() {
        val gate = AppGate(isNeeded = false)
        val owner = object : Owner {
            override val asksOnAPageOfItsOwn = false
            override fun ask(answer: (Boolean) -> Unit) = Unit
        }
        open { hive -> BehindTheDoor(gate, isNeeded = true, owner, hive) }
        fun closes() { phone.runOnIdle { gate.leave(isNeeded = true) }; phone.waitForIdle() }
        fun opens() { phone.runOnIdle { gate.answer(gate.ask(byItself = false)!!, isOwner = true) }; phone.waitForIdle() }
        fun nothingIsThere() {
            phone.onNodeWithTag("given-page").assertDoesNotExist()
            for (words in listOf("line one", "notes.txt")) assertEquals(words, 0, phone.onAllNodes(hasText(words, substring = true)).fetchSemanticsNodes().size)
        }
        phone.onNodeWithTag("given").performClick()
        waitsFor("line one")
        closes()
        nothingIsThere()
        opens()
        waitsFor("line one")
        phone.onNodeWithContentDescription("Back").performClick()
        phone.waitForIdle()
        comes = CompletableDeferred()
        phone.onNodeWithTag("given").performClick()
        until { loads() == 2 }
        closes()
        comes!!.complete(Unit)
        until { rooms.values.single().shelf.shown != null }
        nothingIsThere()
        opens()
        waitsFor("line one")
    }

    @Test fun aLongPressTakesItOutAfterAQuestion() {
        open()
        fun press() = phone.onNodeWithTag("given").performSemanticsAction(SemanticsActions.OnLongClick)
        press()
        waitsFor("Take this file out of the talk?")
        phone.onNodeWithText("Cancel").performClick()
        passes()
        assertEquals(0, asked.count { it.path == "/v2/given/forget" })
        press()
        settles()
        phone.onNodeWithText("Take it out of the talk").performClick()
        until { phone.onAllNodesWithTag("given").fetchSemanticsNodes().isEmpty() }
        assertEquals(id, JSONObject(String(asked.single { it.path == "/v2/given/forget" }.body)).getString("id"))
        assertEquals("a press opens nothing", 0, loads())
    }

    @Test fun whatTheComputerDidNotTakeOutStays() {
        forgets = false
        open()
        phone.onNodeWithTag("given").performSemanticsAction(SemanticsActions.OnLongClick)
        settles()
        phone.onNodeWithText("Take it out of the talk").performClick()
        until { phone.onAllNodes(hasTestTag("given") and hasText("The computer does not answer")).fetchSemanticsNodes().size == 1 }
    }

    @Test fun aFileThatIsGoneSaysSoOnItsCard() {
        open()
        status = 404
        phone.onNodeWithTag("given").performClick()
        waitsFor("This file is not on the computer any more.")
        phone.onNodeWithTag("given-page").assertDoesNotExist()
        status = 200
        phone.onNodeWithTag("given").performClick()
        waitsFor("line one")
    }

    @Test fun aPictureIsDrawnAndBrokenBytesAreCalledSo() {
        kind = "png"
        name = "bee.png"
        bytes = ByteArrayOutputStream().also { Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        open()
        phone.onNodeWithTag("given").performClick()
        until { phone.onAllNodesWithTag("leaf").fetchSemanticsNodes().size == 1 }
        phone.onNodeWithContentDescription("Back").performClick()
        bytes = bytes.copyOf(8) + "no picture".toByteArray()
        passes()
        phone.onNodeWithTag("given").performClick()
        waitsFor("This file could not be opened.")
        phone.onNodeWithContentDescription("Back").performClick()
        bytes = "no picture".toByteArray()
        passes()
        phone.onNodeWithTag("given").performClick()
        waitsFor("The file did not arrive whole. Try again.")
        phone.onNodeWithTag("given-page").assertDoesNotExist()
    }

    @Test fun aKindOfTomorrowHasACardAndNoPage() {
        kind = "film"
        LookStore(phone.activity).look = Look.LIST
        phone.setContent { HiveTheme { ComputerHive(reading, HiveStory().read(live.sessions, 1_000), null, "test-host", ::room, {}, {}) } }
        phone.onNodeWithText("work %0").performClick()
        waitsFor("Something this app cannot show")
        phone.onNodeWithTag("given").performClick()
        passes()
        assertEquals(0, loads())
        assertTrue(phone.onAllNodesWithText("Something this app cannot show").fetchSemanticsNodes().isNotEmpty())
    }
}
