package io.github.umitkacar.kovanz.alerts

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.umitkacar.kovanz.HiveTheme
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.contract.Call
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
    private fun until(isTrue: () -> Boolean) = screen.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)); screen.waitForIdle(); isTrue() }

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
            val ears = Ears(CoroutineScope(Dispatchers.Unconfined + Job()), { _, hears, _ -> hears(true); awaitCancellation() }, {}, {}) { if (it) Notices(app).alert() else Notices(app).clear() }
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
        val ears = Ears(CoroutineScope(Dispatchers.Unconfined + Job()), { ear, hears, _ -> says[ear.paired.key] = hears; awaitCancellation() }, {}, {}) { shown += it }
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
        screen.onNodeWithText("Send a trial").assertDoesNotExist()
        switch.turned(true)
        asked.clear()
        fun has(text: String) = screen.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        until { has("This phone has not heard the computer yet") }
        Listening.heardMs[one.key] = SystemClock.elapsedRealtime() - 125_000
        until { has("This phone heard the computer 2 minutes ago.") }
        Listening.heardMs[one.key] = SystemClock.elapsedRealtime()
        until { has("less than a minute ago") }
        screen.onNodeWithText("Send a trial").performScrollTo().performClick()
        until { has("This phone shows it now.") }
        val trial = shadowOf(notices).getNotification(Notices.TRIAL)
        assertEquals(setOf("A trial of this phone", "An alert comes like this. This phone made it by itself; your computer has sent nothing."), words(trial))
        assertEquals("by the way of a real one", Notices.WAITS, trial.channelId)
        assertEquals("and it leads to nobody", null to null, Touch.of(shadowOf(trial.contentIntent).savedIntent) to alert())
        assertEquals("nobody asked the computer", 0, asked.size)
        notices.cancelAll()
        assertFalse(has("Quiet until"))
        val hour = QuietHour(app)
        hour.begin()
        until { has("No alert comes before that. A trial still does.") }
        screen.onNodeWithText("Send a trial").performScrollTo().performClick()
        until { shadowOf(notices).getNotification(Notices.TRIAL) != null }
        assertNull("a trial brings no alert", shadowOf(notices).getNotification(Notices.ALERT))
        hour.end()
        until { !has("Quiet until") }
        notices.cancelAll()
        shadowOf(notices).setNotificationsEnabled(false)
        Listening.heardMs.clear()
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
        val question = "End the alerts of garden-pc?"
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        until { there("Sends alerts on for") }
        assertEquals("only what goes to another phone names one", listOf(true, false), listOf("Bee's iPhone", "My iPhone").map { there("For another phone: $it") })
        fun taps(name: String) = screen.onNodeWithContentDescription("End the alerts of $name").performScrollTo().performClick()
        taps("garden-pc")
        until { there(question) }
        screen.onNodeWithText("They go to another phone: Bee's iPhone. That phone shows it only when its Alerts page is opened.").assertExists()
        screen.onNodeWithText("Cancel").performClick()
        until { !there(question) }
        assertEquals("the first tap only asks", 0, told.size)
        taps("shelf")
        until { there("End the alerts of shelf?") }
        screen.onNodeWithText("They go to another phone", substring = true).assertDoesNotExist()
        screen.onNodeWithText("Cancel").performClick()
        until { !there("End the alerts of shelf?") }
        taps("garden-pc")
        until { there(question) }
        screen.onNode(hasText("End") and hasAnyAncestor(isDialog())).performClick()
        until { !there("garden-pc") }
        assertEquals("the row that was meant, and once", listOf("""{"id":"1111111111111111"}"""), told)
        assertTrue("the other one stays", there("shelf"))
        assertEquals("the switch of this phone has nothing to do with it", 0, asked.size)
    }

    /** Two computers can be called the same. The person has to see which one they end. */
    @Test fun twoOfOneNameCanBeToldApart() {
        passes = { list(listOf(row(1, "garden-pc", "My iPhone", isMine = true), row(2, "Garden-PC", "My iPhone", isMine = true, of = "c"), row(3, "shelf", "My iPhone", isMine = true), row(4, "shelf", "Bee's iPhone"))) }
        screen.setContent { HiveTheme { AlertsPage(switch(paired(1))) {} } }
        until { there("Sends alerts on for") }
        assertEquals(listOf(true, true, false), listOf("garden-pc · bbbbbbbb", "Garden-PC · cccccccc", "garden-pc").map(::there))
        assertEquals("one computer for two phones is one", 2, screen.onAllNodes(hasText("shelf")).fetchSemanticsNodes().size)
        screen.onNodeWithContentDescription("End the alerts of Garden-PC · cccccccc").performScrollTo().performClick()
        until { there("End the alerts of Garden-PC · cccccccc?") }
    }

    @Test fun whereNothingIsSentOnThePageSaysNothingOfIt() {
        val switch = switch(paired(1))
        for (says in listOf<(Call) -> Answer>(passes, { list(emptyList()) }, { throw NoAnswer(NoAnswer.Why.LINE) })) {
            var calls = 0
            passes = { calls++; says(it) }
            switch.passed.read()
            until { calls == 1 }
            assertEquals(emptyList<Any>() to null, switch.passed.all to switch.passed.word)
        }
        screen.setContent { HiveTheme { AlertsPage(switch) {} } }
        screen.waitForIdle()
        assertFalse(there("Sends alerts on for"))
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
}
