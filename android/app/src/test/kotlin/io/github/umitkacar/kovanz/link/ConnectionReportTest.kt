package io.github.umitkacar.kovanz.link

import io.github.umitkacar.kovanz.contract.ComputerCheck
import io.github.umitkacar.kovanz.contract.ComputerCheck.State
import io.github.umitkacar.kovanz.contract.ComputerCheck.Subject
import io.github.umitkacar.kovanz.link.ConnectionReport.Trouble
import io.github.umitkacar.kovanz.link.ConnectionReport.Word
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a look at the connection means for the person, case by case as ConnectionCheckTests of the iPhone app. */
@RunWith(RobolectricTestRunner::class)
class ConnectionReportTest {
    private val home = Address("192.168.0.20", 8765)
    private val tail = Address("100.64.0.7", 8765)
    private fun answer(status: Int, body: String) = Answer(status, body.toByteArray())
    private fun example(name: String) = JSONObject(File(System.getProperty("kovanz.contract")!!).resolve("check.json").readText()).getJSONObject(name).getJSONObject("body").toString()

    /** [heard]: which addresses answer the phone. The first of them is the way that is used. */
    private fun report(word: Word, heard: List<Address> = listOf(home, tail), large: Boolean? = null) =
        ConnectionReport(listOf(home, tail).map { ConnectionReport.Way(it, it in heard, it == heard.firstOrNull()) }, word, large)
    private fun with(subject: Subject, state: State) = Word.Checks(Subject.entries.map { ComputerCheck(it, if (it == subject) state else State.OK) }, null)

    @Test fun theExamplesOfTheContract() {
        assertEquals(emptyList<Trouble>(), report(Word.of(answer(200, example("reply")))).troubles)
        assertEquals(listOf(Trouble.KovanOld, Trouble.NoQuestions, Trouble.Gone(Subject.TAILSCALE)), report(Word.of(answer(200, example("trouble"))), listOf(home)).troubles)
        assertEquals("a way that the owner does not serve is no trouble", listOf(Trouble.NotKnown(Subject.QUESTIONS)), report(Word.of(answer(200, example("unknown")))).troubles)
    }

    @Test fun eachWordOfTheComputer() {
        for ((said, means) in listOf(
            answer(404, """{"version":2,"error":"not_found"}""") to Word.OldHost, answer(401, """{"version":2,"error":"clock","now_ms":1}""") to Word.Clock,
            answer(401, """{"version":2,"error":"unauthorized"}""") to Word.Stranger, answer(503, """{"version":2,"error":"busy"}""") to Word.Failed,
            answer(200, """{"version":1,"data":{"checks":[]}}""") to Word.Failed, answer(200, """{"version":2}""") to Word.Failed, answer(200, "<html>") to Word.Failed,
        )) assertEquals(String(said.bytes), means, Word.of(said))
        for ((word, trouble) in listOf(Word.Silent to Trouble.Silent, Word.Stranger to Trouble.Stranger, Word.Clock to Trouble.Clock, Word.OldHost to Trouble.OldHost, Word.Failed to Trouble.Failed, Word.Stuck to Trouble.Stuck))
            assertEquals(listOf(trouble), report(word, emptyList()).troubles)
    }

    @Test fun eachStateIsItsOwnTrouble() {
        assertEquals(listOf(Trouble.KovanOff), report(with(Subject.KOVAN, State.OFF)).troubles)
        assertEquals(listOf(Trouble.KovanOld), report(with(Subject.KOVAN, State.OLD)).troubles)
        assertEquals(listOf(Trouble.NoClaude), report(with(Subject.CLAUDE, State.OFF)).troubles)
        assertEquals(listOf(Trouble.NoQuestions), report(with(Subject.QUESTIONS, State.OFF)).troubles)
        assertEquals(listOf(Trouble.Gone(Subject.WIFI)), report(with(Subject.WIFI, State.OFF)).troubles)
        assertEquals(emptyList<Trouble>(), report(with(Subject.TAILSCALE, State.UNUSED)).troubles)
        assertEquals("a state that makes no sense there", listOf(Trouble.NotKnown(Subject.CLAUDE)), report(with(Subject.CLAUDE, State.OLD)).troubles)
    }

    /** The computer sees both ways open; only the phone can say which one reaches it. */
    @Test fun tailscaleThatIsOffInThePhone() {
        val good = with(Subject.KOVAN, State.OK)
        assertEquals(listOf(Trouble.TailscaleNotHere), report(good, listOf(home)).troubles)
        assertEquals("outside the Wi-Fi of the house is silent, and that is right", emptyList<Trouble>(), report(good, listOf(tail)).troubles)
    }

    private val small = answer(200, example("reply"))
    private val large = answer(200, "x".repeat(ConnectionReport.PACKET + 1))
    /** [agents]: what comes for the large answer, one try after the other. */
    private fun look(check: Answer?, vararg agents: Answer?, isThere: Boolean = true): Pair<ConnectionReport, Int> = runBlocking {
        var asked = 0
        ConnectionReport.look({ listOf(home to false, tail to isThere) }, { tail }) { if (it.path == "/v2/check") check else agents.getOrNull(asked++) } to asked
    }

    @Test fun oneLostAnswerProvesNothingAndTwoAreSaid() {
        assertEquals(null to 1, look(small, small).let { (report, asked) -> report.large to asked })
        assertEquals(true to 1, look(small, large).let { (report, asked) -> report.large to asked })
        assertEquals(true to 2, look(small, null, large).let { (report, asked) -> report.large to asked })
        val (cut, asked) = look(small, null, null)
        assertEquals(listOf(Trouble.Cut) to 2, cut.troubles to asked)
        assertEquals(listOf(false, true), cut.ways.map { it.isUsed })
    }

    @Test fun whoIsThereAndSaysNothingIsStuck() {
        val (stuck, asked) = look(null, null)
        assertEquals("nobody is asked again", listOf(Trouble.Stuck) to 1, stuck.troubles to asked)
        assertEquals("no way is in use that brings nothing", listOf(false, false), stuck.ways.map { it.isUsed })
        assertEquals(listOf(Trouble.Silent), look(null, null, isThere = false).first.troubles)
    }
}
