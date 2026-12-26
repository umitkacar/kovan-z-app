package io.github.umitkacar.kovanz.answers

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.NoSignature
import io.github.umitkacar.kovanz.contract.Question
import io.github.umitkacar.kovanz.contract.Question.Choice
import io.github.umitkacar.kovanz.contract.Question.Role
import io.github.umitkacar.kovanz.talk.AnswerResult
import io.github.umitkacar.kovanz.talk.AnswerWay
import io.github.umitkacar.kovanz.talk.Answering
import io.github.umitkacar.kovanz.talk.TalkMemory
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the phone keeps of the answers that a person gave from it, and for how long. */
@RunWith(RobolectricTestRunner::class)
class MyAnswersTest {
    @get:Rule val place = TemporaryFolder()
    private val folder get() = File(place.root, "talk")
    private val notes by lazy { TalkMemory(folder) }
    private var now = 1_797_801_000_000L
    private val day = 86_400_000L
    private val her = AgentId("1.2.3", "70.99")
    private fun answers(of: TalkMemory = notes) = MyAnswers(of) { now }
    private val choices = listOf(Choice(1, "Yes", Role.ALLOW), Choice(2, "No", Role.DENY), Choice(3, "Yes, and do not ask again", Role.ALWAYS), Choice(4, "Something else", Role.OTHER))
    private val question = Question("5d41402abc4b2a76", "Run this command?", "Her own words", "curl -u me:secret-word https://example.org/a/path", false, false, true, choices, tool = "Bash")

    /** Through the one place that sends an answer, as the card does. */
    private fun gives(to: MyAnswers, n: Int = 1, name: String = "garden", way: AnswerWay) {
        var clock = 5_000L
        val answering = Answering({ clock }, pauseMs = 1, book = to.of(her) { name })
        answering.show(question, her)
        clock += Answering.SETTLING_MS
        runBlocking { answering.answer(n, question.hash, way) }
    }
    private fun gives(to: MyAnswers, result: AnswerResult, n: Int = 1) = gives(to, n) { _, _, _, _, _ -> result }
    private fun onDisk() = folder.walk().filter { it.isFile }.toList()

    @Test fun anAnswerIsThereAfterANewStart() {
        gives(answers(), AnswerResult.SENT)
        val one = answers(TalkMemory(folder)).all.single()
        assertEquals(listOf(now, "garden", her, "Bash", MyAnswer.Said.ALLOWED, MyAnswer.Fate.ARRIVED), listOf(one.atMs, one.name, one.agent, one.tool, one.said, one.fate))
    }

    /** A command can hold a password. Whoever has the open phone in their hand must not find a week of them. */
    @Test fun noWordOfTheQuestionLiesOnTheDisk() {
        gives(answers(), AnswerResult.SENT)
        val text = onDisk().single().readText()
        for (word in listOf("curl", "secret-word", "example.org", "path", "Run this command", "Her own words", "Yes", question.hash)) assertFalse(word, word in text)
        assertTrue("it is the file that holds the answer", "Bash" in text && "garden" in text)
    }

    @Test fun eachKindOfChoiceIsSaidAsWhatItWas() {
        val answers = answers()
        for (n in 1..4) gives(answers, AnswerResult.SENT, n)
        assertEquals("the latest first", listOf(MyAnswer.Said.OTHER, MyAnswer.Said.FOR_GOOD, MyAnswer.Said.DENIED, MyAnswer.Said.ALLOWED), answers(TalkMemory(folder)).all.map { it.said })
    }

    @Test fun arrivedIsSaidOnlyWhereTheComputerHasSaidIt() {
        for (result in AnswerResult.entries) {
            val answers = answers()
            answers.forgetAll()
            gives(answers, result)
            val expected = when (result) {
                AnswerResult.SENT -> MyAnswer.Fate.ARRIVED
                AnswerResult.NO_ANSWER, AnswerResult.UNCERTAIN -> MyAnswer.Fate.UNKNOWN
                else -> MyAnswer.Fate.NOT_ARRIVED
            }
            assertEquals("$result", listOf(expected), answers(TalkMemory(folder)).all.map { it.fate })
        }
    }

    /** Android can end the app at any moment. An answer that is on its way then may have allowed something. */
    @Test fun itIsWrittenDownBeforeItLeavesThePhone() {
        var seen: List<MyAnswer> = emptyList()
        gives(answers()) { _, _, _, _, _ -> seen = answers(TalkMemory(folder)).all; AnswerResult.SENT }
        assertEquals(listOf(MyAnswer.Said.ALLOWED to MyAnswer.Fate.UNKNOWN), seen.map { it.said to it.fate })
    }

