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
import android.content.res.Configuration
import android.os.IBinder
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.link.Listener
import io.github.umitkacar.kovanz.link.PairedComputer
import io.github.umitkacar.kovanz.link.networks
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

/** The two notices. Neither names a computer, an agent, a folder or an address, on whatever screen: the app says who, behind its door. */
internal class Notices(context: Context) {
    // Before Android 13 the phone does not know which language the person chose in the app.
    private val phone: Context = LanguageStore(context).own?.let { context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(it) }) } ?: context
    private val manager = phone.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(listOf(
            NotificationChannel(LISTENS, phone.getString(R.string.listens_for_agents), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            NotificationChannel(WAITS, phone.getString(R.string.alerts), NotificationManager.IMPORTANCE_HIGH),
        ))
    }

    /** Stands as long as the phone listens, and follows without a sound. */
    fun standing(quiet: Quiet): Notification = notice(LISTENS, quiet.words).setOngoing(true).setCategory(Notification.CATEGORY_SERVICE).build()
    fun stand(quiet: Quiet) = manager.notify(STANDING, standing(quiet))
    /** It rings once, however often it is said while it stands there. */
    fun alert() = manager.notify(ALERT, notice(WAITS, R.string.alert_needs_you).setOnlyAlertOnce(true).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE).build())
    fun clear() = manager.cancel(ALERT)

    private fun notice(channel: String, words: Int) = Notification.Builder(phone, channel).setSmallIcon(R.drawable.ic_hexagon).setContentTitle(phone.getString(words))
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        // Opens the app as a tap on its sign does: through its door, when it has one.
        .setContentIntent(PendingIntent.getActivity(phone, 0, Intent(phone, MainActivity::class.java).setAction(Intent.ACTION_MAIN), PendingIntent.FLAG_IMMUTABLE))

    companion object {
        const val STANDING = 1
        const val ALERT = 2
        const val LISTENS = "listens"
        const val WAITS = "waits"
    }
}

/** Who waits where, out of all that this phone listens to. With three computers the person hears no more than with one. */
internal class Ears(private val scope: CoroutineScope, private val listen: suspend (Listening.Ear, hears: (Boolean) -> Unit, reaches: (Boolean) -> Unit) -> Unit, private val ended: suspend (String) -> Unit, private val stands: (Quiet) -> Unit, private val show: (Boolean) -> Unit) {
    private class Running(val paired: PairedComputer, val job: Job)
    private val running = mutableMapOf<String, Running>()
    private val waiting = mutableSetOf<String>()
    private val away = mutableSetOf<String>()

    /** These and no others. One that listens already goes on, unless its computer has other addresses now. */
    fun are(all: List<Listening.Ear>) {
        val wanted = all.associateBy { it.paired.key }
        for (gone in running.keys - wanted.keys) { running.remove(gone)?.job?.cancel(); away -= gone; hears(gone, false) }
        for ((pairing, ear) in wanted) if (running[pairing]?.paired != ear.paired) {
            running[pairing]?.job?.cancel()
            away -= pairing
            running[pairing] = Running(ear.paired, scope.launch {
                listen(ear, { hears(pairing, it) }) { if (it) away -= pairing else away += pairing; stands(quiet()) }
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

    private fun hears(pairing: String, somebodyWaits: Boolean) {
        val before = waiting.isNotEmpty()
        if (somebodyWaits) { waiting += pairing; show(true) } else if (waiting.remove(pairing) || !before) { if (waiting.isEmpty()) show(false) }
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
    private fun stands(now: Quiet) { if (now != quiet) { quiet = now; notices.stand(now) } }

    /** Whoever has the app before them sees it there and hears nothing, now or later. */
    private fun tells(waits: Boolean) {
        if (!waits) notices.clear() else if (!Listening.isAppInFront) notices.alert()
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { startForeground(Notices.STANDING, notices.standing(quiet), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
        // Android does not let it begin now. The app begins it when it is opened next.
        catch (_: IllegalStateException) { stopSelf(); return START_NOT_STICKY }
        catch (_: SecurityException) { stopSelf(); return START_NOT_STICKY }
        scope.launch { look() }
        return START_STICKY
    }

    private suspend fun look() {
        val (all, isAny) = withContext(Dispatchers.IO) { listening.ears() to listening.isAny }
        ears.are(all)
        ListensAgain.isWanted(this, isAny)
        if (all.isEmpty()) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        notices.clear()
        super.onDestroy()
    }

    companion object {
        /** Another one only for a test that has no computer. */
        internal var listen: suspend (Context, Listening.Ear, hears: (Boolean) -> Unit, reaches: (Boolean) -> Unit) -> Unit = { context, ear, hears, reaches -> Listener(ear.paired, ear.open).listen(networks(context), reaches, hears) }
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
