package io.github.umitkacar.kovanz.alerts

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Call
import io.github.umitkacar.kovanz.contract.Keys
import io.github.umitkacar.kovanz.goesAndComesBack
import io.github.umitkacar.kovanz.link.Address
import io.github.umitkacar.kovanz.link.Answer
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.NoAnswer
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.SoftKeys
import io.github.umitkacar.kovanz.link.Touch
import io.github.umitkacar.kovanz.link.id
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** With whom this phone listens, what the two notices say, and the switch of the person. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w400dp-h1200dp")
class ListeningTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val keys = SoftKeys()
    private val computers = Computers(app)
    private val kept = app.getSharedPreferences("listens", Context.MODE_PRIVATE)
    private val listening = Listening(kept, keys, computers)
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val listen = ListeningService.listen
    init { Listening.makeKeys = { keys } }
    @After fun ends() { Listening.makeKeys = { io.github.umitkacar.kovanz.contract.PhoneKeys.listening() }; ListeningService.listen = listen; Listening.isAppInFront = false }

    private fun paired(n: Int, key: String = "acts-$n") = PairedComputer(listOf(Address("10.0.0.$n", 7443)), "$n".repeat(64), "0123456789abcdef", "desk-$n", key).also(computers::write)
    private fun listensTo(one: PairedComputer) { listening.prepare(one.key); assertTrue(listening.begin(one.key)) }
    /** Before a test has shown its page, each waitForIdle would wait two seconds for one. */
    private val isPageThere get() = screen.activity.findViewById<ViewGroup>(android.R.id.content).childCount > 0
    private fun until(isTrue: () -> Boolean) = screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); if (isPageThere) screen.waitForIdle(); isTrue() }

    // ---- what is written down

    @Test fun aKeyListensOnlyWhenTheComputerHasTakenIt() {
        val one = paired(1)
        listening.prepare(one.key)
        assertEquals(Listening.State.OFF, listening.state(one.key))
        assertTrue(listening.ears().isEmpty() && !listening.isAny)
        listening.prepare(one.key)
        assertEquals("the one of the first try is gone", 1, keys.pairs.size)
        assertTrue(listening.begin(one.key))
        assertEquals(listOf(one), listening.ears().map { it.paired })
        listening.forget(one.key)
        assertTrue(keys.pairs.isEmpty())
        assertFalse("it was taken away meanwhile", listening.begin(one.key))
    }

    @Test fun whatBelongsToNoPairingGoes() {
        val first = paired(1)
        val second = paired(2)
        listOf(first, second).forEach(::listensTo)
        val anew = paired(1, key = "acts-anew")
        listening.sweep()
        assertEquals("paired anew: the old half is gone and the new pairing does not listen", listOf(second), listening.ears().map { it.paired })
        assertEquals(1 to Listening.State.OFF, keys.pairs.size to listening.state(anew.key))
        listening.prepare(anew.key)
        listening.sweep()
        assertEquals("one that is just being switched on stays", 2, keys.pairs.size)
        listening.sweep(isStart = true)
        assertEquals("one that was never finished goes at the next start", 1, keys.pairs.size)
        val place = File(File(app.noBackupFilesDir, "computers"), second.id).resolve("computer.json")
        val words = place.readBytes()
        place.delete(); place.mkdirs()
        listening.sweep()
        assertEquals("a pairing that cannot be read now is none that is gone", 1, keys.pairs.size)
        place.delete(); place.writeBytes(words)
        assertTrue(computers.forget(second))
        listening.sweep()
        assertTrue(keys.pairs.isEmpty())
    }

    /** Written down before the old one goes, so an app that is ended in between finds it. */
    @Test fun whereANewPairingTookThePlaceOfOneThatListenedItsAlertsAreLost() {
        val first = paired(1)
        val second = paired(2)
        listOf(first, second).forEach(::listensTo)
        val anew = paired(1, key = "acts-anew")
        listening.sweep(isStart = true)
        fun lost() = listOf(anew, second).map { Listening(kept, keys, computers).isLost(it.key) }
        assertEquals(listOf(true, false), lost())
        listening.prepare(anew.key)
        listening.forget(anew.key)
        listening.sweep(isStart = true)
        assertEquals("a try that failed does not take it back", listOf(true, false), lost())
        val again = paired(1, key = "acts-again")
        listening.sweep()
        assertEquals("nor does one more pairing", true to false, listening.isLost(again.key) to listening.isLost(anew.key))
        listensTo(again)
        assertFalse("they are on", listening.isLost(again.key))
        listening.forget(again.key)
        paired(1, key = "acts-later")
        listening.sweep()
        assertFalse("they were off", listening.isLost("acts-later"))
        paired(2, key = "acts-later-2")
        listening.sweep()
        assertTrue(listening.isLost("acts-later-2"))
        listening.knowsLost("acts-later-2")
        listening.sweep()
        assertFalse("the person has read it", listening.isLost("acts-later-2"))
    }

    /** Whoever unpairs has ended them, also when the key store does not take the old key away now. */
    @Test fun nothingIsLostWhereThePersonHasUnpaired() {
        var isStuck = true
        val stuck = object : Keys by keys { override fun forget(name: String) { if (isStuck) throw IllegalStateException("busy"); keys.forget(name) } }
        val listening = Listening(kept, stuck, computers)
        val one = paired(1)
        listening.prepare(one.key)
        assertTrue(listening.begin(one.key))
        assertTrue(computers.forget(one))
        listening.sweep()
        paired(1, key = "acts-anew")
        listening.sweep()
        assertEquals("the key is there still", false to 1, listening.isLost("acts-anew") to keys.pairs.size)
        isStuck = false
        listening.sweep()
        assertEquals(false to 0, listening.isLost("acts-anew") to keys.pairs.size)
    }

    /** The key store can be busy for a moment. Whoever has switched it off has switched it off, and no key is forgotten. */
    @Test fun aKeyThatDoesNotGoNowListensNoMoreAndGoesLater() {
        var isStuck = false
        val stuck = object : Keys by keys { override fun forget(name: String) { if (isStuck) throw IllegalStateException("busy"); keys.forget(name) } }
        val listening = Listening(kept, stuck, computers)
        val one = paired(1)
        fun on() { listening.prepare(one.key); assertTrue(listening.begin(one.key)) }
        val ways = listOf<Pair<Listening.State, () -> Unit>>(Listening.State.OFF to { listening.forget(one.key) }, Listening.State.ENDED to { listening.end(one.key) }, Listening.State.ON to ::on)
        for ((then, way) in ways) {
            on()
            val before = keys.pairs.keys.toSet()
            isStuck = true
            way()
            assertEquals(then to (then == Listening.State.ON), listening.state(one.key) to listening.isAny)
            assertTrue("$then: it is there still", keys.pairs.keys.containsAll(before))
            listening.sweep()
            assertTrue("$then: and still", keys.pairs.keys.containsAll(before))
            isStuck = false
            listening.sweep()
            assertTrue("$then: the next look takes it", keys.pairs.keys.none { it in before })
            assertEquals(then, listening.state(one.key))
        }
    }

    /** An entry of 1.1.0 does not say of which computer it is. */
    @Test fun anEntryOfAnOlderVersionLearnsItsComputer() {
        val one = paired(1)
        val name = keys.make()
        kept.edit().putString(one.key, "on $name").commit()
        listening.sweep(isStart = true)
        assertEquals("it listens as before", listOf(one) to setOf(name), listening.ears().map { it.paired } to keys.pairs.keys.toSet())
        paired(1, key = "acts-anew")
        listening.sweep()
        assertTrue(listening.isLost("acts-anew"))
    }

    @Test fun whatTheComputerHasEndedIsSaidUntilThePersonDecides() {
        val one = paired(1)
        listensTo(one)
        listening.end(one.key)
        assertEquals(Listening.State.ENDED to 0, listening.state(one.key) to keys.pairs.size)
        assertTrue(listening.ears().isEmpty())
        listensTo(one)
        assertEquals(Listening.State.ON, listening.state(one.key))
        listening.forget(one.key)
        listening.end(one.key)
        assertEquals("a late word about one that is off already", Listening.State.OFF, listening.state(one.key))
    }

    // ---- the notices

    private fun words(notice: Notification) = (notice.extras.keySet() - Notification.EXTRA_TEMPLATE).mapNotNull { notice.extras.get(it) as? CharSequence }.map { "$it" }.toSet() + setOfNotNull(notice.tickerText?.toString())
    private fun alert() = shadowOf(notices).getNotification(Notices.ALERT)

    /** However many computers listen: not one name, not one address, on whatever screen. */
    @Test fun bothNoticesNameNobody() {
        val shown = mutableListOf<Set<String>>()
        for (count in listOf(1, 3)) {
            val ears = Ears(CoroutineScope(Dispatchers.Unconfined + Job()), { _, hears, _ -> hears(true); awaitCancellation() }, {}, {}) { waits, _ -> if (waits) Notices(app).alert() else Notices(app).nobody() }
            ears.are((1..count).map { n -> Listening.Ear(paired(n)) { error("nobody signs") } })
            shown += words(alert()!!) + Quiet.entries.flatMap { words(Notices(app).standing(it)) }
            assertEquals("one alert", 1, shadowOf(notices).allNotifications.size)
        }
        assertEquals(setOf("An agent needs you", "Listens whether an agent needs you", "Listens: an agent waits for you", "A computer cannot be reached now", "Not listening: computer unreachable"), shown[0])
        assertEquals("no more with three than with one", shown[0], shown[1])
        assertEquals(Touch.PLACE, shadowOf(alert()!!.contentIntent).savedIntent.component!!.className)
        val quiet = shadowOf(Notices(app).standing(Quiet.LISTENS).contentIntent).savedIntent
        assertEquals("the quiet one opens the app as its sign does", MainActivity::class.java.name to null, quiet.component!!.className to Touch.of(quiet))
        assertNull("it leads to the app and to nobody in it", shadowOf(alert()!!.contentIntent).savedIntent.dataString)
        assertTrue(shadowOf(alert()!!.contentIntent).savedIntent.extras?.isEmpty != false)
    }

    @Test fun theAlertGoesWhenNobodyWaitsAnyMore() {
        val says = mutableMapOf<String, (Boolean) -> Unit>()
        val shown = mutableListOf<Boolean>()
        val ears = Ears(CoroutineScope(Dispatchers.Unconfined + Job()), { ear, hears, _ -> says[ear.paired.key] = hears; awaitCancellation() }, {}, {}) { waits, _ -> shown += waits }
        val all = (1..2).map { n -> Listening.Ear(paired(n)) { error("nobody signs") } }
        ears.are(all)
        fun say(n: Int, waits: Boolean): List<Boolean> { shown.clear(); says.getValue("acts-$n")(waits); return shown.toList() }
        assertEquals("what an earlier run has left", listOf(false), say(1, false))
        assertEquals(listOf(true), say(1, true))
        assertEquals("nobody at the other one is no word about this one", emptyList<Boolean>(), say(2, false))
        assertEquals(listOf(true), say(2, true))
        assertEquals("one still waits", emptyList<Boolean>(), say(1, false))
        shown.clear()
        ears.are(all.take(1))
        assertEquals("switched off while somebody waits there", listOf(false), shown)
        assertEquals(listOf(true), say(1, true))
        ears.are(all.take(1))
        assertEquals("one that listens already is not asked anew", listOf(true), shown)
    }

    /** The phone was away for a while, or begins to listen: the first word of a line says how it is, and nobody knows whether that is new. */
    @Test fun whoWaitedWhenTheLineBeganIsNobodyNew() {
        val says = mutableMapOf<String, (Boolean) -> Unit>()
        val shown = mutableListOf<Pair<Boolean, Boolean>>()
        val ears = Ears(CoroutineScope(Dispatchers.Unconfined + Job()), { ear, hears, _ -> says[ear.paired.key] = hears; awaitCancellation() }, {}, {}) { waits, isNew -> shown += waits to isNew }
        ears.are((1..2).map { n -> Listening.Ear(paired(n)) { error("nobody signs") } })
        for (n in listOf(1, 1, 2, 2)) says.getValue("acts-$n")(true)
        assertEquals("each line by itself", listOf(true to false, true to true, true to false, true to true), shown)
    }

    /** The process was ended and has begun again, with the alert still on the screen. */
    @Test fun anAlertThatStandsRingsForNobodyWhoIsNotNew() {
        Notices(app).clear()
        repeat(2) { Notices(app).alert() }
        assertTrue(alert()!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        Notices(app).alert()
        assertTrue("long after the last sound", alert()!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    // ---- the service

    @Test fun nothingBeginsBeforeTheFirstUnlocking() {
        val all = PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_ACTIVITIES or PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS
        val about = app.packageManager.getPackageInfo(app.packageName, all)
        val parts = listOf(about.services, about.receivers, about.activities, about.providers).flatMap { it.orEmpty().toList() }
        assertEquals("Android would start such a part on a phone that nobody has unlocked", emptyList<String>(), parts.filter { it.directBootAware }.map { it.name })
        fun hear(action: String) = app.packageManager.queryBroadcastReceivers(Intent(action).setPackage(app.packageName), PackageManager.MATCH_DISABLED_COMPONENTS).map { it.activityInfo.name }
        assertEquals(emptyList<String>(), hear(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(listOf(ListensAgain::class.java.name), hear(Intent.ACTION_BOOT_COMPLETED))
        assertFalse("nothing of a phone without alerts hears of its start", about.receivers!!.single { it.name == ListensAgain::class.java.name }.enabled)
        val service = about.services!!.single { it.name == ListeningService::class.java.name }
        assertEquals(false to ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, service.exported to service.foregroundServiceType)
        assertTrue(about.requestedPermissions!!.toList().containsAll(listOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE, Manifest.permission.CHANGE_NETWORK_STATE)))
        ListensAgain().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull("nobody switched it on", shadowOf(app).nextStartedService)
        listensTo(paired(1))
        ListensAgain().onReceive(app, Intent("another.word"))
        assertNull(shadowOf(app).nextStartedService)
        ListensAgain().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(ListeningService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }

    @Test fun theServiceEndsWhenThereIsNobodyToListenTo() {
        val one = paired(1)
        listensTo(one)
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertFalse(shadowOf(service.get()).isStoppedBySelf)
        assertEquals("its notice stands", setOf("Listens whether an agent needs you"), words(shadowOf(service.get()).lastForegroundNotification))
        listening.forget(one.key)
        service.startCommand(0, 2)
        until { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertEquals("the person has switched it off and knows it", 0, lastWords().size)
        assertEquals("a newer start on its way is not ended with it", 2, shadowOf(service.get()).stopSelfId)
    }

    /** Switched off, and on again before the service has read that it was off. */
    @Test fun aLateLookDoesNotEndWhatWasSwitchedOnMeanwhile() {
        val one = paired(1)
        val main = shadowOf(Looper.getMainLooper())
        val heard = mutableListOf<String>()
        ListeningService.listen = { _, ear, _, _ -> heard += ear.paired.key; awaitCancellation() }
        // Robolectric lets the main thread run behind each start, and a quick answer would count in there. So the files are read when the start is over.
        val isStarted = CountDownLatch(1)
        Listening.makeKeys = { isStarted.await(20, TimeUnit.SECONDS); keys }
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        main.idle()
        isStarted.countDown()
        // What it has read lies there until the main thread is free.
        val end = System.nanoTime() + 20_000_000_000
        while (main.isIdle && System.nanoTime() < end) Thread.sleep(5)
        assertFalse("nothing was read, or this shows nothing", main.isIdle)
        listensTo(one)
        service.startCommand(0, 2)
        until { heard.isNotEmpty() }
        assertEquals(listOf(one.key), heard)
        assertEquals("the first look ends the first start alone", 1, shadowOf(service.get()).stopSelfId)
        service.destroy()
    }

    private fun hearsOfTheStart() = app.packageManager.getComponentEnabledSetting(ComponentName(app, ListensAgain::class.java)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** Seen in the app, then the app is left and she still waits: no sound a second time, and the quiet notice says it to whoever looks. */
    @Test fun theQuietNoticeTellsTheTruthWithoutASound() {
        var says: ((Boolean) -> Unit)? = null
        ListeningService.listen = { _, _, hears, _ -> says = hears; awaitCancellation() }
        listensTo(paired(1))
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { says != null }
        fun standing() = words(shadowOf(notices).getNotification(Notices.STANDING))
        val nobody = setOf("Listens whether an agent needs you")
        val somebody = setOf("Listens: an agent waits for you")
        says!!(false)
        assertEquals(nobody, words(shadowOf(service.get()).lastForegroundNotification))
        Listening.isAppInFront = true
        says!!(true)
        assertEquals(somebody to null, standing() to alert())
        Listening.isAppInFront = false
        // The app is opened and left again: each opening lets the service look.
        service.startCommand(0, 2)
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertNull("she waits as before, and nothing rings", alert())
        assertEquals(somebody, words(shadowOf(service.get()).lastForegroundNotification))
        assertEquals("nor does the quiet one", NotificationManager.IMPORTANCE_LOW, notices.getNotificationChannel(Notices.LISTENS).importance)
        says!!(false)
        assertEquals(nobody to null, standing() to alert())
        says!!(true)
        assertEquals("the next one rings, with the app away", somebody to setOf("An agent needs you"), standing() to alert()?.let(::words))
        assertTrue("and once", alert()!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        service.destroy()
    }

    /** It never says that it listens while no line stands. Who waits comes before that. */
    @Test fun theQuietNoticeSaysWhenAComputerIsOutOfReach() {
        val says = mutableMapOf<String, (Boolean) -> Unit>()
        val reaches = mutableMapOf<String, (Boolean) -> Unit>()
        ListeningService.listen = { _, ear, hears, reach -> says[ear.paired.key] = hears; reaches[ear.paired.key] = reach; awaitCancellation() }
        for (n in 1..2) listensTo(paired(n))
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { reaches.size == 2 }
        fun standing() = words(shadowOf(notices).getNotification(Notices.STANDING)).single()
        fun reach(n: Int, isIt: Boolean): String { reaches.getValue("acts-$n")(isIt); return standing() }
        assertEquals("A computer cannot be reached now", reach(1, false))
        assertEquals("Not listening: computer unreachable", reach(2, false))
        assertNull("it is no alert", alert())
        assertEquals("A computer cannot be reached now", reach(2, true))
        says.getValue("acts-2")(true)
        assertEquals("Listens: an agent waits for you", standing())
        assertEquals("nor when the line to her is gone too", "Listens: an agent waits for you", reach(2, false))
        assertEquals("Listens: an agent waits for you", reach(2, true))
        says.getValue("acts-2")(false)
        assertEquals("A computer cannot be reached now", standing())
        listening.forget("acts-1")
        service.startCommand(0, 2)
        until { standing() == "Listens whether an agent needs you" }
        assertEquals("the only one is all of them", "Not listening: computer unreachable", reach(2, false))
        service.destroy()
    }

    /** Two are listened to, and the first one ends it when the test says so. */
    private var end = CompletableDeferred<Unit>()
    private fun listensToTwo(): ServiceController<ListeningService> {
        ListeningService.listen = { _, ear, _, _ -> if (ear.paired.key == "acts-1") end.await() else awaitCancellation() }
        for (n in 1..2) listensTo(paired(n))
        return Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
    }
    private fun standing() = shadowOf(notices).getNotification(Notices.STANDING)?.let(::words).orEmpty()
    private val listens = "Listens whether an agent needs you"
    private val gone = "A computer sends no more alerts"

    /** The other one is listened to as before, so the service goes on, and the person would wait for alerts that never come. */
    @Test fun theQuietNoticeSaysThatAlertsHaveEnded() {
        val service = listensToTwo()
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertEquals(setOf(listens), words(shadowOf(service.get()).lastForegroundNotification))
        end.complete(Unit)
        until { listening.state("acts-1") == Listening.State.ENDED && standing().size == 2 }
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertEquals("and names no computer", setOf(listens, gone), standing())
        assertEquals("no second notice and no alert", listOf(Notices.LISTENS), shadowOf(notices).allNotifications.map { it.channelId })
        QuietHour(app).begin()
        service.startCommand(0, 2)
        assertTrue("the quiet hour is said beside it", words(shadowOf(service.get()).lastForegroundNotification).any { it.startsWith("$gone\nQuiet until ") })
        QuietHour(app).end()
        // The person switches it on again.
        end = CompletableDeferred()
        listensTo(computers.all().single { it.key == "acts-1" })
        service.startCommand(0, 3)
        until { standing() == setOf(listens) }
        service.destroy()
    }

    /** The app was closed when it ended, and the phone has been started again since. */
    @Test fun whatHasEndedIsStillSaidAfterAStart() {
        for (n in 1..3) listensTo(paired(n))
        for (n in listOf(1, 3)) listening.end("acts-$n")
        ListeningService.listen = { _, _, _, _ -> awaitCancellation() }
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { standing().size == 2 }
        assertEquals("one sentence for two of them", setOf(listens, gone), standing())
        service.destroy()
    }

    /** Whoever wants no alerts from there any more need not carry the line about it. Its page goes on saying what is so. */
    @Test fun whoeverHasSeenItsPageHasHeardOfTheEnd() {
        val (first, second) = (1..2).map(::paired).onEach(::listensTo)
        listening.end(first.key)
        ListeningService.listen = { _, _, _, _ -> awaitCancellation() }
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { standing().size == 2 }
        val page = mutableStateOf(switch(second))
        screen.setContent { HiveTheme { AlertsPage(page.value) {} } }
        until { page.value.isOn }
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertEquals("the page of another computer says nothing of it", emptyList<Boolean>(), woken)
        page.value = switch(first)
        until { there("The computer has ended the alerts for this phone. You can switch them on again.") }
        until { woken.isNotEmpty() }
        service.startCommand(0, 2)
        until { standing() == setOf(listens) }
        assertEquals("the page still says it", Listening.State.ENDED, listening.state(first.key))
        assertEquals("and asks the service once", listOf(true), woken)
        service.destroy()
    }

    /** The last word of a service that has nobody to listen to any more. It is no line of the quiet notice, which goes with the service. */
    private fun lastWords() = shadowOf(notices).allNotifications.filter { "${it.extras.getCharSequence(Notification.EXTRA_TITLE)}" == gone }
    private fun listensUntilTheyEnd(vararg all: PairedComputer) {
        ListeningService.listen = { _, _, _, _ -> end.await() }
        all.forEach(::listensTo)
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertEquals("nothing has ended yet", 0, lastWords().size)
        end.complete(Unit)
        until { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
        assertEquals("one sentence, for two of them too", 1, lastWords().size)
    }

    /** With one computer the quiet notice goes at the end, and the person would wait for alerts that never come. */
    @Test fun whoeverHasOneComputerIsToldThatItHasEnded() {
        listensUntilTheyEnd(paired(1))
        val last = lastWords().single()
        assertEquals("it names no computer", setOf(gone), words(last))
        assertEquals("without a sound", NotificationManager.IMPORTANCE_LOW, notices.getNotificationChannel(last.channelId).importance)
        assertEquals("nobody listens, so it can be wiped away", 0, last.flags and Notification.FLAG_ONGOING_EVENT)
        assertEquals("it leads to the page of the alerts", Touch.From.ENDED, Touch.of(shadowOf(last.contentIntent).savedIntent)!!.from)
        assertNull(alert())
        // Each start of the app lets the service look, or end.
        Listening.wake(app, false)
        assertEquals("it stays until it is read", 1, lastWords().size)
        notices.cancelAll()
        Listening.wake(app, false)
        assertEquals("wiped away is not said twice", 0, lastWords().size)
    }

    /** It makes no sound, so the hour has nothing to hold back, and nobody is left who would say it later. */
    @Test fun theEndIsSaidInAQuietHourToo() {
        QuietHour(app).begin()
        try {
            listensUntilTheyEnd(paired(1))
            assertEquals(setOf(gone), words(lastWords().single()))
        } finally { QuietHour(app).end() }
    }

    @Test fun whatIsReadOnItsPageIsNotSaidOutside() {
        val (first, second) = (1..2).map(::paired)
        listensUntilTheyEnd(first, second)
        fun page(one: PairedComputer) = AlertSwitch(one.key, listening, MainScope(), { answer() }) { Listening.wake(app, it) }
        val shown = mutableStateOf(page(first))
        screen.setContent { HiveTheme { AlertsPage(shown.value) {} } }
        until { listening.ended() == setOf(second.key) }
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
        assertEquals("nobody has read of the other one", 1, lastWords().size)
        shown.value = page(second)
        until { lastWords().isEmpty() }
        assertEquals("the page still says it", Listening.State.ENDED, listening.state(second.key))
    }

    /** From then on the quiet notice says it, and one of them is enough. */
    @Test fun whoeverListensAgainHasOneNotice() {
        val (first, second) = (1..2).map(::paired)
        listensUntilTheyEnd(first, second)
        ListeningService.listen = { _, _, _, _ -> awaitCancellation() }
        listensTo(first)
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { standing() == setOf(listens, gone) && lastWords().isEmpty() }
        service.destroy()
    }

    /** The standing notice said it of the first one, and goes when the person switches off the other. They know of that one alone. */
    @Test fun whoeverSwitchesOffTheOtherOneIsStillTold() {
        val (first, second) = (1..2).map(::paired).onEach(::listensTo)
        listening.end(first.key)
        assertTrue(Listening.wake(app, true))
        listening.forget(second.key)
        Listening.wake(app, false)
        assertEquals(setOf(gone), words(lastWords().single()))
        // Android has ended the service by now. That of the test goes on until it is told.
        shadowOf(app).clearStartedServices()
        Listening.wake(app, false)
        assertEquals("it stays until it is read", 1, lastWords().size)
        notices.cancelAll()
        Listening.wake(app, false)
        assertEquals("wiped away is not said twice", 0, lastWords().size)
    }

    /** The pairing is gone, and what was to be read with it. */
    @Test fun nothingIsSaidOfAComputerThatIsGone() {
        val one = paired(1)
        listensUntilTheyEnd(one)
        assertTrue(computers.forget(one))
        listening.sweep()
        Listening.wake(app, listening.isAny)
        assertEquals(0, lastWords().size)
    }

    @Test fun theStartOfThePhoneIsHeardOnlyWithAlerts() {
        assertFalse(hearsOfTheStart())
        Listening.wake(app, true)
        assertTrue(hearsOfTheStart())
        Listening.wake(app, false)
        assertFalse(hearsOfTheStart())
        // The computer ends it while the app is closed.
        ListeningService.listen = { _, _, _, _ -> }
        listensTo(paired(1))
        Listening.wake(app, true)
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { shadowOf(service.get()).isStoppedBySelf }
        assertFalse(hearsOfTheStart())
        service.destroy()
    }

    /** The app learns where somebody waits from the open calls, and never from the alert. */
    @Test fun theAppKnowsWhereSomebodyWaits() {
        val says = mutableMapOf<String, (Boolean) -> Unit>()
        ListeningService.listen = { _, ear, hears, _ -> says[ear.paired.key] = hears; awaitCancellation() }
        for (n in 1..2) listensTo(paired(n))
        val service = Robolectric.buildService(ListeningService::class.java).create().startCommand(0, 1)
        until { says.size == 2 }
        says.getValue("acts-2")(true)
        says.getValue("acts-1")(true)
        assertEquals("the first one first", listOf("acts-2", "acts-1"), Listening.waiting)
        says.getValue("acts-2")(false)
        assertEquals(listOf("acts-1"), Listening.waiting)
        Listening.heardMs["acts-1"] = 1
        service.destroy()
        assertEquals("what nobody listens to is not known", emptyList<String>() to 0, Listening.waiting to Listening.heardMs.size)
    }

    /** It is the phone's own, by the way of a real one, and it never says that the computer has sent it. */
    @Test fun aTrialIsOfThePhone() {
        val one = paired(1)
        val switch = switch(one)
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        screen.onNodeWithText("Send a test alert").assertDoesNotExist()
        switch.turned(true)
        asked.clear()
        fun has(text: String) = screen.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        until { has("This phone has not heard the computer yet") }
        Listening.heardMs[one.key] = SystemClock.elapsedRealtime() - 125_000
        until { has("This phone heard the computer 2 minutes ago.") }
        Listening.heardMs[one.key] = SystemClock.elapsedRealtime()
        until { has("less than a minute ago") }
        screen.onNodeWithText("Send a test alert").performScrollTo().performClick()
        until { has("This phone shows it now.") }
        val trial = shadowOf(notices).getNotification(Notices.TRIAL)
        assertEquals(setOf("A test alert from this phone", "An alert comes like this. This phone made it by itself; your computer has sent nothing."), words(trial))
        assertEquals("by the way of a real one", Notices.WAITS, trial.channelId)
        assertEquals("and it leads to nobody", null to null, Touch.of(shadowOf(trial.contentIntent).savedIntent) to alert())
        assertEquals("nobody asked the computer", 0, asked.size)
        notices.cancelAll()
        assertFalse(has("Quiet until"))
        val hour = QuietHour(app)
        hour.begin()
        until { has("No alert comes before that. A test alert still does.") }
        screen.onNodeWithText("Send a test alert").performScrollTo().performClick()
        until { shadowOf(notices).getNotification(Notices.TRIAL) != null }
        assertNull("a trial brings no alert", shadowOf(notices).getNotification(Notices.ALERT))
        hour.end()
        until { !has("Quiet until") }
        notices.cancelAll()
        shadowOf(notices).setNotificationsEnabled(false)
        Listening.heardMs.clear()
    }

    /** The person has switched them off in the settings of the phone: a trial that does not come must not be called one that did. */
    @Test fun aTrialThatDoesNotComeSaysWhatToDo() {
        val switch = switch(paired(1))
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        switch.turned(true)
        // Robolectric shows what is posted also where nothing is allowed, but not one more than Android takes.
        shadowOf(notices).setEnforceMaxNotificationLimit(true)
        repeat(25) { notices.notify(5_000 + it, Notification.Builder(app, Notices.WAITS).setSmallIcon(R.drawable.ic_hand).build()) }
        try {
            until { there("Send a test alert") }
            screen.onNodeWithText("Send a test alert").performScrollTo().performClick()
            fun word() = screen.onAllNodes(hasTestTag("trial-word")).fetchSemanticsNodes().singleOrNull()?.config?.get(SemanticsProperties.Text)?.single()?.text
            until { word() != null }
            assertNull("or this shows nothing", shadowOf(notices).getNotification(Notices.TRIAL))
            assertEquals("nothing came", "This phone does not show it. Allow the alerts of this app in the settings of the phone.", word())
        } finally { shadowOf(notices).setEnforceMaxNotificationLimit(false); notices.cancelAll() }
    }

    // ---- the switch

    private val asked = mutableListOf<Call>()
    private var answer: () -> Answer = { Answer(200, """{"version":2,"listens":true}""".toByteArray()) }
    private val woken = mutableListOf<Boolean>()
    /** What the page reads beside the switch: for whom the computer sends alerts on. An older one does not know the call. */
    private var passes: (Call) -> Answer = { Answer(404, """{"version":2,"error":"not_found"}""".toByteArray()) }
    private fun switch(one: PairedComputer) = AlertSwitch(one.key, listening, MainScope(), { if (it.path.startsWith("/v2/pass")) passes(it) else { asked += it; answer() } }) { woken += it }
    private fun AlertSwitch.turned(on: Boolean) { turn(on); until { !isBusy } }

    @Test fun theSwitchGoesBackWhenTheComputerDoesNotTakeIt() {
        val one = paired(1)
        val switch = switch(one)
        val noes = listOf(
            R.string.alerts_need_newer_host to { Answer(404, """{"version":1,"error":"not_found"}""".toByteArray()) },
            R.string.alerts_not_switched to { Answer(503, """{"version":2,"error":"busy"}""".toByteArray()) },
            R.string.alerts_not_switched to { Answer(200, """{"version":2,"listens":false}""".toByteArray()) },
            R.string.computer_does_not_answer to { throw NoAnswer(NoAnswer.Why.NOT_SENT) },
        )
        for ((word, no) in noes) {
            answer = no
            switch.turned(true)
            assertEquals(word to false, switch.word to switch.isOn)
            assertTrue("no key stays that the person does not know of", keys.pairs.isEmpty() && kept.all.isEmpty())
        }
        assertEquals(listOf(false, false, false, false), woken)
        assertEquals("whoever has said no is not told off", List(4) { "/v2/listen/on" }, asked.map { it.path })
    }

    /** The computer may have taken the key before the line broke, and would go on saying that this phone listens. */
    @Test fun aLostYesIsTakenBackOnce() {
        val one = paired(1)
        val switch = switch(one)
        val lost: () -> Answer = { throw NoAnswer(NoAnswer.Why.LINE) }
        val odd = { Answer(200, """{"version":2}""".toByteArray()) }
        val off = { Answer(200, """{"version":2,"listens":false}""".toByteArray()) }
        for ((yes, no, word) in listOf(Triple(lost, off, R.string.alerts_not_switched), Triple(odd, off, R.string.alerts_not_switched), Triple(lost, lost, R.string.computer_may_list_it))) {
            asked.clear()
            answer = { if (asked.size == 1) yes() else { assertTrue("the half here goes first", keys.pairs.isEmpty()); no() } }
            switch.turned(true)
            assertEquals(false to word, switch.isOn to switch.word)
            assertEquals("once, also when that is lost too", listOf("/v2/listen/on", "/v2/listen/off"), asked.map { it.path })
            assertTrue(kept.all.isEmpty())
        }
        answer = { Answer(200, """{"version":2,"listens":true}""".toByteArray()) }
        switch.turned(true)
        assertEquals("the next try is as every other", true to null, switch.isOn to switch.word)
    }

    /** A second tap was taken, and nothing came of it. */
    @Test fun whileItsCallIsOnTheWayTheSwitchTakesNoTouch() {
        val one = paired(1)
        val comes = CompletableDeferred<Unit>()
        val switch = AlertSwitch(one.key, listening, MainScope(), { if (it.path.startsWith("/v2/pass")) passes(it) else { asked += it; comes.await(); answer() } }) { woken += it }
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        fun toggle() = screen.onNodeWithText("Tell me when an agent needs me")
        toggle().assertIsEnabled().performClick()
        until { asked.size == 1 }
        toggle().assertIsOn().assertIsNotEnabled().performClick()
        screen.waitForIdle()
        toggle().assertIsOn()
        comes.complete(Unit)
        until { !switch.isBusy }
        toggle().assertIsOn().assertIsEnabled()
        assertEquals(listOf("/v2/listen/on"), asked.map { it.path })
    }

    @Test fun offIsOffWithTheComputerOutOfReach() {
        val one = paired(1)
        val switch = switch(one)
        switch.turned(true)
        assertEquals(true to null, switch.isOn to switch.word)
        answer = { assertTrue("the half here goes first", keys.pairs.isEmpty()); throw NoAnswer(NoAnswer.Why.NOT_SENT) }
        switch.turned(false)
        assertEquals(false to R.string.computer_not_told, switch.isOn to switch.word)
        assertEquals(listOf("/v2/listen/on", "/v2/listen/off"), asked.map { it.path })
        assertFalse(woken.last())
    }

    /** Unpaired while the answer was on its way. */
    @Test fun aLateYesDoesNotListenForAComputerThatIsGone() {
        val one = paired(1)
        val switch = switch(one)
        answer = { computers.forget(one); listening.sweep(); Answer(200, """{"version":2,"listens":true}""".toByteArray()) }
        switch.turned(true)
        assertFalse(switch.isOn)
        assertTrue(keys.pairs.isEmpty() && kept.all.isEmpty())
    }

    // ---- for whom the computer sends alerts on

    private fun row(id: Int, name: String, phone: String, isMine: Boolean = false, of: String = "b") =
        """{"id":"${"$id".repeat(16)}","for":"${of.repeat(64)}","name":"$name","phone":"$phone","mine":$isMine,"since_ms":1,"used_ms":null}"""
    private val both = listOf(row(1, "garden-pc", "Bee's iPhone"), row(2, "shelf", "My iPhone", isMine = true))
    private fun list(rows: List<String>) = Answer(200, """{"version":2,"passes_for":[${rows.joinToString()}]}""".toByteArray())
    private val ended = Answer(200, """{"version":2,"result":"ended"}""".toByteArray())
    private fun there(text: String) = screen.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test fun eachEndIsAskedAboutOnceAndNamesTheOtherPhone() {
        var rows = both
        val told = mutableListOf<String>()
        passes = { if (it.method == "GET") list(rows) else { told += String(it.body); rows = rows.drop(1); ended } }
        val switch = switch(paired(1))
        val question = "Stop passing on the alerts of garden-pc?"
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        until { there("Passes on alerts for") }
        assertEquals("only what goes to another phone names one", listOf(true, false), listOf("Bee's iPhone", "My iPhone").map { there("For another phone: $it") })
        fun taps(name: String) = screen.onNodeWithContentDescription("Stop passing on the alerts of $name").performScrollTo().performClick()
        taps("garden-pc")
        until { there(question) }
        screen.onNodeWithText("They go to another phone: Bee's iPhone. That phone shows that they were ended only when its Alerts page is opened.").assertExists()
        screen.onNodeWithText("Cancel").performClick()
        until { !there(question) }
        assertEquals("the first tap only asks", 0, told.size)
        taps("shelf")
        until { there("Stop passing on the alerts of shelf?") }
        screen.onNodeWithText("They go to another phone", substring = true).assertDoesNotExist()
        screen.onNodeWithText("Cancel").performClick()
        until { !there("Stop passing on the alerts of shelf?") }
        taps("garden-pc")
        until { there(question) }
        screen.activityRule.scenario.goesAndComesBack()
        until { !there(question) }
        taps("garden-pc")
        until { there(question) }
        val yes = screen.onNode(hasText("End") and hasAnyAncestor(isDialog()))
        yes.performClick()
        assertTrue("the second tap of a thumb", there(question))
        screen.mainClock.advanceTimeBy(700)
        yes.performClick()
        until { !there("garden-pc") }
        assertEquals("the row that was meant, and once", listOf("""{"id":"1111111111111111"}"""), told)
        assertTrue("the other one stays", there("shelf"))
        assertEquals("the switch of this phone has nothing to do with it", 0, asked.size)
    }

    /** Two computers can be called the same. The person has to see which one they end. */
    @Test fun twoOfOneNameCanBeToldApart() {
        passes = { list(listOf(row(1, "garden-pc", "My iPhone", isMine = true), row(2, "Garden-PC", "My iPhone", isMine = true, of = "c"), row(3, "shelf", "My iPhone", isMine = true), row(4, "shelf", "Bee's iPhone"))) }
        screen.setContent { HiveTheme { AlertsPage(switch(paired(1))) {} } }
        until { there("Passes on alerts for") }
        assertEquals(listOf(true, true, false), listOf("garden-pc · bbbbbbbb", "Garden-PC · cccccccc", "garden-pc").map(::there))
        assertEquals("one computer for two phones is one", 2, screen.onAllNodes(hasText("shelf")).fetchSemanticsNodes().size)
        screen.onNodeWithContentDescription("Stop passing on the alerts of Garden-PC · cccccccc").performScrollTo().performClick()
        until { there("Stop passing on the alerts of Garden-PC · cccccccc?") }
    }

    @Test fun whereNothingIsSentOnThePageSaysNothingOfIt() {
        val switch = switch(paired(1))
        for (says in listOf<(Call) -> Answer>(passes, { list(emptyList()) }, { throw NoAnswer(NoAnswer.Why.LINE) })) {
            var calls = 0
            passes = { calls++; says(it) }
            switch.passed.read()
            until { calls == 1 }
            // The call is out. What its answer would bring has a moment to come.
            repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); Thread.sleep(5) }
            assertEquals(emptyList<Any>() to null, switch.passed.all to switch.passed.word)
        }
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        screen.waitForIdle()
        assertFalse(there("Passes on alerts for"))
    }

    /** A silent computer has neither ended anything nor taken anything off its list. */
    @Test fun aLostWordIsNoEnd() {
        passes = { list(both) }
        val passed = switch(paired(1)).passed
        passed.read()
        until { passed.all.size == 2 }
        val lost: () -> Answer = { throw NoAnswer(NoAnswer.Why.LINE) }
        fun ends(end: () -> Answer, now: () -> Answer): Pair<List<String>, Int?> {
            passes = { if (it.method == "GET") now() else end() }
            passed.end(passed.all.first())
            until { !passed.isBusy }
            return passed.all.map { it.name } to passed.word
        }
        val stay = listOf("garden-pc", "shelf")
        assertEquals("nobody knows", stay to R.string.computer_does_not_answer, ends(lost, lost))
        assertEquals("the list says that it still stands there", stay to R.string.computer_does_not_answer, ends(lost) { list(both) })
        assertEquals(stay to R.string.the_computer_does_not_allow_it, ends({ Answer(400, """{"version":2,"error":"bad_request"}""".toByteArray()) }, lost))
        assertEquals("the word was lost, and the list says that it is done", listOf("shelf") to null, ends(lost) { list(both.drop(1)) })
        assertEquals("a certain end needs no second word", emptyList<String>() to null, ends({ ended }, lost))
    }

    /** The app found that the phone may not show them. The person allows them in the settings and comes back. */
    @Test fun thatTheyAreNotAllowedIsSaidAsLongAsItIsSo() {
        val switch = switch(paired(1))
        val (isNotAllowed, settings) = listOf(R.string.alerts_not_allowed, R.string.open_phone_settings).map(app::getString)
        shadowOf(notices).setNotificationsEnabled(false)
        switch.cannot(R.string.alerts_not_allowed)
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        until { there(isNotAllowed) }
        assertTrue("with the way there", there(settings))
        shadowOf(notices).setNotificationsEnabled(true)
        screen.activityRule.scenario.run { moveToState(Lifecycle.State.STARTED); moveToState(Lifecycle.State.RESUMED) }
        until { !there(isNotAllowed) }
        assertFalse(there(settings))
        assertEquals("nothing goes on by itself", false to 0, switch.isOn to asked.size)
    }

    /** The person allows the alerts in the settings and comes back. What a trial has found before that is no longer so. */
    @Test fun aTrialThatWasNotShownIsForgottenAtTheReturn() {
        val switch = switch(paired(1))
        val notShown = "This phone does not show it. Allow the alerts of this app in the settings of the phone."
        /** Robolectric shows what is posted also where nothing is allowed, but not one more than Android takes. */
        fun allows(isSo: Boolean) {
            notices.cancelAll()
            shadowOf(notices).setNotificationsEnabled(isSo)
            shadowOf(notices).setEnforceMaxNotificationLimit(!isSo)
            if (!isSo) repeat(25) { notices.notify(5_000 + it, Notification.Builder(app, Notices.WAITS).setSmallIcon(R.drawable.ic_hand).build()) }
        }
        fun tries() = screen.onNodeWithText("Send a test alert").performScrollTo().performClick()
        fun returns(meanwhile: () -> Unit) {
            screen.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            meanwhile()
            screen.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            screen.waitForIdle()
        }
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        switch.turned(true)
        allows(false)
        until { there("Send a test alert") }
        tries()
        until { there(notShown) }
        returns { allows(true) }
        assertFalse("they are allowed now", there(notShown))
        allows(false)
        tries()
        screen.mainClock.advanceTimeBy(500)
        returns { allows(true) }
        screen.mainClock.advanceTimeBy(5_000)
        assertFalse("one that was still under way", there(notShown))
        tries()
        val shown = "This phone shows it now."
        fun has(text: String) = screen.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        until { has(shown) }
        returns {}
        assertTrue("what was shown was shown", has(shown))
    }

    @Test fun thePageAsksForNothingBeforeThePersonWantsIt() {
        val switch = switch(paired(1))
        shadowOf(notices).setNotificationsEnabled(false)
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        fun toggle() = screen.onNodeWithText("Tell me when an agent needs me")
        toggle().assertIsOff()
        screen.onNodeWithText("Alerts are not allowed for this app.", substring = true).assertDoesNotExist()
        assertNull(shadowOf(screen.activity).lastRequestedPermission)
        toggle().performClick()
        screen.waitForIdle()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(screen.activity).lastRequestedPermission.requestedPermissions.toList())
        // A call that is on its way would come later.
        until { !switch.isBusy }
        assertEquals("nothing is switched on before the yes", 0, asked.size)
        shadowOf(notices).setNotificationsEnabled(true)
        toggle().performClick()
        until { switch.isOn && !switch.isBusy }
        toggle().assertIsOn()
        assertEquals(listOf("/v2/listen/on"), asked.map { it.path })
        shadowOf(notices).setNotificationsEnabled(false)
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        until { screen.onAllNodes(androidx.compose.ui.test.hasText("Alerts are not allowed for this app.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Open the settings of the phone").assertExists()
    }

    /** The battery of this phone is set so that the app does nothing while it is closed. Android takes the service away then, and tells nobody. */
    @Test fun aRestrictedAppSaysThatNoAlertCanCome() {
        val phone = shadowOf(app.getSystemService(ActivityManager::class.java))
        val switch = switch(paired(1))
        val restricted = "No alert can come while the app is closed: the battery settings of this phone restrict it."
        phone.setBackgroundRestricted(true)
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        screen.waitForIdle()
        assertFalse("nobody wants alerts here", there(restricted))
        switch.turned(true)
        Listening.heardMs[switch.pairing] = SystemClock.elapsedRealtime()
        until { there(restricted) }
        // While the page is open all of this works, and it would sound as if all were well.
        assertFalse("a trial would come", there("Send a test alert"))
        screen.onNodeWithTag("heard").assertDoesNotExist()
        screen.onNodeWithText("Open the settings of the phone").performScrollTo().performClick()
        val settings = shadowOf(screen.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS to "package:${app.packageName}", settings.action to settings.dataString)
        // The person lifts it there and comes back.
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        phone.setBackgroundRestricted(false)
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        until { !there(restricted) }
        screen.onNodeWithText("Open the settings of the phone").assertDoesNotExist()
        assertTrue(there("Send a test alert"))
        Listening.heardMs.clear()
    }

    /** The promise hangs on the listening and not on its notice, which can be wiped away from Android 14 on (the walk of 24 December). */
    @Test fun theNoticeCanBeWipedAwayAndThePageSaysSo() = saysThatItCanBeWipedAway(true)
    @Test @Config(sdk = [Build.VERSION_CODES.S]) fun onAnOlderPhoneTheNoticeStandsFast() = saysThatItCanBeWipedAway(false)
    private fun saysThatItCanBeWipedAway(isSo: Boolean) {
        val switch = switch(paired(1))
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        screen.waitForIdle()
        assertTrue(there("While this app listens and the phone reaches your computer, you hear that an agent waits."))
        assertEquals(isSo, there("You can wipe the quiet notice away. This app listens on."))
    }

    /** Some phones have no page for one app. */
    @Test fun withoutAPageForTheAppTheSettingsOpen() {
        shadowOf(app.getSystemService(ActivityManager::class.java)).setBackgroundRestricted(true)
        val switch = switch(paired(1))
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        switch.turned(true)
        val all = ComponentName("com.example.settings", "com.example.settings.All")
        shadowOf(app.packageManager).addActivityIfNotPresent(all)
        shadowOf(app.packageManager).addIntentFilterForActivity(all, IntentFilter(Settings.ACTION_SETTINGS).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        shadowOf(app).checkActivities(true)
        until { there("Open the settings of the phone") }
        screen.onNodeWithText("Open the settings of the phone").performScrollTo().performClick()
        assertEquals(Settings.ACTION_SETTINGS, shadowOf(screen.activity).nextStartedActivity.action)
    }

    /** The app may say something, and its alerts may not: the switch alone would promise what never comes. */
    @Test fun aChannelThatIsSwitchedOffIsSaid() {
        val switch = switch(paired(1))
        val off = "No alert can come: “Alerts” is switched off for this app in the settings of the phone."
        Notices(app)
        val channel = notices.getNotificationChannel(Notices.WAITS)
        channel.importance = NotificationManager.IMPORTANCE_NONE
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        screen.waitForIdle()
        assertFalse("nobody wants alerts here", there(off))
        switch.turned(true)
        until { there(off) }
        screen.onNodeWithText("Tell me when an agent needs me").assertIsOn()
        screen.onNodeWithText("Open the settings of the phone").performScrollTo().performClick()
        val settings = shadowOf(screen.activity).nextStartedActivity
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settings.action)
        assertEquals("exactly this channel", app.packageName to Notices.WAITS, settings.getStringExtra(Settings.EXTRA_APP_PACKAGE) to settings.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        // The person switches it on there and comes back.
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        channel.importance = NotificationManager.IMPORTANCE_HIGH
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        until { !there(off) }
        screen.onNodeWithText("Open the settings of the phone").assertDoesNotExist()
        // With the whole app switched off the one channel is not the thing to look at.
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        channel.importance = NotificationManager.IMPORTANCE_NONE
        shadowOf(notices).setNotificationsEnabled(false)
        screen.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        until { screen.onAllNodes(hasText("Alerts are not allowed for this app.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        assertFalse(there(off))
        screen.onNodeWithText("Open the settings of the phone").performScrollTo().performClick()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(screen.activity).nextStartedActivity.action)
    }
}
