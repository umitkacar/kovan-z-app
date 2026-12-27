package io.github.umitkacar.kovanz.outside

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The tile of the quick settings: the numbers of the home screen, and less of them on a locked phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS")
class BeeTileTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val words = Words(app)
    private val minute = 60_000L
    private fun says(outside: Outside) = BeeTile.says(app, outside).run { Triple(label, below, calls) }

    @Test fun eachStateWithItsAge() {
        assertEquals(Triple("2 agents need you", "4 min ago · 5 working", true), says(Outside.Known(2, 5, 4 * minute + 59_999, false, 0)))
        assertEquals(Triple("Not all could be read", "just now · 5 working · 1 computer not counted", false), says(Outside.Known(0, 5, minute - 1, false, 1, isWhole = false)))
        assertEquals(Triple("An agent needs you", "1 min ago", true), says(Outside.Known(null, null, minute, false, 0)))
        assertEquals("an old number calls nobody", Triple("No computer answers now", "9 min ago · Before that: 2 waiting, 5 working", false), says(Outside.Known(2, 5, 9 * minute, true, 0)))
        assertEquals(Triple("The hive is closed", "1 min ago · An agent needs you", true), says(Outside.Closed(minute)))
        assertEquals(Triple("Pair with your computer", "Hive-Z", false), says(Outside.Unpaired))
        assertEquals(Triple("Open the app to read anew", "Hive-Z", false), says(Outside.LongAgo(null)))
    }

    @Test fun nobodyIsSoonSaidOfThen() {
        assertEquals("Nobody needs you", says(Outside.Known(0, 5, 9 * minute, false, 0)).first)
        assertEquals("Nobody waited then", says(Outside.Known(0, 5, 11 * minute, false, 0)).first)
    }

    @Test @Config(qualifiers = "tr-rTR") fun inTurkish() {
        assertEquals(Triple("2 ajan sizi bekliyor", "4 dk önce · 5 çalışıyor", true), says(Outside.Known(2, 5, 4 * minute, false, 0)))
        assertEquals(Triple("Sizi bekleyen yok", "az önce", false), says(Outside.Known(0, null, 0, false, 0)))
    }

    @Test fun aLockedPhoneShowsNoNumber() {
        val one = PairedComputer(listOf(Address("10.0.0.1", 7443)), "ab".repeat(32), "0123456789abcdef", "home", "acts").also(Computers(app)::write)
        words.put(one.key, Word.read(2, 5, Moment.now(app)))
        assertEquals(2, (HomeBee.now(app) as Outside.Known).waiting)
        val locked = BeeTile.says(app, HomeBee.now(app, isLocked = true))
        assertFalse(locked.run { label + below }.any(Char::isDigit))
        assertEquals("The hive is closed", locked.label)
    }

    /** Not everybody could be read before, and that must not hide whoever was heard since. */
    @Test fun aLockedPhoneStillSaysThatSomebodyWaits() {
        val one = PairedComputer(listOf(Address("10.0.0.1", 7443)), "ab".repeat(32), "0123456789abcdef", "home", "acts").also(Computers(app)::write)
        val now = Moment.now(app)
        words.put(one.key, Word.read(0, 5, now, isWhole = false))
        words.put(one.key, Word.heard(true, now))
        val locked = BeeTile.says(app, HomeBee.now(app, isLocked = true))
        assertTrue(locked.toString(), locked.calls && "An agent needs you" in locked.run { label + below })
    }

    /** The tile alone is reason enough to write the numbers down, and the last of both takes them along. */
    @Test fun theNumbersStayAsLongAsSomethingShowsThem() {
        assertFalse(HomeBee.isWanted(app))
        BeeTile.stands(app, true)
        assertTrue(HomeBee.isWanted(app))
        words.put("a", Word.read(2, 5, Moment.now(app)))
        BeeTile.stands(app, false)
        val end = System.nanoTime() + 10_000_000_000
        while (words.all().isNotEmpty() && System.nanoTime() < end) Thread.sleep(5)
        assertTrue(words.all().isEmpty())
    }

    @Test fun theSystemAloneReachesIt() {
        val tile = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES).services!!.single { it.name == BeeTile::class.java.name }
        assertEquals(Manifest.permission.BIND_QUICK_SETTINGS_TILE, tile.permission)
    }
}
