package io.github.umitkacar.kovanz.settings

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** The choices on this phone. Nothing in it is secret, and it goes nowhere. */
class SettingsStore(context: Context) {
    private val kept = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var chosen: Chosen
        get() = Chosen(kept.getBoolean("door", false), kept.getBoolean("dance", true), Appearance.of(kept.getString("appearance", null)))
        set(value) = kept.edit().putBoolean("door", value.hasDoor).putBoolean("dance", value.dances).putString("appearance", value.appearance.key).apply()

    /** The door is offered once, after the first pairing. Whoever said no finds it in Settings. */
    var wasOffered: Boolean
        get() = kept.getBoolean("door.offered", false)
        set(value) = kept.edit().putBoolean("door.offered", value).apply()
}

enum class AppLanguage(/** Null: that of the phone. */ val code: String?) {
    PHONE(null), ENGLISH("en"), TURKISH("tr");

    companion object { fun of(code: String?) = entries.find { it.code == code } ?: PHONE }
}

/**
 * The language of the app. From Android 13 on the system keeps it, so the phone's own settings and this page always say the same, and
 * it makes the page anew by itself. Before that the app keeps it, and [own] has to be laid over the page.
 */
class LanguageStore(context: Context) {
    private val app = context.applicationContext
    private val kept = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var language: AppLanguage
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            AppLanguage.of(app.getSystemService(LocaleManager::class.java).applicationLocales.takeUnless { it.isEmpty }?.get(0)?.language)
        } else AppLanguage.of(kept.getString("language", null))
        set(value) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.getSystemService(LocaleManager::class.java).applicationLocales = value.code?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
            } else kept.edit().putString("language", value.code).apply()
        }

    /** For the page of Android 10 to 12. Null: nothing to lay over it. */
    val own: Locale? get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) null else language.code?.let(Locale::forLanguageTag)
}
