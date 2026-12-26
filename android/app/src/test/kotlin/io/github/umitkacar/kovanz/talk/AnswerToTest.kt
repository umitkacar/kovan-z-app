package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.Reach
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Work
import io.github.umitkacar.kovanz.talk.AnswerTo.State
import java.io.File
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AnswerToTest {
    private val mine = UUID.randomUUID()
    private val work = Work(read = 1, edited = 0, ran = 0, other = 0, failed = 0, steps = emptyList())

    /** "me" is the message, "me2" one of another id, "typed" one of the computer, "work" her steps, and all else her words. */
    private fun talk(vararg what: String) = what.mapIndexed { i, it ->
        val isMine = it.startsWith("me") || it == "typed"
        TalkItem("i-$i", 100L + i, if (isMine) TalkItem.Who.ME else TalkItem.Who.AGENT, it.takeIf { it != "work" }, isCut = false, work = work.takeIf { _ -> it == "work" },
            said = if (it == "me") mine else if (it == "me2") UUID.randomUUID() else null)
    }
    private fun pane(state: Pane.State, turn: String? = null, detail: String? = null) =
        Pane("%1", "web-shop", "claude", state, detail, needsAttention = false, reach = Reach(null, hasTalk = true, refusal = null, asks = false, question = null, screen = emptyList(), turn = turn))
    private val rests = pane(Pane.State.IDLE)
    private val works = pane(Pane.State.WORKING, turn = "7")
    private fun answer(vararg what: String, pane: Pane = rests, doing: Work? = null, seenMs: Long? = 1_000) = AnswerTo.of(talk(*what), doing, mine, pane, seenMs)
    private val AnswerTo.said get() = words.map { it.text }

    @Test fun whatSheSaysBehindTheMessageIsHerAnswer() {
        val answer = answer("Shall I go on?", "me", "I look.", "work", "All is green.")
        assertEquals(State.ANSWERED to listOf("I look.", "All is green."), answer.state to answer.said)
        assertEquals("i-1" to false, answer.message to answer.isShared)
    }

    /** A false "answered" is the worst that can stand there. */
    @Test fun nothingIsAnAnswerBeforeSheRestsForCertain() {
        assertEquals(State.SO_FAR, answer("me", "I look.", pane = works).state)
        assertEquals("she has taken a tool in hand", State.SO_FAR, answer("me", "I look.", doing = work).state)
        assertEquals("a turn goes on", State.SO_FAR, answer("me", "I look.", pane = pane(Pane.State.IDLE, turn = "7")).state)
        assertEquals("nobody could read her", State.PERHAPS_MORE, answer("me", "I look.", pane = pane(Pane.State.UNKNOWN)).state)
        assertEquals("the look is older than her words", State.PERHAPS_MORE, answer("me", "I look.", seenMs = 100).state)
        assertEquals("nobody knows how old the look is", State.PERHAPS_MORE, answer("me", "I look.", seenMs = null).state)
        assertEquals("the look is as old as her words", State.ANSWERED, answer("me", "I look.", seenMs = 101).state)
    }

    @Test fun aQuestionAndAnErrorAreNoAnswer() {
        assertEquals(State.ASKS, answer("me", "I look.", pane = pane(Pane.State.BLOCKED)).state)
        assertEquals(State.ASKS, answer("me", pane = pane(Pane.State.BLOCKED)).state)
        val failed = pane(Pane.State.UNKNOWN, detail = "last_turn_failed")
        assertEquals(State.FAILED, answer("me", "The line broke.", pane = failed).state)
        assertEquals("that error was before she began again", State.PERHAPS_MORE, answer("me", "I look.", pane = failed, seenMs = 100).state)
    }

    @Test fun whoeverRestsWithADraftInHerFieldHasAnswered() =
        assertEquals(State.ANSWERED, answer("me", "Done.", pane = pane(Pane.State.UNKNOWN, detail = "composer_has_text")).state)

    /** It can have come into the middle of her turn. */
    @Test fun wordsBeforeANextMessageAreNotCalledAnAnswer() {
        for (next in listOf("me2", "typed")) {
            val answer = answer("me", "I look.", next, "All is green.")
            assertEquals(State.WENT_ON to listOf("I look."), answer.state to answer.said)
        }
    }

    @Test fun twoMessagesBeforeSheSpeaksShareHerWords() {
        val answer = answer("me", "work", "me2", "typed", "All is green.")
        assertEquals("they may be for the second one alone", State.SHARED to listOf("All is green."), answer.state to answer.said)
        assertEquals("i-0" to true, answer.message to answer.isShared)
        val more = answer("me", "me2", "All is green.", "typed", "Another thing.")
        assertEquals(State.WENT_ON to listOf("All is green."), more.state to more.said)
        assertEquals(State.AT_WORK, answer("me", "me2", pane = works).state)
    }

    @Test fun withoutAWordItSaysWhetherAnythingIsStillToCome() {
        assertEquals(State.NOT_YET, answer("me").state)
        assertEquals(State.AT_WORK, answer("me", pane = works).state)
        assertEquals(State.AT_WORK, answer("me", doing = work).state)
        assertEquals("the look is older than her steps, and nobody knows that she works", State.NOT_YET, answer("me", "work", seenMs = 100).state)
        assertEquals(State.WITHOUT_WORDS, answer("me", "work").state)
        assertEquals("blanks are no words", State.WITHOUT_WORDS, answer("me", "work", " ").state)
    }

    /** She has gone, or the computer is silent. */
    @Test fun nobodyIsAtWorkOutOfSight() {
        assertEquals(State.PERHAPS_MORE to listOf("I look."), answer("me", "I look.", pane = works).unseen().let { it.state to it.said })
        assertEquals(State.PERHAPS_MORE, answer("me", "I look.", pane = pane(Pane.State.BLOCKED)).unseen().state)
        assertEquals(State.NOT_YET, answer("me", pane = works).unseen().state)
        assertEquals(State.NOT_YET, answer("me", pane = pane(Pane.State.BLOCKED)).unseen().state)
        assertEquals("what was over stays so", State.ANSWERED, answer("me", "All is green.").unseen().state)
    }

    @Test fun aMessageThatIsNotThereHasNoWords() {
        val answer = answer("typed", "All is green.")
        assertEquals(AnswerTo(State.NOT_THERE), answer)
        assertNull(answer.message)
    }

    /** The talk of the contract, in which she still works. */
    @Test fun theTalkOfTheContractIsReadSo() {
        val body = JSONObject(File(System.getProperty("kovanz.contract")!!, "talk.json").readText()).getJSONObject("reply").getJSONObject("body")
        val page = TalkPage.of(Reply.read(200, body.toString().toByteArray()))
        val said = UUID.fromString("6f1c2d34-5b6a-4c7d-8e9f-0123456789ab")
        val answer = AnswerTo.of(page.items, page.doing, said, works, body.getLong("captured_ms"))
        assertEquals(State.SO_FAR to listOf("110 test geçti, hata yok."), answer.state to answer.said)
        assertEquals(State.ANSWERED, AnswerTo.of(page.items, null, said, rests, body.getLong("captured_ms")).state)
    }
}
