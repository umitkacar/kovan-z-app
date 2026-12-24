package io.github.umitkacar.kovanz

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/** A moment as the person writes it. The day stands with it when it is not today: a time alone would look like one of today. */
@Composable
fun timeText(atMs: Long, withSeconds: Boolean = false): String = timeText(LocalContext.current, LocalConfiguration.current.locales[0], atMs, withSeconds)

/** The same outside of a drawing. */
fun timeText(phone: Context, locale: Locale, atMs: Long, withSeconds: Boolean = false): String {
    val isToday = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()
    val skeleton = (if (isToday) "" else "dMMMM") + (if (DateFormat.is24HourFormat(phone)) "Hm" else "hm") + if (withSeconds) "s" else ""
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(atMs))
}
