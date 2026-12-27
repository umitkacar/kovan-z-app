package io.github.umitkacar.kovanz.share

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.link.Touch
import io.github.umitkacar.kovanz.settings.LanguageStore

/**
 * What the icon of the app offers when it is touched long. These words stand outside the door, so none of them names an agent, a
 * project or a computer. Each leads behind the door and does nothing there but open a page.
 */
enum class Wish(@param:StringRes val words: Int, @param:DrawableRes val sign: Int) {
    NEW_TASK(R.string.new_task, R.drawable.ic_wish_task),
    WHO_WAITS(R.string.who_waits, R.drawable.ic_wish_waits),
    /** Also where the hive is so small that it shows no way to the search. */
    FIND_AN_AGENT(R.string.find_an_agent, R.drawable.ic_wish_search),
    /** To the button. Nobody is stopped by it: the lock at the door stays in front. */
    STOP_ALL(R.string.stop_all, R.drawable.ic_wish_stop);

    private val action get() = ACTION + name

    companion object {
        private const val ACTION = "io.github.umitkacar.kovanz.wish."

        /** Null for one of another app, and for one that a person laid on the home screen before it led here: the app opens, and no page. */
        fun of(intent: Intent): Wish? =
            if (intent.isOld || intent.component?.className != Touch.PLACE) null else entries.firstOrNull { it.action == intent.action }

        /**
         * Only beside a computer. The app makes them itself: for one that is fixed in the package Android ends a running page, and a
         * message on its way with it. One after the other, so that the last one also has the language of now.
         */
        @Synchronized fun offer(app: Context, isPaired: Boolean) {
            val icon = app.getSystemService(ShortcutManager::class.java) ?: return
            val texts = LanguageStore(app).speaks(app)
            val all = if (!isPaired) emptyList() else entries.map { wish ->
                ShortcutInfo.Builder(app, wish.name).setShortLabel(texts.getString(wish.words)).setIcon(Icon.createWithResource(app, wish.sign)).setRank(wish.ordinal)
                    .setIntent(Intent(wish.action).setComponent(ComponentName(app, Touch.PLACE))).build()
            }
            // Before the first unlock, or asked too often: the icon still opens the app.
            try { icon.dynamicShortcuts = all } catch (_: IllegalStateException) {}
        }
    }
}
