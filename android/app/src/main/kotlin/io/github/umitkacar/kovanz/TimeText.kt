package io.github.umitkacar.kovanz

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/** A moment as the person writes it. The day stands with it when it is not today: a time alone would look like one of today. */
@Composable
fun timeText(atMs: Long, withSeconds: Boolean = false): String = timeText(LocalContext.current, LocalConfiguration.current.locales[0], atMs, withSeconds, LocalLongDay.current)

/** The clock of the phone for all times of a page: the system is asked once and not for each of them. Null: nobody has asked yet. */
internal val LocalLongDay = compositionLocalOf<Boolean?> { null }

/** Asked anew when the app comes back to the front, for the clock is changed in the settings of the phone. */
@Composable
internal fun longDay(): Boolean {
    val phone = LocalContext.current
    val settings = LocalConfiguration.current
    var isLong by remember(phone, settings) { mutableStateOf(hasLongDay(phone)) }
    LifecycleResumeEffect(phone, settings) { isLong = hasLongDay(phone); onPauseOrDispose {} }
    return isLong
}

/** The same outside of a drawing. */
fun timeText(phone: Context, locale: Locale, atMs: Long, withSeconds: Boolean = false, isLong: Boolean? = null): String {
    val isToday = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()
    val skeleton = (if (isToday) "" else "dMMMM") + (if (isLong ?: hasLongDay(phone)) "Hm" else "hm") + if (withSeconds) "s" else ""
    return written(locale, skeleton, atMs)
}

/**
 * 14:30 or 2:30 PM, as the clock at the top of the glass, whatever language the app speaks (AppLanguage.swift: times keep the clock of the
 * phone). From Android 13 on the whole app stands in the language that was chosen for it, so there the system is asked for its own.
 */
internal fun hasLongDay(context: Context): Boolean {
    val app = context.applicationContext
    val languages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) app.getSystemService(LocaleManager::class.java).systemLocales else Resources.getSystem().configuration.locales
    // The first alone. Of two Android puts the one in front that the app has, and the clock is that of the first.
    val phone = languages[0]
    return DateFormat.is24HourFormat(if (app.resources.configuration.locales[0] == phone) app else app.createConfigurationContext(Configuration().apply { setLocale(phone) }))
}

/** With its day also when it is today: who reads it later would take the time for one of their own day. */
fun dayAndTime(phone: Context, locale: Locale, atMs: Long): String = written(locale, "dMMMM" + if (hasLongDay(phone)) "Hm" else "hm", atMs)

/** The hour alone, for what comes within a day. */
fun hourText(context: Context, atMs: Long): String = written(context.resources.configuration.locales[0], if (hasLongDay(context)) "Hm" else "hm", atMs)

private fun written(locale: Locale, skeleton: String, atMs: Long) = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(atMs))
