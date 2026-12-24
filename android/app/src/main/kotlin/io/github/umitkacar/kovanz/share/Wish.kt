package io.github.umitkacar.kovanz.share

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.MainActivity
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.settings.LanguageStore

/**
 * What the icon of the app offers when it is touched long. These words stand outside the door, so none of them names an agent, a
 * project or a computer. Each leads behind the door and does nothing there but open a page.
 */
enum class Wish(@param:StringRes val words: Int, @param:DrawableRes val sign: Int) {
    NEW_TASK(R.string.new_task, R.drawable.ic_wish_task),
    WHO_WAITS(R.string.who_waits, R.drawable.ic_wish_waits);

    private val action get() = ACTION + name

    companion object {
        private const val ACTION = "io.github.umitkacar.kovanz.wish."

        /** Another app can ask for the same: it opens a page and no more. */
        fun of(intent: Intent): Wish? = if (intent.isOld) null else entries.firstOrNull { it.action == intent.action }

        /**
         * Only beside a computer. The app makes them itself: for one that is fixed in the package Android ends a running page, and a
         * message on its way with it. One after the other, so that the last one also has the language of now.
         */
        @Synchronized fun offer(app: Context, isPaired: Boolean) {
            val icon = app.getSystemService(ShortcutManager::class.java) ?: return
            val texts = LanguageStore(app).speaks(app)
            val all = if (!isPaired) emptyList() else entries.map { wish ->
                ShortcutInfo.Builder(app, wish.name).setShortLabel(texts.getString(wish.words)).setIcon(Icon.createWithResource(app, wish.sign)).setRank(wish.ordinal)
                    .setIntent(Intent(wish.action).setClass(app, MainActivity::class.java)).build()
            }
            // Before the first unlock, or asked too often: the icon still opens the app.
            try { icon.dynamicShortcuts = all } catch (_: IllegalStateException) {}
        }
    }
}
