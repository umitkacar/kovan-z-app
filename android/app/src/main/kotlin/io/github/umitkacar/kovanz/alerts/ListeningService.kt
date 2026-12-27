package io.github.umitkacar.kovanz.alerts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.hourText
import io.github.umitkacar.kovanz.link.Listener
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.Touch
import io.github.umitkacar.kovanz.link.networks
import io.github.umitkacar.kovanz.outside.Board
import io.github.umitkacar.kovanz.settings.LanguageStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the quiet notice says. A line that is gone is said after a while ([Listener.Pauses]); until then the word of before stands. */
internal enum class Quiet(@StringRes val words: Int) {
    LISTENS(R.string.listens_for_agents),
    /** Stands before the two below: she waits, whoever else is out of reach. */
    WAITS(R.string.listens_and_one_waits),
    SOME_OUT(R.string.a_computer_out_of_reach),
    ALL_OUT(R.string.not_listening_out_of_reach),
}

/** The notices. None of them names a computer, an agent, a folder or an address, on whatever screen: the app says who, behind its door. */
internal class Notices(private val phone: Context) {
    /** Asked anew for each notice: the service lives for weeks. */
    private val texts: Context get() = LanguageStore(phone).speaks(phone)
    private val manager = phone.getSystemService(NotificationManager::class.java)
    private val hour = QuietHour(phone)

    init {
        manager.createNotificationChannels(listOf(
            NotificationChannel(LISTENS, texts.getString(R.string.listens_for_agents), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            NotificationChannel(WAITS, texts.getString(R.string.alerts), NotificationManager.IMPORTANCE_HIGH),
        ))
    }

    /** Stands as long as the phone listens, and follows without a sound. In a quiet hour it says until when, and before that when a computer has ended the alerts; then it leads to their page. */
    fun standing(quiet: Quiet): Notification {
        says = quiet
        val left = hour.leftMs()?.also(hour::callsAfter)
        val until = left?.let { texts.getString(R.string.quiet_until, hourText(texts, System.currentTimeMillis() + it)) }
        val gone = if (hasEnded) texts.getString(R.string.a_computer_sends_no_more_alerts) else null
        return notice(STANDING, LISTENS, quiet.words, if (gone == null) null else Touch.on(Touch.From.ENDED, phone)).setOngoing(true).setCategory(Notification.CATEGORY_SERVICE).setContentText(gone ?: until)
            .apply { if (gone != null && until != null) setStyle(Notification.BigTextStyle().bigText("$gone\n$until")) }.build()
    }
    fun stand(quiet: Quiet) = manager.notify(STANDING, standing(quiet))

    /** A computer sends no alerts any more, and the person has not heard of it yet. */
    fun ended(isSo: Boolean) { if (isSo != hasEnded) { hasEnded = isSo; says?.let(::stand) } }

    /**
     * The same words when nobody is left to listen to: the standing notice goes with the service. In its channel, so without a sound and in a
     * quiet hour too. It stays when it is touched, until the page has been read ([Listening.wake]), and whoever wipes it away has seen it.
     */
    fun last() = manager.notify(LAST, notice(LAST, LISTENS, R.string.a_computer_sends_no_more_alerts, Touch.on(Touch.From.ENDED, phone)).build())
    /** They have been read, or the standing notice says them again. */
    fun forgetLast() = manager.cancel(LAST)

    /**
     * It rings when it comes, and again for [isNew]: another one has begun to wait. Close behind a sound it stands there without one, and rings
     * when the pause is over. In a quiet hour it is owed until the end.
     */
    fun alert(isNew: Boolean = false) {
        pause.somebodyWaits()
        isOwed = hour.leftMs() != null
        if (isOwed) return
        val stands = stands()
        if (stands != null && !isNew) return put(isUpdate = true, rings = false, isHeld = stands.isHeld)
        val left = pause.leftMs()
        if (left != null) hour.calls(QuietHour.AGAIN, left) else pause.rang()
        put(isUpdate = stands != null, rings = left == null, isHeld = left != null)
    }

    private fun stands(): Notification? = manager.activeNotifications.firstOrNull { it.id == ALERT }?.notification
    /** It owes a sound, because somebody new came in the pause. The notice remembers that itself: it outlives the process, as the alarm does. */
    private val Notification.isHeld get() = extras.getBoolean(HELD)

    /**
     * One notice, with the same words each time. Android has no plain word for "without a sound": an update keeps silent when it may ring only
     * once, and one that is new here when it leaves the sound to the summary of a group, which does not exist.
     */
    private fun put(isUpdate: Boolean, rings: Boolean, isHeld: Boolean) = manager.notify(ALERT, notice(ALERT, WAITS, R.string.alert_needs_you, Touch.on(Touch.From.ALERT, phone))
        .setOnlyAlertOnce(!(isUpdate && rings)).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE).addAction(quietButton())
        .addExtras(Bundle().apply { putBoolean(HELD, isHeld) }).apply { if (!isUpdate && !rings) setGroup("silent").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }.build())

