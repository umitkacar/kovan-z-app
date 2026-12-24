package io.github.umitkacar.kovanz.outside

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.link.Computers
import io.github.umitkacar.kovanz.link.Touch
import io.github.umitkacar.kovanz.settings.LanguageStore
import kotlin.concurrent.thread

/**
 * The bee on the home screen. It shows what the app or its listening service has written down, asks no computer and wakes no phone. The
 * home screen itself counts the age, so that it is right also when nothing of this app runs.
 */
class HomeBee : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AGES) draws(context) else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draws(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draws(context)

    /** The last one is gone: nothing is left to grow old, and nothing to keep. */
    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(ages(context))
        val until = goAsync()
        thread { try { if (!isWanted(context)) Words(context).sweep(emptySet()) } finally { until?.finish() } }
    }

    /** It reads files, so not on the thread that the system waits for. */
    private fun draws(context: Context) {
        val until = goAsync()
        thread { try { show(context) } finally { until?.finish() } }
    }

    companion object {
        private const val AGES = "io.github.umitkacar.kovanz.AGES"
        /** Below this there is no room for the picture beside the words. */
        private const val WIDE_DP = 170f
        /** What the layout keeps free around the words, and what the picture takes beside them. */
        private const val EDGES_DP = 20f
        private const val BEE_DP = 52f
        /** The home screen takes the largest one that has room. */
        internal val SIZES = listOf(SizeF(110f, 100f), SizeF(180f, 110f), SizeF(250f, 110f), SizeF(250f, 170f))

        /**
         * An app without the right for an exact time gets no shorter window than this. So "nobody" is drawn as of now only from a reading of
         * this minute: the window begins behind it and ends when eleven are over, and what is drawn in it speaks of then ([Outside.COMFORTS_MS]).
         */
        private const val WINDOW_MS = 10 * 60_000L
        private const val COMFORTS_MS = Outside.COMFORTS_MS + 60_000L - WINDOW_MS

        private fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, HomeBee::class.java)) ?: IntArray(0)
        /** Somebody has put the bee on the home screen, or into the quick settings. Without that nothing is written down. */
        fun isWanted(context: Context) = ids(context).isNotEmpty() || BeeTile.isThere(context)

        /** What can be said now. [isLocked]: to anybody who holds the phone, so no more than behind a door. Reads files. */
        fun now(context: Context, now: Moment = Moment.now(context), isLocked: Boolean = false): Outside {
            val words = Words(context)
            val all = words.all()
            // Pairings that cannot be read now are not missing ones: nobody is told to pair again.
            return Outside.of(Computers(context).keys() ?: all.keys.ifEmpty { setOf("") }, all, now, words.isClosed || isLocked)
        }

        /** Draws every one of them anew. Reads files. One after the other: whoever draws last has also read last, and nothing old stays there. */
        @Synchronized fun show(context: Context) {
            val ids = ids(context)
            if (ids.isEmpty()) return
            val now = Moment.now(context)
            val outside = now(context, now)
            val manager = AppWidgetManager.getInstance(context)
            for (id in ids) manager.updateAppWidget(id, pictures(context, outside, now, manager.getAppWidgetOptions(id)))
            // It does not wake the phone, and it needs no right for an exact time: when it comes late, the age beside the number has gone on.
            context.getSystemService(AlarmManager::class.java).run { val next = next(outside); if (next == null) cancel(ages(context)) else setWindow(AlarmManager.ELAPSED_REALTIME, now.ticksMs + next, WINDOW_MS, ages(context)) }
        }

        /** In how long this has to be drawn anew. Null: it does not grow old. */
        private fun next(outside: Outside): Long? = when (outside) {
            is Outside.Known -> (if (outside.waiting == 0 && outside.isWhole && outside.ageMs < COMFORTS_MS) COMFORTS_MS else Outside.COUNTS_MS) - outside.ageMs
            is Outside.Closed -> outside.heardMs?.let { Outside.COUNTS_MS - it }
            else -> null
        }

        private fun ages(context: Context) = PendingIntent.getBroadcast(context, 0, Intent(context, HomeBee::class.java).setAction(AGES), PendingIntent.FLAG_IMMUTABLE)

        /** To whoever waits then, through the door of the app when it has one. No name and no number goes with it. */
        internal fun touch(context: Context): PendingIntent = Touch.on(Touch.From.HOME_SCREEN, context)

        private fun pictures(context: Context, outside: Outside, now: Moment, options: Bundle): RemoteViews {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return RemoteViews(SIZES.associateWith { picture(context, outside, now, it) })
            // Upright it has the one, on its side the other: what fits into both always fits.
            fun least(option: String, before: Float) = options.getInt(option).toFloat().takeIf { it > 0 } ?: before
            return picture(context, outside, now, SizeF(least(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, SIZES[1].width), least(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, SIZES[1].height)))
        }

        /** [size]: the least place that it will have, in dp. */
        internal fun picture(context: Context, outside: Outside, now: Moment, size: SizeF): RemoteViews {
            val isNarrow = size.width < WIDE_DP
            val lines = Lines.of(LanguageStore(context).speaks(context), outside, isNarrow, COMFORTS_MS)
            // As in the layout: 3 parts for each of the two sentences and 2 for the age, of those that are there.
            val density = context.resources.displayMetrics.density
            val width = (size.width - EDGES_DP - if (isNarrow) 0f else BEE_DP) * density
            val part = (size.height - EDGES_DP) * density / (3 + (if (lines.second == null) 0 else 3) + if (lines.ago == null) 0 else 2)
            fun RemoteViews.letters(id: Int, text: String, parts: Int, mostSp: Float, mostLines: Int, isBold: Boolean = false) =
                setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_PX, Letters.px(context, text, isBold, width, part * parts, mostSp, mostLines))
            return RemoteViews(context.packageName, R.layout.home_bee).apply {
                setViewVisibility(R.id.bee, if (isNarrow) View.GONE else View.VISIBLE)
                setImageViewResource(R.id.bee, lines.bee)
                setTextViewText(R.id.headline, lines.headline)
                letters(R.id.headline, lines.headline, 3, 18f, 3, isBold = true)
                setViewVisibility(R.id.second, if (lines.second == null) View.GONE else View.VISIBLE)
                setTextViewText(R.id.second, lines.second.orEmpty())
                lines.second?.let { letters(R.id.second, it, 3, 14f, 3) }
                setViewVisibility(R.id.age, if (lines.ago == null) View.GONE else View.VISIBLE)
                lines.ago.let { ago -> setChronometer(R.id.age, now.ticksMs - (ago?.second ?: 0), ago?.first, ago != null) }
                lines.ago?.let { letters(R.id.age, it.first.replace("%s", "0:00:00"), 2, 13f, 1) }
                setOnClickPendingIntent(android.R.id.background, touch(context))
            }
        }
    }
}
