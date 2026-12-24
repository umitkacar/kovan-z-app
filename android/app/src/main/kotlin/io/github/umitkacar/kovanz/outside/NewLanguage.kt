package io.github.umitkacar.kovanz.outside

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.umitkacar.kovanz.alerts.Notices
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.share.Wish
import kotlin.concurrent.thread

/**
 * The person has chosen another language, for the phone or for this app. A page is made anew by the system; what stands outside the pages
 * still has the words of before. Android tells it also when nothing of the app runs, and nothing begins to stand there for it.
 */
class NewLanguage : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_LOCALE_CHANGED) return
        val until = goAsync()
        reaches(context) { until?.finish() }
    }

    companion object {
        /** On the main thread, as the notices are. The tile is not among them: it is written each time that somebody looks at it. */
        fun reaches(context: Context, then: () -> Unit = {}) {
            Notices(context).speakAnew()
            // These read files. A pairing that cannot be read now is not a missing one.
            thread { try { HomeBee.show(context); Computers(context).keys()?.let { Wish.offer(context, it.isNotEmpty()) } } finally { then() } }
        }
    }
}
