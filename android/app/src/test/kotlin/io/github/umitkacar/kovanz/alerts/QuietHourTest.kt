package io.github.umitkacar.kovanz.alerts

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.outside.Moment
import java.time.Duration
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** "Quiet for an hour" on the alert: with the real service, and a computer that says what the test wants. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS")
class QuietHourTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val listen = ListeningService.listen
    private var says: ((Boolean) -> Unit)? = null
    private var service: ServiceController<ListeningService>? = null
    private val minute = 60_000L

    init {
        // The end of the hour is an alarm, and those of a test phone ring only when they are asked to.
        ShadowAlarmManager.setAutoSchedule(true)
        Listening.makeKeys = { keys }
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7)
        ListeningService.listen = { _, _, hears, _ -> says = hears; awaitCancellation() }
    }

    @After fun ends() {
        service?.destroy()
        Listening.makeKeys = { PhoneKeys.listening() }
        ListeningService.listen = listen
        Listening.isAppInFront = false
    }

    private fun idle(minutes: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(minutes))
    private fun until(isTrue: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!isTrue()) { assertTrue("ten seconds are over", System.nanoTime() < end); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
    }

    private fun listens() {
        val one = PairedComputer(listOf(Address("10.0.0.1", 7443)), "1".repeat(64), "0123456789abcdef", "desk-1", "acts-1").also(Computers(app)::write)
        Listening(app.getSharedPreferences("listens", Context.MODE_PRIVATE), keys, Computers(app)).run { prepare(one.key); assertTrue(begin(one.key)) }
        service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { says != null }
    }

    private fun alert(): Notification? = shadowOf(notices).getNotification(Notices.ALERT)
    private fun standing(): Pair<String, String?> = shadowOf(notices).getNotification(Notices.STANDING).extras.run { "${getCharSequence(Notification.EXTRA_TITLE)}" to getCharSequence(Notification.EXTRA_TEXT)?.toString() }
    private fun press() {
        alert()!!.actions.single().actionIntent.send()
        until { alert() == null }
    }

    @Test fun theAlertOffersAnHourAndNothingElse() {
        Notices(app).alert()
        val button = alert()!!.actions.single()
        assertEquals("Quiet for an hour", button.title.toString())
        assertTrue("not by anybody who only holds the phone", button.isAuthenticationRequired)
        val sent = shadowOf(button.actionIntent)
        assertTrue(sent.isBroadcast && sent.isImmutable)
        assertEquals(QuietHourReceiver::class.java.name, sent.savedIntent.component!!.className)
        assertTrue("it says nothing about who waits", sent.savedIntent.extras?.isEmpty != false && sent.savedIntent.dataString == null)
        val here = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_RECEIVERS).receivers!!.single { it.name == QuietHourReceiver::class.java.name }
        assertFalse("no other app makes this phone quiet", here.exported)
    }

    @Test @Config(qualifiers = "tr-rTR") fun inTurkishToo() {
        Notices(app).alert()
        assertEquals("Bir saat sessiz", alert()!!.actions.single().title.toString())
        QuietHour(app).begin()
        val says = Notices(app).standing(Quiet.WAITS).extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(says, says.endsWith(" saatine kadar sessiz"))
    }

    /** No sound for an hour, whoever comes. The quiet notice says it, and until when. Then whoever still waits is said again. */
    @Test fun anHourWithoutASoundAndThenItRingsAgain() {
        listens()
        says!!(true)
        assertEquals("Listens: an agent waits for you" to null, standing())
        fun inAnHour() = "Quiet until " + DateFormat.getTimeFormat(app).format(System.currentTimeMillis() + 60 * minute)
        val before = inAnHour()
        press()
        assertEquals("Listens: an agent waits for you", standing().first)
        assertTrue("${standing().second}", standing().second in listOf(before, inAnHour()))
        idle(30)
        says!!(false)
        assertEquals("Listens whether an agent needs you", standing().first)
        assertNotNull("still quiet", standing().second)
        says!!(true)
        assertEquals("the next one makes no sound either", null to "Listens: an agent waits for you", alert() to standing().first)
        idle(29)
        assertNull(alert())
        idle(2)
        until { alert() != null }
        assertEquals("Listens: an agent waits for you" to null, standing())
    }

    @Test fun whoeverWasSeenInTheAppIsNotSaidAgain() {
        listens()
        says!!(true)
        press()
        // What the app does when it comes to the front and goes.
        Listening.isAppInFront = true
        Notices(app).clear()
        Listening.isAppInFront = false
        idle(61)
        until { standing().second == null }
        assertNull(alert())
    }

    @Test fun nobodyIsSaidWhoNoLongerWaits() {
        listens()
        says!!(true)
        press()
        says!!(false)
        idle(61)
        until { standing().second == null }
        assertEquals(null to "Listens whether an agent needs you", alert() to standing().first)
    }

    /** The service was ended in the hour and begins again: it is as quiet as before, and still owes the word. */
    @Test fun theHourOutlivesTheService() {
        listens()
        says!!(true)
        press()
        service!!.destroy()
        says = null
        service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { says != null }
        says!!(true)
        assertNull(alert())
        idle(61)
        until { alert() != null }
    }

    @Test fun whenNobodyCanSayHowLongAgoItRings() {
        val hour = QuietHour(app)
        val then = Moment(1_000_000 * minute, 500 * minute, 7)
        assertNull("nobody has asked for it", hour.leftMs(then))
        hour.begin(then)
        assertEquals(60 * minute, hour.leftMs(then))
        assertEquals("the clock on the wall was turned, and nothing else", 50 * minute, hour.leftMs(Moment(0, 510 * minute, 7)))
        assertEquals("the phone was started again", 50 * minute, hour.leftMs(Moment(1_000_010 * minute, minute, 8)))
        assertNull("started again and turned back", hour.leftMs(Moment(999_990 * minute, minute, 8)))
        assertNull("to the minute", hour.leftMs(Moment(1_000_060 * minute, 560 * minute, 7)))
    }
}