    /** The pause is over. Where nobody waits any more, or somebody has seen it, no such notice stands. */
    fun again() { if (stands()?.isHeld == true) alert(isNew = true) }

    /** Seen in the app: whoever comes next is heard at once. */
    fun clear() { nobody(); pause.ends() }
    /** Nobody waits any more. */
    fun nobody() { isOwed = false; pause.nobodyWaits(); manager.cancel(ALERT) }

    /** Before Android 12 the phone cannot ask for its unlocking here. */
    private fun quietButton() = Notification.Action.Builder(Icon.createWithResource(phone, R.drawable.ic_hexagon), texts.getString(R.string.quiet_for_an_hour), hour.intent(QuietHour.BEGINS))
        .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true) }.build()

    fun quiet() {
        hour.begin()
        clear()
        isOwed = true
        says?.let(::stand)
    }

    /** The hour is over: whoever still waits, and was not seen in the app, is said now. */
    fun over() {
        val now = says ?: return hour.end()
        if (hour.leftMs() == null) hour.end()
        stand(now)
        if (isOwed && !Listening.isAppInFront) alert()
    }

    /** What stands there says the same in the language of now, and nothing rings for it. The two channels have their names since this was made. */
    fun speakAnew() {
        says?.let(::stand)
        val stand = manager.activeNotifications.map { it.id }
        if (ALERT in stand) alert()
        if (LAST in stand) last()
    }

    /** Nobody listens any more. */
    fun end() { says = null; hasEnded = false; clear() }

    /** The phone's own notice, by the way of a real one, so that the person sees and hears how it comes. It says who has made it. */
    fun trial() = manager.notify(TRIAL, notice(TRIAL, WAITS, R.string.trial_of_this_phone).setContentText(texts.getString(R.string.trial_not_from_computer))
        .setStyle(Notification.BigTextStyle().bigText(texts.getString(R.string.trial_not_from_computer))).setAutoCancel(true).build())
    /** Whether the phone shows it now. */
    val showsTrial: Boolean get() = manager.activeNotifications.any { it.id == TRIAL }

    /**
     * [touch]: without one it opens the app as a tap on its sign does. Both go through its door, when it has one. Each has a group
     * of its own: Android lays those that have none under one head, and a touch there leads nowhere but into the app.
     */
    private fun notice(id: Int, channel: String, words: Int, touch: PendingIntent? = null) = Notification.Builder(phone, channel).setSmallIcon(R.drawable.ic_hexagon).setContentTitle(texts.getString(words)).setGroup("notice $id")
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(touch ?: PendingIntent.getActivity(phone, 0, Intent(phone, MainActivity::class.java).setAction(Intent.ACTION_MAIN), PendingIntent.FLAG_IMMUTABLE))

    companion object {
        const val STANDING = 1
        const val ALERT = 2
        const val TRIAL = 3
        const val LAST = 4
        const val LISTENS = "listens"
        const val WAITS = "waits"
        private const val HELD = "held"
        /** What the standing notice says, while it stands. */
        private var says: Quiet? = null
        private var hasEnded = false
        /** Somebody waits, and the quiet hour has kept the sound back. */
        private var isOwed = false
        private val pause = Pause(SystemClock::elapsedRealtime)
    }
}

/** Who waits where, out of all that this phone listens to. With three computers the person hears no more than with one. */
internal class Ears(private val scope: CoroutineScope, private val listen: suspend (Listening.Ear, hears: (Boolean) -> Unit, reaches: (Boolean) -> Unit) -> Unit, private val ended: suspend (String) -> Unit, private val stands: (Quiet) -> Unit, private val show: (waits: Boolean, isNew: Boolean) -> Unit) {
    private class Running(val paired: PairedComputer, val job: Job)
    private val running = mutableMapOf<String, Running>()
    private val waiting = mutableSetOf<String>()
    /** Where somebody waits, the first one first. */
    val calling: List<String> get() = waiting.toList()
    private val away = mutableSetOf<String>()

    /** These and no others. One that listens already goes on, unless its computer has other addresses now. */
    fun are(all: List<Listening.Ear>) {
        val wanted = all.associateBy { it.paired.key }
        for (gone in running.keys - wanted.keys) { running.remove(gone)?.job?.cancel(); away -= gone; hears(gone, false) }
        for ((pairing, ear) in wanted) if (running[pairing]?.paired != ear.paired) {
            running[pairing]?.job?.cancel()
            away -= pairing
            running[pairing] = Running(ear.paired, scope.launch {
                // The first word of a line says how it is: whoever began to wait before it is not known to be new. Each one behind it says that somebody has just begun to.
                var isNew = false
                listen(ear, { hears(pairing, it, isNew); isNew = true }) { if (it) away -= pairing else away += pairing; stands(quiet()) }
                ended(pairing)
            })
        }
        stands(quiet())
    }

