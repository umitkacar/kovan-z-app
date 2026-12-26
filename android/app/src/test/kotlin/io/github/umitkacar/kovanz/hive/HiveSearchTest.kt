package io.github.umitkacar.kovanz.hive

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Who is found for which words, and who stays. */
@RunWith(RobolectricTestRunner::class)
class HiveSearchTest {
    private val search = HiveSearch()
    private val words get() = ApplicationProvider.getApplicationContext<Context>().let { app -> Doing.entries.associateWith { app.getString(it.word) } }
    private fun notes() = Written(1, "release-notes", "unknown", task = "Writes the news", detail = "last_turn_failed")
    private fun iskender(state: String = "working", program: String = "2.1") = Written(2, "İskender", state, "~/work/ödeme", program = program)
    private val garden = listOf(Written(4, "web-shop", "done"), Written(5, "web-shop-2", "blocked"), Written(6, "tester", folder = "~/work/shop-tests"))
    private var sessions = sessionsOf("store" to listOf(notes(), iskender(), Written(3, "logs", agent = false)), "garden" to garden)

    private fun look() = search.look(sessions, words)
    private fun names() = look().sections.flatMap { section -> (section.agents + section.shells).map { section.labels.getValue(it.id) } }
    private fun find(query: String): List<String> { search.type(query); return names() }

    /** Over her stands the folder with its own letters, so that is what a person looks for. */
    @Test fun herFolderIsFoundByItsOwnLetters() {
        sessions = sessionsOf("kovan-Bah-e" to listOf(Written(1, "ada"))).map { session -> session.copy(panes = session.panes.map { it.copy(window = "0 Bahçe") }) }
        assertEquals(listOf("ada"), find("bahçe"))
    }

    @Test fun eachPlaceIsLookedIn() {
        assertEquals("nothing is asked, and everybody stands there", 6, find("").size)
        assertEquals("her name", listOf("release-notes"), find("LEASE"))
        assertEquals("her session", listOf("web-shop", "web-shop-2", "tester"), find("arde"))
        assertEquals("what she works on", listOf("release-notes"), find("news"))
        assertEquals("a shell by its name", listOf("logs"), find("log"))
        assertEquals("a shell by its session", listOf("release-notes", "İskender", "logs"), find("store"))
        assertEquals(emptyList<String>(), find("nowhere"))
    }

    /** All of them work in one folder of the owner: a word out of its middle would find everybody. */
    @Test fun aFolderCountsFromTheBeginningOfAPart() {
        assertEquals(listOf("tester"), find("shop-t"))
        assertEquals(listOf("tester"), find("work/shop"))
        assertEquals(listOf("tester"), find("/shop-t"))
        assertEquals(emptyList<String>(), find("op-tests"))
        assertEquals(emptyList<String>(), find("ork/"))
    }

    @Test fun lettersCountAsInTheSearchOfATalk() {
        for (query in listOf("iskender", "ISKENDER", "ıskender", "İSKENDER", "odeme", "ÖDEME")) assertEquals(query, listOf("İskender"), find(query))
    }

    @Test fun eachWordHasToFit() {
        assertEquals(listOf("release-notes"), find("store error"))
        assertEquals(listOf("web-shop", "web-shop-2"), find("  garden   web "))
        assertEquals(emptyList<String>(), find("garden error"))
    }

    @Test @Config(qualifiers = "en-rUS") fun aStateIsFoundByTheBeginningOfItsWords() {
        assertEquals(listOf("release-notes"), find("stopped at"))
        assertEquals(listOf("web-shop-2"), find("needs"))
        assertEquals(emptyList<String>(), find("rror"))
    }

    @Test @Config(qualifiers = "tr-rTR") fun aTurkishStateIsFoundWithAndWithoutItsMarks() {
        for (query in listOf("çalışıyor", "calisiyor", "ÇALIŞIYOR")) assertEquals(query, listOf("İskender"), find(query))
        assertEquals(listOf("release-notes"), find("hatada dur"))
    }

