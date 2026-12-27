package io.github.umitkacar.kovanz.alerts

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.contract.PhoneKeys
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.SoftKeys
import java.lang.reflect.Modifier
import java.time.Duration
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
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

/** Somebody waits already, and another one begins to. The computer says only that: one digit that stays, with a new name. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS")
class SomebodyNewTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val listen = ListeningService.listen
    private var says: ((Boolean) -> Unit)? = null
    private var service: ServiceController<ListeningService>? = null
    private var last: Notification? = null
    private var sounds = 0

    init {
        // A sound that was held back is an alarm, and those of a test phone ring only when they are asked to.
        ShadowAlarmManager.setAutoSchedule(true)
        Listening.makeKeys = { keys }
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7)
        ListeningService.listen = { _, _, hears, _ -> says = hears; awaitCancellation() }
        Notices(app).clear()
    }

    @After fun ends() {
        service?.destroy()
        Listening.makeKeys = { PhoneKeys.listening() }
        ListeningService.listen = listen
        Listening.isAppInFront = false
    }

    private fun alert(): Notification? = shadowOf(notices).getNotification(Notices.ALERT)

    /** Counts as Android does (shouldMuteNotificationLocked): an update that rings once is mute, and so is one of a group whose summary rings. */
    private fun counts() {
        val now = alert()
        if (now != null && now !== last) {
            val isMute = last != null && now.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 || now.group != null && now.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY
            if (!isMute) sounds++
        }
        last = now
    }
    private fun say(waits: Boolean) { says!!(waits); counts() }
    /** In steps, so that no notice comes and goes unseen. */
    private fun idle(seconds: Int) = repeat(seconds) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)); counts() }
    private fun swipe() { notices.cancel(Notices.ALERT); counts() }

    private fun listens() {
        val one = PairedComputer(listOf(Address("10.0.0.1", 7443)), "1".repeat(64), "0123456789abcdef", "desk-1", "acts-1").also(Computers(app)::write)
        Listening(app.getSharedPreferences("listens", Context.MODE_PRIVATE), keys, Computers(app)).run { prepare(one.key); assertTrue(begin(one.key)) }
        service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        val end = System.nanoTime() + 10_000_000_000
        while (says == null) { assertTrue("ten seconds are over", System.nanoTime() < end); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
    }

    /** A question can stand for hours. A permission that comes meanwhile must be heard. */
    @Test fun itRingsAgainAndStaysOneNoticeThatNamesNobody() {
        listens()
        say(true)
        assertEquals(1, sounds)
        idle(300)
        assertEquals("she waits as before, and nothing rings", 1, sounds)
        say(true)
        assertEquals(2, sounds)
        assertEquals("one notice", 1, shadowOf(notices).allNotifications.count { it.channelId == Notices.WAITS })
        val words = alert()!!.extras.run { listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_BIG_TEXT).mapNotNull { getCharSequence(it)?.toString() } }
        assertEquals("and it does not say that there are more", listOf("An agent needs you"), words)
    }

    /** Android lays the notices of an app that are in no group under one head, and a touch there opens the app and not the page of whoever waits. */
    @Test fun theAlertStandsUnderNoCommonHead() {
        listens()
        fun apart(name: String) {
            val (standing, alert) = listOf(Notices.STANDING, Notices.ALERT).map { shadowOf(notices).getNotification(it)!!.group }
            assertTrue("$name: $standing and $alert", standing != null && alert != null && standing != alert)
        }
        say(true)
        apart("with a sound")
        say(true)
        apart("as an update")
        swipe()
        idle(10)
        say(true)
        apart("without a sound")
        idle(120)
        apart("when the pause is over")
    }

    /** A trial can lie there when somebody begins to wait, and the word that alerts have ended as well. */
    @Test fun noTwoOfOurNoticesStandInOneGroup() {
        listens()
        Notices(app).trial()
        Notices(app).last()
        fun apart(name: String) {
            val groups = listOf(Notices.STANDING, Notices.ALERT, Notices.TRIAL, Notices.LAST).map { shadowOf(notices).getNotification(it)!!.group }
            assertEquals("$name: $groups", 4, groups.filterNotNull().distinct().size)
        }
        say(true)
        apart("with a sound")
        say(true)
        apart("as an update")
        swipe()
        idle(10)
        say(true)
        apart("without a sound")
        idle(120)
        apart("when the pause is over")
    }

    @Test fun whatWasPutAwayStandsUpAgain() {
        listens()
        say(true)
        idle(300)
        swipe()
        idle(60)
        assertNull("not by itself", alert())
        say(true)
        assertNotNull(alert())
        assertEquals(2, sounds)
        // Close behind that sound it stands there at once, and rings later.
        swipe()
        idle(10)
        say(true)
        assertNotNull(alert())
        assertEquals("without a sound", 2, sounds)
        idle(120)
        assertEquals(3, sounds)
    }

    /** Whoever waits at something in her terminal can count as a new one every ten seconds. */
    @Test fun tenNewOnesInAMinuteAreOneMoreSound() {
        listens()
        say(true)
        repeat(10) { idle(5); say(true) }
        assertEquals("the minute is not over", 1, sounds)
        idle(11)
        assertEquals("the one sound that was held back", 2, sounds)
        idle(900)
        assertEquals("nobody new, no sound", 2, sounds)
    }

    /** A phone that rings every minute gets switched off, too: each sound close behind another one makes the next wait twice as long, eight minutes at most. */
    @Test fun oneWhoIsNeverStillRingsTenTimesInAnHour() {
        listens()
        say(true)
        val rang = mutableListOf(0)
        repeat(359) { n -> val before = sounds; idle(10); say(true); if (sounds > before) rang += (n + 1) / 6 }
        assertEquals(listOf(0, 1, 3, 7, 15, 23, 31, 39, 47, 55), rang)
        assertEquals(rang.size, sounds)
        // Then it was still for a while, and the next one is heard as the first one was.
        idle(1_800)
        val before = sounds
        say(true)
        assertEquals(before + 1, sounds)
        idle(10)
        say(true)
        idle(51)
        assertEquals("one minute again", before + 2, sounds)
    }

    /** Her name can change so that nobody waits for ten seconds in between. */
    @Test fun oneWhoComesAndGoesRingsNoMoreOften() {
        listens()
        repeat(180) { say(true); idle(10); say(false); assertNull(alert()); idle(10) }
        assertTrue("$sounds sounds in an hour", sounds in 2..10)
    }

    private fun aBusyHour() {
        listens()
        say(true)
        repeat(360) { idle(10); say(true) }
        assertEquals("the pause is eight minutes long by now", 10, sounds)
    }

    /** The person answers at the computer, and the app never hears that they are there. Then they walk away. */
    @Test fun afterAMinuteWithoutAnybodyTheNextOneRingsAtOnce() {
        aBusyHour()
        say(false)
        idle(60)
        // A word that says the same again is no new beginning of the minute.
        say(false)
        say(true)
        assertEquals(11, sounds)
        idle(10)
        say(true)
        idle(51)
        assertEquals("and the pause is one minute again", 12, sounds)
    }

    @Test fun lessThanAMinuteWithoutAnybodyEndsNoPause() {
        aBusyHour()
        say(false)
        idle(50)
        say(true)
        assertNotNull(alert())
        assertEquals("she stands there, without a sound", 10, sounds)
        idle(480)
        assertEquals("held, and not lost", 11, sounds)
    }

    /** What a new process begins with: nothing is known any more, and what stands on the screen still stands there. */
    private fun processEnds() = Notices::class.java.declaredFields.filter { Modifier.isStatic(it.modifiers) }.forEach { field ->
        field.isAccessible = true
        if (field.type == Pause::class.java) (field.get(null) as Pause).ends()
        else if (!Modifier.isFinal(field.modifiers)) field.set(null, if (field.type == Boolean::class.javaPrimitiveType) false else null)
    }

    /** Some phones end an app that was wiped away. Its alarms come all the same. */
    @Test fun aSoundThatIsHeldBackOutlivesTheProcess() {
        listens()
        say(true)
        idle(10)
        say(true)
        processEnds()
        idle(51)
        assertEquals(2, sounds)
        idle(300)
        assertEquals("once", 2, sounds)
    }

    @Test fun aSilentRenewalKeepsTheSoundThatIsHeldBack() {
        listens()
        say(true)
        idle(10)
        say(true)
        processEnds()
        // The service begins again and hears how it is; then the person chooses another language.
        Notices(app).alert()
        counts()
        Notices(app).speakAnew()
        counts()
        assertEquals(1, sounds)
        idle(51)
        assertEquals(2, sounds)
    }

    /** Whoever wipes it away has seen it. */
    @Test fun whatWasPutAwayInThePauseDoesNotRing() {
        listens()
        say(true)
        idle(10)
        say(true)
        swipe()
        idle(300)
        assertEquals(null to 1, alert() to sounds)
    }

    @Test fun whoeverWaitsNoMoreIsNotRungFor() {
        listens()
        say(true)
        idle(10)
        say(true)
        say(false)
        idle(300)
        assertEquals(null to 1, alert() to sounds)
    }

    /** The app shows who waits. What was held back is over, and after that the first one rings at once. */
    @Test fun whoeverWasSeenInTheAppIsNotRungFor() {
        listens()
        say(true)
        idle(10)
        say(true)
        Listening.isAppInFront = true
        Notices(app).clear()
        counts()
        idle(120)
        say(true)
        assertEquals("nor while the app is before the person", null to 1, alert() to sounds)
        Listening.isAppInFront = false
        idle(120)
        assertEquals(null to 1, alert() to sounds)
        say(true)
        assertEquals(2, sounds)
        Notices(app).clear()
        counts()
        say(true)
        assertEquals("the person is there: no pause", 3, sounds)
    }

    @Test fun aQuietHourIsQuietForWhoeverIsNew() {
        listens()
        say(true)
        idle(10)
        say(true)
        // The button, with a sound held back.
        alert()!!.actions.single().actionIntent.send()
        idle(5)
        assertNull(alert())
        repeat(20) { say(true); idle(60) }
        assertEquals(null to 1, alert() to sounds)
        idle(41 * 60)
        assertNotNull(alert())
        assertEquals("one sound for all of them", 2, sounds)
    }
}
