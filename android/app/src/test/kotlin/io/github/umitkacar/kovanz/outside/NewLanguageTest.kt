package io.github.umitkacar.kovanz.outside

import android.app.AlarmManager
import android.app.Application
import android.app.LocaleManager
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.os.Looper
import android.provider.Settings
import android.util.SizeF
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.alerts.Notices
import io.github.umitkacar.kovanz.alerts.Quiet
import io.github.umitkacar.kovanz.alerts.QuietHour
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.settings.AppLanguage
import io.github.umitkacar.kovanz.settings.LanguageStore
import io.github.umitkacar.kovanz.share.Wish
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The phone speaks English, the person has chosen Turkish for the app, and no page stands there that Android would lay it over. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS")
class NewLanguageTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val icon = app.getSystemService(ShortcutManager::class.java)
    private val bees = AppWidgetManager.getInstance(app)
    init { Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7) }
    /** Whether a notice stands is kept for the whole process. */
    @After fun ends() = Notices(app).end()

    /** As Android keeps it from 13 on, whoever has asked for it. Empty: as the phone. */
    private fun chooses(language: String) { app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language) }
    /** Android tells it to this app alone. */
    private fun hears() = app.sendBroadcast(Intent(Intent.ACTION_LOCALE_CHANGED).setPackage(app.packageName))
    private fun until(what: String, isTrue: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isTrue() && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertTrue(what, isTrue())
    }

    private fun paired() = PairedComputer(listOf(Address("10.0.0.1", 7443)), "ab".repeat(32), "0123456789abcdef", "home", "acts").also(Computers(app)::write)
    private fun somebodyWaits(count: Int = 2) = Words(app).put(paired().key, Word.read(count, 5, Moment.now(app)))
    private fun title(id: Int) = shadowOf(notices).getNotification(id)?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private fun ofTheIcon() = icon.dynamicShortcuts.sortedBy { it.rank }.map { it.shortLabel.toString() }
    private fun onTheHomeScreen() = shadowOf(bees).getViewFor(1).findViewById<TextView>(R.id.headline).text.toString()
    private fun channels() = listOf(Notices.LISTENS, Notices.WAITS).map { notices.getNotificationChannel(it).name.toString() }

    private val english = listOf("Listens: an agent waits for you", "An agent needs you", "Quiet for an hour", "Listens whether an agent needs you", "Alerts", "2 agents need you", "New task", "Who waits", "Find an agent", "Stop all")
    private val turkish = listOf("Dinliyor: bir ajan sizi bekliyor", "Bir ajan sizi bekliyor", "Bir saat sessiz", "Sizi bekleyen ajan var mı diye dinliyor", "Bildirimler", "2 ajan sizi bekliyor", "Yeni iş", "Kim bekliyor", "Ajan ara", "Hepsini durdur")
    /** All that stands outside the pages, as somebody reads it who holds the phone. */
    private fun outside() = listOf(title(Notices.STANDING), title(Notices.ALERT), shadowOf(notices).getNotification(Notices.ALERT)?.actions?.single()?.title?.toString()) + channels() + onTheHomeScreen() + ofTheIcon()

    @Test fun whatStandsOutsideIsSaidAnewAndBackAgain() {
        somebodyWaits()
        shadowOf(bees).bindAppWidgetId(1, ComponentName(app, HomeBee::class.java))
        HomeBee.show(app)
        Wish.offer(app, isPaired = true)
        Notices(app).run { stand(Quiet.WAITS); alert() }
        assertEquals(english, outside())
        chooses("tr")
        hears()
        until("the icon comes last") { ofTheIcon() == turkish.takeLast(4) }
        assertEquals(turkish, outside())
        assertTrue("it does not ring again", shadowOf(notices).getNotification(Notices.ALERT).flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals("nothing more stands there", 2, shadowOf(notices).allNotifications.size)
        chooses("")
        hears()
        until("the icon comes last") { ofTheIcon() == english.takeLast(4) }
        assertEquals("as the phone", english, outside())
    }

    /** The service makes them once and lives for weeks. Nobody has told it anything here. */
    @Test fun aServiceThatLivesLongSaysItInTheLanguageOfNow() {
        val long = Notices(app)
        long.stand(Quiet.LISTENS)
        assertEquals("Listens whether an agent needs you", title(Notices.STANDING))
        chooses("tr")
        long.stand(Quiet.WAITS)
        long.alert()
        assertEquals(turkish.take(2), listOf(title(Notices.STANDING), title(Notices.ALERT)))
        chooses("")
        long.stand(Quiet.WAITS)
        assertEquals(english.first(), title(Notices.STANDING))
    }

    @Test fun theQuietHourToo() {
        val long = Notices(app)
        long.stand(Quiet.WAITS)
        long.quiet()
        fun below() = shadowOf(notices).getNotification(Notices.STANDING).extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        try {
            assertTrue(below(), below().startsWith("Quiet until "))
            chooses("tr")
            long.speakAnew()
            assertTrue("the words are Turkish, the clock is still that of the phone: ${below()}", Regex("Sessiz\\. Bitiş: Ö[ÖS].\\d{1,2}:\\d\\d").matches(below()))
            assertEquals("who waits is not said within the hour", null, title(Notices.ALERT))
        } finally { QuietHour(app).end() }
    }

    /** Nobody listens any more, and what was said last is still to be read. */
    @Test fun theLastWordOfTheAlertsToo() {
        val long = Notices(app)
        long.last()
        chooses("tr")
        long.speakAnew()
        assertEquals("Bir bilgisayar artık bildirim göndermiyor", title(Notices.LAST))
        assertEquals("and nothing else stands there", 1, shadowOf(notices).allNotifications.size)
        long.forgetLast()
        chooses("")
        long.speakAnew()
        assertEquals("what was read does not come back", 0, shadowOf(notices).allNotifications.size)
    }

    @Test fun theTileSaysItWhenSomebodyLooks() {
        somebodyWaits()
        val tile = Robolectric.buildService(BeeTile::class.java).create().get()
        for ((language, words) in listOf("tr" to "2 ajan sizi bekliyor", "" to "2 agents need you")) {
            chooses(language)
            tile.onStartListening()
            until("[$language] ${tile.qsTile.label}") { tile.qsTile.label == words }
            assertTrue(tile.qsTile.subtitle.toString(), (if (language == "tr") "5 çalışıyor" else "5 working") in tile.qsTile.subtitle!!)
        }
    }

    /** A page was Turkish a moment ago, and the app still holds that when the person goes back to the language of the phone. */
    @Test fun whatThePageHasLeftBehindIsNotTheLanguageOfThePhone() {
        @Suppress("DEPRECATION")
        app.resources.run { updateConfiguration(Configuration(configuration).apply { setLocale(Locale.forLanguageTag("tr")) }, displayMetrics) }
        assertEquals("Yeni iş", app.getString(R.string.new_task))
        assertEquals("New task", LanguageStore(app).speaks(app).getString(R.string.new_task))
    }

    @Test fun nothingBeginsToStandThereForIt() {
        chooses("tr")
        var isDone = false
        NewLanguage.reaches(app) { isDone = true }
        until("it comes to its end") { isDone }
        assertEquals(0 to emptyList<String>(), shadowOf(notices).allNotifications.size to ofTheIcon())
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
        val here = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_RECEIVERS).receivers!!.single { it.name == NewLanguage::class.java.name }
        assertFalse("no other app reaches it", here.exported)
    }

    /** Nobody has chosen a language, and the app does not have that of the phone. The words are English, so English decides about one and many, digits and months. */
    private fun readsEnglish(quietUntil: String, lastRead: String) {
        somebodyWaits(1)
        shadowOf(bees).bindAppWidgetId(1, ComponentName(app, HomeBee::class.java))
        HomeBee.show(app)
        assertEquals("1 agent needs you", onTheHomeScreen())
        val tile = Robolectric.buildService(BeeTile::class.java).create().get()
        tile.onStartListening()
        until("the tile: ${tile.qsTile.label}") { tile.qsTile.label == "1 agent needs you" }
        assertTrue(tile.qsTile.subtitle.toString(), "5 working" in tile.qsTile.subtitle!!)
        val long = HomeBee.picture(app, Outside.LongAgo(1_798_000_000_000), Moment.now(app), SizeF(300f, 150f)).apply(app, FrameLayout(app)).findViewById<TextView>(R.id.second).text.toString()
        assertTrue(long, Regex(lastRead).matches(long))
        try {
            Notices(app).run { stand(Quiet.WAITS); quiet() }
            val below = shadowOf(notices).getNotification(Notices.STANDING).extras.getCharSequence(Notification.EXTRA_TEXT).toString()
            assertTrue(below, Regex(quietUntil).matches(below))
        } finally { QuietHour(app).end() }
    }
    private val longDay = "Quiet until \\d\\d:\\d\\d" to "Last read: Dec \\d\\d,? \\d\\d:\\d\\d"
    private val shortDay = "Quiet until \\d{1,2}:\\d\\d.[AP]M" to "Last read: Dec \\d\\d,? \\d{1,2}:\\d\\d.[AP]M"

    @Test @Config(qualifiers = "de-rDE") fun aGermanPhoneKeepsItsClock() = readsEnglish(longDay.first, longDay.second)
    /** Japanese has one form for one and for many. */
    @Test @Config(qualifiers = "ja-rJP") fun aJapanesePhoneKnowsOneAndMany() = readsEnglish(longDay.first, longDay.second)
    /** Arabic has its own digits. */
    @Test @Config(qualifiers = "ar-rEG") fun anArabicPhoneHasTheDigitsOfTheWords() = readsEnglish(shortDay.first, shortDay.second)
    @Test @Config(sdk = [Build.VERSION_CODES.S], qualifiers = "ja-rJP") fun anOlderJapanesePhoneToo() = readsEnglish(longDay.first, longDay.second)

    /** Android 10 to 12 know nothing of the choice, and tell nobody. */
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun onAnOlderPhoneTheAppSaysItItself() {
        paired()
        Wish.offer(app, isPaired = true)
        Notices(app).stand(Quiet.WAITS)
        for ((language, words) in listOf(AppLanguage.TURKISH to turkish, AppLanguage.PHONE to english)) {
            LanguageStore(app).language = language
            NewLanguage.reaches(app)
            until("$language") { ofTheIcon() == words.takeLast(4) }
            assertEquals(words.first(), title(Notices.STANDING))
        }
    }
}
