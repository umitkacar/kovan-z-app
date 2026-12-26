package io.github.umitkacar.kovanz.several

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.Inbox
import io.github.umitkacar.kovanz.contract.Pane
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkPage
import io.github.umitkacar.kovanz.contract.Work
import io.github.umitkacar.kovanz.hive.HiveReading
import io.github.umitkacar.kovanz.hive.Written
import io.github.umitkacar.kovanz.hive.sessionsOf
import io.github.umitkacar.kovanz.several.Answers.Found
import io.github.umitkacar.kovanz.talk.AnswerTo.State
import io.github.umitkacar.kovanz.talk.SayResult
import io.github.umitkacar.kovanz.talk.TalkRead
import io.github.umitkacar.kovanz.talk.TalkWay
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What each has said to a message to several, read out of their talks. */
@RunWith(RobolectricTestRunner::class)
class AnswersTest {
    /** The talks of a computer. A page has [size] items, as in the contract the last ones. */
    private inner class Computer : TalkWay {
        val talks = mutableMapOf<Int, List<TalkItem>>()
        val sources = mutableMapOf<Int, String>()
        val doing = mutableMapOf<Int, Work>()
        val lost = mutableSetOf<Int>()
        var size = 30
        val calls = mutableListOf<String>()
        private fun number(agent: AgentId) = agent.pin.substringAfterLast('.').toInt()
        private fun source(number: Int) = sources[number] ?: "s-$number"
        private fun page(number: Int, items: List<TalkItem>, hasMore: Boolean) =
            if (number in lost) TalkRead.Lost else TalkRead.Page(TalkPage(source(number), source(number) + "/" + talks[number].orEmpty().size, items, hasMore, doing[number]))

        override suspend fun latest(agent: AgentId): TalkRead = number(agent).let { calls += "latest $it"; val all = talks[it].orEmpty(); page(it, all.takeLast(size), all.size > size) }
        override suspend fun newer(agent: AgentId, cursor: String): TalkRead = number(agent).let {
            calls += "newer $it"
            if (cursor.substringBefore('/') != source(it)) TalkRead.Changed else page(it, talks[it].orEmpty().drop(cursor.substringAfter('/').toInt()), false)
        }
        override suspend fun older(agent: AgentId, item: String): TalkRead = number(agent).let {
            calls += "older $it"
            val before = talks[it].orEmpty().takeWhile { one -> one.id != item }
            page(it, before.takeLast(size), before.size > size)
        }
        override suspend fun say(text: String, agent: AgentId, id: UUID, files: List<UUID>): SayResult = throw AssertionError("nothing is sent from here")
    }

    private val computer = Computer()
    private var atMs = 0L
    private val answers = Answers(computer) { atMs }
    private val work = Work(read = 1, edited = 0, ran = 0, other = 0, failed = 0, steps = emptyList())
    private val message = ToSeveral(null, "[Written]", 0, List(3) { ToSeveral.One(AgentId("1.2.3.4.${it + 1}", "${it + 1}.1"), tried = true, end = ToSeveral.End.Has, talk = "s-${it + 1}") })
    private fun idOf(number: Int) = message.ones[number - 1].id
    private fun item(id: Int, text: String, said: UUID? = null, isMine: Boolean = said != null) = TalkItem("i-$id", id.toLong(), if (isMine) TalkItem.Who.ME else TalkItem.Who.AGENT, text, false, null, said)
    private fun hive(vararg states: String, seenMs: Long = 1_000) =
        HiveReading().read(sessionsOf("garden" to states.mapIndexed { i, it -> Written(i + 1, "web-$i", it) }).map { it.copy(panes = it.panes.map { pane -> if (pane.state == Pane.State.WORKING) pane else pane.copy(reach = pane.reach?.copy(turn = null)) }) }, 1, inbox = Inbox(emptyList(), emptyList(), true, seenMs))
    private fun looks(hive: HiveReading = hive("idle", "idle", "idle")) = runBlocking { answers.round(message.askable) { hive } }
    private fun said(number: Int) = answers.answer(idOf(number))?.let { it.state to it.words.map { one -> one.text } }

    init { for (number in 1..3) computer.talks[number] = listOf(item(1, "Before."), item(2, "How far are you?", idOf(number))) }

