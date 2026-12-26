package io.github.umitkacar.kovanz.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.edit
import io.github.umitkacar.kovanz.outside.Moment

/** The hour without a sound that the person asked for on an alert. One moment is written down, and nothing about who waits. */
internal class QuietHour(private val context: Context) {
    private val kept = context.applicationContext.getSharedPreferences("quiet", Context.MODE_PRIVATE)

    fun begin(now: Moment = Moment.now(context)) = kept.edit(commit = true) { putLong(WALL, now.wallMs).putLong(TICKS, now.ticksMs).putInt(START, now.start) }
    fun end() = kept.edit(commit = true) { clear() }

    /** Null: it is over. So it is when nobody can say how long ago it began: rather a sound too many than none. */
    fun leftMs(now: Moment = Moment.now(context)): Long? {
        if (!kept.contains(WALL)) return null
        val age = Moment(kept.getLong(WALL, 0), kept.getLong(TICKS, 0), kept.getInt(START, -1)).ageMs(now) ?: return null
        return (LASTS_MS - age).takeIf { it > 0 }
    }

    /** Whoever still waits then is said again, also on a phone that sleeps. Android may take some minutes more; an exact time would need a right. */
    fun callsAfter(leftMs: Long) = calls(OVER, leftMs)
    fun calls(action: String, leftMs: Long) = context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + leftMs, intent(action))

    fun intent(action: String): PendingIntent = PendingIntent.getBroadcast(context, 0, Intent(context, QuietHourReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val LASTS_MS = 60 * 60_000L
        const val BEGINS = "quiet"
        const val OVER = "over"
        const val AGAIN = "again"
        private const val WALL = "wall"
        private const val TICKS = "ticks"
        private const val START = "start"
    }
}

/** The button on the alert, the end of the hour, and that of the pause between two sounds. No other app reaches it. */
class QuietHourReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) { QuietHour.BEGINS -> Notices(context).quiet(); QuietHour.OVER -> Notices(context).over(); QuietHour.AGAIN -> Notices(context).again() }
    }
}
