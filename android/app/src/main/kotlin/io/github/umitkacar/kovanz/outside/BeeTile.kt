package io.github.umitkacar.kovanz.outside

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.umitkacar.kovanz.R
import io.github.umitkacar.kovanz.link.Touch
import io.github.umitkacar.kovanz.settings.LanguageStore
import kotlin.concurrent.thread

/**
 * The same two numbers in the quick settings. It reads what is written down when somebody opens them, and nothing in between. On a locked
 * phone everybody can open them, so there it says no more than behind a door.
 */
class BeeTile : TileService() {
    override fun onTileAdded() = stands(this, true)
    override fun onTileRemoved() = stands(this, false)

    override fun onStartListening() {
        val isLocked = isLocked
        thread {
            val said = says(LanguageStore(this).speaks(this), HomeBee.now(this, isLocked = isLocked))
            mainExecutor.execute { qsTile?.run { label = said.label; subtitle = said.below; contentDescription = "${said.label}, ${said.below}"; state = if (said.calls) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; updateTile() } }
        }
    }

    override fun onClick() = if (isLocked) unlockAndRun(::opens) else opens()

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun opens() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startActivityAndCollapse(HomeBee.touch(this))
        else @Suppress("DEPRECATION") startActivityAndCollapse(Touch.intent(Touch.From.HOME_SCREEN, this))
    }

    internal data class Said(val label: String, /** The age comes first: what does not fit is cut at the end. */ val below: String, /** Somebody waits. */ val calls: Boolean)

    companion object {
        private fun kept(context: Context) = context.applicationContext.getSharedPreferences("tile", Context.MODE_PRIVATE)
        fun isThere(context: Context) = kept(context).getBoolean("there", false)

        internal fun stands(context: Context, isIt: Boolean) {
            kept(context).edit().putBoolean("there", isIt).apply()
            if (!isIt && !HomeBee.isWanted(context)) thread { Words(context).sweep(emptySet()) }
        }

        internal fun says(context: Context, outside: Outside): Said {
            val lines = Lines.of(context, outside)
            val age = lines.ago?.second?.let { ms -> (ms / 60_000).toInt().let { if (it == 0) context.getString(R.string.just_now) else context.getString(R.string.minutes_ago, it) } }
            val calls = outside is Outside.Closed && outside.heardMs != null || outside is Outside.Known && !outside.isSilent && outside.waiting != 0
            return Said(lines.headline, listOfNotNull(age, lines.second).joinToString(" · ").ifEmpty { context.getString(R.string.app_name) }, calls)
        }
    }
}
