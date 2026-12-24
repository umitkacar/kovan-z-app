package io.github.umitkacar.kovanz.talk

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.InTheLanguageOfTheTexts
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkPage
import java.io.File
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The talk drawn from tests/contract/v2/talk.json, read as the app reads a computer's answer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h800dp")
class TalkViewTest {
    @get:Rule val phone = createAndroidComposeRule<ComponentActivity>()
    private var reading by mutableStateOf(TalkReading())
    private var asks by mutableStateOf(false)
    private var hasCard by mutableStateOf(false)
    private val seen = mutableListOf<String>()
    private var older = 0

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    private fun page(change: (JSONObject) -> Unit = {}): TalkPage {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "talk.json").readText()).getJSONObject("reply")
        change(reply.getJSONObject("body").getJSONObject("data"))
        return TalkPage.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray()))
    }
    private fun words(id: String, text: String, atMs: Long = 1797801049282) = JSONObject().put("id", id).put("at_ms", atMs).put("who", "agent").put("cut", false).put("text", text)
    /** A talk of so many of her answers, each one several lines high. */
    private fun long(from: Int, to: Int, more: Boolean = false) = page { data ->
        data.put("items", JSONArray((from..to).map { words("n$it", "answer $it\n\nline\n\nline\n\nline") })).put("more", more).put("doing", JSONObject.NULL)
    }
    private fun draw(first: TalkReading) {
        reading = first
        phone.setContent { InTheLanguageOfTheTexts { HiveTheme { TalkView(reading, reading.activity(isWorking = true, asks), asked = if (hasCard) ({ Box(Modifier.testTag("card").fillMaxWidth().height(300.dp)) }) else null, seen = { seen += it }) { older++ } } } }
        phone.waitForIdle()
    }
    private fun texts(tag: String) = phone.onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("|") { it.text } }

    @Test fun theTalkOfTheContract() {
        draw(TalkReading().latest(page(), 1797801049282))
        phone.onNodeWithText("Testleri çalıştır, sonra özetle.").assertIsDisplayed()
        phone.onNodeWithText("110 test geçti, hata yok.").assertIsDisplayed()
        assertEquals(listOf("12 files read · 2 edited · 1 command run"), texts("work"))
        assertEquals("one time, at the beginning", 1, texts("time").size)
        assertEquals("the step that runs, and no count of it as done", listOf("Bash  swift build"), texts("now"))
        phone.onNodeWithText("Earlier in this talk").performClick()
        assertEquals(1, older)
    }

    @Test @Config(qualifiers = "tr-rTR-w400dp-h800dp") fun inTurkish() {
        draw(TalkReading().latest(page { it.put("doing", JSONObject.NULL) }, 1797801049282))
        assertEquals(listOf("12 dosya okudu · 2 dosya düzenledi · 1 komut çalıştırdı"), texts("work"))
        assertEquals(listOf("Düşünüyor"), texts("now"))
    }

    @Test fun aTapOpensTheStepsOfHerWork() {
        draw(TalkReading().latest(page(), 1))
        assertEquals(emptyList<String>(), texts("step"))
        phone.onNodeWithTag("work").performClick()
        assertEquals(listOf("Bash|swift test", "Read|Hive.swift"), texts("step"))
        phone.onNodeWithTag("work").performClick()
        assertEquals(emptyList<String>(), texts("step"))
    }

    private fun refused() = JSONObject(File(System.getProperty("kovanz.contract")!!, "talk.json").readText()).getJSONObject("refused").getJSONObject("work")

    /** Somebody said No to a step: it has not run, and nothing here says that it ran or failed. */
    @Test fun aDeniedStepHasNotRun() {
        val denied = refused()
        draw(TalkReading().latest(page { data -> data.getJSONArray("items").getJSONObject(1).put("work", denied); data.put("doing", denied) }, 1))
        assertEquals(listOf("1 denied, not run"), texts("work"))
        assertEquals("one that was denied is not the step that runs", listOf("Bash  Remove the old build|1 denied, not run"), texts("now"))
        phone.onNodeWithContentDescription("Denied, not run").assertDoesNotExist()
        phone.onNodeWithTag("work").performClick()
        assertEquals(listOf("Bash|Remove the old build"), texts("step"))
        phone.onNodeWithContentDescription("Denied, not run").assertIsDisplayed()
    }

    @Test fun deniedAndFailedStandBesideEachOther() {
        draw(TalkReading().latest(page { data -> data.getJSONArray("items").getJSONObject(1).put("work", refused().put("ran", 3).put("failed", 3)) }, 1))
        assertEquals(listOf("3 commands run · 2 failed · 1 denied, not run"), texts("work"))
    }

    @Test fun codeKeepsItsColumnsAndNothingOfHersIsHidden() {
        val code = "a  b\n" + "x".repeat(200)
        draw(TalkReading().latest(page { it.put("items", JSONArray(listOf(words("1", "## Done\n\n1. first\n\n```\n$code\n```").put("cut", true), JSONObject().put("id", "2").put("at_ms", 1).put("who", "agent").put("newer", 1)))) }, 1))
        phone.onNodeWithText("Done").assertIsDisplayed()
        assertEquals(1, phone.onAllNodesWithTag("code").fetchSemanticsNodes().size)
        val height = phone.onNodeWithText(code).fetchSemanticsNode().size.height
        assertTrue("two lines of code, not wrapped: $height", height < 80 * phone.density.density)
        phone.onNodeWithText("The rest is too long for the phone. It is on the computer.").assertIsDisplayed()
        phone.onNodeWithText("Something this app cannot show").assertIsDisplayed()
    }

    @Test fun aTimeStandsAfterAQuarterOfAnHourOfSilence() {
        val start = 1797801049282
        val at = listOf(start, start + 15 * 60_000, start + 30 * 60_000 + 1)
        draw(TalkReading().latest(page { it.put("items", JSONArray(at.mapIndexed { i, ms -> words("$i", "w$i", ms) })) }, start))
        assertEquals(2, texts("time").size)
    }

    @Test fun aQuestionStandsAfterHerLastWordsAndComesIntoSight() {
        draw(TalkReading().latest(long(1, 20), 1))
        phone.runOnIdle { asks = true; hasCard = true }
        phone.waitForIdle()
        phone.onNodeWithTag("card").assertIsDisplayed()
        val card = phone.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot
        assertTrue("below her words", phone.onNodeWithText("answer 20").fetchSemanticsNode().boundsInRoot.bottom <= card.top)
        assertTrue("whole: $card", card.height >= 299 * phone.density.density)
    }

    @Test fun aQuestionCanBeAnsweredWithoutATalk() {
        hasCard = true
        draw(TalkReading().withoutTalk())
        phone.onNodeWithText("No record of this talk").assertIsDisplayed()
        phone.onNodeWithTag("card").assertIsDisplayed()
    }

    @Test fun itOpensAtTheEndAndMovesOnWithHer() {
        draw(TalkReading().latest(long(1, 20), 1))
        phone.onNodeWithText("answer 20").assertIsDisplayed()
        phone.onNodeWithText("Latest").assertDoesNotExist()
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.waitForIdle()
        phone.onNodeWithText("answer 24").assertIsDisplayed()
        assertEquals("n24", seen.last())
    }

    @Test fun aReaderWhoWentBackStaysThere() {
        draw(TalkReading().latest(long(1, 20), 1))
        phone.onNodeWithTag("talk").performTouchInput { swipeDown() }
        phone.onNodeWithText("Latest").assertIsDisplayed()
        val before = texts("hers").size to phone.onAllNodesWithTag("hers").fetchSemanticsNodes().first().positionInRoot
        phone.runOnIdle { reading = reading.newer(long(21, 24), 2)!! }
        phone.waitForIdle()
        assertEquals(before, texts("hers").size to phone.onAllNodesWithTag("hers").fetchSemanticsNodes().first().positionInRoot)
        phone.onNodeWithText("Latest").performClick()
        phone.onNodeWithText("answer 24").assertIsDisplayed()
        phone.onNodeWithText("Latest").assertDoesNotExist()
    }

    @Test fun itOpensAtTheFirstUnread() {
        draw(TalkReading(source = "s-1", lastRead = "n5").latest(long(1, 20), 1))
        val mark = phone.onNodeWithTag("unread").assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
        assertTrue("at the top: $mark", mark < 60 * phone.density.density)
        phone.onNodeWithText("answer 6").assertIsDisplayed()
        phone.onNodeWithText("answer 20").assertDoesNotExist()
        phone.onNodeWithText("Latest").assertIsDisplayed()
        assertTrue("what is below the edge was not seen: $seen", "n20" !in seen)
    }

    @Test fun olderWordsComeInAboveAndNothingJumps() {
        draw(TalkReading(source = "s-1", lastRead = "n10").latest(long(11, 30, more = true), 1))
        phone.onNodeWithTag("talk").performTouchInput { swipeDown() }
        phone.onNodeWithText("Earlier in this talk").performClick()
        phone.runOnIdle { reading = reading.older(long(1, 10)) }
        phone.waitForIdle()
        val place = phone.onNodeWithText("answer 11").assertIsDisplayed().fetchSemanticsNode().positionInRoot.y
        assertTrue("the old first one is still at the top: $place", place < 120 * phone.density.density)
        phone.onNodeWithText("Earlier in this talk").assertDoesNotExist()
    }

    @Test fun whenTheComputerIsSilentTheTalkStaysAndSaysSo() {
        draw(TalkReading().latest(page(), 1797801049282))
        assertEquals(emptyList<String>(), texts("old"))
        phone.runOnIdle { reading = reading.lost() }
        phone.onNodeWithText("110 test geçti, hata yok.").assertIsDisplayed()
        assertTrue(phone.onNodeWithText("The computer does not answer. As of", substring = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text.contains(":10"))
        assertEquals("nothing goes on for certain", emptyList<String>(), texts("now"))
    }

    @Test fun aQuestionStopsTheMovingLine() {
        draw(TalkReading().latest(page(), 1))
        assertEquals(1, texts("now").size)
        phone.runOnIdle { asks = true }
        assertEquals(emptyList<String>(), texts("now"))
    }

    @Test fun nothingToShowIsSaidInWords() {
        draw(TalkReading())
        phone.onNodeWithText("Reading the talk").assertIsDisplayed()
        phone.runOnIdle { reading = reading.lost() }
        phone.onNodeWithText("The computer does not answer").assertIsDisplayed()
        phone.runOnIdle { reading = reading.withoutTalk() }
        phone.onNodeWithText("No record of this talk").assertIsDisplayed()
        phone.runOnIdle { reading = reading.latest(page { it.put("items", JSONArray()) }, 1) }
        phone.onNodeWithText("Nothing said yet").assertIsDisplayed()
    }
}