    @Test fun eachRowHasTheWordsToThisMessage() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "All is green.")
        computer.talks[2] = computer.talks.getValue(2) + item(3, "I look.")
        assertNull("nobody has looked", answers[idOf(1)])
        assertFalse(answers.isWhole)
        looks(hive("idle", "working", "idle"))
        assertTrue(answers.isWhole)
        assertEquals(State.ANSWERED to listOf("All is green."), said(1))
        assertEquals(State.SO_FAR to listOf("I look."), said(2))
        assertEquals(State.NOT_YET to emptyList<String>(), said(3))
    }

    /** With twenty names each needless call counts. */
    @Test fun whoeverHasAnsweredIsAskedAgainOnlyWhenSheStandsOtherwise() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "All is green.")
        looks()
        computer.calls.clear()
        looks()
        assertEquals(emptyList<String>(), computer.calls)
        atMs += 10_000
        looks()
        assertEquals("the two who have not answered, and only what is new", listOf("newer 2", "newer 3"), computer.calls)
        computer.calls.clear()
        looks(hive("working", "idle", "idle"))
        assertEquals(listOf("newer 1"), computer.calls)
    }

    @Test fun whatComesLaterIsJoined() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "I look.")
        val works = hive("working", "idle", "idle")
        looks(works)
        assertEquals(State.SO_FAR to listOf("I look."), said(1))
        computer.talks[1] = computer.talks.getValue(1) + item(4, "All is green.")
        looks(hive("done", "idle", "idle"))
        assertEquals(State.ANSWERED to listOf("I look.", "All is green."), said(1))
    }

    @Test fun aLongTurnIsReadBackToTheMessage() {
        computer.size = 4
        computer.talks[1] = computer.talks.getValue(1) + (3..12).map { item(it, "Step $it.") }
        looks()
        assertEquals(State.ANSWERED to 10, said(1)!!.let { it.first to it.second.size })
        assertEquals(listOf("latest 1", "older 1", "older 1"), computer.calls.filter { it.endsWith("1") })
    }

    /** One that lies too far back is not searched for without an end. */
    @Test fun aMessageTooFarBackIsNotFound() {
        computer.size = 1
        computer.talks[1] = computer.talks.getValue(1) + (3..40).map { item(it, "Step $it.") }
        looks()
        assertEquals(State.NOT_THERE to emptyList<String>(), said(1))
        assertEquals(11, computer.calls.count { it.endsWith("1") })
    }

    /** Its name says nothing as long as the talk goes on further back. */
    @Test fun aSearchThatGaveUpKnowsOfNoNewConversation() {
        computer.size = 1
        computer.sources[1] = "other"
        computer.talks[1] = computer.talks.getValue(1) + (3..40).map { item(it, "Step $it.") }
        looks()
        assertEquals(State.NOT_THERE to emptyList<String>(), said(1))
    }

    /** What she says in the new conversation is no answer to this message. */
    @Test fun aConversationBegunAnewShowsNoWords() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "I look.")
        looks(hive("working", "idle", "idle"))
        computer.sources[1] = "other"
        computer.talks[1] = listOf(item(9, "Hello.", isMine = true), item(10, "All is new."))
        looks()
        assertEquals(Found.BegunAnew, answers[idOf(1)])
        assertNull(answers.answer(idOf(1)))
    }

    /** Before her first word her talk has another name. */
    @Test fun theFirstWordOfATalkIsNoNewConversation() {
        computer.sources[1] = "with-a-file"
        computer.talks[1] = listOf(item(2, "How far are you?", idOf(1)), item(3, "All is green."))
        looks()
        assertEquals(State.ANSWERED to listOf("All is green."), said(1))
    }

    @Test fun whoeverCouldNotBeReadIsAskedAgain() {
        computer.lost += 1
        looks()
        assertEquals(Found.NotRead, answers[idOf(1)])
        computer.lost.clear()
        computer.talks[1] = computer.talks.getValue(1) + item(3, "All is green.")
        looks()
        assertEquals("not at once", Found.NotRead, answers[idOf(1)])
        atMs += 10_000
        looks()
        assertEquals(State.ANSWERED to listOf("All is green."), said(1))
    }

    /** An item never changes. Only whether more has come is not known then. */
    @Test fun aLostCallTakesNoWordsAway() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "I look.")
        looks(hive("working", "idle", "idle"))
        computer.lost += 1
        looks()
        assertEquals("she rests, and nobody has read her last words", State.PERHAPS_MORE to listOf("I look."), said(1))
        computer.lost.clear()
        computer.talks[1] = computer.talks.getValue(1) + item(4, "All is green.")
        atMs += 10_000
        looks()
        assertEquals(State.ANSWERED to listOf("I look.", "All is green."), said(1))
    }

    private fun HiveReading.without(number: Int) = copy(sessions = sessions.map { it.copy(panes = it.panes.filter { pane -> pane.name != "web-${number - 1}" }) })

    @Test fun whoeverHasGoneIsNotAtWork() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "I look.")
        val works = hive("working", "blocked", "idle")
        looks(works)
        assertEquals(listOf(State.SO_FAR, State.ASKS), listOf(said(1)?.first, said(2)?.first))
        computer.calls.clear()
        looks(works.without(1).without(2))
        assertEquals(State.PERHAPS_MORE to listOf("I look."), said(1))
        assertEquals("nor does she ask", State.NOT_YET, said(2)?.first)
        assertEquals(emptyList<String>(), computer.calls)
        looks(works)
        assertEquals("she is there again", listOf(State.SO_FAR, State.ASKS), listOf(said(1)?.first, said(2)?.first))
    }

    @Test fun aSilentComputerKnowsOfNobodyAtWork() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "I look.")
        computer.talks[3] = computer.talks.getValue(3) + item(3, "All is green.")
        val works = hive("working", "working", "idle")
        looks(works)
        looks(works.lost())
        assertEquals(listOf(State.PERHAPS_MORE, State.NOT_YET, State.ANSWERED), (1..3).map { said(it)?.first })
    }

    /** Whoever is still to be read would cost a call without an answer. */
    @Test fun aComputerThatFallsSilentInTheMiddleIsAskedNoMore() {
        val works = hive("working", "working", "working")
        looks(works)
        computer.calls.clear()
        atMs += 10_000
        runBlocking { answers.round(message.askable) { if (computer.calls.isEmpty()) works else works.lost() } }
        assertEquals(listOf("newer 1"), computer.calls)
        assertEquals(List(3) { State.NOT_YET }, (1..3).map { said(it)?.first })
    }

    @Test fun wordsThatWereSeenAreNotNewBehindALostCall() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "All is green.")
        looks()
        answers.leaves()
        computer.lost += 1
        looks(hive("done", "idle", "idle"))
        assertEquals(State.PERHAPS_MORE, said(1)?.first)
        answers.leaves()
        computer.lost.clear()
        atMs += 10_000
        looks(hive("done", "idle", "idle"))
        assertEquals(State.ANSWERED to false, said(1)?.first to answers.isNew(idOf(1)))
    }

    @Test fun aMarkInAnAddressIsNoQuestion() {
        for (text in listOf("Shall I go on?", "Shall I go on?\nThen say so.", "**Which one?**", "Really?!", "\"Now?\" she asked", "続けますか？", "What??")) assertTrue(text, hasQuestion(text))
        for (text in listOf("https://example.org/?page=2", "a?.b", "All is green.")) assertFalse(text, hasQuestion(text))
    }

    /** It is looked for while the page is drawn. */
    @Test fun aLongRowOfMarksIsReadAtOnce() {
        val text = "?".repeat(100_000) + "a"
        val began = System.nanoTime()
        assertFalse(hasQuestion(text))
        assertTrue(System.nanoTime() - began < 1_000_000_000)
    }

    /** The phone has not kept it. */
    @Test fun theMessageComesBackOutOfHerTalk() {
        assertNull(answers.asked(message.ones.map { it.id }))
        looks()
        assertEquals("How far are you?", answers.asked(message.ones.map { it.id })?.text)
        assertNull("it belongs to another one", answers.asked(listOf(UUID.randomUUID())))
    }

    @Test fun anOldReadingAsksNobody() {
        looks(hive("idle", "idle", "idle").lost())
        assertEquals(emptyList<String>() to false, computer.calls to answers.isWhole)
    }

    /** What the person has seen here is not called new the next time. */
    @Test fun onlyWhatCameSinceTheLastLookIsNew() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "All is green.")
        looks()
        assertFalse("the first look has nothing to compare with", answers.isNew(idOf(1)))
        answers.leaves()
        computer.talks[2] = computer.talks.getValue(2) + item(3, "Two are red.")
        atMs += 10_000
        looks()
        assertEquals(listOf(false, true, false), (1..3).map { answers.isNew(idOf(it)) })
        answers.leaves()
        assertFalse(answers.isNew(idOf(2)))
    }

    /** Another message, or a row whose fate changed: nothing of before stands there. */
    @Test fun onlyWhoeverHasItIsAsked() {
        looks()
        computer.calls.clear()
        val other = message.copy(ones = message.ones.map { if (it.id == idOf(1)) it.copy(end = null) else it })
        runBlocking { answers.round(other.askable) { hive("working", "working", "working") } }
        assertNull(answers[idOf(1)])
        assertEquals(listOf("newer 2", "newer 3"), computer.calls)
    }

    @Test fun aToolInHerHandIsNoEnd() {
        computer.talks[1] = computer.talks.getValue(1) + item(3, "I look.")
        computer.doing[1] = work
        looks()
        assertEquals(State.SO_FAR, said(1)?.first)
    }
}