    private fun quiet() = when {
        waiting.isNotEmpty() -> Quiet.WAITS
        away.isEmpty() -> Quiet.LISTENS
        away.size < running.size -> Quiet.SOME_OUT
        else -> Quiet.ALL_OUT
    }

    private fun hears(pairing: String, somebodyWaits: Boolean, isNew: Boolean = false) {
        val before = waiting.isNotEmpty()
        if (somebodyWaits) { waiting += pairing; show(true, isNew) } else if (waiting.remove(pairing) || !before) { if (waiting.isEmpty()) show(false, false) }
        stands(quiet())
    }
}

/**
 * Keeps the calls open while the app is closed. The person has switched it on, and its notice stands as long as it runs. It begins with
 * the switch, with the app, and after the first unlocking of a phone that was started again.
 */
class ListeningService : Service() {
    private val scope = MainScope()
    private val listening by lazy { Listening(this) }
    private val notices by lazy { Notices(this) }
    /** What the standing notice says now. */
    private var quiet = Quiet.LISTENS
    private val ears by lazy {
        Ears(scope, { ear, hears, reaches -> listen(this, ear, hears, reaches) }, { pairing ->
            withContext(Dispatchers.IO) { listening.end(pairing) }
            look()
        }, ::stands, ::tells)
    }

    /** The quiet notice tells everybody who looks. */
    private fun stands(now: Quiet) { Listening.waiting = ears.calling; if (now != quiet) { quiet = now; notices.stand(now) } }

    /** Whoever has the app before them sees it there and hears nothing, now or later. */
    private fun tells(waits: Boolean, isNew: Boolean) {
        if (!waits) notices.nobody() else if (!Listening.isAppInFront) notices.alert(isNew)
    }

    override fun onBind(intent: Intent): IBinder? = null

    /** The newest start. Android does not end the service for an older one, while the next is on its way. */
    private var start = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        start = startId
        try { startForeground(Notices.STANDING, notices.standing(quiet), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
        // Android does not let it begin now. The app begins it when it is opened next.
        catch (_: IllegalStateException) { stopSelf(); return START_NOT_STICKY }
        catch (_: SecurityException) { stopSelf(); return START_NOT_STICKY }
        scope.launch { look() }
        return START_STICKY
    }

    /** One look after the other: what an earlier one has read never counts after what a later one has. */
    private val files = Dispatchers.IO.limitedParallelism(1)

    private suspend fun look() {
        // Whoever switches it on while the files are read has a start of their own, and it does not end with this look.
        val mine = start
        val (all, isAny, ended) = withContext(files) { Triple(listening.ears(), listening.isAny, listening.ended()) }
        ears.are(all)
        ListensAgain.isWanted(this, isAny)
        if (all.isNotEmpty()) { notices.forgetLast(); return notices.ended(ended.isNotEmpty()) }
        // Asked in this moment: the page may have been read while the files were.
        if (listening.isUnread) notices.last()
        stopSelf(mine)
    }

    override fun onDestroy() {
        scope.cancel()
        notices.end()
        Listening.waiting = emptyList()
        Listening.heardMs.clear()
        super.onDestroy()
    }

    companion object {
        /** Another one only for a test that has no computer. */
        internal var listen: suspend (Context, Listening.Ear, hears: (Boolean) -> Unit, reaches: (Boolean) -> Unit) -> Unit = { context, ear, hears, reaches ->
            Listener(ear.paired, ear.open, heard = { Listening.heardMs[ear.paired.key] = SystemClock.elapsedRealtime(); Board.heard(context, ear.paired.key, it, Listening.isAppInFront) })
                .listen(networks(context), { if (!it) Board.unheard(context, ear.paired.key, Listening.isAppInFront); reaches(it) }, hears)
        }
    }
}

/**
 * The phone was started again and unlocked once, or the app is a newer one now. Before that nobody can read what is written down here.
 * It is switched off in the manifest: on a phone without alerts nothing of this app begins by itself.
 */
class ListensAgain : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (Listening(context).isAny) Listening.wake(context, true)
    }

    companion object {
        fun isWanted(context: Context, isIt: Boolean) {
            val here = ComponentName(context, ListensAgain::class.java)
            val state = if (isIt) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            if (context.packageManager.getComponentEnabledSetting(here) != state) context.packageManager.setComponentEnabledSetting(here, state, PackageManager.DONT_KILL_APP)
        }
    }
}
