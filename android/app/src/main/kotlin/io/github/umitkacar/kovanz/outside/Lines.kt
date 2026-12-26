package io.github.umitkacar.kovanz.outside

import android.content.Context
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.hasLongDay
import java.text.SimpleDateFormat
import java.util.Date

/** What stands on the home screen, in the language of [Context]. Numbers and fixed sentences alone. */
data class Lines(
    @param:DrawableRes val bee: Int, val headline: String, val second: String? = null,
    /** The sentence around the clock that counts the age, and the age now. */ val ago: Pair<String, Long>? = null,
) {
    companion object {
        /** [isNarrow]: what a person can do without is left out. A warning and the age are not that. [comfortsMs]: how long "nobody" is said of now. */
        fun of(context: Context, outside: Outside, isNarrow: Boolean = false, comfortsMs: Long = Outside.COMFORTS_MS): Lines = when (outside) {
            Outside.Unpaired -> Lines(R.drawable.builder_rest, context.getString(R.string.pair_with_computer))
            is Outside.LongAgo -> Lines(R.drawable.queen_asleep, context.getString(R.string.open_to_read_anew), outside.wallMs?.let { context.getString(R.string.last_read, date(context, it)) })
            is Outside.Closed -> {
                val waits = outside.heardMs?.let { context.getString(R.string.alert_needs_you) }
                val closed = context.getString(R.string.the_hive_is_closed)
                Lines(R.drawable.queen_asleep, if (isNarrow && waits != null) waits else closed, waits.takeUnless { isNarrow }, outside.heardMs?.let { context.getString(R.string.heard_ago, CLOCK) to it })
            }
            is Outside.Known -> known(context, outside, isNarrow, comfortsMs)
        }

        private fun known(context: Context, known: Outside.Known, isNarrow: Boolean, comfortsMs: Long): Lines {
            val (waiting, working) = known.waiting to known.working
            val headline = when {
                known.isSilent -> context.getString(R.string.no_reading_comes_now)
                waiting == null -> context.getString(R.string.alert_needs_you)
                waiting == 0 && !known.isWhole -> context.getString(R.string.not_all_could_be_read)
                waiting == 0 -> context.getString(if (known.ageMs < comfortsMs) R.string.nobody_needs_you else R.string.nobody_waited_then)
                else -> context.resources.getQuantityString(R.plurals.agents_need_you, waiting, waiting)
            }
            val numbers = when {
                working == null || isNarrow -> null
                known.isSilent -> context.getString(R.string.waited_and_worked_before, waiting ?: 0, working)
                else -> context.getString(R.string.count_working, working)
            }
            val missing = known.notCounted.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.computers_not_counted, it, it) }
            val bee = if (known.isSilent || waiting == 0 && !known.isWhole) R.drawable.queen_asleep else if (waiting == 0) R.drawable.builder_still else R.drawable.builder_call_still
            return Lines(bee, headline, listOfNotNull(numbers, missing).joinToString(" · ").ifEmpty { null }, context.getString(if (working == null) R.string.heard_ago else R.string.read_ago, CLOCK) to known.ageMs)
        }

        private fun date(context: Context, wallMs: Long): String {
            val locale = context.resources.configuration.locales[0]
            return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, if (hasLongDay(context)) "dMMMHmm" else "dMMMhmma"), locale).format(Date(wallMs))
        }

        /** Where the clock comes in: the sentence goes on to it as it is. */
        private const val CLOCK = "%s"
    }
}
