package io.github.umitkacar.kovanz.outside

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.SizeF
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.Touch
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.annotation.GraphicsMode

/** What the bee on the home screen says in each state, in both languages, by day and by night, with the largest letters. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class HomeBeeTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val words = Words(app)
    private val minute = 60_000L
    /** A phone counts its starts. Without that only the wall could say how old something is. */
    init { Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7) }

    private fun paired(n: Int) = PairedComputer(listOf(Address("10.0.0.$n", 7443)), "$n".repeat(64), "0123456789abcdef", "secret-desk-$n", "acts-$n").also(Computers(app)::write)
    private fun ago(ms: Long) = Moment.now(app).run { copy(wallMs = wallMs - ms, ticksMs = ticksMs - ms) }

    /** Every state of the page, with what it needs. */
    private val states = listOf(
        Outside.Unpaired, Outside.LongAgo(null), Outside.LongAgo(1_798_000_000_000), Outside.Closed(null), Outside.Closed(minute),
        Outside.Known(2, 5, 4 * minute, false, 0), Outside.Known(1, 0, 0, false, 2), Outside.Known(0, 5, 59 * minute, false, 1), Outside.Known(0, 5, minute, false, 1, isWhole = false),
        Outside.Known(null, null, minute, false, 0), Outside.Known(0, null, minute, false, 0), Outside.Known(2, 5, 12 * minute, true, 0), Outside.Known(2, 5, 12 * minute, true, 1), Outside.Known(null, null, minute, true, 0),
    )
    private fun lines(outside: Outside, isNarrow: Boolean = false) = Lines.of(app, outside, isNarrow).run { listOfNotNull(headline, second, ago?.first) }

    @Test fun eachStateInEnglish() {
        assertEquals(listOf("Pair with your computer"), lines(Outside.Unpaired))
        assertEquals(listOf("Open the app to read anew"), lines(Outside.LongAgo(null)))
        assertTrue(lines(Outside.LongAgo(1_798_000_000_000))[1].startsWith("Last read: Dec "))
        assertEquals(listOf("The hive is closed"), lines(Outside.Closed(null)))
        assertEquals(listOf("The hive is closed", "An agent needs you", "Heard %s ago"), lines(Outside.Closed(minute)))
        assertEquals(listOf("2 agents need you", "5 working", "Read %s ago"), lines(Outside.Known(2, 5, 0, false, 0)))
        assertEquals(listOf("1 agent needs you", "0 working · 1 computer not counted", "Read %s ago"), lines(Outside.Known(1, 0, 0, false, 1)))
        assertEquals(listOf("Nobody needs you", "5 working", "Read %s ago"), lines(Outside.Known(0, 5, 0, false, 0)))
        assertEquals(listOf("An agent needs you", "Heard %s ago"), lines(Outside.Known(null, null, 0, false, 0)))
        assertEquals(listOf("Not all could be read", "5 working", "Read %s ago"), lines(Outside.Known(0, 5, 0, false, 0, isWhole = false)))
        assertEquals("whoever is known to wait is said", "2 agents need you", lines(Outside.Known(2, 5, 0, false, 1, isWhole = false)).first())
        assertEquals(listOf("Nobody needs you", "Heard %s ago"), lines(Outside.Known(0, null, 0, false, 0)))
        assertEquals(listOf("No computer answers now", "Before that: 2 waiting, 5 working", "Read %s ago"), lines(Outside.Known(2, 5, 0, true, 0)))
    }

    @Test @Config(qualifiers = "tr-rTR") fun eachStateInTurkish() {
        assertEquals(listOf("Bilgisayarınızla eşleştirin"), lines(Outside.Unpaired))
        assertTrue(lines(Outside.LongAgo(1_798_000_000_000))[1].let { it.startsWith("Son okuma: ") && "Ara" in it })
        assertEquals(listOf("Kovan kapalı", "Bir ajan sizi bekliyor", "%s önce duyuldu"), lines(Outside.Closed(minute)))
        assertEquals(listOf("2 ajan sizi bekliyor", "5 çalışıyor · 1 bilgisayar sayılmadı", "%s önce okundu"), lines(Outside.Known(2, 5, 0, false, 1)))
        assertEquals(listOf("Sizi bekleyen yok", "%s önce duyuldu"), lines(Outside.Known(0, null, 0, false, 0)))
        assertEquals("not that none could be read", "Bazıları okunamadı", lines(Outside.Known(0, 5, 0, false, 0, isWhole = false)).first())
        assertEquals(listOf("Şu an yanıt veren bilgisayar yok", "Ondan önce: sizi bekleyen 2, çalışan 5", "%s önce okundu"), lines(Outside.Known(2, 5, 0, true, 0)))
    }

    /** Where there is little room the number of those who work goes; a warning, somebody who waits and the age stay. */
    @Test fun aNarrowOneLeavesOutNothingThatWarns() {
        assertEquals(listOf("2 agents need you", "Read %s ago"), lines(Outside.Known(2, 5, 0, false, 0), true))
        assertEquals(listOf("Not all could be read", "1 computer not counted", "Read %s ago"), lines(Outside.Known(0, 5, 0, false, 1, isWhole = false), true))
        assertEquals(listOf("An agent needs you", "Heard %s ago"), lines(Outside.Closed(minute), true))
        for (state in states) assertEquals("$state", Lines.of(app, state).ago, Lines.of(app, state, true).ago)
    }

    /** A comfort grows old sooner than an alarm: eleven minutes later nobody says that nobody waits. */
    @Test fun nobodyIsSoonSaidOfThen() {
        fun first(waiting: Int?, ageMs: Long, working: Int? = 5) = lines(Outside.Known(waiting, working, ageMs, false, 0)).first()
        assertEquals("Nobody needs you", first(0, 10 * minute - 1))
        assertEquals("Nobody waited then", first(0, 10 * minute))
        assertEquals("heard and not renewed: nobody listens now", "Nobody waited then", first(0, 11 * minute, working = null))
        assertEquals("an alarm stands the whole hour", "2 agents need you", first(2, 59 * minute))
    }

    @Test fun noNumberWithoutItsAge() {
        for (state in states) for (isNarrow in listOf(false, true)) {
            val lines = Lines.of(app, state, isNarrow)
            val hasNumber = lines.headline.any(Char::isDigit) || state !is Outside.LongAgo && lines.second.orEmpty().any(Char::isDigit)
            assertTrue("$state", !hasNumber || lines.ago != null)
            if (state is Outside.Closed || state is Outside.LongAgo) assertFalse("$state", lines.headline.any(Char::isDigit))
        }
        assertFalse(Lines.of(app, Outside.Closed(minute)).run { headline + second }.any(Char::isDigit))
    }

    // ---- the picture itself

    private fun texts(view: View): List<TextView> = when {
        view.visibility != View.VISIBLE -> emptyList()
        view is TextView -> listOf(view)
        view is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun laidOut(outside: Outside, size: SizeF): View {
        val dp = app.resources.displayMetrics.density
        val view = HomeBee.picture(app, outside, Moment.now(app), size).apply(app, FrameLayout(app))
        val (width, height) = (size.width * dp).toInt() to (size.height * dp).toInt()
        view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
        return view
    }

    /** Whatever the letters: no word is cut at the end or broken in the middle, and no line lies below its place. All that is wrong is named at once. */
    @Test fun everythingCanBeReadWithTheLargestLetters() {
        val wrong = mutableListOf<String>()
        for (language in listOf("en-rUS", "tr-rTR")) for (letters in listOf(1f, 2f)) {
            RuntimeEnvironment.setQualifiers(language)
            RuntimeEnvironment.setFontScale(letters)
            for (state in states) for (size in HomeBee.SIZES) for (text in texts(laidOut(state, size))) {
                val drawn = text.layout
                val ends = (0 until drawn.lineCount - 1).map { drawn.getLineEnd(it) }
                val isWhole = drawn.lineCount in 1..text.maxLines && drawn.height <= text.height && drawn.getLineEnd(drawn.lineCount - 1) == text.text.length &&
                    (0 until drawn.lineCount).all { drawn.getEllipsisCount(it) == 0 } && ends.all { text.text[it - 1].isWhitespace() }
                if (!isWhole) wrong += "$language $letters $size $state: ${text.text} (${text.textSize}, ${drawn.lineCount} lines, ${drawn.height} of ${text.height})"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun byDayAndByNightTheWordsStandOut() {
        for (time in listOf("notnight", "night")) {
            RuntimeEnvironment.setQualifiers("+$time")
            val ground = Color.luminance(app.getColor(R.color.outside_ground))
            assertEquals(time, time == "night", ground < 0.5f)
            for (text in texts(laidOut(Outside.Known(2, 5, minute, false, 1), HomeBee.SIZES[1]))) {
                val word = Color.luminance(text.currentTextColor)
                assertTrue("$time ${text.text}", (maxOf(word, ground) + 0.05) / (minOf(word, ground) + 0.05) >= 4.5)
            }
        }
    }

    /** On a page that is seen, as on a home screen: the clock says its sentence when it runs. */
    @Test fun theHomeScreenCountsTheAge() {
        val page = Robolectric.buildActivity(Activity::class.java).setup().get()
        page.setContentView(HomeBee.picture(app, Outside.Known(2, 5, 4 * minute, false, 0), Moment.now(app), HomeBee.SIZES[1]).apply(app, FrameLayout(app)))
        val looper = shadowOf(Looper.getMainLooper())
        looper.idleFor(Duration.ofSeconds(1))
        val clock = page.findViewById<Chronometer>(R.id.age)
        assertEquals("Read 04:01 ago", clock.text.toString())
        looper.idleFor(Duration.ofMinutes(3))
        assertEquals("nothing of the app has run", "Read 07:01 ago", clock.text.toString())
    }

    // ---- on the home screen

    private val manager = AppWidgetManager.getInstance(app)
    private fun placed(id: Int = 1): Int { shadowOf(manager).bindAppWidgetId(id, ComponentName(app, HomeBee::class.java)); return id }
    private fun shown(id: Int) = texts(shadowOf(manager).getViewFor(id)).map { it.text.toString() }

    /** The computer has a name, and so has its key. Neither leaves the app: not in a word, not in the touch. */
    @Test fun nobodyIsNamed() {
        val one = paired(1)
        words.put(one.key, Word.read(2, 5, ago(minute)))
        val id = placed()
        HomeBee.show(app)
        assertEquals("2 agents need you", shown(id).first())
        val touch = shadowOf(HomeBee.touch(app)).savedIntent
        val said = shown(id).joinToString() + touch.toUri(Intent.URI_INTENT_SCHEME) + touch.extras
        for (secret in listOf(one.name, one.key, one.fingerprint, one.device, "10.0.0.1")) assertFalse(secret, secret in said)
        assertNull(touch.extras)
        assertEquals("into the hive, not to her page", Touch.PLACE to Touch.From.HOME_SCREEN.name, touch.component!!.className to touch.action)
    }

    @Test fun aNumberLeavesTheHomeScreenAfterItsHour() {
        words.put(paired(1).key, Word.read(2, 5, ago(20 * minute)))
        val id = placed()
        HomeBee.show(app)
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        assertEquals("it wakes no phone", AlarmManager.ELAPSED_REALTIME, alarm.type)
        assertEquals(40 * minute, alarm.triggerAtMs - SystemClock.elapsedRealtime())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(40))
        HomeBee.show(app)
        assertEquals("Open the app to read anew", shown(id).first())
        assertTrue("nothing is left to grow old", shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    /** Nothing of the app runs but the alarm, which wakes nothing. The latest moment of its window is the eleventh minute. */
    @Test fun elevenMinutesLaterThePresentIsGone() {
        // The alarms of a test phone ring only when they are asked to.
        ShadowAlarmManager.setAutoSchedule(true)
        words.put(paired(1).key, Word.read(0, 5, ago(0)))
        val id = placed()
        HomeBee.show(app)
        assertEquals("Nobody needs you", shown(id).first())
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        assertEquals("of a reading of this minute alone", minute, alarm.triggerAtMs - SystemClock.elapsedRealtime())
        assertEquals("over with the eleventh", 10 * minute, alarm.windowLengthMs)
        assertEquals(AlarmManager.ELAPSED_REALTIME, alarm.type)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(11))
        val end = System.nanoTime() + 10_000_000_000
        while (shown(id).first() != "Nobody waited then" && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals("Nobody waited then", shown(id).first())
    }

    @Test fun withoutAComputerAndBehindADoorNoNumberStandsThere() {
        val id = placed()
        HomeBee.show(app)
        assertEquals("Pair with your computer", shown(id).first())
        val one = paired(1)
        words.put(one.key, Word.read(2, 5, ago(minute)))
        words.door(true)
        HomeBee.show(app)
        assertEquals(listOf("The hive is closed"), shown(id))
    }

    @Test fun whereNoBeeStandsNothingRuns() {
        words.put(paired(1).key, Word.read(2, 5, ago(minute)))
        HomeBee.show(app)
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    @Test fun itAsksForNoNewRightAndIsForTheHomeScreenAlone() {
        val about = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_RECEIVERS)
        assertFalse(about.receivers!!.single { it.name == HomeBee::class.java.name }.exported)
        val sizes = app.resources.getXml(R.xml.home_bee).apply { while (name != "appwidget-provider") next() }
        val android = "http://schemas.android.com/apk/res/android"
        assertEquals("never renewed by itself", 0, sizes.getAttributeIntValue(android, "updatePeriodMillis", -1))
        assertEquals("the home screen, and not the lock screen", 0x1 or 0x8, sizes.getAttributeIntValue(android, "widgetCategory", 0))
    }
}
