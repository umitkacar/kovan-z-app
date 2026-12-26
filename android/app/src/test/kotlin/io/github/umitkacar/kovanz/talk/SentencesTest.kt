package io.github.umitkacar.kovanz.talk

import android.view.KeyEvent
import android.widget.Magnifier
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.allCanBeHit
import io.github.umitkacar.kovanz.beginsWithKeys
import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkItem.Who
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.goesTo
import io.github.umitkacar.kovanz.isWhole
import io.github.umitkacar.kovanz.key
import io.github.umitkacar.kovanz.link.ComputerWays
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** A finger that stays on a text gets a glass over it from Android. That of the test phone has no surface and falls over when it goes. */
@Implements(Magnifier::class)
class NoMagnifier {
    @Implementation fun show(x: Float, y: Float) = Unit
    @Implementation fun show(x: Float, y: Float, glassX: Float, glassY: Float) = Unit
    @Implementation fun update() = Unit
    @Implementation fun dismiss() = Unit
}

/** The sentences of the person on the page of the talk: how one gets in, how it goes, and that a tap only writes. The rules behind them: OwnSentencesTest. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp", shadows = [NoMagnifier::class])
class SentencesTest {
    @get:Rule(order = 0) val place = TemporaryFolder()
    @get:Rule(order = 1) val phone = createAndroidComposeRule<ComponentActivity>()
    private val her = AgentId("1.2.3", "70.99")
    private val hers = Pane("%1", "ada", "claude", Pane.State.IDLE, null, false, Reach(her, true, null, false, null, emptyList()))
    private val typed = mutableListOf<String>()
    private var items = listOf(TalkItem("i1", 0, Who.ME, "How far are you?", false, null, null), TalkItem("i2", 1, Who.AGENT, "Ready.", false, null, null))
    private val talk = object : TalkWay {
        override suspend fun latest(agent: AgentId) = TalkRead.Page(TalkPage("r", "c", items, false, null))
        override suspend fun newer(agent: AgentId, cursor: String) = latest(agent)
        override suspend fun older(agent: AgentId, item: String) = latest(agent)
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult { typed += text; return SayResult.Sent }
    }
    private val room by lazy { TalkRoom(her, talk, TalkMemory(File(place.root, "talk")), { 5_000L }) }
    private val sentences by lazy { OwnSentences(File(place.root, "sentences.json")) }
    private val known = HerCommands(her, ComputerWays { Reply.read(200, JSONObject(File(System.getProperty("kovanz.contract")!!, "commands.json").readText()).getJSONObject("reply").getJSONObject("body").toString().toByteArray()) })

    /** The menu beside marked words is a window of Android. Here it is only listened to; what stands in it is put together as ever. */
    private var menu: TextContextMenuDataProvider? = null
    private var closed = 0
    private var ends = CompletableDeferred<Unit>()
    private val listens = object : TextContextMenuProvider {
        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) { ends = CompletableDeferred(); menu = dataProvider; try { ends.await() } finally { menu = null } }
    }
    private fun inTheMenu() = menu?.data()?.components.orEmpty().filterIsInstance<TextContextMenuItem>()
    private fun choose(words: String) {
        val all = inTheMenu()
        assertEquals("what stands in the menu: ${all.map { it.label }}", 1, all.count { it.label == words })
        val one = all.single { it.label == words }
        phone.runOnUiThread { one.onClick(object : TextContextMenuSession { override fun close() { closed += 1; ends.complete(Unit) } }) }
        pass(200)
    }
    private fun stayOn(tag: String) {
        phone.onNodeWithTag(tag).performTouchInput { longClick() }
        pass(500)
        // Compose first has Android look at the marked words, on another thread and for half a second at the most. The menu opens behind that, and the clock of the test does not know of it.
        val end = System.nanoTime() + 20_000_000_000
        while (menu == null && System.nanoTime() < end) { Thread.sleep(10); pass(16) }
        assertEquals("a menu opens", true, menu != null)
    }

    private fun draw(commands: HerCommands? = null) {
        phone.mainClock.autoAdvance = false
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { CompositionLocalProvider(LocalSentences provides sentences, LocalTextContextMenuToolbarProvider provides listens) {
            TalkScreen("ada", hers, hers, room, Answering(), { _, _, _, _, _ -> AnswerResult.SENT }, {}, {}, commands = commands) {}
        } } } }
        pass(300)
    }
    private fun pass(ms: Long) { phone.waitForIdle(); phone.mainClock.advanceTimeBy(ms); phone.waitForIdle() }
    private fun write(text: String, into: String = "field") { phone.onNodeWithTag(into).performTextInput(text); pass(100) }
    private fun tap(tag: String, n: Int = 0) { phone.onAllNodesWithTag(tag)[n].performClick(); pass(200) }
    private fun count(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun words(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }
    private fun actions(tag: String) = phone.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
    private fun byEar(tag: String, words: String) { val one = actions(tag).single { it.label == words }; phone.runOnUiThread { one.action() }; pass(200) }

    @Test fun whoeverStaysOnAMessageKeepsIt() {
        draw()
        assertEquals("no command and no sentence: the arrow stands there", 0 to 1, count("commands") to count("send"))
        stayOn("mine")
        choose("Keep this sentence")
        assertEquals(1, closed)
        // Compose opens it anew for as long as words are marked, and again behind a look on another thread.
        repeat(100) { Thread.sleep(10); pass(16); assertEquals("the menu stays shut", null, menu) }
        assertEquals(listOf("How far are you?"), sentences.all)
        phone.onNodeWithTag("sentence-note").assertTextEquals("Kept in “Your sentences”")
        assertEquals("the way to it stands there from now on", 1, count("commands"))
        pass(7_000)
        assertEquals("the word goes, the sentence stays", 0 to 1, count("sentence-note") to sentences.all.size)
        assertEquals("it is there once", listOf("Copy"), actions("mine").map { it.label })
        phone.onNodeWithContentDescription("Your sentences").performClick()
        pass(200)
        assertEquals(listOf("How far are you?"), words("sentence"))
        assertEquals("nothing was sent", emptyList<String>(), typed)
    }

    @Test fun whoHearsTheTalkKeepsAMessageToo() {
        draw()
        assertEquals(listOf("Copy", "Keep this sentence"), actions("mine").map { it.label })
        phone.onNodeWithTag("field").performClick()
        byEar("mine", "Keep this sentence")
        assertEquals(listOf("How far are you?"), sentences.all)
        phone.onNodeWithTag("field").assertIsFocused()
    }

    @Test fun aMessageThatIsTooLongIsNoSentence() {
        items = listOf(TalkItem("i1", 0, Who.ME, "x".repeat(501), false, null, null))
        draw()
        assertEquals(listOf("Copy"), actions("mine").map { it.label })
    }

    /** Half a message would come back as a whole sentence. */
    @Test fun aMessageThatWasCutIsNoSentence() {
        items = listOf(TalkItem("i1", 0, Who.ME, "How far are", true, null, null))
        draw()
        assertEquals(listOf("Copy"), actions("mine").map { it.label })
    }

    @Test fun aTapWritesAndSendsNothing() {
        sentences.keep("Yes, go on")
        sentences.keep("Write a short report")
        draw()
        tap("commands")
        assertEquals("what lies under the page is neither read nor touched", 0, count("field"))
        assertEquals(listOf("Write a short report", "Yes, go on"), words("sentence"))
        assertEquals(listOf("A tap puts it into the field. You send it yourself."), words("note"))
        tap("sentence", 1)
        assertEquals(0 to "Yes, go on", count("commands-page") to room.draft)
        phone.onNodeWithTag("field").assertIsFocused()
        pass(5_000)
        assertEquals("nothing goes by itself", emptyList<String>() to null, typed to room.outgoing)
        assertEquals("the last used stands first", listOf("Yes, go on", "Write a short report"), sentences.all)
        write(", please")
        assertEquals("the person writes on behind it", "Yes, go on, please", room.draft)
        tap("send")
        assertEquals(listOf("Yes, go on, please"), typed)
    }

    /** Whoever stays in a field marks a word: that word is not the price of the sentence. */
    @Test fun itGoesWhereTheCursorStands() {
        sentences.keep("Yes, go on.")
        draw()
        write("First this. Then that.")
        stayOn("field")
        choose("Your sentences")
        assertEquals(1, count("commands-page"))
        tap("sentence")
        val draft = room.draft
        assertEquals("nothing of the person is lost", listOf("First", "this.", "Then", "that."), draft.replace("Yes, go on.", "").split(' ').filter { it.isNotEmpty() })
        assertEquals("one blank on each side", 1, Regex("(^|\\S )Yes, go on\\.( \\S|$)").findAll(draft).count())
        write("!")
        assertEquals("behind the sentence", 1, Regex("Yes, go on\\.!").findAll(room.draft).count())
    }

    @Test fun whatStandsInTheFieldIsKept() {
        draw()
        assertEquals("the ear has the way too", listOf("Your sentences"), actions("field").map { it.label })
        byEar("field", "Your sentences")
        assertEquals("nothing to keep yet, and the page says how", 0 to listOf("Press and hold one of your messages to keep it here.", "A tap puts it into the field. You send it yourself."), count("keep-written") to words("note"))
        phone.onNodeWithContentDescription("Back").performClick()
        pass(200)
        write("Write a short report")
        byEar("field", "Your sentences")
        tap("keep-written")
        assertEquals(listOf("Write a short report") to 0, words("sentence") to count("keep-written"))
        assertEquals("and stands in the field as before", "Write a short report", room.draft)
        phone.onNodeWithTag("sentence-note").assertTextEquals("Kept in “Your sentences”")
        phone.onNodeWithContentDescription("Back").performClick()
        pass(200)
        write("x".repeat(500))
        byEar("field", "Your sentences")
        assertEquals("it says why", 0 to listOf("Only up to 500 letters can be kept."), count("keep-written") to words("too-long"))
    }

    @Test fun oneIsTakenOff() {
        sentences.keep("Yes, go on")
        sentences.keep("How far are you?")
        draw()
        tap("commands")
        phone.onNodeWithContentDescription("Remove: How far are you?").performClick()
        pass(200)
        assertEquals(listOf("Yes, go on") to "", words("sentence") to room.draft)
        phone.onNodeWithTag("sentence-note").assertTextEquals("Removed")
        assertEquals(listOf("Yes, go on"), OwnSentences(File(place.root, "sentences.json")).apply { read() }.all)
    }

    @Test fun theyStandAboveHerCommands() {
        draw(known)
        assertEquals("while none is kept the list has its old name", 1, phone.onAllNodesWithTag("commands").fetchSemanticsNodes().count { "Her commands" in it.config[SemanticsProperties.ContentDescription] })
        phone.runOnUiThread { sentences.keep("Review the changes") }
        pass(200)
        phone.onNodeWithContentDescription("Sentences and commands").performClick()
        pass(200)
        assertEquals("Your sentences", words("whose").first())
        assertEquals(3, count("command"))
        write("review", "find")
        assertEquals("the search looks through both", 1 to 1, count("sentence") to count("command"))
        write(" nobody", "find")
        assertEquals(0 to listOf("Nothing found"), count("whose") to words("nothing"))
    }

    @Test fun aRealKeyboardWritesOneToo() {
        sentences.keep("Yes, go on")
        draw()
        tap("commands")
        phone.mainClock.autoAdvance = true
        phone.beginsWithKeys(phone.activity.window)
        phone.goesTo(phone.activity.window, phone.onNodeWithTag("sentence"))
        phone.key(phone.activity.window, KeyEvent.KEYCODE_ENTER)
        assertEquals("Yes, go on" to 0, room.draft to typed.size)
        assertEquals(0, count("commands-page"))
    }

    private val long = "Bu cümle bir satıra sığmaz, çünkü yazarı çok şey anlatmak istemiş ve hiçbirini kısaltmamış."

    @Test @Config(qualifiers = "tr-rTR-w320dp-h640dp", fontScale = 2f) fun onASmallGlassWithTheLargestLettersNothingIsCutOff() {
        sentences.keep(long)
        draw(known)
        room.draft = "Kısa rapor yaz"
        pass(200)
        byEar("field", "Cümleleriniz")
        phone.allCanBeHit()
        phone.mainClock.autoAdvance = true
        for (words in listOf("Alandaki yazıyı sakla", long)) {
            phone.onNodeWithTag("commands-list").performScrollToNode(hasText(words))
            phone.isWhole(words, lines = 99)
        }
    }
}
