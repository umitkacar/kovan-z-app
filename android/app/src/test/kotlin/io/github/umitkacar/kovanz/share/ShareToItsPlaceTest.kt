package io.github.umitkacar.kovanz.share

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.OpenableColumns
import android.view.DragEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextRange
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.hive.ComputerHive
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.HiveStory
import io.github.umitkacar.kovanz.hive.Look
import io.github.umitkacar.kovanz.hive.LookStore
import io.github.umitkacar.kovanz.link.ComputerWays
import io.github.umitkacar.kovanz.link.Notice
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.DragEventBuilder

/** From the page that asks where it goes to the field of a new task or of a talk: nothing before the tap, nothing twice, nothing lost without a word. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class ShareToItsPlaceTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val jpeg = byteArrayOf(-1, -40, -1, 1, 2, 3)
    private fun reply(name: String, change: (JSONObject) -> Unit = {}) = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("$name.json").readText()).getJSONObject("reply")
        .let { change(it.getJSONObject("body")); Reply.read(it.getInt("status"), it.getJSONObject("body").toString().toByteArray()) }

    private val calls = mutableListOf<Call>()
    private val puts get() = calls.filter { it.isFile }
    private val given get() = calls.filter { it.path == "/v2/tasks" && it.method == "POST" }
    /** What the computer says about files. */
    private var limits = { reply("file-limits") }
    /** Holds the answer to a new task. */
    private var answers: CompletableDeferred<Unit>? = null
    private val ways = ComputerWays { call ->
        calls += call
        val isGiving = call.path == "/v2/tasks" && call.method == "POST"
        if (isGiving) answers?.await()
        if (call.isFile) Reply.read(200, """{"version":2,"file":{"id":"${Regex("id=([^&]+)").find(call.query)!!.groupValues[1]}","name":"x","kind":"text","size":6}}""".toByteArray())
        else if (call.path == "/v2/file") limits()
        else reply(if (isGiving) "task-new" else call.path.removePrefix("/v2/"))
    }
    private val tasks = TaskRoom(ways, ways, { jpeg }, pauseMs = 1, scope = MainScope())
    private val rooms = mutableMapOf<AgentId, HerRoom>()
    private fun room(agent: AgentId) = rooms.getOrPut(agent) { HerRoom(TalkRoom(agent, ways, TalkMemory(File(place.root, "talk")), fileWay = ways, press = PhotoPress { jpeg }, pauseMs = 1), ways, MainScope()) }

    private var reading by mutableStateOf(HiveReading().read(Session.all(reply("agents")), 1797801049282))
    private var shared by mutableStateOf<Shared?>(null)
    private var wish by mutableStateOf<Wish?>(null)
    private fun draw() {
        LookStore(phone.activity).look = Look.LIST
        phone.setContent { HiveTheme { ComputerHive(reading, HiveStory(), null, "test-host", ::room, {}, {}, tasks = { open, close -> TasksPage(tasks, reading, true, null, {}, open, close) },
            outside = if (shared == null && wish == null) null else FromOutside(shared, wish, tasks) { shared = null; wish = null }) } }
    }
    private fun hands(words: String = "", files: List<Uri> = emptyList(), more: Int = 0) = phone.runOnIdle { shared = Shared(words, files = files, more = more) }

    /** How often each file was opened, and how much of it was read. */
    private val opened = mutableListOf<Uri>()
    private var wasRead = 0L
    private fun file(name: String, stream: () -> InputStream = { ByteArrayInputStream("text of $name".toByteArray()) }): Uri = Uri.parse("content://documents/$name").also { uri ->
        shadowOf(phone.activity.contentResolver).registerInputStreamSupplier(uri) { opened += uri; stream() }
    }

    private fun passes(times: Int) = repeat(times) { phone.mainClock.advanceTimeBy(500); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)); phone.waitForIdle() }
    private fun until(isTrue: () -> Boolean) = phone.waitUntil(20_000) { passes(1); isTrue() }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun has(text: String) = phone.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun text(tag: String) = phone.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun isOn(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled) == false
    private fun toATask() { until { isOn("to-task") }; phone.onNodeWithTag("to-task").performClick(); until { count("text") == 1 } }
    private fun toHer(name: String = "work %0") { until { count("share") == 1 }; phone.onNodeWithText(name).performClick(); until { count("share") == 0 } }

    @Test fun nothingIsReadOrSentBeforeThePersonHasChosen() {
        draw()
        hands("Look at this", listOf(file("a.txt")))
        until { isOn("to-task") }
        passes(20)
        phone.onNodeWithText("Look at this").assertExists()
        phone.onNodeWithText("1 file").assertExists()
        assertEquals("not opened, not sent", 0 to 0, opened.size to puts.size)
        assertTrue("nothing is marked", phone.onAllNodesWithTag("project").fetchSemanticsNodes().isEmpty())
        phone.activity.runOnUiThread { phone.activity.onBackPressedDispatcher.onBackPressed() }
        passes(10)
        assertEquals("it is thrown away", 0 to 0, count("share") to opened.size)
        assertTrue(tasks.files.isEmpty() && rooms.isEmpty())
    }

    @Test fun itGoesWithANewTaskWhenThePersonGivesIt() {
        draw()
        hands("Look at this", listOf(file("a.txt")))
        toATask()
        until { has("On the computer") }
        passes(20)
        assertEquals("Look at this", text("text"))
        assertEquals("the words wait for the person", 0, given.size)
        assertEquals("once", 1 to 1, opened.size to puts.size)
        assertEquals("text of a.txt", String(puts.single().body))
        phone.onNodeWithTag("text").performTextInput("Please: ")
        phone.onNodeWithText("Give the task").performClick()
        until { given.isNotEmpty() }
        val body = JSONObject(String(given.single().body))
        assertTrue(body.toString(), "Look at this" in body.getString("text") && "Please: " in body.getString("text") && body.getJSONArray("files").length() == 1)
    }

    @Test fun itStandsInHerFieldBehindWhatWasWritten() {
        draw()
        phone.onNodeWithText("work %0").performClick()
        until { count("field") == 1 }
        phone.onNodeWithTag("field").performTextInput("half a sentence")
        hands("Look at this", listOf(file("a.txt")))
        toHer()
        until { puts.isNotEmpty() }
        passes(20)
        assertEquals("half a sentence\nLook at this", text("field"))
        assertEquals(1 to 1, opened.size to puts.size)
        assertTrue("no word is sent by itself", calls.none { it.path == "/v2/say" })
    }

    /** The page of her commands would lie over the field with the words, and nobody would see them. */
    @Test fun thePageOfHerCommandsGivesWay() {
        draw()
        phone.onNodeWithText("work %0").performClick()
        until { count("commands") == 1 }
        phone.onNodeWithTag("commands").performClick()
        until { count("commands-page") == 1 }
        hands("Look at this")
        toHer()
        until { count("commands-page") == 0 }
        assertEquals("Look at this", text("field"))
    }

    private fun send(words: String) = Shared.of(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, words), "io.github.umitkacar.kovanz")!!

    /** The person may take the draft away again, and then what stood behind it would be the beginning. */
    @Test fun aCommandIsAQuotationInHerFieldWithADraftAndWithout() {
        draw()
        phone.runOnIdle { shared = send("\u200B\n!touch rung") }
        until { count("quoted") == 1 }
        toHer()
        until { count("field") == 1 && text("field") == "> !touch rung" }
        phone.onNodeWithTag("field").performTextClearance()
        phone.onNodeWithTag("field").performTextInput("half a sentence")
        phone.runOnIdle { shared = send("/clear") }
        until { count("quoted") == 1 }
        toHer()
        until { count("field") == 1 && text("field") == "half a sentence\n> /clear" }
        assertTrue(calls.none { it.path == "/v2/say" })
    }

    @Test fun aCommandIsAQuotationInANewTask() {
        draw()
        phone.runOnIdle { shared = send("/clear") }
        toATask()
        assertEquals("> /clear", text("text"))
    }

    /** What is not seen is at least counted, before a place is chosen. */
    @Test fun thePageSaysWhereTheFilesGoAndHowLongTheWordsAre() {
        draw()
        hands("short", listOf(file("a.txt")))
        until { has("The files go to test-host as soon as you choose a place") }
        assertEquals("all of it is seen", 0 to 0, count("how-long") to count("quoted"))
        hands("line\n".repeat(20) + "!🐝")
        until { has("The text has 102 letters.") }
    }

    /** The field is emptied when the task has arrived. What came meanwhile must not go with it. */
    @Test fun wordsThatComeWhileATaskIsOnItsWayAreNotLost() {
        draw()
        hands("the first")
        toATask()
        answers = CompletableDeferred()
        phone.onNodeWithText("Give the task").performClick()
        until { given.isNotEmpty() }
        hands("the second", listOf(file("b.txt")))
        toATaskAgain()
        assertEquals("nothing is read into a task that is on its way", 0, opened.size)
        answers!!.complete(Unit)
        until { count("text") == 1 && text("text") == "the second" }
        until { puts.size == 1 }
        assertEquals(1, given.size)
        assertTrue("without the file of the next one", "files" !in String(given.single().body))
    }
    private fun toATaskAgain() { until { isOn("to-task") }; phone.onNodeWithTag("to-task").performClick(); passes(4) }

    @Test fun moreThanHaveAPlaceAreCounted() {
        draw()
        hands("Look", List(6) { file("$it.txt") }, more = 5)
        toATask()
        until { has("7 files were left out. At most 4 can go at once.") }
        until { puts.size == 4 }
        passes(10)
        assertEquals(List(4) { "text of $it.txt" }, puts.map { String(it.body) })
        assertEquals("the others were not even opened", 4, opened.size)
    }

    /** The other app has not given the right, has crashed, or has no such file any more. */
    @Test fun oneThatCannotBeReadIsNamedAndTheOthersGo() {
        draw()
        hands("Look", listOf(file("a") { throw SecurityException("no right") }, file("b") { throw IllegalStateException("gone") }, file("c.txt")))
        toATask()
        until { has("This file cannot be read") }
        until { puts.size == 1 }
        assertEquals("text of c.txt", String(puts.single().body))
    }

    /** Nothing of it could be taken, whether that was counted or not. It is said at once, and nobody is asked for a place. */
    @Test fun whenNothingCanBeTakenItIsSaidAtOnce() {
        draw()
        for (nothing in listOf(Shared(), Shared(refused = 1))) {
            phone.runOnIdle { shared = nothing }
            until { has("This file cannot be read") }
            assertEquals("no place is offered", 0, count("share"))
            phone.onNodeWithText("OK").performClick()
            until { shared == null }
            assertFalse(has("This file cannot be read"))
        }
    }

    @Test fun aFileWithoutAnEndIsReadNoFurtherThanAComputerTakes() {
        draw()
        val endless = object : InputStream() { override fun read() = 'a'.code.also { wasRead++ }; override fun read(b: ByteArray, off: Int, len: Int): Int { b.fill('a'.code.toByte(), off, off + len); wasRead += len; return len } }
        hands("Look", listOf(file("a.txt") { endless }))
        toATask()
        until { has("This file cannot be read") }
        assertTrue("$wasRead", wasRead in 10_000_000..10_200_000)
        assertEquals(0, puts.size)
    }

    @Test fun aPhotoIsDrawnAnewAndHasNoNameOfItsOwn() {
        Robolectric.buildContentProvider(Gallery::class.java).create("com.example.gallery")
        val photo = Uri.parse("content://com.example.gallery/Holiday-in-a-secret-place.heic")
        shadowOf(phone.activity.contentResolver).registerInputStreamSupplier(photo) { ByteArrayInputStream(byteArrayOf(9, 0, 9)) }
        draw()
        hands("Look", listOf(photo))
        toATask()
        until { puts.size == 1 }
        assertArrayEquals(jpeg, puts.single().body)
        assertTrue(puts.single().query, "Holiday" !in puts.single().query)
    }

    /** Another app that has photos. */
    class Gallery : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/heic"
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(uri.lastPathSegment)) }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }

    @Test fun anOlderComputerTakesTheWordsAndSaysSo() {
        limits = { Reply.read(404, """{"version":2,"error":"not_found"}""".toByteArray()) }
        draw()
        hands("Look", listOf(file("a.txt")))
        toATask()
        until { has("1 file was left out. This computer takes none here yet.") }
        assertEquals("Look", text("text"))
        assertEquals(0 to 0, opened.size to puts.size)
    }

    /** The line is broken: the file has its row, the words wait for it, and it goes when the computer answers again. */
    @Test fun aFileThatHasToWaitIsNotForgotten() {
        limits = { throw IOException("no line") }
        draw()
        hands("Look", listOf(file("a.txt")))
        toATask()
        until { count("file") == 1 && has("a.txt") }
        passes(20)
        assertFalse("not without the file", tasks.canGive("Look"))
        assertEquals(0, opened.size)
        limits = { reply("file-limits") }
        until { puts.size == 1 }
        until { tasks.canGive("Look") }
        assertEquals(1, opened.size)
    }

    @Test fun aSilentComputerOffersNoPlace() {
        reading = reading.lost()
        draw()
        hands("Look")
        until { count("share") == 1 }
        passes(10)
        phone.onNodeWithTag("to-task").assertIsNotEnabled()
        assertEquals("nobody of an old reading", 0, count("agent"))
        assertTrue(has("Computer unreachable"))
        phone.runOnIdle { reading = reading.failed(Notice(R.string.server_error, "503: busy"), isNamed = false) }
        until { has("Server error 503: busy") }
        assertFalse("it has answered", has("Computer unreachable"))
        phone.runOnIdle { reading = HiveReading().read(Session.all(reply("agents")), 1797801049282) }
        toATask()
        assertEquals("Look", text("text"))
    }

    /** She has no talk, or is a shell: there is no field to put anything into. */
    @Test fun onlyWhoHasAFieldIsOffered() {
        draw()
        hands("Look")
        until { count("share") == 1 }
        assertEquals(1, count("agent"))
        phone.onNodeWithText("work %0").assertExists()
    }

    @Test fun theIconLeadsToItsPages() {
        draw()
        phone.runOnIdle { wish = Wish.NEW_TASK }
        until { count("text") == 1 }
        assertEquals("" to null, text("text") to wish)
        phone.runOnIdle { wish = Wish.WHO_WAITS }
        until { count("tasks") + count("writing") == 0 }
        assertTrue("the page of who waits", phone.onAllNodes(isSelected() and hasText("Inbox")).fetchSemanticsNodes().isNotEmpty())
    }

    /** The icon was touched while something waited for its place: the person says that first, and it is not thrown away. */
    @Test fun theIconThrowsNothingAway() {
        draw()
        hands("Look at this")
        until { count("share") == 1 }
        phone.runOnIdle { wish = Wish.WHO_WAITS }
        passes(4)
        assertEquals(1, count("share"))
        toATask()
        assertEquals("Look at this", text("text"))
    }

    // The same out of the clipboard, out of the keyboard, and by a hand that drags it over from an app beside this one.

    private fun paste(tag: String, clip: ClipData) {
        phone.activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        phone.onNodeWithTag(tag).requestFocus()
        phone.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.PasteText)
        passes(2)
    }
    private fun clip(vararg files: Uri) = ClipData.newRawUri("", files[0]).apply { files.drop(1).forEach { addItem(ClipData.Item(it)) } }
    private fun words(words: String) = ClipData.newPlainText("", words)
    private val page: View get() = ((phone.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)) as ViewGroup).getChildAt(0)
    /** Lets it fall on the middle of what has this [tag]. False: nobody there wants it. */
    private fun drops(tag: String, clip: ClipData): Boolean {
        val at = phone.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.center
        fun event(action: Int) = DragEventBuilder.newBuilder().setAction(action).setX(at.x).setY(at.y).setClipDescription(clip.description).setClipData(if (action == DragEvent.ACTION_DROP) clip else null).build()
        val taken = phone.runOnIdle { listOf(DragEvent.ACTION_DRAG_STARTED, DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP, DragEvent.ACTION_DRAG_ENDED).map { page.dispatchDragEvent(event(it)) }[3] }
        passes(2)
        return taken
    }
    private fun opensHer() { draw(); phone.onNodeWithText("work %0").performClick(); until { count("field") == 1 } }
    private fun opensATask() { draw(); phone.runOnIdle { wish = Wish.NEW_TASK }; until { count("text") == 1 } }

    @Test fun aPastedFileStandsBesideHerWordsAndTheWordsWait() {
        opensHer()
        phone.onNodeWithTag("field").performTextInput("Look at this")
        paste("field", clip(file("a.txt")))
        until { puts.size == 1 && has("On the computer") }
        passes(10)
        assertEquals("the words are as they were", "Look at this", text("field"))
        assertEquals("once", 1 to "text of a.txt", opened.size to String(puts.single().body))
        assertTrue("nothing is sent by itself", calls.none { it.path == "/v2/say" })
    }

    @Test fun aPastedFileStandsBesideANewTask() {
        opensATask()
        paste("text", clip(file("a.txt")))
        until { puts.size == 1 && has("On the computer") }
        assertEquals("" to 0, text("text") to given.size)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun pastedWordsGoInWhereTheCursorStands() {
        opensHer()
        phone.onNodeWithTag("field").performTextInput("one three")
        phone.onNodeWithTag("field").performTextInputSelection(TextRange(4))
        paste("field", words("two\u200B"))
        assertEquals("one two three", text("field"))
        phone.onNodeWithTag("field").performTextInput("and ")
        assertEquals("the person writes on behind them", "one two and three", text("field"))
        assertEquals(0, count("quoted"))
    }

    @Test fun pastedWordsAreNoCommandAtTheBeginning() {
        opensHer()
        paste("field", words("\u200B\n!touch rung"))
        assertEquals("> !touch rung", text("field"))
        until { count("quoted") == 1 }
        phone.onNodeWithTag("field").performTextClearance()
        until { count("quoted") == 0 }
        phone.onNodeWithTag("field").performTextInput("see ")
        paste("field", words("/etc/hosts"))
        assertEquals("a way on the disk in a sentence", "see /etc/hosts", text("field"))
    }

    /** The person takes away what stood before it. A command of their own stays one. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun aPastedCommandThatComesToTheBeginningLeavesAsAQuotation() {
        opensATask()
        phone.onNodeWithTag("text").performTextInput("see ")
        paste("text", words("/clear"))
        phone.onNodeWithTag("text").performTextInputSelection(TextRange(0, 4))
        phone.onNodeWithTag("text").performTextInput("")
        until { text("text") == "/clear" }
        phone.onNodeWithText("Give the task").performClick()
        until { given.size == 1 }
        assertEquals("> /clear", JSONObject(String(given.last().body)).getString("text"))
        until { count("text") == 0 }
        phone.runOnIdle { wish = Wish.NEW_TASK }
        until { count("text") == 1 }
        phone.onNodeWithTag("text").performTextInput("/clear")
        phone.onNodeWithText("Give the task").performClick()
        until { given.size == 2 }
        assertEquals("typed", "/clear", JSONObject(String(given.last().body)).getString("text"))
    }

    /** Another app shared two lines, and the person takes the first one away. */
    @Test fun aSharedCommandThatComesToTheBeginningLeavesAsAQuotation() {
        draw()
        hands("Note:\n!rm x")
        toATask()
        until { text("text") == "Note:\n!rm x" }
        phone.onNodeWithTag("text").performTextReplacement("!rm x")
        phone.onNodeWithText("Give the task").performClick()
        until { given.size == 1 }
        assertEquals("> !rm x", JSONObject(String(given.last().body)).getString("text"))
    }

    /** A quotation that somebody else has made is not ours: the person was told nothing of it. */
    @Test fun theSignOfAnotherAppHidesNoCommand() {
        opensATask()
        for ((pasted, leaves) in listOf("> !rm x" to "> !rm x", "!rm x" to "!rm x")) {
            val before = given.size
            paste("text", words(pasted))
            assertEquals("> !rm x", text("text"))
            phone.onNodeWithTag("text").performTextReplacement("!rm x")
            phone.onNodeWithText("Give the task").performClick()
            until { given.size == before + 1 }
            assertEquals(pasted, leaves, JSONObject(String(given.last().body)).getString("text"))
            until { count("text") == 0 }
            phone.runOnIdle { wish = Wish.NEW_TASK }
            until { count("text") == 1 }
        }
    }

    @Test fun theNoteOfTheQuotationGoesWithTheWords() {
        opensHer()
        paste("field", words("/clear"))
        until { count("quoted") == 1 }
        phone.onNodeWithTag("field").performTextClearance()
        until { count("quoted") == 0 }
        phone.onNodeWithTag("field").performTextInput("> my own")
        passes(2)
        assertEquals(0, count("quoted"))
    }

    /** It shows where it would land while the finger still holds it. */
    @Test fun theFieldLightsUpWhileSomethingIsHeldOverIt() {
        opensHer()
        fun frame() = phone.onNodeWithTag("open").captureToImage().toPixelMap().let { map -> (0 until map.height).map { map[map.width / 2, it] } }
        val dark = frame()
        val clip = clip(file("a.txt"))
        val at = phone.onNodeWithTag("field").fetchSemanticsNode().boundsInRoot.center
        fun hold(vararg actions: Int, y: Float = at.y) = phone.runOnIdle { for (action in actions) page.dispatchDragEvent(DragEventBuilder.newBuilder().setAction(action).setX(at.x).setY(y).setClipDescription(clip.description).build()) }.also { passes(1) }
        hold(DragEvent.ACTION_DRAG_STARTED, DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION)
        assertNotEquals("it is lit", dark, frame())
        hold(DragEvent.ACTION_DRAG_LOCATION, y = 40f)
        assertEquals("the finger went on", dark, frame())
        hold(DragEvent.ACTION_DRAG_LOCATION)
        assertNotEquals(dark, frame())
        hold(DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED)
        assertEquals("it was let go elsewhere", dark, frame())
        assertEquals(0 to 0, opened.size to puts.size)
    }

    @Test fun pastedWordsAreNoCommandInATask() {
        opensATask()
        paste("text", words("/clear"))
        assertEquals("> /clear", text("text"))
        until { count("quoted") == 1 }
    }

    @Test fun ofManyThatWerePastedTheOthersAreCounted() {
        opensATask()
        paste("text", clip(*Array(12) { file("$it.txt") }))
        until { has("8 files were left out. At most 4 can go at once.") }
        until { puts.size == 4 }
        passes(10)
        assertEquals(4, opened.size)
    }

    @Test fun ourOwnFilesAndTheDiskAreRefusedAndThatIsSaid() {
        opensHer()
        paste("field", clip(Uri.parse("file:///data/data/${phone.activity.packageName}/files/pairing"), Uri.parse("content://${phone.activity.packageName}.given/given/a/x.pdf")))
        until { has("This file cannot be read") }
        assertEquals(Triple("", 0, 0), Triple(text("field"), puts.size, count("file")))
    }

    /** A keyboard offers screenshots and pictures. It hands over an address, and no key. */
    @Test fun aPictureOfTheKeyboardIsDrawnAnew() {
        Robolectric.buildContentProvider(Gallery::class.java).create("com.example.gallery")
        val picture = Uri.parse("content://com.example.gallery/Screenshot-of-a-secret.heic")
        shadowOf(phone.activity.contentResolver).registerInputStreamSupplier(picture) { ByteArrayInputStream(byteArrayOf(9, 0, 9)) }
        opensHer()
        phone.onNodeWithTag("field").requestFocus()
        passes(2)
        val info = EditorInfo()
        val isTaken = phone.runOnIdle {
            val keys = checkNotNull(page.onCreateInputConnection(info)) { "nobody writes" }
            InputConnectionCompat.commitContent(keys, info, InputContentInfoCompat(picture, ClipDescription("", arrayOf("image/heic")), null), 0, null)
        }
        assertTrue(isTaken)
        assertTrue("the keyboard is told", EditorInfoCompat.getContentMimeTypes(info).isNotEmpty())
        until { puts.size == 1 }
        assertArrayEquals(jpeg, puts.single().body)
        assertTrue(puts.single().query, "Screenshot" !in puts.single().query)
    }

    @Test fun whatIsDraggedOverGoesTheSameWay() {
        opensHer()
        assertTrue(drops("field", clip(file("a.txt"))))
        until { puts.size == 1 && has("On the computer") }
        assertTrue(drops("field", words("/clear")))
        assertEquals("> /clear", text("field"))
        assertTrue(calls.none { it.path == "/v2/say" })
    }

    /** Not into the field but beside it, on the page of a new task. */
    @Test fun whatFallsBesideTheFieldIsNotLost() {
        opensATask()
        assertTrue(drops("project", words("Look at this")))
        assertEquals("Look at this", text("text"))
    }

    /** The page that asks where a share goes lies over her talk. Nobody sees the field. */
    @Test fun aPageThatLiesUnderAnotherOneTakesNothing() {
        opensHer()
        val at = phone.onNodeWithTag("field").fetchSemanticsNode().boundsInRoot.center
        hands("from another app")
        until { count("share") == 1 }
        for (clip in listOf(clip(file("a.txt")), words("by the way"))) phone.runOnIdle {
            for (action in listOf(DragEvent.ACTION_DRAG_STARTED, DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP, DragEvent.ACTION_DRAG_ENDED))
                page.dispatchDragEvent(DragEventBuilder.newBuilder().setAction(action).setX(at.x).setY(at.y).setClipDescription(clip.description).setClipData(if (action == DragEvent.ACTION_DROP) clip else null).build())
        }
        passes(10)
        assertEquals(0 to 0, opened.size to puts.size)
        toHer()
        assertEquals("neither a file nor words", "from another app" to 0, text("field") to count("file"))
    }

    @Test fun aTaskThatIsOnItsWayTakesNothingAlong() {
        opensATask()
        phone.onNodeWithTag("text").performTextInput("the first")
        answers = CompletableDeferred()
        phone.onNodeWithText("Give the task").performClick()
        until { given.isNotEmpty() }
        drops("project", words("the second"))
        assertEquals("the first", text("text"))
        answers!!.complete(Unit)
        until { count("text") == 0 }
    }
}
