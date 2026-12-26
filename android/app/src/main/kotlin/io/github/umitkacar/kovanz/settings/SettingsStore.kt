package io.github.umitkacar.kovanz.settings

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import io.github.umitkacar.kovanz.R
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

    /** Android was told twice that the camera is not allowed, and asks no more. It says so to nobody afterwards. This goes with the right. */
    var cameraIsOff: Boolean
        get() = kept.getBoolean("camera.off", false)
        set(value) = kept.edit().apply { if (value) putBoolean("camera.off", true) else remove("camera.off") }.apply()
}

enum class AppLanguage(/** Null: that of the phone. */ val code: String?) {
    PHONE(null), ENGLISH("en"), TURKISH("tr");

    companion object { fun of(code: String?) = entries.find { it.code == code } ?: PHONE }
}

/**
 * The language of the app. From Android 13 on the system keeps it, so the phone's own settings and this page always say the same, and
 * it makes the page anew by itself. Before that the app keeps it, and [own] has to be laid over the page. Outside a page nobody lays it
 * over anything, on no Android: there [speaks] does it.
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

    /**
     * [context] with the words of the app, for whatever stands outside a page: a notice, the home screen, the icon. To be asked anew each
     * time, for the person can choose another language while a service lives. Who has chosen none hears that of the phone.
     */
    fun speaks(context: Context): Context {
        // Said by name also when it is the phone's: a page that has just been in another language may still hold that one.
        val languages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) app.getSystemService(LocaleManager::class.java).run { applicationLocales.takeUnless { it.isEmpty } ?: systemLocales }
            else own?.let { LocaleList(it) }
        val said = context.inLanguages(languages ?: context.resources.configuration.locales)
        // A phone in a language that the app does not have, and nobody has chosen one: the words are English, and so are one and many, the digits and the months.
        val words = said.getString(R.string.language)
        return if (said.resources.configuration.locales[0].language == words) said else said.inLanguages(LocaleList.forLanguageTags(words))
    }

    private fun Context.inLanguages(languages: LocaleList): Context = resources.configuration.let {
        if (it.locales == languages) this else createConfigurationContext(Configuration(it).apply { setLocales(languages) })
    }
}