    @Test fun whatCouldNotBeSignedDidNotArrive() {
        val answers = answers()
        gives(answers) { _, _, _, _, _ -> throw NoSignature(NoSignature.Why.entries.first()) }
        assertEquals(listOf(MyAnswer.Fate.NOT_ARRIVED), answers.all.map { it.fate })
        // The first try left the phone, and only the second one could not be signed.
        var tries = 0
        answers.forgetAll()
        gives(answers) { _, _, _, _, _ -> if (++tries == 1) AnswerResult.NO_ANSWER else throw NoSignature(NoSignature.Why.entries.first()) }
        assertEquals(2 to listOf(MyAnswer.Fate.UNKNOWN), tries to answers.all.map { it.fate })
    }

    @Test fun theyGoAfterSevenDays() {
        val answers = answers()
        gives(answers, AnswerResult.SENT)
        now += 3 * day
        gives(answers, AnswerResult.SENT, n = 2)
        now += 4 * day - 1
        assertEquals(2, answers(TalkMemory(folder)).all.size)
        now += 1
        answers.dropOld()
        assertEquals("the page that stands open", listOf(MyAnswer.Said.DENIED), answers.all.map { it.said })
        assertEquals("and the disk", 1, Regex("\"id\"").findAll(onDisk().single().readText()).count())
        now += 3 * day
        answers.dropOld()
        assertEquals(emptyList<MyAnswer>() to emptyList<File>(), answers.all to onDisk())
    }

    /** Nobody opens that computer any more, so nothing else would take them off. */
    @Test fun theyGoFromAComputerThatIsNotOpenToo() {
        gives(answers(), AnswerResult.SENT)
        MyAnswers.dropOld(TalkMemory(folder), now + 7 * day - 1)
        assertEquals(1, onDisk().size)
        MyAnswers.dropOld(TalkMemory(folder), now + 7 * day)
        assertEquals(emptyList<File>(), onDisk())
    }

    /** With a clock that was wrong an answer would stay until that day comes, and seven days more. */
    @Test fun oneFromTheFutureDoesNotStay() {
        now += 30 * day
        gives(answers(), AnswerResult.SENT)
        now -= 30 * day
        assertEquals(emptyList<MyAnswer>(), answers(TalkMemory(folder)).all)
        MyAnswers.dropOld(TalkMemory(folder), now)
        assertEquals(emptyList<File>(), onDisk())
    }

    @Test fun whatWasForgottenDoesNotComeBack() {
        val answers = answers()
        gives(answers, AnswerResult.SENT)
        gives(answers) { _, _, _, _, _ -> assertTrue(answers.forgetAll()); AnswerResult.SENT }
        assertEquals(emptyList<MyAnswer>() to emptyList<File>(), answers.all to onDisk())
        gives(answers, AnswerResult.SENT, n = 2)
        assertEquals("the list goes on", listOf(MyAnswer.Said.DENIED), answers(TalkMemory(folder)).all.map { it.said })
    }

    /** An answer can still be on its way when the person unpairs the computer. */
    @Test fun nothingIsWrittenBehindAnUnpairing() {
        val answers = answers()
        gives(answers, AnswerResult.SENT)
        gives(answers) { _, _, _, _, _ -> assertTrue(notes.clear()); AnswerResult.SENT }
        assertEquals(emptyList<File>(), onDisk())
    }

    @Test fun aDamagedListIsNoReasonToKeepNothingMore() {
        gives(answers(), AnswerResult.SENT)
        onDisk().single().writeText("{\"answers\":[{\"id\":")
        val answers = answers(TalkMemory(folder))
        assertEquals(emptyList<MyAnswer>(), answers.all)
        gives(answers, AnswerResult.SENT, n = 2)
        assertEquals(listOf(MyAnswer.Said.DENIED), answers(TalkMemory(folder)).all.map { it.said })
    }

    /** The disk can fail for a moment. What was answered meanwhile must not take the place of a week of answers. */
    @Test fun whatCannotBeReadNowIsNotWrittenOver() {
        gives(answers(), AnswerResult.SENT)
        val file = onDisk().single()
        val aside = place.root.resolve("aside")
        // A folder in its place cannot be read, and it is not gone.
        assertTrue(file.renameTo(aside) && file.mkdir())
        val answers = answers(TalkMemory(folder))
        gives(answers, AnswerResult.SENT, n = 2)
        assertEquals("the page knows the one of now", listOf(MyAnswer.Said.DENIED), answers.all.map { it.said })
        assertTrue("and nothing has taken its place", file.isDirectory && file.delete() && aside.renameTo(file))
        gives(answers, AnswerResult.SENT, n = 3)
        val expected = listOf(MyAnswer.Said.FOR_GOOD, MyAnswer.Said.DENIED, MyAnswer.Said.ALLOWED)
        assertEquals(expected to expected, answers.all.map { it.said } to answers(TalkMemory(folder)).all.map { it.said })
    }

    @Test fun theListDoesNotGrowForEver() {
        val answers = answers()
        repeat(MyAnswers.MOST + 2) { now += 1; gives(answers, AnswerResult.SENT) }
        val left = answers(TalkMemory(folder)).all
        assertEquals(MyAnswers.MOST to now, left.size to left.first().atMs)
    }
}
