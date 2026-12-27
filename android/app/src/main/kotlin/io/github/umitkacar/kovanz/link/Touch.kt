package io.github.umitkacar.kovanz.link

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * A touch outside of the app that wants to see whoever waits, or whose alerts have ended. It names nobody, neither an agent nor a
 * computer: the app looks for them, behind its door, as they are now. Two touches are two visits.
 */
class Touch private constructor(val from: From) {
    enum class From { /** It has said that somebody waits, so the person hears when nobody does any more. */ ALERT, HOME_SCREEN, /** It has said that a computer has ended the alerts. */ ENDED }

    companion object {
        /** A name of [io.github.umitkacar.kovanz.MainActivity] in the manifest that no other app can call: whatever comes by it is of this app. */
        const val PLACE = "io.github.umitkacar.kovanz.Visit"

        fun on(from: From, context: Context): PendingIntent = PendingIntent.getActivity(context, 0, intent(from, context), PendingIntent.FLAG_IMMUTABLE)

        /** For our own code alone, where Android takes no [PendingIntent]. */
        fun intent(from: From, context: Context): Intent =
            Intent(from.name).setComponent(ComponentName(context, PLACE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Null: the app was opened in another way. The list of the last apps gives an old touch once more; that is none. */
        fun of(intent: Intent): Touch? {
            if (intent.component?.className != PLACE || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
            return of(intent.action)
        }

        /** What the page has written down of one that still waited when Android ended the app: the name of its [from]. */
        fun of(kept: String?): Touch? = From.entries.firstOrNull { it.name == kept }?.let(::Touch)
    }
}

/** Where a touch leads, on the computer with this pairing: to [session] and [pane], to the page of its alerts, or to the hive. One of them is one way. [isFromSaid]: the page of what they said stays beneath. */
class Led(val pairing: String, val session: String? = null, val pane: String? = null, val toAlerts: Boolean = false, val isFromSaid: Boolean = false)
