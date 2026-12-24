package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.talk.TalkEar.Phase
import io.github.umitkacar.kovanz.talk.TalkEar.Trouble
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is said goes into the field it was said for, behind what stands there, and nowhere else. */
class TalkEarTest {
    private var now = 0L
    private val waits = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()
    private var hearing = Hearing.YES
    private var opens = true
    private var answers = true
    private var answer: ((Hearing) -> Unit)? = null
    private var told: ((Heard) -> Unit)? = null
    private val done = mutableListOf<String>()
    private val quiet = mutableListOf<Boolean>()
    private val ear = TalkEar(object : Ear {
        override fun asks(language: String, told: (Hearing) -> Unit) { done += "asks $language"; if (answers) told(hearing) else answer = told }
        override fun listen(language: String, told: (Heard) -> Unit): Boolean { done += "listens"; this@TalkEarTest.told = told; return opens }
        override fun finish() { done += "finishes" }
        override fun close() { done += "closes" }
    }, CoroutineScope(Dispatchers.Unconfined), { quiet += it }) { ms -> CompletableDeferred<Unit>().also { waits += now + ms to it }.await() }
    private var field = "Look"

    private fun start(may: suspend () -> Boolean = { true }) { ear.start({ field }, "en-US", may) { field = it } }
    private fun says(text: String, isPause: Boolean = false) = told!!(Heard.Words(text, isPause))
    private fun after(ms: Long) { now += ms; waits.filter { it.first <= now }.forEach { waits -= it; it.second.complete(Unit) } }

    @Test fun whatIsSaidComesBehindWhatStandsThere() {
        start()
        assertEquals(Phase.LISTENING, ear.phase)
        says("at the")
        says("at the log")
        assertEquals("Look at the log", field)
        says("at the log.", isPause = true)
        told!!(Heard.End())
        assertEquals("Look at the log.", field)
        assertEquals(Phase.OFF, ear.phase)
        assertEquals(listOf(true, false), quiet)
        assertNull(ear.trouble)
    }

    /** The phone is asked for its words only after the person has said yes. */
    @Test fun withoutAYesNothingIsHeard() {
        val yes = CompletableDeferred<Boolean>()
        start { yes.await() }
        assertEquals(Phase.ASKING, ear.phase)
        assertEquals(emptyList<String>(), done)
        yes.complete(false)
        assertEquals(Trouble.NOT_ALLOWED, ear.trouble)
        assertEquals(Phase.OFF, ear.phase)
        assertFalse("listens" in done)
        assertEquals("Look", field)
    }

    /** There is no second way: neither for an old phone nor for a language that it does not have. */
    @Test fun aPhoneThatDoesNotUnderstandByItselfDoesNotListen() {
        for ((no, why) in listOf(Hearing.TOO_OLD to Trouble.NO_LANGUAGE, Hearing.NO_LANGUAGE to Trouble.NO_LANGUAGE, Hearing.CANNOT_SAY to Trouble.NOT_READY)) {
            hearing = no
            start()
            assertEquals("$no", why, ear.trouble)
            assertEquals("$no", Phase.OFF, ear.phase)
        }
        assertFalse("listens" in done)
    }

    /** Another agent's page, the closed door, the app in the back: they all stop it, and a late word reaches nobody. */
    @Test fun aLateWordReachesNoField() {
        start()
        says("at")
        val late = told!!
        ear.stop()
        assertEquals("closes", done.last())
        late(Heard.Words("at the secret", true))
        late(Heard.End(Trouble.NOT_READY))
        assertEquals("Look at", field)
        assertNull(ear.trouble)
        var other = "Hers: "
        ear.start({ other }, "en-US", { true }) { other = it }
        late(Heard.Words("at the secret", true))
        assertEquals("Hers: ", other)
        says("hello")
        assertEquals("Hers: hello", other)
        assertEquals("Look at", field)
    }

