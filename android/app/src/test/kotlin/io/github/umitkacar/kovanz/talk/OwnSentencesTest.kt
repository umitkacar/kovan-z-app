package io.github.umitkacar.kovanz.talk

import io.github.umitkacar.kovanz.talk.OwnSentences.Said.What
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sentences that the person keeps, in a real file. The pages that show them: SentencesTest. */
@RunWith(RobolectricTestRunner::class)
class OwnSentencesTest {
    @get:Rule val place = TemporaryFolder()
    private val file by lazy { File(place.root, "sentences.json") }
    private fun sentences() = OwnSentences(file).apply { read() }
    private fun of(vararg all: String) = sentences().apply { for (one in all.reversed()) keep(one) }

    @Test fun theLastUsedStandsFirstAlsoAfterARestart() {
        val mine = of("How far are you?", "Yes, go on", "Write a short report")
        assertEquals(listOf("How far are you?", "Yes, go on", "Write a short report"), mine.all)
        mine.used("Write a short report")
        assertEquals(listOf("Write a short report", "How far are you?", "Yes, go on"), mine.all)
        assertEquals(mine.all, sentences().all)
        mine.used("nobody keeps this")
        assertEquals("what is only used is not kept", 3, sentences().all.size)
    }

    @Test fun theSameSentenceStandsThereOnce() {
        val mine = of("Yes, go on")
        assertFalse(mine.wants("  Yes, go on\n"))
        mine.keep(" Yes, go on ")
        assertEquals(listOf("Yes, go on") to What.KEPT, mine.all to mine.said!!.what)
        assertTrue("another one", mine.wants("yes, go on"))
    }

    /** None goes away without a word. */
    @Test fun theOneTooManyIsRefused() {
        val mine = of(*Array(30) { "sentence $it" })
        assertEquals(What.KEPT, mine.said!!.what)
        mine.keep("one more")
        assertEquals(What.FULL, mine.said!!.what)
        assertEquals(List(30) { "sentence $it" }, sentences().all)
        mine.remove("sentence 7")
        assertEquals(What.REMOVED, mine.said!!.what)
        assertEquals("this one alone", List(30) { "sentence $it" } - "sentence 7", sentences().all)
        mine.keep("one more")
        assertEquals(What.KEPT to "one more", mine.said!!.what to sentences().all.first())
        assertEquals(30, mine.all.size)
    }

    /** Letters are counted and not halves of them. */
    @Test fun aSentenceHasAnEnd() {
        val mine = of()
        val bee = "🐝"
        assertTrue(mine.wants(bee.repeat(500)))
        assertFalse(mine.wants(bee.repeat(501)))
        assertTrue(OwnSentences.isTooLong(bee.repeat(501)))
        mine.keep("x".repeat(501))
        assertEquals("nothing is cut", emptyList<String>() to null, mine.all to mine.said)
        for (nothing in listOf("", " \n ", "\u200B")) assertFalse("[$nothing]", mine.wants(nothing))
    }

    @Test fun whatNobodySeesIsNotKept() {
        assertEquals(listOf("Go on ,\nthen stop"), of("Go on\u202E,\nthen stop").all)
    }

    /** The place cannot be written. What is shown is what is there after the next start. */
    @Test fun whatCouldNotBeSavedIsNotShown() {
        val nowhere = OwnSentences(File(place.root, "no such folder/sentences.json"))
        nowhere.keep("Yes, go on")
        assertEquals(emptyList<String>() to What.NOT_SAVED, nowhere.all to nowhere.said!!.what)
    }

    /** A file that cannot be read now is not an empty one. */
    @Test fun whatCannotBeReadIsNotWrittenOver() {
        file.mkdirs()
        val mine = sentences()
        mine.keep("Yes, go on")
        assertEquals(What.NOT_SAVED, mine.said!!.what)
        mine.removeAll()
        assertEquals(What.NOT_REMOVED, mine.said!!.what)
        assertTrue(file.isDirectory)
        file.delete()
        file.writeText("""{"sentences":["How far are you?"]}""")
        mine.keep("Yes, go on")
        assertEquals(listOf("Yes, go on", "How far are you?"), sentences().all)
    }

    @Test fun aDamagedFileHoldsNothing() {
        file.writeText("""{"sentences":["How far""")
        val mine = sentences()
        assertEquals(emptyList<String>(), mine.all)
        mine.keep("Yes, go on")
        assertEquals(listOf("Yes, go on"), sentences().all)
    }

    @Test fun whoeverTakesAllOffLeavesNoFile() {
        val mine = of("How far are you?", "Yes, go on")
        mine.removeAll()
        assertEquals(emptyList<String>(), mine.all)
        assertEquals("nothing lies beside it either", emptyList<String>(), place.root.list()!!.toList())
    }

    /** The phone went dark, or the place was full, between the writing and the move. */
    @Test fun aHalfWayLeavesNothingBehind() {
        val beside = File(place.root, "sentences.json.next")
        val mine = of("Yes, go on")
        beside.writeText("Yes, go on")
        mine.removeAll()
        assertEquals("what is said to be gone is gone", emptyList<String>(), place.root.list()!!.toList())
        beside.writeText("Yes, go on")
        assertEquals("and the next start looks for it", emptyList<String>() to false, sentences().all to beside.exists())
    }

    /** The list is written, and cannot take its place. */
    @Test fun whatCouldNotTakeItsPlaceGoesAgain() {
        val mine = sentences()
        File(file, "something").mkdirs()
        mine.keep("Yes, go on")
        assertEquals(What.NOT_SAVED, mine.said!!.what)
        assertEquals(listOf("sentences.json"), place.root.list()!!.toList())
    }

    @Test fun theSearchTakesWordsAsAPersonWritesThem() {
        val all = listOf("Nasıl gidiyor?", "KISA RAPOR yaz", "KISA yaz", "RAPOR yaz", "Yes, go on")
        assertEquals("all of the words", listOf("KISA RAPOR yaz"), OwnSentences.search("rapor kisa", all))
        assertEquals(all, OwnSentences.search(" ", all))
        assertNull(OwnSentences.search("nobody", all).firstOrNull())
    }
}
