package io.github.umitkacar.kovanz.hive

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.umitkacar.kovanz.LocalPalette
import io.github.umitkacar.kovanz.R

internal enum class Look(@param:DrawableRes val picture: Int, @param:StringRes val word: Int) { HIVE(R.drawable.ic_hexagon, R.string.hive), LIST(R.drawable.ic_list, R.string.list) }

/** The phone keeps the choice, as the iPhone app does. */
internal class LookStore(context: Context) {
    private val kept = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    var look: Look
        get() = if (kept.getString("sessions", null) == "list") Look.LIST else Look.HIVE
        set(value) = kept.edit().putString("sessions", if (value == Look.LIST) "list" else "hive").apply()
}

@Composable
internal fun LookSwitch(look: Look, choose: (Look) -> Unit) {
    val colors = LocalPalette.current
    val words = stringResource(R.string.layout)
    // By day the iPhone's ground under the two cannot be told from the page.
    val ground = if (colors.isNight) colors.textPrimary.copy(alpha = 0.07f) else Color.Transparent
    val chosen = colors.textPrimary.copy(alpha = if (colors.isNight) 0.15f else 0.1f)
    Row(Modifier.background(ground, CircleShape).selectableGroup().semantics { contentDescription = words }) {
        for (one in Look.entries) {
            val word = stringResource(one.word)
            Box(
                Modifier.size(48.dp).selectable(look == one, role = Role.RadioButton) { choose(one) }.semantics { contentDescription = word }.padding(6.dp)
                    .clip(RoundedCornerShape(10.dp)).background(if (look == one) chosen else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(one.picture), null, Modifier.size(20.dp), colors.textSecondary) }
        }
    }
}