    @Test fun oneStateIsChosenAndEachHasItsNumber() {
        assertEquals(mapOf(Doing.TURN_FAILED to 1, Doing.WORKING to 1, Doing.DONE to 1, Doing.NEEDS_YOU to 1, Doing.STANDBY to 1), look().numbers)
        search.choose(Doing.TURN_FAILED)
        assertEquals(listOf("release-notes"), names())
        search.choose(Doing.WORKING)
        assertEquals("a state never finds a shell", listOf("İskender"), names())
        assertEquals("a word goes with it", emptyList<String>(), find("web"))
        search.choose(null)
        assertEquals(listOf("web-shop", "web-shop-2"), names())
    }

    /** The page is read anew every three seconds, and a finger is on its way. */
    @Test fun whoeverWasFoundStaysWithHerNewState() {
        search.choose(Doing.WORKING)
        assertEquals(listOf("İskender"), names())
        sessions = sessionsOf("store" to listOf(Written(1, "release-notes", "working"), iskender("done")), "garden" to garden)
        assertEquals("a new one comes in at her place", listOf("release-notes", "İskender"), names())
        assertEquals("the number is of now", 1, look().numbers[Doing.WORKING])
        assertEquals(2, look().count)
        search.anew()
        assertEquals("whoever pulls the page down asks who it is now", listOf("release-notes"), names())
    }

    @Test fun whoeverIsGoneOrSomebodyElseDoesNotStay() {
        search.choose(Doing.WORKING)
        assertEquals(listOf("İskender"), names())
        sessions = sessionsOf("store" to listOf(notes(), iskender("done", program = "2.2")), "garden" to garden)
        assertEquals("another program in her pane", emptyList<String>(), names())
        sessions = sessionsOf("store" to listOf(notes(), iskender()), "garden" to garden)
        assertEquals(listOf("İskender"), names())
        sessions = sessionsOf("store" to listOf(notes()), "garden" to garden)
        assertEquals(emptyList<String>(), names())
    }

    /** One reading that the computer could not make is no news about her. */
    @Test fun whoeverCannotBeReadJustNowComesBack() {
        search.choose(Doing.WORKING)
        assertEquals(listOf("İskender"), names())
        sessions = sessionsOf("store" to emptyList(), "garden" to garden, unreadable = setOf("store"))
        assertEquals(emptyList<String>(), names())
        sessions = sessionsOf("store" to listOf(notes(), iskender("done")), "garden" to garden)
        assertEquals("she was found before", listOf("İskender"), names())
    }

    @Test fun anotherWordForgetsWhoWasFound() {
        find("web")
        sessions = sessionsOf("store" to emptyList(), "garden" to listOf(Written(4, "web-shop"), Written(5, "renamed")))
        assertEquals("she was found", listOf("web-shop", "renamed"), names())
        assertEquals(listOf("web-shop"), find("web-"))
    }

    @Test fun itSaysWhenNotAllWasRead() {
        assertTrue(look().isWhole)
        sessions = sessionsOf("store" to listOf(notes()), "garden" to emptyList(), unreadable = setOf("garden"))
        assertFalse(look().isWhole)
    }

    @Test fun nothingOfItIsLeftWhenItCloses() {
        search.open()
        search.type("web")
        search.choose(Doing.DONE)
        search.close()
        assertEquals(listOf("", null, false), listOf(search.question.query, search.question.doing, search.isOpen))
        assertEquals(6, names().size)
    }

    @Test fun whatFitsHasAGround() {
        val wanted = Wanted("shop iş")
        assertEquals(listOf(4..7), wanted.anywhere("web-shop"))
        assertEquals("not in the middle of a part", listOf(7..10), wanted.fromTheStart("~/work/shop-workshop", '/'))
        assertEquals(listOf(0..1), wanted.anywhere("Isn"))
    }
}
