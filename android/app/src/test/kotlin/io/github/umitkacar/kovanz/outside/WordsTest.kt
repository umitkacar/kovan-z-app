package io.github.umitkacar.kovanz.outside

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.settings.SettingsStore
import java.io.File
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What is written down for the outside. */
@RunWith(RobolectricTestRunner::class)
class WordsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val kept = app.getSharedPreferences("outside", Context.MODE_PRIVATE)
    private val words = Words(app)
    private val at = Moment(1_000_000_000_000, 500_000, 7)

    @Test fun whatWasWrittenIsReadAgain() {
        val all = mapOf("a" to Word.read(2, 5, at), "b" to Word.heard(true, at), "c" to Word.heard(false, at.copy(start = -1)))
        for ((pairing, word) in all) assertTrue(words.put(pairing, word))
        assertEquals(all, Words(app).all())
    }

    /** The file itself, as it lies on the disk: words of the state, digits and signs, and nothing else. */
    @Test fun onlyNumbersStandInTheFile() {
        words.put("a", Word.read(2, 5, at))
        words.put("b", Word.heard(true, at))
        words.off("c", at)
        val file = File(app.dataDir, "shared_prefs/outside.xml").readText()
        val entries = Regex("""<string name="[abc]">([^<]*)</string>""").findAll(file).map { it.groupValues[1] }.toList()
        assertEquals(3, entries.size)
        assertEquals(emptyList<String>(), entries.filterNot(Regex("""(ANSWERS|SILENT|OFF)( (-|-?\d+)){6}""")::matches))
    }

    @Test fun anOlderReadingDoesNotTakeThePlaceOfANewerOne() {
        val newer = Word.heard(true, at.copy(ticksMs = at.ticksMs + 1))
        words.put("a", newer)
        assertFalse(words.put("a", Word.read(0, 5, at)))
        assertEquals(newer, words.all()["a"])
        val started = Word.read(0, 5, at.copy(ticksMs = 10, start = 8))
        assertTrue("the phone was started again", words.put("a", started))
        assertEquals(started, words.all()["a"])
    }

    @Test fun aSilentComputerKeepsItsTime() {
        words.silent("a")
        assertTrue("nothing is known of it", words.all().isEmpty())
        words.put("a", Word.read(2, 5, at))
        words.silent("a")
        assertEquals(Word(2, 5, at, Word.State.SILENT), words.all()["a"])
        words.put("a", Word.read(0, 5, at, isWhole = false))
        assertEquals("it is written down that not everybody was read", Word(0, 5, at, Word.State.PARTLY), words.all()["a"])
        words.silent("a")
        assertEquals("nor is that forgotten", Word(0, 5, at, Word.State.SILENT_PARTLY), words.all()["a"])
        words.off("a", at)
        words.silent("a")
        assertEquals("no number stays", Word(null, null, at, Word.State.OFF), words.all()["a"])
    }

    @Test fun whatBelongsToNoPairingGoes() {
        words.put("a", Word.read(2, 5, at))
        words.put("b", Word.read(1, 3, at))
        words.sweep(setOf("b"))
        assertEquals(setOf("b"), kept.all.keys)
        words.sweep(emptySet())
        assertTrue(kept.all.isEmpty())
    }

    private fun file() = File(app.dataDir, "shared_prefs/outside.xml").readText()

    /** The app is ended after the numbers went and before the door is written down: no number is left, and none comes in. */
    @Test fun aDoorTakesTheNumbersAwayBeforeItStandsThere() {
        words.put("a", Word.read(2, 5, at))
        words.door(true)
        assertFalse("the door is not written yet", SettingsStore(app).chosen.hasDoor)
        assertFalse("on the disk", "ANSWERS" in file())
        assertFalse("a reading that was on its way", Words(app).put("a", Word.read(2, 5, at.copy(ticksMs = at.ticksMs + 1))))
        assertTrue(Words(app).all().isEmpty())
        // The next start finds no door, and the numbers come again.
        Words(app).door(SettingsStore(app).chosen.hasDoor)
        assertTrue(words.put("a", Word.read(2, 5, at)))
    }

    @Test fun behindADoorOnlyTheOneWordOfTheAlertsIsKept() {
        words.door(true)
        assertFalse(words.put("a", Word.read(0, 5, at)))
        assertTrue(words.put("a", Word.heard(true, at)))
        words.sweep(setOf("a"))
        assertTrue("the door is no pairing that is gone", words.isClosed)
        words.door(true)
        assertEquals("a second time takes nothing away", mapOf("a" to Word.heard(true, at)), words.all())
    }

    /** The app writes on one thread while the person puts the door there on another. */
    @Test fun noReadingSlipsPastTheDoor() = repeat(20) { round ->
        words.door(false)
        val readings = thread { val mine = Words(app); for (n in 1..50) mine.put("a", Word.read(n, 5, at.copy(ticksMs = round * 1000L + n))) }
        words.door(true)
        readings.join()
        assertTrue(words.all().isEmpty())
    }

    @Test fun whatIsDamagedWasNeverRead() {
        val good = "ANSWERS 2 5 1 2 3"
        for (bad in listOf("", "2 5", "GONE 2 5 1 2 3", "ANSWERS -2 5 1 2 3", "ANSWERS x 5 1 2 3", "ANSWERS 2 99999999999 1 2 3", "ANSWERS 2 5 - 2 3", "$good -1", "$good -", "$good 1 1")) {
            kept.edit(commit = true) { putString("a", bad) }
            assertTrue(bad, words.all().isEmpty())
        }
        kept.edit(commit = true) { putString("a", good) }
        assertEquals("an app before this one wrote it", Word.read(2, 5, Moment(1, 2, 3)), words.all()["a"])
        kept.edit(commit = true) { putString("a", "$good 1") }
        assertEquals(Word.read(2, 5, Moment(1, 2, 3), failed = 1), words.all()["a"])
    }

    // ---- whose turn has failed is in no digit of the listening line

    private fun Moment.later(ms: Long) = copy(wallMs = wallMs + ms, ticksMs = ticksMs + ms)

    @Test fun aDigitTakesNobodyAwayWhoseTurnHasFailed() {
        val read = Word.read(3, 5, at, failed = 1)
        words.put("a", read)
        for (n in 1L..3L) assertTrue(words.put("a", Word.heard(false, at.later(n * 240_000))))
        assertEquals("she alone, as old as the reading", read.copy(waiting = 1), words.all()["a"])
        words.silent("a")
        words.put("a", Word.heard(false, at.later(1_000_000)))
        assertEquals("it answers again", read.copy(waiting = 1), words.all()["a"])
        words.put("a", Word.read(0, 5, at.later(1_100_000)))
        words.put("a", Word.heard(false, at.later(1_200_000)))
        assertEquals("the next reading did not find her", Word.heard(false, at.later(1_200_000)), words.all()["a"])
    }

    /** The line does not know what the computer could not read either. */
    @Test fun aDigitMakesNoComfortOfWhatCouldNotBeRead() {
        val read = Word.read(1, 5, at, isWhole = false)
        words.put("a", read)
        words.put("a", Word.heard(false, at.later(1_000)))
        words.silent("a")
        words.put("a", Word.heard(false, at.later(1_500)))
        assertEquals("whoever asked is gone, and the rest is not known", read.copy(waiting = 0), words.all()["a"])
        words.put("a", Word.heard(true, at.later(2_000)))
        assertNull("at least one", words.all().getValue("a").waiting)
        words.silent("a")
        words.put("a", Word.heard(false, at.later(3_000)))
        assertEquals("also after a question", Word(0, null, at.later(3_000), Word.State.PARTLY), words.all()["a"])
        words.put("b", Word.read(1, 5, at))
        words.put("b", Word.heard(false, at.later(1_000)))
        assertEquals("she alone asked, and everybody was read", Word.heard(false, at.later(1_000)), words.all()["b"])
    }

    /** A question was heard in between, and it is over. How old the failed one is nobody can say any more, and nobody says that none is there. */
    @Test fun afterAQuestionThatWasHeardSheIsNoNumberAndNoComfort() {
        words.put("a", Word.read(1, 5, at, failed = 1))
        words.put("a", Word.heard(true, at.later(1_000)))
        assertEquals(null to at.later(1_000), words.all().getValue("a").run { waiting to this.at })
        for (n in 2L..3L) {
            words.put("a", Word.heard(false, at.later(n * 1_000)))
            assertEquals(Word(0, null, at.later(n * 1_000), Word.State.PARTLY, failed = 1), words.all()["a"])
        }
    }
}
