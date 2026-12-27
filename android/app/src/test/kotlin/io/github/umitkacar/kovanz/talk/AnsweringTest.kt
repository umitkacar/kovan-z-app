package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.contract.TalkTextTest
import io.github.umitkacar.kovanz.contract.Tap
import io.github.umitkacar.kovanz.talk.Answering.Phase
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The rules of an answer, case by case as AnsweringTests of the iPhone app at 1459d723. */
@RunWith(RobolectricTestRunner::class)
class AnsweringTest {
    private data class Asked(val n: Int, val hash: String, val id: UUID)

    /** A computer whose answers are written down before. It remembers what it was asked. */
    private class Computer(vararg results: AnswerResult) : AnswerWay {
        private val results = results.toMutableList()
        val asked = mutableListOf<Asked>()
        val taps = mutableListOf<Tap?>()
        var meanwhile: () -> Unit = {}
        override suspend fun answer(n: Int, hash: String, agent: AgentId, id: UUID, tap: Tap?): AnswerResult {
            asked += Asked(n, hash, id)
            taps += tap
            meanwhile()
            return results.removeFirstOrNull() ?: AnswerResult.NO_ANSWER
        }
    }

    private var now = 5_000L
    private val her = AgentId("1.2.3", "70.99")
    private val yesAndNo = listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY))
    private fun question(hash: String = "a", title: String = "?", detail: String? = null, command: String? = null, isCut: Boolean = false, isAltered: Boolean = false, isAnswerable: Boolean = true, choices: List<Choice> = yesAndNo) =
        Question(hash, title, detail, command, isCut, isAltered, isAnswerable, choices)
    private fun answering(first: Question = question()) = Answering({ now }, pauseMs = 1).also { it.show(first, her); now += Answering.SETTLING_MS }

    @Test fun oneTapIsOneAnswer() = runBlocking {
        val computer = Computer(AnswerResult.SENT)
        val answering = answering()
        assertTrue(answering.answer(1, "a", computer))
        assertEquals(Phase.Sent(1), answering.phase)
        assertFalse("the word has been given", answering.answer(2, "a", computer))
        assertEquals(listOf(1), computer.asked.map { it.n })
    }

    /** Her screen shows for a moment more what was answered. */
    @Test fun behindAnAnswerHerOldScreenIsNoNewWait() = runBlocking {
        val answering = answering()
        assertEquals("nothing was answered", 0L, answering.settlesForMs)
        val computer = Computer(AnswerResult.SENT).apply { meanwhile = { now += 3_000; assertEquals("from the tap on", 1_000L, answering.settlesForMs) } }
        answering.answer(1, "a", computer)
        assertEquals("and anew when the computer has it", 4_000L, answering.settlesForMs)
        now += 3_999
        assertEquals(1L, answering.settlesForMs)
        now += 60_000
        assertEquals("it ends by itself", 0L, answering.settlesForMs)
        for (result in listOf(AnswerResult.UNCERTAIN, AnswerResult.LATE, AnswerResult.QUESTION_CHANGED))
            assertEquals("$result", 0L, answering().also { it.answer(1, "a", Computer(result)) }.settlesForMs)
        val next = answering().also { it.answer(1, "a", Computer(AnswerResult.SENT)); it.show(question("b"), her) }
        assertEquals("another question", 0L, next.settlesForMs)
    }

    @Test fun twoTapsAtOnceAreOneAnswer() = runBlocking {
        val word = CompletableDeferred<AnswerResult>()
        val asked = mutableListOf<Int>()
        val slow = AnswerWay { n, _, _, _, _ -> asked += n; word.await() }
        val answering = answering()
        val first = launch { answering.answer(1, "a", slow) }
        yield()
        assertEquals(Phase.Sending(1), answering.phase)
        assertFalse(answering.answer(2, "a", slow))
        word.complete(AnswerResult.SENT)
        first.join()
        assertEquals(listOf(1), asked)
        assertEquals(Phase.Sent(1), answering.phase)
    }

    @Test fun aThumbOnItsWayDoesNotMeetTheNextQuestion() = runBlocking {
        val computer = Computer(AnswerResult.SENT)
        val answering = answering()
        answering.show(question("b"), her)
        assertFalse(answering.answer(1, "a", computer))
        now += Answering.SETTLING_MS - 1
        assertFalse("too soon", answering.answer(1, "b", computer))
        now += 1
        assertFalse("a yes to the question before is no yes to this one", answering.answer(1, "a", computer))
        assertTrue(answering.answer(1, "b", computer))
        assertEquals(listOf("b"), computer.asked.map { it.hash })
    }

    @Test fun aYesThatComesToTheSameQuestionWaitsAMomentToo() = runBlocking {
        val computer = Computer(AnswerResult.SENT)
        val answering = answering(question(isAltered = true))
        answering.show(question(), her)
        assertFalse("the thumb is on its way to the no", answering.answer(1, "a", computer))
        now += Answering.SETTLING_MS - 1
        assertFalse("too soon", answering.answer(1, "a", computer))
        now += 1
        assertTrue(answering.answer(1, "a", computer))
        assertEquals(listOf(1), computer.asked.map { it.n })
    }

    /** Else a question that is read anew each few seconds would lose touches. */
    @Test fun otherWordsAboveTheSameChoicesBeginNoMoment() = runBlocking {
        val answering = answering()
        answering.show(question(title = "?!"), her)
        assertTrue(answering.answer(1, "a", Computer(AnswerResult.SENT)))
    }

    @Test fun theSameQuestionAgainKeepsWhatWasDone() = runBlocking {
        val answering = answering()
        answering.answer(1, "a", Computer(AnswerResult.SENT))
        answering.show(question(title = "?!"), her)
        assertEquals("a reading that is a moment old still has it", Phase.Sent(1), answering.phase)
        answering.show(null, her)
        assertEquals(Phase.Ready, answering.phase)
        assertNull(answering.question)
    }

    /** The reading is often faster than the word, and whoever hears the page still has to know. */
    @Test fun whatBecameOfAnAnswerOutlivesItsQuestion() = runBlocking {
        for ((result, phase) in listOf(AnswerResult.SENT to Phase.Sent(1), AnswerResult.UNCERTAIN to Phase.Unsure, AnswerResult.ANSWERED_THERE to Phase.Failed(AnswerResult.ANSWERED_THERE))) {
            val answering = answering()
            assertNull(answering.end)
            answering.answer(1, "a") { _, _, _, _, _ -> answering.show(null, her); result }
            assertEquals(Phase.Ready to null, answering.phase to answering.question)
            val end = answering.end!!
            assertEquals("a" to phase, end.question.hash to end.phase)
            assertEquals("one voice says it", listOf(true, false), List(2) { answering.isFirstToSay(end) })
        }
    }

    @Test fun aWordThatComesBehindTheNextAnswerIsAnOlderOne() = runBlocking {
        val word = CompletableDeferred<AnswerResult>()
        val answering = answering()
        val first = launch { answering.answer(1, "a") { _, _, _, _, _ -> word.await() } }
        yield()
        answering.show(question("b"), her)
        now += Answering.SETTLING_MS
        answering.answer(1, "b", Computer(AnswerResult.SENT))
        assertEquals("b" to false, answering.end!!.run { question.hash to isOlder })
        word.complete(AnswerResult.SENT)
        first.join()
        assertEquals("a" to true, answering.end!!.run { question.hash to isOlder })
    }

    @Test fun theSameWordsOfAnotherAgentAreAnotherQuestion() = runBlocking {
        val answering = answering()
        answering.show(question(), AgentId("other", "1.1"))
        assertFalse(answering.answer(1, "a", Computer(AnswerResult.SENT)))
    }

    /** Half a minute counts from the tap, whatever a try has taken. */
    @Test fun eachTryBearsTheOneTap() = runBlocking {
        val computer = Computer()
        val answering = answering()
        val tapped = now
        computer.meanwhile = { now += 20_000 }
        answering.answer(1, "a", computer)
        assertEquals(List(Answering.TRIES) { Tap(tapped) }, computer.taps)
    }

    /** What is written into the list of answers goes to the disk first, and a disk can be slow. */
    @Test fun aYesDoesNotCountFromTheEndOfTheWriting() = runBlocking {
        val slow = object : AnswerBook {
            override fun begins(question: Question, choice: Choice): UUID { now += 10_000; return UUID.randomUUID() }
            override fun ends(id: UUID, result: AnswerResult?) = Unit
        }
        val computer = Computer(AnswerResult.SENT)
        val answering = Answering({ now }, pauseMs = 1, book = slow).also { it.show(question(), her); now += Answering.SETTLING_MS }
        val tapped = now
        answering.answer(1, "a", computer)
        assertEquals(listOf(Tap(tapped)), computer.taps)
    }

    /** What this app does not know can be a yes. */
    @Test fun onlyANoIsNeverTooLate() = runBlocking {
        val choices = Role.entries.mapIndexed { i, role -> Choice(i + 1, role.name, role) }
        for (choice in choices) {
            val computer = Computer(AnswerResult.SENT)
            answering(question(choices = choices)).answer(choice.n, "a", computer)
            assertEquals(choice.label, choice.role == Role.DENY, computer.taps.single() == null)
        }
    }

    @Test fun aLostWordIsAskedForAgainWithTheSameId() = runBlocking {
        val computer = Computer(AnswerResult.NO_ANSWER, AnswerResult.NO_ANSWER, AnswerResult.SENT)
        val answering = answering()
        answering.answer(1, "a", computer)
        assertEquals(Phase.Sent(1), answering.phase)
        assertEquals(3 to 1, computer.asked.size to computer.asked.map { it.id }.toSet().size)
    }

    @Test fun whatNobodyKnowsIsNotCalledSent() = runBlocking {
        for ((computer, calls) in listOf(Computer(AnswerResult.UNCERTAIN) to 1, Computer() to Answering.TRIES)) {
            val answering = answering()
            answering.answer(1, "a", computer)
            assertEquals(Phase.Unsure, answering.phase)
            assertFalse("never a second try by itself or by the thumb", answering.answer(1, "a", computer))
            assertEquals(calls, computer.asked.size)
        }
    }

    @Test fun aRefusalAfterALostWordIsStillADoubt() = runBlocking {
        for (refusal in listOf(AnswerResult.CLOCK, AnswerResult.LATE, AnswerResult.NOT_POSSIBLE)) {
            val computer = Computer(AnswerResult.NO_ANSWER, refusal, refusal)
            val answering = answering()
            answering.answer(1, "a", computer)
            assertEquals("$refusal: the first word may have arrived", Phase.Unsure, answering.phase)
            assertFalse("$refusal: a second tap would be a second answer", answering.answer(1, "a", computer))
            assertEquals("$refusal", 3 to 1, computer.asked.size to computer.asked.map { it.id }.toSet().size)
        }
    }

    @Test fun afterARefusalTheComputerMayStillSayThatItArrived() = runBlocking {
        val answering = answering()
        answering.answer(1, "a", Computer(AnswerResult.NO_ANSWER, AnswerResult.CLOCK, AnswerResult.SENT))
        assertEquals(Phase.Sent(1), answering.phase)
    }

    @Test fun anAnswerThatCameTooLateMayGoAgain() = runBlocking {
        val computer = Computer(AnswerResult.LATE, AnswerResult.SENT)
        val answering = answering()
        answering.answer(1, "a", computer)
        assertEquals(Phase.Failed(AnswerResult.LATE), answering.phase)
        assertTrue(answering.answer(1, "a", computer))
        assertEquals(Phase.Sent(1), answering.phase)
    }

    /** An older computer says "another question" for an answer that came too late. The same one stands there still. */
    @Test fun theSameQuestionThatStandsThereCanBeAnswered() = runBlocking {
        val computer = Computer(AnswerResult.QUESTION_CHANGED, AnswerResult.SENT)
        val answering = answering()
        answering.answer(1, "a", computer)
        val said = now
        now += 3_000
        for (began in listOf(said, null)) answering.show(question(), her, beganMs = began)
        answering.show(question(), her, isCertain = false, beganMs = now)
        assertEquals("an old reading, or one of a broken line, knows nothing", Phase.Failed(AnswerResult.QUESTION_CHANGED), answering.phase)
        answering.show(question(), her, beganMs = now)
        assertEquals(Phase.Failed(AnswerResult.LATE), answering.phase)
        assertEquals("and the page can say it", Phase.Failed(AnswerResult.LATE), answering.end!!.phase)
        assertFalse("the choices came back under the thumb", answering.answer(1, "a", computer))
        now += Answering.SETTLING_MS
        assertTrue(answering.answer(1, "a", computer))
        now += 3_000
        answering.show(question(), her, beganMs = now)
        assertEquals("her screen may lag behind the answer, and a second yes is never offered", Phase.Sent(1), answering.phase)
    }

    @Test fun aBrokenLineDoesNotForgetAnAnswerOnItsWay() = runBlocking {
        val computer = Computer()
        val answering = answering()
        computer.meanwhile = { answering.show(null, her, isCertain = false) }
        answering.answer(1, "a", computer)
        assertEquals("the person reads that nobody knows", Phase.Unsure, answering.phase)
        assertEquals("a", answering.underway?.hash)
        answering.show(question(), her) // the line is back, and the question still stands
        assertEquals(Phase.Unsure, answering.phase)
        answering.show(null, her) // a good reading: it is gone
        assertEquals(Phase.Ready, answering.phase)
        assertNull(answering.underway)
    }

    @Test fun aBrokenLineTakesTheButtonsAway() = runBlocking {
        val computer = Computer(AnswerResult.CLOCK)
        val answering = answering()
        assertNull("nothing has left the phone", answering.underway)
        answering.answer(1, "a", computer)
        assertEquals(Phase.Failed(AnswerResult.CLOCK), answering.phase) // here the person may try again, so buttons stand there
        assertNull(answering.underway)
        answering.show(null, her, isCertain = false)
        assertFalse(answering.answer(1, "a", computer))
    }

    @Test fun aNoSaysWhyAndOnlyTheClockMayBeTriedAgain() = runBlocking {
        for (why in listOf(AnswerResult.QUESTION_CHANGED, AnswerResult.ANSWERED_THERE, AnswerResult.AGENT_ENDED, AnswerResult.CHANGED, AnswerResult.NOT_POSSIBLE)) {
            val computer = Computer(why, AnswerResult.SENT)
            val answering = answering()
            answering.answer(1, "a", computer)
            assertEquals(Phase.Failed(why), answering.phase)
            assertFalse(answering.answer(1, "a", computer))
        }
        val computer = Computer(AnswerResult.CLOCK, AnswerResult.SENT)
        val answering = answering()
        answering.answer(1, "a", computer)
        answering.answer(1, "a", computer)
        assertEquals(Phase.Sent(1), answering.phase)
    }

    @Test fun aResultForTheQuestionBeforeSaysNothingAboutThisOne() = runBlocking {
        val computer = Computer(AnswerResult.SENT)
        val answering = answering()
        computer.meanwhile = { answering.show(question("b"), her) }
        answering.answer(1, "a", computer)
        assertEquals("b", answering.question?.hash)
        assertEquals(Phase.Ready, answering.phase)
    }

    /** Only here: on Android whoever waits for the word can be ended, for example with the screen. */
    @Test fun whoeverStopsWaitingDoesNotKnowWhetherItArrived() = runBlocking {
        val answering = answering()
        val waiting = launch { answering.answer(1, "a") { _, _, _, _, _ -> CompletableDeferred<AnswerResult>().await() } }
        yield()
        waiting.cancelAndJoin()
        assertEquals(Phase.Unsure, answering.phase)
        assertFalse(answering.answer(1, "a", Computer(AnswerResult.SENT)))
    }

    /** Only here too: the key of this phone can say no before anything is sent. */
    @Test fun withoutASignatureNothingWentAndTheReasonIsHeard() = runBlocking {
        val answering = answering()
        assertFalse("nothing was done, and the card says why", answering.answer(1, "a") { _, _, _, _, _ -> throw NoSignature(NoSignature.Why.NOT_RELEASED) })
        assertEquals("the person may try again", Phase.Unsigned(NoSignature.Why.NOT_RELEASED), answering.phase)
        assertFalse(answering.answer(1, "a") { _, _, _, _, _ -> throw NoSignature(NoSignature.Why.AWAY) })
        assertEquals("nobody looks at a locked phone", Phase.Ready, answering.phase)
        var calls = 0
        assertTrue(answering.answer(1, "a") { _, _, _, _, _ -> if (calls++ == 0) AnswerResult.NO_ANSWER else throw NoSignature(NoSignature.Why.FAILED) })
        assertEquals("the first try may have arrived", Phase.Unsure, answering.phase)
    }

    /** Another question stands there by now, and the word belongs to none that can be seen. */
    @Test fun theReasonIsHeardElsewhereWhenTheCardHasGone() = runBlocking {
        val answering = answering()
        assertThrows(NoSignature::class.java) { runBlocking { answering.answer(1, "a") { _, _, _, _, _ -> answering.show(null, null); throw NoSignature(NoSignature.Why.FAILED) } } }
        assertEquals(Phase.Ready, answering.phase)
        val another = answering()
        var calls = 0
        assertTrue("nobody says that nothing was sent", another.answer(1, "a") { _, _, _, _, _ -> if (calls++ == 0) AnswerResult.NO_ANSWER else { another.show(null, null); throw NoSignature(NoSignature.Why.FAILED) } })
    }

    @Test fun aChoiceThatTheQuestionDoesNotHave() = runBlocking { assertFalse(answering().answer(3, "a", Computer(AnswerResult.SENT))) }

    @Test fun toWhatCannotBeReadThereIsOnlyANo() = runBlocking {
        val choices = listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "Always", Role.ALWAYS), Choice(3, "Something new", Role.OTHER), Choice(4, "No", Role.DENY))
        val bad = listOf(
            question(command = "ls", isCut = true, choices = choices), question(command = "ls", isAltered = true, choices = choices),
            question(title = "?\u202E", command = "ls", choices = choices), question(detail = "a\u200Bb", choices = choices),
        )
        for (one in bad) for (n in 1..4) {
            val computer = Computer(AnswerResult.SENT)
            assertEquals("$n", n == 4, answering(one).answer(n, "a", computer))
            assertEquals(if (n == 4) 1 else 0, computer.asked.size)
        }
        assertEquals("and no word at all to a computer that takes none", emptyList<Choice>(), question(isAnswerable = false, choices = choices).open)
        assertFalse(question(choices = listOf(Choice(1, "Yes\u200B", Role.ALLOW))).canBeAllowed)
        assertEquals(choices, question(command = "ls", choices = choices).open)
    }

    @Test fun oneYesAndOneNoAreThePlainForm() {
        fun isPlain(vararg roles: Role) = question(choices = roles.mapIndexed { i, role -> Choice(i + 1, "words $i", role) }).isPlainPermission
        assertTrue(isPlain(Role.ALLOW, Role.DENY))
        assertTrue(isPlain(Role.ALLOW, Role.ALWAYS, Role.DENY))
        assertFalse("a second yes would not be shown", isPlain(Role.ALLOW, Role.ALLOW, Role.DENY))
        assertFalse(isPlain(Role.ALLOW, Role.DENY, Role.DENY))
        assertFalse(isPlain(Role.ALLOW, Role.ALWAYS, Role.ALWAYS, Role.DENY))
        assertFalse(isPlain(Role.ALLOW, Role.DENY, Role.OTHER))
        assertFalse(isPlain(Role.ALLOW, Role.ALWAYS))
        assertFalse(isPlain(Role.ALWAYS, Role.DENY))
    }

    @Test fun aCommandWithHiddenSignsCannotBeAllowed() {
        fun ask(command: String?) = question(command = command, choices = emptyList()).canBeAllowed
        for (fine in listOf(null, "swift test", "for f in *; do\n\techo \$f\ndone", "echo 'İzmir 👩‍💻'")) assertTrue(fine.toString(), ask(fine))
        assertFalse("the end of it is not on the glass", question(command = "ls", isCut = true, choices = emptyList()).canBeAllowed)
        for (hidden in listOf("ls\u202Egpj.exe", "ls\u200Bx", "ls\rrm x", "ls\u001B[8m; rm x", "ls\uDB40\uDC41")) assertFalse(hidden, ask(hidden))
    }

    /** A pile of marks covers the line beside it, whichever words of the question it stands in. */
    @Test fun aQuestionWithAPileOfMarksCannotBeAllowed() {
        val pile = "e" + "\u033F".repeat(30)
        val yes = listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY))
        assertTrue(question(title = "Run this?", detail = "tidy", command = "ls\nrm -r x", choices = yes).canBeAllowed)
        val bad = listOf(
            question(command = "ls\n# $pile", choices = yes), question(title = "Run $pile?", command = "ls", choices = yes),
            question(detail = pile, command = "ls", choices = yes), question(command = "ls", choices = listOf(Choice(1, "Yes $pile", Role.ALLOW), yes[1])),
        )
        for (one in bad) { assertFalse("$one", one.canBeAllowed); assertEquals("the no stays", listOf(Role.DENY), one.open.map { it.role }) }
        // The computer counts the same and has these in its own tests.
        for (command in listOf("a\u033F\u033Fb", "-\u0338", "\u0301x", "a\n\u0301", "a\u20DD", "a\u034Fb", "\u0E01" + "\u0E49".repeat(3), "\u0E01" + "\u0E34".repeat(3), "\u0E81" + "\u0EB4".repeat(3), "\u0915" + "\u0E34".repeat(3), "\u0F40" + "\u0F71".repeat(3), "\u0F40" + "\u0F77".repeat(3), "\u0F40" + "\u0F79".repeat(3), "\u0F40\u0F71\u0F77\u0F79", "\u1780" + "\u17D2\u1780".repeat(3), "\u1780" + "\u17D2\u1780\u17C9".repeat(3), "\uD804\uDD07" + "\uD804\uDD33\uD804\uDD07".repeat(3), "\u1B13\u1B6D", "\u101C" + "\u102D".repeat(7), "r\u0E49m", "rm \u0E49", "$\u064E", "\u0E34x", "\u2014\u0E49", "\u0915\uA8F0", "\u0915\u1CD0", "a\uD834\uDD1Fb", "\uA995\uA9BD", "a\u2DFFb", "\uD808\uDC31", "\uD807\uDCB2"))
            assertFalse(command, question(command = command, choices = yes).canBeAllowed)
        for (word in TalkTextTest.WORDS) assertTrue(word, question(command = "git commit -m '$word'", choices = yes).canBeAllowed)
    }
}
