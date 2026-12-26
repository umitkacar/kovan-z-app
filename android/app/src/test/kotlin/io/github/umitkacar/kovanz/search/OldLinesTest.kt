package io.github.umitkacar.kovanz.search

import io.github.umitkacar.kovanz.contract.Lines
import io.github.umitkacar.kovanz.contract.Reply
import io.github.umitkacar.kovanz.contract.TalkItem
import io.github.umitkacar.kovanz.contract.TalkItem.Who
import io.github.umitkacar.kovanz.contract.Work
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The search in the older lines, case by case as OldLinesTests of the iPhone app at 38a59a30. */
@RunWith(RobolectricTestRunner::class)
class OldLinesTest {
    private fun texts(query: String, line: String) = OldLines.ranges(query, line).map { line.substring(it) }
    private fun OldLines.found(query: String, around: Int = 0) = places(query, around).map { it.found }
    private fun said(id: String, who: Who, text: String?, isCut: Boolean = false, work: Work? = null) = TalkItem(id, 0, who, text, isCut, work, null)
    private val head = { item: TalkItem -> if (item.who == Who.ME) "me" else "she" }

    @Test fun theLinesOfTheContract() {
        val reply = JSONObject(File(System.getProperty("kovanz.contract")!!, "lines.json").readText()).getJSONObject("reply")
        val old = OldLines(Lines.of(Reply.read(reply.getInt("status"), reply.getJSONObject("body").toString().toByteArray())))
        assertTrue(old.hasMore)
        assertEquals(listOf(listOf(3)), old.found("gunaydin"))
    }

    @Test fun aTalkIsReadWithWhoAndWhen() {
        val items = listOf(said("1", Who.ME, "Testler geçti mi?"),
            said("2", Who.AGENT, null, work = Work(0, 0, 1, 0, 0, listOf(Work.Step("Bash", "swift test --filter Hive", null)))), said("3", Who.AGENT, "Evet.\nHepsi yeşil."))
        val old = OldLines.ofTalk(items, false, head)
        assertEquals(listOf("me", "Testler geçti mi?", "› swift test --filter Hive", "", "she", "Evet.", "Hepsi yeşil."), old.lines)
        assertFalse(old.hasCutMessages)
        assertTrue(OldLines.ofTalk(listOf(said("1", Who.AGENT, "a", isCut = true)), false, head).hasCutMessages)
        val place = old.places("yesil", 0)
        assertEquals(listOf(listOf(6)), place.map { it.found })
        val longer = OldLines.ofTalk(listOf(said("0", Who.ME, "Günaydın")) + items, false, head)
        assertEquals(longer.places("yesil", 0), place.map { it.moved(longer.lines.size - old.lines.size) })
    }

    @Test fun asATurkishReaderTypes() {
        val old = OldLines(listOf("IŞIK AÇIK", "İstanbul", "ısı", "Isı ölçümü", "SWIFT"), false)
        for (query in listOf("ışık", "isik", "IŞIK", "Işik")) assertEquals(query, listOf(listOf(0)), old.found(query))
        for (query in listOf("istanbul", "İSTANBUL", "ıstanbul")) assertEquals(query, listOf(listOf(1)), old.found(query))
        assertEquals(listOf(listOf(4)), old.found("swıft"))
        assertEquals(listOf("Isı", "ısı"), texts("isi", "Isı ölçümü, ısı"))
        assertEquals(listOf("Straße"), texts("strasse", "Straße 5"))
        assertEquals("a letter with its mark apart", listOf("e\u0301te\u0301"), texts("ete", "un e\u0301te\u0301"))
    }

    @Test fun placesThatTouchAreOneAndTheNewestComesFirst() {
        val old = OldLines(List(30) { if (it in setOf(3, 6, 20)) "error $it" else "line" }, false)
        val places = old.places("error")
        assertEquals(listOf(listOf(20), listOf(3, 6)), places.map { it.found })
        assertEquals(listOf(18..22, 1..8), places.map { it.around })
        assertTrue(old.places("line 3").isEmpty())
        assertTrue("nothing is looked for", old.places("  ").isEmpty())
        assertEquals(listOf(0..0), OldLines(listOf("x"), false).places("x").map { it.around })
    }

    @Test fun aWordOfEveryLineIsManySmallPlaces() {
        val places = OldLines(List(5_000) { "Compiling $it" }, false).places("compiling").asReversed()
        assertTrue(places.maxOf { it.around.count() } <= OldLines.WIDEST + 4)
        assertEquals("each one once", (0 until 5_000).toList(), places.flatMap { it.found })
        assertEquals("no line stands twice", (0 until 5_000).toList(), places.flatMap { it.around })
        assertTrue(places.all { place -> place.found.all { it in place.around } })
    }

    @Test fun whatAProgramPrintsIsCleaned() {
        assertEquals(listOf("a b", " [31mred"), OldLines(listOf("a\u202Eb", "\u001B[31mred"), false).lines)
        assertEquals(listOf("🐝"), texts("🐝", "Günaydın 🐝"))
    }

    @Test fun oneEndlessLineBecomesManyShortOnes() {
        val old = OldLines(listOf("x".repeat(600_000) + "iğne" + "y".repeat(400_000)), false)
        assertTrue(old.lines.maxOf { it.length } <= OldLines.LONGEST)
        assertEquals("nothing is lost", 1_000_004, old.lines.sumOf { it.length })
        assertEquals(1, old.places("igne").size)
        val words = "kelime ".repeat(400)
        assertTrue("no word is broken", OldLines.pieces(words).dropLast(1).all { it.endsWith("kelime ") })
        assertEquals(words, OldLines.pieces(words).joinToString(""))
        val bees = "a" + "🐝".repeat(1_500)
        assertTrue("no sign is broken", OldLines.pieces(bees).none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        assertEquals(bees, OldLines.pieces(bees).joinToString(""))
        val endless = "a" + "\u0301".repeat(3_000)
        assertEquals("a sign without an end does not hold it up", endless, OldLines.pieces(endless).joinToString(""))
    }

    @Test(timeout = 10_000) fun aLongOutputIsSearchedInAMoment() {
        val old = OldLines(List(5_000) { "$it " + "Bir satır, İçinde ölçüm. ".repeat(8) }, true)
        val start = System.nanoTime()
        assertEquals(1, old.places("4999 bir").size)
        println("SEARCH in 5000 lines: ${(System.nanoTime() - start) / 1_000_000} ms")
    }

    /** Where only the beginning of a line is seen, it begins shortly before the word. */
    @Test fun aLongLineBeginsNearWhatWasFound() {
        assertEquals("seen anyway", "Bugün giriş düzeldi", OldLines.near("giriş", "Bugün giriş düzeldi"))
        assertEquals("not there", "x".repeat(90), OldLines.near("giriş", "x".repeat(90)))
        val long = "bir iki üç ".repeat(20) + "ve artık giriş düzeldi, giriş açık"
        assertEquals("whole words before it, and all behind it", "… üç ve artık giriş düzeldi, giriş açık", OldLines.near("GIRIS", long))
        assertEquals("no blank near it", "… giriş", OldLines.near("giriş", "x".repeat(90) + "giriş"))
        assertEquals("no sign is broken", "… 👩‍🌾", OldLines.near("👩‍🌾", "🐝".repeat(40) + "👩‍🌾"))
        assertEquals("the word is the last that fits", "x".repeat(27) + "giriş", OldLines.near("giriş", "x".repeat(27) + "giriş"))
    }
}
