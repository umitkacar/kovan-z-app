package io.github.umitkacar.kovanz.alerts

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R

/** What the phone holds every alert up with, whatever the switch says. [word] stands on the page of the alerts and below the row that leads to it. */
internal enum class HeldUp(@param:StringRes val word: Int) {
    NOT_ALLOWED(R.string.alerts_not_allowed),
    /** The app does nothing while it is closed. Android ends the listening as soon as the person leaves the app, and says so to nobody. */
    RESTRICTED(R.string.alerts_are_restricted),
    /** The person can switch off the alerts alone, and leave the app the rest. */
    CHANNEL_IS_OFF(R.string.alerts_channel_is_off);

    companion object {
        /** The first of them: with the whole app switched off the one channel is not the thing to look at. */
        fun now(phone: Context): HeldUp? {
            val manager = phone.getSystemService(NotificationManager::class.java)
            return when {
                !manager.areNotificationsEnabled() -> NOT_ALLOWED
                phone.getSystemService(ActivityManager::class.java).isBackgroundRestricted -> RESTRICTED
                manager.getNotificationChannel(Notices.WAITS)?.importance == NotificationManager.IMPORTANCE_NONE -> CHANNEL_IS_OFF
                else -> null
            }
        }
    }
}
