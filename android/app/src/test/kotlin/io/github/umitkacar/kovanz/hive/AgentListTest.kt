package io.github.umitkacar.kovanz.hive

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.Worker
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.Session
import io.github.umitkacar.kovanz.contract.TalkText
import java.io.File
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The list drawn from tests/contract/v2/agents.json, read as the app reads a computer's answer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentListTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var reading by mutableStateOf(HiveReading())
    private val opened = mutableListOf<String>()

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    /** The three panes of the contract's file: she works, she asks, and a shell. */
    private fun sessions(change: (JSONObject, List<JSONObject>) -> Unit = { _, _ -> }): List<Session> {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "agents.json").readText()).getJSONObject("reply")
        val session = reply.getJSONObject("body").getJSONObject("data").getJSONArray("sessions").getJSONObject(0)
        change(session, session.getJSONArray("panes").let { all -> List(all.length(), all::getJSONObject) })
        return Session.all(Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray()))
    }

    private fun draw(first: HiveReading) {
        reading = first
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { AgentList(reading) { session, pane, name -> opened += "${session.id} ${pane.id} $name" } } } }
    }
    private fun live(change: (JSONObject, List<JSONObject>) -> Unit = { _, _ -> }) = HiveReading().read(sessions(change), 1797801049282)
    private fun row(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    /** The owner of the app names folders in Turkish: over the first agent that was begun from a phone stood "kovan-Bah-e-I-klar". */
    @Test fun theHeadingHasTheLettersOfTheFolder() {
        fun heading(session: String, vararg windows: String) = Session(session, session, windows.mapIndexed { place, window -> Pane("%$place", window, "claude", Pane.State.IDLE, null, false, null, window) }).heading
        for ((session, window) in listOf(
            "kovan-Bah-e-I-klar" to "Bahçe Işıkları", "kovan-Bah-e-I-klar-2" to "Bahçe Işıkları-2", "kovan-garden" to "garden",
            "kovan-task" to "çöğüş", "kovan-task-3" to "çöğüş-3", "kovan-build-2" to "build-2", "kovan-2024" to "2024",
            "kovan-m-teri-paneli-i-in-uzun-bir-kl" to "müşteri paneli için uzun bir k", "kovan-m-teri-paneli-i-in-uzun-bir-kl-2" to "müşteri paneli için uzun bir k-2",
        )) assertEquals("the computer says the index of a window before its name", listOf(window, window), listOf(heading(session, "0 $window"), heading(session, "12 $window")))
        // Not begun from a phone, renamed, without a name of its own, or shared by several: the session keeps its name.
        for ((session, window) in listOf(
            "work" to "Bahçe", "kovan-garden" to "bank", "kovan-garden" to "çöğüş", "kovan-garden-2" to "garden-3", "kovan-task-2" to "-2", "kovan-garden" to "", "kovan-task" to "",
        )) assertEquals(window, session, heading(session, "0 $window"))
        assertEquals(listOf("kovan-garden", "kovan-garden"), listOf(heading("kovan-garden", "0 garden", "1 garden"), heading("kovan-garden")))
    }

    @Test @Config(qualifiers = "en-rUS") fun itStandsOverHer() {
        draw(live { session, panes ->
            session.put("session", "kovan-Bah-e-I-klar").put("panes", JSONArray(listOf(panes.first().put("window", "0 Bahçe Işıkları"))))
        })
        phone.onNode(hasText("Bahçe Işıkları") and isHeading()).assertIsDisplayed()
        phone.onNodeWithText("kovan-Bah-e-I-klar").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "en-rUS") fun agentsStandInTheListAndShellsBehindALine() {
        draw(live())
        assertEquals(listOf(listOf("work %0", "working"), listOf("work %1", "needs you")), row("agent"))
        assertEquals(emptyList<Any>(), row("shell"))
        phone.onNodeWithText("1 other pane").performClick()
        assertEquals(listOf(listOf("work %2")), row("shell"))
        phone.onNodeWithTag("fold").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)).performClick()
        assertEquals(emptyList<Any>(), row("shell"))
        phone.onNodeWithTag("fold").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
    }

    @Test @Config(qualifiers = "tr-rTR") fun inTurkish() {
        draw(live { _, panes -> panes[2].put("agent", "claude"); panes[0].put("agent", JSONObject.NULL) })
        assertEquals(listOf(listOf("work %1", "sizi bekliyor"), listOf("work %2", "belirsiz")), row("agent"))
        phone.onNodeWithText("1 panel daha").assertExists()
    }

    @Test @Config(qualifiers = "en-rUS") fun aTapOpensThatAgent() {
        draw(live())
        phone.onNodeWithText("work %1", useUnmergedTree = true).performClick()
        assertEquals(listOf("$0 %1 work %1"), opened)
    }

    @Test @Config(qualifiers = "en-rUS") fun whatIsNotSeenYetHasADotAndATaskItsLine() {
        draw(live { _, panes ->
            panes[0].put("state", "done").put("attention", true).put("task", "110 tests\u202E")
            panes[2].put("agent", "claude").put("state", "down").put("attention", true)
        })
        assertEquals(listOf(listOf("work %0", "done", "110 tests ", "Not seen yet"), listOf("work %1", "needs you"), listOf("work %2", "down")), row("agent"))
    }

    @Test @Config(qualifiers = "en-rUS") fun theLastReadingStaysAndSaysThatItIsOld() {
        draw(live())
        assertEquals("nothing says old while it is live", emptyList<Any>(), row("old"))
        phone.runOnIdle { reading = reading.lost() }
        assertEquals("Computer unreachable", row("old").single()[0])
        assertEquals("word for word as on the iPhone", "Showing the last reading from December 20 at 9:10:49 PM.", row("old").single()[1].replace('\u202F', ' '))
        assertEquals("the agents stay", 2, row("agent").size)
        val now = System.currentTimeMillis()
        phone.runOnIdle { reading = reading.copy(times = HiveReading.Times(now)) }
        assertTrue("no day for a reading of today: " + row("old").single()[1], Regex("Showing the last reading from \\d+:\\d\\d:\\d\\d [AP]M\\.").matches(row("old").single()[1].replace('\u202F', ' ')))
        phone.runOnIdle { reading = live() }
        assertEquals(emptyList<Any>(), row("old"))
    }

    @Test @Config(qualifiers = "en-rUS") fun theHelpIsWhereTheTroubleIs() {
        draw(live())
        phone.onNodeWithText("What can I do?").assertDoesNotExist()
        phone.runOnIdle { reading = reading.lost() }
        phone.onNodeWithText("What can I do?").performClick()
        phone.onNodeWithText("Is the computer awake,", substring = true).assertIsDisplayed()
        phone.onNodeWithText("run kovan-app pair", substring = true).assertDoesNotExist()
        phone.onNodeWithContentDescription("Back").performClick()
        phone.onNodeWithText("Is the computer awake,", substring = true).assertDoesNotExist()
        assertEquals("the page with the trouble is still there", 2, row("agent").size)
        assertEquals("nothing else was opened by that tap", emptyList<String>(), opened)
    }

    /** The first page of somebody who has just paired can be this one. */
    @Test @Config(qualifiers = "en-rUS") fun whereNobodyIsTheHelpSaysWhy() {
        draw(HiveReading().read(emptyList(), 0))
        phone.onNodeWithText("No KOVAN sessions on this computer.").assertIsDisplayed()
        phone.onNodeWithText("What can I do?").performClick()
        phone.onNodeWithText("Is an agent running", substring = true).assertIsDisplayed()
        phone.onNodeWithText("Is the computer awake,", substring = true).assertDoesNotExist()
        phone.onNodeWithContentDescription("Back").performClick()
        phone.runOnIdle { reading = live() }
        phone.onNodeWithText("What can I do?").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "tr-rTR") fun anOldReadingSaysItsDayInTurkish() {
        draw(live().lost())
        assertTrue("word for word as on the iPhone: ${row("old")}", "20 Aralık 21:10:49" in row("old").single()[1])
    }

    @Test @Config(qualifiers = "tr-rTR") fun aComputerThatNeverAnswered() {
        draw(HiveReading().lost())
        assertEquals(listOf(listOf("Bilgisayara ulaşılamıyor", "Henüz veri yok.")), row("old"))
        phone.onNodeWithText("Bu bilgisayarda KOVAN oturumu yok.").assertDoesNotExist()
        phone.runOnIdle { reading = HiveReading().read(emptyList(), 0) }
        phone.onNodeWithText("Bu bilgisayarda KOVAN oturumu yok.").assertExists()
    }

    @Test @Config(qualifiers = "en-rUS") fun aSessionThatCouldNotBeReadSaysSo() {
        draw(live { session, _ -> session.put("unavailable", true).put("panes", JSONArray()) })
        phone.onNodeWithText("This session could not be read.").assertExists()
        phone.runOnIdle { reading = live { session, _ -> session.put("unavailable", true).put("panes", JSONArray()).put("error", "no\u001Bserver") } }
        phone.onNodeWithText("This session could not be read: no server").assertExists()
        assertEquals("nothing is counted that was not read", emptyList<Any>(), row("fold"))
    }

    private fun fillsTheScreen(ground: Int) {
        draw(live())
        phone.waitForIdle()
        val view = phone.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        phone.runOnUiThread { view.draw(Canvas(picture)) }
        assertEquals("the lower edge of the screen, far below the last row", ground, picture.getPixel(view.width / 2, view.height - 2))
    }
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp") fun theGroundFillsTheScreenByDay() = fillsTheScreen(0xFFFBF6EC.toInt())
    @Test @Config(qualifiers = "en-rUS-w400dp-h800dp-night") fun theGroundFillsTheScreenAtNight() = fillsTheScreen(0xFF15110A.toInt())

    private fun named(vararg panes: Pair<String, String>) = sessions { session, all ->
        session.put("panes", JSONArray(panes.mapIndexed { i, (name, window) -> JSONObject(all[0].toString()).put("id", "%$i").put("name", name).put("window", window) }))
    }.single()

    @Test fun aNameOfThePersonStaysAndTwoOfTheSameGetTheirNumber() {
        assertEquals(listOf("docs", "tests", "help"), named("claude %0" to "10 docs", "tests" to "1 work", "help" to "2 docs").labels.values.sortedBy { listOf("docs", "tests", "help").indexOf(it) })
        assertEquals(mapOf("%0" to "docs %0", "%1" to "docs"), named("claude %0" to "1 docs", "docs" to "2 x").labels)
        assertEquals(mapOf("%0" to "docs %0", "%1" to "docs %1"), named("docs" to "1 a", "docs" to "2 b").labels)
        assertEquals("a sign that nobody sees", mapOf("%0" to "docs %0", "%1" to "docs %1"), named("docs" to "1 a", "docs\u200B" to "2 b").labels)
        assertEquals("a blank more", mapOf("%0" to "my docs %0", "%1" to "my docs %1"), named("my docs" to "1 a", "my \u200B docs " to "2 b").labels)
        assertEquals("a sign in the middle is seen as a blank", mapOf("%0" to "ada", "%1" to "a da"), named("ada" to "1 a", "a\u200Dda" to "2 b").labels)
        assertEquals("a private sign", mapOf("%0" to "ada %0", "%1" to "ada %1", "%2" to "ada %2"), named("ada" to "1 a", "ada\u206A" to "2 b", "ada\uE000" to "3 c").labels)
        assertEquals("a name that nobody can see", mapOf("%0" to "%0"), named("\u200B\u2060" to "1 a").labels)
        assertEquals("a window without a name", mapOf("%0" to "claude %0"), named("claude %0" to "3 ").labels)
        assertEquals("a window that a person called with two words", mapOf("%0" to "my docs"), named("%0" to "my docs").labels)
    }

    /** The same signs as testWhateverHidesInANameIsFound of the iPhone app. */
    @Test fun whateverHidesInANameIsFound() {
        for (sign in listOf(0x2800, 0x206A, 0xFFF9, 0x17B4, 0x1D173, 0xE000, 0xAD, 0xFE0F, 0xE0041, 0x3164, 0xFFFC, 0x2028, 0x7))
            assertEquals("U+%04X".format(sign), mapOf("%0" to "ada %0", "%1" to "ada %1"), named("ada" to "0 a", "ada" + String(intArrayOf(sign), 0, 1) to "1 b").labels)
        assertEquals("what can be seen stays", "Ağaç, çöğür · 東京 é %2", TalkText.seen("Ağaç, çöğür · 東京 é %2"))
    }

    @Test fun noNameCanLookLikeAFinishedLabel() {
        assertEquals(mapOf("%0" to "ada %0", "%1" to "ada %1 %1", "%2" to "ada %1 %2"), named("ada" to "1 a", "ada" to "2 b", "ada %1" to "3 c").labels)
        val chain = named("ada" to "1 a", "ada" to "2 b", "ada %1" to "3 c", "ada %1 %1" to "4 d", "ada %1 %1 %1" to "5 e").labels
        assertEquals("all differ: $chain", 5, chain.values.toSet().size)
    }

    @Test fun sheKeepsHerBeeWhenAnotherOneGetsTheSameName() {
        val alone = named("claude %0" to "1 docs").panes[0]
        val two = named("claude %0" to "1 docs", "docs" to "2 x")
        assertNotEquals("docs", two.labels["%0"])
        assertEquals(Worker.of("docs"), alone.worker)
        assertEquals(alone.worker, two.panes[0].worker)
    }

    @Test fun everyStateHasItsLook() = assertEquals(
        listOf(PaneLook.WORKING, PaneLook.NEEDS_YOU, PaneLook.STANDBY, PaneLook.DONE, PaneLook.DOWN, PaneLook.UNKNOWN),
        Pane.State.entries.map { state -> named("a" to "1 a").panes[0].copy(state = state).look },
    )

    @Test fun aFailedTurnHasItsWordAndNoDot() {
        val her = named("a" to "1 a").panes[0].copy(state = Pane.State.UNKNOWN, detail = "last_turn_failed", needsAttention = true)
        assertEquals(PaneLook.FAILED to false, her.look to her.isUnseen)
        assertEquals(PaneLook.UNKNOWN to true, her.copy(detail = null).run { look to isUnseen })
    }

    private fun whoeverWaitsSaysInACell() = listOf(PaneLook.NEEDS_YOU, PaneLook.FAILED).map { phone.activity.getString(it.wordInCell) }
    @Test fun whoeverWaitsSaysItShortlyInACell() = assertEquals(listOf("needs you", "error"), whoeverWaitsSaysInACell())
    @Test @Config(qualifiers = "tr") fun whoeverWaitsSaysItShortlyInACellInTurkish() = assertEquals(listOf("sizde", "hata"), whoeverWaitsSaysInACell())

    private fun behind(state: String = "working", mode: String? = "background") = sessions { _, panes -> panes[0].put("state", state).put("work_mode", mode) }

    @Test @Config(qualifiers = "en-rUS") fun aProgramBehindHerIsNamedAndSheRests() {
        draw(HiveReading().read(behind(), 1797801049282))
        assertEquals(listOf("work %0", "background"), row("agent").first())
        assertEquals(PaneLook.Bee.RESTING to PaneLook.Tone.WAX, behind().single().panes[0].look.run { bee to tone })
        phone.runOnIdle { reading = HiveReading().read(behind(mode = "waiting"), 1797801052282) }
        assertEquals("helpers of hers are her work", listOf("work %0", "working"), row("agent").first())
    }

    @Test @Config(qualifiers = "tr-rTR") fun aProgramBehindHerIsNamedInTurkish() {
        draw(HiveReading().read(behind(), 1797801049282))
        assertEquals(listOf("work %0", "arka planda"), row("agent").first())
    }

    /** She flies home when only the program is left, and nobody is told that she is done. That comes with her own word. */
    @Test fun theBeeComesHomeToAProgramThatRunsOn() {
        val works = HiveStory().read(behind(mode = null), 0)
        val rests = works.read(behind(), 3_000)
        assertEquals(listOf(HiveStory.Place.OUT, HiveStory.Place.HOME), listOf(works, rests).map { it.workers.first().place })
        assertEquals("working, resting, done", listOf(0, 1, 0), rests.tally.run { listOf(working, resting, done) })
        assertEquals(HiveStory.Turn(Pane.State.IDLE, "%0", 1), rests.turn)
        assertEquals("no dance", null to false, rests.beat to rests.workers.first().hasHoney)
        val done = rests.read(behind(state = "done"), 6_000)
        assertEquals(HiveStory.Beat.Kind.HONEY to "%0", done.beat?.run { kind to pane })
    }
}