    @Test fun aYesThatComesAfterThePersonHasGoneOpensNoMicrophone() {
        val yes = CompletableDeferred<Boolean>()
        start { yes.await() }
        ear.stop()
        yes.complete(true)
        assertFalse("listens" in done)
        assertEquals(Phase.OFF, ear.phase)
    }

    /** The phone was asked and stays silent: it ends by itself, and an answer that comes later opens no microphone. */
    @Test fun aPhoneThatNeverAnswersIsNotWaitedFor() {
        answers = false
        val yes = CompletableDeferred<Boolean>()
        start { yes.await() }
        after(60_000)
        assertEquals("the person may take their time", Phase.ASKING, ear.phase)
        yes.complete(true)
        after(7_999)
        assertEquals(Phase.ASKING, ear.phase)
        after(1)
        assertEquals(Phase.OFF, ear.phase)
        assertEquals(Trouble.NOT_READY, ear.trouble)
        answer!!(Hearing.YES)
        assertFalse("listens" in done)
        // An answer in time takes the end away with it.
        start()
        after(5_000)
        answer!!(Hearing.YES)
        after(5_000)
        assertEquals(Phase.LISTENING, ear.phase)
    }

    /** Between the touch and the listening the person may write on. */
    @Test fun whatWasWrittenMeanwhileStays() {
        answers = false
        start()
        field = "Look here"
        answer!!(Hearing.YES)
        says("at the log")
        assertEquals("Look here at the log", field)
    }

    @Test fun silenceClosesTheMicrophoneAndTheLastWordsMayStillCome() {
        start()
        after(7_000)
        says("at")
        after(7_000)
        assertEquals("a new word gives new time", Phase.LISTENING, ear.phase)
        after(1_000)
        assertEquals(Phase.ENDING, ear.phase)
        assertEquals("finishes", done.last())
        says("at the log", isPause = true)
        assertEquals("Look at the log", field)
        after(1_500)
        assertEquals(Phase.OFF, ear.phase)
        assertEquals("closes", done.last())
        assertEquals(listOf(true, false), quiet)
    }

    @Test fun whyNothingIsHeardIsSaidOnce() {
        opens = false
        start()
        assertEquals(Trouble.NO_SOUND, ear.trouble)
        assertEquals(listOf(true, false), quiet)
        opens = true
        start()
        assertNull("a new try", ear.trouble)
        told!!(Heard.End(Trouble.NOT_READY))
        assertEquals(Trouble.NOT_READY, ear.trouble)
        start()
        says("at")
        told!!(Heard.End(Trouble.NOT_READY))
        assertNull("the words are there", ear.trouble)
        start()
        told!!(Heard.End())
        assertNull("nobody has said anything", ear.trouble)
        assertTrue(quiet.last().not())
    }
}

/** Case by case as SpokenWordsTests of the iPhone app. */
class SpokenWordsTest {
    @Test fun whatStoodThereStays() {
        assertEquals("Look at the log", SpokenWords("Look at the log").draft)
        assertEquals("Look at the log and tell me", SpokenWords("Look at the log").hear("and").hear("and tell me").draft)
        assertEquals("First:\nthe tests", SpokenWords("First:\n").hear("the tests").draft)
    }

    @Test fun afterAPauseItMayBeginAnewOrGoOnWithTheWhole() {
        val words = SpokenWords("").hear("run the tests", isPause = true)
        assertEquals("run the tests then stop", words.hear("then").hear("then stop").draft)
        assertEquals("run the tests then stop now", words.hear("run the tests then stop", isPause = true).hear("run the tests then stop now").draft)
        assertEquals("a word that only begins like the last one is a new one", "test tests are red", SpokenWords("").hear("test", isPause = true).hear("tests are red").draft)
    }

    @Test fun nothingHeardChangesNothing() {
        val words = SpokenWords("Hello ").hear("  ", isPause = true)
        assertFalse(words.hasWords)
        assertEquals("Hello ", words.draft)
        assertEquals("Hello günaydın", words.hear("günaydın").hear("").draft)
    }
}
