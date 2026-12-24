package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.contract.AgentId
import io.github.umitkacar.kovanz.contract.HerCommand
import io.github.umitkacar.kovanz.contract.HerCommand.Origin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What is found among her commands, and what a tap makes of the field. The reading itself: ContractTwoTest. */
@RunWith(RobolectricTestRunner::class)
class HerCommandsTest {
    private val release = HerCommand("release", "Builds the app and writes what is new.", "[version]", Origin.PROJECT)
    private val review = HerCommand("review", "Reads the changes of today.", null, Origin.OWNER)
    private val lookUp = HerCommand("docs:look-up", "Looks something up in the documentation.", null, Origin.OTHER)
    private val counts = HerCommand("LİSTELE", "Işıkları sayar", null, Origin.OWNER)
    private val all = listOf(release, review, lookUp, counts)

    @Test fun thoseOfTheProjectComeFirstAndApart() {
        assertEquals(listOf(Origin.PROJECT to listOf(release), Origin.OWNER to listOf(counts, review), Origin.OTHER to listOf(lookUp)), HerCommands.groups(all.reversed()))
        assertEquals("no head over nothing", listOf(Origin.OWNER to listOf(review)), HerCommands.groups(listOf(review)))
    }

    /** As a person types on a phone: the dotted and the dotless i are one, and a slash before the name is no part of it. */
    @Test fun theSearchFindsNamesAndSentences() {
        for ((words, found) in listOf(
            "  " to all, "/" to all, "changes today" to listOf(review), "today changes" to listOf(review), "/rel" to listOf(release), "RELEASE" to listOf(release),
            "listele isik" to listOf(counts), "LİSTELE" to listOf(counts), "lıstele" to listOf(counts), "LISTELE" to listOf(counts), "look docs" to listOf(lookUp), "changes nobody" to emptyList(),
        )) assertEquals(words, found, HerCommands.search(words, all))
    }

    @Test fun hintsStandThereOnlyWhileTheNameIsWritten() {
        assertEquals(listOf(release, review), HerCommands.beginning("/", all, most = 2))
        assertEquals(listOf(release, review), HerCommands.beginning("/RE", all))
        assertEquals("known by its last part too", listOf(lookUp), HerCommands.beginning("/look", all))
        assertEquals(listOf(lookUp), HerCommands.beginning("/docs:l", all))
        assertEquals(listOf(counts), HerCommands.beginning("/lis", all))
        for (none in listOf("", "re", "are", "/release ", "/release 1", "/release\n", " /re", "/x", "//re", "/view")) assertEquals(none, emptyList<HerCommand>(), HerCommands.beginning(none, all))
        assertEquals("four at most", 4, HerCommands.beginning("/", (1..9).map { HerCommand("c$it", "", null, Origin.OWNER) }).size)
    }

    @Test fun nothingThatThePersonWroteIsLost() {
        for ((draft, field) in listOf("" to "/release ", "/" to "/release ", "/re" to "/release ", "/RELEASE" to "/release ", "half a sentence" to "/release half a sentence", "/review it" to "/release /review it", "/home" to "/release /home"))
            assertEquals(draft, field, HerCommands.written(release, draft))
        assertEquals("/docs:look-up ", HerCommands.written(lookUp, "/look"))
    }

    @Test fun whatIsKnownStaysWhenNoAnswerComes() = runBlocking {
        var answer: List<HerCommand>? = null
        val hers = HerCommands(AgentId("1.2.3", "70.99")) { answer }
        hers.read()
        assertEquals("nobody knows", emptyList<HerCommand>(), hers.all)
        answer = all
        hers.read()
        assertEquals(all, hers.all)
        answer = null
        hers.read()
        assertEquals(all, hers.all)
        answer = listOf(review)
        hers.read()
        assertEquals("one that was taken away is gone", listOf(review), hers.all)
    }
}
